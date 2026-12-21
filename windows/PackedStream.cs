using System;
using System.IO;
using System.Security.Cryptography;
using System.Threading;

namespace DirectUnzip
{
    // A bounded ZIP payload, optionally decoded using WinZip AES AE-1 or AE-2.
    internal sealed class PackedStream : Stream
    {
        private readonly Stream source;
        private readonly WinZipCounter counter;
        private readonly HMACSHA1 hmac;
        private readonly byte[] plain;
        private long remaining;
        private int buffered;
        private int consumed;

        internal PackedStream(Stream source, long size, int keyBytes, string password)
        {
            this.source = source;
            remaining = size;
            if (keyBytes == 0) return;

            byte[] salt = new byte[keyBytes / 2];
            byte[] check = new byte[2];
            ArchiveReader.ReadExactly(source, salt, 0, salt.Length);
            ArchiveReader.ReadExactly(source, check, 0, check.Length);
            using (var keys = new ZipEntryKeys(password, salt, keyBytes))
            {
                byte[] encryptionKey = keys.GetBytes(keyBytes);
                byte[] authenticationKey = keys.GetBytes(keyBytes);
                try
                {
                    if (!Matches(check, keys.GetBytes(2)))
                        throw new ArchivePasswordException();

                    counter = new WinZipCounter(encryptionKey, size);
                    hmac = new HMACSHA1(authenticationKey);
                }
                catch
                {
                    if (counter != null) counter.Dispose();
                    throw;
                }
                finally
                {
                    Array.Clear(encryptionKey, 0, encryptionKey.Length);
                    Array.Clear(authenticationKey, 0, authenticationKey.Length);
                }
            }

            remaining -= salt.Length + check.Length + 10;
            plain = new byte[(int)Math.Min(WinZipCounter.BufferSize,remaining)];
        }

        public override int Read(byte[] buffer, int offset, int count)
        {
            if (count == 0) return 0;
            if (hmac == null)
            {
                int read = source.Read(buffer, offset, (int)Math.Min(count, remaining));
                if (read == 0 && remaining != 0)
                    throw new EndOfStreamException("压缩包数据不完整。");
                remaining -= read;
                return read;
            }

            if (consumed == buffered)
            {
                if (remaining == 0) return 0;
                int length = (int)Math.Min(remaining,plain.Length);
                if (offset == 0 && count >= length)
                {
                    Decode(buffer,length);
                    return length;
                }
                ReadEncryptedBlock();
            }
            int available = Math.Min(count, buffered - consumed);
            Buffer.BlockCopy(plain, consumed, buffer, offset, available);
            consumed += available;
            return available;
        }

        private void ReadEncryptedBlock()
        {
            buffered = (int)Math.Min(remaining, plain.Length);
            consumed = 0;
            Decode(plain,buffered);
        }

        private void Decode(byte[] data,int count)
        {
            ArchiveReader.ReadExactly(source,data,0,count);
            hmac.TransformBlock(data,0,count,null,0);
            counter.Apply(data,count);
            remaining -= count;
        }

        internal void Verify(CancellationToken token)
        {
            if (hmac == null)
            {
                if (remaining != 0)
                    throw new InvalidDataException("压缩数据的长度与目录记录不符。");
                return;
            }

            while (remaining > 0)
            {
                token.ThrowIfCancellationRequested();
                int count = (int)Math.Min(remaining, plain.Length);
                ArchiveReader.ReadExactly(source, plain, 0, count);
                hmac.TransformBlock(plain, 0, count, null, 0);
                remaining -= count;
            }
            hmac.TransformFinalBlock(new byte[0], 0, 0);
            var expected = new byte[10];
            ArchiveReader.ReadExactly(source, expected, 0, expected.Length);
            if (!Matches(expected, hmac.Hash))
                throw new InvalidDataException("加密数据校验失败，请检查密码或文件是否损坏。");
        }

        private static bool Matches(byte[] expected, byte[] actual)
        {
            int difference = 0;
            for (int i = 0; i < expected.Length; i++)
                difference |= expected[i] ^ actual[i];
            return difference == 0;
        }

        protected override void Dispose(bool disposing)
        {
            if (disposing && hmac != null)
            {
                hmac.Dispose();
                counter.Dispose();
                Array.Clear(plain, 0, plain.Length);
            }
            base.Dispose(disposing);
        }

        public override bool CanRead { get { return true; } }
        public override bool CanSeek { get { return false; } }
        public override bool CanWrite { get { return false; } }
        public override long Length { get { throw new NotSupportedException(); } }
        public override long Position
        {
            get { throw new NotSupportedException(); }
            set { throw new NotSupportedException(); }
        }
        public override void Flush() { }
        public override long Seek(long offset, SeekOrigin origin) { throw new NotSupportedException(); }
        public override void SetLength(long value) { throw new NotSupportedException(); }
        public override void Write(byte[] buffer, int offset, int count) { throw new NotSupportedException(); }
    }
}
