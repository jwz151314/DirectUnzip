using System;
using System.Collections.Generic;
using System.Diagnostics;
using System.IO;
using System.IO.Compression;
using System.Security.Cryptography;
using System.Text;
using System.Threading;
using System.Threading.Tasks;
using System.Runtime.ExceptionServices;

namespace DirectUnzip
{
    internal sealed class ZipItem
    {
        internal string Name;
        internal long LocalOffset;
        internal long DataOffset;
        internal long PackedSize;
        internal long Size;
        internal uint Crc;
        internal bool Directory;
        internal bool Link;
        internal ushort Flags;
        internal ushort HeaderMethod;
        internal ushort Method;
        internal ushort AesVersion;
        internal int KeyBytes;

        internal bool Encrypted { get { return (Flags & 1) != 0; } }
    }

    internal sealed class ZipPackage
    {
        internal readonly List<ZipItem> Items = new List<ZipItem>();
        internal string Format;
        internal string NativeFormat;
        internal bool HiddenDirectory;
        internal long TotalSize;
        internal long CommentOffset;
        internal int CommentLength;
        internal bool IsMp4;
        internal bool Encrypted;
        internal bool Unsupported;
    }

    internal sealed class ArchivePasswordException : IOException
    {
        internal ArchivePasswordException()
            : base(Hint) { }

        internal const string Hint = "解压码错误，请检查大小写和前后空格后重试。";
    }

    internal static class ArchiveReader
    {
        private const uint EndSignature = 0x06054b50;
        private const uint Zip64EndSignature = 0x06064b50;
        private const uint LocatorSignature = 0x07064b50;
        private const uint CentralSignature = 0x02014b50;
        private const uint LocalSignature = 0x04034b50;
        private const int BufferSize = 128 * 1024;
        private static readonly Encoding Utf8 = new UTF8Encoding(false, true);
        private static readonly Encoding LegacyEncoding = Encoding.GetEncoding(437);
        private static readonly HashSet<string> DeviceNames = new HashSet<string>(
            new[] { "CON", "PRN", "AUX", "NUL", "CONIN$", "CONOUT$",
                "COM1", "COM2", "COM3", "COM4", "COM5", "COM6", "COM7", "COM8", "COM9",
                "LPT1", "LPT2", "LPT3", "LPT4", "LPT5", "LPT6", "LPT7", "LPT8", "LPT9",
                "COM¹", "COM²", "COM³", "LPT¹", "LPT²", "LPT³" },
            StringComparer.OrdinalIgnoreCase);

        internal static ZipPackage Inspect(string path, CancellationToken token)
        {
            using (var input = File.OpenRead(VolumeSet.Find(path).Lead))
                return ReadPackage(input, null, token);
        }

        internal static ZipPackage ReadPackage(FileStream input, string password, CancellationToken token)
        {
            var parts = VolumeSet.Find(input.Name);
            string format = parts.Format == "RAR" || parts.Format == null ? NativeArchiveReader.Detect(input) : parts.Format;
            if (parts.Format == "RAR" && format != "Rar" && format != "Rar5")
                throw new InvalidDataException("分卷 RAR 文件头无效。");
            return format == null ? ReadDirectory(input, token) : NativeArchiveReader.Inspect(input.Name, format, password, token);
        }

        internal static ZipPackage ReadDirectory(FileStream input, CancellationToken token)
        {
            bool mp4 = input.Length >= 8 && U32(ReadAt(input, 0, 8), 4) == 0x70797466;
            var block = new byte[1024 * 1024 + 3];
            for (long end = input.Length; end > 0; )
            {
                token.ThrowIfCancellationRequested();
                long start = Math.Max(0, end - block.Length);
                int length = (int)(end - start);
                input.Position = start;
                ReadExactly(input, block, 0, length);
                for (int i = length - 4; i >= 0; i--)
                {
                    if (block[i] != 0x50 || U32(block, i) != EndSignature)
                        continue;
                    token.ThrowIfCancellationRequested();
                    try { return ReadCandidate(input, start + i, mp4, token); }
                    catch (InvalidDataException) { }
                    catch (EndOfStreamException) { }
                    catch (DecoderFallbackException) { }
                    catch (OverflowException) { }
                }
                end = start == 0 ? 0 : start + 3;
            }
            throw new InvalidDataException(mp4
                ? "这个 MP4 中没有找到完整的 ZIP 压缩包。"
                : "无法识别 ZIP、ZIP64、RAR、7z 或内嵌 ZIP 的 MP4。");
        }

        private static ZipPackage ReadCandidate(
            FileStream input, long endOffset, bool mp4, CancellationToken token)
        {
            byte[] end = ReadAt(input, endOffset, 22);
            Require(checked(endOffset + 22 + U16(end, 20)) <= input.Length);
            Require(U16(end, 4) == 0 && U16(end, 6) == 0);
            Require(U16(end, 8) == U16(end, 10));

            long count = U16(end, 10);
            long directorySize = U32(end, 12);
            long directoryOffset = U32(end, 16);
            long directoryEnd = endOffset;
            bool zip64Required = count == ushort.MaxValue ||
                directorySize == uint.MaxValue || directoryOffset == uint.MaxValue;
            byte[] locator = endOffset >= 20 ? ReadAt(input, endOffset - 20, 20) : null;
            bool zip64 = locator != null && U32(locator, 0) == LocatorSignature;
            Require(!zip64Required || zip64);
            long zip64Offset = 0;
            if (zip64)
            {
                Require(U32(locator, 4) == 0 && U32(locator, 16) == 1);
                zip64Offset = Long64(locator, 8);
                directoryEnd = FindZip64Record(input, endOffset - 20, zip64Offset);
                byte[] record = ReadAt(input, directoryEnd, 56);
                Require(U32(record, 16) == 0 && U32(record, 20) == 0);
                count = Long64(record, 32);
                Require(Long64(record, 24) == count);
                directorySize = Long64(record, 40);
                directoryOffset = Long64(record, 48);
            }

            long directoryStart = directoryEnd - directorySize;
            long archiveStart = checked(directoryStart - directoryOffset);
            Require(archiveStart >= 0 && count <= directorySize / 46 && count <= int.MaxValue);
            Require(!zip64 || directoryEnd - zip64Offset == archiveStart);
            Require(count > 0 || directorySize == 0);

            var package = new ZipPackage
            {
                IsMp4 = mp4,
                CommentOffset = endOffset + 22,
                CommentLength = U16(end, 20)
            };
            var directory = new DirectoryWindow(input,directoryEnd);
            long cursor = directoryStart;
            for (long i = 0; i < count; i++)
            {
                token.ThrowIfCancellationRequested();
                Require(directoryEnd - cursor >= 46);
                byte[] header = directory.Read(cursor,46);
                Require(U32(header, 0) == CentralSignature);
                int nameLength = U16(header, 28);
                int extraLength = U16(header, 30);
                long next = checked(cursor + 46 + nameLength + extraLength + U16(header, 32));
                Require(nameLength > 0 && next <= directoryEnd);
                byte[] name = directory.Read(cursor+46,nameLength);
                byte[] extra = directory.Read(cursor+46+nameLength,extraLength);
                ZipItem item = ReadItem(header, name, extra);
                item.LocalOffset = checked(item.LocalOffset + archiveStart);
                InspectLocalHeader(input, item, name, directoryStart);
                package.Items.Add(item);
                if (!item.Directory)
                {
                    package.TotalSize = checked(package.TotalSize + item.Size);
                    package.Encrypted |= item.Encrypted;
                    package.Unsupported |= item.Link || (item.Encrypted && item.KeyBytes == 0)
                        || (item.Flags & 0x2040) != 0 || (item.Method != 0 && item.Method != 8);
                }
                else
                {
                    package.Unsupported |= item.Link || item.Encrypted || item.Size != 0;
                }
                cursor = next;
            }

            if (cursor != directoryEnd)
            {
                Require(directoryEnd - cursor >= 6);
                byte[] signature = ReadAt(input, cursor, 6);
                Require(U32(signature, 0) == 0x05054b50 && directoryEnd - cursor == 6 + U16(signature, 4));
            }
            string kind = zip64 ? "ZIP64" : "ZIP";
            package.Format = mp4 ? "MP4 内嵌 " + kind : kind;
            return package;
        }

        private static long FindZip64Record(FileStream input, long locatorOffset, long recordedOffset)
        {
            if (IsZip64RecordAt(input, recordedOffset, locatorOffset))
                return recordedOffset;
            if (IsZip64RecordAt(input, locatorOffset - 56, locatorOffset))
                return locatorOffset - 56;

            long start = Math.Max(0, locatorOffset - 1024 * 1024);
            byte[] block = ReadAt(input, start, (int)(locatorOffset - start));
            for (int index = block.Length - 56; index >= 0; index--)
            {
                if (U32(block, index) == Zip64EndSignature &&
                    IsZip64RecordAt(input, start + index, locatorOffset))
                    return start + index;
            }
            throw new InvalidDataException();
        }

        private static bool IsZip64RecordAt(FileStream input, long offset, long locatorOffset)
        {
            if (offset < 0 || offset > locatorOffset - 56)
                return false;
            byte[] header = ReadAt(input, offset, 12);
            return U32(header, 0) == Zip64EndSignature &&
                BitConverter.ToUInt64(header, 4) == (ulong)(locatorOffset - offset - 12);
        }

        // Keep a bounded window of the central directory while checking each local header.
        private sealed class DirectoryWindow
        {
            private readonly FileStream source;
            private readonly long end;
            private byte[] data = new byte[0];
            private long start;
            internal DirectoryWindow(FileStream source,long end) { this.source=source;this.end=end; }
            internal byte[] Read(long offset,int length)
            {
                if (length == 0) return new byte[0];
                if (offset < start || offset-start > data.Length-length)
                {
                    start=offset;
                    data=ReadAt(source,offset,(int)Math.Min(65536,end-offset));
                }
                byte[] result=new byte[length];
                Buffer.BlockCopy(data,(int)(offset-start),result,0,length);
                return result;
            }
        }

        private static ZipItem ReadItem(byte[] header, byte[] name, byte[] extra)
        {
            var item = new ZipItem();
            item.Flags = U16(header, 8);
            item.HeaderMethod = item.Method = U16(header, 10);
            item.Crc = U32(header, 16);
            item.PackedSize = U32(header, 20);
            item.Size = U32(header, 24);
            item.LocalOffset = U32(header, 42);
            uint disk = U16(header, 34);
            uint attributes = U32(header, 38);
            uint unixType = header[5] == 3 ? (attributes >> 16) & 0xF000 : 0;
            item.Link = (attributes >> 28) == 0xA || (unixType != 0 && unixType != 0x4000 && unixType != 0x8000)
                || (attributes & 0x400) != 0;
            bool zip64Extra = false;
            string unicodeName = null;

            for (int position = 0; position < extra.Length; )
            {
                Require(extra.Length - position >= 4);
                int type = U16(extra, position);
                int data = position + 4;
                int end = data + U16(extra, position + 2);
                Require(end <= extra.Length);
                if (type == 1 && !zip64Extra)
                {
                    zip64Extra = true;
                    if (item.Size == uint.MaxValue) item.Size = ReadZip64Value(extra, ref data, end);
                    if (item.PackedSize == uint.MaxValue) item.PackedSize = ReadZip64Value(extra, ref data, end);
                    if (item.LocalOffset == uint.MaxValue) item.LocalOffset = ReadZip64Value(extra, ref data, end);
                    if (disk == ushort.MaxValue)
                    {
                        Require(end - data >= 4);
                        disk = U32(extra, data);
                    }
                }
                else if (type == 0x9901 && item.HeaderMethod == 99)
                {
                    Require(end - data >= 7 && extra[data + 2] == 'A' && extra[data + 3] == 'E');
                    item.AesVersion = U16(extra, data);
                    int strength = extra[data + 4];
                    Require(item.Encrypted && (item.AesVersion == 1 || item.AesVersion == 2)
                        && strength >= 1 && strength <= 3 && item.KeyBytes == 0);
                    item.KeyBytes = 8 + 8 * strength;
                    item.Method = U16(extra, data + 5);
                }
                else if (type == 0x7075 && end - data >= 5 && extra[data] == 1 &&
                    U32(extra, data + 1) == (Crc32.Update(uint.MaxValue, name, name.Length) ^ uint.MaxValue))
                {
                    try { unicodeName = Utf8.GetString(extra, data + 5, end - data - 5); }
                    catch (DecoderFallbackException) { }
                }
                position = end;
            }

            Require(disk == 0 && (zip64Extra || (item.Size != uint.MaxValue &&
                item.PackedSize != uint.MaxValue && item.LocalOffset != uint.MaxValue)));
            Require(item.HeaderMethod != 99 || item.KeyBytes != 0);
            item.Name = (item.Flags & 0x800) != 0 ? Utf8.GetString(name)
                : unicodeName ?? LegacyEncoding.GetString(name);
            item.Directory = item.Name.EndsWith("/", StringComparison.Ordinal)
                || item.Name.EndsWith("\\", StringComparison.Ordinal)
                || (attributes & 16) != 0 || unixType == 0x4000;
            return item;
        }

        private static void InspectLocalHeader(FileStream input, ZipItem item, byte[] name, long directoryStart)
        {
            Require(item.LocalOffset >= 0 && directoryStart - item.LocalOffset >= 30 + name.Length);
            byte[] header = ReadAt(input, item.LocalOffset, 30 + name.Length);
            Require(U32(header, 0) == LocalSignature &&
                U16(header, 6) == item.Flags && U16(header, 8) == item.HeaderMethod &&
                U16(header, 26) == name.Length);
            item.DataOffset = checked(item.LocalOffset + 30 + name.Length + U16(header, 28));
            Require(item.DataOffset <= directoryStart && item.PackedSize <= directoryStart - item.DataOffset);
            for (int i = 0; i < name.Length; i++)
                Require(name[i] == header[30+i]);
            if (item.KeyBytes != 0)
                Require(item.PackedSize >= item.KeyBytes / 2 + 12);
        }

        internal static string Extract(string path, string destination, string password,
            IProgress<int> progress, CancellationToken token)
        {
            return ExtractInternal(path, destination, password, progress, token, false);
        }

        internal static string ExtractBatchItem(string path, string destination, string password,
            IProgress<int> progress, CancellationToken token)
        {
            return ExtractInternal(path, destination, password, progress, token, true);
        }

        internal static string ExtractWithOptions(string path, string destination, string password,
            IProgress<int> progress, CancellationToken token, bool deferEncrypted, ExtractionOptions options)
        {
            return ExtractInternal(path, destination, password, progress, token, deferEncrypted, options);
        }

        internal static bool HighExpansion(long clearSize, long inputSize)
        {
            return clearSize >= 1024L * 1024 * 1024 && clearSize / Math.Max(inputSize, 1) >= 1000;
        }

        private static string ExtractInternal(string path, string destination, string password,
            IProgress<int> progress, CancellationToken token, bool deferEncrypted,
            ExtractionOptions options = null, int depth = 0)
        {
            var volumes = VolumeSet.Find(path);
            path = volumes.Lead;
            using (var input = File.OpenRead(path))
            {
                // Inspect nested files before deciding whether to reuse the outer video's code.
                ZipPackage archive = ReadPackage(input, depth == 0 ? password : null, token);
                string memberCode = depth == 0 || archive.IsMp4 ? password : null;
                if (archive.Unsupported)
                    throw new InvalidDataException("压缩包中有暂不支持的加密、压缩方式或链接。");
                if (options != null && depth == 0) options.Select(archive);
                if (archive.Encrypted && string.IsNullOrEmpty(memberCode))
                {
                    if (deferEncrypted) return null;
                    throw new InvalidDataException("请输入压缩包密码。");
                }
                if (depth > 0)
                {
                    if (depth > (archive.IsMp4 && archive.Encrypted ? options.VideoDepth : options.Depth) ||
                        archive.TotalSize > options.RemainingBytes || archive.Items.Count > options.RemainingEntries)
                    {
                        options.Limited++;
                        return null;
                    }
                    options.RemainingBytes -= archive.TotalSize;
                    options.RemainingEntries -= archive.Items.Count;
                }

                destination = Path.GetFullPath(destination);
                if (!Directory.Exists(destination))
                    throw new DirectoryNotFoundException("请选择一个存在的输出目录。");
                string baseName = volumes.Stem.TrimEnd(' ', '.');
                if (string.IsNullOrEmpty(baseName)) baseName = "解压结果";
                bool organize = depth == 0 && options != null;
                var plan = GamePlan.Create(archive, baseName, organize && options.English, organize && options.Compact);
                baseName = plan.Folder;
                string staging;
                do
                {
                    // Short names keep several nested staging folders within Windows path limits.
                    string scratchName = depth == 0 ? ".direct-unzip-" + Guid.NewGuid().ToString("N") : Path.GetRandomFileName();
                    staging = Path.Combine(destination, scratchName);
                } while (Directory.Exists(staging) || File.Exists(staging));
                string root = staging + Path.DirectorySeparatorChar;
                var files = new HashSet<string>(StringComparer.OrdinalIgnoreCase);
                var paths = new List<string>(archive.Items.Count);
                foreach (ZipItem item in archive.Items)
                {
                    token.ThrowIfCancellationRequested();
                    string target = SafePath(root, item, plan);
                    if (!item.Directory && !files.Add(target))
                        throw new InvalidDataException("压缩包内有重名文件，无法安全解压。");
                    paths.Add(target);
                }

                string identity = "extract\n" + input.Name + "\n" + volumes.Bytes + "\n" + destination + "\n";
                if (HighExpansion(archive.TotalSize, volumes.Bytes))
                    throw new InvalidDataException("解压体积异常，已停止。请检查来源，或仅选择需要的少量文件。");
                if (options != null)
                    foreach (ZipItem member in archive.Items)
                        if (!member.Directory && ExtractionOptions.Runnable(member.Name)) options.HasRunnable = true;
                long required = archive.TotalSize;
                PublicTransfers.CheckSpace(destination, required);
                bool[] checkpoints = new bool[archive.Items.Count];
                bool direct = true;
                int useful = 0, filesToWrite = 0;
                for (int i = 0; i < archive.Items.Count; i++)
                {
                    ZipItem member = archive.Items[i];
                    if (member.Directory) continue;
                    filesToWrite++;
                    if (member.Size >= 64 * 1024) useful++;
                    if (depth == 0 && member.Size >= PublicTransfers.Threshold &&
                        PublicTransfers.Current.UseCheckpoint(identity + member.Name, destination, member.Size, required))
                    {
                        checkpoints[i] = true;
                        direct = false;
                    }
                }
                int cores = Environment.ProcessorCount;
                // Many independent small files can be CPU-bound even below 4 MiB.
                if (filesToWrite >= 16) useful = filesToWrite;
                int workers = direct && archive.NativeFormat == null && (required >= 4 * PublicTransfers.MiB || filesToWrite >= 16)
                    ? Math.Max(1, Math.Min(Math.Min(cores, 4), useful)) : 1;
                int block = required < PublicTransfers.MiB ? 32768 :
                    (cores <= 2 || !Environment.Is64BitProcess ? BufferSize : workers > 1 ? 262144 : 524288);
                long completed = 0;
                int reported = 0;
                var timer = Stopwatch.StartNew();
                Action<int> reportBytes = read =>
                {
                    completed += read;
                    TransferProgress.Bytes(progress, completed, archive.TotalSize);
                    int percent = Math.Min(99, (int)(completed / (double)archive.TotalSize * 100));
                    if (percent != reported && timer.ElapsedMilliseconds >= 120)
                    {
                        if (!(progress is TransferProgress)) progress.Report(percent);
                        reported = percent;
                        timer.Restart();
                    }
                };
                // Only the counters and UI meter are shared between ZIP workers.
                if (workers > 1)
                {
                    var gate = new object();
                    var update = reportBytes;
                    reportBytes = count => { lock (gate) update(count); };
                }
                Directory.CreateDirectory(staging);
                try
                {
                    // Create each distinct directory once before concurrent file writes.
                    var prepared=new HashSet<string>(StringComparer.OrdinalIgnoreCase) { staging };
                    for(int i=0;i<paths.Count;i++) {
                        if((i&255)==0)TransferProgress.Wait(progress,token);
                        token.ThrowIfCancellationRequested();
                        string dir=archive.Items[i].Directory ? paths[i] : Path.GetDirectoryName(paths[i]);
                        if(prepared.Add(dir)) Directory.CreateDirectory(dir);
                    }
                    Action<int, FileStream, byte[], CancellationToken> extract = (i, reader, buffer, stop) =>
                    {
                        TransferProgress.Wait(progress, stop);
                        stop.ThrowIfCancellationRequested();
                        ZipItem item = archive.Items[i];
                        string target = paths[i];
                        if (item.Directory) return;
                        string checkpoint = null;
                        Stream sink;
                        bool pipeline = direct && workers == 1 && archive.NativeFormat == null &&
                            item.Size >= PublicTransfers.Threshold;
                        if (checkpoints[i])
                        {
                            sink = ResumeFile.Open(identity + item.Name, item.Size, progress);
                            checkpoint = ((ResumeFile)sink).Name;
                        }
                        else
                            sink = new FileStream(target, FileMode.CreateNew, FileAccess.Write, FileShare.None, item.Size<=16384 ? 1 : 16384, pipeline);
                        using (var output = sink)
                        {
                            if (archive.NativeFormat != null)
                            {
                                long written = 0;
                                NativeArchiveReader.ReadMember(input.Name, archive.NativeFormat, memberCode, item, stream =>
                                {
                                    int count;
                                    while ((count = stream.Read(buffer, 0, buffer.Length)) != 0)
                                    {
                                        TransferProgress.Wait(progress, token);
                                        token.ThrowIfCancellationRequested();
                                        if (count > item.Size - written)
                                            throw new InvalidDataException("解压数据超出登记大小：" + item.Name);
                                        output.Write(buffer, 0, count);
                                        written += count;
                                        reportBytes(count);
                                    }
                                }, token);
                                if (written != item.Size) throw new InvalidDataException("解压数据长度不符：" + item.Name);
                            }
                            else CopyZipMember(reader, output, item, memberCode, buffer, stop, count => {
                                TransferProgress.Wait(progress, stop);
                                reportBytes(count);
                            }, pipeline);
                            if (output.Position != item.Size || output.Length != item.Size)
                                throw new InvalidDataException("解压文件长度不符。");
                        }
                        if (checkpoint != null) ResumeFile.Publish(checkpoint, target, item.Size, token, progress);
                    };
                    if (workers == 1)
                    {
                        byte[] buffer = new byte[block];
                        for (int i = 0; i < archive.Items.Count; i++) extract(i, input, buffer, token);
                    }
                    else ExtractParallel(input.Name, archive.Items.Count, workers, block, extract, token);
                    token.ThrowIfCancellationRequested();
                    if (options != null && options.ExpandNested)
                    {
                        foreach (string child in paths)
                        {
                            token.ThrowIfCancellationRequested();
                            if (!ExtractionOptions.IsArchive(child) || !File.Exists(child)) continue;
                            if (options.RemainingArchives <= 0) { options.Skipped++; continue; }
                            options.RemainingArchives--;
                            try
                            {
                                string nested = ExtractInternal(child, Path.GetDirectoryName(child), password,
                                    progress, token, true, options, depth + 1);
                                if (nested == null) options.Skipped++;
                                else options.Expanded++;
                            }
                            catch (PublicTransfers.SpaceException) { options.Skipped++; options.LowSpace++; }
                            catch (ArchivePasswordException) { options.Skipped++; options.DifferentCode++; }
                            catch (IOException) { options.Skipped++; }
                            catch (InvalidDataException) { options.Skipped++; }
                            catch (UnauthorizedAccessException) { options.Skipped++; }
                            catch (NotSupportedException) { options.Skipped++; }
                        }
                    }
                    token.ThrowIfCancellationRequested();
                    TransferProgress.Wait(progress, token);
                    string directory = staging;
                    string prefix = baseName.EndsWith(".封装", StringComparison.OrdinalIgnoreCase)
                        ? baseName.Substring(0, baseName.Length - 3) : baseName;
                    string[] roots = Directory.GetFileSystemEntries(staging);
                    if (!(organize && (options.English || options.Compact)) && roots.Length == 1 && Directory.Exists(roots[0]) &&
                        (string.Equals(Path.GetFileName(roots[0]), prefix, StringComparison.OrdinalIgnoreCase) ||
                         string.Equals(Path.GetFileName(roots[0]), baseName, StringComparison.OrdinalIgnoreCase)))
                    {
                        directory = roots[0];
                        baseName = Path.GetFileName(directory);
                    }
                    if (organize && plan.Launcher != null)
                    {
                        options.Launcher = plan.Relative(plan.Launcher);
                        if (directory != staging) options.Launcher = options.Launcher.Substring(options.Launcher.IndexOf('/') + 1);
                    }
                    string result = Publish(directory, destination, baseName);
                    if (depth == 0) progress.Report(100);
                    return result;
                }
                finally
                {
                    try
                    {
                        if (Directory.Exists(staging))
                            Directory.Delete(staging, true);
                    }
                    catch (IOException) { }
                    catch (UnauthorizedAccessException) { }
                }
            }
        }

        internal static byte[] Preview(string path, string name, string code, CancellationToken token)
        {
            using (var input = File.OpenRead(VolumeSet.Find(path).Lead))
            {
                ZipPackage archive = ReadPackage(input, code, token);
                var found = archive.Items.FindAll(member => !member.Directory && member.Name == name);
                if (found.Count != 1 || archive.Unsupported) throw new InvalidDataException("无法安全识别所选文件。");
                ZipItem item = found[0];
                SafePath(Path.GetTempPath().TrimEnd('\\') + "\\", item);
                FilePreview.Check(name, item.Size);
                if (item.Encrypted && string.IsNullOrEmpty(code)) throw new InvalidDataException("请先在主界面填写解压码。");
                using (var output = new MemoryStream((int)item.Size))
                {
                    byte[] block = new byte[65536];
                    if (archive.NativeFormat == null)
                        CopyZipMember(input, output, item, code, block, token, count => {});
                    else NativeArchiveReader.ReadMember(input.Name, archive.NativeFormat, code, item, stream => {
                        int count;
                        while ((count = stream.Read(block,0,block.Length)) > 0)
                        {
                            token.ThrowIfCancellationRequested();
                            if (count > item.Size - output.Length) throw new InvalidDataException("预览数据超出登记大小。");
                            output.Write(block,0,count);
                        }
                    }, token);
                    if (output.Length != item.Size) throw new InvalidDataException("文件长度不符。");
                    return output.ToArray();
                }
            }
        }

        internal static string FormatHint(string path, ZipPackage archive)
        {
            if (archive.Format.Contains("卷")) return "";
            string suffix = Path.GetExtension(path);
            string real = archive.IsMp4 ? ".mp4" : archive.NativeFormat == null ? ".zip" :
                archive.NativeFormat == "7z" ? ".7z" : ".rar";
            return string.Equals(real, suffix, StringComparison.OrdinalIgnoreCase) ? "" :
                "后缀不符，实际识别为 " + archive.Format + "。无需改名。";
        }

        // Only offer members that passed normal path, length, CRC and authentication checks.
        internal static HashSet<string> Recoverable(string path, string password, CancellationToken token)
        {
            using (var input = File.OpenRead(path))
            {
                var archive = ReadPackage(input, password, token);
                if (archive.NativeFormat != null || archive.Unsupported || HighExpansion(archive.TotalSize,input.Length))
                    throw new InvalidDataException("仅支持目录完好、压缩比例正常的 ZIP 或 MP4 内嵌 ZIP。");
                var result = new HashSet<string>(StringComparer.Ordinal);
                var names = new HashSet<string>(StringComparer.OrdinalIgnoreCase);
                var buffer = new byte[BufferSize];
                foreach (var entry in archive.Items)
                {
                    token.ThrowIfCancellationRequested();
                    if (entry.Directory) continue;
                    if (!names.Add(SafePath(Path.GetTempPath(),entry))) throw new InvalidDataException("存在重名文件。");
                    try { CopyZipMember(input, Stream.Null, entry, password, buffer, token, n => {}); }
                    catch (ArchivePasswordException) { throw; }
                    catch (InvalidDataException) { continue; }
                    catch (EndOfStreamException) { continue; }
                    result.Add(entry.Name);
                }
                if (result.Count == 0) throw new InvalidDataException("未找到校验通过的文件。");
                return result;
            }
        }

        internal static int VerifyAll(string path, string password, IProgress<int> progress, CancellationToken token)
        {
            using (var input = File.OpenRead(VolumeSet.Find(path, null, token).Lead))
            {
                ZipPackage archive = ReadPackage(input, password, token);
                if (archive.HiddenDirectory || archive.Encrypted && string.IsNullOrEmpty(password))
                    throw new InvalidDataException("请先输入整包解压码。");
                if (archive.Unsupported) throw new InvalidDataException("包内含不支持的条目。");
                if (HighExpansion(archive.TotalSize, VolumeSet.Find(input.Name,null,token).Bytes))
                    throw new InvalidDataException("解压体积异常，已停止检测。");
                var names = new HashSet<string>(StringComparer.OrdinalIgnoreCase);
                foreach (var entry in archive.Items)
                {
                    token.ThrowIfCancellationRequested();
                    string name = SafePath(Path.GetTempPath().TrimEnd('\\') + "\\", entry);
                    if (!entry.Directory && !names.Add(name)) throw new InvalidDataException("包内存在重名文件。");
                }
                if (archive.NativeFormat != null)
                    NativeArchiveReader.Verify(input.Name, archive.NativeFormat, password, token);
                else
                {
                    var block = new byte[BufferSize];
                    long done = 0;
                    int last = -1;
                    foreach (var entry in archive.Items)
                    {
                        token.ThrowIfCancellationRequested();
                        if (entry.Directory) continue;
                        CopyZipMember(input, Stream.Null, entry, password, block, token, count => {
                            done += count;
                            int percent = (int)(done * 99.0 / Math.Max(1, archive.TotalSize));
                            if (last != percent) { progress.Report(percent); last = percent; }
                        });
                    }
                }
                token.ThrowIfCancellationRequested();
                progress.Report(100);
                return archive.Items.Count;
            }
        }

        internal static ZipPackage VerifyVideo(string path, string password, CancellationToken token)
        {
            using (var input = File.OpenRead(path))
            {
                ZipPackage archive = ReadDirectory(input, token);
                if (!archive.IsMp4 || !archive.Encrypted || archive.Unsupported)
                    throw new InvalidDataException("未找到可验证的加密视频封装。");
                int workers = Math.Min(4,Environment.ProcessorCount);
                if (workers > 1 && archive.Items.Count >= 8)
                    ExtractParallel(input.Name,archive.Items.Count,workers,BufferSize,(i,reader,buffer,stop) =>
                    {
                        ZipItem entry = archive.Items[i];
                        if (!entry.Directory) CopyZipMember(reader,Stream.Null,entry,password,buffer,stop,_ => { });
                    },token);
                else
                {
                    byte[] buffer = new byte[BufferSize];
                    foreach (ZipItem item in archive.Items)
                    {
                        token.ThrowIfCancellationRequested();
                        if (!item.Directory)
                            CopyZipMember(input, Stream.Null, item, password, buffer, token, _ => { });
                    }
                }
                return archive;
            }
        }

        private static void ExtractParallel(string path, int count, int workers, int block,
            Action<int, FileStream, byte[], CancellationToken> extract, CancellationToken token)
        {
            int next = -1;
            ExceptionDispatchInfo failure = null;
            using (var stop = CancellationTokenSource.CreateLinkedTokenSource(token))
            {
                // Each worker has its own seek position. Join all workers before cleaning up staging.
                Parallel.For(0, workers, worker =>
                {
                    try
                    {
                        using (var input = new FileStream(path, FileMode.Open, FileAccess.Read, FileShare.Read, block))
                        {
                            var buffer = new byte[block];
                            int i;
                            while (!stop.IsCancellationRequested && (i = Interlocked.Increment(ref next)) < count)
                                extract(i, input, buffer, stop.Token);
                        }
                    }
                    catch (Exception error)
                    {
                        Interlocked.CompareExchange(ref failure, ExceptionDispatchInfo.Capture(error), null);
                        stop.Cancel();
                    }
                });
                if (failure != null) failure.Throw();
                token.ThrowIfCancellationRequested();
            }
        }

        private static void CopyZipMember(FileStream input, Stream output, ZipItem item, string password,
            byte[] buffer, CancellationToken token, Action<int> reportBytes, bool pipeline = false)
        {
            input.Position = item.DataOffset;
            using (var packed = new PackedStream(input, item.PackedSize, item.KeyBytes, password))
            {
                uint crc;
                if (item.Method == 8)
                {
                    using (var unpacked = new DeflateStream(packed, CompressionMode.Decompress, true))
                        crc = CopyItem(unpacked, output, item, buffer, token, reportBytes, pipeline);
                }
                else crc = CopyItem(packed, output, item, buffer, token, reportBytes, pipeline);
                packed.Verify(token);
                if (item.AesVersion != 2 && crc != item.Crc)
                    throw new InvalidDataException("文件校验失败：" + item.Name);
            }
        }

        private static uint CopyItem(Stream source, Stream output, ZipItem item, byte[] buffer,
            CancellationToken token, Action<int> onBytes, bool pipeline)
        {
            long written = 0;
            uint crc = uint.MaxValue;
            byte[] spare = pipeline ? new byte[buffer.Length] : null;
            Task pending = null;
            try
            {
                while (true)
                {
                    token.ThrowIfCancellationRequested();
                    int read = source.Read(buffer, 0, buffer.Length);
                    if (read == 0) break;
                    if (read > item.Size - written)
                        throw new InvalidDataException("解压数据超出登记大小：" + item.Name);
                    if (pipeline)
                    {
                        // One write in flight while CRC and decompression work on different buffers.
                        if (pending != null) pending.GetAwaiter().GetResult();
                        pending = output.WriteAsync(buffer, 0, read, token);
                    }
                    else output.Write(buffer, 0, read);
                    if (item.AesVersion != 2) crc = Crc32.Update(crc, buffer, read);
                    written += read;
                    onBytes(read);
                    if (pipeline)
                    {
                        var previous = buffer;
                        buffer = spare;
                        spare = previous;
                    }
                }
            }
            finally { if (pending != null) pending.GetAwaiter().GetResult(); }
            if (written != item.Size)
                throw new InvalidDataException("解压数据长度不符：" + item.Name);
            return crc ^ uint.MaxValue;
        }

        private static string SafePath(string root, ZipItem item, GamePlan plan = null)
        {
            string relative = item.Name.Replace('/', '\\');
            if (item.Directory && relative.EndsWith("\\", StringComparison.Ordinal))
                relative = relative.Substring(0, relative.Length - 1);
            foreach (string part in relative.Split('\\'))
            {
                if (part.Length == 0 || part == "." || part == ".." ||
                    part.EndsWith(" ", StringComparison.Ordinal) || part.EndsWith(".", StringComparison.Ordinal) ||
                    part.IndexOfAny(Path.GetInvalidFileNameChars()) >= 0 ||
                    DeviceNames.Contains(part.Split('.')[0].TrimEnd()))
                    throw new InvalidDataException("压缩包内有不安全或不符合 Windows 规则的文件名：" + item.Name);
            }
            if (plan != null && plan.Prefix.Length > 0)
            {
                relative = plan.Relative(item.Name).Replace('/', '\\');
                if (item.Directory && relative.Length == 0) return root;
            }
            string path = Path.GetFullPath(Path.Combine(root, relative));
            if (!path.StartsWith(root, StringComparison.OrdinalIgnoreCase))
                throw new InvalidDataException("压缩包内的文件路径超出了输出目录。");
            return path;
        }

        private static string Publish(string staging, string destination, string baseName)
        {
            for (int suffix = 1; ; suffix++)
            {
                string name = suffix == 1 ? baseName : baseName + " (" + suffix + ")";
                string target = Path.Combine(destination, name);
                if (Directory.Exists(target) || File.Exists(target))
                    continue;
                try
                {
                    Directory.Move(staging, target);
                    return target;
                }
                catch (IOException)
                {
                    if (!Directory.Exists(target) && !File.Exists(target))
                        throw;
                }
            }
        }

        private static long ReadZip64Value(byte[] bytes, ref int position, int end)
        {
            Require(end - position >= 8);
            long value = Long64(bytes, position);
            position += 8;
            return value;
        }

        private static void Require(bool valid)
        {
            if (!valid) throw new InvalidDataException();
        }

        private static ushort U16(byte[] bytes, int offset) { return BitConverter.ToUInt16(bytes, offset); }
        private static uint U32(byte[] bytes, int offset) { return BitConverter.ToUInt32(bytes, offset); }
        private static long Long64(byte[] bytes, int offset)
        {
            return checked((long)BitConverter.ToUInt64(bytes, offset));
        }

        internal static byte[] ReadAt(FileStream input, long offset, int length)
        {
            if (offset < 0 || offset > input.Length - length)
                throw new EndOfStreamException();
            var data = new byte[length];
            input.Position = offset;
            ReadExactly(input, data, 0, length);
            return data;
        }

        internal static void ReadExactly(Stream input, byte[] data, int offset, int count)
        {
            while (count > 0)
            {
                int read = input.Read(data, offset, count);
                if (read == 0) throw new EndOfStreamException("压缩包数据不完整。");
                offset += read;
                count -= read;
            }
        }
    }

    internal static class Crc32
    {
        private static readonly uint[] Table = CreateTable();

        private static uint[] CreateTable()
        {
            var table = new uint[8 * 256];
            for (uint i = 0; i < 256; i++)
            {
                uint value = i;
                for (int bit = 0; bit < 8; bit++)
                    value = (value & 1) == 0 ? value >> 1 : (value >> 1) ^ 0xEDB88320;
                table[i] = value;
            }
            for (int i = 256; i < table.Length; i++)
            {
                uint prior = table[i - 256];
                table[i] = table[prior & 255] ^ (prior >> 8);
            }
            return table;
        }

        internal static uint Update(uint crc, byte[] data, int count)
        {
            // ZIP CRC-32, slicing by 8. Keep the running state for partial reads.
            int i = 0;
            for (; i <= count - 8; i += 8)
            {
                uint first = crc ^ (uint)(data[i] | data[i+1] << 8 | data[i+2] << 16 | data[i+3] << 24);
                crc = Table[1792 + (first & 255)] ^ Table[1536 + ((first >> 8) & 255)]
                    ^ Table[1280 + ((first >> 16) & 255)] ^ Table[1024 + (first >> 24)]
                    ^ Table[768 + data[i+4]] ^ Table[512 + data[i+5]]
                    ^ Table[256 + data[i+6]] ^ Table[data[i+7]];
            }
            for (; i < count; i++)
                crc = Table[(crc ^ data[i]) & 0xff] ^ (crc >> 8);
            return crc;
        }
    }
}
