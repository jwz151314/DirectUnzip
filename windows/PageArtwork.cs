using System;
using System.Drawing;
using System.IO;
using System.Windows.Forms;

namespace DirectUnzip
{
    internal static class PageArtwork
    {
        internal const string Home="HomeScene", Library="LibraryScene";
        internal static readonly string DirectoryPath=Path.Combine(PublicTransfers.Home,"PageArtwork");

        internal static string ReadError(string path)
        {
            const string hint="请选择可读取的本地图片，大小不超过 16 MiB、总像素不超过 3200 万。";
            return path.EndsWith(".webp",StringComparison.OrdinalIgnoreCase)?
                hint+" 如果 WebP 文件完好，请检查系统是否安装了 WebP 图像扩展。":hint;
        }

        internal static string FileFor(string folder,string key)
        {
            if(key!=Home && key!=Library && key!="VideoScene" && key!="BannerScene" && key!="Wallpaper" &&
                !System.Text.RegularExpressions.Regex.IsMatch(key,@"\ACover-[a-f0-9]{32}\z"))throw new ArgumentException("未知页面");
            return Path.Combine(folder,key+".png");
        }

        // Decode and re-encode locally before replacing the last usable copy.
        internal static void Store(string folder,string key,Image image)
        {
            string path=FileFor(folder,key);
            if(image==null) {
                if(File.Exists(path))File.Delete(path);
                return;
            }
            Directory.CreateDirectory(folder);
            string temp=Path.Combine(folder,Guid.NewGuid().ToString("N")+".tmp");
            try {
                image.Save(temp,System.Drawing.Imaging.ImageFormat.Png);
                if(File.Exists(path))File.Replace(temp,path,null);
                else File.Move(temp,path);
            } finally {if(File.Exists(temp))File.Delete(temp);}
        }

        internal static string Resolve(string key,string original)
        {
            if(key==null)return original;
            string path=FileFor(DirectoryPath,key);
            if(File.Exists(path))return path;
            // Respect the old shared home wallpaper until the first explicit reset.
            if(key==Home && GameTools.Get("HomeSceneReset")!="1")return GameTools.Get("Wallpaper");
            return original;
        }
    }

    internal sealed partial class MainForm
    {
        internal static Button PictureButton(string key)
        {
            var button=new ActionButton {Text="更换图片",Dock=DockStyle.Fill,Margin=new Padding(4,11,4,11)};
            button.AccessibleName=key==PageArtwork.Home?"更换首页图片":"更换游戏库图片";
            AppTheme.StyleButton(button,tinted:true);
            button.Click+=delegate {
                var owner=button.FindForm() as MainForm;
                if(owner==null)return;
                var menu=new ContextMenuStrip();
                owner.FillPictureMenu(menu.Items,key);
                menu.Closed+=delegate {if(!button.IsDisposed)button.BeginInvoke((Action)menu.Dispose);};
                menu.Show(button,new Point(0,button.Height));
            };
            return button;
        }

        void FillPictureMenu(ToolStripItemCollection items,string key)
        {
            items.Add("选择图片…",null,delegate {ChooseArt(key);});
            string path=PageArtwork.FileFor(PageArtwork.DirectoryPath,key);
            if(File.Exists(path))items.Add("调整当前图片…",null,delegate {SetArt(key,path,true);});
            items.Add("恢复默认",null,delegate {SetArt(key,"");});
        }

        void AddArtMenu(ContextMenuStrip menu,string label,string key)
        {
            var sub=new ToolStripMenuItem(label);
            FillPictureMenu(sub.DropDownItems,key);
            menu.Items.Add(sub);
        }

        void ChooseArt(string key)
        {
            using(var dialog=new OpenFileDialog {Filter="图片|*.jpg;*.jpeg;*.png;*.bmp;*.gif;*.webp"}) {
                if(dialog.ShowDialog(this)==DialogResult.OK)SetArt(key,dialog.FileName);
            }
        }

        float PictureAspect(string key)
        {
            if(key=="Wallpaper")return pages.Width/(float)Math.Max(1,pages.Height);
            foreach(var panel in FindScenes(pages))
                if(panel.Width>0 && panel.Height>0 && (panel.PageKey==key || (key=="VideoScene" && panel.VideoHeader)))
                    return (float)panel.Width/panel.Height;
            return key=="BannerScene" || key=="VideoScene" ? 10f : 2.6f;
        }

        static System.Collections.Generic.IEnumerable<ScenePanel> FindScenes(Control root)
        {
            foreach(Control child in root.Controls) {
                if(child is ScenePanel)yield return (ScenePanel)child;
                foreach(var nested in FindScenes(child))yield return nested;
            }
        }

        void SetArt(string key,string path,bool current=false)
        {
            try {
                using(Image source=GameTools.Picture(path,1920)) {
                    if(path!="" && source==null)throw new IOException(PageArtwork.ReadError(path));
                    using(var picture=source==null?null:PictureCrop.Edit(this,source,PictureAspect(key),key,current)) {
                        if(source!=null && picture==null)return;
                        PageArtwork.Store(PageArtwork.DirectoryPath,key,picture);
                        GameTools.Set("ArtStyle."+key,picture==null?"":((PictureStyle)picture.Tag).Encode());
                        if(key==PageArtwork.Home || key==PageArtwork.Library) {
                            if(key==PageArtwork.Home && picture==null)GameTools.Set("HomeSceneReset","1");
                            ReloadArt(this,key);
                        } else {
                            GameTools.Set(key,picture==null?"":PageArtwork.FileFor(PageArtwork.DirectoryPath,key));
                            if(key=="BannerScene") {AppTheme.ReloadBanner();Invalidate(true);}
                            else if(key=="Wallpaper") {
                                GameTools.Set("HomeSceneReset","1");
                                SetWallpaper();
                            }
                            else foreach(var panel in FindScenes(pages))if(panel.VideoHeader)panel.ReloadPicture();
                        }
                    }
                }
            } catch(Exception ex) { MessageBox.Show(this,ex.Message,"自定义图片"); }
        }
    }
}
