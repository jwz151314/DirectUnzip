using System;
using System.IO;
using System.Linq;
using System.Text;
using System.Threading;
using System.Runtime.InteropServices;
using System.Security.Cryptography;
using System.Windows.Forms;

namespace DirectUnzip
{
    internal sealed class PauseGate
    {
        private volatile bool paused;
        internal bool Paused { get { return paused; } }
        internal volatile int Revision;
        internal void Set(bool value)
        {
            lock (this)
            {
                if (paused && !value) Revision++;
                paused = value;
                Monitor.PulseAll(this);
            }
        }
        internal void Check(CancellationToken token)
        {
            if (paused) lock (this)
                while (paused) { token.ThrowIfCancellationRequested(); Monitor.Wait(this, 100); }
            token.ThrowIfCancellationRequested();
        }
    }

    internal sealed class LocalVault
    {
        private readonly string directory;
        internal LocalVault(string folder) { directory = folder; }
        internal static readonly LocalVault User = new LocalVault(Path.Combine(PublicTransfers.Home, "Vault"));
        internal static string Identity(string path, CancellationToken token)
        {
            var volumes = VolumeSet.Find(path, null, token);
            using (var hash = SHA256.Create())
            {
                byte[] buffer = new byte[512 * 1024];
                foreach (string member in volumes.Files)
                using (var stream = File.OpenRead(member))
                {
                    byte[] length = BitConverter.GetBytes(stream.Length);
                    hash.TransformBlock(length, 0, length.Length, null, 0);
                    int n;
                    while ((n = stream.Read(buffer,0,buffer.Length)) != 0)
                    {
                        token.ThrowIfCancellationRequested();
                        hash.TransformBlock(buffer,0,n,null,0);
                    }
                }
                hash.TransformFinalBlock(new byte[0],0,0);
                return BitConverter.ToString(hash.Hash).Replace("-", "");
            }
        }
        private string FileName(string id)
        {
            if (id.Length != 64 || id.Any(c => !Uri.IsHexDigit(c))) throw new InvalidDataException("无效的压缩包标识。");
            return Path.Combine(directory, id + ".vault");
        }
        internal void Save(string id, string secret)
        {
            if (string.IsNullOrEmpty(secret)) throw new InvalidDataException("请先输入解压码。");
            string path = FileName(id);
            Directory.CreateDirectory(directory);
            byte[] data = Encoding.UTF8.GetBytes(secret);
            try
            {
                byte[] record = ProtectedData.Protect(data, Encoding.ASCII.GetBytes(id), DataProtectionScope.CurrentUser);
                string temp = path + "." + Guid.NewGuid().ToString("N") + ".tmp";
                try
                {
                    File.WriteAllBytes(temp, record);
                    if (File.Exists(path)) File.Replace(temp, path, null);
                    else File.Move(temp, path);
                }
                finally { if (File.Exists(temp)) File.Delete(temp); }
            }
            finally { Array.Clear(data,0,data.Length); }
        }
        internal string Read(string id)
        {
            string path = FileName(id);
            if (!File.Exists(path)) return null;
            byte[] data = ProtectedData.Unprotect(File.ReadAllBytes(path), Encoding.ASCII.GetBytes(id), DataProtectionScope.CurrentUser);
            try { return Encoding.UTF8.GetString(data); }
            finally { Array.Clear(data,0,data.Length); }
        }
        internal void Forget(string id) { if (File.Exists(FileName(id))) File.Delete(FileName(id)); }
        internal void Clear()
        {
            if (Directory.Exists(directory))
                foreach (string file in Directory.GetFiles(directory,"*.vault"))
                    if (System.Text.RegularExpressions.Regex.IsMatch(Path.GetFileName(file), @"^[A-F0-9]{64}\.vault$"))
                        File.Delete(file);
        }
    }

    internal sealed class ShellProgress
    {
        [ComImport, Guid("56FDF344-FD6D-11d0-958A-006097C9A090")] private class Taskbar { }
        [ComImport, Guid("EA1AFB91-9E28-4B86-90E9-9E9F8A5EEA84"), InterfaceType(ComInterfaceType.InterfaceIsIUnknown)]
        private interface ITaskbarList3
        {
            void HrInit();
            void AddTab(IntPtr h); void DeleteTab(IntPtr h); void ActivateTab(IntPtr h); void SetActiveAlt(IntPtr h);
            void MarkFullscreenWindow(IntPtr h, [MarshalAs(UnmanagedType.Bool)] bool full);
            void SetProgressValue(IntPtr h, ulong value, ulong total);
            void SetProgressState(IntPtr h, int state);
        }
        private ITaskbarList3 bar;
        private bool unavailable;
        internal void Show(Form window, int percent, bool paused = false)
        {
            if (unavailable || !window.IsHandleCreated || window.IsDisposed) return;
            try
            {
                if (bar == null) { bar = (ITaskbarList3)new Taskbar(); bar.HrInit(); }
                bar.SetProgressState(window.Handle, percent < 0 ? 0 : paused ? 8 : 2);
                if (percent >= 0) bar.SetProgressValue(window.Handle, (ulong)Math.Max(1, percent), 100);
            }
            catch (COMException) { unavailable = true; }
            catch (InvalidCastException) { unavailable = true; }
        }
    }
}
