using System;
using System.Diagnostics;
using System.Collections.Generic;
using System.Linq;
using System.Drawing;
using System.IO;
using System.Threading;
using System.Threading.Tasks;
using System.Windows.Forms;

[assembly: System.Reflection.AssemblyTitle("解读")]
[assembly: System.Reflection.AssemblyDescription("在 Windows 上解压 ZIP、RAR、7z 和 MP4 内嵌 ZIP")]
[assembly: System.Reflection.AssemblyVersion("2.1.1.0")]
// WPF is used only for image decoding. Keep the WinForms startup DPI policy.
[assembly: System.Windows.Media.DisableDpiAwareness]
[assembly: System.Runtime.Versioning.TargetFramework(".NETFramework,Version=v4.7.2")]

namespace DirectUnzip
{
    internal static class Program
    {
        [STAThread]
        private static void Main(string[] args)
        {
            PublicTransfers.Prune();
            Application.EnableVisualStyles();
            Application.SetCompatibleTextRenderingDefault(false);
            bool extract = args.Length == 2 && args[0] == "--extract";
            Application.Run(new MainForm(extract ? args[1] : args.Length == 1 ? args[0] : null) { Direct = extract });
        }
    }

    internal sealed partial class MainForm : Form
    {

        private readonly TextBox input = new TextBox { ReadOnly = true };
        private readonly TextBox destination = new TextBox { ReadOnly = true };
        private const string PasswordCaption = "解压码（加密时填写）";
        private readonly Label passwordLabel = AppTheme.Label(PasswordCaption);
        private readonly TextBox password = new TextBox { UseSystemPasswordChar = true };
        private readonly CheckBox showPassword = new ThemeCheckBox { Text = "显示密码", AutoSize = true };
        private readonly Button browse = new ActionButton { Text = "选择文件…" };
        private readonly Button chooseDestination = new ActionButton { Text = "选择目录…" };
        private readonly Button extract = new ActionButton { Text = "解压", Width = 106 };
        private readonly Button cancel = new ActionButton { Text = "取消", Width = 86 };
        private readonly Button openResult = new ActionButton { Text = "打开结果", Width = 106 };
        private readonly Button packageVideo = new ActionButton { Text = "封装成视频…", Width = 132 };
        private readonly Label summary = new Label();
        private readonly Label emptyPreview = new ArchiveDrop();
        private readonly Label status = new Label();
        private readonly ThemeProgress progress = new ThemeProgress { Maximum = 100 };
        private readonly ListView entries = new ListView
        {
            View = View.Details, FullRowSelect = true, HideSelection = false, MultiSelect = false
        };
        private ZipPackage archive;
        private HashSet<string> selection;
        private readonly Button pickMembers = new ActionButton { Text = "目录树与选择…" };
        private readonly Button organize = new ActionButton { Text = "整理与历史", Dock = DockStyle.Fill };
        private readonly Button advanced = new ActionButton { Text = "高级设置", Dock = DockStyle.Fill };
        private readonly CheckBox nested = new ThemeCheckBox { Text = "自动解压内层包（视频沿用本次解压码）", AutoSize = true };
        private readonly Button verify = new ActionButton { Text = "完整性检测", Dock = DockStyle.Fill };
        private readonly Button vault = new ActionButton { Text = "本地密码本", Dock = DockStyle.Fill };
        private readonly Button queue = new ActionButton { Text = "任务队列", Dock = DockStyle.Fill };
        private readonly ShellProgress shell = new ShellProgress();
        private BatchDialog batch;
        private PauseGate gate;
        private string result;
        private const string EncryptedHint = "输入解压码，然后点击「解压」。";
        private CancellationTokenSource operation;
        private bool closeAfterOperation;

        internal MainForm(string initialPath)
        {
            Text = "解读";
            Font = new Font("Microsoft YaHei UI", 9);
            ForeColor = AppTheme.Ink;
            BackColor = AppTheme.Canvas;
            ClientSize = new Size(1190, 748);
            MinimumSize = new Size(922, 620);
            StartPosition = FormStartPosition.CenterScreen;
            AutoScaleMode = AutoScaleMode.Dpi;
            AllowDrop = true;

            Icon = Icon.ExtractAssociatedIcon(typeof(MainForm).Assembly.Location);
            SetWallpaper();
            BuildWorkspace();
            pickMembers.Click += async delegate { await SelectMembers(); };

            browse.Click += async delegate
            {
                using (var dialog = new OpenFileDialog())
                {
                    dialog.Title = "选择要识别的文件";
                    dialog.Multiselect = true;
                    dialog.Filter = "所有文件（按内容识别）|*.*|压缩包和 MP4|*.zip;*.rar;*.7z;*.mp4;*.001;*.z01";
                    if (dialog.ShowDialog(this) == DialogResult.OK)
                        await OpenFiles(dialog.FileNames);
                }
            };
            chooseDestination.Click += delegate
            {
                using (var dialog = new FolderBrowserDialog())
                {
                    dialog.Description = "选择存放解压结果的目录";
                    dialog.SelectedPath = destination.Text;
                    if (dialog.ShowDialog(this) == DialogResult.OK)
                        destination.Text = dialog.SelectedPath;
                }
            };
            extract.Click += async delegate { await ExtractFile(); };
            packageVideo.Click += delegate { Navigate(3); };
            cancel.Click += delegate { RequestCancel(); };
            openResult.Click += delegate
            {
                if (gate != null)
                {
                    gate.Set(!gate.Paused);
                    openResult.Text = gate.Paused ? "继续" : "暂停";
                    shell.Show(this, progress.Value, gate.Paused);
                    SetStatus(gate.Paused ? "已暂停，点击「继续」恢复。" : "正在继续…");
                    return;
                }
                try { Process.Start(new ProcessStartInfo(result) { UseShellExecute = true, Verb = "open" }); }
                catch (Exception error) { SetStatus("无法打开输出目录。 " + error.Message, true); }
            };
            showPassword.CheckedChanged += delegate { password.UseSystemPasswordChar = !showPassword.Checked; };
            DragEnter += delegate(object sender, DragEventArgs e)
            {
                e.Effect = operation == null && e.Data.GetDataPresent(DataFormats.FileDrop)
                    ? DragDropEffects.Copy : DragDropEffects.None;
            };
            DragDrop += async delegate(object sender, DragEventArgs e)
            {
                if (operation != null) return;
                var files = e.Data.GetData(DataFormats.FileDrop) as string[];
                if (files != null && files.Length > 0) await OpenFiles(files);
            };
            FormClosing += delegate(object sender, FormClosingEventArgs e)
            {
                if(movie!=null && movie.Busy) {
                    e.Cancel=true;
                    movie.Close();
                    return;
                }
                if (batch != null && !batch.IsDisposed && batch.Busy)
                {
                    e.Cancel = true;
                    OpenQueue(new string[0]);
                    SetStatus("请先完成或取消任务队列。");
                    return;
                }
                if(gamePage!=null && !gamePage.IsDisposed && !gamePage.MayClose()) {e.Cancel=true;return;}
                if (operation == null) return;
                e.Cancel = true;
                closeAfterOperation = true;
                RequestCancel();
            };
            if (!string.IsNullOrEmpty(initialPath))
                Shown += async delegate {
                    await LoadFile(initialPath);
                    if (Direct && !IsDisposed && archive != null && !archive.Encrypted && !archive.Unsupported)
                        await ExtractFile();
                };

            UpdateControls();
        }

        // A native label keeps the drop hint accessible even when the artwork is compact.
        private sealed class ArchiveDrop : Label
        {
            internal ArchiveDrop() { DoubleBuffered=true; ResizeRedraw=true; }
            protected override void OnPaint(PaintEventArgs e)
            {
                if(Text!=DropHint || Width<160 || Height<80) {base.OnPaint(e);return;}
                var g=e.Graphics;
                float u=DeviceDpi/96f;
                int cx=Width/2,cy=Height/2;
                bool hot=BackColor==AppTheme.Tint || BackColor==AppTheme.Border;
                Color ink=AppTheme.Dark?Color.FromArgb(198,192,255):AppTheme.Accent;
                g.SmoothingMode=System.Drawing.Drawing2D.SmoothingMode.AntiAlias;
                var bounds=Rectangle.Inflate(ClientRectangle,-5,-5);
                using(var path=AppTheme.RoundRectangle(bounds,12*u))
                using(var edge=new Pen(hot?ink:AppTheme.Blend(AppTheme.Border,ink,.26f),u)) {
                    edge.DashPattern=new float[]{5,4};
                    g.DrawPath(edge,path);
                }
                bool wide=Height>=135*u;
                var saved=g.Save();
                g.TranslateTransform(wide?cx:cx-94*u,wide?cy-26*u:cy);
                float size=Math.Min(Math.Min(Height/170f,1.23f*u),Width/260f);
                if(hot) size*=1.08f;
                g.ScaleTransform(size,size);
                using(var ring=new Pen(AppTheme.Blend(BackColor,ink,.33f),1))
                using(var folder=new SolidBrush(AppTheme.Accent))
                using(var paper=new SolidBrush(Color.White))
                using(var front=new SolidBrush(AppTheme.Blend(AppTheme.Accent,Color.White,.2f)))
                using(var gold=new SolidBrush(Color.FromArgb(246,166,69))) {
                    g.RotateTransform(-15);
                    g.DrawEllipse(ring,-66,-20,132,40);
                    g.RotateTransform(15);
                    g.FillPolygon(folder,new[]{new Point(-34,21),new Point(-34,-20),new Point(-11,-20),
                        new Point(-4,-13),new Point(32,-13),new Point(32,21)});
                    g.RotateTransform(-8);
                    g.FillRectangle(paper,-18,-25,39,40);
                    g.FillRectangle(gold,-12,-18,27,3);
                    g.FillRectangle(front,-12,-11,20,2);
                    g.RotateTransform(8);
                    g.FillPolygon(front,new[]{new Point(-34,21),new Point(-27,-5),new Point(39,-5),new Point(32,21)});
                    g.FillEllipse(paper,-3,1,9,9);
                    g.FillRectangle(paper,0,7,3,7);
                    foreach(var star in new[]{new Point(40,-23),new Point(-48,9),new Point(50,13)}) {
                        int x=star.X,y=star.Y,r=y<0?7:4;
                        g.FillPolygon(gold,new[]{new Point(x,y-r-2),new Point(x+2,y-2),
                            new Point(x+r,y),new Point(x+2,y+2),new Point(x,y+r+2),new Point(x-2,y+2),
                            new Point(x-r,y),new Point(x-2,y-2)});
                    }
                }
                g.Restore(saved);
                int y0=cy+(int)((wide?12:-21)*u), left=wide?0:(int)(58*u);
                var box=new Rectangle(left,y0,Width-left,(int)(22*u));
                var flags=TextFormatFlags.HorizontalCenter|TextFormatFlags.VerticalCenter|TextFormatFlags.SingleLine;
                using(var bold=new Font(Font,FontStyle.Bold))
                    TextRenderer.DrawText(g,"拖入文件或点击这里选择",bold,box,AppTheme.Ink,flags);
                box.Offset(0,(int)(23*u));
                TextRenderer.DrawText(g,"ZIP   ·   RAR   ·   7z   ·   MP4",Font,box,AppTheme.Muted,flags);
            }
        }

        private void BuildWorkspace()
        {
            var layout = AppTheme.Grid(1, 5);
            layout.Padding = new Padding(20, 18, 20, 18);
            foreach (int height in new[] { 104, 12, 0, 12, 66 })
                layout.RowStyles.Add(height == 0 ? new RowStyle(SizeType.Percent, 100) : new RowStyle(SizeType.Absolute, height));
            layout.Controls.Add(AppTheme.Banner("解读", "A R C H I V E    /    解压与封装", Toolbar()), 0, 0);

            var workspace = AppTheme.Grid(3, 1);
            workspace.ColumnStyles.Add(new ColumnStyle(SizeType.Percent, 56));
            workspace.ColumnStyles.Add(new ColumnStyle(SizeType.Absolute, 14));
            workspace.ColumnStyles.Add(new ColumnStyle(SizeType.Percent, 44));
            workspace.Controls.Add(BuildSource(), 0, 0);
            workspace.Controls.Add(BuildSettings(), 2, 0);
            layout.Controls.Add(workspace, 0, 2);
            layout.Controls.Add(BuildFooter(), 0, 4);
            extractionPage=layout;
            BuildShell();
        }

        private Control BuildSource()
        {
            var source = AppTheme.Grid(1, 5);
            foreach (int height in new[] { 32, 25, 38, 43, 0 })
                source.RowStyles.Add(height == 0 ? new RowStyle(SizeType.Percent, 100) : new RowStyle(SizeType.Absolute, height));
            var title = AppTheme.Grid(2, 1);
            AppTheme.StyleButton(createArchive,false,true);
            createArchive.Click+=delegate {ChooseArchiveSource();};
            title.Controls.Add(createArchive,1,0);
            title.ColumnStyles.Add(new ColumnStyle(SizeType.Percent,100));
            title.ColumnStyles.Add(new ColumnStyle(SizeType.Absolute,126));

            title.Controls.Add(AppTheme.Label("打开压缩包", true), 0, 0);
            // Appearance and library actions live in the banner.
            source.Controls.Add(title, 0, 0);
            var hint = AppTheme.Label("双击预览文本和图片。多选可批量解压。");
            hint.ForeColor = AppTheme.Muted;
            source.Controls.Add(hint, 0, 1);
            source.Controls.Add(FieldRow(input, "压缩包", browse), 0, 2);

            summary.Text = "包内文件";
            summary.Font = new Font(Font, FontStyle.Bold);
            summary.Dock = DockStyle.Fill;
            summary.TextAlign = ContentAlignment.MiddleLeft;
            summary.AutoEllipsis = true;
            summary.Margin = new Padding(0, 8, 0, 0);
            var summaryRow = AppTheme.Grid(2, 1);
            summaryRow.ColumnStyles.Add(new ColumnStyle(SizeType.Percent, 100));
            summaryRow.ColumnStyles.Add(new ColumnStyle(SizeType.Absolute, 125));
            summaryRow.Controls.Add(summary, 0, 0);
            AppTheme.StyleButton(pickMembers, tinted: true);
            pickMembers.Dock = DockStyle.Fill;
            pickMembers.Margin = new Padding(0, 6, 0, 6);
            summaryRow.Controls.Add(pickMembers, 1, 0);
            source.Controls.Add(summaryRow, 0, 3);

            var preview = new Panel { Dock = DockStyle.Fill, Margin = new Padding(0), BackColor = AppTheme.Field };
            emptyPreview.Dock = DockStyle.Fill;
            emptyPreview.BackColor = AppTheme.Field;
            emptyPreview.TextAlign = ContentAlignment.MiddleCenter;
            emptyPreview.ForeColor = AppTheme.Muted;
            emptyPreview.Text = DropHint;
            emptyPreview.Cursor = Cursors.Hand;
            emptyPreview.AccessibleName = "点击选择或拖入压缩包";
            emptyPreview.Click += delegate { if (archive == null) browse.PerformClick(); };
            emptyPreview.MouseEnter += delegate { emptyPreview.BackColor=AppTheme.Tint; };
            emptyPreview.MouseLeave += delegate { emptyPreview.BackColor=AppTheme.Field; };
            emptyPreview.MouseDown += delegate { emptyPreview.BackColor=AppTheme.Border; };
            emptyPreview.MouseUp += delegate { emptyPreview.BackColor=AppTheme.Field; };

            entries.Columns.Add("文件名", 220);
            entries.Columns.Add("解压后大小", 86, HorizontalAlignment.Right);
            entries.Columns.Add("加密", 74);
            entries.Dock = DockStyle.Fill;
            entries.AccessibleName = "包内文件";
            entries.BorderStyle = BorderStyle.FixedSingle;
            AppTheme.StyleList(entries);
            entries.ItemActivate += delegate {
                if (operation == null && archive != null && entries.SelectedIndices.Count == 1)
                    FilePreview.Show(this, input.Text, archive.Items[entries.SelectedIndices[0]].Name, password.Text);
            };
            entries.Visible = false;
            entries.SizeChanged += delegate
            {
                entries.Columns[0].Width = Math.Max(80, entries.ClientSize.Width
                    - entries.Columns[1].Width - entries.Columns[2].Width
                    - SystemInformation.VerticalScrollBarWidth - 2);
            };
            preview.Controls.Add(entries);
            preview.Controls.Add(emptyPreview);
            source.Controls.Add(preview, 0, 4);
            return AppTheme.Card(source, new Padding(16, 12, 16, 16));
        }

        private Control BuildSettings()
        {
            var settings = AppTheme.Grid(1, 9);
            foreach (int height in new[] { 30, 25, 34, 25, 34, 44, 36, 0, 44 })
            {

                settings.RowStyles.Add(height == 0 ? new RowStyle(SizeType.Percent, 100) : new RowStyle(SizeType.Absolute, height));
            }
            var heading = AppTheme.Grid(2, 1);
            heading.ColumnStyles.Add(new ColumnStyle(SizeType.Percent, 100));
            heading.ColumnStyles.Add(new ColumnStyle(SizeType.Absolute, 100));
            heading.Controls.Add(AppTheme.Label("解压设置", true), 0, 0);
            AppTheme.StyleButton(queue, tinted: true);
            queue.Margin = new Padding(0);
            queue.Click += delegate { OpenQueue(new string[0]); };
            heading.Controls.Add(queue, 1, 0);
            settings.Controls.Add(heading, 0, 0);
            settings.Controls.Add(AppTheme.Label("输出目录"), 0, 1);
            settings.Controls.Add(FieldRow(destination, "输出目录", chooseDestination), 0, 2);
            settings.Controls.Add(passwordLabel, 0, 3);
            password.TextChanged += delegate {
                if (passwordLabel.Text == PasswordCaption) return;
                passwordLabel.Text = PasswordCaption;
                passwordLabel.ForeColor = AppTheme.Ink;
                if (status.Text == ArchivePasswordException.Hint) SetStatus(EncryptedHint);
            };
            settings.Controls.Add(FieldRow(password, "解压码", showPassword), 0, 4);
            AppTheme.StyleButton(advanced);
            advanced.Margin = new Padding(0, 7, 3, 3);
            advanced.Click += delegate { using (var dialog = new TransferSettingsDialog()) dialog.ShowDialog(this); };
            var tools = AppTheme.Grid(2, 1);
            tools.ColumnStyles.Add(new ColumnStyle(SizeType.Percent, 50));
            tools.ColumnStyles.Add(new ColumnStyle(SizeType.Percent, 50));
            organize.Margin = new Padding(3, 7, 0, 3);
            AppTheme.StyleButton(organize);
            organize.Click += delegate {
                try {
                    using (var dialog = new OrganizeDialog(input.Text + destination.Text))
                        if (dialog.ShowDialog(this) == DialogResult.OK) SetStatus("目录整理设置已保存。");
                } catch (Exception error) { SetStatus(error.Message, true); }
            };
            tools.Controls.Add(advanced, 0, 0);
            tools.Controls.Add(organize, 1, 0);
            settings.Controls.Add(tools, 0, 5);
            var checks = AppTheme.Grid(2, 1);
            checks.ColumnStyles.Add(new ColumnStyle(SizeType.Percent, 50));
            checks.ColumnStyles.Add(new ColumnStyle(SizeType.Percent, 50));
            AppTheme.StyleButton(verify);
            AppTheme.StyleButton(vault);
            verify.Margin = new Padding(0, 3, 3, 0);
            vault.Margin = new Padding(3, 3, 0, 0);
            verify.Click += async delegate { await CheckArchive("verify"); };
            vault.Click += delegate { ShowVault(); };
            checks.Controls.Add(verify, 0, 0);
            checks.Controls.Add(vault, 1, 0);
            settings.Controls.Add(checks, 0, 6);
            nested.Anchor = AnchorStyles.Left | AnchorStyles.Top;
            nested.Margin=new Padding(1,6,0,0);
            settings.Controls.Add(nested, 0, 7);
            AppTheme.StyleButton(extract, primary: true);
            extract.Font = new Font(Font, FontStyle.Bold);
            extract.Dock = DockStyle.Fill;
            extract.Margin = new Padding(0);
            settings.Controls.Add(extract, 0, 8);
            return AppTheme.Card(settings, new Padding(16, 12, 16, 16));
        }

        private Control BuildFooter()
        {
            var footer = AppTheme.Grid(4, 2);
            footer.ColumnStyles.Add(new ColumnStyle(SizeType.Percent, 100));
            foreach (Button button in new[] { cancel, openResult, packageVideo })
                footer.ColumnStyles.Add(new ColumnStyle(SizeType.Absolute, button.Width + 8));
            footer.RowStyles.Add(new RowStyle(SizeType.Percent, 100));
            footer.RowStyles.Add(new RowStyle(SizeType.Absolute, 9));
            status.Text = "等待选择文件";
            status.ForeColor = AppTheme.Muted;
            status.Dock = DockStyle.Fill;
            status.TextAlign = ContentAlignment.MiddleLeft;
            status.AutoEllipsis = true;
            status.Margin = new Padding(0, 0, 10, 0);
            footer.Controls.Add(status, 0, 0);
            progress.Dock = DockStyle.Fill;
            progress.Margin = new Padding(0, 0, 10, 0);
            footer.Controls.Add(progress, 0, 1);
            int column = 1;
            foreach (Button button in new[] { cancel, openResult, packageVideo })
            {
                AppTheme.StyleButton(button, tinted: button == packageVideo);
                button.Dock = DockStyle.Fill;
                button.Margin = new Padding(8, 4, 0, 4);
                footer.Controls.Add(button, column++, 0);
                footer.SetRowSpan(button, 2);
            }
            return AppTheme.Card(footer, new Padding(14, 9, 14, 9));
        }

        private static Control FieldRow(TextBox field, string caption, Control action)
        {
            var row = AppTheme.Grid(2, 1);
            row.ColumnStyles.Add(new ColumnStyle(SizeType.Percent, 100));
            row.ColumnStyles.Add(new ColumnStyle(SizeType.Absolute, 108));
            AppTheme.StyleField(field);
            field.AccessibleName = caption;
            field.BorderStyle=BorderStyle.None;
            var inset=AppTheme.Grid(1,1);
            inset.Dock=DockStyle.None;
            inset.Anchor=AnchorStyles.Left | AnchorStyles.Right;
            inset.Height=31;
            inset.Margin=new Padding(0,0,8,0);
            inset.Padding=new Padding(9,0,9,0);
            inset.Paint+=delegate(object sender,PaintEventArgs e) {
                if(inset.Height<4 || inset.Width<4) return;
                var bounds=Rectangle.Inflate(inset.ClientRectangle,-1,-1);
                e.Graphics.SmoothingMode=System.Drawing.Drawing2D.SmoothingMode.AntiAlias;
                using(var path=AppTheme.RoundRectangle(bounds,7*inset.DeviceDpi/96f))
                using(var brush=new SolidBrush(AppTheme.Field))
                using(var line=new Pen(field.Focused?AppTheme.Accent:AppTheme.Border,field.Focused?2:1)) {
                    e.Graphics.FillPath(brush,path);
                    e.Graphics.DrawPath(line,path);
                }
            };
            field.GotFocus+=delegate {inset.Invalidate();};
            field.LostFocus+=delegate {inset.Invalidate();};
            inset.Click+=delegate {field.Focus();};
            field.Anchor=AnchorStyles.Left | AnchorStyles.Right;
            field.Margin=Padding.Empty;
            inset.Controls.Add(field,0,0);
            row.Controls.Add(inset,0,0);
            var button = action as Button;
            if (button != null) AppTheme.StyleButton(button, primary: caption == "压缩包");
            action.Anchor = AnchorStyles.Left | AnchorStyles.Right;
            action.Height = 33;
            action.Margin = new Padding(0);
            row.Controls.Add(action, 1, 0);
            return row;
        }

        private void OpenQueue(string[] paths)
        {
            EnsureQueue(paths);
            Navigate(4);
        }

        private void EnsureQueue(string[] paths)
        {
            if (batch == null || batch.IsDisposed)
            {
                string output = Directory.Exists(destination.Text) ? destination.Text :
                    paths.Length > 0 ? Path.GetDirectoryName(paths[0]) : Environment.GetFolderPath(Environment.SpecialFolder.MyDocuments);
                batch = new BatchDialog(paths, output);
                batch.Visible=false;
                pages.Controls.Add(batch);
            }
            else if(paths.Length>0) batch.Append(paths);
        }

        private void ShowVault()
        {
            var menu = new ContextMenuStrip();
            bool encrypted = archive != null && archive.Encrypted && !archive.Unsupported;
            menu.Items.Add("匹配并填入本包解压码", null, async delegate { await CheckArchive("read"); }).Enabled = encrypted;
            menu.Items.Add("校验并保存本包解压码", null, async delegate { await CheckArchive("save"); }).Enabled = encrypted;
            menu.Items.Add("忘记本包解压码", null, async delegate { await CheckArchive("forget"); }).Enabled = encrypted;
            menu.Items.Add("清空本机密码本…", null, delegate {
                if (MessageBox.Show(this, "删除当前 Windows 用户保存的所有解压码？", "本地密码本", MessageBoxButtons.OKCancel) != DialogResult.OK) return;
                try { LocalVault.User.Clear(); password.Clear(); SetStatus("密码本已清空。"); }
                catch (Exception ex) { SetStatus(ex.Message, true); }
            });
            menu.Items.Add("仅匹配内容相同的压缩包 · 当前用户加密").Enabled = false;
            menu.Closed += delegate { if (IsHandleCreated) BeginInvoke((Action)menu.Dispose); };
            menu.Show(vault, new Point(0, vault.Height));
        }

        private async Task CheckArchive(string action)
        {
            if (operation != null || archive == null) return;
            string path = input.Text, code = password.Text;
            bool verifyAll = action == "verify" || action == "save";
            if (verifyAll && archive.Encrypted && code.Length == 0)
            { SetStatus("请先填写解压码。", true); password.Focus(); return; }
            bool wrongCode = false;
            var current = BeginWork(verifyAll ? "正在检测整包完整性…" : "正在匹配文件内容…", true);
            IProgress<int> meter = new Progress<int>(n => {
                if (operation != current || n == 100 || current.IsCancellationRequested) return;
                progress.Style = ProgressBarStyle.Continuous;
                progress.Value = n;
                shell.Show(this,n);
                SetStatus("正在检测整包完整性 " + n + "%");
            });
            try
            {
                string found = null;
                int count = 0;
                await Task.Run(() => {
                    if (verifyAll) count = ArchiveReader.VerifyAll(path, code, meter, current.Token);
                    if (action == "verify") return;
                    string id = LocalVault.Identity(path, current.Token);
                    current.Token.ThrowIfCancellationRequested();
                    if (action == "save") LocalVault.User.Save(id,code);
                    else if (action == "forget") LocalVault.User.Forget(id);
                    else found = LocalVault.User.Read(id);
                }, current.Token);
                if (action == "read" && found != null) { showPassword.Checked = false; password.Text = found; }
                if (action == "forget") password.Clear();
                SetStatus(action == "verify" ? "整包检测通过，共 " + count + " 项。未写出文件。" :
                    action == "save" ? "整包检测通过，解压码已加密保存。" :
                    action == "forget" ? "已忘记本包解压码。" :
                    found == null ? "本机没有匹配的解压码。" : "已填入本包解压码。");
            }
            catch (OperationCanceledException) { SetStatus("已取消。"); }
            catch (ArchivePasswordException) { wrongCode = true; }
            catch (Exception ex) { SetStatus("操作失败。 " + ex.Message, true); }
            finally { EndWork(current); }
            if (wrongCode) WrongCode();
        }

        private async Task OpenFiles(string[] files)
        {
            if (operation != null) return;
            Navigate(1);
            if (files.Length > 1)
            {
                var current = BeginWork("正在检查分卷…", true);
                try { files = await Task.Run(() => VolumeSet.Group(files, current.Token), current.Token); }
                catch (OperationCanceledException) { SetStatus("已取消识别。"); return; }
                catch (Exception error) { ResetArchive(); SetStatus(error.Message, true); return; }
                finally { EndWork(current); }
                if (IsDisposed) return;
            }
            if (files.Length == 1)
            {
                await LoadFile(files[0]);
                return;
            }
            OpenQueue(files);
        }

        private void ResetArchive()
        {
            input.Clear();
            password.Clear();
            showPassword.Checked = false;
            archive = null;
            selection = null;
            result = null;
            entries.Items.Clear();
            summary.Text = "包内文件";
            emptyPreview.Text = DropHint;
            emptyPreview.Visible = true;
            entries.Visible = false;
        }

        private async Task LoadFile(string path)
        {
            if (operation != null) return;
            Navigate(1);
            ResetArchive();
            if (!File.Exists(path))
            {
                UpdateControls();
                SetStatus("无法读取这个文件。请选择一个可访问的文件。", true);
                return;
            }

            input.Text = Path.GetFullPath(path);
            destination.Text = Path.GetDirectoryName(input.Text);
            var current = BeginWork("正在识别压缩包…", true);
            CancellationToken token = current.Token;
            try
            {
                archive = await Task.Run(() => {
                    path = VolumeSet.Find(path, null, token).Lead;
                    using (var source = File.OpenRead(path))
                        return ArchiveReader.ReadPackage(source, null, token);
                }, token);
                input.Text = path;
                ShowItems(archive);
                int risky = archive.Items.Count(i => !i.Directory && ExtractionOptions.Runnable(i.Name));
                if (risky > 0) summary.Text += " · " + risky + " 个可执行项";
                SetStatus((risky > 0 ? "含程序或脚本，请核对来源。 " : "") + ArchiveReader.FormatHint(path, archive) + (archive.Unsupported ? "包内有暂不支持的加密、压缩方式或链接。"
                    : archive.Encrypted ? EncryptedHint
                    : GamePlan.Risky(path) ? "路径较长或含特殊字符，可在「整理与历史」启用英文路径。"
                    : "请选择输出目录，然后点击「解压」。"), archive.Unsupported);
            }
            catch (OperationCanceledException) { SetStatus("已取消识别。"); }
            catch (Exception error) { SetStatus(error.Message, true); }
            finally { EndWork(current); }
            if (!IsDisposed && archive != null && archive.Encrypted && !archive.Unsupported)
                password.Focus();
        }

        private async Task SelectMembers()
        {
            if (archive == null || operation != null) return;
            if (archive.HiddenDirectory)
            {
                string path = input.Text, secret = password.Text;
                if (secret.Length == 0) { SetStatus("请输入解压码以查看加密目录。", true); password.Focus(); return; }
                bool wrongCode = false;
                var current = BeginWork("正在读取加密目录…", true);
                try
                {
                    archive = await Task.Run(() =>
                    {
                        using (var source = File.OpenRead(path))
                            return ArchiveReader.ReadPackage(source, secret, current.Token);
                    }, current.Token);
                    ShowItems(archive);
                }
                catch (ArchivePasswordException) { wrongCode = true; }
                catch (Exception error) { SetStatus(error.Message, true); return; }
                finally { EndWork(current); }
                if (wrongCode) { WrongCode(); return; }
            }
            if (IsDisposed || archive.HiddenDirectory || archive.Unsupported) return;
            using (var picker = new MemberPicker(archive, selection))
            {
                picker.Preview = name => FilePreview.Show(picker, input.Text, name, password.Text);
                if (picker.ShowDialog(this) != DialogResult.OK) return;
                selection = picker.Selected.Count == archive.Items.Count ? null : picker.Selected;
                summary.Text = "已选 " + picker.Selected.Count + " 项 · " + FormatSize(archive.Items.Where(i => picker.Selected.Contains(i.Name)).Sum(i => i.Size));
                SetStatus("点击「解压」提取勾选的内容。");
            }
        }

        private void ShowItems(ZipPackage package)
        {
            if (package.HiddenDirectory)
            {
                summary.Text = package.Format + " · 文件列表已加密";
                emptyPreview.Text = "提供正确的解压码后可提取文件";
                return;
            }
            const int previewLimit = 2000;
            emptyPreview.Visible = false;
            entries.Visible = true;
            int previewCount = Math.Min(previewLimit, package.Items.Count);
            summary.Text = package.Format + "   ·   " + package.Items.Count.ToString("N0")
                + " 项   ·   " + FormatSize(package.TotalSize)
                + (package.Items.Count > previewLimit ? "   ·   显示前 " + previewLimit.ToString("N0") + " 项" : "");
            entries.BeginUpdate();
            try
            {
                for (int i = 0; i < previewCount; i++)
                {
                    ZipItem item = package.Items[i];
                    var row = new ListViewItem(item.Name);
                    row.SubItems.Add(item.Directory ? "文件夹" : FormatSize(item.Size));
                    row.SubItems.Add(item.KeyBytes != 0 ? "AES-" + (item.KeyBytes * 8)
                        : item.Encrypted ? "其他加密" : "—");
                    entries.Items.Add(row);
                }
            }
            finally { entries.EndUpdate(); }
        }


        private async Task ExtractFile()
        {
            if (operation != null || archive == null || archive.Unsupported) return;
            var options = ExtractionOptions.ForUser(nested.Checked);
            options.Selection = selection;
            bool needsCode = archive.Encrypted && (selection == null ||
                archive.Items.Any(item => selection.Contains(item.Name) && item.Encrypted));
            if (needsCode && password.Text.Length == 0)
            {
                SetStatus("请输入压缩包密码。", true);
                password.Focus();
                return;
            }
            string path = input.Text;
            string output = destination.Text;
            string secret = archive.Encrypted ? password.Text : null;
            result = null;
            gate = new PauseGate();
            if (GameTools.Get("Float") == "1") ShowFloat();
            var current = BeginWork("正在解压…", false);
            shell.Show(this, 0);
            CancellationToken token = current.Token;
            IProgress<int> updates = new TransferProgress((percent, detail) =>
            {
                if (operation != current || current.IsCancellationRequested || gate.Paused) return;
                shell.Show(this, percent);
                if (progress.Style == ProgressBarStyle.Marquee)
                    progress.Style = ProgressBarStyle.Continuous;
                progress.Value = percent;
                if (percent < 100) SetStatus(detail);
            }) { Gate = gate };
            bool wrongPassword = false;
            try
            {
                result = await Task.Run(() => ArchiveReader.ExtractWithOptions(path, output, secret, updates, token, false, options), token);
                {
                    progress.Value = 100;
                    GameSettings.Record(path, result, options.Launcher);
                    int added=options.HasRunnable ? await GameLibrary.ImportExtracted(result) : 0;
                    SetStatus("解压完成。" + (added>0?"已入库 "+added+" 款游戏。":"")+options.Summary() + " 已保存到 " + result);
                    if (options.Launcher != null && !closeAfterOperation)
                        MessageBox.Show(this, "可能的启动程序\n" + options.Launcher + "\n\n已保存到 " + result +
                            "\n仅按文件名识别，请确认来源后再自行打开。", "解压完成");
                    password.Clear();
                    showPassword.Checked = false;
                }
            }
            catch (ArchivePasswordException) { wrongPassword = true; }
            catch (OperationCanceledException) { SetStatus("已取消解压。" + (PublicTransfers.Current.Mode == PublicTransfers.Fast ? "" : "如已建立断点，可用原设置重试。")); }
            catch (Exception error) { SetStatus("解压失败。 " + error.Message, true); }
            finally { EndWork(current); }
            if (wrongPassword) WrongCode();
        }

        private void WrongCode()
        {
            if (IsDisposed || closeAfterOperation) return;
            if (InvokeRequired) { Invoke((Action)WrongCode); return; }
            showPassword.Checked = false;
            passwordLabel.Text = "解压码错误，请重新输入";
            passwordLabel.ForeColor = AppTheme.Error;
            SetStatus(ArchivePasswordException.Hint, true);
            PromptWrongCode(this, password);
        }

        internal static void PromptWrongCode(Control owner, TextBox field)
        {
            if (owner.IsDisposed || !owner.Visible) return;
            if (owner.InvokeRequired) {
                owner.Invoke((Action)(() => PromptWrongCode(owner, field)));
                return;
            }
            using (var dialog = new Form {
                Text = "解压码错误", StartPosition = FormStartPosition.CenterParent,
                ClientSize = new Size(400, 156), FormBorderStyle = FormBorderStyle.FixedDialog,
                MaximizeBox = false, MinimizeBox = false, ShowInTaskbar = false,
                Font = owner.Font, BackColor = AppTheme.Canvas, ForeColor = AppTheme.Ink
            }) {
                var body = Rows(38, 42, 52);
                body.Padding = new Padding(18, 10, 18, 10);
                var title = AppTheme.Label("解压码错误", true);
                title.ForeColor = AppTheme.Error;
                body.Controls.Add(title, 0, 0);
                body.Controls.Add(AppTheme.Label("请检查大小写以及开头或结尾是否多了空格。"), 0, 1);
                var retry = LinkButton("重新输入", () => dialog.DialogResult = DialogResult.OK, true);
                body.Controls.Add(retry, 0, 2);
                dialog.AcceptButton = retry;
                dialog.Controls.Add(body);
                dialog.ShowDialog(owner);
            }
            if (!field.IsDisposed && field.Enabled) {
                field.Focus();
                field.SelectAll();
            }
        }

        private CancellationTokenSource BeginWork(string message, bool indeterminate)
        {
            var current = new CancellationTokenSource();
            operation = current;
            progress.Value = 0;
            progress.Style = indeterminate ? ProgressBarStyle.Marquee : ProgressBarStyle.Continuous;
            SetStatus(message);
            UpdateControls();
            return current;
        }

        private void EndWork(CancellationTokenSource current)
        {
            shell.Show(this, -1);
            if (floating != null) { floating.Close(); floating = null; }
            operation = null;
            gate = null;
            current.Dispose();
            progress.Style = ProgressBarStyle.Continuous;
            if (result == null) progress.Value = 0;
            UpdateControls();
            if (closeAfterOperation) Close();
        }

        private void RequestCancel()
        {
            if (operation == null || operation.IsCancellationRequested) return;
            operation.Cancel();
            if (gate != null) { gate.Set(false); openResult.Enabled = false; }
            cancel.Enabled = false;
            SetStatus("正在取消…");
        }

        private void UpdateControls()
        {
            bool ready = operation == null;
            RefreshSettings();
            foreach(var shortcut in navigation) shortcut.Enabled=ready;
            createArchive.Enabled = browse.Enabled = ready;
            pickMembers.Enabled = ready && archive != null && !archive.Unsupported;
            nested.Enabled = ready;
            advanced.Enabled = ready;
            organize.Enabled = ready;
            packageVideo.Enabled = ready;
            chooseDestination.Enabled = ready && archive != null;
            password.Enabled = ready && archive != null && archive.Encrypted && !archive.Unsupported;
            showPassword.Enabled = password.Enabled;
            AppTheme.EnablePrimary(extract, ready && archive != null && !archive.Unsupported);
            cancel.Enabled = !ready;
            verify.Enabled = ready && archive != null && !archive.Unsupported;
            vault.Enabled = ready;
            queue.Enabled = ready;
            library.Enabled = tools.Enabled = ready;
            openResult.Text = gate == null ? "打开结果" : "暂停";
            openResult.Enabled = gate != null || ready && result != null;
        }

        private void SetStatus(string message, bool error = false)
        {
            status.Text = message;
            status.ForeColor = error ? AppTheme.Error : AppTheme.Muted;
            status.AccessibleDescription = message;
            if(settingsNote!=null) {settingsNote.Text=message;settingsNote.ForeColor=status.ForeColor;}
            if (floating != null && !floating.IsDisposed) { miniText.Text=message; miniBar.Value=progress.Value; }
        }

        internal static string FormatSize(long bytes)
        {
            if (bytes < 1024) return bytes + " B";
            double amount = bytes;
            foreach (string unit in new[] { "KiB", "MiB", "GiB", "TiB" })
            {
                amount /= 1024;
                if (amount < 1024 || unit == "TiB") return amount.ToString("0.##") + " " + unit;
            }
            return bytes.ToString("N0") + " B";
        }
    }
}
