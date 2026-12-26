using System;
using System.Collections.Generic;
using System.Diagnostics;
using System.Globalization;
using System.IO;
using System.Linq;
using System.Text;
using System.Threading;
using System.Threading.Tasks;

namespace DirectUnzip
{
    internal static class NativeArchiveReader
    {
        private static readonly Lazy<string> Engine = new Lazy<string>(PrepareEngine);

        internal static string Detect(FileStream input)
        {
            if (input.Length < 8) return null;
            byte[] signature = ArchiveReader.ReadAt(input, 0, 8);
            if (signature.Take(6).SequenceEqual(new byte[] { 0x37, 0x7a, 0xbc, 0xaf, 0x27, 0x1c })) return "7z";
            if (!signature.Take(6).SequenceEqual(new byte[] { 0x52, 0x61, 0x72, 0x21, 0x1a, 0x07 })) return null;
            if (signature[6] == 0) return "Rar";
            return signature[6] == 1 && signature[7] == 0 ? "Rar5" : null;
        }

        internal static ZipPackage Inspect(string path, string format, string password, CancellationToken token)
        {
            var volumes = VolumeSet.Find(path);
            var package = new ZipPackage { NativeFormat = format, Format = format == "7z" ? "7z" :
                format == "Split" || format == "zip" ? "分卷" : "RAR" };
            string listing = null;
            try
            {
                Run(path, format, password, token, "l", new[] { "-slt" }, stream => listing = ReadText(stream, 16 * 1024 * 1024, false));
            }
            catch (ArchivePasswordException)
            {
                if (!string.IsNullOrEmpty(password)) throw;
                package.Encrypted = true;
                package.HiddenDirectory = true;
                return package;
            }

            int marker = listing.IndexOf("----------\n", StringComparison.Ordinal);
            if (marker < 0) throw new InvalidDataException("无法读取压缩包的文件列表。");
            string header = listing.Substring(0, marker);
            string[] lines = header.Split('\n');
            if (lines.Any(line => line == "ERRORS:" || line.StartsWith("Missing volume", StringComparison.OrdinalIgnoreCase)))
                throw new InvalidDataException("缺卷或分卷已损坏。");
            if (volumes.Count > 1)
            {
                if (!lines.Contains("Volumes = " + volumes.Count))
                    throw new InvalidDataException("分卷数量不符，请检查缺卷或多余文件。");
                if (format == "Split" && (!lines.Contains("Type = Split") ||
                    !lines.Contains("Type = 7z") && !lines.Contains("Type = zip")))
                    throw new InvalidDataException("数字分卷仅支持 ZIP、7z。");
                package.Format = (lines.Contains("Type = 7z") ? "7z" : lines.Contains("Type = zip") ? "ZIP" : "RAR")
                    + " · " + volumes.Count + " 卷";
            }
            else if (lines.Any(line => line == "Volume = +" || line == "Multivolume = +" ||
                line.StartsWith("Volumes = ", StringComparison.Ordinal) && line != "Volumes = 1"))
                throw new InvalidDataException("请从第一卷打开并检查分卷是否齐全。");

            var names = new HashSet<string>(StringComparer.OrdinalIgnoreCase);
            foreach (string record in listing.Substring(marker + 11).Split(new[] { "\n\n" }, StringSplitOptions.RemoveEmptyEntries))
            {
                token.ThrowIfCancellationRequested();
                var fields = new Dictionary<string, string>(StringComparer.Ordinal);
                foreach (string line in record.Split(new[] { '\n' }, StringSplitOptions.RemoveEmptyEntries))
                {
                    int separator = line.IndexOf(" = ", StringComparison.Ordinal);
                    if (separator <= 0 || fields.ContainsKey(line.Substring(0, separator)))
                        throw new InvalidDataException("压缩包包含无法安全读取的文件名或条目。");
                    fields.Add(line.Substring(0, separator), line.Substring(separator + 3));
                }
                string name;
                long size;
                if (!fields.TryGetValue("Path", out name) || name.Length == 0 || name.Any(char.IsControl)
                    || !long.TryParse(Field(fields, "Size"), NumberStyles.None, CultureInfo.InvariantCulture, out size))
                    throw new InvalidDataException("压缩包中有无效的文件名或文件大小。");
                string attributes = Field(fields, "Attributes");
                bool directory = Field(fields, "Folder") == "+" || attributes.StartsWith("D", StringComparison.Ordinal);
                bool link = Field(fields, "Symbolic Link").Length != 0 || Field(fields, "Hard Link").Length != 0
                    || Field(fields, "Copy Link").Length != 0
                    || attributes.Split(' ').Any(value => value.Length == 10 && value[0] == 'l');
                bool encrypted = Field(fields, "Encrypted") == "+";
                if (!names.Add(name.Replace('\\', '/').TrimEnd('/')))
                    throw new InvalidDataException("压缩包内有重名文件。");
                package.Unsupported |= link || Field(fields, "Anti") == "+" || Field(fields, "Alternate Stream") == "+"
                    || Field(fields, "Split Before") == "+" || Field(fields, "Split After") == "+";
                package.Encrypted |= encrypted;
                package.TotalSize = checked(package.TotalSize + size);
                package.Items.Add(new ZipItem { Name = name, Size = size, Directory = directory, Flags = encrypted ? (ushort)1 : (ushort)0 });
            }
            return package;
        }

        internal static void Verify(string path, string format, string password, CancellationToken token)
        {
            Run(path, format, password, token, "t", new[] { "-bso0" }, stream => ReadText(stream, 4096, true));
        }

        internal static void ReadMember(string path, string format, string password, ZipItem item,
            Action<Stream> consume, CancellationToken token)
        {
            Run(path, format, password, token, "x", new[] { "-so", "-bso0", "-spd", "-ssc", "-i!" + item.Name }, consume);
        }

        private static string Field(Dictionary<string, string> fields, string key)
        {
            string value;
            return fields.TryGetValue(key, out value) ? value : "";
        }

        private static void Run(string path, string format, string password, CancellationToken token, string command,
            string[] options, Action<Stream> consume)
        {
            token.ThrowIfCancellationRequested();
            if (!string.IsNullOrEmpty(password) && (password.IndexOfAny(new[] { '\r', '\n', '\0' }) >= 0 || Encoding.UTF8.GetByteCount(password) > 4096))
                throw new InvalidDataException("原生引擎需要单行密码，最多 4096 字节。");
            var arguments = new List<string> { command, "-t" + format, "-sccUTF-8", "-bsp0", "-y" };
            if (format == "Split") arguments.Remove("-tSplit");
            arguments.AddRange(options);
            arguments.Add("--");
            arguments.Add(path);
            var start = new ProcessStartInfo(Engine.Value, string.Join(" ", arguments.Select(Quote)))
            {
                UseShellExecute = false, CreateNoWindow = true, RedirectStandardInput = true,
                RedirectStandardOutput = true, RedirectStandardError = true
            };
            using (var process = Process.Start(start))
            using (token.Register(() => Stop(process)))
            {
                try
                {
                    // 7-Zip reads a UTF-8 line from its redirected stdin when a password is needed.
                    byte[] line = Encoding.UTF8.GetBytes((password ?? "") + "\n");
                    try
                    {
                        using (var pipe = process.StandardInput.BaseStream)
                            pipe.Write(line, 0, line.Length);
                    }
                    catch (IOException) { /* A plaintext archive may exit without reading stdin. */ }
                    finally { Array.Clear(line, 0, line.Length); }
                    Task<string> error = Task.Run(() => ReadText(process.StandardError.BaseStream, 16384, true));
                    consume(process.StandardOutput.BaseStream);
                    process.WaitForExit();
                    string message = error.GetAwaiter().GetResult();
                    token.ThrowIfCancellationRequested();
                    if (process.ExitCode == 0) return;
                    if (message.IndexOf("wrong password", StringComparison.OrdinalIgnoreCase) >= 0)
                        throw new ArchivePasswordException();
                    if (format == "Split" || format == "zip" || VolumeSet.Find(path).Count > 1)
                        throw new InvalidDataException("无法读取分卷，请检查是否缺卷、损坏或编号不连续。");
                    throw new InvalidDataException("无法读取所选 " + (format == "7z" ? "7z" : "RAR") + " 压缩包或其中的文件。");
                }
                catch (IOException) { token.ThrowIfCancellationRequested(); throw; }
                finally { Stop(process); }
            }
        }

        private static string ReadText(Stream input, int limit, bool truncate)
        {
            using (var output = new MemoryStream())
            {
                byte[] buffer = new byte[8192];
                int read;
                while ((read = input.Read(buffer, 0, buffer.Length)) != 0)
                {
                    int keep = (int)Math.Min(read, limit - output.Length);
                    if (keep != read && !truncate) throw new IOException("压缩包目录信息过大。");
                    output.Write(buffer, 0, keep);
                }
                return Encoding.UTF8.GetString(output.ToArray()).Replace("\r\n", "\n");
            }
        }

        private static string Quote(string argument)
        {
            var quoted = new StringBuilder("\"");
            int slashes = 0;
            foreach (char character in argument)
            {
                if (character == '\\') { slashes++; continue; }
                quoted.Append('\\', character == '"' ? slashes * 2 + 1 : slashes);
                quoted.Append(character);
                slashes = 0;
            }
            return quoted.Append('\\', slashes * 2).Append('"').ToString();
        }

        private static void Stop(Process process)
        {
            try { if (!process.HasExited) process.Kill(); }
            catch (InvalidOperationException) { }
            catch (System.ComponentModel.Win32Exception) { }
        }

        internal static void Create(string source,string output,CancellationToken token)
        {
            token.ThrowIfCancellationRequested();
            source=Path.GetFullPath(source);
            output=Path.GetFullPath(output);
            string format=Path.GetExtension(output).TrimStart('.').ToLowerInvariant();
            if(format!="zip" && format!="7z")throw new IOException("选择 ZIP 或 7z 格式。");
            if(File.Exists(output)||Directory.Exists(output))throw new IOException("同名文件已存在，请另选文件名。");
            string parent=Path.GetDirectoryName(source);
            if(string.IsNullOrEmpty(parent) || string.IsNullOrEmpty(Path.GetFileName(source)) ||
                output.StartsWith(source+"\\",StringComparison.OrdinalIgnoreCase))
                throw new IOException("请选择普通文件或文件夹，输出位置需在来源之外。");
            var pending=new Stack<string>();
            pending.Push(source);
            while(pending.Count>0) {
                token.ThrowIfCancellationRequested();
                string path=pending.Pop();
                var attrs=File.GetAttributes(path);
                if((attrs&FileAttributes.ReparsePoint)!=0)throw new IOException("来源包含链接，请移除链接后重试。");
                if((attrs&FileAttributes.Directory)!=0)
                    foreach(string child in Directory.EnumerateFileSystemEntries(path))pending.Push(child);
            }
            string temp=Path.Combine(Path.GetDirectoryName(output),Guid.NewGuid().ToString("N")+"."+format);
            try {
                var args=new[]{"a","-t"+format,"-mx=3","-mmt=2","-spd","-bso0","-bsp0","-sccUTF-8","--",temp,".\\"+Path.GetFileName(source)};
                var start=new ProcessStartInfo(Engine.Value,string.Join(" ",args.Select(Quote))) {
                    WorkingDirectory=parent,UseShellExecute=false,CreateNoWindow=true,
                    RedirectStandardError=true,RedirectStandardInput=true
                };
                using(var process=Process.Start(start))
                using(token.Register(()=>Stop(process))) {
                    process.StandardInput.Close();
                    string message=ReadText(process.StandardError.BaseStream,8192,true);
                    process.WaitForExit();
                    token.ThrowIfCancellationRequested();
                    if(process.ExitCode!=0)throw new IOException("无法完整压缩，请检查空间和读取权限。"+message);
                }
                Verify(temp,format,"",token);
                token.ThrowIfCancellationRequested();
                File.Move(temp,output);
            } finally {if(File.Exists(temp))File.Delete(temp);}
        }

        private static string PrepareEngine()
        {
            string folder = Path.Combine(Path.GetTempPath(), "directunzip-7z-" + Guid.NewGuid().ToString("N"));
            Directory.CreateDirectory(folder);
            AppDomain.CurrentDomain.ProcessExit += delegate
            {
                try
                {
                    File.Delete(Path.Combine(folder, "7z.exe"));
                    File.Delete(Path.Combine(folder, "7z.dll"));
                    Directory.Delete(folder);
                }
                catch (IOException) { }
                catch (UnauthorizedAccessException) { }
            };
            foreach (string name in new[] { "7z.exe", "7z.dll" })
            {
                string architecture = Environment.Is64BitOperatingSystem ? "x64." : "x86.";
                using (Stream resource = typeof(NativeArchiveReader).Assembly.GetManifestResourceStream("DirectUnzip.Engine." + architecture + name))
                {
                    if (resource == null) throw new IOException("软件缺少内置的 RAR、7z 解压组件。");
                    using (var target = new FileStream(Path.Combine(folder, name), FileMode.CreateNew)) resource.CopyTo(target);
                }
            }
            return Path.Combine(folder, "7z.exe");
        }
    }
}
