using System;
using System.Collections.Generic;
using System.IO;
using System.Linq;
using System.Text.RegularExpressions;

namespace DirectUnzip
{
    internal sealed class SaveSearch
    {
        internal sealed class Match
        {
            internal string Folder, Evidence;
            internal bool FilesOnly, Inferred;
            internal HashSet<string> SelectedFiles;
            internal int Score;
            public override string ToString() { return Evidence+"    "+Folder; }
        }
        static readonly Regex OnsSlot=Pattern(@"^save[0-9]+[.]dat$");
        static readonly Regex FolderName = Pattern(@"^(?:saves?|save[ _-]?data|save[ _-]?games?|saved[ _-]?games?|userdata|存档|存檔|セーブ(?:データ)?)$");
        static readonly Regex Data = Pattern(@"[.](?:dat|bin|json|db|ini|data|slt|xml|bak)$");
        static readonly Regex GenericTitle = Pattern(@"^(?:games?|game[0-9]+|data|main|play|start|setup|install|unins.*|launcher|config|update|www|demo|游戏|新建文件夹)$");
        static readonly Regex Ignore = Pattern(@"^(?:backup(?:-.*)?|backups|restored-.*|[.]save-.*|[.]git|cache|node_modules|logs?|temp|备份|全[ _-]?(?:CG|ＣＧ)(?:存档|存檔|セーブ)?)$");
        static Regex Pattern(string text) { return new Regex(text,RegexOptions.IgnoreCase|RegexOptions.CultureInvariant); }
        static readonly Regex BgiDatabase=Pattern(@"^BGI[.][gks]db$");
        static readonly Regex BgiFolder=Pattern(@"^(?:UserData|SaveData)$");
        static readonly Regex KagPage=Pattern(@"^data_[0-9]+_[0-9]+[.]jpe?g$");

        // A standalone engine database need not mean that the player has saved any slots.
        // Accumulate only immediate children so a second installation keeps its own saves.
        sealed class BgiGroup
        {
            internal string Root;
            internal bool Engine;
            internal readonly List<string> Databases=new List<string>();
            internal readonly List<string> Slots=new List<string>();

            internal Match Candidate()
            {
                if (Slots.Count==0 && !Engine) return null;
                string db=string.Join("、",Databases.OrderBy(n=>n));
                string scope=Slots.Count==0 ? "仅数据库 "+db+"（未发现 .sud 槽位）" :
                    (db.Length==0 ? "" : db+" + ")+
                    string.Join("、",Slots.Select(n=>Path.GetDirectoryName(n)).Distinct()
                        .OrderBy(n=>n).Select(n=>string.IsNullOrEmpty(n) ? "*.sud" : n+"/*.sud"))+
                    "（"+Slots.Count+" 个）";
                return new Match {Folder=Root, FilesOnly=true, Score=Slots.Count==0 ? 40 : Databases.Count>0 ? 210 : 200,
                    Evidence="BGI · "+scope,
                    SelectedFiles=new HashSet<string>(Databases.Concat(Slots),StringComparer.OrdinalIgnoreCase)};
            }
        }

        sealed class Format
        {
            internal string Label;
            internal Regex Primary, Companion, Marker;
        }
        static readonly List<Format> Formats=LoadFormats();
        static List<Format> LoadFormats()
        {
            var formats=new List<Format>();
            using (var input=new StreamReader(typeof(SaveSearch).Assembly.GetManifestResourceStream("DirectUnzip.SaveFormats")))
            {
                string line;
                while ((line=input.ReadLine())!=null)
                {
                    if (line.Length==0 || line.StartsWith("#")) continue;
                    string[] row=line.Split(';');
                    formats.Add(new Format { Label=row[0], Primary=Pattern("^(?:"+row[1]+")$"),
                        Companion=row.Length>=3 ? Pattern("^(?:"+row[2]+")$") : null,
                        Marker=row.Length==4 ? Pattern("^(?:"+row[3]+")$") : null });
                }
            }
            return formats;
        }

        static HashSet<string> SelectFiles(List<string> names,out string label)
        {
            label=null;
            var selected=new HashSet<string>(StringComparer.OrdinalIgnoreCase);
            foreach (var format in Formats)
            {
                if (format.Marker!=null && !names.Any(n=>format.Marker.IsMatch(n))) continue;
                bool active=false;
                foreach (var name in names)
                    if (format.Primary.IsMatch(name)) { active=true; selected.Add(name); }
                if (!active) continue;
                if (label==null) label=format.Label;
                if (format.Companion!=null)
                    foreach (var name in names)
                        if (format.Companion.IsMatch(name)) selected.Add(name);
            }
            // Only include extension backups and script-extender sidecars for a matching slot.
            var known=new HashSet<string>(selected,StringComparer.OrdinalIgnoreCase);
            foreach (string name in names)
            {
                string stem=Path.GetFileNameWithoutExtension(name);
                switch (Path.GetExtension(name).ToLowerInvariant())
                {
                    case ".bak": if (known.Contains(stem)) selected.Add(name); break;
                    case ".skse": if (known.Contains(stem+".ess")) selected.Add(name); break;
                    case ".f4se": if (known.Contains(stem+".fos")) selected.Add(name); break;
                }
            }
            return selected;
        }

        internal readonly List<Match> Results = new List<Match>();
        internal bool Partial;
        internal readonly SaveHints Hints=new SaveHints();
        readonly HashSet<string> visited=new HashSet<string>(StringComparer.OrdinalIgnoreCase);

        internal static SaveSearch Find(string path) { return Detect(path,null); }

        internal static SaveSearch Detect(string path,SaveSearch before)
        {
            string profile=Environment.GetFolderPath(Environment.SpecialFolder.UserProfile);
            string docs=Environment.GetFolderPath(Environment.SpecialFolder.MyDocuments);
            string roaming=Environment.GetFolderPath(Environment.SpecialFolder.ApplicationData);
            return ScanWithHints(path,new[]{Path.Combine(profile,"Saved Games"), Path.Combine(docs,"My Games"),
                docs, Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData),
                roaming, Path.Combine(roaming,"RenPy"),Path.Combine(roaming,"Godot","app_userdata"),
                Path.Combine(profile,"AppData","LocalLow")},before,GameTools.Get(SaveHints.Key(path)));
        }

        // Only descend into matching titles in shared locations. Never accept an executable
        // or folder name from the game as a path to open elsewhere.
        internal static SaveSearch Scan(string path,string[] locations)
        {
            return ScanWithHints(path,locations,null,"");
        }

        internal static SaveSearch ScanWithHints(string path,string[] locations,SaveSearch before,string preference)
        {
            var search=new SaveSearch();
            var root=new DirectoryInfo(path);
            if (!root.Exists || root.Parent==null || (root.Attributes & FileAttributes.ReparsePoint)!=0)
                throw new IOException("请选择可访问的游戏文件夹，不能选择磁盘根目录或链接。");
            var titles=new HashSet<string>(StringComparer.OrdinalIgnoreCase);
            AddTitle(titles,root.Name);
            search.Walk(root,titles,512,25000);
            int remaining=6000, games=16;
            foreach (string location in locations)
            {
                if (titles.Count==0 || !Path.IsPathRooted(location) || !Directory.Exists(location)) continue;
                var parent=new DirectoryInfo(location);
                try {
                    if ((parent.Attributes & FileAttributes.ReparsePoint)!=0) continue;
                    foreach (var child in search.Products(parent))
                    {
                        if (--remaining<0 || games==0) { search.Partial=true; break; }
                        string title=child.Name;
                        if (parent.Name.Equals("RenPy",StringComparison.OrdinalIgnoreCase))
                            title=Regex.Replace(title,@"-\d{5,}$","");
                        if (!titles.Contains(title) || (child.Attributes & FileAttributes.ReparsePoint)!=0) continue;
                        games--;
                        search.Walk(child,null,96,4000);
                    }
                } catch (IOException) { search.Partial=true; }
                  catch (UnauthorizedAccessException) { search.Partial=true; }
            }
            search.Hints.Rank(search.Results,before==null ? null : before.Hints,preference);
            if (before!=null) search.Partial|=before.Partial;
            search.Results.Sort((a,b)=>a.Score!=b.Score ? b.Score.CompareTo(a.Score) :
                StringComparer.OrdinalIgnoreCase.Compare(a.Folder,b.Folder));
            return search;
        }

        // Unity products live under publisher folders. Enumerate one level of names,
        // and enter only matching products. Never follow publisher junctions.
        IEnumerable<DirectoryInfo> Products(DirectoryInfo location)
        {
            bool unity=location.Name.Equals("LocalLow",StringComparison.OrdinalIgnoreCase);
            int budget=3000;
            foreach (var child in location.EnumerateDirectories())
            {
                if (--budget<0) { Partial=true; yield break; }
                if (!unity) { yield return child; continue; }
                if ((child.Attributes & FileAttributes.ReparsePoint)!=0) continue;
                List<DirectoryInfo> products;
                try { products=child.EnumerateDirectories().Take(budget+1).ToList(); }
                catch (IOException) { Partial=true; continue; }
                catch (UnauthorizedAccessException) { Partial=true; continue; }
                foreach (var product in products)
                {
                    if (--budget<0) { Partial=true; yield break; }
                    yield return product;
                }
            }
        }

        static void AddTitle(HashSet<string> titles,string name)
        {
            if (name.Length>=2 && !GenericTitle.IsMatch(name) && !FolderName.IsMatch(name) && !Ignore.IsMatch(name))
                titles.Add(name);
        }

        void Walk(DirectoryInfo root,HashSet<string> titles,int limit,int remaining)
        {
            // Link only databases seen inside this scan to their direct UserData child.
            var ons=new Dictionary<string,Match>(StringComparer.OrdinalIgnoreCase);
            var databases=new Dictionary<string,BgiGroup>(StringComparer.OrdinalIgnoreCase);
            var pending=new Queue<Tuple<DirectoryInfo,int>>();
            pending.Enqueue(Tuple.Create(root,0));
            while (pending.Count!=0)
            {
                var item=pending.Dequeue();
                var dir=item.Item1;
                if (!visited.Add(dir.FullName)) continue;
                int data=0;
                var names=new List<string>();
                bool named=FolderName.IsMatch(dir.Name);
                bool slotFolder=BgiFolder.IsMatch(dir.Name);
                var bgi=new BgiGroup { Root=dir.FullName.TrimEnd(Path.DirectorySeparatorChar) };
                var sud=new List<string>();
                try {
                    if ((dir.Attributes & FileAttributes.ReparsePoint)!=0) continue;
                    foreach (var entry in dir.EnumerateFileSystemInfos())
                    {
                        if (--remaining<0) { Partial=true; break; }
                        if ((entry.Attributes & FileAttributes.ReparsePoint)!=0) continue;
                        var child=entry as DirectoryInfo;
                        if (child==null) Hints.Observe(dir.FullName,(FileInfo)entry);
                        if (child!=null)
                        {
                            if (Ignore.IsMatch(child.Name)) continue;
                            if (item.Item2==0 && titles!=null && titles.Count<12 &&
                                child.Name.EndsWith("_Data",StringComparison.OrdinalIgnoreCase) &&
                                (child.Attributes & FileAttributes.ReparsePoint)==0 &&
                                File.Exists(Path.Combine(dir.FullName,"UnityPlayer.dll")))
                                AddTitle(titles,child.Name.Substring(0,child.Name.Length-5));
                            if (item.Item2>=8 || --limit<=0) { Partial=true; continue; }
                            pending.Enqueue(Tuple.Create(child,item.Item2+1));
                        }
                        else if (BgiDatabase.IsMatch(entry.Name)) bgi.Databases.Add(entry.Name);
                        else if (entry.Name.Equals("BGI.hvl",StringComparison.OrdinalIgnoreCase) ||
                                 entry.Name.Equals("BGI.exe",StringComparison.OrdinalIgnoreCase)) bgi.Engine=true;
                        else if (slotFolder && entry.Extension.Equals(".sud",StringComparison.OrdinalIgnoreCase))
                            sud.Add(entry.Name);
                        else if (!entry.Extension.Equals(".exe",StringComparison.OrdinalIgnoreCase))
                        {
                            names.Add(entry.Name);
                            if (named && Data.IsMatch(entry.Name)) data++;
                        }
                        else if (item.Item2==0 && titles!=null && titles.Count<12 &&
                            entry.Extension.Equals(".exe",StringComparison.OrdinalIgnoreCase))
                            AddTitle(titles,Path.GetFileNameWithoutExtension(entry.Name));
                    }
                } catch (IOException) { Partial=true; continue; }
                  catch (UnauthorizedAccessException) { Partial=true; continue; }
                if (remaining<0) break;
                if (bgi.Databases.Count>0) databases[bgi.Root]=bgi;
                Match parent;
                if (dir.Name.Equals("sav",StringComparison.OrdinalIgnoreCase) &&
                    ons.TryGetValue(dir.Parent.FullName,out parent))
                {
                    int before=parent.SelectedFiles.Count;
                    names.RemoveAll(n=>OnsSlot.IsMatch(n) && parent.SelectedFiles.Add(Path.Combine(dir.Name,n)));
                    int added=parent.SelectedFiles.Count-before;
                    if (added>0) parent.Evidence+=" + sav/ "+added+" 个";
                }
                string label;
                var selected=SelectFiles(names,out label);
                int slots=selected.Count;
                if (sud.Count>0)
                {
                    BgiGroup owner;
                    if (databases.TryGetValue(dir.Parent.FullName,out owner))
                        foreach (var slot in sud) owner.Slots.Add(Path.Combine(dir.Name,slot));
                    else
                    {
                        var standalone=new BgiGroup {Root=dir.FullName};
                        standalone.Slots.AddRange(sud);
                        Results.Add(standalone.Candidate());
                    }
                    if (slots==0) continue;
                }
                if (slots+data==0) continue;
                if (label=="通用存档" && dir.Name.Equals("SaveGames",StringComparison.OrdinalIgnoreCase)
                    && dir.Parent.Name.Equals("Saved",StringComparison.OrdinalIgnoreCase)) label="Unreal / SAV";
                var match=new Match { Folder=dir.FullName, FilesOnly=!named, SelectedFiles=named ? null : selected,
                    Score=(slots>0?100:0)+(named?10:0)+Math.Min(slots,9),
                    Evidence=(slots>0?label+" · "+slots+" 个":"疑似存档 · 数据文件 "+data+" 个")+
                        (named?" · 整个目录":" · 仅匹配文件") };
                if (label=="吉里吉里 / KAG" && selected.Any(n=>KagPage.IsMatch(n))) match.Score+=30;
                if (!named && label=="ONScripter / NScripter") ons[dir.FullName.TrimEnd(Path.DirectorySeparatorChar)]=match;
                Results.Add(match);
            }
            foreach (var group in databases.Values)
            {
                var hit=group.Candidate();
                if (hit!=null) Results.Add(hit);
            }
        }
    }
}
