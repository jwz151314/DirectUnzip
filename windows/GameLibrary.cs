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
        internal static string Cover(string root)
        {
            foreach (string stem in new[]{"cover","folder","poster","title","icon"})
                foreach (string ext in new[]{".png",".jpg",".jpeg"}) {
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
            internal bool Partial;
        }
        static bool SkipFolder(string name)
        {
            return name.StartsWith(".") || name.EndsWith("_data") || name.StartsWith("backup-") ||
                name.StartsWith("restored-") || name.Contains("补丁") || name.EndsWith("备份") ||
                new[]{"redist","_commonredist","plugins","savedata","userdata","cache","saves","patch","patches",
                    "backup","backups","winrar","bandizip","7-zip"}.Contains(name);
        }
        static int Rank(string name)
        {
            return System.Text.RegularExpressions.Regex.IsMatch(name,
                @"^(?:bandizip|winrar|unrar|rar[.]|7z(?:g|fm)?[.]|unitycrashhandler)|(?:patch[0-9_.-]|_crack[.])",
                System.Text.RegularExpressions.RegexOptions.IgnoreCase) ? -1 : GamePlan.Rank(name);
        }
        internal static string Suggest(string root)
        {
            return Directory.EnumerateFiles(root,"*.exe").Select(Path.GetFileName)
                .Where(name=>Rank(name)>=0).OrderByDescending(Rank).FirstOrDefault()??"";
        }
        internal static Inventory Scan(string root)
        {
            if (!Local(root)) throw new IOException("请选择本机游戏文件夹。");
            var found=new Inventory();
            var queue=new Queue<KeyValuePair<string,int>>();
            queue.Enqueue(new KeyValuePair<string,int>(root,0));
            int remaining=25000,folders=1;
            while (queue.Count>0 && remaining>=0)
            {
                var next=queue.Dequeue();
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
                            if (score>best) {
                                best=score;
                                found.Games[dir.FullName]=entry.FullName;
                            }
                        }
                    }
                } catch (Exception e) {
                    if (!(e is IOException || e is UnauthorizedAccessException)) throw;
                    found.Partial=true;
                }
            }
            return found;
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
            return GameTools.CopyDetected(hit,target);
        }
    }

    internal sealed partial class GameShelf
    {
        string Summary(string root)
        {
            return "累计 "+GameLibrary.Duration(GameLibrary.Played(root))+"    ·    退出备份"+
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
                foreach (var row in rows) list.Items.Add(new DirectoryInfo(row.Key).Name+"    "+row.Value,true);
                var ok=new Button {Text="添加勾选项",DialogResult=DialogResult.OK,Dock=DockStyle.Bottom,Height=46};
                AppTheme.StyleButton(ok,true);
                dialog.Controls.Add(list); dialog.Controls.Add(ok);
                if (dialog.ShowDialog(this)!=DialogResult.OK) return;
                foreach (int index in list.CheckedIndices) {
                    paths.Add(rows[index].Key);
                    covers.Add(GameLibrary.Cover(rows[index].Key));
                }
                RefreshShelf(true);
                info.Text="已添加 "+list.CheckedIndices.Count+" 个游戏。首次启动请确认程序。";
            }
        }
        string ChooseProgram(string root,bool launch)
        {
            using (var d=new OpenFileDialog {InitialDirectory=root,Title="选择可信的游戏启动程序",Filter="游戏程序|*.exe"}) {
                if (Directory.Exists(root)) d.FileName=GameLibrary.Suggest(root);
                if (d.ShowDialog(this)!=DialogResult.OK) return null;
                GameLibrary.Validate(root,d.FileName);
                if (launch && MessageBox.Show(this,"确认信任并启动此程序？下次可直接启动。\r\n"+d.FileName,"启动游戏",MessageBoxButtons.OKCancel)!=DialogResult.OK) return null;
                GameTools.Set(GameLibrary.Key(root,"Program"),d.FileName);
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
            string file=GameTools.Get(GameLibrary.Key(root,"Program"));
            if (file=="") {
                file=ChooseProgram(root,true);
                if (file==null) return;
            }
            GameLibrary.Validate(root,file);
            using (var process=Process.Start(new ProcessStartInfo(file) { WorkingDirectory=Path.GetDirectoryName(file), UseShellExecute=false }))
            using (var timer=new Timer {Interval=1000}) {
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
