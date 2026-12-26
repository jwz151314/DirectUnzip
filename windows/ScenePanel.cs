using System;
using System.IO;
using System.Drawing;
using System.Drawing.Drawing2D;
using System.Net;
using System.Threading;
using System.Threading.Tasks;
using System.Windows.Forms;

namespace DirectUnzip
{
    // Only a numeric scene slot and a calendar date enter the network layer.
    internal static class SceneGallery
    {
        static readonly string[] entries=ReadCatalog();
        static readonly SemaphoreSlim limit=new SemaphoreSlim(2);
        static readonly string cache=Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData),"DirectUnzip","Scenes");
        static string[] ReadCatalog()
        {
            using(var reader=new StreamReader(typeof(SceneGallery).Assembly.GetManifestResourceStream("DirectUnzip.scenes")))
                return reader.ReadToEnd().Split(new[]{'\r','\n'},StringSplitOptions.RemoveEmptyEntries);
        }
        internal static int Index(string source,int slot,DateTime date)
        {
            int day=(date.Date-new DateTime(1970,1,1)).Days;
            if(source=="art") return (day+slot)%10;
            if(source=="photo") return 10+(day+slot)%14;
            return -1;
        }
        internal static string Source {get{return GameTools.Get("DailyScene");}}
        internal static async Task<Image> Get(int index,CancellationToken token)
        {
            await limit.WaitAsync(token).ConfigureAwait(false);
            try {return await Task.Run(()=>Read(index,token),token).ConfigureAwait(false);}
            finally {limit.Release();}
        }
        static Image Read(int index,CancellationToken token)
        {
            if(index<0 || index>=entries.Length) return null;
            var entry=entries[index].Split(' ');
            var uri=new Uri(entry[0]);
            if(uri.Scheme!="https" || !uri.IsDefaultPort || uri.UserInfo!="" ||
                uri.Host!=(index<10?"gakaisozai.up.seesaa.net":"thumb.wikimedia.org")) return null;
            Directory.CreateDirectory(cache);
            string path=Path.Combine(cache,index+".jpg");
            if(File.Exists(path) && File.GetLastWriteTime(path).Date==DateTime.Today) {
                Image hit=GameTools.Picture(path,1280);
                if(hit!=null) return hit;
            }
            token.ThrowIfCancellationRequested();
            var req=(HttpWebRequest)WebRequest.Create(uri);
            req.AllowAutoRedirect=false;
            req.Timeout=req.ReadWriteTimeout=12000;
            req.UserAgent="Jiedu/2.0 (optional scene backgrounds)";
            const int max=5*1024*1024;
            using(token.Register(req.Abort))
            using(var response=(HttpWebResponse)req.GetResponse())
            using(var stream=response.GetResponseStream())
            using(var bytes=new MemoryStream()) {
                if(response.StatusCode!=HttpStatusCode.OK || response.ContentLength>max ||
                    !response.ContentType.StartsWith("image/jpeg",StringComparison.OrdinalIgnoreCase)) return null;
                byte[] block=new byte[32768];
                int n;
                while((n=stream.Read(block,0,block.Length))>0) {
                    if(bytes.Length+n>max) return null;
                    bytes.Write(block,0,n);
                }
                token.ThrowIfCancellationRequested();
                if(index<10) using(var sha=System.Security.Cryptography.SHA256.Create()) {
                    bytes.Position=0;
                    if(BitConverter.ToString(sha.ComputeHash(bytes)).Replace("-","")!=entry[1]) return null;
                }
                bytes.Position=0;
                using(var image=Image.FromStream(bytes)) {
                    if((long)image.Width*image.Height>24000000 || image.RawFormat.Guid!=System.Drawing.Imaging.ImageFormat.Jpeg.Guid) return null;
                    double scale=Math.Min(1,1280.0/Math.Max(image.Width,image.Height));
                    var result=new Bitmap(image,Math.Max(1,(int)(image.Width*scale)),Math.Max(1,(int)(image.Height*scale)));
                    try {File.WriteAllBytes(path,bytes.ToArray());} catch(IOException) {} catch(UnauthorizedAccessException) {}
                    return result;
                }
            }
        }
    }

    internal sealed class ScenePanel : Panel
    {
        readonly int slot;
        readonly string custom;
        internal bool AsyncCover;
        static readonly SemaphoreSlim decoding=new SemaphoreSlim(2);
        internal string PageKey {get;set;}
        internal bool VideoHeader {get{return slot==6;}}
        internal void ReloadPicture() {current=-2;RefreshScene();}
        readonly ArtworkLayer layer=new ArtworkLayer();
        Image fallback,remote;
        CancellationTokenSource request;
        int current=-2;
        string currentFile;
        internal ScenePanel(int slot,string custom=null)
        {
            this.slot=slot;
            if(slot==0)PageKey=PageArtwork.Home;
            this.custom=custom;
            DoubleBuffered=true;
            ResizeRedraw=true;
            Dock=DockStyle.Fill;
            Margin=Padding.Empty;
            BackColor=Color.Transparent;
            VisibleChanged+=delegate {RefreshScene();};
            HandleCreated+=delegate {RefreshScene();};
        }
        internal async void RefreshScene()
        {
            if(IsDisposed || Disposing)return;
            if(!Visible || !IsHandleCreated) {
                // A hidden panel cannot commit a new key before it decodes that image.
                if(request!=null) {request.Cancel();request=null;current=-2;}
                return;
            }
            string file=slot==6?GameTools.Get("VideoScene"):PageArtwork.Resolve(PageKey,custom);
            int index=string.IsNullOrEmpty(file)?SceneGallery.Index(SceneGallery.Source,slot,DateTime.Today):-1;
            if(current==index && currentFile==file && fallback!=null)return;
            if(request!=null) {request.Cancel();request=null;}
            if(remote!=null) {remote.Dispose();remote=null;}
            Image next;
            if(AsyncCover) {
                var owner=new CancellationTokenSource();
                request=owner;
                try {
                    await decoding.WaitAsync(owner.Token);
                    try { next=await Task.Run(()=>Decode(file),owner.Token); }
                    finally {decoding.Release();}
                    if(owner.IsCancellationRequested || IsDisposed || request!=owner) {
                        if(next!=null)next.Dispose();
                        return;
                    }
                } catch(Exception) {return;}
                finally {if(request==owner)request=null;owner.Dispose();}
            } else next=Decode(file);
            layer.Dispose();
            if(fallback!=null)fallback.Dispose();
            fallback=next;
            current=index;
            currentFile=file;
            Invalidate(true);
            if(index>=0) {request=new CancellationTokenSource();Fetch(index,request);}
        }
        Image Decode(string file)
        {
            Image next=GameTools.Picture(file,AsyncCover && PageKey==null?512:1280);
            if(next==null && PageKey==PageArtwork.Library && file!=custom)next=GameTools.Picture(custom,1280);
            if(next==null) {
                using(var stream=typeof(ScenePanel).Assembly.GetManifestResourceStream("DirectUnzip.scene"+slot+".jpg"))
                using(var original=Image.FromStream(stream)) {
                    int width=Math.Min(original.Width,PageKey==null && slot>1 && slot<6?430:1200);
                    next=new Bitmap(original,width,width*original.Height/original.Width);
                }
            }
            return next;
        }

        async void Fetch(int index,CancellationTokenSource owner)
        {
            try {
                var image=await SceneGallery.Get(index,owner.Token);
                if(owner.IsCancellationRequested || IsDisposed) {if(image!=null)image.Dispose();return;}
                remote=image;
                Invalidate(true);
            } catch(Exception) { /* Keep local background on network or decode failure. */ }
            finally {if(request==owner)request=null;owner.Dispose();}
        }
        protected override void Dispose(bool disposing)
        {
            if(disposing) {
                layer.Dispose();
                if(request!=null)request.Cancel();
                if(remote!=null)remote.Dispose();
                if(fallback!=null)fallback.Dispose();
            }
            base.Dispose(disposing);
        }
        protected override void OnPaintBackground(PaintEventArgs e)
        {
            base.OnPaintBackground(e);
            Image image=remote??fallback;
            if(Width<4||Height<4||image==null) return;
            layer.Draw(e.Graphics,image,ClientSize,DeviceDpi,g=>DrawScene(g,image));
        }

        void DrawScene(Graphics g, Image image)
        {
            var save=g.Save();
            float scale=Math.Max((float)Width/image.Width,(float)Height/image.Height);
            using(var path=AppTheme.RoundRectangle(ClientRectangle,16*DeviceDpi/96f))
            {
                g.SetClip(path,CombineMode.Intersect);
                g.InterpolationMode=InterpolationMode.HighQualityBilinear;
                if(!PictureStyle.Display(g,image,ClientRectangle))
                    g.DrawImage(image,(Width-image.Width*scale)/2,(Height-image.Height*scale)*.45f,image.Width*scale,image.Height*scale);
                if(PageKey!=null || VideoHeader)PictureStyle.Shade(g,ClientRectangle);
            }
            g.Restore(save);
        }
    }
}
