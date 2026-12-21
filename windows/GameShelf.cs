using System;
using System.IO;
using System.Linq;
using System.Drawing;
using System.Windows.Forms;
using System.Collections.Generic;
using System.Threading.Tasks;

namespace DirectUnzip
{
    internal sealed partial class GameShelf : Form
    {
        readonly ListView shelf = new ListView { Dock=DockStyle.Fill, MultiSelect=false, HideSelection=false };
        readonly ImageList images = new ImageList { ImageSize=new Size(100,100), ColorDepth=ColorDepth.Depth32Bit };
        readonly List<string> paths = new List<string>(), covers = new List<string>();
        readonly Label info = AppTheme.Label("选中游戏后点「自动识别存档」，也可以手动备份到新目录。");
        bool busy,playing;
        internal GameShelf(string current)
        {
            Text = "游戏资源库";
            ClientSize = new Size(820,610);
            MinimumSize = new Size(670,535);
            StartPosition = FormStartPosition.CenterParent;
            Font = new Font("Microsoft YaHei UI",9);
            BackColor = AppTheme.Canvas;
            ForeColor = AppTheme.Ink;
            var body = AppTheme.Grid(1,3);
            body.Padding = new Padding(14);
            body.RowStyles.Add(new RowStyle(SizeType.Percent,100));
            body.RowStyles.Add(new RowStyle(SizeType.Absolute,53));
            body.RowStyles.Add(new RowStyle(SizeType.Absolute,184));
            shelf.LargeImageList = images;
            shelf.ShowItemToolTips = true;
            shelf.BackColor = AppTheme.Field;
            shelf.ForeColor = AppTheme.Ink;
            shelf.SelectedIndexChanged += delegate { if (Index >= 0 && Index < paths.Count) info.Text = Summary(paths[Index]); };
            body.Controls.Add(shelf,0,0);
            body.Controls.Add(info,0,1);
            var tools = AppTheme.Grid(4,4);
            for (int i=0;i<4;i++) tools.RowStyles.Add(new RowStyle(SizeType.Percent,25));
            for (int i=0;i<4;i++) tools.ColumnStyles.Add(new ColumnStyle(SizeType.Percent,25));
            string[] actions={"添加游戏","选择封面","打开目录","移出库","备份存档","恢复到新目录","运行环境","闪退诊断","保存文件清单","核对文件","自动识别存档","启动游戏","批量添加","设置启动程序","退出备份"};
            for (int i=0;i<actions.Length;i++)
            {
                int index=i;
                var b=new Button { Text=actions[i], Dock=DockStyle.Fill };
                AppTheme.StyleButton(b,i==11,i==0 || i==10 || i==12 || i==14);
                if (index==11) shelf.ItemActivate+=delegate { if (!busy) b.PerformClick(); };
                b.Click += async delegate {
                    if (busy) return;
                    busy=true;
                    tools.Enabled=false;
                    try { await Act(index); }
                    catch (Exception e) { MessageBox.Show(this,e.Message,Text); }
                    finally { busy=false; if (!IsDisposed) tools.Enabled=true; }
                };
                int cell=new[]{1,5,4,7,9,10,14,15,12,13,8,0,2,6,11}[i];
                tools.Controls.Add(b,cell%4,cell/4);
                if (i==12) tools.SetColumnSpan(b,2);
            }
            body.Controls.Add(tools,0,2);
            Controls.Add(body);
            FormClosing += (s,e) => {
                if (busy) e.Cancel=!playing || MessageBox.Show(this,"关闭资源库会停止本次计时并跳过退出备份，游戏仍将继续。确定关闭？",Text,MessageBoxButtons.YesNo)!=DialogResult.Yes;
            };
            foreach (string row in GameTools.Get("Library").Split('\n'))
            {
                var pair=row.Split('|');
                if (pair.Length==2 && pair[0].Length>0) { paths.Add(pair[0]); covers.Add(pair[1]); }
            }
            if (!string.IsNullOrEmpty(current)) info.Text="上次解压到 " + current + "。点「添加游戏」可选该目录。";
            Tag=current;
            RefreshShelf(false);
        }

        protected override void Dispose(bool disposing) { if (disposing) images.Dispose(); base.Dispose(disposing); }
        int Index { get { return shelf.SelectedIndices.Count == 0 ? -1 : shelf.SelectedIndices[0]; } }
        void RefreshShelf(bool persist)
        {
            if (persist) GameTools.Set("Library",string.Join("\n",paths.Select((p,i) => p+"|"+covers[i])));
            shelf.Items.Clear(); images.Images.Clear();
            for (int i=0;i<paths.Count;i++)
            {
                var cover=GameTools.Picture(covers[i],256);
                if (cover==null) {
                    string exe=GameTools.Get(GameLibrary.Key(paths[i],"Program"));
                    if (exe!="") try {
                        GameLibrary.Validate(paths[i],exe);
                        using (var icon=Icon.ExtractAssociatedIcon(exe)) if (icon!=null) cover=icon.ToBitmap();
                    } catch (Exception) { }
                }
                images.Images.Add(cover ?? SystemIcons.Application.ToBitmap());
                shelf.Items.Add(new ListViewItem(new DirectoryInfo(paths[i]).Name,i) { ToolTipText=paths[i] });
            }
        }
        static string Pick(string prompt,string initial)
        {
            using (var d=new FolderBrowserDialog { Description=prompt, SelectedPath=initial??"" })
                return d.ShowDialog()==DialogResult.OK ? d.SelectedPath : null;
        }
        internal static Form SaveChoices(SaveSearch matches)
        {
            var window=new Form { Text="智能识别存档", ClientSize=new Size(735,456),
                MinimumSize=new Size(590,395), StartPosition=FormStartPosition.CenterParent,
                MinimizeBox=false, MaximizeBox=false, BackColor=AppTheme.Canvas, ForeColor=AppTheme.Ink,
                Font=new Font("Microsoft YaHei UI",9) };
            var body=AppTheme.Grid(1,4);
            body.Padding=new Padding(14);
            body.RowStyles.Add(new RowStyle(SizeType.Absolute,66));
            body.RowStyles.Add(new RowStyle(SizeType.Percent,100));
            body.RowStyles.Add(new RowStyle(SizeType.Absolute,85));
            body.RowStyles.Add(new RowStyle(SizeType.Absolute,88));
            var heading=AppTheme.Label((matches.Hints.Compared ?
                (matches.Results.Count==0?"未检测到新增或修改的存档。请确认游戏已写入本地。":"已按变化筛选。请核对候选，其他程序也可能改动文件。") :
                "找不到存档？点「开始对比」，进游戏保存一次，再回来完成检测。")+
                (matches.Hints.Engine==""?"":"\r\n引擎线索 · "+matches.Hints.Engine)+
                (matches.Partial?"\r\n部分目录未扫描，请选择更具体的游戏文件夹。":""));
            var list=new ListBox { Dock=DockStyle.Fill, IntegralHeight=false, HorizontalScrollbar=true,
                BackColor=AppTheme.Field, ForeColor=AppTheme.Ink };
            var detail=new TextBox { Dock=DockStyle.Fill, ReadOnly=true, Multiline=true, ScrollBars=ScrollBars.Vertical,
                BackColor=AppTheme.Canvas, ForeColor=AppTheme.Ink, BorderStyle=BorderStyle.None };
            var buttons=AppTheme.Grid(3,2);
            for (int i=0;i<3;i++) buttons.ColumnStyles.Add(new ColumnStyle(SizeType.Percent,33.33f));
            for (int i=0;i<2;i++) buttons.RowStyles.Add(new RowStyle(SizeType.Percent,50));
            var compare=new Button { Text=matches.Hints.Compared?"返回全部结果":"开始对比",DialogResult=DialogResult.Yes };
            var remember=new Button { Text="记住位置", DialogResult=DialogResult.No,Enabled=false };
            var forget=new Button { Text="清除记忆", DialogResult=DialogResult.Ignore,Enabled=!string.IsNullOrEmpty(matches.Hints.Preference) };
            var backup=new Button { Text="选择备份位置…",DialogResult=DialogResult.OK, Enabled=matches.Results.Count>0 };
            var manual=new Button { Text="手动选择存档…",DialogResult=DialogResult.Retry };
            var cancel=new Button { Text="取消",DialogResult=DialogResult.Cancel };
            foreach (var button in new[]{compare,remember,forget,backup,manual,cancel}) {
                AppTheme.StyleButton(button,button==backup,button==compare);
                button.Dock=DockStyle.Fill;
                buttons.Controls.Add(button,buttons.Controls.Count%3,buttons.Controls.Count/3);
            }
            list.SelectedIndexChanged += delegate {
                var selected=list.SelectedItem as SaveSearch.Match;
                window.Tag=selected;
                backup.Enabled=remember.Enabled=selected!=null;
                if (selected==null) { detail.Text=""; return; }
                string preview=selected.SelectedFiles==null ? "" : "\r\n"+
                    string.Join("、",selected.SelectedFiles.OrderBy(n=>n,StringComparer.OrdinalIgnoreCase).Take(selected.Inferred?128:4))+
                    (selected.SelectedFiles.Count>(selected.Inferred?128:4) ? "…" : "");
                detail.Text=selected.Folder+"\r\n"+selected.Evidence+"。原文件不会被覆盖。"+preview;
            };
            foreach (var hit in matches.Results) list.Items.Add(hit);
            if (list.Items.Count>0) list.SelectedIndex=0;
            window.CancelButton=cancel;
            body.Controls.Add(heading,0,0);
            body.Controls.Add(list,0,1);
            body.Controls.Add(detail,0,2);
            body.Controls.Add(buttons,0,3);
            window.Controls.Add(body);
            return window;
        }

        bool WaitForSave(bool partial)
        {
            using (var popup=new Form { Text="等待游戏保存", ClientSize=new Size(490,196), Font=Font,
                StartPosition=FormStartPosition.CenterParent, FormBorderStyle=FormBorderStyle.FixedDialog,
                MaximizeBox=false, MinimizeBox=false, BackColor=AppTheme.Canvas, ForeColor=AppTheme.Ink })
            {
                var body=AppTheme.Grid(2,2);
                body.Padding=new Padding(16);
                body.ColumnStyles.Add(new ColumnStyle(SizeType.Percent,60));
                body.ColumnStyles.Add(new ColumnStyle(SizeType.Percent,40));
                body.RowStyles.Add(new RowStyle(SizeType.Percent,100));
                body.RowStyles.Add(new RowStyle(SizeType.Absolute,53));
                var note=AppTheme.Label("已记录文件大小和修改时间。请保持此窗口打开，进入游戏保存一次，退出游戏后点「完成检测」。"+
                    (partial?"部分目录未扫描，建议选择更具体的游戏文件夹。":""));
                body.Controls.Add(note,0,0);
                body.SetColumnSpan(note,2);
                var done=new Button {Text="完成检测",DialogResult=DialogResult.OK,Dock=DockStyle.Fill};
                var cancel=new Button {Text="取消对比",DialogResult=DialogResult.Cancel,Dock=DockStyle.Fill};
                AppTheme.StyleButton(done,true);
                AppTheme.StyleButton(cancel);
                body.Controls.Add(done,0,1);
                body.Controls.Add(cancel,1,1);
                popup.Controls.Add(body);
                popup.CancelButton=cancel;
                return popup.ShowDialog(this)==DialogResult.OK;
            }
        }

        async Task Act(int action)
        {
            int i=Index;
            string root=i<0 ? Tag as string : paths[i];
            if (action==0)
            {
                string dir=Pick("选择游戏所在文件夹",root);
                if (dir==null || paths.Contains(dir,StringComparer.OrdinalIgnoreCase)) return;
                paths.Add(dir);
                covers.Add(GameLibrary.Cover(dir));
                RefreshShelf(true);
                shelf.Items[paths.Count-1].Selected=true;
            }
            else if (action==12) await Discover();
            else if (action==6) MessageBox.Show(this,GameTools.Components(),"运行环境");
            else if (action==4 || action==5 || action==10)
            {
                bool restore=action==5;
                SaveSearch.Match match=null;
                if (action==10)
                {
                    if (i<0) root=Pick("选择游戏文件夹，将查找游戏内及当前用户常用目录中的存档",root);
                    if (root==null) return;
                    SaveSearch before=null;
                    while (true)
                    {
                        info.Text=before==null ? "正在识别存档…" : "正在对比文件变化…";
                        SaveSearch matches;
                        try { matches=await Task.Run(()=>SaveSearch.Detect(root,before)); }
                        finally { info.Text=root; }
                        using (var choices=SaveChoices(matches))
                        {
                            var response=choices.ShowDialog(this);
                            var hit=choices.Tag as SaveSearch.Match;
                            if (response==DialogResult.Yes) {
                                if (before!=null) before=null;
                                else {
                                    info.Text="正在记录存档前的状态…";
                                    try { before=await Task.Run(()=>SaveSearch.Find(root)); }
                                    finally { info.Text=root; }
                                    if (!WaitForSave(before.Partial)) before=null;
                                }
                                continue;
                            }
                            if (response==DialogResult.No || response==DialogResult.Ignore) {
                                bool clear=response==DialogResult.Ignore;
                                GameTools.Set(SaveHints.Key(root),clear ? "" : SaveHints.Remember(hit));
                                GameTools.Set(GameLibrary.Key(root,"AutoTarget"),"");
                                info.Text=clear ? "已清除本游戏的识别记忆。" : "已记住本游戏的位置，下次识别时优先显示。";
                                before=null;
                                continue;
                            }
                            if (response==DialogResult.OK) match=hit;
                            else if (response!=DialogResult.Retry) return;
                            break;
                        }
                    }
                }
                string source=match!=null ? match.Folder :
                    Pick(restore?"选择备份文件夹":"选择存档文件夹，请勿选整个游戏",restore || root==null ? "" : GameTools.Saves(root));
                if (source==null) return;
                string parent=Pick(restore?"选择恢复位置，将新建 Restored 文件夹，不覆盖现有存档":"选择备份位置，将新建 Backup 文件夹",restore ? root : "");
                if (parent==null) return;
                info.Text="正在复制存档…";
                string output=await Task.Run(()=>match==null ? GameTools.Snapshot(source,parent,restore) :
                    GameTools.CopyDetected(match,parent));
                info.Text="完成  "+output;
                MessageBox.Show(this,output+(restore?"\n请确认后将文件移到游戏要求的位置。":""),"存档已复制");
            }
            else if (i<0) info.Text="请先选择库中的游戏。";
            else if (action==11) await Play(root);
            else if (action==13) {
                if (ChooseProgram(root,false)!=null) { RefreshShelf(false); shelf.Items[i].Selected=true; }
            }
            else if (action==14) await AutoBackup(root);
            else if (action==8 || action==9)
            {
                bool create=action==8;
                string key;
                using (var sha=System.Security.Cryptography.SHA256.Create())
                    key=BitConverter.ToString(sha.ComputeHash(System.Text.Encoding.UTF8.GetBytes(root.ToUpperInvariant())));
                string index=Path.Combine(PublicTransfers.Home,"Integrity",key+".txt");
                if (!create && !File.Exists(index)) { info.Text="请先在游戏正常时保存文件清单。";return; }
                if (create && MessageBox.Show(this,"用当前文件建立或替换本机核对清单？请确认游戏文件完整。","保存文件清单",MessageBoxButtons.OKCancel)!=DialogResult.OK) return;
                info.Text="正在计算文件校验值…";
                string report=await Task.Run(()=>GameTools.Integrity(root,index,create));
                info.Text=paths[i];
                MessageBox.Show(this,report,"文件完整性");
            }
            else if (action==1)
            {
                using (var d=new OpenFileDialog { Filter="封面|*.png;*.jpg;*.jpeg" })
                {
                    if (d.ShowDialog(this)!=DialogResult.OK) return;
                    using (var pic=GameTools.Picture(d.FileName,256)) if (pic==null) throw new IOException("请选择本地小于 16 MiB 的图片。");
                    covers[i]=d.FileName; RefreshShelf(true);
                }
            }
            else if (action==2)
            {
                if (!Directory.Exists(root)) throw new IOException("目录不存在。");
                System.Diagnostics.Process.Start(Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.Windows),"explorer.exe"),"\""+root+"\"");
            }
            else if (action==3) { GameTools.Set(SaveHints.Key(root),"");
                foreach (string name in new[]{"AutoTarget","AutoScope","Program","Played"}) GameTools.Set(GameLibrary.Key(root,name),"");
                paths.RemoveAt(i); covers.RemoveAt(i); RefreshShelf(true); info.Text="已移出资源库，保留游戏文件。"; }
            else if (action==7) MessageBox.Show(this,await Task.Run(()=>GameTools.Crashes(root)),"闪退诊断 · 本机应用日志");
        }
    }
}
