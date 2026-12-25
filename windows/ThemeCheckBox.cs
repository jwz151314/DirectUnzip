using System;
using System.Drawing;
using System.Drawing.Drawing2D;
using System.Windows.Forms;

namespace DirectUnzip
{
    // Retain the framework's checked state, keyboard handling and accessibility.
    internal sealed class ThemeCheckBox : CheckBox
    {
        private bool hot;
        internal ThemeCheckBox()
        {
            SetStyle(ControlStyles.UserPaint | ControlStyles.AllPaintingInWmPaint |
                ControlStyles.OptimizedDoubleBuffer | ControlStyles.ResizeRedraw, true);
            Cursor=Cursors.Hand;
        }

        protected override void OnMouseEnter(EventArgs e) {base.OnMouseEnter(e); hot=true; Invalidate();}
        protected override void OnMouseLeave(EventArgs e) {base.OnMouseLeave(e); hot=false; Invalidate();}
        protected override void OnPaint(PaintEventArgs e)
        {
            if(SystemInformation.HighContrast) {base.OnPaint(e);return;}
            var g=e.Graphics;
            // A transparent parent may leave another control's pixels in the shared buffer.
            // Restore the whole row before painting the check mark and its text.
            AppTheme.PaintUnder(this,g,InvokePaintBackground);
            bool banner=ForeColor==Color.White;
            float u=DeviceDpi/96f;
            float side=Math.Min(14*u,Height-2);
            if(side<4) return;
            var box=new RectangleF(u,(Height-side)/2,side,side);
            Color stroke=!Enabled?AppTheme.Border:banner?Color.White:
                hot || Checked ? AppTheme.Accent:AppTheme.Muted;
            Color fill=Checked && Enabled ? AppTheme.Accent:banner?Color.FromArgb(30,33,66):AppTheme.Field;
            g.SmoothingMode=SmoothingMode.AntiAlias;
            using(var path=AppTheme.RoundRectangle(box,side*.25f))
            using(var brush=new SolidBrush(fill))
            using(var edge=new Pen(stroke,Math.Max(1f,1.2f*u))) {
                g.FillPath(brush,path);
                g.DrawPath(edge,path);
            }
            if(Checked) {
                using(var pen=new Pen(Enabled?Color.White:AppTheme.Muted,Math.Max(1.6f,side*.14f))) {
                    pen.LineJoin=LineJoin.Round;
                    pen.StartCap=pen.EndCap=LineCap.Round;
                    g.DrawLines(pen,new[]{new PointF(box.Left+side*.22f,box.Top+side*.51f),
                        new PointF(box.Left+side*.42f,box.Top+side*.72f),
                        new PointF(box.Left+side*.80f,box.Top+side*.30f)});
                }
            }
            int left=(int)Math.Ceiling(side+7*u);
            if(Width<=left) return;
            var area=new Rectangle(left,0,Width-left,Height);
            TextRenderer.DrawText(g,Text,Font,area,!Enabled?AppTheme.Muted:banner?Color.White:AppTheme.Ink,
                TextFormatFlags.NoPadding|TextFormatFlags.NoPrefix|TextFormatFlags.VerticalCenter|
                TextFormatFlags.SingleLine|TextFormatFlags.EndEllipsis);
            if(Focused && ShowFocusCues) ControlPaint.DrawFocusRectangle(g,area);
        }
    }
}
