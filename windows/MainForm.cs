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
[assembly: System.Reflection.AssemblyVersion("1.17.0.0")]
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
            Application.Run(new MainForm(args.Length == 1 ? args[0] : null));
        }
    }

    internal sealed class MainForm : Form
    {

        private readonly TextBox input = new TextBox { ReadOnly = true };
        private readonly TextBox destination = new TextBox { ReadOnly = true };
        private readonly TextBox password = new TextBox { UseSystemPasswordChar = true };
        private readonly CheckBox showPassword = new CheckBox { Text = "显示密码", AutoSize = true };
        private readonly Button browse = new Button { Text = "选择文件…" };
        private readonly Button chooseDestination = new Button { Text = "选择目录…" };
        private readonly Button extract = new Button { Text = "解压", Width = 106 };
        private readonly Button cancel = new Button { Text = "取消", Width = 86 };
        private readonly Button openResult = new Button { Text = "打开结果", Width = 106 };
        private readonly Button packageVideo = new Button { Text = "封装成视频…", Width = 132 };
        private readonly Label summary = new Label();
        private readonly Label emptyPreview = new Label();
        private readonly Label status = new Label();
        private readonly ProgressBar progress = new ProgressBar { Maximum = 100 };
        private readonly ListView entries = new ListView
        {
            View = View.Details, FullRowSelect = true, HideSelection = false, MultiSelect = false
        };
        private ZipPackage archive;
        private HashSet<string> selection;
        private readonly Button pickMembers = new Button { Text = "目录树与选择…" };
        private readonly Button organize = new Button { Text = "整理与历史", Dock = DockStyle.Fill };
        private readonly Button advanced = new Button { Text = "高级设置", Dock = DockStyle.Fill };
        private readonly CheckBox nested = new CheckBox { Text = "自动解压内层包（视频沿用本次解压码）", AutoSize = true };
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
            ClientSize = new Size(900, 600);
            MinimumSize = new Size(760, 604);
            StartPosition = FormStartPosition.CenterScreen;
            AutoScaleMode = AutoScaleMode.Dpi;
            AllowDrop = true;

            Icon = Icon.ExtractAssociatedIcon(typeof(MainForm).Assembly.Location);
            BuildWorkspace();
            pickMembers.Click += async delegate { await SelectMembers(); };

            browse.Click += async delegate
            {
                using (var dialog = new OpenFileDialog())
                {
                    dialog.Title = "选择要识别的文件";
                    dialog.Multiselect = true;
                    dialog.Filter = "压缩包和 MP4|*.zip;*.rar;*.7z;*.mp4;*.001;*.z01|所有文件|*.*";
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
            packageVideo.Click += delegate
            {
                bool videoSelected = archive == null
                    ? string.Equals(Path.GetExtension(input.Text), ".mp4", StringComparison.OrdinalIgnoreCase)
                    : archive.IsMp4;
                string currentFile = !videoSelected && File.Exists(input.Text) ? input.Text : null;
                string currentVideo = videoSelected ? input.Text : null;
                using (var dialog = new VideoPackageDialog(currentFile, currentVideo))
                    dialog.ShowDialog(this);
            };
            cancel.Click += delegate { RequestCancel(); };
            openResult.Click += delegate
            {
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
                if (operation == null) return;
                e.Cancel = true;
                closeAfterOperation = true;
                RequestCancel();
            };
            if (!string.IsNullOrEmpty(initialPath))
                Shown += async delegate { await LoadFile(initialPath); };

            UpdateControls();
        }

        private void BuildWorkspace()
        {
            var layout = AppTheme.Grid(1, 5);
            layout.Padding = new Padding(20, 18, 20, 18);
            foreach (int height in new[] { 98, 14, 0, 14, 66 })
                layout.RowStyles.Add(height == 0 ? new RowStyle(SizeType.Percent, 100) : new RowStyle(SizeType.Absolute, height));
            layout.Controls.Add(AppTheme.Banner("解读", "识别 ZIP、RAR、7z 和封装为 MP4 的压缩包"), 0, 0);

            var workspace = AppTheme.Grid(3, 1);
            workspace.ColumnStyles.Add(new ColumnStyle(SizeType.Percent, 56));
            workspace.ColumnStyles.Add(new ColumnStyle(SizeType.Absolute, 14));
            workspace.ColumnStyles.Add(new ColumnStyle(SizeType.Percent, 44));
            workspace.Controls.Add(BuildSource(), 0, 0);
            workspace.Controls.Add(BuildSettings(), 2, 0);
            layout.Controls.Add(workspace, 0, 2);
            layout.Controls.Add(BuildFooter(), 0, 4);
            Controls.Add(layout);
            AcceptButton = extract;
        }

        private Control BuildSource()
        {
            var source = AppTheme.Grid(1, 5);
            foreach (int height in new[] { 32, 25, 38, 43, 0 })
                source.RowStyles.Add(height == 0 ? new RowStyle(SizeType.Percent, 100) : new RowStyle(SizeType.Absolute, height));
            var title = AppTheme.Grid(2, 1);
            title.ColumnStyles.Add(new ColumnStyle(SizeType.Percent, 100));
            title.ColumnStyles.Add(new ColumnStyle(SizeType.Absolute, 100));
            title.Controls.Add(AppTheme.Label("打开压缩包", true), 0, 0);
            var theme = new Button { Text = AppTheme.Dark ? "浅色模式" : "深色模式", Dock = DockStyle.Fill, Margin = new Padding(0) };
            AppTheme.StyleButton(theme, tinted: true);
            theme.Click += delegate
            {
                AppTheme.Toggle(this);
                theme.Text = AppTheme.Dark ? "浅色模式" : "深色模式";
                UpdateControls();
            };
            title.Controls.Add(theme, 1, 0);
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
            emptyPreview.TextAlign = ContentAlignment.MiddleCenter;
            emptyPreview.ForeColor = AppTheme.Muted;
            emptyPreview.Text = "选择文件后可预览包内内容";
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
            foreach (int height in new[] { 30, 25, 34, 25, 34, 43, 35, 0, 42 })
            {
                int row = settings.RowStyles.Count;
                if (row == 6) { settings.RowStyles.Add(new RowStyle(SizeType.Absolute, 0)); continue; }
                settings.RowStyles.Add(height == 0 ? new RowStyle(SizeType.Percent, 100) : new RowStyle(SizeType.Absolute, height));
            }
            settings.Controls.Add(AppTheme.Label("解压设置", true), 0, 0);
            settings.Controls.Add(AppTheme.Label("输出目录"), 0, 1);
            settings.Controls.Add(FieldRow(destination, "输出目录", chooseDestination), 0, 2);
            settings.Controls.Add(AppTheme.Label("解压码（加密时填写）"), 0, 3);
            settings.Controls.Add(FieldRow(password, "解压码", showPassword), 0, 4);
            AppTheme.StyleButton(advanced, tinted: true);
            advanced.Margin = new Padding(0, 8, 0, 2);
            advanced.Click += delegate { using (var dialog = new TransferSettingsDialog()) dialog.ShowDialog(this); };
            var tools = AppTheme.Grid(2, 1);
            tools.ColumnStyles.Add(new ColumnStyle(SizeType.Percent, 50));
            tools.ColumnStyles.Add(new ColumnStyle(SizeType.Percent, 50));
            organize.Margin = new Padding(4, 8, 0, 2);
            AppTheme.StyleButton(organize, tinted: true);
            organize.Click += delegate {
                try {
                    using (var dialog = new OrganizeDialog(input.Text + destination.Text))
                        if (dialog.ShowDialog(this) == DialogResult.OK) SetStatus("目录整理设置已保存。");
                } catch (Exception error) { SetStatus(error.Message, true); }
            };
            tools.Controls.Add(advanced, 0, 0);
            tools.Controls.Add(organize, 1, 0);
            settings.Controls.Add(tools, 0, 5);
            nested.Anchor = AnchorStyles.Left;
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
            field.Anchor = AnchorStyles.Left | AnchorStyles.Right;
            field.Margin = new Padding(0, 0, 8, 0);
            row.Controls.Add(field, 0, 0);
            var button = action as Button;
            if (button != null) AppTheme.StyleButton(button, tinted: caption == "压缩包");
            action.Anchor = AnchorStyles.Left | AnchorStyles.Right;
            action.Height = 33;
            action.Margin = new Padding(0);
            row.Controls.Add(action, 1, 0);
            return row;
        }

        private async Task OpenFiles(string[] files)
        {
            if (operation != null) return;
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
            string output = Directory.Exists(destination.Text) ? destination.Text : Path.GetDirectoryName(files[0]);
            using (var dialog = new BatchDialog(files, output))
                dialog.ShowDialog(this);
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
            emptyPreview.Text = "选择文件后可预览包内内容";
            emptyPreview.Visible = true;
            entries.Visible = false;
        }

        private async Task LoadFile(string path)
        {
            if (operation != null) return;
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
                SetStatus(archive.Unsupported ? "包内有暂不支持的加密、压缩方式或链接。"
                    : archive.Encrypted ? EncryptedHint
                    : GamePlan.Risky(path) ? "路径较长或含特殊字符，可在「整理与历史」启用英文路径。"
                    : "请选择输出目录，然后点击「解压」。", archive.Unsupported);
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
                catch (Exception error) { SetStatus(error.Message, true); return; }
                finally { EndWork(current); }
            }
            if (IsDisposed || archive.HiddenDirectory || archive.Unsupported) return;
            using (var picker = new MemberPicker(archive, selection))
            {
                picker.Preview = name => FilePreview.Show(picker, input.Text, name, password.Text);
                if (picker.ShowDialog(this) != DialogResult.OK) return;
                selection = picker.Selected.Count == archive.Items.Count ? null : picker.Selected;
                summary.Text = "已选 " + picker.Selected.Count + " / " + archive.Items.Count + " 项";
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
            var current = BeginWork("正在解压…", false);
            CancellationToken token = current.Token;
            IProgress<int> updates = new TransferProgress((percent, detail) =>
            {
                if (operation != current || current.IsCancellationRequested) return;
                if (progress.Style == ProgressBarStyle.Marquee)
                    progress.Style = ProgressBarStyle.Continuous;
                progress.Value = percent;
                if (percent < 100) SetStatus(detail);
            });
            bool wrongPassword = false;
            try
            {
                result = await Task.Run(() => ArchiveReader.ExtractWithOptions(path, output, secret, updates, token, false, options), token);
                {
                    progress.Value = 100;
                    GameSettings.Record(path, result, options.Launcher);
                    SetStatus("解压完成。" + options.Summary() + " 已保存到 " + result);
                    if (options.Launcher != null && !closeAfterOperation)
                        MessageBox.Show(this, "可能的启动程序\n" + options.Launcher + "\n\n已保存到 " + result +
                            "\n仅按文件名识别，请确认来源后再自行打开。", "解压完成");
                    password.Clear();
                    showPassword.Checked = false;
                }
            }
            catch (ArchivePasswordException error)
            {
                wrongPassword = true;
                SetStatus(error.Message, true);
            }
            catch (OperationCanceledException) { SetStatus("已取消解压。" + (PublicTransfers.Current.Mode == PublicTransfers.Fast ? "" : "如已建立断点，可用原设置重试。")); }
            catch (Exception error) { SetStatus("解压失败。 " + error.Message, true); }
            finally { EndWork(current); }
            if (wrongPassword && !IsDisposed)
            {
                password.Focus();
                password.SelectAll();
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
            operation = null;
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
            cancel.Enabled = false;
            SetStatus("正在取消…");
        }

        private void UpdateControls()
        {
            bool ready = operation == null;
            browse.Enabled = ready;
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
            openResult.Enabled = ready && result != null;
        }

        private void SetStatus(string message, bool error = false)
        {
            status.Text = message;
            status.ForeColor = error ? AppTheme.Error : AppTheme.Muted;
            status.AccessibleDescription = message;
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
