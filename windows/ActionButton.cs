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
            SetStyle(ControlStyles.Opaque|ControlStyles.UserPaint|ControlStyles.AllPaintingInWmPaint|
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

        private void DrawSetting(Graphics g,Color ink)
        {
            using(var pen=new Pen(ink,1.45f)) {
                pen.LineJoin=LineJoin.Round;
                pen.StartCap=pen.EndCap=LineCap.Round;
                if(Text=="高级设置") {
                    for(int i=0;i<3;i++) {
                        int x=i==1?9:4,y=i*5-5;
                        g.DrawLine(pen,0,y,x-2,y);
                        g.DrawEllipse(pen,x-1.6f,y-1.6f,3.2f,3.2f);
                        g.DrawLine(pen,x+2,y,13,y);
                    }
                } else if(Text=="整理与历史") {
                    g.DrawArc(pen,1,-6,12,12,218,294);
                    g.DrawLines(pen,new[]{new Point(1,-6),new Point(1,-3),new Point(4,-3)});
                    g.DrawLines(pen,new[]{new Point(7,-3),new Point(7,0),new Point(10,2)});
                } else if(Text=="完整性检测") {
                    g.DrawPolygon(pen,new[]{new Point(1,-5),new Point(7,-7),new Point(13,-5),
                        new Point(12,3),new Point(7,7),new Point(2,3)});
                    g.DrawLines(pen,new[]{new Point(4,0),new Point(6,2),new Point(10,-2)});
                } else {
                    g.DrawEllipse(pen,6,-6,7,7);
                    g.DrawLine(pen,7,0,1,6);
                    g.DrawLine(pen,1,6,4,6);
                    g.DrawLine(pen,4,3,6,3);
                }
            }
        }
        protected override void OnPaint(PaintEventArgs e)
        {
            var g=e.Graphics;
            AppTheme.PaintUnder(this,g,InvokePaintBackground);
            if (Width<12 || Height<12) return;
            g.SmoothingMode=SmoothingMode.AntiAlias;
            float scale=DeviceDpi/96f;
            float inset=press*1.7f*scale;
            var bounds=new RectangleF(1f+inset,1f+inset,Width-2f-2*inset,Height-2f-2*inset);
            if(bounds.Width<2 || bounds.Height<2) return;
            bool primary=Enabled && BackColor==AppTheme.Accent;
            bool setting=Text=="高级设置" || Text=="整理与历史" || Text=="完整性检测" || Text=="本地密码本";
            Color fill=Enabled?BackColor:AppTheme.Field;
            if(setting) fill=AppTheme.Blend(AppTheme.Surface,AppTheme.Tint,AppTheme.Dark?.32f:.37f);
            Color edge=AppTheme.Border;
            if (Enabled) {
                fill=AppTheme.Blend(fill,primary?Color.White:AppTheme.Accent,hover*0.11f);
                fill=AppTheme.Blend(fill,primary?Color.Black:AppTheme.Accent,press*0.27f);
                edge=AppTheme.Blend(edge,AppTheme.Accent,hover*0.85f);
            }
            float radius=Math.Min(8*scale,Math.Min(bounds.Height,bounds.Width)/2);
            using(var path=AppTheme.RoundRectangle(bounds,radius))
            using(var brush=new LinearGradientBrush(bounds,primary?AppTheme.Blend(fill,Color.White,.08f):fill,
                    AppTheme.Blend(fill,Color.Black,primary?0.16f:0.025f),28f))
            using(var pen=new Pen(primary?AppTheme.Accent:edge)) {
                g.FillPath(brush,path);
                if(primary) {
                    var saved=g.Save();
                    g.SetClip(path,CombineMode.Intersect);
                    using(var shine=new SolidBrush(Color.FromArgb(22,255,255,255)))
                        g.FillPolygon(shine,new[]{new PointF(bounds.Right-14*scale,0),new PointF(bounds.Right,0),
                            new PointF(bounds.Right,bounds.Bottom),new PointF(bounds.Right-37*scale,bounds.Bottom)});
                    g.Restore(saved);
                }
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
            bool play=Text=="启动游戏",add=Text=="添加游戏",folder=Text=="选择文件…" || Text=="选择目录…";
            bool config=Text=="工具与外观",moon=Text=="浅色模式" || Text=="深色模式",video=Text=="封装成视频…";
            if ((setting || play || add || folder || config || moon || video || Text=="游戏资源库") && text.Width>width+30*scale) {
                float x=text.Left+(text.Width-width-21*scale)/2f,y=text.Top+text.Height/2f;
                var save=g.Save();
                g.TranslateTransform(x,y);
                g.ScaleTransform(scale,scale);
                using(var icon=new SolidBrush(ink)) {
                    if(setting) DrawSetting(g,Enabled?(AppTheme.Dark?Color.FromArgb(189,183,255):AppTheme.Accent):ink);
                    else if(moon) {
                        icon.Color=ink;
                        g.FillEllipse(icon,0,-6,12,12);
                        if(Text=="深色模式") {icon.Color=fill;g.FillEllipse(icon,4,-8,10,10);}
                    } else if(folder || video || config) {
                        using(var line=new Pen(ink,1.35f)) {
                            if(config) for(int i=0;i<3;i++) {
                                int v=i*5-5;
                                g.DrawLine(line,0,v,13,v);
                                g.FillEllipse(icon,i==1?7:2,v-2,4,4);
                            }
                            else if(video) {
                                g.DrawRectangle(line,0,-4,9,8);
                                g.DrawPolygon(line,new[]{new Point(9,0),new Point(14,-4),new Point(14,4)});
                            } else g.DrawPolygon(line,new[]{new Point(0,-5),new Point(5,-5),new Point(7,-3),new Point(13,-3),new Point(13,5),new Point(0,5)});
                        }
                    } else if(play) g.FillPolygon(icon,new[]{new Point(1,-6),new Point(11,0),new Point(1,6)});
                    else if(add) {g.FillRectangle(icon,0,-1,12,2);g.FillRectangle(icon,5,-6,2,12);}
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
