using System;
using System.IO;
using System.Linq;
using System.Drawing;
using System.Windows.Forms;
using System.Collections.Generic;
using System.Threading.Tasks;

namespace DirectUnzip
{
    internal sealed class GameShelf : Form
    {
        readonly ListView shelf = new ListView { Dock=DockStyle.Fill, MultiSelect=false, HideSelection=false };
        readonly ImageList images = new ImageList { ImageSize=new Size(100,100), ColorDepth=ColorDepth.Depth32Bit };
        readonly List<string> paths = new List<string>(), covers = new List<string>();
        readonly Label info = AppTheme.Label("选中游戏后点「自动识别存档」，也可以手动备份到新目录。");
        bool busy;
        internal GameShelf(string current)
        {
            Text = "游戏资源库";
            ClientSize = new Size(735,510);
            MinimumSize = new Size(650,480);
            StartPosition = FormStartPosition.CenterParent;
            Font = new Font("Microsoft YaHei UI",9);
            BackColor = AppTheme.Canvas;
            ForeColor = AppTheme.Ink;
            var body = AppTheme.Grid(1,3);
            body.Padding = new Padding(14);
            body.RowStyles.Add(new RowStyle(SizeType.Percent,100));
            body.RowStyles.Add(new RowStyle(SizeType.Absolute,46));
            body.RowStyles.Add(new RowStyle(SizeType.Absolute,135));
            shelf.LargeImageList = images;
            shelf.ShowItemToolTips = true;
            shelf.BackColor = AppTheme.Field;
            shelf.ForeColor = AppTheme.Ink;
            shelf.SelectedIndexChanged += delegate { if (Index >= 0 && Index < paths.Count) info.Text = paths[Index]; };
            body.Controls.Add(shelf,0,0);
            body.Controls.Add(info,0,1);
            var tools = AppTheme.Grid(4,3);
            for (int i=0;i<4;i++) tools.ColumnStyles.Add(new ColumnStyle(SizeType.Percent,25));
            string[] actions={"添加游戏","选择封面","打开目录","移出库","备份存档","恢复到新目录","运行环境","闪退诊断","保存文件清单","核对文件","自动识别存档"};
            for (int i=0;i<actions.Length;i++)
            {
                int index=i;
                var b=new Button { Text=actions[i], Dock=DockStyle.Fill };
                AppTheme.StyleButton(b,i==0 || i==10,i==4 || i==5);
                b.Click += async delegate {
                    if (busy) return;
                    busy=true;
                    tools.Enabled=false;
                    try { await Act(index); }
                    catch (Exception e) { MessageBox.Show(this,e.Message,Text); }
                    finally { busy=false; tools.Enabled=true; }
                };
                tools.Controls.Add(b,i%4,i/4);
            }
            body.Controls.Add(tools,0,2);
            Controls.Add(body);
            FormClosing += (s,e) => e.Cancel=busy;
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
            var window=new Form { Text="自动识别存档", ClientSize=new Size(690,370),
                MinimumSize=new Size(540,330), StartPosition=FormStartPosition.CenterParent,
                MinimizeBox=false, MaximizeBox=false, BackColor=AppTheme.Canvas, ForeColor=AppTheme.Ink,
                Font=new Font("Microsoft YaHei UI",9) };
            var body=AppTheme.Grid(1,4);
            body.Padding=new Padding(14);
            body.RowStyles.Add(new RowStyle(SizeType.Absolute,52));
            body.RowStyles.Add(new RowStyle(SizeType.Percent,100));
            body.RowStyles.Add(new RowStyle(SizeType.Absolute,64));
            body.RowStyles.Add(new RowStyle(SizeType.Absolute,44));
            var heading=AppTheme.Label((matches.Results.Count==0
                ? "未找到常见存档。请先在游戏内保存一次，或手动选择存档目录。"
                : "找到 "+matches.Results.Count+" 个可能的位置。请退出游戏并确认备份范围。")+
                (matches.Partial?"\r\n部分目录未扫描，可选择更具体的游戏文件夹。":""));
            var list=new ListBox { Dock=DockStyle.Fill, IntegralHeight=false, HorizontalScrollbar=true,
                BackColor=AppTheme.Field, ForeColor=AppTheme.Ink };
            var detail=new TextBox { Dock=DockStyle.Fill, ReadOnly=true, Multiline=true, ScrollBars=ScrollBars.Vertical,
                BackColor=AppTheme.Canvas, ForeColor=AppTheme.Ink, BorderStyle=BorderStyle.None };
            var buttons=AppTheme.Grid(3,1);
            var backup=new Button { Text="选择备份位置…",DialogResult=DialogResult.OK, Enabled=matches.Results.Count>0 };
            var manual=new Button { Text="手动选择存档…",DialogResult=DialogResult.Retry };
            var cancel=new Button { Text="取消",DialogResult=DialogResult.Cancel };
            foreach (var button in new[]{backup,manual,cancel}) {
                buttons.ColumnStyles.Add(new ColumnStyle(SizeType.Percent,33.33f));
                AppTheme.StyleButton(button,button==backup);
                button.Dock=DockStyle.Fill;
                buttons.Controls.Add(button,buttons.Controls.Count,0);
            }
            list.SelectedIndexChanged += delegate {
                var selected=list.SelectedItem as SaveSearch.Match;
                window.Tag=selected;
                backup.Enabled=selected!=null;
                if (selected==null) { detail.Text=""; return; }
                string preview=selected.SelectedFiles==null ? "" : "\r\n"+
                    string.Join("、",selected.SelectedFiles.OrderBy(n=>n,StringComparer.OrdinalIgnoreCase).Take(4))+
                    (selected.SelectedFiles.Count>4 ? "…" : "");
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

        async Task Act(int action)
        {
            int i=Index;
            string root=i<0 ? Tag as string : paths[i];
            if (action==0)
            {
                string dir=Pick("选择游戏所在文件夹",root);
                if (dir==null || paths.Contains(dir,StringComparer.OrdinalIgnoreCase)) return;
                paths.Add(dir);
                covers.Add(new[]{"cover.jpg","cover.png","folder.jpg"}.Select(n=>Path.Combine(dir,n)).FirstOrDefault(File.Exists)??"");
                RefreshShelf(true);
                shelf.Items[paths.Count-1].Selected=true;
            }
            else if (action==6) MessageBox.Show(this,GameTools.Components(),"运行环境");
            else if (action==4 || action==5 || action==10)
            {
                bool restore=action==5;
                SaveSearch.Match match=null;
                if (action==10)
                {
                    if (i<0) root=Pick("选择游戏文件夹，将查找游戏内及当前用户常用目录中的存档",root);
                    if (root==null) return;
                    info.Text="正在识别存档…";
                    SaveSearch matches;
                    try { matches=await Task.Run(()=>SaveSearch.Find(root)); }
                    finally { info.Text=root; }
                    using (var choices=SaveChoices(matches))
                    {
                        var response=choices.ShowDialog(this);
                        if (response==DialogResult.OK) match=(SaveSearch.Match)choices.Tag;
                        else if (response!=DialogResult.Retry) return;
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
            else if (action==3) { paths.RemoveAt(i); covers.RemoveAt(i); RefreshShelf(true); info.Text="已移出资源库，保留游戏文件。"; }
            else if (action==7) MessageBox.Show(this,await Task.Run(()=>GameTools.Crashes(root)),"闪退诊断 · 本机应用日志");
        }
    }
}
