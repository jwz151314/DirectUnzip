using System;
using System.Drawing;
using System.Drawing.Drawing2D;
using System.Windows.Forms;

namespace DirectUnzip
{
    internal static class AppTheme
    {
        private static readonly Color[] LightPalette = { Color.FromArgb(234, 241, 247),
            Color.White,
            Color.FromArgb(246, 249, 252),
            Color.FromArgb(215, 227, 236),
            Color.FromArgb(22, 39, 58),
            Color.FromArgb(75, 96, 116),
            Color.FromArgb(12, 108, 94),
            Color.FromArgb(230, 246, 241),
            Color.FromArgb(158, 44, 44) };
        private static readonly Color[] DarkPalette = { Color.FromArgb(19, 28, 39),
            Color.FromArgb(28, 41, 55),
            Color.FromArgb(34, 50, 66),
            Color.FromArgb(66, 88, 107),
            Color.FromArgb(232, 240, 248),
            Color.FromArgb(180, 200, 217),
            Color.FromArgb(22, 116, 104),
            Color.FromArgb(35, 72, 75),
            Color.FromArgb(255, 155, 146) };
        internal static bool Dark = ReadTheme();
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
                object system = Microsoft.Win32.Registry.GetValue(
                    @"HKEY_CURRENT_USER\Software\Microsoft\Windows\CurrentVersion\Themes\Personalize", "AppsUseLightTheme", 1);
                return system != null && Convert.ToInt32(system) == 0;
            }
            catch (Exception) { return false; }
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
            if (fore >= 0 && !(control is Label && control.ForeColor == Color.White)) control.ForeColor = Palette[fore];
            var button = control as Button;
            if (button != null)
            {
                bool primary = button.BackColor == Accent || button.BackColor == Field;
                StyleButton(button, primary, button.BackColor == Tint);
                if (primary) EnablePrimary(button, button.Enabled);
            }
            foreach (Control child in control.Controls) Recolor(child, previous);
        }

        private static readonly Color Navy = Color.FromArgb(15, 32, 52);
        private static readonly Color TealNavy = Color.FromArgb(24, 61, 76);
        private static readonly Color Mint = Color.FromArgb(160, 239, 210);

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
            if (heading) label.Font = new Font("Microsoft YaHei UI", 13, FontStyle.Bold);
            return label;
        }

        internal static Panel Card(Control contents, Padding padding)
        {
            var card = new RoundedPanel(false) { Dock = DockStyle.Fill, Margin = new Padding(0), Padding = padding };
            card.Controls.Add(contents);
            return card;
        }

        internal static Panel Banner(string title, string description, string edition)
        {
            var grid = Grid(3, 2);
            grid.ColumnStyles.Add(new ColumnStyle(SizeType.Absolute, 68));
            grid.ColumnStyles.Add(new ColumnStyle(SizeType.Percent, 100));
            grid.ColumnStyles.Add(new ColumnStyle(SizeType.AutoSize));
            grid.RowStyles.Add(new RowStyle(SizeType.Percent, 64));
            grid.RowStyles.Add(new RowStyle(SizeType.Percent, 36));
            var mark = new ArchiveMark { Dock = DockStyle.Fill, Margin = new Padding(0, 0, 14, 0) };
            grid.Controls.Add(mark, 0, 0);
            grid.SetRowSpan(mark, 2);
            var heading = Label(title);
            heading.Font = new Font("Microsoft YaHei UI", 24, FontStyle.Bold);
            heading.ForeColor = Color.White;
            grid.Controls.Add(heading, 1, 0);
            var detail = Label(description);
            detail.ForeColor = Color.FromArgb(192, 219, 227);
            detail.TextAlign = ContentAlignment.TopLeft;
            grid.Controls.Add(detail, 1, 1);
            if (!string.IsNullOrEmpty(edition))
            {
                var badge = Label(edition);
                badge.Dock = DockStyle.None;
                badge.Anchor = AnchorStyles.Right;
                badge.AutoSize = true;
                badge.Padding = new Padding(11, 7, 11, 7);
                badge.ForeColor = Mint;
                badge.BackColor = Color.FromArgb(40, 75, 86);
                grid.Controls.Add(badge, 2, 0);
                grid.SetRowSpan(badge, 2);
            }
            var banner = new RoundedPanel(true)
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
            button.Paint -= PaintDisabled;
            button.Paint += PaintDisabled;
            button.FlatStyle = FlatStyle.Flat;
            button.FlatAppearance.BorderSize = primary || tinted ? 0 : 1;
            button.FlatAppearance.BorderColor = Border;
            button.FlatAppearance.MouseOverBackColor = primary ? Color.FromArgb(8, 89, 79) : Tint;
            button.FlatAppearance.MouseDownBackColor = primary ? Color.FromArgb(7, 76, 69) : Border;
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

        private static GraphicsPath RoundRectangle(RectangleF bounds, float radius)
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

        private sealed class RoundedPanel : Panel
        {
            private readonly bool gradient;

            internal RoundedPanel(bool gradient)
            {
                this.gradient = gradient;
                BackColor = Color.Transparent;
                SetStyle(ControlStyles.ResizeRedraw | ControlStyles.OptimizedDoubleBuffer, true);
            }

            protected override void OnPaintBackground(PaintEventArgs e)
            {
                base.OnPaintBackground(e);
                if (Width < 2 || Height < 2) return;
                e.Graphics.SmoothingMode = SmoothingMode.AntiAlias;
                float radius = Math.Min(14 * DeviceDpi / 96f, Math.Min(Width - 1, Height - 1) / 2f);
                using (var shape = RoundRectangle(new RectangleF(0.5f, 0.5f, Width - 1, Height - 1), radius))
                using (Brush fill = gradient
                    ? (Brush)new LinearGradientBrush(ClientRectangle, Navy, TealNavy, 12f)
                    : new SolidBrush(Surface))
                {
                    e.Graphics.FillPath(fill, shape);
                    if (!gradient)
                        using (var border = new Pen(Border)) e.Graphics.DrawPath(border, shape);
                }
            }
        }

        private sealed class ArchiveMark : Control
        {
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
                var graphics = e.Graphics;
                graphics.SmoothingMode = SmoothingMode.AntiAlias;
                graphics.TranslateTransform((Width - size) / 2, (Height - size) / 2);
                graphics.ScaleTransform(size / 52, size / 52);
                using (var shape = RoundRectangle(new RectangleF(0.5f, 0.5f, 51, 51), 12))
                using (var fill = new SolidBrush(Color.FromArgb(38, 78, 88)))
                using (var line = new Pen(Mint, 2f) { StartCap = LineCap.Round, EndCap = LineCap.Round, LineJoin = LineJoin.Round })
                {
                    graphics.FillPath(fill, shape);
                    using (var stack = RoundRectangle(new RectangleF(12, 12, 28, 8), 2))
                        graphics.DrawPath(line, stack);
                    graphics.DrawLines(line, new[] { new PointF(14, 23), new PointF(14, 38), new PointF(38, 38), new PointF(38, 23) });
                    graphics.DrawLine(line, 26, 23, 26, 33);
                    graphics.DrawLines(line, new[] { new PointF(22, 29), new PointF(26, 33), new PointF(30, 29) });
                }
            }
        }
    }
}
