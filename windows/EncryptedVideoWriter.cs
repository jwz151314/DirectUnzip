using System;
using System.Collections.Generic;
using System.Diagnostics;
using System.IO;
using System.Security.Cryptography;
using System.Text;
using System.Threading;

namespace DirectUnzip
{
    internal static class EncryptedVideoWriter
    {
        private const int KeyBytes = 32;
        private const int AuthenticationBytes = 10;
        private const int SaltBytes = KeyBytes / 2;
        private const int AesExtraBytes = 11;
        private const int LocalHeaderBytes = 30;
        private const int CentralHeaderBytes = 46;
        private const int EndRecordBytes = 56 + 20 + 22;
        private const ushort VersionNeeded = 45;
        private const ushort Utf8EncryptedFlags = 0x0801;
        private const ushort WinZipAesMethod = 99;

        private sealed class SourceEntry
        {
            internal readonly byte[] Name;
            internal readonly string Source;
            internal readonly long Size;
            internal readonly uint Time;
            internal long Offset;

            internal SourceEntry(string name, string source, long size, DateTime time)
            {
                Name = new UTF8Encoding(false, true).GetBytes(name);
                if (Name.Length == 0 || Name.Length > ushort.MaxValue)
                    throw new InvalidDataException("封装路径过长或为空：" + name);
                Source = source;
                Size = size;
                Time = ToDosTime(time);
            }

            internal bool Directory { get { return Source == null; } }
            internal long PackedSize { get { return Directory ? 0 : checked(Size + SaltBytes + 2 + AuthenticationBytes); } }
            internal int ExtraLength(bool central) { return (central ? 28 : 20) + (Directory ? 0 : AesExtraBytes); }
        }

        internal static long Estimate(string[] paths, string cover, bool separate, CancellationToken token)
        {
            long size = 0;
            using (var stream = File.OpenRead(cover))
            {
                long prefix = VideoCover.Inspect(stream, token).Length;
                foreach (string path in paths)
                {
                    foreach (var e in GetEntries(path, Directory.Exists(path), token))
                        size = checked(size + LocalHeaderBytes + CentralHeaderBytes + 2 * e.Name.Length +
                            e.ExtraLength(false) + e.ExtraLength(true) + e.PackedSize);
                }
                return checked(size + (prefix + EndRecordBytes + 32) * (separate ? paths.Length : 1));
            }
        }

        internal static void Create(string sourcePath, string coverPath, string outputPath, string password,
            IProgress<int> progress, CancellationToken token)
        {
            CreateMany(new[] { sourcePath }, coverPath, outputPath, password, progress, token);
        }

        internal static void CreateMany(string[] sources, string coverPath, string outputPath, string password,
            IProgress<int> progress, CancellationToken token)
        {
            if (sources.Length == 0) throw new InvalidDataException("请选择封装来源。");
            if (string.IsNullOrEmpty(password))
                throw new InvalidDataException("请设置解压码。");
            outputPath = Path.GetFullPath(outputPath);
            if (!string.Equals(Path.GetExtension(outputPath), ".mp4", StringComparison.OrdinalIgnoreCase))
                throw new InvalidDataException("输出文件的扩展名应为 .mp4。");
            if (File.Exists(outputPath) || Directory.Exists(outputPath))
                throw new IOException("输出路径已存在。请使用一个新文件名。");

            var entries = new List<SourceEntry>();
            var roots = new HashSet<string>(StringComparer.OrdinalIgnoreCase);
            foreach (string path in sources)
            {
                string name = Path.GetFileName(path.TrimEnd(Path.DirectorySeparatorChar));
                if (!roots.Add(name)) throw new IOException("封装来源重名，请改名或分别生成视频：" + name);
                entries.AddRange(GetEntries(path, Directory.Exists(path), token));
            }
            long directoryOffset = 0, directorySize = 0, totalSize = 0;
            foreach (SourceEntry entry in entries)
            {
                entry.Offset = directoryOffset;
                directoryOffset = checked(directoryOffset + LocalHeaderBytes + entry.Name.Length + entry.ExtraLength(false) + entry.PackedSize);
                directorySize = checked(directorySize + CentralHeaderBytes + entry.Name.Length + entry.ExtraLength(true));
                totalSize = checked(totalSize + entry.Size);
            }
            long zipSize = checked(directoryOffset + directorySize + EndRecordBytes);
            string staging = Path.Combine(Path.GetDirectoryName(outputPath), ".direct-unzip-video-" + Guid.NewGuid().ToString("N") + ".tmp");
            bool ownsStaging = false;
            bool resumable = false;
            long size = 0;
            try
            {
                using (var video = File.OpenRead(coverPath))
                {
                    VideoCover cover = VideoCover.Inspect(video, token);
                    long workSize = checked(cover.Length + totalSize);
                    var timer = Stopwatch.StartNew();
                    long complete = 0;
                    Action<int> onBytes = count =>
                    {
                        complete += count;
                        TransferProgress.Bytes(progress, complete, workSize);
                        if (progress is TransferProgress) return;
                        if (timer.ElapsedMilliseconds < 120) return;
                        progress.Report(Math.Min(99, (int)(complete / (double)workSize * 100)));
                        timer.Restart();
                    };

                    token.ThrowIfCancellationRequested();
                    Stream sink;
                    size = checked(cover.Length + zipSize + (zipSize > uint.MaxValue - 24 ? 32 : 24));
                    string identity = "pack\n" + outputPath + "\n" + coverPath + "\n" + string.Join("\n", sources);
                    resumable = ResumeFile.Enabled(size, identity);
                    PublicTransfers.CheckSpace(Path.GetDirectoryName(outputPath), size);
                    if (resumable)
                    {
                        sink = ResumeFile.Open(identity, size, progress);
                        staging = ((ResumeFile)sink).Name;
                    }
                    else
                        sink = new FileStream(staging, FileMode.CreateNew, FileAccess.Write, FileShare.None, 128 * 1024);
                    using (var output = sink)
                    using (var writer = new BinaryWriter(output, Encoding.UTF8, true))
                    {
                        ownsStaging = true;
                        cover.CopyTo(video, output, onBytes, token);
                        VideoCover.WritePayloadHeader(output, zipSize);
                        long zipStart = output.Position;
                        var buffer = new byte[WinZipCounter.BufferSize];
                        WriteSources(writer,entries,password,buffer,onBytes,token);
                        foreach (SourceEntry entry in entries)
                        {
                            token.ThrowIfCancellationRequested();
                            WriteEntryHeader(writer, entry, true);
                        }
                        WriteEndRecords(writer, entries.Count, directoryOffset, directorySize);
                        if (output.Position - zipStart != zipSize)
                            throw new InvalidDataException("生成的压缩包长度与记录不符。");
                        writer.Flush();
                        output.Flush();
                    }
                }
                token.ThrowIfCancellationRequested();
                if (resumable) ResumeFile.Publish(staging, outputPath, size, token, progress);
                else
                    File.Move(staging, outputPath);
                ownsStaging = false;
                progress.Report(100);
            }
            finally
            {
                if (resumable) ownsStaging = false;
                if (ownsStaging)
                {
                    try { File.Delete(staging); }
                    catch (IOException) { }
                    catch (UnauthorizedAccessException) { }
                }
            }
        }

        private static List<SourceEntry> GetEntries(string path, bool folder, CancellationToken token)
        {
            token.ThrowIfCancellationRequested();
            var entries = new List<SourceEntry>();
            if (!folder)
            {
                var file = new FileInfo(path);
                entries.Add(new SourceEntry(file.Name, file.FullName, file.Length, file.LastWriteTime));
                return entries;
            }

            var root = new DirectoryInfo(path);
            string rootPath = root.FullName.TrimEnd(Path.DirectorySeparatorChar, Path.AltDirectorySeparatorChar)
                + Path.DirectorySeparatorChar;
            string prefix = (root.Parent == null ? "文件夹" : root.Name) + "/";
            var pending = new Stack<FileSystemInfo>();
            var names = new HashSet<string>(StringComparer.OrdinalIgnoreCase);
            bool hasFile = false;
            pending.Push(root);
            while (pending.Count != 0)
            {
                token.ThrowIfCancellationRequested();
                FileSystemInfo item = pending.Pop();
                if ((item.Attributes & FileAttributes.ReparsePoint) != 0)
                    throw new IOException("文件夹内的链接无法封装：" + item.FullName);
                string name = item == root ? prefix : prefix + item.FullName.Substring(rootPath.Length).Replace('\\', '/');
                if (!names.Add(name.TrimEnd('/')))
                    throw new IOException("文件夹内有无法区分的重名路径：" + name);
                var directory = item as DirectoryInfo;
                if (directory != null)
                {
                    entries.Add(new SourceEntry(name.TrimEnd('/') + "/", null, 0, directory.LastWriteTime));
                    foreach (FileSystemInfo child in directory.EnumerateFileSystemInfos())
                    {
                        token.ThrowIfCancellationRequested();
                        pending.Push(child);
                    }
                }
                else
                {
                    var file = (FileInfo)item;
                    entries.Add(new SourceEntry(name, file.FullName, file.Length, file.LastWriteTime));
                    hasFile = true;
                }
            }
            if (!hasFile) throw new InvalidDataException("文件夹内没有可加密的文件。");
            return entries;
        }

        private static void WriteEntryHeader(BinaryWriter writer, SourceEntry entry, bool central)
        {
            writer.Write(central ? 0x02014b50U : 0x04034b50U);
            if (central) writer.Write(VersionNeeded);
            writer.Write(VersionNeeded);
            writer.Write(entry.Directory ? (ushort)0x0800 : Utf8EncryptedFlags);
            writer.Write(entry.Directory ? (ushort)0 : WinZipAesMethod);
            writer.Write(entry.Time);
            writer.Write(0U); // AE-2 uses the authentication code for integrity.
            writer.Write(uint.MaxValue);
            writer.Write(uint.MaxValue);
            writer.Write((ushort)entry.Name.Length);
            writer.Write((ushort)entry.ExtraLength(central));
            if (central)
            {
                writer.Write((ushort)0); // Comment length.
                writer.Write((ushort)0); // Disk number.
                writer.Write((ushort)0); // Internal attributes.
                writer.Write(entry.Directory ? 0x10U : 0x20U);
                writer.Write(uint.MaxValue);
            }
            writer.Write(entry.Name);
            writer.Write((ushort)1);
            writer.Write(central ? (ushort)24 : (ushort)16);
            writer.Write((ulong)entry.Size);
            writer.Write((ulong)entry.PackedSize);
            if (central) writer.Write((ulong)entry.Offset);
            if (entry.Directory) return;
            writer.Write((ushort)0x9901);
            writer.Write((ushort)7);
            writer.Write((ushort)2);
            writer.Write((byte)'A');
            writer.Write((byte)'E');
            writer.Write((byte)3); // AES-256.
            writer.Write((ushort)0); // Store the input file as-is.
        }

        private static void WriteSource(BinaryWriter writer, SourceEntry entry, string password,
            byte[] buffer, Action<int> onBytes, CancellationToken token)
        {
            token.ThrowIfCancellationRequested();
            WriteEntryHeader(writer, entry, false);
            if (entry.Directory) return;
            if ((File.GetAttributes(entry.Source) & FileAttributes.ReparsePoint) != 0)
                throw new IOException("文件夹内的链接无法封装：" + entry.Source);
            using (var source = File.OpenRead(entry.Source))
            {
                if (source.Length != entry.Size) throw new IOException("封装时源文件大小发生变化：" + entry.Source);
                WriteEncryptedData(writer, source, password, buffer, onBytes, token);
            }
        }

        private static void WriteSources(BinaryWriter writer,List<SourceEntry> entries,string password,
            byte[] buffer,Action<int> onBytes,CancellationToken token)
        {
            var resume = writer.BaseStream as ResumeFile;
            int workers = Math.Min(4,Environment.ProcessorCount);
            for (int index=0; index<entries.Count; )
            {
                // One ordered writer. Never prepare random salts ahead of a replayed prefix.
                int count=0;
                if (workers>1 && (resume==null || !resume.Replaying))
                    while (index+count<entries.Count && count<workers*6 && entries[index+count].Size<=65536) count++;
                if (count<4)
                {
                    WriteSource(writer,entries[index++],password,buffer,onBytes,token);
                    continue;
                }
                var chunks=new ArraySegment<byte>[count];
                try
                {
                    System.Threading.Tasks.Parallel.For(0,count,new System.Threading.Tasks.ParallelOptions {
                        MaxDegreeOfParallelism=workers,CancellationToken=token
                    }, i=>{
                        var entry=entries[index+i];
                        using (var chunk=new MemoryStream((int)entry.Size+entry.Name.Length+128))
                        using (var sink=new BinaryWriter(chunk,Encoding.UTF8,true))
                        {
                            WriteSource(sink,entry,password,new byte[(int)entry.Size],n=>{},token);
                            chunks[i]=new ArraySegment<byte>(chunk.GetBuffer(),0,(int)chunk.Length);
                        }
                    });
                }
                catch (AggregateException error)
                {
                    token.ThrowIfCancellationRequested();
                    System.Runtime.ExceptionServices.ExceptionDispatchInfo.Capture(error.Flatten().InnerExceptions[0]).Throw();
                    throw;
                }
                for (int i=0;i<count;i++)
                {
                    token.ThrowIfCancellationRequested();
                    writer.Write(chunks[i].Array,0,chunks[i].Count);
                    onBytes((int)entries[index+i].Size);
                }
                index+=count;
            }
        }

        private static void WriteEncryptedData(BinaryWriter writer, FileStream archive, string password, byte[] buffer,
            Action<int> onBytes, CancellationToken token)
        {
            byte[] salt = new byte[SaltBytes];
            using (var random = RandomNumberGenerator.Create()) random.GetBytes(salt);
            var checkpoint = writer.BaseStream as ResumeFile;
            if (checkpoint != null) checkpoint.RestoreSalt(salt);
            using (var keys = new ZipEntryKeys(password, salt, KeyBytes))
            {
                byte[] encryptionKey = keys.GetBytes(KeyBytes);
                byte[] authenticationKey = keys.GetBytes(KeyBytes);
                try
                {
                    using (var counter = new WinZipCounter(encryptionKey, archive.Length))
                    using (var hmac = new HMACSHA1(authenticationKey))
                    {
                        writer.Write(salt);
                        writer.Write(keys.GetBytes(2));
                        long remaining = archive.Length;
                        while (remaining > 0)
                        {
                            token.ThrowIfCancellationRequested();
                            int count = (int)Math.Min(buffer.Length, remaining);
                            ArchiveReader.ReadExactly(archive, buffer, 0, count);
                            counter.Apply(buffer, count);
                            hmac.TransformBlock(buffer, 0, count, null, 0);
                            writer.Write(buffer, 0, count);
                            remaining -= count;
                            onBytes(count);
                        }
                        hmac.TransformFinalBlock(buffer, 0, 0);
                        writer.Write(hmac.Hash, 0, AuthenticationBytes);
                    }
                }
                finally
                {
                    Array.Clear(buffer, 0, buffer.Length);
                    Array.Clear(encryptionKey, 0, encryptionKey.Length);
                    Array.Clear(authenticationKey, 0, authenticationKey.Length);
                }
            }
        }

        private static void WriteEndRecords(BinaryWriter writer, int count, long directoryOffset, long directorySize)
        {
            writer.Write(0x06064b50U);
            writer.Write(44UL);
            writer.Write(VersionNeeded);
            writer.Write(VersionNeeded);
            writer.Write(0U);
            writer.Write(0U);
            writer.Write((ulong)count);
            writer.Write((ulong)count);
            writer.Write((ulong)directorySize);
            writer.Write((ulong)directoryOffset);
            writer.Write(0x07064b50U);
            writer.Write(0U);
            writer.Write((ulong)directoryOffset + (ulong)directorySize);
            writer.Write(1U);
            writer.Write(0x06054b50U);
            writer.Write((ushort)0);
            writer.Write((ushort)0);
            writer.Write((ushort)Math.Min(count, ushort.MaxValue));
            writer.Write((ushort)Math.Min(count, ushort.MaxValue));
            writer.Write((uint)Math.Min(directorySize, uint.MaxValue));
            writer.Write((uint)Math.Min(directoryOffset, uint.MaxValue));
            writer.Write((ushort)0);
        }

        private static uint ToDosTime(DateTime time)
        {
            if (time.Year < 1980) time = new DateTime(1980, 1, 1);
            if (time.Year > 2107) time = new DateTime(2107, 12, 31, 23, 59, 58);
            return (uint)(((time.Year - 1980) << 25) | (time.Month << 21) | (time.Day << 16)
                | (time.Hour << 11) | (time.Minute << 5) | (time.Second / 2));
        }
    }
}
