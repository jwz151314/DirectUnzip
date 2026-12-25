using System;
using System.Drawing;
using System.Drawing.Drawing2D;
using System.Windows.Forms;

namespace DirectUnzip
{
    internal sealed class ThemeProgress : ProgressBar
    {
        private readonly Timer animation = new Timer { Interval = 40 };

        internal ThemeProgress()
        {
            SetStyle(ControlStyles.UserPaint | ControlStyles.OptimizedDoubleBuffer |
                ControlStyles.AllPaintingInWmPaint | ControlStyles.ResizeRedraw, true);
            animation.Tick += delegate { Invalidate(); };
        }

        public new int Value
        {
            get { return base.Value; }
            set { base.Value = value; Invalidate(); }
        }

        protected override void OnVisibleChanged(EventArgs e)
        {
            base.OnVisibleChanged(e);
            if (!Visible) animation.Stop();
        }

        protected override void OnPaint(PaintEventArgs e)
        {
            bool busy = Style == ProgressBarStyle.Marquee;
            animation.Enabled = busy && Visible;
            var g = e.Graphics;
            AppTheme.PaintUnder(this,g,InvokePaintBackground);
            if (Width < Height || Height < 2) return;
            g.SmoothingMode = SmoothingMode.AntiAlias;
            var track = new RectangleF(0, 0, Width-1, Height-1);
            using (var path = AppTheme.RoundRectangle(track, track.Height/2))
            using (var back = new SolidBrush(AppTheme.Border))
            using (var fill = new SolidBrush(AppTheme.Accent))
            {
                g.FillPath(back, path);
                float width = track.Width * (Value-Minimum) / Math.Max(1, Maximum-Minimum);
                float x = 0;
                if (busy)
                {
                    width = track.Width / 3;
                    x = (Environment.TickCount & int.MaxValue) % 1400 / 1400f * (track.Width + width) - width;
                }
                var state = g.Save();
                g.SetClip(path, CombineMode.Intersect);
                g.FillRectangle(fill, x, 0, width, Height);
                g.Restore(state);
            }
        }

        protected override void Dispose(bool disposing)
        {
            if (disposing) animation.Dispose();
            base.Dispose(disposing);
        }
    }
}
