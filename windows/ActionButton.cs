using System;
using System.Drawing;
using System.Drawing.Drawing2D;
using System.Windows.Forms;

namespace DirectUnzip
{
    // Keep native Button keyboard, dialog and accessibility behavior.
    internal sealed class ActionButton : Button
    {
        readonly Timer frames=new Timer { Interval=16 };
        float hover,press;
        bool over,down;
        internal ActionButton()
        {
            SetStyle(ControlStyles.UserPaint|ControlStyles.AllPaintingInWmPaint|
                ControlStyles.OptimizedDoubleBuffer|ControlStyles.ResizeRedraw,true);
            Cursor=Cursors.Hand;
            frames.Tick+=delegate {
                hover=Step(hover,over ? 1f : 0f,0.17f);
                press=Step(press,down ? 1f : 0f,0.14f);
                if (hover==(over?1f:0f) && press==(down?1f:0f)) frames.Stop();
                Invalidate();
            };
        }
        static float Step(float value,float target,float speed)
        {
            return value<target ? Math.Min(target,value+speed) : Math.Max(target,value-speed);
        }
        void Animate(bool hot,bool pressed)
        {
            over=hot;down=pressed;
            if (pressed) press=1;
            frames.Start();
            Invalidate();
        }
        protected override void OnMouseEnter(EventArgs e) {base.OnMouseEnter(e);Animate(true,down);}
        protected override void OnMouseLeave(EventArgs e) {base.OnMouseLeave(e);Animate(false,false);}
        protected override void OnMouseDown(MouseEventArgs e)
        {
            base.OnMouseDown(e);
            if (e.Button==MouseButtons.Left) {Animate(true,true);Update();}
        }
        protected override void OnMouseUp(MouseEventArgs e)
        {
            Animate(ClientRectangle.Contains(e.Location),false);
            base.OnMouseUp(e);
        }
        protected override void OnMouseCaptureChanged(EventArgs e)
        {
            if (!Capture && down) Animate(over,false);
            base.OnMouseCaptureChanged(e);
        }
        protected override void OnKeyDown(KeyEventArgs e)
        {
            if (e.KeyCode==Keys.Space) Animate(over,true);
            base.OnKeyDown(e);
        }
        protected override void OnKeyUp(KeyEventArgs e)
        {
            if (e.KeyCode==Keys.Space) Animate(over,false);
            base.OnKeyUp(e);
        }
        protected override void OnLostFocus(EventArgs e) {Animate(false,false);base.OnLostFocus(e);}
        protected override void OnEnabledChanged(EventArgs e)
        {
            if (!Enabled) {frames.Stop();down=over=false;press=hover=0;}
            base.OnEnabledChanged(e);
        }
        protected override void Dispose(bool disposing) {if(disposing) frames.Dispose();base.Dispose(disposing);}

        protected override void OnPaintBackground(PaintEventArgs e)
        {
            if (Parent==null) {base.OnPaintBackground(e);return;}
            var saved=e.Graphics.Save();
            e.Graphics.TranslateTransform(-Left,-Top);
            using (var args=new PaintEventArgs(e.Graphics,Bounds)) InvokePaintBackground(Parent,args);
            e.Graphics.Restore(saved);
        }
        protected override void OnPaint(PaintEventArgs e)
        {
            if (Width<12 || Height<12) return;
            var g=e.Graphics;
            g.SmoothingMode=SmoothingMode.AntiAlias;
            float scale=DeviceDpi/96f;
            float inset=press*1.8f*scale;
            var bounds=new RectangleF(0.7f+inset,0.7f+inset,Width-1.4f-2*inset,Height-2.4f-2*inset);
            bool primary=Enabled && BackColor==AppTheme.Accent;
            Color fill=Enabled?BackColor:AppTheme.Field;
            Color edge=AppTheme.Border;
            if (Enabled) {
                fill=AppTheme.Blend(fill,primary?Color.White:AppTheme.Accent,hover*0.11f);
                fill=AppTheme.Blend(fill,primary?Color.Black:AppTheme.Accent,press*0.27f);
                edge=AppTheme.Blend(edge,AppTheme.Accent,hover*0.85f);
            }
            float radius=Math.Min(10*scale,Math.Min(bounds.Height,bounds.Width)/2);
            using(var path=AppTheme.RoundRectangle(bounds,radius))
            using(var brush=new LinearGradientBrush(bounds,fill,
                    AppTheme.Blend(fill,Color.Black,primary?0.14f:0.022f),85f))
            using(var pen=new Pen(primary?AppTheme.Accent:edge)) {
                g.FillPath(brush,path);
                g.DrawPath(pen,path);
                if (Focused && ShowFocusCues && bounds.Width>9 && bounds.Height>9) {
                    using(var focus=new Pen(primary?Color.White:AppTheme.Accent,1.5f))
                    using(var ring=AppTheme.RoundRectangle(RectangleF.Inflate(bounds,-3,-3),Math.Max(1,radius-3)))
                        g.DrawPath(focus,ring);
                }
            }
            var text=Rectangle.Round(bounds);
            if(down) text.Offset(0,1);
            Color ink=Enabled?ForeColor:AppTheme.Muted;
            var flags=TextFormatFlags.SingleLine|TextFormatFlags.VerticalCenter|TextFormatFlags.HorizontalCenter|
                TextFormatFlags.NoPrefix|TextFormatFlags.NoPadding|TextFormatFlags.EndEllipsis;
            int width=TextRenderer.MeasureText(g,Text,Font,new Size(2048,256),
                TextFormatFlags.NoPadding|TextFormatFlags.NoPrefix|TextFormatFlags.SingleLine).Width;
            if ((Text=="启动游戏" || Text=="添加游戏" || Text=="游戏资源库") && text.Width>width+30*scale) {
                float x=text.Left+(text.Width-width-21*scale)/2f,y=text.Top+text.Height/2f;
                var save=g.Save();
                g.TranslateTransform(x,y);
                g.ScaleTransform(scale,scale);
                using(var icon=new SolidBrush(ink)) {
                    if(Text=="启动游戏") g.FillPolygon(icon,new[]{new Point(1,-6),new Point(11,0),new Point(1,6)});
                    else if(Text=="添加游戏") {g.FillRectangle(icon,0,-1,12,2);g.FillRectangle(icon,5,-6,2,12);}
                    else for(int i=0;i<4;i++) g.FillRectangle(icon,(i%2)*7,(i/2)*7-6,5,5);
                }
                g.Restore(save);
                int start=(int)Math.Ceiling(x+21*scale);
                text.Width=text.Right-start;
                text.X=start;
                flags &= ~TextFormatFlags.HorizontalCenter;
            }
            TextRenderer.DrawText(g,Text,Font,text,ink,flags);
        }
    }
}
