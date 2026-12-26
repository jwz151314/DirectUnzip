using System;
using System.Drawing;
using System.Linq;
using System.Collections.Generic;
using System.Windows.Forms;

namespace DirectUnzip
{
    internal sealed partial class GameShelf
    {
        Control overview;
        Control detailBody;
        bool shelfReady;
        static readonly string[] Stages={"未开始","游玩中","已通关","暂时搁置"};
        string searchText="";
        int stageFilter,offset;
        bool onlyFavorites;

        static string StageOf(string root)
        {
            string stage=GameTools.Get(GameLibrary.Key(root,"Stage"));
            return Stages.Contains(stage)?stage:Stages[GameLibrary.Played(root)>0?1:0];
        }

        static bool Favorite(string root) {return GameTools.Get(GameLibrary.Key(root,"Favorite"))=="1";}
        static ComboBox Categories(bool filter)
        {
            var box=new ComboBox {DropDownStyle=ComboBoxStyle.DropDownList,Dock=DockStyle.Fill,
                BackColor=AppTheme.Field,ForeColor=AppTheme.Ink,Margin=new Padding(5,10,5,0)};
            if(filter)box.Items.Add("全部分类");
            box.Items.AddRange(Stages);
            return box;
        }

        void EnsureShelf()
        {
            if(shelfReady)return;
            RefreshShelf(false);
            shelfReady=true;
        }
        internal bool CanLeave {get{return !busy || playing;}}
        void Details(int index,int action)
        {
            if(overview!=null) {
                Controls.Remove(overview);
                overview.Dispose();
                overview=null;
            }
            detailBody.Visible=true;
            EnsureShelf();
            SelectGame(index);
            if(action>=0) RunAction(action);
        }

        internal void Overview()
        {
            // Edits go through Details(), which discards the overview.
            if(busy || editor.Visible || overview!=null)return;
            int active=Math.Max(0,Index);
            BuildOverview(active<paths.Count ? active : 0);
        }

        void BuildOverview(int active)
        {
            detailBody.Visible=false;
            if(overview!=null)overview.Dispose();
            var page=MainForm.Rows(62,0,54,205);
            overview=page;
            page.Padding=new Padding(22,10,22,20);
            page.BackColor=Color.Transparent;
            var top=AppTheme.Grid(4,1);
            top.ColumnStyles.Add(new ColumnStyle(SizeType.Percent,100));
            top.ColumnStyles.Add(new ColumnStyle(SizeType.Absolute,116));
            top.ColumnStyles.Add(new ColumnStyle(SizeType.Absolute,116));
            top.ColumnStyles.Add(new ColumnStyle(SizeType.Absolute,116));
            top.Controls.Add(AppTheme.Label("游戏库   ·   "+paths.Count,true),0,0);
            top.Controls.Add(MainForm.PictureButton(PageArtwork.Library),1,0);
            top.Controls.Add(MainForm.LinkButton("批量添加",()=>Details(active,12)),2,0);
            top.Controls.Add(MainForm.LinkButton("添加游戏",()=>Details(active,0),true),3,0);
            page.Controls.Add(top,0,0);
            bool any=paths.Count>0;
            var hero=new ScenePanel(1+active%5,any?covers[active]:null) {PageKey=PageArtwork.Library,AsyncCover=true};
            var caption=MainForm.Rows(0,25,42,32,54,0);
            caption.Padding=new Padding(26,0,22,0);
            var hint=AppTheme.Label(any?(Favorite(paths[active])?"★    ":"✦    ")+StageOf(paths[active]):"✦    本机游戏");
            hint.ForeColor=Color.FromArgb(255,225,155);
            caption.Controls.Add(hint,0,1);
            var title=AppTheme.Label(any?GameLibrary.Title(paths[active]):"添加第一款游戏");
            title.UseMnemonic=false;
            title.Font=new Font(Font.FontFamily,20,FontStyle.Bold);
            title.ForeColor=Color.White;
            caption.Controls.Add(title,0,2);
            var duration=AppTheme.Label(any?PlayTimeLabel(active):"选择文件夹，自动识别游戏启动程序");
            duration.ForeColor=Color.White;
            caption.Controls.Add(duration,0,3);
            var actions=AppTheme.Grid(3,1);
            actions.ColumnStyles.Add(new ColumnStyle(SizeType.Absolute,130));
            actions.ColumnStyles.Add(new ColumnStyle(SizeType.Absolute,140));
            actions.Dock=DockStyle.Left;
            actions.Width=any?410:270;
            if(any)actions.Controls.Add(MainForm.LinkButton("游戏详情",()=>Profile(active)),2,0);
            actions.Controls.Add(MainForm.LinkButton(any?"启动游戏":"选择文件夹",()=>Details(active,any?11:0),true),0,0);
            actions.Controls.Add(MainForm.LinkButton("游戏管理",()=>Details(active,-1)),1,0);
            caption.Controls.Add(actions,0,4);
            hero.Controls.Add(caption);
            page.Controls.Add(hero,0,1);
            var filters=AppTheme.Grid(7,1);
            foreach(int width in new[]{115,0,120,82,70,78,78})
                filters.ColumnStyles.Add(new ColumnStyle(width==0?SizeType.Percent:SizeType.Absolute,width==0?100:width));
            filters.Controls.Add(AppTheme.Label("全部游戏",true),0,0);
            var search=new TextBox {Dock=DockStyle.Fill,BackColor=AppTheme.Field,ForeColor=AppTheme.Ink,
                AccessibleName="搜索游戏",Text=searchText,Margin=new Padding(4,10,4,0)};
            var stages=Categories(true);
            stages.SelectedIndex=stageFilter;
            var stars=new CheckBox {Text="收藏",Checked=onlyFavorites,ForeColor=AppTheme.Ink,Dock=DockStyle.Fill};
            var count=AppTheme.Label("");
            var cards=new FlowLayoutPanel {Dock=DockStyle.Fill,AutoScroll=true,WrapContents=false,Margin=Padding.Empty};
            var matches=new List<int>();
            const int limit=8;
            Button prev=null,next=null;
            Action render=delegate {
                cards.SuspendLayout();
                while(cards.Controls.Count>0)cards.Controls[0].Dispose();
                if(offset>=matches.Count)offset=0;
                prev.Enabled=offset>0;
                next.Enabled=offset+limit<matches.Count;
                count.Text=matches.Count+" 款";
                foreach(int index in matches.Skip(offset).Take(limit)) {
                    int i=index;
                    var tile=MainForm.Rows(0,55);
                    tile.Dock=DockStyle.None;
                    tile.Size=new Size(166,174);
                    tile.Margin=new Padding(0,0,12,0);
                    var cover=new ScenePanel(1+i%5,covers[i]) {Cursor=Cursors.Hand,AsyncCover=true};
                    cover.Click+=delegate {if(i!=active)BuildOverview(i);else Profile(i);};
                    tile.Controls.Add(cover,0,0);
                    var button=MainForm.LinkButton((Favorite(paths[i])?"★ ":"")+GameLibrary.Title(paths[i]),()=>Profile(i),i==active);
                    button.UseMnemonic=false;
                    button.AccessibleDescription="查看游戏详情";
                    tile.Controls.Add(button,0,1);
                    cards.Controls.Add(tile);
                }
                if(matches.Count==0)cards.Controls.Add(new Label {Text=any?"没有匹配的游戏。":"添加后，游戏封面和游玩时长会出现在这里。",ForeColor=AppTheme.Muted,AutoSize=true});
                cards.ResumeLayout(true);
            };
            Action filter=delegate {
                searchText=search.Text;
                onlyFavorites=stars.Checked;
                stageFilter=stages.SelectedIndex;
                matches=Enumerable.Range(0,paths.Count).Where(i=>{
                    string root=paths[i];
                    if(onlyFavorites && !Favorite(root) || stageFilter>0 && StageOf(root)!=Stages[stageFilter-1])return false;
                    string query=searchText.Trim();
                    return query=="" || (GameLibrary.Title(root)+" "+root+" "+GameTools.Get(GameLibrary.Key(root,"Notes")))
                        .IndexOf(query,StringComparison.OrdinalIgnoreCase)>=0;
                }).OrderByDescending(i=>Favorite(paths[i])).ToList();
                render();
            };
            prev=MainForm.LinkButton("上一页",()=>{offset-=limit;render();});
            next=MainForm.LinkButton("下一页",()=>{offset+=limit;render();});
            filters.Controls.Add(search,1,0);
            filters.Controls.Add(stages,2,0);
            filters.Controls.Add(stars,3,0);
            filters.Controls.Add(count,4,0);
            filters.Controls.Add(prev,5,0);
            filters.Controls.Add(next,6,0);
            page.Controls.Add(filters,0,2);
            page.Controls.Add(cards,0,3);
            var delay=new Timer {Interval=180};
            page.Disposed+=delegate {delay.Dispose();};
            delay.Tick+=delegate {delay.Stop();offset=0;filter();};
            search.TextChanged+=delegate {delay.Stop();delay.Start();};
            stages.SelectedIndexChanged+=delegate {offset=0;filter();};
            stars.CheckedChanged+=delegate {offset=0;filter();};
            filter();
            Controls.Add(page);
            page.BringToFront();
        }

        void Profile(int index)
        {
            string root=paths[index];
            overview.Dispose();
            var page=MainForm.Rows(0,54,42,92,58);
            overview=page;
            page.Padding=new Padding(22,12,22,20);
            var banner=new ScenePanel(1+index%5,covers[index]) {AsyncCover=true};
            var labels=MainForm.Rows(0,35,54,38,0);
            labels.Padding=new Padding(25,0,25,0);
            var heading=AppTheme.Label("✦    游戏详情    /    "+StageOf(root));
            heading.ForeColor=Color.FromArgb(255,225,155);
            labels.Controls.Add(heading,0,1);
            var title=AppTheme.Label(GameLibrary.Title(root),true);
            title.Font=new Font(Font.FontFamily,19,FontStyle.Bold);
            title.UseMnemonic=false;
            title.ForeColor=Color.White;
            labels.Controls.Add(title,0,2);
            var time=AppTheme.Label("累计 "+GameLibrary.Duration(GameLibrary.Played(root))+"    ·    "+root);
            time.ForeColor=Color.White;
            time.UseMnemonic=false;
            labels.Controls.Add(time,0,3);
            banner.Controls.Add(labels);
            page.Controls.Add(banner,0,0);
            var bar=AppTheme.Grid(4,1);
            foreach(int width in new[]{100,160,120,0})
                bar.ColumnStyles.Add(new ColumnStyle(width==0?SizeType.Percent:SizeType.Absolute,width==0?100:width));
            var stages=Categories(false);
            stages.SelectedItem=StageOf(root);
            var fav=new CheckBox {Text="收藏",Dock=DockStyle.Fill,ForeColor=AppTheme.Ink,Checked=Favorite(root)};
            bar.Controls.Add(AppTheme.Label("游玩状态"),0,0);
            bar.Controls.Add(stages,1,0);
            bar.Controls.Add(fav,2,0);
            bar.Controls.Add(MainForm.LinkButton("存档时间线",()=>Versions.Show(this,root)),3,0);
            page.Controls.Add(bar,0,1);
            page.Controls.Add(AppTheme.Label("游玩笔记",true),0,2);
            var notes=new TextBox {Text=GameTools.Get(GameLibrary.Key(root,"Notes")),Multiline=true,
                BackColor=AppTheme.Field,ForeColor=AppTheme.Ink,ScrollBars=ScrollBars.Vertical,MaxLength=4096,Dock=DockStyle.Fill};
            page.Controls.Add(notes,0,3);
            var actions=AppTheme.Grid(4,1);
            for(int i=0;i<4;i++)actions.ColumnStyles.Add(new ColumnStyle(SizeType.Percent,25));
            Action save=delegate {
                GameTools.Set(GameLibrary.Key(root,"Notes"),notes.Text);
                GameTools.Set(GameLibrary.Key(root,"Favorite"),fav.Checked?"1":"0");
                GameTools.Set(GameLibrary.Key(root,"Stage"),stages.Text);
            };
            actions.Controls.Add(MainForm.LinkButton("返回游戏库",()=>BuildOverview(index)),0,0);
            actions.Controls.Add(MainForm.LinkButton("游戏管理",()=>{save();Details(index,-1);}),1,0);
            actions.Controls.Add(MainForm.LinkButton("保存修改",()=>{save();BuildOverview(index);}),2,0);
            actions.Controls.Add(MainForm.LinkButton("启动游戏",()=>{save();Details(index,11);},true),3,0);
            page.Controls.Add(actions,0,4);
            Controls.Add(page);
            page.BringToFront();
        }
    }
}
