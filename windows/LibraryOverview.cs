using System;
using System.Drawing;
using System.Windows.Forms;

namespace DirectUnzip
{
    internal sealed partial class GameShelf
    {
        Control overview;
        Control detailBody;
        bool shelfReady;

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
            var hero=new ScenePanel(1+active%5,any?covers[active]:null) {PageKey=PageArtwork.Library};
            var caption=MainForm.Rows(0,25,42,32,54,0);
            caption.Padding=new Padding(26,0,22,0);
            var hint=AppTheme.Label(any?"✦    继续游玩":"✦    本机游戏");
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
            var actions=AppTheme.Grid(2,1);
            actions.ColumnStyles.Add(new ColumnStyle(SizeType.Absolute,130));
            actions.ColumnStyles.Add(new ColumnStyle(SizeType.Absolute,140));
            actions.Dock=DockStyle.Left;
            actions.Width=270;
            actions.Controls.Add(MainForm.LinkButton(any?"启动游戏":"选择文件夹",()=>Details(active,any?11:0),true),0,0);
            actions.Controls.Add(MainForm.LinkButton("游戏管理",()=>Details(active,-1)),1,0);
            caption.Controls.Add(actions,0,4);
            hero.Controls.Add(caption);
            page.Controls.Add(hero,0,1);
            page.Controls.Add(AppTheme.Label("全部游戏",true),0,2);
            var cards=new FlowLayoutPanel {Dock=DockStyle.Fill,AutoScroll=true,WrapContents=false,Margin=Padding.Empty};
            for(int i=0;i<paths.Count;i++){
                int index=i;
                var tile=MainForm.Rows(0,55);
                tile.Dock=DockStyle.None;
                tile.Size=new Size(166,174);
                tile.Margin=new Padding(0,0,12,0);
                var cover=new ScenePanel(1+i%5,covers[i]) {Cursor=Cursors.Hand};
                cover.Click+=delegate {if(index!=active)BuildOverview(index);};
                tile.Controls.Add(cover,0,0);
                var button=MainForm.LinkButton(GameLibrary.Title(paths[i]),()=>Details(index,-1),i==active);
                button.UseMnemonic=false;
                button.AccessibleDescription="查看游戏详情";
                tile.Controls.Add(button,0,1);
                cards.Controls.Add(tile);
            }
            if(!any) cards.Controls.Add(new Label {Text="添加后，游戏封面和游玩时长会出现在这里。",ForeColor=AppTheme.Muted,AutoSize=true});
            page.Controls.Add(cards,0,3);
            Controls.Add(page);
            page.BringToFront();
        }
    }
}
