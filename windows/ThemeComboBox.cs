using System;
using System.Drawing;
using System.Drawing.Drawing2D;
using System.Windows.Forms;

namespace DirectUnzip
{
    internal sealed class ThemeComboBox : ComboBox
    {
        internal ThemeComboBox()
        {
            SetStyle(ControlStyles.UserPaint | ControlStyles.OptimizedDoubleBuffer |
                ControlStyles.AllPaintingInWmPaint | ControlStyles.ResizeRedraw, true);
            FlatStyle=FlatStyle.Flat;
            DropDownStyle=ComboBoxStyle.DropDownList;
            DrawMode=DrawMode.OwnerDrawFixed;
            ForeColor=AppTheme.Ink;
            BackColor=AppTheme.Field;
        }

        protected override void OnFontChanged(EventArgs e)
        {
            base.OnFontChanged(e);
            ItemHeight=Font.Height+6;
        }

        protected override void OnSelectedIndexChanged(EventArgs e)
        {
            base.OnSelectedIndexChanged(e);
            Invalidate();
        }

        protected override void OnPaint(PaintEventArgs e)
        {
            var g=e.Graphics;
            AppTheme.PaintUnder(this,g,InvokePaintBackground);
            g.SmoothingMode=SmoothingMode.AntiAlias;
            using(var shape=AppTheme.RoundRectangle(new RectangleF(.5f,.5f,Width-1,Height-1),6))
            using(var brush=new SolidBrush(AppTheme.Field))
            using(var pen=new Pen(Focused?AppTheme.Accent:AppTheme.Border))
            {
                g.FillPath(brush,shape);
                g.DrawPath(pen,shape);
            }
            TextRenderer.DrawText(g,Text,Font,new Rectangle(5,0,Math.Max(0,Width-Height-5),Height),
                Enabled?AppTheme.Ink:AppTheme.Muted,TextFormatFlags.VerticalCenter|TextFormatFlags.SingleLine|
                TextFormatFlags.EndEllipsis|TextFormatFlags.NoPrefix);
            DrawArrow(g,Width-Height/2,Height/2,1);
        }

        internal static void DrawArrow(Graphics g,int x,int y,int direction)
        {
            g.SmoothingMode=SmoothingMode.AntiAlias;
            using(var pen=new Pen(AppTheme.Muted,1.5f))
                g.DrawLines(pen,new[]{new Point(x-3,y-direction),new Point(x,y+2*direction),new Point(x+3,y-direction)});
        }

        protected override void OnDrawItem(DrawItemEventArgs e)
        {
            if(e.Index<0 || e.Index>=Items.Count) return;
            bool hot=(e.State & DrawItemState.Selected)!=0;
            using(var fill=new SolidBrush(hot?AppTheme.Tint:AppTheme.Field))
                e.Graphics.FillRectangle(fill,e.Bounds);
            TextRenderer.DrawText(e.Graphics,GetItemText(Items[e.Index]),Font,Rectangle.Inflate(e.Bounds,-3,0),
                AppTheme.Ink,TextFormatFlags.VerticalCenter|TextFormatFlags.SingleLine|TextFormatFlags.EndEllipsis);
        }
    }
}
