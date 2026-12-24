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

        internal static string FileFor(string folder,string key)
        {
            if(key!=Home && key!=Library)throw new ArgumentException("未知页面");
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
            using(var dialog=new OpenFileDialog {Filter="图片|*.jpg;*.jpeg;*.png;*.bmp;*.gif"}) {
                if(dialog.ShowDialog(this)==DialogResult.OK)SetArt(key,dialog.FileName);
            }
        }

        void SetArt(string key,string path)
        {
            try {
                using(Image picture=GameTools.Picture(path,1600)) {
                    if(path!="" && picture==null)throw new IOException("图片无法读取。请选择 16 MiB 以内、总像素不超过 3200 万的图片。");
                    if(key==PageArtwork.Home || key==PageArtwork.Library) {
                        PageArtwork.Store(PageArtwork.DirectoryPath,key,picture);
                        if(key==PageArtwork.Home && picture==null)GameTools.Set("HomeSceneReset","1");
                        ReloadArt(this,key);
                    } else {
                        GameTools.Set(key,path);
                        if(key=="BannerScene") {AppTheme.ReloadBanner();Invalidate(true);}
                        else ReloadArt(this);
                    }
                }
            } catch(Exception ex) { MessageBox.Show(this,ex.Message,"自定义图片"); }
        }
    }
}
