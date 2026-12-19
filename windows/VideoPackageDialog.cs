using System;
using System.Diagnostics;
using System.Collections.Generic;
using System.Linq;
using System.Drawing;
using System.IO;
using System.Threading;
using System.Threading.Tasks;
using System.Windows.Forms;

namespace DirectUnzip
{
    internal sealed class VideoPackageDialog : Form
    {
        private readonly TextBox sourcePath = new TextBox { ReadOnly = true };
        private readonly TextBox coverPath = new TextBox { ReadOnly = true };
        private readonly TextBox outputPath = new TextBox { ReadOnly = true };
        private readonly TextBox password = new TextBox { UseSystemPasswordChar = true };
        private readonly CheckBox showPassword = new CheckBox { Text = "显示解压码", AutoSize = true };
        private readonly Button pickSource = new Button { Text = "选择文件…" };
        private readonly Button pickSourceFolder = new Button { Text = "选择文件夹…" };
        private readonly Button pickCover = new Button { Text = "选择视频…" };
        private readonly Button pickOutput = new Button { Text = "另存为…" };
        private readonly Button generate = new Button { Text = "生成视频", Width = 106 };
        private readonly Button verify = new Button { Text = "验证封装", Width = 96 };
        private readonly Button close = new Button { Text = "关闭", Width = 82 };
        private readonly Button openFolder = new Button { Text = "打开输出目录", Width = 122 };
        private readonly Label status = new Label();
        private readonly ProgressBar progress = new ProgressBar { Maximum = 100 };
        private CancellationTokenSource operation;
        private bool closeAfterOperation;
        private string result;
        private readonly List<string> inputs = new List<string>();
        private readonly List<string> videos = new List<string>();
        private readonly CheckBox separate = new CheckBox { Text = "分别生成视频", AutoSize = true };
        private readonly Button clear = new Button { Text = "清空来源", Width = 94 };
        private string verificationCode;

        internal VideoPackageDialog(string initialSource, string initialVideo)
        {
            Text = "封装成视频";
            Font = new Font("Microsoft YaHei UI", 9);
            BackColor = AppTheme.Canvas;
            ForeColor = AppTheme.Ink;
            ClientSize = new Size(745, 480);
            MinimumSize = new Size(610, 490);
            StartPosition = FormStartPosition.CenterParent;
            AutoScaleMode = AutoScaleMode.Dpi;
            MinimizeBox = false;
            ShowInTaskbar = false;
            if (!string.IsNullOrEmpty(initialSource)) inputs.Add(initialSource);
            sourcePath.Text = initialSource ?? "";
            coverPath.Text = initialVideo ?? "";
            if (!string.IsNullOrEmpty(initialSource)) PickDefaultOutput();

            var frame = AppTheme.Grid(1, 3);
            frame.Padding = new Padding(18, 14, 18, 14);
            frame.RowStyles.Add(new RowStyle(SizeType.Absolute, 86));
            frame.RowStyles.Add(new RowStyle(SizeType.Absolute, 12));
            frame.RowStyles.Add(new RowStyle(SizeType.Percent, 100));
            frame.Controls.Add(AppTheme.Banner("封装成视频", "用 MP4 保留封面画面和声音，封装文件或整份文件夹"), 0, 0);
            Controls.Add(frame);

            var layout = AppTheme.Grid(3, 8);
            layout.ColumnStyles.Add(new ColumnStyle(SizeType.Absolute, 79));
            layout.ColumnStyles.Add(new ColumnStyle(SizeType.Percent, 100));
            layout.ColumnStyles.Add(new ColumnStyle(SizeType.Absolute, 208));
            foreach (int height in new[] { 41, 40, 41, 41, 41, 0, 10, 44 })
            {
                layout.RowStyles.Add(height == 0 ? new RowStyle(SizeType.Percent, 100) : new RowStyle(SizeType.Absolute, height));
            }
            frame.Controls.Add(AppTheme.Card(layout, new Padding(14, 10, 14, 9)), 0, 2);
            var sources = AppTheme.Grid(2, 1);
            sources.ColumnStyles.Add(new ColumnStyle(SizeType.Percent, 48));
            sources.ColumnStyles.Add(new ColumnStyle(SizeType.Percent, 52));
            pickSource.Dock = DockStyle.Fill;
            pickSourceFolder.Dock = DockStyle.Fill;
            pickSource.Margin = new Padding(0, 0, 4, 0);
            pickSourceFolder.Margin = new Padding(4, 0, 0, 0);
            sources.Controls.Add(pickSource, 0, 0);
            sources.Controls.Add(pickSourceFolder, 1, 0);
            foreach (Button button in new[] { pickSource, pickSourceFolder, pickCover, pickOutput }) AppTheme.StyleButton(button);
            AddField(layout, 0, "封装来源", sourcePath, sources);
            var modes = new FlowLayoutPanel { Dock = DockStyle.Fill, Margin = new Padding(0), WrapContents = false };
            modes.Controls.Add(separate);
            separate.Margin = new Padding(2, 8, 16, 0);
            AppTheme.StyleButton(clear);
            clear.Height = 30;
            modes.Controls.Add(clear);
            var hint = AppTheme.Label("可多选文件或逐次添加文件夹");
            hint.Dock = DockStyle.None;
            hint.AutoSize = true;
            hint.Margin = new Padding(12, 9, 0, 0);
            hint.ForeColor = AppTheme.Muted;
            modes.Controls.Add(hint);
            AddWide(layout, modes, 1);
            AddField(layout, 2, "封面视频", coverPath, pickCover);
            AddField(layout, 3, "保存为", outputPath, pickOutput);
            AddField(layout, 4, "解压码", password, showPassword);
            status.Dock = DockStyle.Fill;
            status.TextAlign = ContentAlignment.MiddleLeft;
            status.AutoEllipsis = true;
            AddWide(layout, status, 5);
            progress.Dock = DockStyle.Fill;
            progress.Margin = new Padding(0);
            AddWide(layout, progress, 6);
            var actions = new FlowLayoutPanel
            {
                Dock = DockStyle.Fill, FlowDirection = FlowDirection.RightToLeft, WrapContents = false,
                Margin = new Padding(0)
            };
            foreach (Button action in new[] { generate, verify, close, openFolder })
            {
                AppTheme.StyleButton(action, primary: action == generate);
                action.Height = 34;
                action.Margin = new Padding(7, 5, 0, 0);
                actions.Controls.Add(action);
            }
            AddWide(layout, actions, 7);
            AcceptButton = generate;
            CancelButton = close;
            close.DialogResult = DialogResult.None;

            separate.CheckedChanged += delegate { RefreshSources(); };
            clear.Click += delegate { inputs.Clear(); RefreshSources(); };
            pickSource.Click += delegate
            {
                using (var dialog = new OpenFileDialog())
                {
                    dialog.Title = "选择要封装的文件";
                    dialog.Multiselect = true;
                    dialog.Filter = "所有文件|*.*";
                    if (dialog.ShowDialog(this) != DialogResult.OK) return;
                    foreach (string file in dialog.FileNames)
                        if (!inputs.Contains(file, StringComparer.OrdinalIgnoreCase)) inputs.Add(file);
                    RefreshSources();
                }
            };
            pickSourceFolder.Click += delegate
            {
                using (var dialog = new FolderBrowserDialog())
                {
                    dialog.Description = "选择要封装的文件夹";
                    dialog.ShowNewFolderButton = false;
                    if (dialog.ShowDialog(this) != DialogResult.OK) return;
                    if (!inputs.Contains(dialog.SelectedPath, StringComparer.OrdinalIgnoreCase)) inputs.Add(dialog.SelectedPath);
                    RefreshSources();
                }
            };
            pickCover.Click += delegate
            {
                using (var dialog = new OpenFileDialog())
                {
                    dialog.Title = "选择要保留画面和声音的 MP4";
                    dialog.Filter = "MP4 视频|*.mp4|所有文件|*.*";
                    if (dialog.ShowDialog(this) != DialogResult.OK) return;
                    coverPath.Text = dialog.FileName;
                    ResetResult();
                }
            };
            pickOutput.Click += delegate
            {
                if (separate.Checked)
                {
                    using (var picker = new FolderBrowserDialog { SelectedPath = outputPath.Text })
                        if (picker.ShowDialog(this) == DialogResult.OK) { outputPath.Text = picker.SelectedPath; ResetResult(); }
                    return;
                }
                using (var dialog = new SaveFileDialog())
                {
                    dialog.Title = "保存封装后的视频";
                    dialog.Filter = "MP4 视频|*.mp4";
                    dialog.DefaultExt = "mp4";
                    dialog.FileName = Path.GetFileName(outputPath.Text);
                    if (outputPath.Text.Length > 0) dialog.InitialDirectory = Path.GetDirectoryName(outputPath.Text);
                    dialog.OverwritePrompt = false;
                    if (dialog.ShowDialog(this) != DialogResult.OK) return;
                    outputPath.Text = dialog.FileName;
                    ResetResult();
                }
            };
            showPassword.CheckedChanged += delegate { password.UseSystemPasswordChar = !showPassword.Checked; };
            generate.Click += async delegate { await GenerateVideo(); };
            verify.Click += async delegate { await VerifyResult(); };
            close.Click += delegate
            {
                if (operation == null) Close();
                else RequestCancel();
            };
            openFolder.Click += delegate
            {
                try { Process.Start(new ProcessStartInfo(Path.GetDirectoryName(result)) { UseShellExecute = true, Verb = "open" }); }
                catch (Exception error) { SetStatus("无法打开输出目录。 " + error.Message, true); }
            };
            FormClosing += delegate(object sender, FormClosingEventArgs e)
            {
                if (operation == null) return;
                e.Cancel = true;
                closeAfterOperation = true;
                RequestCancel();
            };

            Shown += delegate { if (generate.Enabled) password.Focus(); };
            ResetResult();
        }

        private static void AddWide(TableLayoutPanel layout, Control control, int row)
        {
            layout.Controls.Add(control, 0, row);
            layout.SetColumnSpan(control, 3);
        }

        private static void AddField(TableLayoutPanel layout, int row, string title, TextBox field, Control action)
        {
            var label = AppTheme.Label(title);
            layout.Controls.Add(label, 0, row);
            AppTheme.StyleField(field);
            field.Anchor = AnchorStyles.Left | AnchorStyles.Right;
            field.Margin = new Padding(0, 0, 10, 0);
            field.AccessibleName = title;
            layout.Controls.Add(field, 1, row);
            action.Anchor = AnchorStyles.Left | AnchorStyles.Right;
            action.Height = 29;
            action.Margin = new Padding(0);
            layout.Controls.Add(action, 2, row);
        }

        private void RefreshSources()
        {
            sourcePath.Text = inputs.Count == 1 ? inputs[0] : inputs.Count == 0 ? "" :
                inputs.Count + " 项 · " + string.Join("、", inputs.Select(Path.GetFileName));
            outputPath.Clear();
            if (inputs.Count > 0) PickDefaultOutput();
            ResetResult();
        }

        private static string NextVideo(string folder, string name)
        {
            string candidate = Path.Combine(folder, name + ".封装.mp4");
            for (int suffix = 2; File.Exists(candidate) || Directory.Exists(candidate); suffix++)
                candidate = Path.Combine(folder, name + ".封装 (" + suffix + ").mp4");
            return candidate;
        }

        private void PickDefaultOutput()
        {
            string path = inputs[0];
            string folder = Path.GetDirectoryName(path) ?? path;
            string name = Directory.Exists(path) ? Path.GetFileName(path) : Path.GetFileNameWithoutExtension(path);
            outputPath.Text = separate.Checked ? folder : NextVideo(folder, inputs.Count == 1 ? name : "文件合集");
        }

        private void ResetResult()
        {
            result = null;
            verificationCode = null;
            progress.Value = 0;
            SetStatus(sourcePath.TextLength > 0 && coverPath.TextLength > 0
                ? "设置解压码后即可生成视频。" : "请选择文件或文件夹，以及封面 MP4。");
            UpdateControls();
        }

        private async Task GenerateVideo()
        {
            if (operation != null || sourcePath.TextLength == 0 || coverPath.TextLength == 0 || outputPath.TextLength == 0)
                return;
            if (password.TextLength == 0)
            {
                SetStatus("请设置解压码。", true);
                password.Focus();
                return;
            }
            string[] sources = inputs.ToArray();
            bool batch = separate.Checked;
            videos.Clear();
            string cover = coverPath.Text;
            string output = outputPath.Text;
            string secret = password.Text;
            result = null;
            verificationCode = null;
            progress.Value = 0;
            var current = new CancellationTokenSource();
            operation = current;
            CancellationToken token = current.Token;
            SetStatus("正在加密文件并生成视频…");
            UpdateControls();
            try
            {
                int count = batch ? sources.Length : 1;
                var failures = new List<string>();
                for (int index = 0; index < count; index++)
                {
                    token.ThrowIfCancellationRequested();
                    int position = index;
                    string source = sources[index];
                    string name = Directory.Exists(source) ? Path.GetFileName(source) : Path.GetFileNameWithoutExtension(source);
                    string target = batch ? NextVideo(output, name) : output;
                    var updates = new TransferProgress((percent, detail) =>
                    {
                        if (operation != current || current.IsCancellationRequested || position != index) return;
                        progress.Value = (position * 100 + percent) / count;
                        if (percent < 100) SetStatus((position + 1) + "/" + count + "  " + detail);
                    }) { Operation = "封装" };
                    try
                    {
                        await Task.Run(() => EncryptedVideoWriter.CreateMany(batch ? new[] { source } : sources,
                            cover, target, secret, updates, token), token);
                        videos.Add(target);
                        result = target;
                    }
                    catch (OperationCanceledException) { throw; }
                    catch (Exception error) { failures.Add(Path.GetFileName(source) + " · " + error.Message); }
                }
                if (failures.Count > 0)
                {
                    MessageBox.Show(this, string.Join(Environment.NewLine, failures), "以下来源未完成封装");
                    if (videos.Count == 0) { SetStatus("生成失败，请检查来源和保存位置。", true); return; }
                }
                verificationCode = secret;
                progress.Value = 100;
                password.Clear();
                showPassword.Checked = false;
                SetStatus("已生成 " + videos.Count + " 个视频，失败 " + failures.Count + " 个。点击「验证封装」检查包内文件。");
            }
            catch (OperationCanceledException) { verificationCode = videos.Count == 0 ? null : secret; SetStatus("已取消封装。已生成 " + videos.Count + " 个视频。" + TransferProgress.RetryHint); }
            catch (Exception error) { SetStatus("生成失败。 " + error.Message, true); }
            finally
            {
                operation = null;
                current.Dispose();
                if (result == null) progress.Value = 0;
                UpdateControls();
                if (closeAfterOperation) Close();
            }
        }

        private async Task VerifyResult()
        {
            if (operation != null || result == null || verificationCode == null) return;
            string secret = verificationCode;
            var current = new CancellationTokenSource();
            operation = current;
            progress.Style = ProgressBarStyle.Marquee;
            SetStatus("正在校验封装内的文件…");
            UpdateControls();
            try
            {
                CancellationToken token = current.Token;
                long bytes = 0, items = 0;
                foreach (string video in videos)
                {
                    SetStatus("正在验证 " + Path.GetFileName(video));
                    var verified = await Task.Run(() => ArchiveReader.VerifyVideo(video, secret, token), token);
                    bytes += verified.TotalSize;
                    items += verified.Items.Count;
                }
                verificationCode = null;
                SetStatus("验证通过。共 " + videos.Count + " 个视频，" + items + " 项，解压后 " + MainForm.FormatSize(bytes) + "。");
            }
            catch (OperationCanceledException) { SetStatus("已取消验证。"); }
            catch (Exception error) { SetStatus("验证失败。 " + error.Message, true); }
            finally
            {
                progress.Style = ProgressBarStyle.Continuous;
                operation = null;
                current.Dispose();
                UpdateControls();
                if (closeAfterOperation) Close();
            }
        }

        private void RequestCancel()
        {
            if (operation.IsCancellationRequested) return;
            operation.Cancel();
            close.Enabled = false;
            SetStatus("正在取消…");
        }

        private void UpdateControls()
        {
            bool ready = operation == null;
            pickSource.Enabled = ready;
            separate.Enabled = ready;
            clear.Enabled = ready && inputs.Count > 0;
            pickOutput.Text = separate.Checked ? "选择保存目录…" : "另存为…";
            pickSourceFolder.Enabled = ready;
            pickCover.Enabled = ready;
            pickOutput.Enabled = ready && sourcePath.TextLength > 0;
            password.Enabled = ready;
            showPassword.Enabled = ready;
            AppTheme.EnablePrimary(generate, ready && sourcePath.TextLength > 0
                && coverPath.TextLength > 0 && outputPath.TextLength > 0);
            openFolder.Enabled = ready && result != null;
            verify.Enabled = ready && result != null && verificationCode != null;
            close.Text = ready ? "关闭" : "取消";
            close.Enabled = true;
        }

        private void SetStatus(string message, bool error = false)
        {
            status.Text = message;
            status.ForeColor = error ? AppTheme.Error : AppTheme.Muted;
            status.AccessibleDescription = message;
        }
    }
}
