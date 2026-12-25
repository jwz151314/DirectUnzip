using System;
using System.Drawing;
using System.Drawing.Drawing2D;
using System.Windows.Forms;

namespace DirectUnzip
{
    // Preview and export use the same source rectangle, including at extreme aspect ratios.
    internal sealed class PictureCrop : Control
    {
        readonly Image source;
        readonly float aspect;
        float x=.5f,y=.5f,zoom=1;
        Point last;
        internal PictureCrop(Image source,float aspect)
        {
            this.source=source;
            this.aspect=aspect;
            DoubleBuffered=true;
            ResizeRedraw=true;
            Dock=DockStyle.Fill;
            BackColor=AppTheme.Field;
            Cursor=Cursors.Hand;
            AccessibleName="拖动调整图片位置";
        }
        internal static RectangleF Crop(int width,int height,float aspect,float zoom,float x,float y)
        {
            float w=Math.Min(width,height*aspect)/Math.Max(1,zoom);
            float h=w/aspect;
            return new RectangleF((width-w)*Math.Max(0,Math.Min(x,1)),(height-h)*Math.Max(0,Math.Min(y,1)),w,h);
        }
        RectangleF Source {get{return Crop(source.Width,source.Height,aspect,zoom,x,y);}}
        RectangleF Frame {
            get {
                float w=Math.Min(Width,Height*aspect);
                return new RectangleF((Width-w)/2,(Height-w/aspect)/2,w,w/aspect);
            }
        }
        protected override void OnMouseDown(MouseEventArgs e)
        {
            base.OnMouseDown(e);
            last=e.Location;
        }
        protected override void OnMouseMove(MouseEventArgs e)
        {
            base.OnMouseMove(e);
            if(e.Button!=MouseButtons.Left || !Capture || Frame.Width<=0)return;
            RectangleF area=Source;
            float scale=area.Width/Frame.Width;
            if(source.Width>area.Width)x=Math.Max(0,Math.Min(1,x-(e.X-last.X)*scale/(source.Width-area.Width)));
            if(source.Height>area.Height)y=Math.Max(0,Math.Min(1,y-(e.Y-last.Y)*scale/(source.Height-area.Height)));
            last=e.Location;
            Invalidate();
        }
        static void Draw(Graphics g,Image image,RectangleF target,RectangleF crop)
        {
            g.InterpolationMode=InterpolationMode.HighQualityBicubic;
            g.DrawImage(image,target,crop,GraphicsUnit.Pixel);
        }
        protected override void OnPaint(PaintEventArgs e)
        {
            if(Frame.Width>0)Draw(e.Graphics,source,Frame,Source);
        }
        internal Bitmap Result()
        {
            RectangleF area=Source;
            var result=new Bitmap(Math.Max(1,(int)Math.Round(area.Width)),Math.Max(1,(int)Math.Round(area.Height)));
            using(var g=Graphics.FromImage(result))Draw(g,source,new RectangleF(0,0,result.Width,result.Height),area);
            return result;
        }
        internal static Bitmap Edit(IWin32Window owner,Image source,float aspect)
        {
            using(var form=new Form {Text="调整图片",StartPosition=FormStartPosition.CenterParent,
                ShowInTaskbar=false,BackColor=AppTheme.Canvas,ForeColor=AppTheme.Ink,
                Font=new Font("Microsoft YaHei UI",9),AutoScaleMode=AutoScaleMode.Dpi,
                ClientSize=new Size(640,466),MinimumSize=new Size(400,340)}) {
                var layout=MainForm.Rows(42,0,50,50);
                layout.Padding=new Padding(18,6,18,14);
                form.Controls.Add(layout);
                var note=AppTheme.Label("拖动图片调整位置，移动滑块缩放  ·  100%");
                var crop=new PictureCrop(source,aspect);
                var bar=new TrackBar {Dock=DockStyle.Fill,Minimum=100,Maximum=400,Value=100,
                    TickFrequency=50,LargeChange=20,AccessibleName="图片缩放"};
                bar.ValueChanged+=delegate {
                    crop.zoom=bar.Value/100f;
                    note.Text="拖动图片调整位置，移动滑块缩放  ·  "+bar.Value+"%";
                    crop.Invalidate();
                };
                var actions=AppTheme.Grid(3,1);
                for(int i=0;i<3;i++)actions.ColumnStyles.Add(new ColumnStyle(SizeType.Percent,100f/3));
                var reset=MainForm.LinkButton("重置",()=>{bar.Value=100;crop.x=crop.y=.5f;crop.Invalidate();});
                var cancel=MainForm.LinkButton("取消",()=>form.DialogResult=DialogResult.Cancel);
                var apply=MainForm.LinkButton("应用图片",()=>form.DialogResult=DialogResult.OK,true);
                actions.Controls.Add(reset,0,0);
                actions.Controls.Add(cancel,1,0);
                actions.Controls.Add(apply,2,0);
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
