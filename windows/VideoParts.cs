using System;
using System.IO;
using System.Collections.Generic;
using System.Threading;

namespace DirectUnzip
{
    internal static class VideoParts
    {
        // Keep the verified MP4. Only files created by this operation are rolled back.
        private static void Copy(Stream src, Stream dst, long bytes, byte[] buffer, CancellationToken token)
        {
            while (bytes > 0)
            {
                token.ThrowIfCancellationRequested();
                int n = src.Read(buffer, 0, (int)Math.Min(buffer.Length, bytes));
                if (n == 0) throw new EndOfStreamException();
                dst.Write(buffer, 0, n);
                bytes -= n;
            }
        }

        internal static int Split(string path, long limit, CancellationToken token)
        {
            if (limit <= 0) throw new ArgumentOutOfRangeException("limit");
            var created = new List<string>();
            try
            {
                using (var input = File.OpenRead(path))
                {
                    if (input.Length <= limit) return 0;
                    PublicTransfers.CheckSpace(Path.GetDirectoryName(path), input.Length);
                    string prefix = Path.ChangeExtension(path, null) + "." + Guid.NewGuid().ToString("N").Substring(0, 8) + ".mp4.";
                    byte[] buffer = new byte[524288];
                    while (input.Position < input.Length)
                    {
                        string part = prefix + (created.Count + 1).ToString("D3");
                        using (var output = new FileStream(part, FileMode.CreateNew, FileAccess.Write))
                        {
                            created.Add(part);
                            Copy(input, output, Math.Min(limit, input.Length - input.Position), buffer, token);
                        }
                    }
                }
                return created.Count;
            }
            catch
            {
                foreach (string part in created) try { File.Delete(part); } catch (IOException) { }
                throw;
            }
        }

        internal static string Join(string part, string target, CancellationToken token)
        {
            var set = VolumeSet.Find(part, null, token);
            if (set.Format != "Split" || !set.Lead.EndsWith(".mp4.001", StringComparison.OrdinalIgnoreCase))
                throw new IOException("请选择同一目录里的 MP4 分卷，例如 .mp4.001。");
            PublicTransfers.CheckSpace(Path.GetDirectoryName(target), set.Bytes);
            bool created = false;
            try
            {
                byte[] buffer = new byte[524288];
                using (var output = new FileStream(target, FileMode.CreateNew, FileAccess.Write))
                {
                    created = true;
                    foreach (string file in set.Files)
                        using (var input = File.OpenRead(file)) Copy(input, output, input.Length, buffer, token);
                }
                using (var input = File.OpenRead(target))
                    if (!ArchiveReader.ReadDirectory(input,token).IsMp4) throw new IOException("缺卷或不是封装视频。");
                return target;
            }
            catch { if (created) File.Delete(target); throw; }
        }
    }
}
