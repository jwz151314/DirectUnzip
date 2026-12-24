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

        void SetWallpaper()
        {
            var old = BackgroundImage;
            BackgroundImage = GameTools.Picture(GameTools.Get("Wallpaper"),1920);
            BackgroundImageLayout = ImageLayout.Stretch;
            ReloadArt(this);
            if (old != null) old.Dispose();
        }
        Control extractionPage;
        GameShelf gamePage;

        void SwitchPage(bool games)
        {
            if(games && (gamePage==null || gamePage.IsDisposed)) {
                gamePage=new GameShelf(result);
                gamePage.ReturnRequested+=delegate {Navigate(1);};
                pages.Controls.Add(gamePage);
            }
            if(games) gamePage.Tag=result;
            AllowDrop=!games;
            AcceptButton=games ? null : extract;
            extractionPage.Visible=!games;
            gamePage.Visible=games;
            if(games) {gamePage.BringToFront();gamePage.Focus();}
            else {extractionPage.BringToFront();library.Focus();}
        }

        protected override bool ProcessCmdKey(ref Message msg,Keys keyData)
        {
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
            tools.Click += delegate { ToolsMenu(); };
            FormClosed += delegate { if (BackgroundImage!=null) BackgroundImage.Dispose(); };
            return row;
        }
        void ToolsMenu()
        {
            var menu=new ContextMenuStrip();
            Action<string,Action> add=(label,act)=>menu.Items.Add(label,null,delegate {
                try { act(); } catch(Exception e) { SetStatus(e.Message,true); }
            });
            add("每日换图…",SceneMenu);
            menu.Items.Add("恢复可读文件…",null,async delegate { await Recover(); }).Enabled=archive!=null && !archive.Unsupported && archive.NativeFormat==null;
            menu.Items.Add("合并 MP4 分卷…",null,async delegate { await JoinMovie(); });
            menu.Items.Add("扫描解压结果 · Microsoft Defender",null,async delegate {
                string path=result;
                if (MessageBox.Show(this,"让 Microsoft Defender 扫描此目录？它可能按系统策略处置威胁。\n"+path,"扫描结果目录",MessageBoxButtons.OKCancel)!=DialogResult.OK) return;
                var current=BeginWork("正在等待系统扫描完成…",true);
                cancel.Enabled=false;
                try {
                    int code=await Task.Run(()=>GameTools.Scan(path));
                    SetStatus("扫描结束，返回码 "+code+"。请在 Windows 安全中心查看保护历史。",code!=0);
                } catch(Exception ex) { SetStatus(ex.Message,true); }
                finally { EndWork(current); }
            }).Enabled=result!=null;
            add("清理临时文件和断点…",()=> {
                if (batch!=null && !batch.IsDisposed && batch.Busy) throw new IOException("请等待队列结束。");
                if (MessageBox.Show(this,"清理本应用的断点和过期的引擎临时文件？断点无法恢复。","清理缓存",MessageBoxButtons.OKCancel)!=DialogResult.OK) return;
                PublicTransfers.Clear();
                GameTools.ClearEngines(Path.GetTempPath());
                SetStatus("已清理断点和可删除的过期引擎文件。");
            });
            menu.Items.Add(new ToolStripSeparator());
            bool enabled=GameTools.Get("Float")=="1";
            add(enabled?"关闭悬浮进度":"开启悬浮进度",()=>{GameTools.Set("Float",enabled?"0":"1");SetStatus("下次单包解压时生效。");});
            add("选择背景图片…",()=>{
                using (var d=new OpenFileDialog {Filter="背景图片|*.jpg;*.jpeg;*.png"}) {
                    if (d.ShowDialog(this)!=DialogResult.OK) return;
                    using (var pic=GameTools.Picture(d.FileName,256)) if (pic==null) throw new IOException("图片过大或无法读取。");
                    GameTools.Set("Wallpaper",d.FileName); SetWallpaper();
                }
            });
            add("清除背景",()=>{GameTools.Set("Wallpaper","");SetWallpaper();});
            var colors=new ToolStripMenuItem("主题颜色");
            foreach (string shade in new[]{"星夜","青","蓝","紫","秋"})
                colors.DropDownItems.Add(shade,null,delegate {
                    try { GameTools.Set("Shade",shade); SetStatus("主题已保存，下次启动时生效。"); }
                    catch (Exception e) { SetStatus(e.Message,true); }
                });
            menu.Items.Add(colors);
            menu.Items.Add(new ToolStripSeparator());
            add("添加当前用户右键解压",()=>{GameTools.ShellMenu(true); SetStatus("已添加右键菜单。移动软件后请重新添加。");});
            add("移除右键解压",()=>{GameTools.ShellMenu(false); SetStatus("已移除右键菜单。");});
            menu.Closed += delegate { if (IsHandleCreated) BeginInvoke((Action)menu.Dispose); };
            menu.Show(tools,new Point(0,tools.Height));
        }
        async Task Recover()
        {
            string path=input.Text, secret=password.Text;
            if (archive.Encrypted && secret.Length==0) {SetStatus("请先输入解压码。",true);return;}
            var current=BeginWork("正在逐项校验可恢复文件…",true);
            try {
                var good=await Task.Run(()=>ArchiveReader.Recoverable(path,secret,current.Token));
                selection=good;
                int count=archive.Items.Count(i=>!i.Directory);
                summary.Text="可恢复 "+good.Count+" / "+count+" 个文件";
                SetStatus("已勾选校验通过的文件。点击解压写入新目录，原包不变。");
            } catch (Exception e) { SetStatus(e.Message,true); }
            finally { EndWork(current); }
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
