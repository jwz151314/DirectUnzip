using System;
using System.Collections.Generic;
using System.IO;
using System.Linq;
using System.Text.RegularExpressions;

namespace DirectUnzip
{
    internal sealed class GamePlan
    {
        internal string Prefix = "", Folder, Launcher;
        internal static bool Risky(string path)
        {
            return path.Length > 160 || Regex.IsMatch(path, @"[^A-Za-z0-9._:\\/\-]");
        }

        internal static int Rank(string path)
        {
            string name = path.Substring(path.LastIndexOf('/') + 1).ToLowerInvariant();
            if (!name.EndsWith(".exe") && !name.EndsWith(".apk")) return -1;
            if (Regex.IsMatch(name, @"^(unins|setup|install|redist|vcredist|vc_redist|dxsetup|config|setting|crash|update|patch|uninst|bhvc)|卸载|安装|补丁|配置")) return -1;
            int score = Regex.IsMatch(name, @"(^|[._\- ])(cn|chs|zh|sc)([._\- ]|$)|汉化|中文|简体") ? 100 : 0;
            if (Regex.IsMatch(name, @"^(game|start|launch|play|启动)")) score += 15;
            if (name.Contains("append") || name.Contains("extra")) score -= 10;
            return Math.Max(0, score + 30 - Math.Min(30, path.Count(c => c == '/')));
        }

        internal static GamePlan Create(ZipPackage archive, string stem, bool english, bool compact)
        {
            var plan = new GamePlan { Folder = stem };
            int best = -1;
            string common = null;
            foreach (var item in archive.Items)
            {
                string path = item.Name.Replace('\\', '/').TrimEnd('/');
                int split = path.LastIndexOf('/');
                string dir = item.Directory ? path : split < 0 ? "" : path.Substring(0, split);
                if (!item.Directory)
                {
                    int score = Rank(path);
                    if (score > best) { best = score; plan.Launcher = path; }
                }
                // Directory records also occur for parents of the actual payload.
                if (!item.Directory && compact) common = Shared(common, dir);
            }
            if (!string.IsNullOrEmpty(common))
            {
                foreach (var item in archive.Items.Where(i => i.Directory))
                {
                    string path = item.Name.Replace('\\','/').TrimEnd('/');
                    if (!common.StartsWith(path + "/", StringComparison.Ordinal)) common = Shared(common, path);
                }
                plan.Prefix = common;
                if (common.Length > 0) plan.Folder = common.Substring(common.LastIndexOf('/') + 1);
            }
            if (english)
            {
                string basis = plan.Launcher == null ? plan.Folder : Path.GetFileNameWithoutExtension(plan.Launcher);
                string slug = Regex.Replace(basis, @"[^a-zA-Z0-9]+", "_").Trim('_');
                plan.Folder = slug.Length == 0 ? "Game" : "Game_" + slug.Substring(0, Math.Min(slug.Length, 32));
            }
            return plan;
        }

        private static string Shared(string a, string b)
        {
            if (a == null || a == b) return b;
            int last = 0;
            for (int i = 0; i < Math.Min(a.Length,b.Length) && a[i] == b[i]; i++) if (a[i] == '/') last = i;
            if (a.StartsWith(b + "/", StringComparison.Ordinal)) return b;
            if (b.StartsWith(a + "/", StringComparison.Ordinal)) return a;
            return a.Substring(0,last);
        }

        internal string Relative(string name)
        {
            string path = name.Replace('\\','/').TrimEnd('/');
            if (Prefix.Length == 0) return path;
            if (Prefix == path || Prefix.StartsWith(path + "/", StringComparison.Ordinal)) return "";
            return path.Substring(Prefix.Length + 1);
        }
    }

    internal sealed class GameSettings
    {
        private static readonly string FileName = Path.Combine(PublicTransfers.Home, "organize.txt");
        internal static readonly string History = Path.Combine(PublicTransfers.Home, "history.txt");
        internal static GameSettings Current = Load();
        internal bool English, Compact, Remember = true;

        private static GameSettings Load()
        {
            try
            {
                string value = File.ReadAllText(FileName);
                if (value.Length == 3) return new GameSettings { English = value[0]=='1', Compact = value[1]=='1', Remember = value[2]=='1' };
            }
            catch (IOException) { }
            catch (UnauthorizedAccessException) { }
            return new GameSettings();
        }

        internal void Save()
        {
            Directory.CreateDirectory(PublicTransfers.Home);
            File.WriteAllText(FileName, (English?"1":"0") + (Compact?"1":"0") + (Remember?"1":"0"));
            Current = this;
        }

        internal static void Record(string source, string destination, string launcher)
        {
            if (!Current.Remember) return;
            try
            {
                string line = DateTime.Now.ToString("yyyy-MM-dd HH:mm") + "   " + Path.GetFileName(source)
                    + "   →   " + destination + (launcher == null ? "" : "   ·   可能的启动程序 " + launcher);
                Directory.CreateDirectory(PublicTransfers.Home);
                File.WriteAllLines(History, Prepend(line, File.Exists(History) ? File.ReadAllLines(History) : new string[0]));
            }
            catch (IOException) { }
            catch (UnauthorizedAccessException) { }
        }

        internal static string[] Prepend(string line, string[] older)
        {
            return new[] { Regex.Replace(line, @"[\r\n\t]", " ") }.Concat(older).Take(30).ToArray();
        }
    }
}
