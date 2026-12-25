using System;
using System.IO;
using System.Drawing;
using System.Drawing.Imaging;
using System.Windows.Media.Imaging;

namespace DirectUnzip
{
    internal static class WebPicture
    {
        internal static bool Matches(byte[] bytes)
        {
            return bytes.Length >= 20 && BitConverter.ToUInt32(bytes,0)==0x46464952 &&
                BitConverter.ToUInt32(bytes,8)==0x50424557 && bytes[12]=='V' && bytes[13]=='P' && bytes[14]=='8';
        }

        // Windows Imaging Component handles WebP, including ICC-tagged VP8X files.
        // Decode just the first frame, after validating its dimensions.
        internal static Bitmap Read(byte[] bytes,int limit,int max)
        {
            if(!Matches(bytes))throw new InvalidDataException("无法识别 WebP 图片。");
            using(var input=new MemoryStream(bytes,false)) {
                var frame=BitmapDecoder.Create(input,BitmapCreateOptions.IgnoreColorProfile,
                    BitmapCacheOption.OnDemand).Frames[0];
                int w=frame.PixelWidth,h=frame.PixelHeight;
                if(w<=0 || h<=0 || (long)w*h>limit)throw new InvalidDataException("WebP 图片尺寸超出限制。");
                BitmapSource pixels=frame;
                double scale=max/(double)Math.Max(w,h);
                if(scale<1)pixels=new TransformedBitmap(frame,new System.Windows.Media.ScaleTransform(scale,scale));
                pixels=new FormatConvertedBitmap(pixels,System.Windows.Media.PixelFormats.Bgra32,null,0);
                var image=new Bitmap(pixels.PixelWidth,pixels.PixelHeight,PixelFormat.Format32bppArgb);
                try {
                    var data=image.LockBits(new Rectangle(0,0,image.Width,image.Height),
                        ImageLockMode.WriteOnly,PixelFormat.Format32bppArgb);
                    try {
                        pixels.CopyPixels(System.Windows.Int32Rect.Empty,data.Scan0,checked(data.Stride*data.Height),data.Stride);
                    } finally {image.UnlockBits(data);}
                    return image;
                } catch {image.Dispose();throw;}
            }
        }
    }
}
