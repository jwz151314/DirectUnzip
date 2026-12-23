using System;
using System.IO;
using System.Linq;
using System.Drawing;
using System.Security.Cryptography;
using System.Text;
using System.Windows.Forms;
using System.Threading;
using System.Runtime.InteropServices;

namespace DirectUnzip
{
    internal sealed class PublicTransfers
    {
        internal const long MiB = 1024 * 1024;
        internal const long Reserve = 64 * MiB;
        internal const long Threshold = 8 * MiB;
        internal static readonly string Home = Path.Combine(Environment.GetFolderPath(
            Environment.SpecialFolder.LocalApplicationData), "DirectUnzipPublic");
        internal static readonly string Cache = Path.Combine(Home, "Resume");
        private static readonly string SettingsPath = Path.Combine(Home, "limits.txt");
        internal static PublicTransfers Current = Load();
        internal int GiB = 4, Depth = 3, VideoDepth = 64;
        internal bool Unlimited, Resume, ResumeConfigured; // New tasks default to direct video output.
        internal const int Fast = 0, Stable = 1, Smart = 2;
        internal int Mode = Fast;

        internal bool UseCheckpoint(string identity, string destination, long size, long total)
        {
            if (size < Threshold || Mode == Fast) return false;
            if (Mode == Stable || File.Exists(ResumeFile.Location(identity))) return true;
            if (size < 4096 * MiB) return false;
            string drive = Path.GetPathRoot(Cache);
            long output = string.Equals(drive, Path.GetPathRoot(destination), StringComparison.OrdinalIgnoreCase) ? total : 0;
            try { CheckSpace(drive, checked(output + size + (size / (512 * 1024) + 1) * 1024)); }
            catch (SpaceException) { return false; }
            catch (OverflowException) { return false; }
            return true;
        }
        internal long Budget { get { return Unlimited ? long.MaxValue : GiB * 1024L * MiB; } }

        private static PublicTransfers Load()
        {
            try
            {
                string[] parts = File.ReadAllLines(SettingsPath);
                int size, depth, video;
                if ((parts.Length == 5 || parts.Length == 6) && int.TryParse(parts[0], out size) && size >= 1 && size <= 1048576 &&
                    int.TryParse(parts[1], out depth) && depth >= 1 && depth <= 64 &&
                    int.TryParse(parts[2], out video) && video >= 1 && video <= 64)
                    return new PublicTransfers { GiB = size, Depth = depth, VideoDepth = video,
                        Unlimited = parts[3] == "1", Resume = parts[4] == "1", ResumeConfigured = true,
                        Mode = parts.Length == 6 ? (parts[5] == "1" ? Stable : parts[5] == "2" ? Smart : Fast) : Fast };
            }
            catch (IOException) { }
            catch (UnauthorizedAccessException) { }
            return new PublicTransfers();
        }

        internal void Save()
        {
            Directory.CreateDirectory(Home);
            File.WriteAllLines(SettingsPath, new[] { GiB.ToString(), Depth.ToString(), VideoDepth.ToString(),
                Unlimited ? "1" : "0", Resume ? "1" : "0", Mode.ToString() });
            ResumeConfigured = true;
            Current = this;
        }

        [DllImport("kernel32.dll", CharSet = CharSet.Unicode, SetLastError = true)]
        private static extern bool GetDiskFreeSpaceEx(string path, out ulong free, out ulong size, out ulong unused);

        internal static void CheckSpace(string directory, long needed)
        {
            ulong free, size, unused;
            if (!GetDiskFreeSpaceEx(directory.TrimEnd('\\') + "\\", out free, out size, out unused))
                throw new SpaceException("无法检测剩余空间，请选择本地可写目录。");
            if (needed < 0 || free < (ulong)needed + Reserve)
                throw new SpaceException("空间不足，需要 " + MainForm.FormatSize(needed) +
                    "，可用 " + MainForm.FormatSize((long)free) + "，另需保留 64 MiB。");
        }

        internal sealed class SpaceException : IOException
        {
            internal SpaceException(string message) : base(message) { }
        }

        private static string[] Parts()
        {
            if (!Directory.Exists(Cache)) return new string[0];
            return Directory.GetFiles(Cache).Where(path =>
                (path.EndsWith(".part") || path.EndsWith(".du2")) &&
                System.Text.RegularExpressions.Regex.IsMatch(Path.GetFileNameWithoutExtension(path), "^[A-Fa-f0-9]{64}$")).ToArray();
        }

        internal static long Prune()
        {
            long size = 0;
            try
            {
                foreach (string part in Parts())
                {
                    var file = new FileInfo(part);
                    if (file.LastWriteTimeUtc < DateTime.UtcNow.AddDays(-7)) file.Delete();
                    else size += file.Length;
                }
            }
            catch (IOException) { }
            catch (UnauthorizedAccessException) { }
            return size;
        }

        internal static void Clear()
        {
            if (!Directory.Exists(Cache)) return;
            foreach (string path in Parts())
                if (Path.GetFileNameWithoutExtension(path).Length == 64) File.Delete(path);
        }
    }

    internal sealed class TransferSettingsDialog : Form
    {
        private static NumericUpDown Number(int value, int max, int top)
        {
            var field = new NumericUpDown { BackColor=AppTheme.Field, ForeColor=AppTheme.Ink, BorderStyle=BorderStyle.FixedSingle, Minimum = 1, Maximum = max, Value = value, Left = 296, Top = top, Width = 112 };
            foreach (Control child in field.Controls)
            {
                if (child is TextBox) continue;
                child.Paint += delegate(object sender, PaintEventArgs e) {
                    var spin = (Control)sender;
                    using (var brush = new SolidBrush(AppTheme.Field))
                        e.Graphics.FillRectangle(brush, spin.ClientRectangle);
                    ThemeComboBox.DrawArrow(e.Graphics, spin.Width/2, spin.Height/4, -1);
                    ThemeComboBox.DrawArrow(e.Graphics, spin.Width/2, 3*spin.Height/4, 1);
                };
            }
            return field;
        }

        internal TransferSettingsDialog()
        {
            Text = "高级设置";
            StartPosition = FormStartPosition.CenterParent;
            FormBorderStyle = FormBorderStyle.FixedDialog;
            MaximizeBox = MinimizeBox = false;
            Font = new Font("Microsoft YaHei UI", 9.5f);
            AutoScaleMode = AutoScaleMode.Font;
            ClientSize = new Size(432, 434);
            BackColor = AppTheme.Surface;
            ForeColor = AppTheme.Ink;
            var current = PublicTransfers.Current;
            var size = Number(current.GiB, 1048576, 20);
            var depth = Number(current.Depth, 64, 98);
            var video = Number(current.VideoDepth, 64, 138);
            var unlimited = new ThemeCheckBox { Text = "解除内层容量限制，仍检查磁盘空间", Checked = current.Unlimited,
                AutoSize = true, Left = 22, Top = 58 };
            size.Enabled = !unlimited.Checked;
            unlimited.CheckedChanged += delegate { size.Enabled = !unlimited.Checked; };
            var mode = new ThemeComboBox { DropDownStyle = ComboBoxStyle.DropDownList, Left = 142, Top = 177,
                Width = 266, AccessibleName = "解压模式" };
            mode.Items.AddRange(new object[] { "极速模式", "稳定模式", "智能模式" });
            mode.SelectedIndex = current.Mode;
            var hint = new Label { Left = 22, Top = 212, Size = new Size(386, 42) };
            EventHandler explain = delegate {
                hint.Text = mode.SelectedIndex == PublicTransfers.Stable ? "单个文件从 8 MiB 起使用加密断点。中断后用原设置重试，额外占用空间和写入时间。"
                    : mode.SelectedIndex == PublicTransfers.Smart ? "优先续传已有断点。单个文件达到 4 GiB 且缓存空间充足时自动启用断点。"
                    : "直接写入，不创建断点。适合日常解压，中断后需重新开始。";
            };
            mode.SelectedIndexChanged += explain;
            explain(null, EventArgs.Empty);
            var resume = new ThemeCheckBox { Text = "视频封装断点续传（8 MiB 起，关闭更快）", Checked = current.Resume,
                AutoSize = true, Left = 22, Top = 254 };
            var save = new ActionButton { Text = "保存", Left = 310, Top = 380, Size = new Size(98, 36) };
            var clear = new ActionButton { Text = "清除断点", Left = 22, Top = 380, Size = new Size(118, 36) };
            AppTheme.StyleButton(save, primary: true);
            AppTheme.StyleButton(clear);
            Controls.AddRange(new Control[] {
                new Label { Text = "内层累计解压上限（GiB）", Left = 22, Top = 22, AutoSize = true }, size, unlimited,
                new Label { Text = "普通内层包深度（1–64）", Left = 22, Top = 100, AutoSize = true }, depth,
                new Label { Text = "同密码视频深度（1–64）", Left = 22, Top = 140, AutoSize = true }, video,
                new Label { Text = "解压模式", Left = 22, Top = 180, AutoSize = true }, mode, hint, resume,
                new Label { Text = "断点按用户加密，超过 7 天自动清理。始终预留 64 MiB。内层最多 64 个包、2 万项。",
                    Left = 22, Top = 286, Size = new Size(386, 49) },
                clear, save });
            var usage = new Label { Text = "断点占用 " + MainForm.FormatSize(PublicTransfers.Prune()), Left = 151, Top = 388, AutoSize = true };
            Controls.Add(usage);
            var about = new ActionButton { Text = "关于与开源许可", Left = 22, Top = 340, Size = new Size(160, 32) };
            AppTheme.StyleButton(about);
            about.Click += delegate {
                MessageBox.Show(this, "解读 "+typeof(MainForm).Assembly.GetName().Version.ToString(3)+"\r\n\r\n本项目原创代码采用 GPL-3.0-only。\r\n"
                    + "独立解压组件 7-Zip 26.06 © Igor Pavlov，含 LGPL、BSD 和 unRAR 相关条款。\r\n"
                    + "组件源码与许可见程序内嵌的 SourceAndLicenses.zip 和源码仓库 licenses 目录。\r\n"
                    + "文件和解压码在本机处理。请只打开可信来源的文件。", "关于与开源许可");
            };
            Controls.Add(about);
            AcceptButton = save;
            clear.Click += delegate {
                if (MessageBox.Show(this, "清除所有未完成的断点？之后需要从头开始。", Text, MessageBoxButtons.OKCancel) != DialogResult.OK) return;
                try { PublicTransfers.Clear(); clear.Text = "已清除"; usage.Text = "断点占用 0 B"; }
                catch (Exception ex) { MessageBox.Show(this, ex.Message); }
            };
            save.Click += delegate {
                try
                {
                    new PublicTransfers { GiB = (int)size.Value, Depth = (int)depth.Value, VideoDepth = (int)video.Value,
                        Unlimited = unlimited.Checked, Resume = resume.Checked, Mode = mode.SelectedIndex }.Save();
                    DialogResult = DialogResult.OK;
                }
                catch (Exception ex) { MessageBox.Show(this, ex.Message); }
            };
        }
    }
}
