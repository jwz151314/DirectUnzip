using System;
using System.Security.Cryptography;

namespace DirectUnzip
{
    internal sealed class WinZipCounter : IDisposable
    {
        internal const int BufferSize = 128 * 1024;
        private readonly Aes aes = Aes.Create();
        private readonly ICryptoTransform encryptor;
        private readonly byte[] counters;
        private readonly byte[] keystream;
        private ulong nextCounter = 1;

        internal WinZipCounter(byte[] key, long bytes)
        {
            int capacity = ((int)Math.Min(BufferSize, Math.Max(1,bytes)) + 15) & ~15;
            counters = new byte[capacity];
            keystream = new byte[capacity];
            try
            {
                aes.Mode = CipherMode.ECB;
                aes.Padding = PaddingMode.None;
                aes.Key = key;
                encryptor = aes.CreateEncryptor();
            }
            catch
            {
                aes.Dispose();
                throw;
            }
        }

        // Callers supply full blocks until the final chunk.
        internal void Apply(byte[] data, int count)
        {
            int paddedSize = (count + 15) & ~15;
            for (int offset = 0; offset < paddedSize; offset += 16)
            {
                // WinZip AES increments a little-endian counter, starting at one.
                ulong counter = nextCounter++;
                counters[offset] = (byte)counter;
                counters[offset + 1] = (byte)(counter >> 8);
                counters[offset + 2] = (byte)(counter >> 16);
                counters[offset + 3] = (byte)(counter >> 24);
                counters[offset + 4] = (byte)(counter >> 32);
                counters[offset + 5] = (byte)(counter >> 40);
                counters[offset + 6] = (byte)(counter >> 48);
                counters[offset + 7] = (byte)(counter >> 56);
            }
            encryptor.TransformBlock(counters, 0, paddedSize, keystream, 0);
            for (int i = 0; i < count; i++)
                data[i] ^= keystream[i];
        }

        public void Dispose()
        {
            encryptor.Dispose();
            aes.Dispose();
            Array.Clear(keystream, 0, keystream.Length);
        }
    }
}
