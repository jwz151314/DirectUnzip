using System;
using System.Collections.Generic;
using System.IO;
using System.Linq;
using System.Text;
using System.Text.RegularExpressions;

namespace DirectUnzip
{
    // Observe only metadata inside the same bounded walk as the format detector.
    internal sealed class SaveHints
    {
        static readonly StringComparer Case=StringComparer.OrdinalIgnoreCase;
        static readonly Regex Ignore=new Regex(@"(?:^\.|(?:^|[._-])(?:cache|crash|debug|trace|log|temp|telemetry)(?:[._0-9-]|$)|[.](?:exe|com|dll|msi|apk|bat|cmd|ps1|vbs|lnk|url|scr|sh|so|jar|js|py|rpyc?|ks|tjs|html?|log|tmp|dmp|img|md|txt|cfg|ini|xml|cfu|int|hvl|lst|sig|key|map|idx|css|csv|binlog|shader|mesh|class|dex|otf|lock|pdb|bak|old|part|zip|rar|7z|pak|arc|xp3|rpa|pck|png|jpe?g|webp|gif|bmp|mp[34]|wav|ogg|avi|mkv|g00|gan|nwa|ovk|omv|ttf|assets|uasset|rvdata2?|rxdata)$)",RegexOptions.IgnoreCase|RegexOptions.CultureInvariant);
        static readonly Regex Hint=new Regex(@"save|slot|progress|checkpoint|record|profile|存档|存檔|セーブ|进度|進度",RegexOptions.IgnoreCase|RegexOptions.CultureInvariant);
        static readonly Regex Number=new Regex(@"[0-9]+(?=(?:[.][a-zA-Z_][^.]*|)$)");
        static readonly Regex SaveData=new Regex(@"^(?:save|slot)[_-]?[0-9]+[.](?:rxdata|rvdata2?|txt|cfg|ini|xml)$");
        static readonly Regex Assets=new Regex(@"^(?:assets?|images?|audio|bgm|mov|video|movies?|textures?|fonts?|scripts?|resources?|maps?|wwwroot|shadercache|_?redist)$",RegexOptions.IgnoreCase);
        internal sealed class Stamp { internal long Bytes, Time; }
        readonly Dictionary<string,Dictionary<string,Stamp>> folders=new Dictionary<string,Dictionary<string,Stamp>>(Case);
        readonly SortedSet<string> engines=new SortedSet<string>();
        internal string Engine { get { return string.Join("、",engines.Take(3)); } }
        internal string Preference;
        internal bool Compared;
        static string Family(string name) { return Number.Replace(name.ToLowerInvariant(),"#"); }
        static string Id(string name)
        {
            using(var hash=System.Security.Cryptography.SHA256.Create())
                return Convert.ToBase64String(hash.ComputeHash(Encoding.UTF8.GetBytes(name)));
        }
        internal static string Key(string root) { return "SaveHint."+Id(Path.GetFullPath(root).TrimEnd('\\').ToUpperInvariant()); }
        static string DirectoryId(string dir) { return Id(dir.TrimEnd('\\').ToUpperInvariant()); }
        internal static string Remember(SaveSearch.Match hit)
        {
            string id=DirectoryId(hit.Folder);
            if (!hit.Inferred) return id+"|known";
            var patterns=hit.SelectedFiles.Select(Family).Distinct().Take(129).ToArray();
            if (patterns.Length>128) throw new IOException("文件种类过多，请缩小检测目录。");
            return id+"|"+string.Join("|",patterns.Select(Id));
        }

        internal void Observe(string folder,FileInfo file)
        {
            string name=file.Name.ToLowerInvariant();
            if (name=="unityplayer.dll" || name=="globalgamemanagers") engines.Add("Unity");
            else if (name=="bgi.exe" || name=="bgi.hvl") engines.Add("BGI");
            else if (name=="siglusengine.exe" || name=="scene.pck") engines.Add("Siglus");
            else if (name.EndsWith(".xp3")) engines.Add("吉里吉里");
            else if (name.EndsWith(".rpa") || name.EndsWith(".rpy")) engines.Add("Ren'Py");
            else if (name=="project.godot" || name.EndsWith(".godot")) engines.Add("Godot");
            else if (name.EndsWith(".uproject") || name.EndsWith("-win64-shipping.exe")) engines.Add("Unreal");
            else if (name=="rpg_rt.exe" || name=="rpg_core.js" || name=="rmmz_core.js") engines.Add("RPG Maker");
            else if (name=="nscript.dat" || name=="onscripter.exe") engines.Add("NScripter");
            if (name=="savecheck" || (Ignore.IsMatch(name) && !SaveData.IsMatch(name)) || file.Length>128L*1024*1024 || file.Length==0) return;
            string dir=folder.TrimEnd('\\');
            if (dir.Split('\\').Any(p=>Assets.IsMatch(p))) return;
            Dictionary<string,Stamp> group;
            if (!folders.TryGetValue(dir,out group)) folders.Add(dir,group=new Dictionary<string,Stamp>(Case));
            group[file.Name]=new Stamp { Bytes=file.Length, Time=file.LastWriteTimeUtc.Ticks };
        }

        static int Fresh(long ticks)
        {
            double days=(DateTime.UtcNow.Ticks-ticks)/(double)TimeSpan.TicksPerDay;
            return days<0 ? 0 : days<1 ? 8 : days<7 ? 5 : days<30 ? 2 : 0;
        }

        internal void Rank(List<SaveSearch.Match> results, SaveHints before, string memory)
        {
            Compared=before!=null;
            Preference=memory??"";
            var remembered=Preference.Split('|');
            var covered=new HashSet<string>(Case);
            var whole=new HashSet<string>(Case);
            var changed=new HashSet<string>(Case);
            if (Compared)
                foreach (var pair in folders)
                {
                    Dictionary<string,Stamp> old;
                    before.folders.TryGetValue(pair.Key,out old);
                    foreach (var file in pair.Value)
                    {
                        Stamp prior;
                        if (old==null || !old.TryGetValue(file.Key,out prior) ||
                            prior.Bytes!=file.Value.Bytes || prior.Time!=file.Value.Time)
                            changed.Add(Path.Combine(pair.Key,file.Key));
                    }
                }
            foreach (var hit in results.ToArray())
            {
                string dir=hit.Folder.TrimEnd('\\');
                Dictionary<string,Stamp> group;
                folders.TryGetValue(dir,out group);
                if (hit.SelectedFiles==null) whole.Add(dir);
                var paths=hit.SelectedFiles==null ? (group==null ? Enumerable.Empty<string>() : group.Keys.AsEnumerable()) : hit.SelectedFiles;
                int edits=0, fresh=0;
                foreach (string relative in paths)
                {
                    string path=Path.Combine(dir,relative);
                    if (changed.Contains(path)) edits++;
                    covered.Add(path);
                    Dictionary<string,Stamp> sub;
                    Stamp stamp;
                    if (folders.TryGetValue(Path.GetDirectoryName(path),out sub) &&
                        sub.TryGetValue(Path.GetFileName(path),out stamp)) fresh=Math.Max(fresh,Fresh(stamp.Time));
                }
                if (Compared && edits==0) { results.Remove(hit); continue; }
                hit.Score+=fresh;
                if (Compared) hit.Evidence="变化 "+edits+" 个 · "+hit.Evidence;
                if (remembered.Length==2 && remembered[1]=="known" && remembered[0]==DirectoryId(dir))
                { hit.Score+=500; hit.Evidence="已记住 · "+hit.Evidence; }
            }
            foreach (var pair in folders)
            {
                string dir=pair.Key;
                if (whole.Contains(dir)) continue;
                bool learned=remembered.Length>1 && remembered[0]==DirectoryId(dir) && remembered[1]!="known";
                var candidates=new HashSet<string>(Case);
                int score=0;
                var confirmed=new HashSet<string>(Case);
                foreach (var series in pair.Value.Where(f=>!covered.Contains(Path.Combine(dir,f.Key))).GroupBy(f=>Family(f.Key)))
                {
                    var files=series.ToArray();
                    bool known=learned && remembered.Contains(Id(series.Key));
                    bool numbered=series.Key.Contains("#") && files.Length>=2 && files.Length<=128 &&
                        files.Max(f=>f.Value.Bytes)<=Math.Max(4096,files.Min(f=>f.Value.Bytes)*16);
                    bool hint=Hint.IsMatch(series.Key) || Hint.IsMatch(Path.GetFileName(dir));
                    int fresh=Fresh(files.Max(f=>f.Value.Time));
                    int weight=(hint?35:0)+(numbered?28:0)+fresh+(engines.Count!=0?4:0);
                    if (!Compared && !known && !(hint && (numbered || Number.IsMatch(files[0].Key)) ||
                        numbered && files.Length<=32 && fresh>0 && engines.Count>0 &&
                        files.Any(f=>f.Value.Time!=files[0].Value.Time))) continue;
                    foreach (var file in files)
                    {
                        if (Compared && !changed.Contains(Path.Combine(dir,file.Key))) continue;
                        candidates.Add(file.Key);
                        score=Math.Max(score,weight);
                        if (known) confirmed.Add(file.Key);
                    }
                }
                if (candidates.Count==0) continue;
                // Never expand a remembered selection with unrelated guesses.
                bool reused=confirmed.Count>0;
                if (reused && !Compared) candidates=confirmed;
                results.Add(new SaveSearch.Match {Folder=dir, FilesOnly=true, SelectedFiles=candidates, Inferred=true,
                    Score=score+(Compared?160:0)+(reused?500:0),
                    Evidence=(reused?"已记住 · ":"")+(Compared?"新增或修改":score>=60?"编号相近 · 疑似存档":"疑似存档")+
                        " "+candidates.Count+" 个 · 仅匹配文件" });
            }
        }
    }
}
