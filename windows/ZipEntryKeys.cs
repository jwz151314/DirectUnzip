using System;
using System.Security.Cryptography;
using System.Runtime.InteropServices;
using System.Text;

namespace DirectUnzip
{
    // WinZip AES fixes the KDF, iterations and output layout. Use the Windows
    // provider to avoid per-iteration managed allocations on .NET Framework.
    internal sealed class ZipEntryKeys : IDisposable
    {
        [DllImport("bcrypt.dll", CharSet=CharSet.Unicode, ExactSpelling=true)]
        [DefaultDllImportSearchPaths(DllImportSearchPath.System32)]
        private static extern int BCryptOpenAlgorithmProvider(out IntPtr handle, string algorithm, string provider, uint flags);
        [DllImport("bcrypt.dll", ExactSpelling=true)]
        [DefaultDllImportSearchPaths(DllImportSearchPath.System32)]
        private static extern int BCryptDeriveKeyPBKDF2(IntPtr handle, byte[] password, int passwordSize,
            byte[] salt, int saltSize, ulong iterations, [Out] byte[] result, int resultSize, uint flags);
        [DllImport("bcrypt.dll", ExactSpelling=true)]
        [DefaultDllImportSearchPaths(DllImportSearchPath.System32)]
        private static extern int BCryptCloseAlgorithmProvider(IntPtr handle, uint flags);

        private readonly byte[] material;
        private int offset;

        internal ZipEntryKeys(string password, byte[] salt, int keyBytes)
        {
            byte[] encoded = Encoding.UTF8.GetBytes(password);
            int length = 2 * keyBytes + 2;
            material = new byte[length];
            try
            {
                IntPtr handle;
                const uint Hmac = 8;
                if (BCryptOpenAlgorithmProvider(out handle, "SHA1", null, Hmac) != 0)
                    throw new CryptographicException("系统无法初始化 ZIP 加密组件。");
                try
                {
                    if (BCryptDeriveKeyPBKDF2(handle, encoded, encoded.Length, salt, salt.Length, 1000,
                        material, length, 0) != 0) throw new CryptographicException("系统无法处理 ZIP 加密参数。");
                }
                finally { BCryptCloseAlgorithmProvider(handle, 0); }
            }
            catch (EntryPointNotFoundException)
            {
                using (var fallback = new Rfc2898DeriveBytes(encoded, salt, 1000))
                    material = fallback.GetBytes(length);
            }
            finally { Array.Clear(encoded, 0, encoded.Length); }
        }

        internal byte[] GetBytes(int count)
        {
            byte[] part = new byte[count];
            Buffer.BlockCopy(material, offset, part, 0, count);
            offset += count;
            return part;
        }

        public void Dispose() { Array.Clear(material, 0, material.Length); }
    }
}
