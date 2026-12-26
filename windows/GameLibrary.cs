using System;
using System.IO;
using System.Linq;
using System.Drawing;
using System.Diagnostics;
using System.Windows.Forms;
using System.Collections.Generic;
using System.Threading.Tasks;

namespace DirectUnzip
{
    internal static class GameLibrary
    {
        internal static string Key(string root,string name) { return name+"."+SaveHints.Key(root); }
        internal static string Title(string root)
        {
            string alias=GameTools.Get(Key(root,"Alias"));
            return string.IsNullOrWhiteSpace(alias) ? new DirectoryInfo(root).Name : alias;
        }
        internal static string Cover(string root)
        {
            foreach (string stem in new[]{"cover","folder","poster","title","icon"})
                foreach (string ext in new[]{".png",".jpg",".jpeg",".webp"}) {
                    string path=Path.Combine(root,stem+ext);
                    if (File.Exists(path) && (File.GetAttributes(path)&FileAttributes.ReparsePoint)==0) return path;
                }
            return "";
        }

        internal static bool Local(string path)
        {
            return !string.IsNullOrEmpty(path) && Path.IsPathRooted(path) && !Path.GetFullPath(path).StartsWith(@"\\")
                && new DriveInfo(Path.GetPathRoot(Path.GetFullPath(path))).DriveType!=DriveType.Network;
        }

        internal static void Validate(string root,string exe)
        {
            if (!Local(root) || !Local(exe) || !File.Exists(exe) || !Path.GetExtension(exe).Equals(".exe",StringComparison.OrdinalIgnoreCase)
                || !Path.GetFullPath(exe).StartsWith(Path.GetFullPath(root).TrimEnd('\\')+"\\",StringComparison.OrdinalIgnoreCase))
                throw new IOException("请在游戏目录内选择本机可信的 EXE。");
            for (string p=Path.GetFullPath(exe);p!=null;p=Path.GetDirectoryName(p))
                if ((File.GetAttributes(p)&FileAttributes.ReparsePoint)!=0)
                    throw new IOException("启动路径不能包含链接。");
        }

        internal sealed class Inventory {
            internal readonly SortedDictionary<string,string> Games=new SortedDictionary<string,string>(StringComparer.OrdinalIgnoreCase);
            internal readonly SortedDictionary<string,List<string>> Matches=new SortedDictionary<string,List<string>>(StringComparer.OrdinalIgnoreCase);
            internal bool Partial;
        }
        static bool SkipFolder(string name)
        {
            return name.StartsWith(".") || name.EndsWith("_data") || name.StartsWith("backup-") ||
                name.StartsWith("restored-") || name.Contains("补丁") || name.EndsWith("备份") ||
                new[]{"redist","_commonredist","plugins","savedata","userdata","cache","saves","patch","patches",
                    "backup","backups","winrar","bandizip","7-zip","redist64","_redist","prerequisites","directx","vc_redist","tools","support","utilities","uninstall","crashreporter"}.Contains(name);
        }
        static int Rank(string name)
        {
            return System.Text.RegularExpressions.Regex.IsMatch(name,
                @"^(?:bandizip|winrar|unrar|rar[.]|7z(?:g|fm)?[.]|unitycrashhandler|unitybugreporter|crashpad|ue4prereq|dotnet|dxwebsetup|uninstall|unwise|readme|repair|register|regsvr|helper|vc[_-]?redist|卸载|修复工具)|(?:patch[0-9_.-]|_crack[.]|[_. -](?:config|setup|update|uninstall|updater|crashreporter|editor|helper)[.])",
                System.Text.RegularExpressions.RegexOptions.IgnoreCase) ? -1 : GamePlan.Rank(name);
        }
        // Stop at the first directory level containing launchers for one game.
        // Batch discovery still visits every eligible directory.
        internal static string[] Detect(string root)
        {
            var found=Search(root,true);
            return found.Matches.Values.SelectMany(list=>list).OrderBy(s=>s,StringComparer.OrdinalIgnoreCase).ToArray();
        }
        internal static string Suggest(string root)
        {
            string[] matches=Detect(root);
            return matches.Length==1 ? matches[0].Substring(Path.GetFullPath(root).TrimEnd('\\').Length+1) : "";
        }
        // Scan off the UI thread, then merge with the latest user edits on the UI thread.
        internal static async Task<int> ImportExtracted(string result)
        {
            try {
                if(string.IsNullOrEmpty(result) || GameTools.Get("ImportGames")=="0")return 0;
                var found=await Task.Run(()=>Scan(result));
                if(found.Games.Count==0)return 0;
                var rows=GameTools.Get("Library").Split('\n').Where(s=>s.Length>0).ToList();
                var known=new HashSet<string>(rows.Select(s=>s.Split('|')[0]),StringComparer.OrdinalIgnoreCase);
                int count=0;
                foreach(var item in found.Games) {
                    if(!known.Add(item.Key))continue;
                    RecordDetection(item.Key,found.Matches[item.Key]);
                    rows.Add(item.Key+"|"+Cover(item.Key));
                    count++;
                }
                if(count>0)GameTools.Set("Library",string.Join("\n",rows));
                return count;
            } catch(Exception) { return 0; } // Library failure must not invalidate extracted files.
        }
        internal static Inventory Scan(string root) { return Search(root,false); }
        static Inventory Search(string root,bool single)
        {
            if (!Local(root)) throw new IOException("请选择本机游戏文件夹。");
            var found=new Inventory();
            int level=Int32.MaxValue;
            var queue=new Queue<KeyValuePair<string,int>>();
            queue.Enqueue(new KeyValuePair<string,int>(root,0));
            int remaining=25000,folders=1;
            while (queue.Count>0 && remaining>=0)
            {
                var next=queue.Dequeue();
                if (single && next.Value>level) break;
                try {
                    var dir=new DirectoryInfo(next.Key);
                    if ((dir.Attributes&FileAttributes.ReparsePoint)!=0) continue;
                    int best=-1;
                    foreach (var entry in dir.EnumerateFileSystemInfos()) {
                        if (--remaining<0) { found.Partial=true; break; }
                        if ((entry.Attributes&FileAttributes.ReparsePoint)!=0) continue;
                        if (entry is DirectoryInfo) {
                            string name=entry.Name.ToLowerInvariant();
                            if (SkipFolder(name)) continue;
                            if (next.Value>=7 || folders>=512) { found.Partial=true; continue; }
                            queue.Enqueue(new KeyValuePair<string,int>(entry.FullName,next.Value+1));
                            folders++;
                        } else if (entry.Extension.Equals(".exe",StringComparison.OrdinalIgnoreCase)) {
                            int score=Rank(entry.Name);
                            if (score<0) continue;
                            if (string.Equals(Path.GetFileNameWithoutExtension(entry.Name),dir.Name,StringComparison.OrdinalIgnoreCase)) score+=20;
                            if (score>best) {
                                best=score;
                                level=next.Value;
                                found.Matches[dir.FullName]=new List<string>();
                                found.Games[dir.FullName]=entry.FullName;
                            }
                            if (score==best) found.Matches[dir.FullName].Add(entry.FullName);
                        }
                    }
                } catch (Exception e) {
                    if (!(e is IOException || e is UnauthorizedAccessException)) throw;
                    found.Partial=true;
                }
            }
            return found;
        }
        internal static string ProgramFor(string root)
        {
            foreach (string name in new[]{"Program","Detected"}) {
                string file=GameTools.Get(Key(root,name));
                if (file=="") continue;
                try { Validate(root,file); return file; }
                catch (IOException) { }
                catch (UnauthorizedAccessException) { }
            }
            return "";
        }

        internal static void RecordDetection(string root,IList<string> matches)
        {
            string file=matches.Count==1 ? matches[0] : "";
            if (file!="") Validate(root,file);
            GameTools.Set(Key(root,"Detected"),file);
        }

        internal static string Duration(long seconds)
        {
            return seconds/3600+" 小时 "+seconds/60%60+" 分 "+seconds%60+" 秒";
        }
        internal static long Played(string root)
        {
            long seconds;
            return long.TryParse(GameTools.Get(Key(root,"Played")),out seconds) ? Math.Max(0,seconds) : 0;
        }
        internal static string Scope(SaveSearch.Match hit)
        {
            return hit.Inferred?"inferred":hit.SelectedFiles==null?"folder":"group";
        }
        internal static SaveSearch.Match Remembered(SaveSearch scan,string memory)
        {
            if (scan.Partial || string.IsNullOrEmpty(memory)) throw new IOException("请先完整识别存档并点「记住位置」。");
            var hits=scan.Results.Where(h=>h.Score>=500 && SaveHints.Remember(h).Split('|').OrderBy(s=>s)
                .SequenceEqual(memory.Split('|').OrderBy(s=>s))).ToArray();
            if (hits.Length!=1) throw new IOException("未能唯一匹配已记住的存档，请重新确认位置。");
            return hits[0];
        }
        internal static string Backup(string root)
        {
            string target=GameTools.Get(Key(root,"AutoTarget"));
            if (target=="") return "";
            string memory=GameTools.Get(SaveHints.Key(root));
            var hit=Remembered(SaveSearch.Find(root),memory);
            if (!Directory.Exists(target) || GameTools.Get(Key(root,"AutoScope"))!=Scope(hit)+":"+memory)
                throw new IOException("存档范围或目标已变化，请重新设置退出备份。");
            string version=GameTools.CopyDetected(hit,target);
            Versions.Record(root,version,hit.Folder,hit.SelectedFiles==null);
            return version;
        }
    }

    internal sealed partial class GameShelf
    {
        string Summary(string root)
        {
            string file=GameLibrary.ProgramFor(root);
            string name=GameLibrary.Title(root);
            string entry=file=="" ? "未确定入口 · 点启动游戏重新查找" :
                (GameTools.Get(GameLibrary.Key(root,"Program"))==file ? "启动程序  " : "已识别  ")+
                file.Substring(Path.GetFullPath(root).TrimEnd('\\').Length+1);
            return name+"\r\n"+entry+"\r\n累计 "+GameLibrary.Duration(GameLibrary.Played(root))+"    ·    退出备份"+
                (GameTools.Get(GameLibrary.Key(root,"AutoTarget"))==""?"未开启":"已开启")+"\r\n"+root;
        }
        async Task Discover()
        {
            string folder=Pick("选择游戏总目录，只扫描文件名，不会启动程序。",Tag as string);
            if (folder==null) return;
            info.Text="正在查找游戏…";
            var found=await Task.Run(()=>GameLibrary.Scan(folder));
            var rows=found.Games.Where(g=>!paths.Contains(g.Key,StringComparer.OrdinalIgnoreCase)).ToArray();
            string note=found.Partial?"（部分目录未扫描）":"";
            info.Text="发现 "+rows.Length+" 个新候选"+note;
            if (rows.Length==0) return;
            using (var dialog=new Form {Text="勾选要添加的游戏 · 不会启动程序"+note,ClientSize=new Size(660,385),
                StartPosition=FormStartPosition.CenterParent,Font=Font,BackColor=AppTheme.Canvas,MinimumSize=new Size(400,260)}) {
                var list=new CheckedListBox {Dock=DockStyle.Fill,CheckOnClick=true,HorizontalScrollbar=true,
                    BackColor=AppTheme.Field,ForeColor=AppTheme.Ink,IntegralHeight=false};
                foreach (var row in rows) list.Items.Add(new DirectoryInfo(row.Key).Name+"    "+
                    (found.Matches[row.Key].Count==1 ? row.Value : "多个启动程序 · "+row.Key),true);
                var ok=new ActionButton {Text="添加勾选项",DialogResult=DialogResult.OK,Dock=DockStyle.Bottom,Height=46};
                AppTheme.StyleButton(ok,true);
                dialog.Controls.Add(list); dialog.Controls.Add(ok);
                if (dialog.ShowDialog(this)!=DialogResult.OK) return;
                foreach (int index in list.CheckedIndices) {
                    GameLibrary.RecordDetection(rows[index].Key,found.Matches[rows[index].Key]);
                    paths.Add(rows[index].Key);
                    covers.Add(GameLibrary.Cover(rows[index].Key));
                }
                RefreshShelf(true);
                if (list.CheckedIndices.Count>0) SelectGame(paths.Count-list.CheckedIndices.Count);
            }
        }
        void SelectGame(int index)
        {
            if(index<0 || index>=paths.Count) return;
            shelf.Items[index].Selected=true;
            shelf.Items[index].Focused=true;
            shelf.Items[index].EnsureVisible();
            info.Text=Summary(paths[index]);
        }

        async Task AddFolder(string root,bool start)
        {
            int index=paths.FindIndex(p=>String.Equals(root,p,StringComparison.OrdinalIgnoreCase));
            int found=-1;
            if (index<0) {
                info.Text="正在识别游戏启动程序…";
                string[] matches=await Task.Run(()=>GameLibrary.Detect(root));
                found=matches.Length;
                GameLibrary.RecordDetection(root,matches);
                paths.Add(root);
                covers.Add(GameLibrary.Cover(root));
                RefreshShelf(true);
                index=paths.Count-1;
            }
            SelectGame(index);
            if (found>1) info.Text="发现 "+found+" 个启动程序，点「启动游戏」确认。\r\n"+root;
            if (found==0) info.Text="未找到启动程序，可点「设置启动程序」手动指定。\r\n"+root;
            if (start && found!=0) await Play(paths[index]);
        }

        async Task<string> Identify(string root)
        {
            info.Text="正在查找启动程序…";
            var matches=await Task.Run(()=>GameLibrary.Detect(root));
            if(matches.Length==0) {
                info.Text="没找到合适的 EXE。请检查游戏是否已解压完整，或点「设置启动程序」手动指定。\r\n"+root;
                return null;
            }
            string file=matches[0];
            if(matches.Length>1) {
                using(var dialog=new Form { Text="选择匹配的启动程序",StartPosition=FormStartPosition.CenterParent,
                    ClientSize=new Size(560,285),MinimumSize=new Size(400,225),Font=Font,BackColor=AppTheme.Canvas,Padding=new Padding(12) }) {
                    var list=new ListBox { Dock=DockStyle.Fill,IntegralHeight=false,HorizontalScrollbar=true,
                        BackColor=AppTheme.Field,ForeColor=AppTheme.Ink };
                    int prefix=Path.GetFullPath(root).TrimEnd('\\').Length+1;
                    foreach (string path in matches) list.Items.Add(path.Substring(prefix));
                    var ok=new ActionButton { Text="使用所选程序",Dock=DockStyle.Bottom,DialogResult=DialogResult.OK,Height=44,Enabled=false };
                    list.SelectedIndexChanged+=delegate { ok.Enabled=list.SelectedIndex>=0; };
                    AppTheme.StyleButton(ok,true);
                    dialog.Controls.Add(list);
                    dialog.Controls.Add(ok);
                    dialog.AcceptButton=ok;
                    if(dialog.ShowDialog(this)!=DialogResult.OK || list.SelectedIndex<0) {info.Text=Summary(root);return null;}
                    file=matches[list.SelectedIndex];
                }
            }
            GameLibrary.RecordDetection(root,new[]{file});
            GameTools.Set(GameLibrary.Key(root,"Program"),"");
            RefreshShelf(false);
            SelectGame(paths.IndexOf(root));
            return file;
        }

        string ChooseProgram(string root)
        {
            using (var d=new OpenFileDialog {InitialDirectory=root,Title="选择可信的游戏启动程序",Filter="游戏程序|*.exe"}) {
                d.FileName=GameLibrary.ProgramFor(root);
                if (d.ShowDialog(this)!=DialogResult.OK) return null;
                GameLibrary.Validate(root,d.FileName);
                GameTools.Set(GameLibrary.Key(root,"Program"),d.FileName);
                GameTools.Set(GameLibrary.Key(root,"Detected"),"");
                info.Text="已设置 "+d.FileName;
                return d.FileName;
            }
        }
        async Task AutoBackup(string root)
        {
            string key=GameLibrary.Key(root,"AutoTarget");
            if (GameTools.Get(key)!="") {
                if (MessageBox.Show(this,"当前目标："+GameTools.Get(key)+"\r\n关闭退出备份？已有备份会保留。","退出备份",MessageBoxButtons.YesNo)==DialogResult.Yes)
                    GameTools.Set(key,"");
            } else {
                string memory=GameTools.Get(SaveHints.Key(root));
                var hit=await Task.Run(()=>GameLibrary.Remembered(SaveSearch.Find(root),memory));
                if (MessageBox.Show(this,hit.ToString()+"\r\n每次从解读启动的程序结束后，按此范围新建一份未加密备份，不会自动清理。请确保所选程序就是游戏进程。","开启退出备份",MessageBoxButtons.OKCancel)!=DialogResult.OK) return;
                string parent=Pick("选择存档目录之外的备份位置","");
                if (parent==null) return;
                if ((parent.TrimEnd('\\')+"\\").StartsWith(hit.Folder.TrimEnd('\\')+"\\",StringComparison.OrdinalIgnoreCase))
                    throw new IOException("请选择存档目录之外的位置。");
                GameTools.Set(GameLibrary.Key(root,"AutoScope"),GameLibrary.Scope(hit)+":"+memory);
                GameTools.Set(key,parent);
            }
            info.Text=Summary(root);
        }
        async Task Play(string root)
        {
            string file=GameLibrary.ProgramFor(root);
            if (file=="") file=await Identify(root);
            if (file==null) return;
            bool first=GameTools.Get(GameLibrary.Key(root,"Program"))!=file;
            if(first && MessageBox.Show(this,"确认信任并启动此程序？\r\n\r\n"+file+
                "\r\n\r\n确认后下次可直接启动。可通过「设置启动程序」更改。","启动游戏",
                MessageBoxButtons.OKCancel,MessageBoxIcon.Question,MessageBoxDefaultButton.Button2)!=DialogResult.OK) return;
            GameLibrary.Validate(root,file);
            using (var process=Process.Start(new ProcessStartInfo(file) { WorkingDirectory=Path.GetDirectoryName(file), UseShellExecute=false }))
            using (var timer=new Timer {Interval=1000}) {
                if (first) GameTools.Set(GameLibrary.Key(root,"Program"),file);
                var watch=Stopwatch.StartNew();
                timer.Tick+=delegate { info.Text="游玩中 · "+Path.GetFileName(file)+"    "+GameLibrary.Duration(watch.ElapsedMilliseconds/1000)+"\r\n请保持解读打开，程序结束后自动结算。"; };
                timer.Start();
                playing=true;
                try {
                    while (!IsDisposed && !process.HasExited) await Task.Delay(250);
                }
                finally { playing=false; }
                if (IsDisposed) return;
                timer.Stop();
                GameTools.Set(GameLibrary.Key(root,"Played"),checked(GameLibrary.Played(root)+watch.ElapsedMilliseconds/1000).ToString());
            }
            UpdatePlayTime(paths.IndexOf(root));
            info.Text="游玩时长已记录，正在检查退出备份…";
            try {
                string output=await Task.Run(()=>GameLibrary.Backup(root));
                info.Text=Summary(root)+(output==""?"":"    备份完成 "+output);
            } catch (Exception e) {
                info.Text=Summary(root);
                throw new IOException("时长已记录，退出备份未完成。"+e.Message);
            }
        }
    }
}
