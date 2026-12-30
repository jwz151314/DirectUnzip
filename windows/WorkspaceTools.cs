using System;
using System.Drawing;
using System.IO;
using System.Linq;
using System.Windows.Forms;
using System.Threading.Tasks;

namespace DirectUnzip
{
    internal sealed partial class MainForm
    {
        const string DropHint = "拖入文件或点击这里选择\r\n\r\nZIP   ·   RAR   ·   7z   ·   MP4";
        internal bool Direct;
        readonly Button library = new ActionButton { Text="游戏资源库" }, tools = new ActionButton { Text="工具与外观" };
        Form floating;
        Label miniText;
        ThemeProgress miniBar;
        void ShowFloat()
        {
            floating = new Form { Text="解读 · 解压进度", TopMost=true, ShowInTaskbar=false, StartPosition=FormStartPosition.CenterParent,
                FormBorderStyle=FormBorderStyle.FixedToolWindow, ClientSize=new Size(340,64), BackColor=AppTheme.Surface, Padding=new Padding(12) };
            miniText=AppTheme.Label("");
            miniBar=new ThemeProgress { Dock=DockStyle.Bottom, Height=8 };
            floating.Controls.Add(miniText); floating.Controls.Add(miniBar);
            floating.Show();
            Form window=floating;
            window.FormClosed += delegate { if (window==floating) floating=null; };
        }

        static int transparency=ReadTransparency();
        static int ReadTransparency()
        {
            int value;
            return int.TryParse(GameTools.Get("Transparency"),out value)?Math.Min(100,Math.Max(0,value)):41;
        }
        void WallpaperOptions()
        {
            using(var dialog=new Form {Text="背景效果",ClientSize=new Size(405,226),BackColor=AppTheme.Canvas,
                ForeColor=AppTheme.Ink,StartPosition=FormStartPosition.CenterParent,Font=Font,MinimizeBox=false,
                FormBorderStyle=FormBorderStyle.FixedDialog,MaximizeBox=false}) {
                var body=Rows(42,52,46,55);
                body.Padding=new Padding(16,10,16,10);
                var adaptive=new CheckBox {Text="主题色跟随背景图片",Checked=GameTools.Get("AutoAccent")=="1",
                    Dock=DockStyle.Fill,ForeColor=AppTheme.Ink};
                var label=AppTheme.Label("背景透明度    "+transparency+"%");
                var range=new TrackBar {Minimum=0,Maximum=100,TickFrequency=10,Value=transparency,
                    Dock=DockStyle.Fill,BackColor=AppTheme.Canvas};
                range.ValueChanged+=delegate {label.Text="背景透明度    "+range.Value+"%";};
                body.Controls.Add(label,0,0);
                body.Controls.Add(range,0,1);
                body.Controls.Add(adaptive,0,2);
                body.Controls.Add(LinkButton("应用",()=>dialog.DialogResult=DialogResult.OK,true),0,3);
                dialog.Controls.Add(body);
                if(dialog.ShowDialog(this)!=DialogResult.OK)return;
                transparency=range.Value;
                GameTools.Set("Transparency",transparency.ToString());
                GameTools.Set("AutoAccent",adaptive.Checked?"1":"0");
                SetWallpaper();
            }
        }

        internal static void PaintWallpaper(Graphics graphics,Image image,Size area)
        {
            if(image==null || area.Width<1 || area.Height<1)return;
            var crop=PictureCrop.Crop(image.Width,image.Height,area.Width/(float)area.Height,1,.5f,.5f);
            var bounds=new RectangleF(0,0,area.Width,area.Height);
            if(!PictureStyle.Display(graphics,image,new Rectangle(Point.Empty,area)))graphics.DrawImage(image,bounds,crop,GraphicsUnit.Pixel);
            using(var tint=new SolidBrush(Color.FromArgb(255*transparency/100,AppTheme.Canvas)))graphics.FillRectangle(tint,bounds);
        }
        internal void DrawWallpaper(Graphics g,Size size) {pages.DrawWallpaper(g,size);}
        void SetWallpaper()
        {
            var old=pages.Wallpaper;
            pages.Wallpaper=GameTools.Picture(GameTools.Get("Wallpaper"),1920);
            AppTheme.Adapt(this,pages.Wallpaper);
            ReloadArt(this);
            if(old!=null)old.Dispose();
        }
        Control extractionPage;
        GameShelf gamePage;

        void SwitchPage(bool games)
        {
            if(games && (gamePage==null || gamePage.IsDisposed)) {
                gamePage=new GameShelf(result);
                gamePage.Overview();
                gamePage.ReturnRequested+=delegate {Navigate(1);};
                pages.Controls.Add(gamePage);
            }
            if(games) {gamePage.Tag=result;gamePage.SyncImports();}
            AllowDrop=!games;
            AcceptButton=games ? null : extract;
            extractionPage.Visible=!games;
            gamePage.Visible=games;
            if(games) {gamePage.BringToFront();gamePage.Focus();}
            else {extractionPage.BringToFront();library.Focus();}
        }

        protected override bool ProcessCmdKey(ref Message msg,Keys keyData)
        {
            if(keyData==Keys.Escape && (section==4 || section==5)) {Navigate(0);return true;}
            if(keyData==Keys.Escape && movie!=null && movie.Visible) {movie.Close();return true;}
            if(keyData==Keys.Escape && gamePage!=null && gamePage.Visible) {
                if(!gamePage.CancelNameEdit()) gamePage.ReturnHome();
                return true;
            }
            return base.ProcessCmdKey(ref msg,keyData);
        }

        Control Toolbar()
        {
            var row=AppTheme.Grid(3,1);
            row.Anchor=AnchorStyles.Left|AnchorStyles.Right;
            row.Dock=DockStyle.None;
            row.Height=44;
            var theme=new ActionButton {Text=AppTheme.Dark ? "浅色模式" : "深色模式"};
            foreach (Button b in new[]{library,tools,theme})
            {
                row.ColumnStyles.Add(new ColumnStyle(SizeType.Percent,33.33f));
                AppTheme.StyleButton(b, tinted:true);
                b.Dock=DockStyle.Fill;
                row.Controls.Add(b,row.Controls.Count,0);
            }
            theme.Click += delegate {
                AppTheme.Toggle(this);
                theme.Text=AppTheme.Dark ? "浅色模式" : "深色模式";
                UpdateControls();
            };
            library.Click += delegate { Navigate(2); };
            tools.Click += delegate { Navigate(5); };
            FormClosed += delegate { if(pages.Wallpaper!=null)pages.Wallpaper.Dispose(); };
            return row;
        }
        Control settingsPage,settingsBody;
        Label settingsNote;
        Button recoverAction,scanAction,floatAction,cleanupAction;
        Button[] sceneChoices,shadeChoices;
        readonly string[] sceneKeys={"","art","photo"};

        void RefreshSettings()
        {
            if(settingsPage==null)return;
            settingsBody.Enabled=operation==null;
            cleanupAction.Enabled=operation==null;
            for(int i=0;i<sceneKeys.Length;i++)
                AppTheme.StyleButton(sceneChoices[i],false,SceneGallery.Source==sceneKeys[i]);
            string shade=GameTools.Get("Shade");
            foreach(var choice in shadeChoices)AppTheme.StyleButton(choice,false,choice.Text==(string.IsNullOrEmpty(shade)?"星夜":shade));
            recoverAction.Enabled=archive!=null && !archive.Unsupported && archive.NativeFormat==null;
            scanAction.Enabled=result!=null;
            floatAction.Text=GameTools.Get("Float")=="1"?"关闭悬浮进度":"开启悬浮进度";
        }

        Button Preference(string label,Action act)
        {
            return LinkButton(label,()=> {
                try {act();} catch(Exception ex){SetStatus(ex.Message,true);}
            });
        }

        Control SettingGroup(string name,params Control[] actions)
        {
            var line=AppTheme.Grid(actions.Length+1,1);
            line.ColumnStyles.Add(new ColumnStyle(SizeType.Absolute,116));
            line.Controls.Add(AppTheme.Label(name,true),0,0);
            for(int i=0;i<actions.Length;i++) {
                line.ColumnStyles.Add(new ColumnStyle(SizeType.Percent,100f/actions.Length));
                line.Controls.Add(actions[i],i+1,0);
            }
            var card=AppTheme.Card(line,new Padding(15,7,10,7));
            card.Margin=new Padding(0,4,0,4);
            return card;
        }

        Control BuildPreferences()
        {
            var page=Rows(82,0,54);
            page.Padding=new Padding(22,16,22,16);
            page.Controls.Add(AppTheme.Banner("设置","外观、系统集成与文件维护"),0,0);
            var body=Rows(66,66,66,66,66,66,0);
            body.AutoScroll=true;
            settingsBody=body;
            page.Controls.Add(body,0,1);
            shadeChoices=new[]{"星夜","青","蓝","紫","秋"}.Select(shade=>Preference(shade,()=>{
                GameTools.Set("Shade",shade);
                GameTools.Set("AutoAccent","0");
                AppTheme.Adapt(this,null);
                RefreshSettings();
                SetStatus("已应用「"+shade+"」。");
            })).ToArray();
            body.Controls.Add(SettingGroup("主题颜色",shadeChoices),0,0);
            sceneChoices=new[]{
                Preference("内置手绘",()=>SelectScene("")),
                Preference("每日手绘",()=>SelectScene("art")),
                Preference("每日实景",()=>SelectScene("photo"))
            };
            body.Controls.Add(SettingGroup("换图方式",sceneChoices),0,1);
            body.Controls.Add(SettingGroup("窗口背景",
                Preference("选择背景图片…",()=>ChooseArt("Wallpaper")),
                Preference("调整当前背景",()=>{
                    string file=GameTools.Get("Wallpaper");
                    if(string.IsNullOrEmpty(file) || !File.Exists(file)) {SetStatus("请先选择背景图片。",false);return;}
                    SetArt("Wallpaper",file,true);
                }),
                Preference("背景效果",WallpaperOptions),
                Preference("清除背景",()=>SetArt("Wallpaper",""))),0,2);
            floatAction=Preference("",()=>{
                GameTools.Set("Float",GameTools.Get("Float")=="1"?"0":"1");
                RefreshSettings();
                SetStatus("下次单包解压时生效。");
            });
            var import=new CheckBox {Text="解压后自动入库",Dock=DockStyle.Fill,ForeColor=AppTheme.Ink,
                Checked=GameTools.Get("ImportGames")!="0"};
            import.CheckedChanged+=delegate {GameTools.Set("ImportGames",import.Checked?"1":"0");};
            body.Controls.Add(SettingGroup("使用偏好",floatAction,import,Preference("切换明暗",()=>{
                AppTheme.Toggle(this);UpdateControls();
            })),0,3);
            body.Controls.Add(SettingGroup("右键菜单",
                Preference("添加当前用户右键解压",()=>{GameTools.ShellMenu(true);SetStatus("已添加右键菜单。移动软件后请重新添加。");}),
                Preference("移除右键解压",()=>{GameTools.ShellMenu(false);SetStatus("已移除右键菜单。");})),0,4);
            recoverAction=Preference("恢复可读文件",async ()=>{Navigate(1);await Recover();});
            scanAction=Preference("扫描解压结果",async ()=>{
                string path=result;
                if (MessageBox.Show(this,"让 Microsoft Defender 扫描此目录？它可能按系统策略处置威胁。\n"+path,"扫描结果目录",MessageBoxButtons.OKCancel)!=DialogResult.OK) return;
                var current=BeginWork("正在等待系统扫描完成…",true);
                cancel.Enabled=false;
                try {
                    int code=await Task.Run(()=>GameTools.Scan(path));
                    SetStatus("扫描结束，返回码 "+code+"。请在 Windows 安全中心查看保护历史。",code!=0);
                } catch(Exception ex) { SetStatus(ex.Message,true); }
                finally { EndWork(current); }
            });
            body.Controls.Add(SettingGroup("文件维护",recoverAction,
                Preference("合并 MP4 分卷",async ()=>{Navigate(1);await JoinMovie();}),scanAction),0,5);
            var bottom=AppTheme.Grid(2,1);
            bottom.ColumnStyles.Add(new ColumnStyle(SizeType.Percent,100));
            bottom.ColumnStyles.Add(new ColumnStyle(SizeType.Absolute,188));
            settingsNote=AppTheme.Label("恢复和扫描需要先选择压缩包或完成解压。");
            settingsNote.UseMnemonic=false;
            bottom.Controls.Add(settingsNote,0,0);
            cleanupAction=Preference("清理临时文件和断点",()=>{
                if (batch!=null && !batch.IsDisposed && batch.Busy) throw new IOException("请等待队列结束。");
                if (MessageBox.Show(this,"清理本应用的断点和过期的引擎临时文件？断点无法恢复。","清理缓存",MessageBoxButtons.OKCancel)!=DialogResult.OK) return;
                PublicTransfers.Clear();
                GameTools.ClearEngines(Path.GetTempPath());
                SetStatus("已清理断点和可删除的过期引擎文件。");
            });
            bottom.Controls.Add(cleanupAction,1,0);
            page.Controls.Add(bottom,0,2);
            return page;
        }
        async Task Recover()
        {
            string path=input.Text, secret=password.Text;
            if (archive.Encrypted && secret.Length==0) {SetStatus("请先输入解压码。",true);return;}
            bool wrongCode=false;
            var current=BeginWork("正在逐项校验可恢复文件…",true);
            try {
                var good=await Task.Run(()=>ArchiveReader.Recoverable(path,secret,current.Token));
                selection=good;
                int count=archive.Items.Count(i=>!i.Directory);
                summary.Text="可恢复 "+good.Count+" / "+count+" 个文件";
                SetStatus("已勾选校验通过的文件。点击解压写入新目录，原包不变。");
            } catch (ArchivePasswordException) { wrongCode=true; }
            catch (Exception e) { SetStatus(e.Message,true); }
            finally { EndWork(current); }
            if(wrongCode) WrongCode();
        }
        async Task JoinMovie()
        {
            using (var pick=new OpenFileDialog {Filter="视频首卷|*.mp4.001"})
            using (var save=new SaveFileDialog {Filter="完整视频|*.mp4"})
            {
                if (pick.ShowDialog(this)!=DialogResult.OK || save.ShowDialog(this)!=DialogResult.OK) return;
                string first=pick.FileName, path=save.FileName;
                var current=BeginWork("正在合并分卷…",true);
                try { await Task.Run(()=>VideoParts.Join(first,path,current.Token)); }
                catch(Exception e) { SetStatus(e.Message,true);return; }
                finally { EndWork(current); }
                if (!IsDisposed) await LoadFile(path);
            }
        }
    }
}
