using System;
using System.IO;
using System.Linq;
using System.Drawing;
using System.Windows.Forms;
using System.Collections.Generic;
using System.Threading.Tasks;

namespace DirectUnzip
{
    internal sealed partial class GameShelf : UserControl
    {
        // Keep native selection, scrolling and keyboard handling. Painting visible rows here
        // also works when the native details view skips its owner-draw notifications.
        private sealed class GameList : ListView
        {
            internal GameList()
            {
                SetStyle(ControlStyles.UserPaint | ControlStyles.AllPaintingInWmPaint |
                    ControlStyles.OptimizedDoubleBuffer | ControlStyles.ResizeRedraw, true);
                SelectedIndexChanged+=delegate { Invalidate(); };
                GotFocus+=delegate { Invalidate(); };
                LostFocus+=delegate { Invalidate(); };
            }
            protected override void OnPaint(PaintEventArgs e)
            {
                e.Graphics.Clear(BackColor);
                if(Items.Count==0 || Columns.Count==0) return;
                var top=TopItem;
                for(int i=top==null ? 0 : top.Index;i<Items.Count;i++) {
                    var item=Items[i];
                    var bounds=item.Bounds;
                    if(bounds.Top>=ClientSize.Height) break;
                    if(!bounds.IntersectsWith(e.ClipRectangle)) continue;
                    var state=item.Selected ? ListViewItemStates.Selected : (ListViewItemStates)0;
                    OnDrawItem(new DrawListViewItemEventArgs(e.Graphics,item,bounds,i,state));
                }
            }
        }

        readonly ListView shelf = new GameList { Dock=DockStyle.Fill, MultiSelect=false, HideSelection=false };
        readonly ImageList images = new ImageList { ImageSize=new Size(100,100), ColorDepth=ColorDepth.Depth32Bit };
        readonly List<string> paths = new List<string>(), covers = new List<string>();
        readonly TextBox info=new TextBox { Dock=DockStyle.Fill,ReadOnly=true,Multiline=true,
            BackColor=AppTheme.Surface,ForeColor=AppTheme.Ink,BorderStyle=BorderStyle.None,ScrollBars=ScrollBars.Vertical,
            Text="添加游戏文件夹后自动识别启动程序。选中游戏，双击或点「启动游戏」。" };
        readonly Label empty=new Label { Dock=DockStyle.Fill,TextAlign=ContentAlignment.MiddleCenter,
            ForeColor=AppTheme.Muted,BackColor=AppTheme.Field,Text="还没有添加游戏\r\n\r\n选择游戏文件夹，或批量扫描总目录" };
        readonly Label count=AppTheme.Label("我的游戏",true);
        readonly CheckBox immediate=new ThemeCheckBox { Text="添加后立即启动",Dock=DockStyle.Fill,
            ForeColor=Color.White,BackColor=Color.Transparent,Margin=new Padding(5,0,0,0) };
        readonly Button[] commands=new Button[16];
        bool busy,playing;

        internal event Action ReturnRequested;
        readonly Button back=new ActionButton {Text="返回解压",Dock=DockStyle.Fill};
        readonly Button rename=new ActionButton {Text="自定义名称",Dock=DockStyle.Fill};
        readonly TextBox nickname=new TextBox {MaxLength=80,Dock=DockStyle.Fill,AccessibleName="自定义游戏名称"};
        readonly TableLayoutPanel editor=AppTheme.Grid(3,2);

        internal bool MayClose()
        {
            return !busy || (playing && MessageBox.Show(this,"关闭解读会停止本次计时并跳过退出备份，游戏仍将继续。确定关闭？",
                "游戏资源库",MessageBoxButtons.YesNo)==DialogResult.Yes);
        }

        void EditName(bool editing)
        {
            if (editing && Index<0) {info.Text="请先选择一个游戏。";return;}
            editor.Visible=editing;
            info.Visible=!editing;
            immediate.Enabled=rename.Enabled=!editing;
            foreach(var command in commands) command.Enabled=!editing;
            if(editing) {
                nickname.Text=GameLibrary.Title(paths[Index]);
                nickname.SelectAll();
                nickname.Focus();
            } else shelf.Focus();
        }

        void SaveName(string value)
        {
            int i=Index;
            if(i<0) return;
            try {
                GameTools.Set(GameLibrary.Key(paths[i],"Alias"),value.Trim());
                shelf.Items[i].Text=GameLibrary.Title(paths[i]);
                info.Text=Summary(paths[i]);
                EditName(false);
            } catch(Exception e) {MessageBox.Show(this,e.Message,"无法保存名称");}
        }

        Control NameEditor()
        {
            var area=new Panel {Dock=DockStyle.Fill,Margin=Padding.Empty};
            AppTheme.StyleField(nickname);
            editor.Dock=DockStyle.Top;
            editor.Height=70;
            editor.Visible=false;
            editor.RowStyles.Add(new RowStyle(SizeType.Absolute,31));
            editor.RowStyles.Add(new RowStyle(SizeType.Absolute,38));
            editor.Controls.Add(nickname,0,0);
            editor.SetColumnSpan(nickname,3);
            foreach(string text in new[]{"保存名称","恢复默认","取消"}) {
                int column=editor.ColumnStyles.Count;
                editor.ColumnStyles.Add(new ColumnStyle(SizeType.Percent,33.33f));
                var button=new ActionButton {Text=text,Dock=DockStyle.Fill};
                AppTheme.StyleButton(button,column==0);
                button.Click+=delegate {
                    if(column==2) EditName(false);
                    else SaveName(column==0 ? nickname.Text : "");
                };
                editor.Controls.Add(button,column,1);
            }
            nickname.KeyDown+=(sender,e)=>{
                if(e.KeyCode==Keys.Enter) {e.SuppressKeyPress=true;SaveName(nickname.Text);}
            };
            area.Controls.Add(editor);
            area.Controls.Add(info);
            return area;
        }

        internal bool CancelNameEdit()
        {
            if(!editor.Visible) return false;
            EditName(false);
            return true;
        }

        internal void ReturnHome()
        {
            if(editor.Visible) EditName(false);
            if((!busy || playing) && ReturnRequested!=null) ReturnRequested();
        }

        TableLayoutPanel Actions(int columns,params int[] items)
        {
            int rows=items.Length/columns;
            var group=AppTheme.Grid(columns,rows);
            for(int i=0;i<columns;i++) group.ColumnStyles.Add(new ColumnStyle(SizeType.Percent,100f/columns));
            for(int i=0;i<rows;i++) group.RowStyles.Add(new RowStyle(SizeType.Percent,100f/rows));
            for(int i=0;i<items.Length;i++) group.Controls.Add(commands[items[i]],i%columns,i/columns);
            return group;
        }

        async void RunAction(int action)
        {
            if(busy) return;
            busy=true;
            foreach(var command in commands) command.Enabled=false;
            rename.Enabled=immediate.Enabled=shelf.Enabled=false;
            try {await Act(action);}
            catch(Exception error) {if(!IsDisposed) MessageBox.Show(this,error.Message,Text);}
            finally {
                busy=false;
                if(!IsDisposed) {
                    foreach(var command in commands) command.Enabled=true;
                    rename.Enabled=immediate.Enabled=shelf.Enabled=true;
                }
            }
        }

        internal GameShelf(string current)
        {
            Text = "游戏资源库";
            Dock=DockStyle.Fill;
            Font = new Font("Microsoft YaHei UI",9);
            AutoScaleMode=AutoScaleMode.Dpi;
            BackColor = Color.Transparent;
            ForeColor = AppTheme.Ink;
            string[] actions={"添加游戏","选择封面","打开目录","移出库","备份存档","恢复到新目录","运行环境","闪退诊断",
                "保存文件清单","核对文件","自动识别存档","启动游戏","批量添加","设置启动程序","退出备份","重新识别"};
            for(int i=0;i<actions.Length;i++) {
                int action=i;
                var b=commands[i]=new ActionButton {Text=actions[i],Dock=DockStyle.Fill};
                AppTheme.StyleButton(b,i==11 || i==0,i==10 || i==12 || i==14);
                b.Click+=delegate {
                    if(action==1 && Index>=0 && File.Exists(covers[Index]) &&
                        string.Equals(Path.GetDirectoryName(covers[Index]),PageArtwork.DirectoryPath,StringComparison.OrdinalIgnoreCase)) {
                        var menu=new ContextMenuStrip();
                        menu.Items.Add("选择新封面…",null,delegate {RunAction(1);});
                        menu.Items.Add("调整当前图片…",null,delegate {RunAction(16);});
                        menu.Closed+=delegate {menu.Dispose();};
                        menu.Show(b,new Point(0,b.Height));
                    } else RunAction(action);
                };
            }
            var body=AppTheme.Grid(3,3);
            body.Padding=new Padding(14);
            body.RowStyles.Add(new RowStyle(SizeType.Absolute,94));
            body.RowStyles.Add(new RowStyle(SizeType.Absolute,12));
            body.RowStyles.Add(new RowStyle(SizeType.Percent,100));
            body.ColumnStyles.Add(new ColumnStyle(SizeType.Percent,42));
            body.ColumnStyles.Add(new ColumnStyle(SizeType.Absolute,12));
            body.ColumnStyles.Add(new ColumnStyle(SizeType.Percent,58));
            var add=AppTheme.Grid(1,2);
            add.RowStyles.Add(new RowStyle(SizeType.Percent,100));
            add.RowStyles.Add(new RowStyle(SizeType.Absolute,27));
            AppTheme.StyleButton(back,false,true);
            back.Click+=delegate {ReturnHome();};
            var top=AppTheme.Grid(3,1);
            foreach(var b in new[]{back,commands[0],commands[12]}) {
                top.ColumnStyles.Add(new ColumnStyle(SizeType.Percent,33.33f));
                top.Controls.Add(b,top.Controls.Count,0);
            }
            add.Controls.Add(top,0,0);
            add.Controls.Add(immediate,0,1);
            var banner=AppTheme.Banner("游戏资源库","L I B R A R Y    /    计时与存档",add);
            body.Controls.Add(banner,0,0);
            body.SetColumnSpan(banner,3);

            var library=AppTheme.Grid(1,3);
            library.RowStyles.Add(new RowStyle(SizeType.Absolute,38));
            library.RowStyles.Add(new RowStyle(SizeType.Percent,100));
            library.RowStyles.Add(new RowStyle(SizeType.Absolute,44));
            library.Controls.Add(count,0,0);
            images.ImageSize=new Size(64,64);
            info.AccessibleName="游戏信息与启动路径";
            shelf.View=View.Details;
            shelf.ShowGroups=false;
            shelf.HeaderStyle=ColumnHeaderStyle.None;
            shelf.FullRowSelect=true;
            shelf.BorderStyle=BorderStyle.None;
            shelf.LargeImageList=images;
            shelf.SmallImageList=images;
            shelf.ShowItemToolTips=true;
            shelf.BackColor=AppTheme.Surface;
            shelf.ForeColor=AppTheme.Ink;
            shelf.Columns.Add("游戏");
            shelf.Resize+=delegate {FitLibrary();};
            shelf.OwnerDraw=true;
            shelf.DrawItem+=DrawGame;
            shelf.SelectedIndexChanged+=delegate {
                if(editor.Visible) EditName(false);
                if (!busy && Index>=0 && Index<paths.Count) info.Text=Summary(paths[Index]);
            };
            shelf.ItemActivate+=delegate {if(Index>=0) commands[11].PerformClick();};
            var content=new Panel {Dock=DockStyle.Fill,Margin=new Padding(3)};
            content.Controls.Add(empty);
            content.Controls.Add(shelf);
            library.Controls.Add(content,0,1);
            library.Controls.Add(Actions(3,1,2,3),0,2);
            body.Controls.Add(AppTheme.Card(library,new Padding(10)),0,2);

            var detail=AppTheme.Grid(1,7);
            foreach(int height in new[]{32,0,45,31,76,31,76})
                detail.RowStyles.Add(height==0 ? new RowStyle(SizeType.Percent,100) : new RowStyle(SizeType.Absolute,height));
            var heading=AppTheme.Grid(2,1);
            heading.ColumnStyles.Add(new ColumnStyle(SizeType.Percent,100));
            heading.ColumnStyles.Add(new ColumnStyle(SizeType.Absolute,118));
            heading.Controls.Add(AppTheme.Label("游戏详情",true),0,0);
            AppTheme.StyleButton(rename,false,true);
            rename.Click+=delegate {EditName(true);};
            shelf.KeyDown+=(sender,e)=>{if(e.KeyCode==Keys.F2 && !busy) EditName(true);};
            heading.Controls.Add(rename,1,0);
            detail.Controls.Add(heading,0,0);
            detail.Controls.Add(NameEditor(),0,1);
            detail.Controls.Add(Actions(3,11,13,15),0,2);
            detail.Controls.Add(AppTheme.Label("存档管理",true),0,3);
            detail.Controls.Add(Actions(2,10,14,4,5),0,4);
            detail.Controls.Add(AppTheme.Label("文件与诊断",true),0,5);
            detail.Controls.Add(Actions(2,8,9,6,7),0,6);
            body.Controls.Add(AppTheme.Card(detail,new Padding(13,9,13,11)),2,2);
            detailBody=body;
            Controls.Add(body);
            Load+=delegate {
                if(overview!=null)return;
                EnsureShelf();
                if(paths.Count>0 && Index<0)SelectGame(0);
            };
            foreach (string row in GameTools.Get("Library").Split('\n'))
            {
                var pair=row.Split('|');
                if (pair.Length==2 && pair[0].Length>0) { paths.Add(pair[0]); covers.Add(pair[1]); }
            }
            if (!string.IsNullOrEmpty(current)) info.Text="上次解压到 " + current + "。点「添加游戏」可选该目录。";
            Tag=current;
        }

        internal void SyncImports()
        {
            if(busy || editor.Visible)return;
            int old=paths.Count;
            var known=new HashSet<string>(paths,StringComparer.OrdinalIgnoreCase);
            foreach(string row in GameTools.Get("Library").Split('\n')) {
                var pair=row.Split('|');
                if(pair.Length==2 && pair[0]!="" && known.Add(pair[0])) {
                    paths.Add(pair[0]); covers.Add(pair[1]);
                }
            }
            if(old==paths.Count)return;
            shelfReady=false;
            if(overview!=null) BuildOverview(old);
            else EnsureShelf();
        }

        void FitLibrary()
        {
            shelf.Columns[0].Width=Math.Max(80,shelf.ClientSize.Width-2);
            if(shelf.IsHandleCreated && shelf.Visible && shelf.ClientSize.Height>0 && shelf.Items.Count>0 &&
                shelf.TopItem!=null && shelf.Items[0].Bounds.Top>0)
                shelf.Items[0].EnsureVisible();
        }

        void DrawGame(object sender,DrawListViewItemEventArgs e)
        {
            if(e.ItemIndex<0 || e.ItemIndex>=paths.Count) return;
            var box=Rectangle.Inflate(e.Bounds,-1,-3);
            if(box.Width<60 || box.Height<15) return;
            bool active=e.Item.Selected;
            e.Graphics.SmoothingMode=System.Drawing.Drawing2D.SmoothingMode.AntiAlias;
            using(var background=new SolidBrush(shelf.BackColor)) e.Graphics.FillRectangle(background,e.Bounds);
            using(var shape=AppTheme.RoundRectangle(box,10))
            using(var fill=new SolidBrush(active?AppTheme.Tint:AppTheme.Field))
            using(var border=new Pen(active?AppTheme.Accent:AppTheme.Border)) {
                e.Graphics.FillPath(fill,shape);
                e.Graphics.DrawPath(border,shape);
            }
            if(active) {
                using(var strip=new SolidBrush(AppTheme.Dark?Color.FromArgb(255,202,130):AppTheme.Accent))
                    e.Graphics.FillRectangle(strip,box.Left+2,box.Top+11,3,box.Height-22);
            }
            int size=box.Height-14;
            using (var image=images.Images[e.ItemIndex]) {
                e.Graphics.InterpolationMode=System.Drawing.Drawing2D.InterpolationMode.HighQualityBicubic;
                e.Graphics.DrawImage(image,new Rectangle(box.Left+10,box.Top+7,size,size));
            }
            var area=new Rectangle(box.Left+size+16,box.Top+3,box.Width-size-24,box.Height-6);
            var flags=TextFormatFlags.WordBreak|TextFormatFlags.EndEllipsis|TextFormatFlags.NoPrefix|TextFormatFlags.NoPadding;
            using(var font=new Font(shelf.Font,active ? FontStyle.Bold : FontStyle.Regular)) {
                Size extent=TextRenderer.MeasureText(e.Graphics,e.Item.Text,font,area.Size,flags);
                int line=shelf.Font.Height+3;
                bool subtitle=extent.Height+line<=area.Height;
                int total=extent.Height+(subtitle?line:0);
                area.Y+=Math.Max(0,(area.Height-total)/2);
                area.Height=Math.Min(area.Height,total);
                if(subtitle) {
                    var meta=new Rectangle(area.Left,area.Bottom-line+2,area.Width,line);
                    TextRenderer.DrawText(e.Graphics,(string)e.Item.Tag,shelf.Font,meta,AppTheme.Muted,
                            TextFormatFlags.SingleLine|TextFormatFlags.EndEllipsis|TextFormatFlags.NoPadding);
                    area.Height-=line;
                }
                TextRenderer.DrawText(e.Graphics,e.Item.Text,font,area,AppTheme.Ink,flags);
            }
            if(e.Item.Focused && shelf.Focused) e.DrawFocusRectangle();
        }

        protected override void Dispose(bool disposing) { if (disposing) images.Dispose(); base.Dispose(disposing); }
        int Index { get { return shelf.SelectedIndices.Count == 0 ? -1 : shelf.SelectedIndices[0]; } }
        void UpdatePlayTime(int index)
        {
            if(index<0 || index>=shelf.Items.Count) return;
            shelf.Items[index].Tag=PlayTimeLabel(index);
            shelf.Invalidate();
        }
        string PlayTimeLabel(int index)
        {
            long seconds=GameLibrary.Played(paths[index]);
            return seconds>0 ? "累计  "+GameLibrary.Duration(seconds) : "尚未游玩";
        }
        int iconGeneration;
        static Image IconFor(string path,string file)
        {
            var cover=GameTools.Picture(file,256);
            if (cover==null) {
                string exe=GameLibrary.ProgramFor(path);
                if (exe!="") try {
                    GameLibrary.Validate(path,exe);
                    using (var icon=Icon.ExtractAssociatedIcon(exe)) if (icon!=null) cover=icon.ToBitmap();
                } catch (Exception) { }
            }
            if(cover!=null && cover.Tag is PictureStyle) {
                var tile=new Bitmap(128,128);
                using(var g=Graphics.FromImage(tile))PictureStyle.Display(g,cover,new Rectangle(0,0,128,128));
                cover.Dispose();cover=tile;
            }
            return cover;
        }

        async void LoadLibraryIcons(int generation)
        {
            for(int i=0;i<paths.Count;i++) {
                if(IsDisposed || generation!=iconGeneration)return;
                string root=paths[i],source=covers[i];
                try {
                    using(var cover=await Task.Run(()=>IconFor(root,source))) {
                        if(IsDisposed || generation!=iconGeneration)return;
                        if(cover!=null) {
                            images.Images[i]=cover;
                            shelf.Invalidate(shelf.Items[i].Bounds);
                        }
                    }
                } catch(Exception) { /* Leave the placeholder if the image is not accessible. */ }
            }
        }

        void RefreshShelf(bool persist)
        {
            if (persist) GameTools.Set("Library",string.Join("\n",paths.Select((p,i) => p+"|"+covers[i])));
            count.Text="我的游戏  ·  "+paths.Count;
            empty.Visible=paths.Count==0;
            shelf.Visible=paths.Count!=0;
            if(paths.Count!=0) shelf.BringToFront(); else empty.BringToFront();
            int generation=++iconGeneration;
            shelf.BeginUpdate();
            try {
                shelf.Items.Clear(); images.Images.Clear();
                // Materialize the native list before releasing the one shared placeholder.
                var handle=images.Handle;
                using(var placeholder=SystemIcons.Application.ToBitmap())
                for (int i=0;i<paths.Count;i++)
                {
                    images.Images.Add(placeholder);
                    shelf.Items.Add(new ListViewItem(GameLibrary.Title(paths[i]),i) { ToolTipText=paths[i] });
                    UpdatePlayTime(i);
                }
            } finally {shelf.EndUpdate();}
            FitLibrary();
            LoadLibraryIcons(generation);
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
            var compare=new ActionButton { Text=matches.Hints.Compared?"返回全部结果":"开始对比",DialogResult=DialogResult.Yes };
            var remember=new ActionButton { Text="记住位置", DialogResult=DialogResult.No,Enabled=false };
            var forget=new ActionButton { Text="清除记忆", DialogResult=DialogResult.Ignore,Enabled=!string.IsNullOrEmpty(matches.Hints.Preference) };
            var backup=new ActionButton { Text="选择备份位置…",DialogResult=DialogResult.OK, Enabled=matches.Results.Count>0 };
            var manual=new ActionButton { Text="手动选择存档…",DialogResult=DialogResult.Retry };
            var cancel=new ActionButton { Text="取消",DialogResult=DialogResult.Cancel };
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
                var done=new ActionButton {Text="完成检测",DialogResult=DialogResult.OK,Dock=DockStyle.Fill};
                var cancel=new ActionButton {Text="取消对比",DialogResult=DialogResult.Cancel,Dock=DockStyle.Fill};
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
                if(dir!=null) await AddFolder(dir,immediate.Checked);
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
                if(!restore) Versions.Record(root,output,source,match!=null && match.SelectedFiles==null);
                info.Text="完成  "+output;
                MessageBox.Show(this,output+(restore?"\n请确认后将文件移到游戏要求的位置。":""),"存档已复制");
            }
            else if (i<0) info.Text="请先选择库中的游戏。";
            else if (action==11) await Play(root);
            else if (action==13) {
                if (ChooseProgram(root)!=null) { RefreshShelf(false); SelectGame(i); }
            }
            else if (action==14) await AutoBackup(root);
            else if (action==15) await Identify(root);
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
            else if (action==1 || action==16)
            {
                using (var d=new OpenFileDialog { Filter="封面|*.png;*.jpg;*.jpeg;*.webp;*.bmp;*.gif" })
                {
                    if (action==1 && d.ShowDialog(this)!=DialogResult.OK) return;
                    string path=action==16?covers[i]:d.FileName;
                    string key=!string.IsNullOrWhiteSpace(covers[i]) && string.Equals(Path.GetDirectoryName(covers[i]),PageArtwork.DirectoryPath,StringComparison.OrdinalIgnoreCase)
                        && System.Text.RegularExpressions.Regex.IsMatch(Path.GetFileNameWithoutExtension(covers[i]),@"\ACover-[a-f0-9]{32}\z")
                        ?Path.GetFileNameWithoutExtension(covers[i]):"Cover-"+Guid.NewGuid().ToString("N");
                    using(var pic=GameTools.Picture(path,1280)) {
                        if(pic==null)throw new IOException(PageArtwork.ReadError(path));
                        using(var crop=PictureCrop.Edit(this,pic,1.4f,key,action==16)) {
                            if(crop==null)return;
                            PageArtwork.Store(PageArtwork.DirectoryPath,key,crop);
                            GameTools.Set("ArtStyle."+key,((PictureStyle)crop.Tag).Encode());
                            covers[i]=PageArtwork.FileFor(PageArtwork.DirectoryPath,key);
                            RefreshShelf(true); SelectGame(i);
                        }
                    }
                }
            }
            else if (action==2)
            {
                if (!Directory.Exists(root)) throw new IOException("目录不存在。");
                System.Diagnostics.Process.Start(Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.Windows),"explorer.exe"),"\""+root+"\"");
            }
            else if (action==3) { GameTools.Set(SaveHints.Key(root),"");
                foreach (string name in new[]{"AutoTarget","AutoScope","Program","Detected","Played","Alias"}) GameTools.Set(GameLibrary.Key(root,name),"");
                paths.RemoveAt(i); covers.RemoveAt(i); RefreshShelf(true); info.Text="已移出资源库，保留游戏文件。"; }
            else if (action==7) MessageBox.Show(this,await Task.Run(()=>GameTools.Crashes(root)),"闪退诊断 · 本机应用日志");
        }
    }
}
