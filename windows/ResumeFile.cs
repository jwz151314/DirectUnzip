using System;
using System.IO;
using System.Text;
using System.Security.Cryptography;
using System.Threading;

namespace DirectUnzip
{
    // DPAPI records bind a saved block to this Windows user, task and logical offset.
    // The original stream is replayed to restore the codec and MAC and compare the prefix.
    internal sealed class ResumeFile : Stream
    {
        private const int Block = 512 * 1024;
        private readonly FileStream disk;
        private readonly byte[] pending = new byte[Block];
        private int used;
        private long position, prefix;
        private byte[] chunk = new byte[0];
        private int cursor;
        private bool closed;
        private readonly long expected;
        internal string Name { get { return disk.Name; } }
        internal bool Replaying { get { return position < prefix; } }
        public override bool CanRead { get { return false; } }
        public override bool CanWrite { get { return !closed; } }
        public override bool CanSeek { get { return false; } }
        public override long Length { get { return Math.Max(position, prefix); } }
        public override long Position { get { return position; } set { throw new NotSupportedException(); } }
        public override long Seek(long offset, SeekOrigin origin) { throw new NotSupportedException(); }
        public override int Read(byte[] data, int start, int count) { throw new NotSupportedException(); }
        public override void SetLength(long size) { throw new NotSupportedException(); }

        internal static string Location(string identity)
        {
            using (var digest = SHA256.Create())
                return Path.Combine(PublicTransfers.Cache,
                    BitConverter.ToString(digest.ComputeHash(Encoding.UTF8.GetBytes(identity))).Replace("-", "") + ".du2");
        }

        internal static bool Enabled(long size, string identity)
        {
            var options = PublicTransfers.Current;
            return size >= PublicTransfers.Threshold &&
                (options.Resume || (!options.ResumeConfigured && File.Exists(Location(identity))));
        }

        internal static ResumeFile Open(string identity, long size, IProgress<int> progress)
        {
            Directory.CreateDirectory(PublicTransfers.Cache);
            string path = Location(identity);
            var disk = new FileStream(path, FileMode.OpenOrCreate, FileAccess.ReadWrite, FileShare.None);
            try
            {
                var file = new ResumeFile(disk, size);
                long extra = size - file.prefix;
                long copy = string.Equals(Path.GetPathRoot(identity.Split('\n')[identity.StartsWith("pack\n", StringComparison.Ordinal) ? 1 : 3]), Path.GetPathRoot(path),
                    StringComparison.OrdinalIgnoreCase) ? size : 0;
                PublicTransfers.CheckSpace(PublicTransfers.Cache, checked(extra + copy + (extra / Block + 1) * 1024));
                if (file.prefix > 0) TransferProgress.Resuming(progress, file.prefix);
                return file;
            }
            catch { disk.Dispose(); throw; }
        }

        private ResumeFile(FileStream stream, long size)
        {
            disk = stream;
            expected = size;
            while (disk.Position < disk.Length)
            {
                int plain, packed;
                Header(disk, out plain, out packed);
                prefix = checked(prefix + plain);
                if (prefix > expected) throw Invalid();
                disk.Position += packed;
            }
            disk.Position = 0;
        }

        private static InvalidDataException Invalid()
        {
            return new InvalidDataException("断点校验失败，请核对来源和密码，或在高级设置中清除断点。");
        }

        private static void Header(FileStream input, out int plain, out int packed)
        {
            if (input.Length - input.Position < 8) throw Invalid();
            byte[] header = new byte[8];
            ArchiveReader.ReadExactly(input, header, 0, 8);
            plain = BitConverter.ToInt32(header, 0);
            packed = BitConverter.ToInt32(header, 4);
            if (plain < 1 || plain > Block || packed < 1 || packed > Block + 4096 ||
                packed > input.Length - input.Position) throw Invalid();
        }

        private static byte[] Entropy(FileStream input, long offset)
        {
            return Encoding.UTF8.GetBytes(Path.GetFileName(input.Name) + "/" + offset.ToString(System.Globalization.CultureInfo.InvariantCulture));
        }

        private static byte[] ReadBlock(FileStream input, long offset)
        {
            int count, packed;
            Header(input, out count, out packed);
            byte[] bytes = new byte[packed];
            ArchiveReader.ReadExactly(input, bytes, 0, packed);
            try
            {
                byte[] plain = ProtectedData.Unprotect(bytes, Entropy(input, offset), DataProtectionScope.CurrentUser);
                if (plain.Length != count) throw Invalid();
                return plain;
            }
            catch (CryptographicException) { throw Invalid(); }
        }

        private void Available()
        {
            if (cursor != chunk.Length) return;
            chunk = ReadBlock(disk, position);
            cursor = 0;
        }

        internal void RestoreSalt(byte[] salt)
        {
            if (position >= prefix) return;
            Available();
            long save = disk.Position;
            int first = Math.Min(salt.Length, chunk.Length - cursor);
            Buffer.BlockCopy(chunk, cursor, salt, 0, first);
            for (int i = first; i < salt.Length && position + i < prefix; )
            {
                byte[] next = ReadBlock(disk, position + i);
                int n = Math.Min(salt.Length - i, next.Length);
                Buffer.BlockCopy(next, 0, salt, i, n);
                i += n;
            }
            disk.Position = save;
        }

        public override void Write(byte[] data, int offset, int count)
        {
            if (count > expected - position) throw Invalid();
            while (count > 0)
            {
                int n;
                if (position < prefix)
                {
                    Available();
                    n = Math.Min(count, chunk.Length - cursor);
                    for (int i = 0; i < n; i++)
                        if (chunk[cursor + i] != data[offset + i]) throw Invalid();
                    cursor += n;
                }
                else
                {
                    n = Math.Min(count, Block - used);
                    Buffer.BlockCopy(data, offset, pending, used, n);
                    used += n;
                }
                offset += n;
                position += n;
                count -= n;
                if (used == Block) Seal();
            }
        }

        private void Seal()
        {
            if (used == 0) return;
            int n = used;
            used = 0;
            byte[] plain = new byte[n];
            Buffer.BlockCopy(pending, 0, plain, 0, n);
            byte[] bytes;
            try { bytes = ProtectedData.Protect(plain, Entropy(disk, position - n), DataProtectionScope.CurrentUser); }
            finally { Array.Clear(plain, 0, n); }
            disk.Write(BitConverter.GetBytes(n), 0, 4);
            disk.Write(BitConverter.GetBytes(bytes.Length), 0, 4);
            disk.Write(bytes, 0, bytes.Length);
        }

        public override void Flush() { if (!closed) { Seal(); disk.Flush(true); } }

        protected override void Dispose(bool disposing)
        {
            if (disposing && !closed)
            {
                try { Flush(); }
                finally
                {
                    closed = true;
                    Array.Clear(pending, 0, pending.Length);
                    Array.Clear(chunk, 0, chunk.Length);
                    disk.Dispose();
                }
            }
            base.Dispose(disposing);
        }

        internal static void Publish(string cache, string target, long expected, CancellationToken token, IProgress<int> progress)
        {
            token.ThrowIfCancellationRequested();
            TransferProgress.Writing(progress, 0, expected);
            PublicTransfers.CheckSpace(Path.GetDirectoryName(target), expected);
            string temp = Path.Combine(Path.GetDirectoryName(target), Path.GetRandomFileName());
            bool created = false;
            try
            {
                using (var input = new FileStream(cache, FileMode.Open, FileAccess.Read, FileShare.None))
                using (var output = new FileStream(temp, FileMode.CreateNew, FileAccess.Write))
                {
                    created = true;
                    while (input.Position < input.Length)
                    {
                        token.ThrowIfCancellationRequested();
                        TransferProgress.Wait(progress, token);
                        byte[] bytes = ReadBlock(input, output.Position);
                        output.Write(bytes, 0, bytes.Length);
                        TransferProgress.Writing(progress, output.Position, expected);
                    }
                    if (output.Position != expected) throw Invalid();
                    token.ThrowIfCancellationRequested();
                    output.Flush(true);
                }
                token.ThrowIfCancellationRequested();
                File.Move(temp, target);
                created = false;
                File.Delete(cache);
            }
            finally { if (created) File.Delete(temp); }
        }
    }
}
