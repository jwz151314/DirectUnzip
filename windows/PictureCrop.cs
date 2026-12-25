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
        float x=.5f,y=.5f;
        int percent=100;
        Action<int> changed;
        Point start;
        RectangleF initial;
        float dragScale,anchorX,anchorY,pointerX,pointerY;
        bool sizing,dragging;

        internal PictureCrop(Image source,float aspect)
        {
            this.source=source;
            this.aspect=Math.Max(.01f,aspect);
            DoubleBuffered=true;
            ResizeRedraw=true;
            Dock=DockStyle.Fill;
            BackColor=AppTheme.Field;
            AccessibleName="拖动选框移动，拖动四角缩放，框外拖动重新框选";
        }

        static float Clamp(float value) {return Math.Max(0,Math.Min(value,1));}
        // A negative offset means the frame includes space outside the original.
        internal static RectangleF Crop(int width,int height,float aspect,float zoom,float x,float y)
        {
            float w=Math.Min(width,height*aspect)/Math.Max(.05f,Math.Min(8,zoom));
            float h=w/aspect;
            return new RectangleF((width-w)*Clamp(x),(height-h)*Clamp(y),w,h);
        }
        RectangleF Source {get{return Crop(source.Width,source.Height,aspect,percent/100f,x,y);}}
        float BaseWidth {get{return Math.Min(source.Width,source.Height*aspect);}}
        float ScaleFactor {
            get {
                RectangleF r=Source;
                return Math.Min(Math.Max(1,Width-28)/Math.Max(source.Width,r.Width),
                    Math.Max(1,Height-28)/Math.Max(source.Height,r.Height));
            }
        }
        RectangleF Original {
            get {
                float s=ScaleFactor,w=source.Width*s,h=source.Height*s;
                return new RectangleF((Width-w)/2+Math.Max(0,Source.Width*s-w)*(x-.5f),
                    (Height-h)/2+Math.Max(0,Source.Height*s-h)*(y-.5f),w,h);
            }
        }
        RectangleF Frame {
            get {
                RectangleF r=Source,o=Original;
                float s=ScaleFactor;
                return new RectangleF(o.X+r.X*s,o.Y+r.Y*s,r.Width*s,r.Height*s);
            }
        }
        void Position(float left,float top)
        {
            RectangleF r=Source;
            float dx=source.Width-r.Width,dy=source.Height-r.Height;
            x=Math.Abs(dx)<.001f?.5f:Clamp(left/dx);
            y=Math.Abs(dy)<.001f?.5f:Clamp(top/dy);
            Invalidate();
        }
        void SetZoom(int value)
        {
            if(percent==value)return;
            RectangleF r=Source;
            percent=Math.Max(5,Math.Min(800,value));
            Position(r.X+(r.Width-Source.Width)/2,r.Y+(r.Height-Source.Height)/2);
            if(changed!=null)changed(percent);
        }
        void Center(bool fit)
        {
            SetZoom(fit?(int)Math.Floor(100*BaseWidth/Math.Max(source.Width,source.Height*aspect)):100);
            x=y=.5f;
            Invalidate();
        }
        static bool Corner(RectangleF f,Point p)
        {
            return Math.Min(Math.Abs(p.X-f.Left),Math.Abs(p.X-f.Right))<12 &&
                Math.Min(Math.Abs(p.Y-f.Top),Math.Abs(p.Y-f.Bottom))<12 &&
                (Math.Abs(p.X-f.Left-f.Width/2)>f.Width*.2f || Math.Abs(p.Y-f.Top-f.Height/2)>f.Height*.2f);
        }
        protected override void OnMouseDown(MouseEventArgs e)
        {
            base.OnMouseDown(e);
            if(e.Button!=MouseButtons.Left)return;
            Focus();
            start=e.Location;
            initial=Source;
            dragScale=ScaleFactor;
            var f=Frame;
            pointerX=(e.X-Original.X)/dragScale;
            pointerY=(e.Y-Original.Y)/dragScale;
            bool corner=Corner(f,start);
            sizing=corner || !f.Contains(start);
            anchorX=corner?(e.X<f.X+f.Width/2?initial.Right:initial.Left):pointerX;
            anchorY=corner?(e.Y<f.Y+f.Height/2?initial.Bottom:initial.Top):pointerY;
            Capture=dragging=true;
        }
        protected override void OnMouseUp(MouseEventArgs e)
        {
            dragging=false;
            base.OnMouseUp(e);
        }
        protected override void OnMouseWheel(MouseEventArgs e)
        {
            base.OnMouseWheel(e);
            SetZoom(percent+Math.Sign(e.Delta)*(percent>100?10:2));
        }
        protected override void OnMouseMove(MouseEventArgs e)
        {
            base.OnMouseMove(e);
            if(!dragging || !Capture || e.Button!=MouseButtons.Left) {
                var box=Frame;
                bool diagonal=(e.X<box.X+box.Width/2)==(e.Y<box.Y+box.Height/2);
                Cursor=Corner(box,e.Location)?(diagonal?Cursors.SizeNWSE:Cursors.SizeNESW):
                    box.Contains(e.Location)?Cursors.SizeAll:Cursors.Cross;
                return;
            }
            float dx=(e.X-start.X)/dragScale,dy=(e.Y-start.Y)/dragScale;
            if(!sizing) {
                // When the frame covers the viewport, drag the image instead.
                Position(initial.X+(initial.Width>source.Width?-dx:dx),
                    initial.Y+(initial.Height>source.Height?-dy:dy));
                return;
            }
            float px=pointerX+dx;
            float py=pointerY+dy;
            float width=Math.Max(Math.Abs(px-anchorX),Math.Abs(py-anchorY)*aspect);
            if(width*dragScale<2)return;
            SetZoom((int)Math.Round(100*BaseWidth/width));
            Position(px<anchorX?anchorX-Source.Width:anchorX,py<anchorY?anchorY-Source.Height:anchorY);
        }

        void Draw(Graphics g,RectangleF target)
        {
            RectangleF r=Source;
            var state=g.Save();
            g.SetClip(target,CombineMode.Intersect);
            g.InterpolationMode=InterpolationMode.HighQualityBicubic;
            if(percent<100) {
                g.DrawImage(source,target,Crop(source.Width,source.Height,aspect,1,.5f,.5f),GraphicsUnit.Pixel);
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
            g.InterpolationMode=InterpolationMode.HighQualityBilinear;
            g.DrawImage(source,Original);
            using(var shade=new SolidBrush(Color.FromArgb(145,10,15,30)))g.FillRectangle(shade,ClientRectangle);
            Draw(g,f);
            using(var grid=new Pen(Color.FromArgb(105,Color.White)))
            using(var edge=new Pen(Color.FromArgb(41,210,185),2)) {
                for(int i=1;i<3;i++) {
                    float a=f.X+i*f.Width/3,b=f.Y+i*f.Height/3;
                    g.DrawLine(grid,a,f.Top,a,f.Bottom);
                    g.DrawLine(grid,f.Left,b,f.Right,b);
                }
                g.DrawRectangle(edge,f.X,f.Y,f.Width,f.Height);
                foreach(float a in new[]{f.Left,f.Right})foreach(float b in new[]{f.Top,f.Bottom}) {
                    g.FillEllipse(Brushes.White,a-5,b-5,10,10);
                    g.DrawEllipse(edge,a-5,b-5,10,10);
                }
            }
        }
        internal Bitmap Result()
        {
            RectangleF r=Source;
            float s=Math.Min(1,1920/Math.Max(r.Width,r.Height));
            var result=new Bitmap(Math.Max(1,(int)Math.Round(r.Width*s)),Math.Max(1,(int)Math.Round(r.Height*s)));
            using(var g=Graphics.FromImage(result))Draw(g,new RectangleF(0,0,result.Width,result.Height));
            return result;
        }
        internal static Bitmap Edit(IWin32Window owner,Image source,float aspect)
        {
            using(var form=new Form {Text="调整图片",StartPosition=FormStartPosition.CenterParent,
                ShowInTaskbar=false,BackColor=AppTheme.Canvas,ForeColor=AppTheme.Ink,
                Font=new Font("Microsoft YaHei UI",9),AutoScaleMode=AutoScaleMode.Dpi,
                ClientSize=new Size(720,560),MinimumSize=new Size(472,380)}) {
                var layout=MainForm.Rows(48,0,50,52);
                layout.Padding=new Padding(16,4,16,12);
                form.Controls.Add(layout);
                var note=AppTheme.Label("");
                var crop=new PictureCrop(source,aspect);
                var bar=new TrackBar {Dock=DockStyle.Fill,Minimum=5,Maximum=800,Value=100,
                    TickStyle=TickStyle.None,LargeChange=10,AccessibleName="图片缩放"};
                crop.changed=value=>{
                    bar.Value=value;
                    note.Text=value+"%  ·  框内移动，四角缩放，框外拖动重新框选";
                };
                crop.changed(100);
                bar.ValueChanged+=delegate {crop.SetZoom(bar.Value);};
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
                layout.Controls.Add(bar,0,2);
                layout.Controls.Add(actions,0,3);
                return form.ShowDialog(owner)==DialogResult.OK?crop.Result():null;
            }
        }
    }
}
