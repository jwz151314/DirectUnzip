using System;
using System.Drawing;
using System.IO;
using System.Linq;
using System.Windows.Forms;

namespace DirectUnzip
{
    internal sealed partial class MainForm
    {
        // Translate the whole page inside a clipped viewport. No layout changes per frame.
        sealed class PageHost : Panel
        {
            readonly Timer frames=new Timer {Interval=15};
            readonly System.Diagnostics.Stopwatch elapsed=new System.Diagnostics.Stopwatch();
            internal PageHost()
            {
                Margin=Padding.Empty;
                frames.Tick+=delegate {
                    double left=Math.Max(0,1-elapsed.Elapsed.TotalMilliseconds/165.0);
                    Top=(int)Math.Round(12*DeviceDpi/96.0*left*left);
                    if(Top==0)Finish();
                };
            }
            protected override CreateParams CreateParams
            {
                get {var p=base.CreateParams;p.ExStyle|=0x02000000;return p;}
            }
            internal void Finish()
            {
                frames.Stop();
                elapsed.Reset();
                Top=0;
            }
            internal void Reveal()
            {
                Finish();
                if(!Visible || !IsHandleCreated || !SystemInformation.IsMenuAnimationEnabled)return;
                Top=Math.Max(1,12*DeviceDpi/96);
                elapsed.Restart();
                frames.Start();
            }
            protected override void Dispose(bool disposing)
            {
                if(disposing)frames.Dispose();
                base.Dispose(disposing);
            }
        }
        readonly PageHost pages=new PageHost();
        readonly Button[] navigation=new Button[6];
        readonly Timer calendar=new Timer {Interval=60000};
        readonly Label recent=AppTheme.Label("");
        readonly Label appearance=AppTheme.Label("");
        Control startPage;
        VideoPackageDialog movie;
        int section=-1;

        internal static Button LinkButton(string caption,Action action,bool primary=false)
        {
            var button=new ActionButton {Text=caption,Dock=DockStyle.Fill,Margin=new Padding(3,4,3,4)};
            AppTheme.StyleButton(button,primary);
            button.Click+=delegate {action();};
            return button;
        }

        static Label Title(string caption,int points,Color ink)
        {
            var title=AppTheme.Label(caption);
            title.Font=new Font("Microsoft YaHei UI",points,FontStyle.Bold);
            title.ForeColor=ink;
            return title;
        }

        internal static TableLayoutPanel Rows(params int[] sizes)
        {
            var grid=AppTheme.Grid(1,sizes.Length);
            foreach(int n in sizes) grid.RowStyles.Add(n==0?new RowStyle(SizeType.Percent,100):new RowStyle(SizeType.Absolute,n));
            return grid;
        }

        void BuildShell()
        {
            var shellGrid=AppTheme.Grid(2,1);
            shellGrid.ColumnStyles.Add(new ColumnStyle(SizeType.Absolute,158));
            shellGrid.ColumnStyles.Add(new ColumnStyle(SizeType.Percent,100));
            var rail=Rows(85,52,52,52,52,52,52,0,52);
            rail.BackColor=AppTheme.Surface;
            rail.Padding=new Padding(12,8,12,18);
            var brand=Title("  解读",16,AppTheme.Ink);
            brand.Image=new Bitmap(Icon.ToBitmap(),30,30);
            brand.ImageAlign=ContentAlignment.MiddleLeft;
            brand.TextAlign=ContentAlignment.MiddleCenter;
            var iconImage=brand.Image;
            brand.Disposed+=delegate {iconImage.Dispose();};
            rail.Controls.Add(brand,0,0);
            string[] names={"首页","解压工作台","游戏库","视频封装","任务中心","设置"};
            for(int i=0;i<names.Length;i++) {
                int page=i;
                navigation[i]=LinkButton(names[i],()=>Navigate(page));
                rail.Controls.Add(navigation[i],0,i+1);
            }
            rail.Controls.Add(LinkButton("图片与外观",SceneMenu),0,8);
            shellGrid.Controls.Add(rail,0,0);
            var viewport=new Panel {Dock=DockStyle.Fill,Margin=Padding.Empty,BackColor=AppTheme.Canvas};
            viewport.Controls.Add(pages);
            viewport.ClientSizeChanged+=delegate {
                pages.Finish();
                pages.Bounds=viewport.ClientRectangle;
            };
            shellGrid.Controls.Add(viewport,1,0);
            pages.Bounds=viewport.ClientRectangle;
            pages.Controls.Add(extractionPage);
            var start=Rows(60,0,16,82,48,130);
            start.Padding=new Padding(28,14,28,22);
            var top=AppTheme.Grid(3,1);
            top.ColumnStyles.Add(new ColumnStyle(SizeType.Percent,100));
            top.ColumnStyles.Add(new ColumnStyle(SizeType.Absolute,150));
            top.ColumnStyles.Add(new ColumnStyle(SizeType.Absolute,106));
            top.Controls.Add(Title("首页",18,AppTheme.Ink),0,0);
            top.Controls.Add(appearance,1,0);
            var mode=LinkButton("切换明暗",()=>{AppTheme.Toggle(this);UpdateControls();});
            mode.Margin=new Padding(0,11,0,11);
            top.Controls.Add(mode,2,0);
            start.Controls.Add(top,0,0);
            var hero=new ScenePanel(0);
            var copy=Rows(0,28,49,28,60,0);
            copy.Padding=new Padding(32,0,18,0);
            copy.Controls.Add(Title("✦   快速解压",10,Color.FromArgb(255,222,158)),0,1);
            copy.Controls.Add(Title("拖入文件，开始解压",21,Color.White),0,2);
            var formats=AppTheme.Label("ZIP   ·   RAR   ·   7z   ·   MP4");
            formats.ForeColor=Color.White;
            copy.Controls.Add(formats,0,3);
            var actions=AppTheme.Grid(2,1);
            actions.ColumnStyles.Add(new ColumnStyle(SizeType.Absolute,139));
            actions.ColumnStyles.Add(new ColumnStyle(SizeType.Absolute,139));
            actions.Dock=DockStyle.Left;actions.Width=278;
            actions.Padding=new Padding(0,9,0,0);
            actions.Controls.Add(LinkButton("选择文件",()=>{Navigate(1);browse.PerformClick();},true),0,0);
            actions.Controls.Add(LinkButton("批量解压",()=>Navigate(4)),1,0);
            copy.Controls.Add(actions,0,4);
            hero.Controls.Add(copy);
            start.Controls.Add(hero,0,1);
            var task=AppTheme.Grid(2,1);
            task.ColumnStyles.Add(new ColumnStyle(SizeType.Percent,100));
            task.ColumnStyles.Add(new ColumnStyle(SizeType.Absolute,140));
            var message=AppTheme.Label("等待选择文件");
            status.TextChanged+=delegate {message.Text=status.Text;};
            task.Controls.Add(message,0,0);
            task.Controls.Add(LinkButton("查看任务",()=>Navigate(4)),1,0);
            start.Controls.Add(AppTheme.Card(task,new Padding(18,14,18,14)),0,3);
            var history=AppTheme.Grid(2,1);
            history.ColumnStyles.Add(new ColumnStyle(SizeType.Percent,100));
            history.ColumnStyles.Add(new ColumnStyle(SizeType.Absolute,112));
            history.Controls.Add(Title("最近使用",12,AppTheme.Ink),0,0);
            history.Controls.Add(LinkButton("查看全部",()=>{Navigate(1);organize.PerformClick();}),1,0);
            start.Controls.Add(history,0,4);
            recent.UseMnemonic=false;
            start.Controls.Add(AppTheme.Card(recent,new Padding(18,6,18,6)),0,5);
            startPage=start;
            pages.Controls.Add(start);
            Controls.Add(shellGrid);
            DateTime date=DateTime.Today;
            calendar.Tick+=delegate {if(date!=DateTime.Today){date=DateTime.Today;ReloadArt(this);}};
            calendar.Start();
            Disposed+=delegate {calendar.Dispose();};
            Navigate(0);
        }

        void ReloadArt(Control root)
        {
            var scene=root as ScenePanel;
            if(scene!=null) scene.RefreshScene();
            foreach(Control c in root.Controls) ReloadArt(c);
        }

        void SceneMenu()
        {
            var menu=new ContextMenuStrip();
            string[] keys={"","art","photo"};
            string[] names={"内置手绘 · 不联网","每日手绘 · 彩 雅介","每日实景 · 维基共享资源"};
            for(int i=0;i<keys.Length;i++) {
                int id=i;
                var item=new ToolStripMenuItem(names[i]) {Checked=SceneGallery.Source==keys[i]};
                item.Click+=delegate {
                    if(id!=0 && MessageBox.Show(this,"每天按需加载背景。图源 "+(id==1?"gakaisozai.up.seesaa.net":"thumb.wikimedia.org")+
                        " 可见 IP 地址。文件、游戏信息和自选图片留在本机。是否开启？","每日换图",MessageBoxButtons.YesNo)!=DialogResult.Yes) return;
                    GameTools.Set("DailyScene",keys[id]);
                    ReloadArt(this);
                    UpdateSourceLabel();
                };
                menu.Items.Add(item);
            }
            menu.Items.Add(new ToolStripSeparator());
            AddArtMenu(menu,"首页图片","Wallpaper");
            AddArtMenu(menu,"视频页图片","VideoScene");
            AddArtMenu(menu,"共用横幅图片","BannerScene");
            menu.Closed+=delegate {BeginInvoke((Action)menu.Dispose);};
            menu.Show(Cursor.Position);
        }
        void AddArtMenu(ContextMenuStrip menu,string label,string key) { var sub=new ToolStripMenuItem(label); sub.DropDownItems.Add("选择图片...",null,delegate { ChooseArt(key); }); sub.DropDownItems.Add("恢复默认",null,delegate { SetArt(key,""); }); menu.Items.Add(sub); }
        void ChooseArt(string key) { using(var d=new OpenFileDialog(){Filter="图片|*.jpg;*.jpeg;*.png;*.bmp;*.gif"}) { if(d.ShowDialog(this)!=DialogResult.OK)return; using(var pic=GameTools.Picture(d.FileName,256)) { if(pic==null) { MessageBox.Show(this,"图片无法读取或超过大小限制。","自定义图片"); return; } } SetArt(key,d.FileName); } }
        void SetArt(string key,string path) { try { GameTools.Set(key,path); if(key=="Wallpaper") SetWallpaper(); else if(key=="BannerScene") { AppTheme.ReloadBanner(); Invalidate(true); } else ReloadArt(this); } catch(Exception ex) { MessageBox.Show(this,ex.Message,"自定义图片"); } }
        void UpdateSourceLabel()
        {
            appearance.Text=SceneGallery.Source==""?"仅在本机处理":"每日换图已开启";
        }
        void Navigate(int target)
        {
            if(movie!=null && !movie.IsDisposed && movie.Busy) {System.Media.SystemSounds.Beep.Play();return;}
            if(operation!=null && target!=1)return;
            if(gamePage!=null && gamePage.Visible && !gamePage.CanLeave)return;
            if(gamePage!=null && gamePage.Visible && target!=2)gamePage.CancelNameEdit();
            if(movie!=null && !movie.IsDisposed && movie.Visible && target!=3)movie.HideDraft();
            if(target==4 || target==5) {
                Navigate(1);
                if(target==4)queue.PerformClick();else ToolsMenu();
                return;
            }
            if(target==2 && section==2){gamePage.Overview();pages.Reveal();return;}
            if(target==3 && section==3)return;
            bool changed=section!=-1 && section!=target;
            pages.Finish();
            section=target;
            for(int i=0;i<navigation.Length;i++)AppTheme.StyleButton(navigation[i],false,target==i);
            startPage.Visible=target==0;
            if(gamePage!=null)gamePage.Visible=false;
            extractionPage.Visible=target==1;
            AllowDrop=target<2;
            AcceptButton=target==1?extract:null;
            if(target==0) {
                UpdateSourceLabel();
                recent.Text="暂无解压记录";
                try {
                    if(File.Exists(GameSettings.History)) {
                        string rows=string.Join("\r\n\r\n",File.ReadLines(GameSettings.History).Take(3));
                        if(rows!="")recent.Text=rows;
                    }
                } catch(IOException) {} catch(UnauthorizedAccessException) {}
                startPage.BringToFront();
            } else if(target==1) extractionPage.BringToFront();
            else if(target==2) {SwitchPage(true);gamePage.Overview();}
            else if(target==3) {
                if(movie==null || movie.IsDisposed) {
                    bool video=archive==null?string.Equals(Path.GetExtension(input.Text),".mp4",StringComparison.OrdinalIgnoreCase):archive.IsMp4;
                    movie=new VideoPackageDialog(!video&&File.Exists(input.Text)?input.Text:null,video?input.Text:null);
                    movie.TopLevel=false;
                    movie.FormBorderStyle=FormBorderStyle.None;
                    movie.Dock=DockStyle.Fill;
                    movie.FormClosed+=delegate {
                        movie=null;
                        if(!Disposing && !IsDisposed && section==3)Navigate(1);
                    };
                    pages.Controls.Add(movie);
                }
                movie.Show();
                movie.BringToFront();
            }
            if(changed)pages.Reveal();
        }
    }
}
