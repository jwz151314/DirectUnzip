using System;
using System.Drawing;
using System.Drawing.Drawing2D;
using System.Windows.Forms;

namespace DirectUnzip
{
    internal sealed class PictureCrop : Control
    {
        readonly Image source;
        readonly float aspect;
        // The selection lives in the unzoomed workspace. Only the photo moves under it.
        RectangleF box,initial;
        int percent=100;
        PointF origin,oldOrigin;
        Point start;
        Action<int> changed;
        const int L=1,R=2,T=4,B=8,MoveBox=16,NewBox=32,Pan=64;
        int mode;

        internal PictureCrop(Image source,float aspect)
        {
            this.source=source;
            this.aspect=Math.Max(.01f,aspect);
            DoubleBuffered=true;
            ResizeRedraw=true;
            Dock=DockStyle.Fill;
            BackColor=Color.FromArgb(10,11,15);
            AccessibleName="拖动白边单独裁剪，滚轮缩放，右键拖动图片";
            Center(false);
        }

        static float Clamp(float value) {return Math.Max(0,Math.Min(value,1));}
        // A negative offset means the frame includes space outside the original.
        internal static RectangleF Crop(int width,int height,float aspect,float zoom,float x,float y)
        {
            float w=Math.Min(width,height*aspect)/Math.Max(.05f,Math.Min(8,zoom));
            float h=w/aspect;
            return new RectangleF((width-w)*Clamp(x),(height-h)*Clamp(y),w,h);
        }
        float Zoom {get{return percent/100f;}}
        RectangleF Source {
            get {return new RectangleF((box.Left-origin.X)/Zoom,(box.Top-origin.Y)/Zoom,
                box.Width/Zoom,box.Height/Zoom);}
        }
        float ScaleFactor {
            get {return Math.Min(Math.Max(1,Width-32)/(float)source.Width,Math.Max(1,Height-32)/(float)source.Height);}
        }
        float ScreenX {get{return (Width-source.Width*ScaleFactor)/2;}}
        float ScreenY {get{return (Height-source.Height*ScaleFactor)/2;}}
        RectangleF Frame {
            get {
                float s=ScaleFactor;
                return new RectangleF(ScreenX+box.X*s,ScreenY+box.Y*s,box.Width*s,box.Height*s);
            }
        }
        static float Limit(float n,float a,float b) {return Math.Max(Math.Min(a,b),Math.Min(n,Math.Max(a,b)));}
        void Place(float x,float y)
        {
            origin.X=Limit(x,box.Left,box.Right-source.Width*Zoom);
            origin.Y=Limit(y,box.Top,box.Bottom-source.Height*Zoom);
            Invalidate();
        }
        void ZoomAt(int value,float x,float y)
        {
            int next=Math.Max(5,Math.Min(800,value));
            float ratio=next/(float)percent;
            percent=next;
            Place(x-(x-origin.X)*ratio,y-(y-origin.Y)*ratio);
            if(changed!=null)changed(percent);
        }
        void SetZoom(int value) {ZoomAt(value,box.X+box.Width/2,box.Y+box.Height/2);}
        void Center(bool fit)
        {
            box=Crop(source.Width,source.Height,aspect,1,.5f,.5f);
            percent=fit?Math.Max(5,(int)Math.Floor(100*Math.Min(box.Width/source.Width,box.Height/source.Height))):100;
            Place(source.Width*(1-Zoom)/2,source.Height*(1-Zoom)/2);
            if(changed!=null)changed(percent);
        }
        static int Hit(RectangleF f,Point p)
        {
            const float slop=12;
            if(p.X<f.Left-slop || p.X>f.Right+slop || p.Y<f.Top-slop || p.Y>f.Bottom+slop)return NewBox;
            float mx=f.X+f.Width/2,my=f.Y+f.Height/2;
            int horizontal=Math.Abs(p.X-mx)<f.Width*.20f?0:
                Math.Abs(p.X-(p.X<mx?f.Left:f.Right))<=slop?(p.X<mx?L:R):0;
            int vertical=Math.Abs(p.Y-my)<f.Height*.20f?0:
                Math.Abs(p.Y-(p.Y<my?f.Top:f.Bottom))<=slop?(p.Y<my?T:B):0;
            return (horizontal|vertical)==0?MoveBox:horizontal|vertical;
        }
        protected override void OnMouseEnter(EventArgs e)
        {
            base.OnMouseEnter(e);
            if(CanFocus && FindForm()!=null && FindForm().ContainsFocus)Focus();
        }
        protected override void OnMouseDown(MouseEventArgs e)
        {
            base.OnMouseDown(e);
            if(e.Button!=MouseButtons.Left && e.Button!=MouseButtons.Right)return;
            Focus();
            start=e.Location;
            initial=box;
            oldOrigin=origin;
            mode=e.Button==MouseButtons.Right?Pan:Hit(Frame,start);
            Capture=true;
        }
        protected override void OnMouseUp(MouseEventArgs e)
        {
            mode=0;
            Capture=false;
            base.OnMouseUp(e);
        }
        protected override void OnMouseWheel(MouseEventArgs e)
        {
            base.OnMouseWheel(e);
            if(e.Delta==0 || mode!=0)return;
            float x=Limit((e.X-ScreenX)/ScaleFactor,box.Left,box.Right);
            float y=Limit((e.Y-ScreenY)/ScaleFactor,box.Top,box.Bottom);
            int next=(int)Math.Round(percent*Math.Pow(1.12,Math.Max(-30,Math.Min(30,e.Delta/120.0))));
            ZoomAt(next==percent?next+Math.Sign(e.Delta):next,x,y);
        }
        protected override void OnKeyDown(KeyEventArgs e)
        {
            base.OnKeyDown(e);
            if(e.KeyCode==Keys.Add || e.KeyCode==Keys.Oemplus)SetZoom(percent+5);
            else if(e.KeyCode==Keys.Subtract || e.KeyCode==Keys.OemMinus)SetZoom(percent-5);
            else return;
            e.Handled=true;
        }
        protected override void OnMouseMove(MouseEventArgs e)
        {
            base.OnMouseMove(e);
            if(mode==0 || !Capture) {
                mode=0;
                switch(Hit(Frame,e.Location)) {
                    case L:case R: Cursor=Cursors.SizeWE;break;
                    case T:case B: Cursor=Cursors.SizeNS;break;
                    case L|T:case R|B: Cursor=Cursors.SizeNWSE;break;
                    case R|T:case L|B: Cursor=Cursors.SizeNESW;break;
                    case MoveBox: Cursor=Cursors.SizeAll;break;
                    default: Cursor=Cursors.Cross;break;
                }
                return;
            }
            float s=ScaleFactor,dx=(e.X-start.X)/s,dy=(e.Y-start.Y)/s;
            float w=source.Width,h=source.Height;
            float minW=Math.Min(32/s,initial.Width),minH=Math.Min(32/s,initial.Height);
            if(mode==Pan) {
                Place(oldOrigin.X+dx,oldOrigin.Y+dy);
                return;
            }
            if(mode==MoveBox) {
                box=initial;
                if(initial.Width<=w*Zoom)box.X=Limit(initial.X+dx,0,w-initial.Width);
                if(initial.Height<=h*Zoom)box.Y=Limit(initial.Y+dy,0,h-initial.Height);
                Place(oldOrigin.X+(initial.Width>w*Zoom?dx:0),oldOrigin.Y+(initial.Height>h*Zoom?dy:0));
                return;
            }
            float l=initial.Left,r=initial.Right,t=initial.Top,b=initial.Bottom;
            if(mode==NewBox) {
                float x=Limit((start.X-ScreenX)/s,0,w),y=Limit((start.Y-ScreenY)/s,0,h);
                float px=Limit((e.X-ScreenX)/s,0,w),py=Limit((e.Y-ScreenY)/s,0,h);
                if(Math.Abs(px-x)<minW || Math.Abs(py-y)<minH)return;
                l=Math.Min(x,px);r=Math.Max(x,px);t=Math.Min(y,py);b=Math.Max(y,py);
            } else {
                if((mode&L)!=0)l=Limit(l+dx,0,r-minW);
                if((mode&R)!=0)r=Limit(r+dx,l+minW,w);
                if((mode&T)!=0)t=Limit(t+dy,0,b-minH);
                if((mode&B)!=0)b=Limit(b+dy,t+minH,h);
            }
            box=RectangleF.FromLTRB(l,t,r,b);
            Place(oldOrigin.X,oldOrigin.Y);
        }

        void Draw(Graphics g,RectangleF target)
        {
            RectangleF r=Source;
            var state=g.Save();
            g.SetClip(target,CombineMode.Intersect);
            g.InterpolationMode=InterpolationMode.HighQualityBicubic;
            if(r.X<-.001f || r.Y<-.001f || r.Right>source.Width+.001f || r.Bottom>source.Height+.001f) {
                g.DrawImage(source,target,Crop(source.Width,source.Height,r.Width/r.Height,1,.5f,.5f),GraphicsUnit.Pixel);
                using(var shade=new SolidBrush(Color.FromArgb(160,13,18,31)))g.FillRectangle(shade,target);
            }
            var visible=RectangleF.Intersect(r,new RectangleF(0,0,source.Width,source.Height));
            float sx=target.Width/r.Width,sy=target.Height/r.Height;
            var output=new RectangleF(target.X+(visible.X-r.X)*sx,target.Y+(visible.Y-r.Y)*sy,
                visible.Width*sx,visible.Height*sy);
            g.DrawImage(source,output,visible,GraphicsUnit.Pixel);
            g.Restore(state);
        }
        protected override void OnPaint(PaintEventArgs e)
        {
            var g=e.Graphics;
            var f=Frame;
            float s=ScaleFactor;
            g.InterpolationMode=InterpolationMode.HighQualityBilinear;
            g.DrawImage(source,ScreenX+origin.X*s,ScreenY+origin.Y*s,source.Width*Zoom*s,source.Height*Zoom*s);
            using(var shade=new SolidBrush(Color.FromArgb(175,0,0,0)))g.FillRectangle(shade,ClientRectangle);
            Draw(g,f);
            g.SmoothingMode=SmoothingMode.AntiAlias;
            using(var grid=new Pen(Color.FromArgb(85,Color.White)))
            using(var edge=new Pen(Color.FromArgb(210,Color.White)))
            using(var shadow=new Pen(Color.FromArgb(155,Color.Black),6))
            using(var grip=new Pen(Color.White,4)) {
                for(int i=1;i<3;i++) {
                    float a=f.X+i*f.Width/3,b=f.Y+i*f.Height/3;
                    g.DrawLine(grid,a,f.Top,a,f.Bottom);
                    g.DrawLine(grid,f.Left,b,f.Right,b);
                }
                g.DrawRectangle(edge,f.X,f.Y,f.Width,f.Height);
                float cx=f.X+f.Width/2,cy=f.Y+f.Height/2;
                float xlen=Math.Min(21,f.Width*.12f),ylen=Math.Min(21,f.Height*.12f);
                foreach(var p in new[]{shadow,grip}) {
                    foreach(float a in new[]{f.Left,f.Right}) {
                        g.DrawLine(p,a,cy-ylen,a,cy+ylen);
                        foreach(float b in new[]{f.Top,f.Bottom})
                            g.DrawLines(p,new[]{new PointF(a+(a<cx?xlen:-xlen),b),new PointF(a,b),
                                new PointF(a,b+(b<cy?ylen:-ylen))});
                    }
                    foreach(float b in new[]{f.Top,f.Bottom})g.DrawLine(p,cx-xlen,b,cx+xlen,b);
                }
            }
        }
        internal Bitmap Result()
        {
            // Keep the whole selection visible in fixed-aspect banners without stretching it.
            RectangleF r=Source;
            float w=Math.Max(r.Width,r.Height*aspect),h=w/aspect;
            float s=Math.Min(1,1920/Math.Max(w,h));
            var result=new Bitmap(Math.Max(1,(int)Math.Round(w*s)),Math.Max(1,(int)Math.Round(h*s)));
            using(var g=Graphics.FromImage(result)) {
                g.Clear(BackColor);
                float scale=Math.Min(result.Width/r.Width,result.Height/r.Height);
                float cw=r.Width*scale,ch=r.Height*scale;
                Draw(g,new RectangleF((result.Width-cw)/2,(result.Height-ch)/2,cw,ch));
            }
            return result;
        }
        internal static Bitmap Edit(IWin32Window owner,Image source,float aspect)
        {
            using(var form=new Form {Text="调整图片",StartPosition=FormStartPosition.CenterParent,
                ShowInTaskbar=false,BackColor=AppTheme.Canvas,ForeColor=AppTheme.Ink,
                Font=new Font("Microsoft YaHei UI",9),AutoScaleMode=AutoScaleMode.Dpi,
                ClientSize=new Size(760,620),MinimumSize=new Size(472,380)}) {
                var layout=MainForm.Rows(48,0,52);
                layout.Padding=new Padding(16,4,16,12);
                form.Controls.Add(layout);
                var note=AppTheme.Label("");
                var crop=new PictureCrop(source,aspect);
                crop.changed=value=>note.Text=value+"%   ·   拖动白边裁剪，滚轮缩放，右键拖动图片";
                crop.changed(100);
                var actions=AppTheme.Grid(4,1);
                for(int i=0;i<4;i++)actions.ColumnStyles.Add(new ColumnStyle(SizeType.Percent,25));
                var cancel=MainForm.LinkButton("取消",()=>form.DialogResult=DialogResult.Cancel);
                var apply=MainForm.LinkButton("应用图片",()=>form.DialogResult=DialogResult.OK,true);
                actions.Controls.Add(MainForm.LinkButton("显示全图",()=>crop.Center(true)),0,0);
                actions.Controls.Add(MainForm.LinkButton("重置",()=>crop.Center(false)),1,0);
                actions.Controls.Add(cancel,2,0);
                actions.Controls.Add(apply,3,0);
                form.AcceptButton=apply;
                form.CancelButton=cancel;
                layout.Controls.Add(note,0,0);
                layout.Controls.Add(crop,0,1);
                layout.Controls.Add(actions,0,2);
                return form.ShowDialog(owner)==DialogResult.OK?crop.Result():null;
            }
        }
    }
}
