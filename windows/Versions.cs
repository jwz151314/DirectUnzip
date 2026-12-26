using System;
using System.IO;
using System.Linq;
using System.Threading.Tasks;
using System.Windows.Forms;
using System.Drawing;

namespace DirectUnzip
{
    internal static class Versions
    {
        static string Key(string root) {return string.IsNullOrEmpty(root)?"ManualVersions":GameLibrary.Key(root,"Versions");}

        internal static void Record(string root,string output,string source,bool dedicated)
        {
            string key=Key(root);
            string row=DateTime.Now.ToString("yyyy-MM-dd HH:mm:ss")+"|"+output+"|"+source+"|"+(dedicated?"1":"0");
            GameTools.Set(key,string.Join("\n",new[]{row}.Concat(GameTools.Get(key).Split('\n')).Where(x=>x!="").Take(100)));
        }

        static bool Dedicated(string path)
        {
            return GameLibrary.Local(path) && System.Text.RegularExpressions.Regex.IsMatch(Path.GetFileName(path),
                @"^(saves?|savedata|save_data|savegames?|存档)$",System.Text.RegularExpressions.RegexOptions.IgnoreCase);
        }

        // The old directory becomes a new version. Do not overwrite or remove its files.
        internal static string Rollback(string version,string target)
        {
            if(!Dedicated(target) || !Directory.Exists(target))throw new IOException("请选择专用存档目录。");
            for(string dir=target;dir!=null;dir=Path.GetDirectoryName(dir))
                if((File.GetAttributes(dir)&FileAttributes.ReparsePoint)!=0)throw new IOException("存档路径包含链接。");
            if(Path.GetFullPath(version).StartsWith(Path.GetFullPath(target)+"\\",StringComparison.OrdinalIgnoreCase))
                throw new IOException("不能从当前存档目录内部回滚。");
            string parent=Path.GetDirectoryName(target);
            string ready=GameTools.Snapshot(version,parent,true);
            string previous=Path.Combine(parent,"Backup-"+DateTime.Now.ToString("yyyyMMdd-HHmmss-")+Guid.NewGuid().ToString("N").Substring(0,6));
            Directory.Move(target,previous);
            try {Directory.Move(ready,target);}
            catch {
                if(!Directory.Exists(target))Directory.Move(previous,target);
                throw;
            }
            return previous;
        }

        internal static void Show(Control owner,string root)
        {
            string[][] rows=GameTools.Get(Key(root)).Split('\n').Select(s=>s.Split('|')).Where(a=>a.Length==4).ToArray();
            if(rows.Length==0) { MessageBox.Show(owner,"这里将按时间列出手动和退出时创建的备份。","存档时间线");return; }
            using(var dialog=new Form {Text="存档时间线",StartPosition=FormStartPosition.CenterParent,Font=owner.Font,
                    BackColor=AppTheme.Canvas,ClientSize=new Size(650,400),MinimumSize=new Size(460,345)}) {
                var page=MainForm.Rows(48,0,60,56);
                page.Padding=new Padding(14);
                page.Controls.Add(AppTheme.Label("选择要恢复的版本   ·   最近 100 次",true),0,0);
                var list=new ListBox {Dock=DockStyle.Fill,ForeColor=AppTheme.Ink,BackColor=AppTheme.Field,
                    HorizontalScrollbar=true,IntegralHeight=false};
                foreach(var row in rows) list.Items.Add(row[0]+"    "+Path.GetFileName(row[1]));
                page.Controls.Add(list,0,1);
                var location=AppTheme.Label("");
                location.UseMnemonic=false;
                page.Controls.Add(location,0,2);
                var options=AppTheme.Grid(2,1);
                options.ColumnStyles.Add(new ColumnStyle(SizeType.Percent,50));
                options.ColumnStyles.Add(new ColumnStyle(SizeType.Percent,50));
                Action<bool> restore=async inplace=>{
                    string[] row=rows[list.SelectedIndex];
                    string parent=null;
                    if(inplace) {
                        if(MessageBox.Show(dialog,"请先关闭游戏。当前目录会保留为新版本，确认回滚到 "+row[0]+"？\n"+row[2],
                            "回滚存档",MessageBoxButtons.YesNo,MessageBoxIcon.Warning,MessageBoxDefaultButton.Button2)!=DialogResult.Yes)return;
                    } else using(var pick=new FolderBrowserDialog {Description="选择恢复位置，将新建独立目录"}) {
                        if(pick.ShowDialog(dialog)!=DialogResult.OK)return;
                        parent=pick.SelectedPath;
                    }
                    dialog.Enabled=false;
                    try {
                        string path=await Task.Run(()=>inplace?Rollback(row[1],row[2]):GameTools.Snapshot(row[1],parent,true));
                        if(inplace)Record(root,path,row[2],true);
                        MessageBox.Show(dialog,(inplace?"回滚完成，原进度已保留到\n":"已恢复到\n")+path);
                        dialog.Close();
                    } catch(Exception ex) {MessageBox.Show(dialog,ex.Message,"恢复失败");}
                    finally {if(!dialog.IsDisposed)dialog.Enabled=true;}
                };
                var replace=MainForm.LinkButton("回滚到此版本",()=>restore(true),true);
                options.Controls.Add(MainForm.LinkButton("恢复到新目录",()=>restore(false)),0,0);
                options.Controls.Add(replace,1,0);
                list.SelectedIndexChanged+=delegate {
                    string[] row=rows[list.SelectedIndex];
                    replace.Enabled=row[3]=="1" && Dedicated(row[2]);
                    location.Text=row[1]+(replace.Enabled?"":"\r\n仅专用存档目录支持原位回滚。");
                };
                list.SelectedIndex=0;
                page.Controls.Add(options,0,3);
                dialog.Controls.Add(page);
                dialog.ShowDialog(owner);
            }
        }
    }
}
