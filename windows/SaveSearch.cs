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
            internal bool FilesOnly;
            internal HashSet<string> BgiFiles;
            internal int Score;
            public override string ToString() { return Evidence+"    "+Folder; }
        }
        static readonly Regex FolderName = Pattern(@"^(?:saves?|save[ _-]?data|save[ _-]?games?|saved[ _-]?games?|userdata|存档|存檔|セーブ(?:データ)?)$");
        static readonly Regex Slot = Pattern(@"^(?:.+[.](?:sav|save|rpgsave|rmmzsave|ksd|lsd|ess|sl2)|save[0-9]+[.](?:rxdata|rvdata2?)|(?:save|slot|autosave|quicksave)[ _-]?[0-9]*[.](?:dat|bin|json)|persistent)$");
        static readonly Regex Data = Pattern(@"[.](?:dat|bin|json|db|ini|data|slt|xml|bak)$");
        static readonly Regex GenericTitle = Pattern(@"^(?:games?|game[0-9]+|data|main|play|start|setup|install|unins.*|launcher|config|update|www|demo|游戏|新建文件夹)$");
        static readonly Regex Ignore = Pattern(@"^(?:backup(?:-.*)?|backups|restored-.*|[.]save-.*|[.]git|cache|node_modules|logs?|temp|备份)$");
        static Regex Pattern(string text) { return new Regex(text,RegexOptions.IgnoreCase|RegexOptions.CultureInvariant); }
        internal static bool IsSlot(string name) { return Slot.IsMatch(name); }

        internal readonly List<Match> Results = new List<Match>();
        internal bool Partial;
        readonly HashSet<string> visited=new HashSet<string>(StringComparer.OrdinalIgnoreCase);

        internal static SaveSearch Find(string path)
        {
            string profile=Environment.GetFolderPath(Environment.SpecialFolder.UserProfile);
            string docs=Environment.GetFolderPath(Environment.SpecialFolder.MyDocuments);
            string roaming=Environment.GetFolderPath(Environment.SpecialFolder.ApplicationData);
            return Scan(path,new[]{Path.Combine(profile,"Saved Games"), Path.Combine(docs,"My Games"),
                docs, Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData),
                roaming, Path.Combine(roaming,"RenPy")});
        }

        // Only descend into matching titles in shared locations. Never accept an executable
        // or folder name from the game as a path to open elsewhere.
        internal static SaveSearch Scan(string path,string[] locations)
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
                    foreach (var child in parent.EnumerateDirectories())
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
            search.Results.Sort((a,b)=>a.Score!=b.Score ? b.Score.CompareTo(a.Score) :
                StringComparer.OrdinalIgnoreCase.Compare(a.Folder,b.Folder));
            return search;
        }

        static void AddTitle(HashSet<string> titles,string name)
        {
            if (name.Length>=2 && !GenericTitle.IsMatch(name) && !FolderName.IsMatch(name) && !Ignore.IsMatch(name))
                titles.Add(name);
        }

        void Walk(DirectoryInfo root,HashSet<string> titles,int limit,int remaining)
        {
            // Link only databases seen inside this scan to their direct UserData child.
            var databases=new Dictionary<string,string>(StringComparer.OrdinalIgnoreCase);
            var pending=new Queue<Tuple<DirectoryInfo,int>>();
            pending.Enqueue(Tuple.Create(root,0));
            while (pending.Count!=0)
            {
                var item=pending.Dequeue();
                var dir=item.Item1;
                if (!visited.Add(dir.FullName)) continue;
                int slots=0,data=0;
                bool named=FolderName.IsMatch(dir.Name);
                bool userData=dir.Name.Equals("UserData",StringComparison.OrdinalIgnoreCase);
                var sud=new List<string>();
                try {
                    if ((dir.Attributes & FileAttributes.ReparsePoint)!=0) continue;
                    foreach (var entry in dir.EnumerateFileSystemInfos())
                    {
                        if (--remaining<0) { Partial=true; return; }
                        if ((entry.Attributes & FileAttributes.ReparsePoint)!=0) continue;
                        var child=entry as DirectoryInfo;
                        if (child!=null)
                        {
                            if (Ignore.IsMatch(child.Name)) continue;
                            if (item.Item2>=5 || --limit<=0) { Partial=true; continue; }
                            pending.Enqueue(Tuple.Create(child,item.Item2+1));
                        }
                        else if (entry.Name.Equals("BGI.gdb",StringComparison.OrdinalIgnoreCase))
                            databases[dir.FullName.TrimEnd(Path.DirectorySeparatorChar)]=entry.Name;
                        else if (userData && entry.Extension.Equals(".sud",StringComparison.OrdinalIgnoreCase))
                            sud.Add(entry.Name);
                        else if (IsSlot(entry.Name)) slots++;
                        else if (named && Data.IsMatch(entry.Name)) data++;
                        else if (item.Item2==0 && titles!=null && titles.Count<12 &&
                            entry.Extension.Equals(".exe",StringComparison.OrdinalIgnoreCase))
                            AddTitle(titles,Path.GetFileNameWithoutExtension(entry.Name));
                    }
                } catch (IOException) { Partial=true; continue; }
                  catch (UnauthorizedAccessException) { Partial=true; continue; }
                if (userData && sud.Count>0)
                {
                    string database;
                    bool paired=databases.TryGetValue(dir.Parent.FullName,out database);
                    var files=new HashSet<string>(StringComparer.OrdinalIgnoreCase);
                    if (paired) files.Add(database);
                    foreach (string slot in sud) files.Add(paired ? Path.Combine(dir.Name,slot) : slot);
                    Results.Add(new Match {
                        Folder=paired ? dir.Parent.FullName : dir.FullName, FilesOnly=true, BgiFiles=files,
                        Score=paired ? 210 : 200,
                        Evidence="BGI · "+(paired ? "BGI.gdb + UserData/" : "")+"*.sud（"+sud.Count+" 个）"
                    });
                    if (slots==0) continue;
                }
                if (slots+data==0) continue;
                Results.Add(new Match { Folder=dir.FullName, FilesOnly=!named,
                    Score=(slots>0?100:0)+(named?10:0)+Math.Min(slots,9),
                    Evidence=(slots>0?"存档特征 "+slots+" 个":"疑似存档 · 数据文件 "+data+" 个")+
                        (named?" · 整个目录":" · 仅匹配文件") });
            }
        }
    }
}
