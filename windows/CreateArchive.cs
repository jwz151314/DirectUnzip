using System;
using System.Drawing;
using System.IO;
using System.Threading;
using System.Threading.Tasks;
using System.Windows.Forms;

namespace DirectUnzip
{
    internal sealed partial class MainForm
    {
        readonly Button createArchive=new ActionButton {Text="新建压缩包",Dock=DockStyle.Fill,Margin=Padding.Empty};

        void ChooseArchiveSource()
        {
            var menu=new ContextMenuStrip();
            foreach(bool folder in new[]{false,true}) {
                var item=menu.Items.Add(folder?"压缩文件夹…":"压缩文件…");
                item.Click+=delegate {CreateOrdinaryArchive(folder);};
            }
            menu.Closed+=delegate {BeginInvoke((Action)menu.Dispose);};
            menu.Show(createArchive,new Point(0,createArchive.Height));
        }

        async void CreateOrdinaryArchive(bool folder)
        {
            if(operation!=null)return;
            string source;
            if(folder) {
                using(var pick=new FolderBrowserDialog {Description="选择要压缩的文件夹",ShowNewFolderButton=false}) {
                    if(pick.ShowDialog(this)!=DialogResult.OK)return;
                    source=pick.SelectedPath;
                }
            } else {
                using(var pick=new OpenFileDialog {Title="选择要压缩的文件"}) {
                    if(pick.ShowDialog(this)!=DialogResult.OK)return;
                    source=pick.FileName;
                }
            }
            using(var save=new SaveFileDialog {Title="创建普通压缩包（不加密）",Filter="ZIP 压缩包|*.zip|7z 压缩包|*.7z",
                FileName=Path.GetFileName(source),AddExtension=true,OverwritePrompt=false}) {
                if(save.ShowDialog(this)!=DialogResult.OK)return;
                string ext=save.FilterIndex==1?".zip":".7z";
                string path=save.FileName;
                if(!path.EndsWith(ext,StringComparison.OrdinalIgnoreCase))path+=ext;
                result=null;
                var current=BeginWork("正在创建并校验 "+ext.Substring(1).ToUpperInvariant()+" 压缩包…",true);
                try {
                    await Task.Run(()=>NativeArchiveReader.Create(source,path,current.Token));
                    result=Path.GetDirectoryName(path);
                    progress.Value=100;
                    SetStatus("压缩完成，已校验。"+path);
                } catch(OperationCanceledException) { SetStatus("已取消压缩。"); }
                catch(Exception ex) { SetStatus("压缩失败。"+ex.Message,true); }
                finally {EndWork(current);}
            }
        }
    }
}
