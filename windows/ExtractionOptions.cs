using System;
using System.Collections.Generic;
using System.Diagnostics;
using System.IO;
using System.Threading;

namespace DirectUnzip
{
    internal sealed class ExtractionOptions
    {
        internal HashSet<string> Selection;
        internal bool ExpandNested;
        internal bool English, Compact;
        internal string Launcher;
        internal static ExtractionOptions ForUser(bool nested)
        {
            return new ExtractionOptions { ExpandNested = nested, English = GameSettings.Current.English, Compact = GameSettings.Current.Compact };
        }
        internal int Expanded, Skipped, DifferentCode;
        internal int RemainingArchives = 64;
        internal int RemainingEntries = 20000;
        internal long RemainingBytes = PublicTransfers.Current.Budget;
        internal int Depth = PublicTransfers.Current.Depth, VideoDepth = PublicTransfers.Current.VideoDepth;
        internal int Limited, LowSpace;

        internal void Select(ZipPackage archive)
        {
            if (Selection == null) return;
            archive.Items.RemoveAll(item => !Selection.Contains(item.Name));
            if (archive.Items.Count != Selection.Count || Selection.Count == 0)
                throw new InvalidDataException("所选文件已变化，请重新打开压缩包。");
            archive.TotalSize = 0;
            archive.Encrypted = false;
            foreach (ZipItem item in archive.Items)
            {
                archive.TotalSize = checked(archive.TotalSize + item.Size);
                archive.Encrypted |= item.Encrypted;
            }
        }

        internal static bool IsArchive(string path)
        {
            string extension = Path.GetExtension(path).ToLowerInvariant();
            return extension == ".zip" || extension == ".7z" || extension == ".rar" || extension == ".mp4";
        }

        internal bool HasRunnable;
        internal static bool Runnable(string name)
        {
            switch (Path.GetExtension(name).ToLowerInvariant())
            {
                case ".exe": case ".msi": case ".scr": case ".apk": case ".cmd": case ".bat":
                case ".ps1": case ".vbs": case ".js": case ".lnk": case ".com": case ".sh":
                    return true;
                default: return false;
            }
        }

        internal string Summary()
        {
            string warning = HasRunnable ? " 含可执行文件或安装包，请核对来源后再打开。" : "";
            if (Launcher != null) warning = " 可能的启动程序 " + Launcher + "。" + warning;
            if (!ExpandNested) return warning;
            return warning + " 内层已解压 " + Expanded + " 个，跳过 " + Skipped + " 个。"
                + (Limited == 0 ? "" : "达到内层上限 " + Limited + " 个。")
                + (LowSpace == 0 ? "" : "空间不足 " + LowSpace + " 个。")
                + (DifferentCode == 0 ? "" : "其中 " + DifferentCode + " 个解压码不同，已保留原包。");
        }
    }

    internal sealed class TransferProgress : IProgress<int>
    {
        private readonly Stopwatch clock = new Stopwatch();
        private readonly IProgress<Tuple<int, string>> updates;
        private long previous;
        private double speed;
        private bool writing;
        private int lastPercent;
        internal string Operation = "解压";
        internal PauseGate Gate;
        private int revision;

        internal static void Wait(IProgress<int> progress, CancellationToken token)
        {
            var meter = progress as TransferProgress;
            if (meter != null && meter.Gate != null) meter.Gate.Check(token);
        }

        internal TransferProgress(Action<int, string> update)
        {
            updates = new Progress<Tuple<int, string>>(value => update(value.Item1, value.Item2));
        }

        internal static string RetryHint
        {
            get
            {
                if (PublicTransfers.Current.Resume) return "大文件可用相同设置重试续传。";
                return "";
            }
        }

        public void Report(int percent)
        {
            updates.Report(Tuple.Create(percent, ""));
        }

        internal static void Resuming(IProgress<int> progress, long size)
        {
            var meter = progress as TransferProgress;
            if (meter == null) return;
            meter.clock.Reset();
            meter.updates.Report(Tuple.Create(0, "正在校验断点 " + MainForm.FormatSize(size)));
        }

        internal static void Bytes(IProgress<int> progress, long done, long total)
        {
            var meter = progress as TransferProgress;
            if (meter != null) meter.Update(false, done, total);
        }

        internal static void Writing(IProgress<int> progress, long done, long total)
        {
            var meter = progress as TransferProgress;
            if (meter != null) meter.Update(true, done, total);
        }

        private void Update(bool finalWrite, long done, long total)
        {
            if (total <= 0) return;
            if (Gate != null && Gate.Revision != revision)
            {
                revision = Gate.Revision;
                clock.Reset();
            }
            // Extraction counts archive bytes. Publication counts the current file only.
            bool start = !clock.IsRunning || writing != finalWrite || done < previous || done == 0;
            if (start)
            {
                writing = finalWrite;
                speed = 0;
                previous = done;
                clock.Restart();
            }
            double elapsed = clock.Elapsed.TotalSeconds;
            int percent = Math.Min(99, (int)(done * 100.0 / total));
            if (!start && done < total && elapsed < 0.25 && percent - lastPercent < 10) return;
            lastPercent = percent;
            if (elapsed >= 0.25 && done > previous)
            {
                double current = (done - previous) / elapsed;
                speed = speed == 0 ? current : speed * 0.7 + current * 0.3;
                previous = done;
                clock.Restart();
            }
            string text = (writing ? "最终写入" : Operation) + " " + percent + "%";
            if (done == total)
                text += writing ? "  正在保存文件…" : "  正在校验…";
            else if (speed > 0)
                text += "  " + MainForm.FormatSize((long)speed) + "/秒 · 约剩 " +
                    Math.Ceiling((total - done) / speed).ToString("N0") + " 秒";
            updates.Report(Tuple.Create(percent, text));
        }
    }
}
