using System;
using System.Drawing;
using System.Drawing.Drawing2D;
using System.Windows.Forms;

namespace DirectUnzip
{
    internal static class AppTheme
    {
        private static readonly Color[] LightPalette = {
            Color.FromArgb(239,240,250), Color.White, Color.FromArgb(246,247,255),
            Color.FromArgb(214,218,239), Color.FromArgb(35,38,73), Color.FromArgb(91,96,133),
            Color.FromArgb(84,75,194), Color.FromArgb(236,233,255), Color.FromArgb(173,49,72) };
        private static readonly Color[] DarkPalette = {
            Color.FromArgb(16,18,36), Color.FromArgb(30,33,57), Color.FromArgb(24,27,48),
            Color.FromArgb(57,61,90), Color.FromArgb(244,243,255), Color.FromArgb(184,189,218),
            Color.FromArgb(108,90,215), Color.FromArgb(49,46,89), Color.FromArgb(255,159,167) };
        internal static bool Dark = ReadTheme();
        static AppTheme()
        {
            string shade = GameTools.Get("Shade");
            if (shade=="青" || shade=="蓝" || shade=="紫" || shade=="秋")
            {
                LightPalette[6] = DarkPalette[6] = shade=="青" ? Color.FromArgb(12,108,94) : shade=="蓝" ? Color.FromArgb(36,87,171) :
                    shade=="紫" ? Color.FromArgb(107,65,163) : Color.FromArgb(164,67,28);
                LightPalette[7] = ControlPaint.LightLight(LightPalette[6]);
                DarkPalette[7] = ControlPaint.Dark(DarkPalette[6]);
                Mint = Color.WhiteSmoke;
            }
        }
        private static Color[] Palette { get { return Dark ? DarkPalette : LightPalette; } }
        internal static Color Canvas { get { return Palette[0]; } }
        internal static Color Surface { get { return Palette[1]; } }
        internal static Color Field { get { return Palette[2]; } }
        internal static Color Border { get { return Palette[3]; } }
        internal static Color Ink { get { return Palette[4]; } }
        internal static Color Muted { get { return Palette[5]; } }
        internal static Color Accent { get { return Palette[6]; } }
        internal static Color Tint { get { return Palette[7]; } }
        internal static Color Error { get { return Palette[8]; } }

        private static bool ReadTheme()
        {
            try
            {
                object saved = Microsoft.Win32.Registry.GetValue(@"HKEY_CURRENT_USER\Software\DirectUnzip", "Dark", null);
                if (saved != null) return Convert.ToInt32(saved) != 0;
                return true;
            }
            catch (Exception) { return true; }
        }

        internal static void Toggle(Control window)
        {
            ApplyMode(window, !Dark);
            try { Microsoft.Win32.Registry.SetValue(@"HKEY_CURRENT_USER\Software\DirectUnzip", "Dark", Dark ? 1 : 0); }
            catch (UnauthorizedAccessException) { }
            catch (System.Security.SecurityException) { }
            catch (System.IO.IOException) { }
        }

        internal static void ApplyMode(Control window, bool dark)
        {
            Color[] previous = Palette;
            Dark = dark;
            Recolor(window, previous);
            window.Invalidate(true);
        }

        private static void Recolor(Control control, Color[] previous)
        {
            int back = Array.IndexOf(previous, control.BackColor);
            int fore = Array.IndexOf(previous, control.ForeColor);
            if (back >= 0) control.BackColor = Palette[back];
            if (fore >= 0 && !(control is Label && control.ForeColor == Color.White) && !(control is CheckBox && control.ForeColor == Color.White)) control.ForeColor = Palette[fore];
            var button = control as Button;
            if (button != null)
            {
                bool primary = button.BackColor == Accent || button.BackColor == Field;
                StyleButton(button, primary, button.BackColor == Tint);
                if (primary) EnablePrimary(button, button.Enabled);
            }
            foreach (Control child in control.Controls) Recolor(child, previous);
        }

        private static readonly Color Navy = Color.FromArgb(26,29,65);
        private static readonly Color Mint = Color.FromArgb(224,219,255);
        private static readonly Bitmap Night = new Bitmap(typeof(AppTheme),"night.png");

        internal static TableLayoutPanel Grid(int columns, int rows)
        {
            return new TableLayoutPanel
            {
                ColumnCount = columns, RowCount = rows, Dock = DockStyle.Fill,
                Margin = new Padding(0), BackColor = Color.Transparent
            };
        }

        internal static Label Label(string text, bool heading = false)
        {
            var label = new Label
            {
                Text = text, Dock = DockStyle.Fill, Margin = new Padding(0), AutoEllipsis = true,
                TextAlign = ContentAlignment.MiddleLeft, ForeColor = Ink, BackColor = Color.Transparent
            };
            if (heading) {
                label.Font = new Font("Microsoft YaHei UI", 12, FontStyle.Bold);
                label.Padding = new Padding(15,0,0,0);
                label.Paint+=delegate(object sender,PaintEventArgs e) {
                    float unit=label.DeviceDpi/96f;
                    float x=6*unit,y=label.Height/2f;
                    var g=e.Graphics;
                    g.SmoothingMode=SmoothingMode.AntiAlias;
                    using(var brush=new SolidBrush(Dark ? Mint : Accent))
                        g.FillPolygon(brush,new[]{new PointF(x,y-7*unit),new PointF(x+5*unit,y),
                            new PointF(x,y+7*unit),new PointF(x-5*unit,y)});
                };
            }
            return label;
        }

        internal static Panel Card(Control contents, Padding padding)
        {
            var card = new RoundedPanel(false) { Dock = DockStyle.Fill, Margin = new Padding(0), Padding = padding };
            card.Controls.Add(contents);
            return card;
        }

        internal static Panel Banner(string title, string description, Control actions = null)
        {
            var grid = Grid(actions == null ? 2 : 3, 2);
            grid.ColumnStyles.Add(new ColumnStyle(SizeType.Absolute, 68));
            grid.ColumnStyles.Add(new ColumnStyle(SizeType.Percent, 100));
            grid.RowStyles.Add(new RowStyle(SizeType.Percent, 64));
            grid.RowStyles.Add(new RowStyle(SizeType.Percent, 36));
            var mark = new ArchiveMark { Dock = DockStyle.Fill, Margin = new Padding(0, 0, 14, 0) };
            grid.Controls.Add(mark, 0, 0);
            grid.SetRowSpan(mark, 2);
            var heading = Label(title);
            heading.Font = new Font("Microsoft YaHei UI", title.Length>3?18:23, FontStyle.Bold);
            heading.ForeColor = Color.White;
            grid.Controls.Add(heading, 1, 0);
            var detail = Label(description);
            detail.ForeColor = Color.FromArgb(255, 224, 173);
            detail.TextAlign = ContentAlignment.TopLeft;
            grid.Controls.Add(detail, 1, 1);
            if (actions != null)
            {
                grid.ColumnStyles.Add(new ColumnStyle(SizeType.Absolute, 320));
                grid.Controls.Add(actions, 2, 0);
                grid.SetRowSpan(actions, 2);
            }
            var banner = new RoundedPanel(true,actions!=null)
            {
                Dock = DockStyle.Fill, Margin = new Padding(0), Padding = new Padding(18, 10, 20, 9)
            };
            banner.Controls.Add(grid);
            return banner;
        }

        internal static void StyleList(ListView list)
        {
            list.BackColor = Field;
            list.ForeColor = Ink;
            list.OwnerDraw = true;
            list.DrawItem += delegate(object sender, DrawListViewItemEventArgs e) { e.DrawDefault = true; };
            list.DrawSubItem += delegate(object sender, DrawListViewSubItemEventArgs e) { e.DrawDefault = true; };
            list.DrawColumnHeader += delegate(object sender, DrawListViewColumnHeaderEventArgs e)
            {
                if (!Dark) { e.DrawDefault = true; return; }
                using (var brush = new SolidBrush(Border)) e.Graphics.FillRectangle(brush, e.Bounds);
                var bounds = Rectangle.Inflate(e.Bounds, -5, 0);
                TextRenderer.DrawText(e.Graphics, e.Header.Text, list.Font, bounds, Ink,
                    TextFormatFlags.VerticalCenter | TextFormatFlags.EndEllipsis |
                    (e.Header.TextAlign == HorizontalAlignment.Right ? TextFormatFlags.Right : TextFormatFlags.Left));
            };
        }

        private static void PaintDisabled(object sender, PaintEventArgs e)
        {
            var button = (Button)sender;
            if (button.Enabled || !Dark) return;
            var bounds = Rectangle.Inflate(button.ClientRectangle, -1, -1);
            using (var brush = new SolidBrush(Field)) e.Graphics.FillRectangle(brush, bounds);
            TextRenderer.DrawText(e.Graphics, button.Text, button.Font, bounds, Muted,
                TextFormatFlags.HorizontalCenter | TextFormatFlags.VerticalCenter | TextFormatFlags.EndEllipsis);
        }

        internal static void StyleButton(Button button, bool primary = false, bool tinted = false)
        {
            if (!(button is ActionButton)) {
                button.Paint -= PaintDisabled;
                button.Paint += PaintDisabled;
            }
            button.FlatStyle = FlatStyle.Flat;
            button.FlatAppearance.BorderSize = primary || tinted ? 0 : 1;
            button.FlatAppearance.BorderColor = Border;
            button.FlatAppearance.MouseOverBackColor = primary ? Blend(Accent,Color.White,.12f) : Tint;
            button.FlatAppearance.MouseDownBackColor = primary ? Blend(Accent,Color.Black,.22f) : Border;
            button.BackColor = primary ? Accent : tinted ? Tint : Surface;
            button.ForeColor = primary ? Color.White : tinted ? (Dark ? Mint : Accent) : Ink;
            button.UseVisualStyleBackColor = false;
        }

        internal static void EnablePrimary(Button button, bool enabled)
        {
            button.Enabled = enabled;
            button.BackColor = enabled ? Accent : Field;
            button.ForeColor = enabled ? Color.White : Muted;
        }

        internal static void StyleField(TextBox field)
        {
            field.BackColor = Field;
            field.ForeColor = Ink;
            field.BorderStyle = BorderStyle.FixedSingle;
        }

        internal static Color Blend(Color a,Color b,float ratio)
        {
            return Color.FromArgb((int)(a.R+(b.R-a.R)*ratio),(int)(a.G+(b.G-a.G)*ratio),(int)(a.B+(b.B-a.B)*ratio));
        }

        internal static GraphicsPath RoundRectangle(RectangleF bounds, float radius)
        {
            var path = new GraphicsPath();
            float size = radius * 2;
            path.AddArc(bounds.Left, bounds.Top, size, size, 180, 90);
            path.AddArc(bounds.Right - size, bounds.Top, size, size, 270, 90);
            path.AddArc(bounds.Right - size, bounds.Bottom - size, size, size, 0, 90);
            path.AddArc(bounds.Left, bounds.Bottom - size, size, size, 90, 90);
            path.CloseFigure();
            return path;
        }

        // Opaque controls have to replace every pixel, including the corners exposed
        // while pressing. Transparent layout grids do not own a backing colour.
        internal static void PaintUnder(Control child,Graphics g)
        {
            int x=child.Left,y=child.Top;
            for(Control parent=child.Parent;parent!=null;parent=parent.Parent) {
                var panel=parent as RoundedPanel;
                if(panel!=null) {
                    using(var brush=new SolidBrush(panel.IsBanner?Navy:Surface))
                        g.FillRectangle(brush,child.ClientRectangle);
                    if(panel.IsBanner) {
                        var saved=g.Save();
                        g.TranslateTransform(-x,-y);
                        panel.DrawSky(g);
                        g.Restore(saved);
                    }
                    return;
                }
                if(parent.BackColor.A==255) {
                    using(var brush=new SolidBrush(parent.BackColor)) g.FillRectangle(brush,child.ClientRectangle);
                    return;
                }
                x+=parent.Left;
                y+=parent.Top;
            }
            using(var brush=new SolidBrush(Surface)) g.FillRectangle(brush,child.ClientRectangle);
        }

        static Image bannerArt=GameTools.Picture(GameTools.Get("BannerScene"),1920);
        internal static void ReloadBanner() { var old=bannerArt; bannerArt=GameTools.Picture(GameTools.Get("BannerScene"),1920); if(old!=null) old.Dispose(); }
        private sealed class RoundedPanel : Panel
        {
            private readonly bool gradient,hasActions;

            internal RoundedPanel(bool gradient,bool hasActions=false)
            {
                this.gradient = gradient;
                this.hasActions=hasActions;
                BackColor = Color.Transparent;
                SetStyle(ControlStyles.ResizeRedraw | ControlStyles.OptimizedDoubleBuffer, true);
            }

            internal bool IsBanner {get {return gradient;}}
            internal void DrawSky(Graphics g)
            {
                g.InterpolationMode=InterpolationMode.HighQualityBicubic;
                if(bannerArt!=null) {
                    float scale=Math.Max(Width/(float)bannerArt.Width,Height/(float)bannerArt.Height);
                    float w=bannerArt.Width*scale, h=bannerArt.Height*scale;
                    g.DrawImage(bannerArt,(Width-w)/2,(Height-h)/2,w,h);
                    using(var shade=new SolidBrush(Color.FromArgb(110,0,0,0))) g.FillRectangle(shade,ClientRectangle);
                    return;
                }
                float centre=Width*(hasActions ? .446f : .78f);
                float width=Height*Night.Width/(float)Night.Height;
                g.DrawImage(Night,centre-width/2,0,width,Height);
            }
            protected override void OnPaintBackground(PaintEventArgs e)
            {
                base.OnPaintBackground(e);
                if (Width < 2 || Height < 2) return;
                e.Graphics.SmoothingMode = SmoothingMode.AntiAlias;
                float radius = Math.Min(14 * DeviceDpi / 96f, Math.Min(Width - 1, Height - 1) / 2f);
                using (var shape = RoundRectangle(new RectangleF(0.5f, 0.5f, Width - 1, Height - 1), radius))
                using (var fill = new SolidBrush(gradient ? Navy : Surface))
                {
                    e.Graphics.FillPath(fill, shape);
                    if (gradient) {
                        var saved=e.Graphics.Save();
                        e.Graphics.SetClip(shape,CombineMode.Intersect);
                        DrawSky(e.Graphics);
                        e.Graphics.Restore(saved);
                    }
                    using(var border=new Pen(gradient?Color.FromArgb(48,255,255,255):Border))
                        e.Graphics.DrawPath(border,shape);
                }
            }
        }

        private sealed class ArchiveMark : Control
        {
            private static readonly Bitmap Artwork = new Bitmap(typeof(AppTheme), "jiedu.png");

            internal ArchiveMark()
            {
                SetStyle(ControlStyles.SupportsTransparentBackColor | ControlStyles.OptimizedDoubleBuffer, true);
                BackColor = Color.Transparent;
                TabStop = false;
            }

            protected override void OnPaint(PaintEventArgs e)
            {
                base.OnPaint(e);
                float size = Math.Min(Width - 1, Height - 1);
                if (size <= 0) return;
                e.Graphics.InterpolationMode = InterpolationMode.HighQualityBicubic;
                e.Graphics.PixelOffsetMode = PixelOffsetMode.Half;
                e.Graphics.DrawImage(Artwork, (Width - size) / 2, (Height - size) / 2, size, size);
            }
        }
    }
}
