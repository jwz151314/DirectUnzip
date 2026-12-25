using System;
using System.IO;
using System.Linq;
using System.Drawing;
using System.Diagnostics;
using System.Windows.Forms;
using System.Collections.Generic;
using System.Threading.Tasks;
using Microsoft.Win32;

namespace DirectUnzip
{
    internal static class GameTools
    {
        internal const string Key = @"HKEY_CURRENT_USER\Software\DirectUnzip";
        internal static string Get(string name)
        {
            try { return Registry.GetValue(Key, name, "") as string ?? ""; }
            catch (Exception) { return ""; }
        }

        internal static void Set(string name,string value) { Registry.SetValue(Key,name,value); }

        internal static Image Picture(string path, int max)
        {
            try
            {
                if (string.IsNullOrEmpty(path) || !Path.IsPathRooted(path) || path.StartsWith(@"\\") ||
                    !File.Exists(path) || new FileInfo(path).Length > 16777216) return null;
                if (string.Equals(Path.GetExtension(path),".webp",StringComparison.OrdinalIgnoreCase))
                    return WebPicture.Read(File.ReadAllBytes(path),32000000,max);
                using (var image = Image.FromFile(path))
                {
                    if ((long)image.Width * image.Height > 32000000) return null;
                    if(string.Equals(Path.GetDirectoryName(path),PageArtwork.DirectoryPath,StringComparison.OrdinalIgnoreCase)) {
                        var setting=Get("ArtStyle."+Path.GetFileNameWithoutExtension(path));
                        var bounds=setting==""?PictureStyle.LegacyBounds((Bitmap)image):new Rectangle(0,0,image.Width,image.Height);
                        double fit=Math.Min(1,max/(double)Math.Max(bounds.Width,bounds.Height));
                        var saved=new Bitmap(Math.Max(1,(int)(bounds.Width*fit)),Math.Max(1,(int)(bounds.Height*fit)));
                        using(var g=Graphics.FromImage(saved))g.DrawImage(image,new Rectangle(0,0,saved.Width,saved.Height),bounds,GraphicsUnit.Pixel);
                        saved.Tag=PictureStyle.Parse(setting);
                        return saved;
                    }
                    double scale = Math.Min(1, max / (double)Math.Max(image.Width,image.Height));
                    return new Bitmap(image,Math.Max(1,(int)(image.Width*scale)),Math.Max(1,(int)(image.Height*scale)));
                }
            }
            catch (Exception) { return null; }
        }

        internal static string Saves(string root)
        {
            foreach (string name in new[]{"savedata","save","saves","userdata","www\\save","game\\saves"})
            {
                string dir = Path.Combine(root,name);
                if (Directory.Exists(dir)) return dir;
            }
            return root;
        }

        // Always publish into a new sibling. Never overwrite the live save or an earlier backup.
        internal static string Snapshot(string source,string parent,bool restore)
        {
            return CopyCore(source,parent,restore,null);
        }

        internal static string CopyDetected(SaveSearch.Match match,string parent)
        {
            return CopyCore(match.Folder,parent,false,match.SelectedFiles);
        }

        static string CopyCore(string source,string parent,bool restore,HashSet<string> selected)
        {
            source = Path.GetFullPath(source).TrimEnd('\\') + "\\";
            parent = Path.GetFullPath(parent).TrimEnd('\\') + "\\";
            if (parent.StartsWith(source,StringComparison.OrdinalIgnoreCase)) throw new IOException("请将目标选在来源文件夹之外。");
            string id = Guid.NewGuid().ToString("N");
            string staging = Path.Combine(parent,".save-" + id);
            string result = Path.Combine(parent,(restore ? "Restored-" : "Backup-") + DateTime.Now.ToString("yyyyMMdd-HHmmss-") + id.Substring(0,6));
            var files = new List<string>();
            var folders = new List<string>();
            var pending = new Stack<string>();
            pending.Push(source);
            long bytes = 0;
            while (pending.Count > 0)
            {
                string item = pending.Pop();
                FileAttributes tag = File.GetAttributes(item);
                if ((tag & FileAttributes.ReparsePoint) != 0) throw new IOException("存档不能包含链接。");
                if ((tag & FileAttributes.Directory) != 0)
                {
                    if (item.Length>source.Length) folders.Add(item.Substring(source.Length));
                    if (selected!=null) {
                        if (item==source) {
                            var children=new HashSet<string>(selected.Select(Path.GetDirectoryName)
                                .Where(n=>!string.IsNullOrEmpty(n)),StringComparer.OrdinalIgnoreCase);
                            if (children.Count>0)
                                foreach (string child in Directory.EnumerateDirectories(item))
                                    if (children.Contains(Path.GetFileName(child))) pending.Push(child);
                        }
                        foreach (string child in Directory.EnumerateFiles(item))
                            if (selected.Contains(child.Substring(source.Length))) pending.Push(child);
                    } else foreach (string child in Directory.EnumerateFileSystemEntries(item)) pending.Push(child);
                }
                else { files.Add(item); bytes = checked(bytes + new FileInfo(item).Length); }
            }
            if (selected!=null && !selected.SetEquals(files.Select(f=>f.Substring(source.Length))))
                throw new IOException("存档文件已变化，请重新识别。");
            if (files.Count == 0) throw new IOException("没有找到存档文件。");
            PublicTransfers.CheckSpace(parent,bytes);
            Directory.CreateDirectory(staging);
            try
            {
                foreach (string folder in folders) Directory.CreateDirectory(Path.Combine(staging,folder));
                foreach (string file in files)
                {
                    string target = Path.Combine(staging,file.Substring(source.Length));
                    Directory.CreateDirectory(Path.GetDirectoryName(target));
                    File.Copy(file,target,false);
                }
                Directory.Move(staging,result);
                return result;
            }
            finally { if (Directory.Exists(staging)) Directory.Delete(staging,true); }
        }

        internal static string Integrity(string folder, string index, bool create)
        {
            string root=Path.GetFullPath(folder).TrimEnd('\\')+"\\";
            if (Path.GetFullPath(index).StartsWith(root,StringComparison.OrdinalIgnoreCase))
                throw new IOException("请只选择游戏目录。");
            var pending=new Stack<string>();
            pending.Push(root);
            var current=new SortedDictionary<string,string>(StringComparer.OrdinalIgnoreCase);
            using (var hash=System.Security.Cryptography.SHA256.Create())
            {
                while (pending.Count>0)
                {
                    string path=pending.Pop();
                    var attrs=File.GetAttributes(path);
                    if ((attrs & FileAttributes.ReparsePoint)!=0) throw new IOException("校验目录不能包含链接。");
                    if ((attrs & FileAttributes.Directory)!=0)
                        foreach (string child in Directory.EnumerateFileSystemEntries(path)) pending.Push(child);
                    else using (var stream=File.OpenRead(path))
                        current.Add(path.Substring(root.Length), BitConverter.ToString(hash.ComputeHash(stream)));
                }
            }
            if (create)
            {
                if (current.Count==0) throw new IOException("目录中没有文件。");
                Directory.CreateDirectory(Path.GetDirectoryName(index));
                string tmp=index+Guid.NewGuid().ToString("N")+".tmp";
                try
                {
                    File.WriteAllLines(tmp,new[]{"#SHA256 "+current.Count}.Concat(current.Select(kv=>kv.Value+"|"+kv.Key)));
                    if (File.Exists(index)) File.Replace(tmp,index,null); else File.Move(tmp,index);
                }
                finally { if (File.Exists(tmp)) File.Delete(tmp); }
                return "已保存 "+current.Count+" 个文件的 SHA-256 清单。";
            }
            int missing=0, changed=0;
            var report=new List<string>();
            int expected=-1;
            const string damaged="文件清单损坏，无法可靠核对。请确认游戏完整后重新保存清单。";
            var seen=new HashSet<string>(StringComparer.OrdinalIgnoreCase);
            foreach (string line in File.ReadLines(index))
            {
                if (line.StartsWith("#SHA256 ",StringComparison.Ordinal) && expected<0 && seen.Count==0)
                {
                    if (!int.TryParse(line.Substring(8),out expected) || expected<=0) throw new InvalidDataException(damaged);
                    continue;
                }
                string[] kv=line.Split('|');
                if (kv.Length!=2 || kv[1].Length==0 || !seen.Add(kv[1]) ||
                    !System.Text.RegularExpressions.Regex.IsMatch(kv[0],@"^[A-F0-9]{2}(-[A-F0-9]{2}){31}$"))
                    throw new InvalidDataException(damaged);
                string actual;
                if (!current.TryGetValue(kv[1],out actual)) { missing++; if (report.Count<10) report.Add("缺失  "+kv[1]); }
                else if (actual!=kv[0]) { changed++; if (report.Count<10) report.Add("变化  "+kv[1]); }
                current.Remove(kv[1]);
            }
            if (seen.Count==0 || (expected>=0 && seen.Count!=expected)) throw new InvalidDataException(damaged);
            return "缺失 "+missing+" · 变化 "+changed+" · 新增 "+current.Count+"\n"+
                string.Join("\n",report.Concat(current.Keys.Take(10-report.Count).Select(k=>"新增  "+k)));
        }

        internal static string Components()
        {
            var lines = new List<string>();
            foreach (var arch in Environment.Is64BitOperatingSystem ? new[]{"System32","SysWOW64"} : new[]{"System32"})
            {
                string dir = Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.Windows),arch);
                lines.Add(arch + " · 系统文件检查");
                foreach (string pair in new[]{"DirectX 11|d3d11.dll","DirectX 9 扩展|d3dx9_43.dll","XAudio|XAudio2_7.dll",
                    "VC++ 2010|msvcr100.dll","VC++ 2013|msvcr120.dll","VC++ 2015–2022|vcruntime140.dll","VC++ 标准库|msvcp140.dll"})
                {
                    var fields = pair.Split('|');
                    lines.Add((File.Exists(Path.Combine(dir,fields[1])) ? "已找到  " : "未找到  ") + fields[0] + "   " + fields[1]);
                }
            }
            return string.Join("\n",lines) + "\n\n只检查系统目录，游戏也可能自带组件。未找到不代表必须安装。";
        }

        internal static string Diagnosis(string message)
        {
            string s = message.ToLowerInvariant();
            if (s.Contains("0xc000007b")) return "可能混用了 32 位和 64 位组件，请核对运行库架构。";
            if (s.Contains("0xc0000135")) return "可能缺少依赖库，请检查游戏说明和运行环境。";
            if (s.Contains("vcruntime") || s.Contains("msvcr") || s.Contains("msvcp")) return "日志涉及 VC++ 运行库，请检查对应版本。";
            if (s.Contains("d3d") || s.Contains("dxgi")) return "日志涉及图形组件，请检查显卡驱动和 DirectX。";
            if (s.Contains("0xc0000005")) return "出现内存访问异常，可先验证游戏文件并检查兼容性。";
            return "无法确定原因，请核对文件完整性、运行库和安装路径。";
        }

        internal static string Crashes(string root)
        {
            var hits = new List<string>();
            string prefix = Path.GetFullPath(root).TrimEnd('\\') + "\\";
            using (var log = new EventLog("Application"))
            {
                int count = log.Entries.Count;
                for (int i=count-1; i>=Math.Max(0,count-1500) && hits.Count<3; i--)
                {
                    EventLogEntry e = log.Entries[i];
                    long id = e.InstanceId & 65535;
                    if (id != 1000 && id != 1001 && id != 1026) continue;
                    string msg = e.Message;
                    if (msg.IndexOf(prefix,StringComparison.OrdinalIgnoreCase)<0) continue;
                    hits.Add(e.TimeGenerated + "  " + e.Source + "\n" + Diagnosis(msg) + "\n" +
                        msg.Substring(0, Math.Min(msg.Length,450)));
                }
            }
            return hits.Count == 0 ? "最近 1500 条应用日志中未找到包含此目录的崩溃记录。" : string.Join("\n\n",hits);
        }

        internal static void ShellMenu(bool add) { ConfigureMenu(Registry.CurrentUser, add); }

        internal static void ConfigureMenu(RegistryKey user,bool add)
        {
            const string root = @"Software\Classes\*\shell\DirectUnzipPublic";
            if (!add) { user.DeleteSubKeyTree(root,false); return; }
            using (var menu = user.CreateSubKey(root))
            {
                menu.SetValue("", "用解读解压到当前目录");
                menu.SetValue("Icon", "\"" + Application.ExecutablePath + "\"");
                using (var command = menu.CreateSubKey("command"))
                    command.SetValue("", "\"" + Application.ExecutablePath + "\" --extract \"%1\"");
            }
        }

        internal static void ClearEngines(string temp)
        {
            foreach (var dir in new DirectoryInfo(temp).EnumerateDirectories("directunzip-7z-*"))
            {
                if (!System.Text.RegularExpressions.Regex.IsMatch(dir.Name,"^directunzip-7z-[a-f0-9]{32}$") ||
                    dir.LastWriteTimeUtc>DateTime.UtcNow.AddDays(-1) || (dir.Attributes&FileAttributes.ReparsePoint)!=0) continue;
                try {
                    foreach (string name in new[]{"7z.exe","7z.dll"}) File.Delete(Path.Combine(dir.FullName,name));
                    dir.Delete(false);
                } catch (IOException) { }
                catch (UnauthorizedAccessException) { }
            }
        }

        internal static int Scan(string path)
        {
            string scanner = Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.ProgramFiles),
                @"Windows Defender\MpCmdRun.exe");
            if (!File.Exists(scanner)) throw new IOException("未找到 Microsoft Defender 命令行工具。");
            using (var process = Process.Start(new ProcessStartInfo(scanner,"-Scan -ScanType 3 -File \"" + path + "\"")
                { UseShellExecute=false, CreateNoWindow=true, WorkingDirectory=Path.GetDirectoryName(scanner) }))
            {
                process.WaitForExit();
                return process.ExitCode;
            }
        }
    }
}
