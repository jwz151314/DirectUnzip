using System;
using System.IO;
using System.Drawing;
using System.Drawing.Imaging;
using System.Drawing.Drawing2D;
using System.Globalization;
using System.Runtime.InteropServices;

namespace DirectUnzip
{
    // Styles belong to the local copy. Never bake the background into the selected pixels.
    internal sealed class PictureStyle
    {
        internal static readonly string[] Names={"模糊延伸","全屏填充","渐变延伸","完整显示"};
        internal int Mode,Blur=55,Light=72;
        internal bool Soft=true;
        internal RectangleF View=new RectangleF(0,0,1,1);
        const int N=112;
        Bitmap overlay;
        RectangleF cachedFrame,cachedView;
        int cachedOptions;
        internal string Encode()
        {
            return string.Format(CultureInfo.InvariantCulture,"{0}|{1}|{2}|{3}|{4:R}|{5:R}|{6:R}|{7:R}",
                Mode,Blur,Light,Soft?1:0,View.X,View.Y,View.Width,View.Height);
        }
        internal static PictureStyle Parse(string value)
        {
            try {
                string[] a=value.Split('|');
                if(a.Length!=8)return new PictureStyle();
                var s=new PictureStyle{Mode=int.Parse(a[0]),Blur=int.Parse(a[1]),Light=int.Parse(a[2]),Soft=a[3]=="1"};
                float x=float.Parse(a[4],CultureInfo.InvariantCulture),y=float.Parse(a[5],CultureInfo.InvariantCulture),
                    w=float.Parse(a[6],CultureInfo.InvariantCulture),h=float.Parse(a[7],CultureInfo.InvariantCulture);
                if(s.Mode>=0 && s.Mode<=3 && s.Blur>=0 && s.Blur<=100 && s.Light>=0 && s.Light<=100 &&
                   x<=.001f && y<=.001f && w>=.999f && h>=.999f && w<=21 && h<=21 && x+w>=.999f && y+h>=.999f) {
                    s.View=new RectangleF(x,y,w,h);
                    return s;
                }
            } catch(FormatException) {} catch(OverflowException) {}
            return new PictureStyle();
        }
        internal RectangleF Region(Image im)
        {
            return new RectangleF(View.X*im.Width,View.Y*im.Height,View.Width*im.Width,View.Height*im.Height);
        }
        internal Bitmap Selection(Image image,RectangleF area)
        {
            var v=RectangleF.Intersect(area,new RectangleF(0,0,image.Width,image.Height));
            View=new RectangleF((area.X-v.X)/v.Width,(area.Y-v.Y)/v.Height,area.Width/v.Width,area.Height/v.Height);
            var selected=new Bitmap(Math.Max(1,(int)Math.Round(v.Width)),Math.Max(1,(int)Math.Round(v.Height)));
            using(var g=Graphics.FromImage(selected))Blit(g,image,new RectangleF(0,0,selected.Width,selected.Height),v);
            selected.Tag=this;
            DropCache();
            return selected;
        }

        // 2.0.6 used opaque #0A0B0F. Only remove paired, uniform runs on managed copies.
        internal static Rectangle LegacyBounds(Bitmap image)
        {
            int w=image.Width,h=image.Height;
            var full=new Rectangle(0,0,w,h);
            const int matte=unchecked((int)0xff0a0b0f);
            if(w<8 || h<8 || image.GetPixel(0,0).ToArgb()!=matte || image.GetPixel(w-1,h-1).ToArgb()!=matte)return full;
            var data=image.LockBits(full,ImageLockMode.ReadOnly,PixelFormat.Format32bppArgb);
            int x0=w,x1=-1,y0=h,y1=-1;
            try {
                var row=new int[w];
                for(int y=0;y<h;y++) {
                    Marshal.Copy(IntPtr.Add(data.Scan0,y*data.Stride),row,0,w);
                    for(int x=0;x<w;x++)if(row[x]!=matte) {
                        x0=Math.Min(x0,x);x1=Math.Max(x1,x);y0=Math.Min(y0,y);y1=y;
                    }
                }
            } finally {image.UnlockBits(data);}
            if(x1<=x0 || y1<=y0)return full;
            bool sides=x0>=2 && Math.Abs(w-1-x1-x0)<=1 && y0==0 && y1==h-1;
            bool ends=y0>=2 && Math.Abs(h-1-y1-y0)<=1 && x0==0 && x1==w-1;
            return sides || ends?Rectangle.FromLTRB(x0,y0,x1+1,y1+1):full;
        }
        static void Blit(Graphics g,Image image,RectangleF dest,RectangleF src)
        {
            g.InterpolationMode=InterpolationMode.HighQualityBilinear;
            g.PixelOffsetMode=PixelOffsetMode.Half;
            g.DrawImage(image,dest,src,GraphicsUnit.Pixel);
        }
        static RectangleF Cover(RectangleF v,float aspect)
        {
            float w=Math.Min(v.Width,v.Height*aspect),h=w/aspect;
            return new RectangleF(v.X+(v.Width-w)/2,v.Y+(v.Height-h)/2,w,h);
        }
        internal void DropCache() {if(overlay!=null)overlay.Dispose();overlay=null;}
        static int Clamp(int i) {return Math.Max(0,Math.Min(N-1,i));}
        static void Pass(int[] src,int[] dest,int radius)
        {
            int count=radius*2+1;
            for(int y=0;y<N;y++) {
                int r=0,g=0,b=0;
                for(int x=-radius;x<N+radius;x++) {
                    int p=src[y*N+Clamp(x)];
                    r+=p>>16&255;g+=p>>8&255;b+=p&255;
                    if(x<radius)continue;
                    dest[(x-radius)*N+y]=(r/count<<16)|(g/count<<8)|b/count;
                    p=src[y*N+Clamp(x-2*radius)];
                    r-=p>>16&255;g-=p>>8&255;b-=p&255;
                }
            }
        }
        static int Mix(int a,int b,float t)
        {
            float f=1-t;
            return ((int)((a>>16&255)*f+(b>>16&255)*t)<<16) |
                ((int)((a>>8&255)*f+(b>>8&255)*t)<<8) | (int)((a&255)*f+(b&255)*t);
        }
        // The small texture holds only the extension and the feather. The foreground stays sharp.
        Bitmap Texture(Image image,RectangleF visible,RectangleF rect,float ratio)
        {
            var bmp=new Bitmap(N,N,PixelFormat.Format32bppArgb);
            var bounds=new Rectangle(0,0,N,N);
            using(var g=Graphics.FromImage(bmp)) {
                g.Clear(Color.FromArgb(17,19,35));
                Blit(g,image,bounds,Mode==0?Cover(visible,ratio):visible);
            }
            var bits=bmp.LockBits(bounds,ImageLockMode.ReadWrite,PixelFormat.Format32bppArgb);
            try {
                int[] p=new int[N*N],tmp=new int[N*N];
                Marshal.Copy(bits.Scan0,p,0,p.Length);
                if(Mode==0 && Blur>0) {
                    int radius=1+Blur*17/100;
                    for(int k=0;k<3;k++) {Pass(p,tmp,radius);Pass(tmp,p,radius);}
                }
                if(Mode==2) {
                    for(int y=0;y<N;y++)for(int x=0;x<N;x++) {
                        float u=x/(float)(N-1),v=y/(float)(N-1);
                        int across=Mix(p[y*N],p[y*N+N-1],u);
                        int down=Mix(p[x],p[x+N*(N-1)],v);
                        tmp[y*N+x]=Mix(across,down,rect.Width<rect.Height?.18f:.82f);
                    }
                    var swap=p;p=tmp;tmp=swap;
                    Pass(p,tmp,9);Pass(tmp,p,9);
                }
                for(int y=0;y<N;y++)for(int x=0;x<N;x++) {
                    float u=(x+.5f)/N,v=(y+.5f)/N;
                    float edge=1;
                    if(rect.Left>.001f)edge=Math.Min(edge,(u-rect.Left)/rect.Width);
                    if(rect.Right<.999f)edge=Math.Min(edge,(rect.Right-u)/rect.Width);
                    if(rect.Top>.001f)edge=Math.Min(edge,(v-rect.Top)/rect.Height);
                    if(rect.Bottom<.999f)edge=Math.Min(edge,(rect.Bottom-v)/rect.Height);
                    float t=Soft && Mode!=3?Math.Max(0,Math.Min(1,edge/.11f)):(edge>=0?1:0);
                    int alpha=(int)(255*(1-t*t*(3-2*t)));
                    int rgb=Mode==3?0x0a0b0f:Mix(0,p[y*N+x],Light/100f);
                    p[y*N+x]=(alpha<<24)|rgb;
                }
                Marshal.Copy(p,0,bits.Scan0,p.Length);
            } finally {bmp.UnlockBits(bits);}
            return bmp;
        }
        internal void Paint(Graphics g,Image image,RectangleF area,RectangleF target)
        {
            if(target.Width<=0 || target.Height<=0)return;
            var v=RectangleF.Intersect(area,new RectangleF(0,0,image.Width,image.Height));
            if(v.Width<=0 || v.Height<=0)return;
            float ratio=target.Width/target.Height;
            var state=g.Save();
            try {
                g.SetClip(target,CombineMode.Intersect);
                if(Mode==1) {Blit(g,image,target,Cover(v,ratio));return;}
                float scale=Math.Min(target.Width/area.Width,target.Height/area.Height);
                var rect=new RectangleF(.5f+(v.X-area.X-area.Width/2)*scale/target.Width,
                    .5f+(v.Y-area.Y-area.Height/2)*scale/target.Height,v.Width*scale/target.Width,v.Height*scale/target.Height);
                var dest=new RectangleF(target.X+rect.X*target.Width,target.Y+rect.Y*target.Height,
                    rect.Width*target.Width,rect.Height*target.Height);
                Blit(g,image,dest,v);
                if(rect.Width>=.999f && rect.Height>=.999f)return;
                int options=Mode*1000000+Blur*1000+Light*2+(Soft?1:0);
                if(overlay==null || cachedFrame!=rect || cachedView!=v || cachedOptions!=options) {
                    DropCache();
                    overlay=Texture(image,v,rect,ratio);cachedFrame=rect;cachedView=v;cachedOptions=options;
                }
                g.InterpolationMode=InterpolationMode.Bilinear;
                using(var attr=new ImageAttributes()) {
                    attr.SetWrapMode(WrapMode.TileFlipXY);
                    g.DrawImage(overlay,Rectangle.Round(target),0,0,N,N,GraphicsUnit.Pixel,attr);
                }
            } finally {g.Restore(state);}
        }
        internal static void Shade(Graphics g,Rectangle area)
        {
            using(var shade=new LinearGradientBrush(Rectangle.Inflate(area,1,0),Color.FromArgb(226,13,15,39),Color.FromArgb(18,22,24,48),0f)) {
                shade.Blend=new Blend {Positions=new[]{0f,.28f,.75f,1f},Factors=new[]{0f,.18f,.9f,1f}};
                g.FillRectangle(shade,area);
            }
        }
        internal static bool Display(Graphics g,Image image,Rectangle target)
        {
            var style=image.Tag as PictureStyle;
            if(style==null)return false;
            style.Paint(g,image,style.Region(image),target);
            return true;
        }
    }
}
