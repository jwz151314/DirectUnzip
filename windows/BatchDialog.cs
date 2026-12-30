using System;
using System.Drawing;
using System.IO;
using System.Linq;
using System.Threading;
using System.Threading.Tasks;
using System.Windows.Forms;

namespace DirectUnzip
{
    internal sealed class BatchDialog : UserControl
    {
        private enum State { Pending, NeedsCode, WrongCode, Completed, Failed }

        private sealed class Item : ListViewItem
        {
            internal readonly string Path;
            internal bool CanRetry { get { return State == State.NeedsCode || State == State.WrongCode; } }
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
        private readonly CheckBox nested = new ThemeCheckBox { Text = "多层解压", Width = 92, Height = 34 };
        private readonly Button folder = new ActionButton { Text = "选择目录…" };
        private readonly Button start = new ActionButton { Text = "开始解压", Width = 102 };
        private readonly Button retry = new ActionButton { Text = "输入解压码…", Width = 122 };
        private readonly Button close = new ActionButton { Text = "关闭", Width = 84 };
        private readonly Label status = AppTheme.Label("");
        private CancellationTokenSource operation;
        private readonly Button add = new ActionButton { Text = "添加文件" };
        private readonly Button up = new ActionButton { Text = "上移" };
        private readonly Button down = new ActionButton { Text = "下移" };
        private readonly Button remove = new ActionButton { Text = "移除" };
        private readonly Button pause = new ActionButton { Text = "暂停" };
        private readonly PauseGate gate = new PauseGate();
        private readonly ShellProgress shell = new ShellProgress();
        private Item running;
        private int lastProgress;
        private readonly TextBox code = new TextBox { UseSystemPasswordChar=true, AccessibleName="所选任务的解压码" };
        private readonly ThemeProgress meter = new ThemeProgress {Dock=DockStyle.Fill};
        internal bool Busy { get { return operation != null; } }

        internal void Append(string[] paths)
        {
            foreach (string path in paths)
                if (!list.Items.Cast<Item>().Any(i => i.State == State.Pending && string.Equals(i.Path,path,StringComparison.OrdinalIgnoreCase)))
                    list.Items.Add(new Item(path));
            UpdateControls();
        }

        private void MovePending(int step)
        {
            var item = Selected;
            if (item == null || item == running || item.State != State.Pending) return;
            var pending = list.Items.Cast<Item>().Where(i => i.State == State.Pending && i != running).ToList();
            int target = pending.IndexOf(item) + step;
            if (target < 0 || target >= pending.Count) return;
            int index = pending[target].Index;
            list.Items.Remove(item);
            list.Items.Insert(index,item);
            item.Selected = true;
            item.EnsureVisible();
        }

        internal BatchDialog(string[] paths, string output)
        {
            Text = "任务中心";
            Dock=DockStyle.Fill;
            Margin=Padding.Empty;
            Font = new Font("Microsoft YaHei UI", 9);
            ForeColor = AppTheme.Ink;
            BackColor = Color.Transparent;
            AutoScaleMode = AutoScaleMode.Inherit;
            destination.Text = output;

            var layout = AppTheme.Grid(1, 8);
            layout.Padding = new Padding(16);
            layout.RowStyles.Add(new RowStyle(SizeType.Absolute, 80));
            layout.RowStyles.Add(new RowStyle(SizeType.Absolute, 43));
            layout.RowStyles.Add(new RowStyle(SizeType.Absolute, 40));
            layout.RowStyles.Add(new RowStyle(SizeType.Percent, 100));
            layout.RowStyles.Add(new RowStyle(SizeType.Absolute, 8));
            layout.RowStyles.Add(new RowStyle(SizeType.Absolute, 34));
            layout.RowStyles.Add(new RowStyle(SizeType.Absolute, 44));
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
            var toolbar = AppTheme.Grid(5,1);
            foreach (var command in new[] { add, up, down, remove, pause })
            {
                toolbar.ColumnStyles.Add(new ColumnStyle(SizeType.Percent,20));
                command.Dock = DockStyle.Fill;
                AppTheme.StyleButton(command, tinted:true);
                toolbar.Controls.Add(command);
            }
            layout.Controls.Add(toolbar,0,2);
            layout.Controls.Add(list, 0, 3);
            add.Click += delegate {
                using (var picker = new OpenFileDialog { Multiselect = true, Title = "选择压缩包或分卷" })
                    if (picker.ShowDialog(this) == DialogResult.OK)
                        try { Append(VolumeSet.Group(picker.FileNames, CancellationToken.None)); }
                        catch (Exception ex) { MessageBox.Show(this, ex.Message); }
            };
            up.Click += delegate { MovePending(-1); };
            down.Click += delegate { MovePending(1); };
            remove.Click += delegate { var item = Selected; if (item != null && item != running) list.Items.Remove(item); UpdateControls(); };
            pause.Click += delegate {
                gate.Set(!gate.Paused);
                pause.Text = gate.Paused ? "继续" : "暂停";
                shell.Show(FindForm(),lastProgress,gate.Paused);
                status.Text = gate.Paused ? "队列已暂停" : "正在继续…";
            };
            status.ForeColor = AppTheme.Muted;
            layout.Controls.Add(meter,0,4);
            layout.Controls.Add(status,0,5);
            var unlock=AppTheme.Grid(3,1);
            unlock.ColumnStyles.Add(new ColumnStyle(SizeType.Absolute,150));
            unlock.ColumnStyles.Add(new ColumnStyle(SizeType.Percent,100));
            unlock.ColumnStyles.Add(new ColumnStyle(SizeType.Absolute,118));
            unlock.Controls.Add(AppTheme.Label("所选任务的解压码"),0,0);
            AppTheme.StyleField(code);
            code.Anchor=AnchorStyles.Left | AnchorStyles.Right;
            unlock.Controls.Add(code,1,0);
            retry.Text="解压所选";
            retry.Dock=DockStyle.Fill;
            AppTheme.StyleButton(retry,tinted:true);
            unlock.Controls.Add(retry,2,0);
            layout.Controls.Add(unlock,0,6);
            code.KeyDown+=async (s,e)=>{if(e.KeyCode==Keys.Enter){e.SuppressKeyPress=true;await RetrySelected();}};
            VisibleChanged+=delegate {if(!Visible)code.Clear();};

            var actions = new FlowLayoutPanel
            {
                Dock = DockStyle.Fill, FlowDirection = FlowDirection.RightToLeft,
                WrapContents = false, Margin = new Padding(0)
            };
            foreach (Button button in new[] { start, close })
            {
                AppTheme.StyleButton(button, primary: button == start);
                button.Height = 35;
                button.Margin = new Padding(7, 3, 0, 0);
                actions.Controls.Add(button);
            }
            actions.Controls.Add(nested);
            layout.Controls.Add(actions, 0, 7);

            folder.Click += delegate
            {
                using (var picker = new FolderBrowserDialog { SelectedPath = destination.Text, Description = "选择批量解压的输出目录" })
                    if (picker.ShowDialog(this) == DialogResult.OK) destination.Text = picker.SelectedPath;
            };
            start.Click += async delegate
            {
                await Run(null, null);
            };
            retry.Click += async delegate { await RetrySelected(); };
            list.DoubleClick += async delegate { await RetrySelected(); };
            list.SelectedIndexChanged += delegate { code.Clear(); UpdateControls(); };
            close.Click += delegate {
                if(operation!=null)operation.Cancel();
                else {list.Items.Clear();code.Clear();meter.Value=0;UpdateControls();}
            };
            UpdateControls();
        }

        private Item Selected { get { return list.SelectedItems.Count == 0 ? null : (Item)list.SelectedItems[0]; } }

        private async Task RetrySelected()
        {
            Item item = Selected;
            if (operation != null || item == null || !item.CanRetry) return;
            if(code.TextLength==0){status.Text="请先输入所选任务的解压码。";code.Focus();return;}
            string entered=code.Text;
            code.Clear();
            await Run(new[]{item},entered);
            if (!IsDisposed && item.State == State.WrongCode && Selected == item)
                MainForm.PromptWrongCode(this, code);
        }

        private async Task Run(Item[] items, string password)
        {
            if (operation != null) return;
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
                while (true)
                {
                    token.ThrowIfCancellationRequested();
                    Item item = items == null ? list.Items.Cast<Item>().FirstOrDefault(i => i.State == State.Pending) : items[0];
                    if (item == null) break;
                    running = item;
                    meter.Value = lastProgress = 0;
                    shell.Show(FindForm(), 0);
                    UpdateControls();
                    item.SubItems[1].Text = "正在解压";
                    status.Text = "正在读取或解压 " + item.Text;
                    var options = ExtractionOptions.ForUser(nested.Checked);
                    var updates = new TransferProgress((value, detail) =>
                    {
                        if (running != item || token.IsCancellationRequested || gate.Paused || value >= 100) return;
                        meter.Value = lastProgress = value;
                        shell.Show(FindForm(),value);
                        status.Text = detail + "  " + item.Text;
                    }) { Gate = gate };
                    try
                    {
                        string result = await Task.Run(() => {
                            gate.Check(token);
                            return ArchiveReader.ExtractWithOptions(item.Path, output, password, updates, token, true, options);
                        }, token);
                        if (result == null) item.Update(State.NeedsCode, "等待解压码", "选择此项后输入解压码。");
                        else {
                            GameSettings.Record(item.Path, result, options.Launcher);
                            int added=options.HasRunnable ? await GameLibrary.ImportExtracted(result) : 0;
                            item.Update(State.Completed, options.Skipped > 0 ? "已解压，内层有跳过" : added>0?"已解压并入库":"已解压", result + options.Summary());
                        }
                    }
                    catch (ArchivePasswordException error) { item.Update(State.WrongCode, "解压码错误", error.Message); }
                    catch (InvalidDataException error) { item.Update(State.Failed, "失败", error.Message); }
                    catch (IOException error) { item.Update(State.Failed, "失败", error.Message); }
                    catch (UnauthorizedAccessException error) { item.Update(State.Failed, "失败", error.Message); }
                    catch (System.Security.Cryptography.CryptographicException error) { item.Update(State.Failed, "失败", error.Message); }
                    catch (OperationCanceledException) { item.Update(item.State, "已停止", "可再次开始。"); throw; }
                    catch (Exception error) { item.Update(State.Failed, "失败", error.Message); }
                    if (items != null) break;
                }
            }
            catch (OperationCanceledException) { }
            finally
            {
                running = null;
                gate.Set(false);
                pause.Text = "暂停";
                shell.Show(FindForm(), -1);
                operation.Dispose();
                operation = null;
                UpdateControls();
                meter.Value=token.IsCancellationRequested ? 0 : 100;
            }
        }

        private void UpdateControls()
        {
            bool idle = operation == null;
            var items = list.Items.Cast<Item>().ToArray();
            AppTheme.EnablePrimary(start, idle && items.Any(item => item.State == State.Pending));
            retry.Enabled = idle && Selected != null && Selected.CanRetry;
            pause.Enabled = !idle;
            remove.Enabled = Selected != null && Selected != running;
            up.Enabled = down.Enabled = remove.Enabled && Selected.State == State.Pending;
            folder.Enabled = idle;
            nested.Enabled = idle;
            code.Enabled=retry.Enabled;
            close.Text = idle ? "清空列表" : "取消批次";
            close.Enabled=!idle || items.Length>0;
            int wrong = items.Count(item => item.State == State.WrongCode);
            status.ForeColor = idle && wrong > 0 ? AppTheme.Error : AppTheme.Muted;
            if(idle && items.Length==0) {status.Text="暂无任务，点击「添加文件」创建批量解压任务。";meter.Value=0;}
            else if (idle) status.Text = (wrong > 0 ? "解压码错误 " + wrong + " 项  ·  " : "") + string.Format("待处理 "+items.Count(item=>item.State==State.Pending)+" 项  ·  已解压 {0} 项  ·  等待解压码 {1} 项  ·  失败 {2} 项",
                items.Count(item => item.State == State.Completed), items.Count(item => item.State == State.NeedsCode),
                items.Count(item => item.State == State.Failed));
        }
    }
}
