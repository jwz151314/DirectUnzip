using System;
using System.Drawing;
using System.Drawing.Imaging;

namespace DirectUnzip
{
    // Transparent WinForms children can request the same parent artwork dozens of
    // times in one frame. Render it once at display size and copy only the clip.
    internal sealed class ArtworkLayer : IDisposable
    {
        Bitmap pixels;
        Image source;
        object style;
        Color canvas;
        int dpi;

        internal void Draw(Graphics g, Image image, Size size, int deviceDpi, Action<Graphics> render)
        {
            if(size.Width<=0 || size.Height<=0)return;
            if((long)size.Width*size.Height>12000000) {
                Dispose();
                render(g);
                return;
            }
            if(pixels==null || source!=image || style!=image.Tag || pixels.Size!=size ||
                canvas!=AppTheme.Canvas || dpi!=deviceDpi) {
                Dispose();
                var next=new Bitmap(size.Width,size.Height,PixelFormat.Format32bppPArgb);
                try {
                    using(var buffer=Graphics.FromImage(next))render(buffer);
                } catch {next.Dispose();throw;}
                pixels=next;
                source=image;
                style=image.Tag;
                canvas=AppTheme.Canvas;
                dpi=deviceDpi;
            }
            var clip=Rectangle.Intersect(Rectangle.Round(g.VisibleClipBounds),new Rectangle(Point.Empty,size));
            if(clip.Width>0 && clip.Height>0)g.DrawImage(pixels,clip,clip,GraphicsUnit.Pixel);
        }

        public void Dispose()
        {
            if(pixels!=null)pixels.Dispose();
            pixels=null;
            source=null;
            style=null;
        }
    }
}
