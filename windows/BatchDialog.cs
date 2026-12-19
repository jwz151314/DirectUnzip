using System;
using System.Drawing;
using System.IO;
using System.Linq;
using System.Threading;
using System.Threading.Tasks;
using System.Windows.Forms;

namespace DirectUnzip
{
    internal sealed class BatchDialog : Form
    {
        private enum State { Pending, NeedsCode, Completed, Failed }

        private sealed class Item : ListViewItem
        {
            internal readonly string Path;
            internal State State;

            internal Item(string path) : base(System.IO.Path.GetFileName(path))
            {
                Path = path;
                SubItems.Add("待解压");
                ToolTipText = path;
            }

            internal void Update(State state, string status, string details)
            {
                State = state;
                SubItems[1].Text = status;
                ToolTipText = Path + Environment.NewLine + details;
            }
        }

        private readonly ListView list = new ListView
        {
            Dock = DockStyle.Fill, View = View.Details, FullRowSelect = true, MultiSelect = false, ShowItemToolTips = true
        };
        private readonly TextBox destination = new TextBox { ReadOnly = true, AccessibleName = "输出目录" };
        private readonly CheckBox nested = new CheckBox { Text = "多层解压", Width = 92, Height = 34 };
        private readonly Button folder = new Button { Text = "选择目录…" };
        private readonly Button start = new Button { Text = "开始解压", Width = 102 };
        private readonly Button retry = new Button { Text = "输入解压码…", Width = 122 };
        private readonly Button close = new Button { Text = "关闭", Width = 84 };
        private readonly Label status = AppTheme.Label("");
        private CancellationTokenSource operation;
        private bool closeAfterOperation;

        internal BatchDialog(string[] paths, string output)
        {
            Text = "批量解压";
            Font = new Font("Microsoft YaHei UI", 9);
            ForeColor = AppTheme.Ink;
            BackColor = AppTheme.Canvas;
            ClientSize = new Size(694, 437);
            MinimumSize = new Size(545, 410);
            AutoScaleMode = AutoScaleMode.Dpi;
            StartPosition = FormStartPosition.CenterParent;
            MinimizeBox = false;
            ShowInTaskbar = false;
            destination.Text = output;

            var layout = AppTheme.Grid(1, 5);
            layout.Padding = new Padding(16);
            layout.RowStyles.Add(new RowStyle(SizeType.Absolute, 80));
            layout.RowStyles.Add(new RowStyle(SizeType.Absolute, 43));
            layout.RowStyles.Add(new RowStyle(SizeType.Percent, 100));
            layout.RowStyles.Add(new RowStyle(SizeType.Absolute, 30));
            layout.RowStyles.Add(new RowStyle(SizeType.Absolute, 40));
            layout.Controls.Add(AppTheme.Banner(Text, "每个压缩包解到独立文件夹，加密项可稍后输入解压码"), 0, 0);
            Controls.Add(layout);

            var outputRow = AppTheme.Grid(3, 1);
            outputRow.ColumnStyles.Add(new ColumnStyle(SizeType.Absolute, 72));
            outputRow.ColumnStyles.Add(new ColumnStyle(SizeType.Percent, 100));
            outputRow.ColumnStyles.Add(new ColumnStyle(SizeType.Absolute, 105));
            outputRow.Controls.Add(AppTheme.Label("输出目录"), 0, 0);
            AppTheme.StyleField(destination);
            destination.Anchor = AnchorStyles.Left | AnchorStyles.Right;
            outputRow.Controls.Add(destination, 1, 0);
            AppTheme.StyleButton(folder);
            folder.Dock = DockStyle.Fill;
            folder.Margin = new Padding(4, 6, 0, 6);
            outputRow.Controls.Add(folder, 2, 0);
            layout.Controls.Add(outputRow, 0, 1);

            AppTheme.StyleList(list);
            list.Columns.Add("文件名", 340);
            list.Columns.Add("状态", 128);
            list.SizeChanged += delegate
            {
                list.Columns[0].Width = Math.Max(85, list.ClientSize.Width - 131 - SystemInformation.VerticalScrollBarWidth);
            };
            foreach (string path in paths.Distinct(StringComparer.OrdinalIgnoreCase))
                list.Items.Add(new Item(path));
            layout.Controls.Add(list, 0, 2);
            status.ForeColor = AppTheme.Muted;
            layout.Controls.Add(status, 0, 3);

            var actions = new FlowLayoutPanel
            {
                Dock = DockStyle.Fill, FlowDirection = FlowDirection.RightToLeft,
                WrapContents = false, Margin = new Padding(0)
            };
            foreach (Button button in new[] { start, retry, close })
            {
                AppTheme.StyleButton(button, primary: button == start);
                button.Height = 35;
                button.Margin = new Padding(7, 3, 0, 0);
                actions.Controls.Add(button);
            }
            actions.Controls.Add(nested);
            layout.Controls.Add(actions, 0, 4);
            AcceptButton = start;
            CancelButton = close;
            close.DialogResult = DialogResult.None;

            folder.Click += delegate
            {
                using (var picker = new FolderBrowserDialog { SelectedPath = destination.Text, Description = "选择批量解压的输出目录" })
                    if (picker.ShowDialog(this) == DialogResult.OK) destination.Text = picker.SelectedPath;
            };
            start.Click += async delegate
            {
                await Run(list.Items.Cast<Item>().Where(item => item.State == State.Pending).ToArray(), null);
            };
            retry.Click += async delegate { await RetrySelected(); };
            list.DoubleClick += async delegate { await RetrySelected(); };
            list.SelectedIndexChanged += delegate { UpdateControls(); };
            close.Click += delegate { if (operation == null) Close(); else operation.Cancel(); };
            FormClosing += delegate(object sender, FormClosingEventArgs e)
            {
                if (operation == null) return;
                e.Cancel = true;
                closeAfterOperation = true;
                operation.Cancel();
            };
            UpdateControls();
        }

        private Item Selected { get { return list.SelectedItems.Count == 0 ? null : (Item)list.SelectedItems[0]; } }

        private async Task RetrySelected()
        {
            Item item = Selected;
            if (operation != null || item == null || item.State != State.NeedsCode) return;
            using (var prompt = new Form
            {
                Text = "输入解压码", ClientSize = new Size(388, 120), Font = Font, BackColor = AppTheme.Canvas,
                StartPosition = FormStartPosition.CenterParent, FormBorderStyle = FormBorderStyle.FixedDialog,
                MaximizeBox = false, MinimizeBox = false, ShowInTaskbar = false
            })
            {
                var name = AppTheme.Label(item.Text);
                name.Dock = DockStyle.None;
                name.SetBounds(14, 10, 360, 25);
                var code = new TextBox { UseSystemPasswordChar = true, AccessibleName = "解压码" };
                AppTheme.StyleField(code);
                code.SetBounds(14, 38, 360, 25);
                var confirm = new Button { Text = "解压", DialogResult = DialogResult.OK };
                AppTheme.StyleButton(confirm, primary: true);
                confirm.SetBounds(280, 76, 94, 30);
                var dismiss = new Button { Text = "取消", DialogResult = DialogResult.Cancel };
                AppTheme.StyleButton(dismiss);
                dismiss.SetBounds(177, 76, 94, 30);
                prompt.Controls.AddRange(new Control[] { name, code, confirm, dismiss });
                prompt.AcceptButton = confirm;
                prompt.CancelButton = dismiss;
                prompt.ActiveControl = code;
                if (prompt.ShowDialog(this) == DialogResult.OK && code.TextLength != 0)
                {
                    string entered = code.Text;
                    code.Clear();
                    await Run(new[] { item }, entered);
                }
            }
        }

        private async Task Run(Item[] items, string password)
        {
            if (operation != null || items.Length == 0) return;
            string output = destination.Text;
            if (!Directory.Exists(output))
            {
                status.Text = "请选择一个存在的输出目录。";
                return;
            }
            operation = new CancellationTokenSource();
            CancellationToken token = operation.Token;
            UpdateControls();
            try
            {
                foreach (Item item in items)
                {
                    token.ThrowIfCancellationRequested();
                    status.Text = "正在读取或解压 " + item.Text;
                    var options = ExtractionOptions.ForUser(nested.Checked);
                    var updates = new TransferProgress((value, detail) =>
                    {
                        if (operation != null && !token.IsCancellationRequested && value < 100)
                            status.Text = detail + "  " + item.Text;
                    });
                    try
                    {
                        string result = await Task.Run(() =>
                            ArchiveReader.ExtractWithOptions(item.Path, output, password, updates, token, true, options), token);
                        if (result == null) item.Update(State.NeedsCode, "等待解压码", "选择此项后输入解压码。");
                        else {
                            GameSettings.Record(item.Path, result, options.Launcher);
                            item.Update(State.Completed, options.Skipped > 0 ? "已解压，内层有跳过" : "已解压", result + options.Summary());
                        }
                    }
                    catch (ArchivePasswordException error) { item.Update(State.NeedsCode, "解压码错误", error.Message); }
                    catch (InvalidDataException error) { item.Update(State.Failed, "失败", error.Message); }
                    catch (IOException error) { item.Update(State.Failed, "失败", error.Message); }
                    catch (UnauthorizedAccessException error) { item.Update(State.Failed, "失败", error.Message); }
                    catch (System.Security.Cryptography.CryptographicException error) { item.Update(State.Failed, "失败", error.Message); }
                }
            }
            catch (OperationCanceledException) { }
            finally
            {
                operation.Dispose();
                operation = null;
                UpdateControls();
                if (closeAfterOperation) Close();
            }
        }

        private void UpdateControls()
        {
            bool idle = operation == null;
            var items = list.Items.Cast<Item>().ToArray();
            AppTheme.EnablePrimary(start, idle && items.Any(item => item.State == State.Pending));
            retry.Enabled = idle && Selected != null && Selected.State == State.NeedsCode;
            folder.Enabled = idle;
            nested.Enabled = idle;
            close.Text = idle ? "关闭" : "取消批次";
            if (idle) status.Text = string.Format("已解压 {0} 项  ·  等待解压码 {1} 项  ·  失败 {2} 项",
                items.Count(item => item.State == State.Completed), items.Count(item => item.State == State.NeedsCode),
                items.Count(item => item.State == State.Failed));
        }
    }
}
