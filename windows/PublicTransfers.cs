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
        internal bool Unlimited, Resume = true;
        internal long Budget { get { return Unlimited ? long.MaxValue : GiB * 1024L * MiB; } }

        private static PublicTransfers Load()
        {
            try
            {
                string[] parts = File.ReadAllLines(SettingsPath);
                int size, depth, video;
                if (parts.Length == 5 && int.TryParse(parts[0], out size) && size >= 1 && size <= 1048576 &&
                    int.TryParse(parts[1], out depth) && depth >= 1 && depth <= 64 &&
                    int.TryParse(parts[2], out video) && video >= 1 && video <= 64)
                    return new PublicTransfers { GiB = size, Depth = depth, VideoDepth = video,
                        Unlimited = parts[3] == "1", Resume = parts[4] == "1" };
            }
            catch (IOException) { }
            catch (UnauthorizedAccessException) { }
            return new PublicTransfers();
        }

        internal void Save()
        {
            Directory.CreateDirectory(Home);
            File.WriteAllLines(SettingsPath, new[] { GiB.ToString(), Depth.ToString(), VideoDepth.ToString(),
                Unlimited ? "1" : "0", Resume ? "1" : "0" });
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
            return new NumericUpDown { Minimum = 1, Maximum = max, Value = value, Left = 296, Top = top, Width = 112 };
        }

        internal TransferSettingsDialog()
        {
            Text = "高级设置";
            StartPosition = FormStartPosition.CenterParent;
            FormBorderStyle = FormBorderStyle.FixedDialog;
            MaximizeBox = MinimizeBox = false;
            Font = new Font("Microsoft YaHei UI", 9.5f);
            AutoScaleMode = AutoScaleMode.Font;
            ClientSize = new Size(432, 372);
            BackColor = AppTheme.Field;
            var current = PublicTransfers.Current;
            var size = Number(current.GiB, 1048576, 20);
            var depth = Number(current.Depth, 64, 98);
            var video = Number(current.VideoDepth, 64, 138);
            var unlimited = new CheckBox { Text = "解除内层容量限制，仍检查磁盘空间", Checked = current.Unlimited,
                AutoSize = true, Left = 22, Top = 58 };
            size.Enabled = !unlimited.Checked;
            unlimited.CheckedChanged += delegate { size.Enabled = !unlimited.Checked; };
            var resume = new CheckBox { Text = "大文件断点续传（8 MiB 起）", Checked = current.Resume,
                AutoSize = true, Left = 22, Top = 184 };
            var save = new Button { Text = "保存", Left = 310, Top = 316, Size = new Size(98, 36) };
            var clear = new Button { Text = "清除断点", Left = 22, Top = 316, Size = new Size(118, 36) };
            AppTheme.StyleButton(save, primary: true);
            AppTheme.StyleButton(clear);
            Controls.AddRange(new Control[] {
                new Label { Text = "内层累计解压上限（GiB）", Left = 22, Top = 22, AutoSize = true }, size, unlimited,
                new Label { Text = "普通内层包深度（1–64）", Left = 22, Top = 100, AutoSize = true }, depth,
                new Label { Text = "同密码视频深度（1–64）", Left = 22, Top = 140, AutoSize = true }, video,
                resume, new Label { Text = "中断后用相同来源、目标和密码重试，校验后续写。断点按用户加密，超过 7 天自动清理。"
                    + "\r\n始终预留 64 MiB。内层最多 64 个包、2 万项。", Left = 24, Top = 218, Size = new Size(382, 60) },
                clear, save });
            var usage = new Label { Text = "断点占用 " + MainForm.FormatSize(PublicTransfers.Prune()), Left = 151, Top = 324, AutoSize = true };
            Controls.Add(usage);
            var about = new Button { Text = "关于与开源许可", Left = 22, Top = 278, Size = new Size(160, 32) };
            AppTheme.StyleButton(about);
            about.Click += delegate {
                MessageBox.Show(this, "直读解压 1.15.0 · 离线公用版\r\n\r\n本项目原创代码采用 GPL-3.0-only。\r\n"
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
                        Unlimited = unlimited.Checked, Resume = resume.Checked }.Save();
                    DialogResult = DialogResult.OK;
                }
                catch (Exception ex) { MessageBox.Show(this, ex.Message); }
            };
        }
    }
}
