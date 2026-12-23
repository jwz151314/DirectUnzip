using System;
using System.Drawing;
using System.IO;
using System.Windows.Forms;

namespace DirectUnzip
{
    internal sealed class OrganizeDialog : Form
    {
        internal OrganizeDialog(string path)
        {
            Text = "目录整理与解压历史";
            Font = new Font("Microsoft YaHei UI", 9);
            BackColor = AppTheme.Canvas;
            ForeColor = AppTheme.Ink;
            StartPosition = FormStartPosition.CenterParent;
            ClientSize = new Size(540, 456);
            MinimumSize = new Size(485, 480);
            var layout = AppTheme.Grid(1, 9);
            layout.Padding = new Padding(18);
            foreach (int height in new[] { 32, 46, 32, 42, 32, 30, 0, 8, 44 })
                layout.RowStyles.Add(new RowStyle(height == 0 ? SizeType.Percent : SizeType.Absolute, height == 0 ? 100 : height));
            var prefs = GameSettings.Current;
            var english = Option("智能英文路径", prefs.English);
            var compact = Option("智能目录整理", prefs.Compact);
            var remember = Option("在本机保留最近 30 条成功记录（不保存密码）", prefs.Remember);
            layout.Controls.Add(english, 0, 0);
            layout.Controls.Add(AppTheme.Label("用 Game 或 Game_启动程序名作为结果文件夹名，包内文件不改名。\n"
                + (GamePlan.Risky(path) ? "当前路径含特殊字符或较长，建议选择 D:\\Games 这样的短目录。" : "建议选择简短的英文父目录。")), 0, 1);
            layout.Controls.Add(compact, 0, 2);
            layout.Controls.Add(AppTheme.Label("合并所选内容共同的单层或多层外目录，保留分支、空目录和内部结构。"), 0, 3);
            layout.Controls.Add(remember, 0, 4);
            layout.Controls.Add(AppTheme.Label("解压历史", true), 0, 5);
            var history = new TextBox { ReadOnly = true, Multiline = true, ScrollBars = ScrollBars.Vertical, Dock = DockStyle.Fill };
            AppTheme.StyleField(history);
            if (File.Exists(GameSettings.History)) history.Lines = File.ReadAllLines(GameSettings.History);
            if (history.TextLength == 0) history.Text = "暂无解压记录";
            layout.Controls.Add(history, 0, 6);
            var actions = new FlowLayoutPanel { Dock = DockStyle.Fill, FlowDirection = FlowDirection.RightToLeft };
            var save = new ActionButton { Text = "保存", Width = 94, Height = 34 };
            var clear = new ActionButton { Text = "清空历史", Width = 105, Height = 34 };
            AppTheme.StyleButton(save, primary: true);
            AppTheme.StyleButton(clear);
            save.Click += delegate {
                try {
                    new GameSettings { English = english.Checked, Compact = compact.Checked, Remember = remember.Checked }.Save();
                    DialogResult = DialogResult.OK;
                } catch (Exception ex) { MessageBox.Show(this, ex.Message); }
            };
            clear.Click += delegate {
                if (MessageBox.Show(this, "清空本机解压记录？不会删除解压文件。", Text, MessageBoxButtons.OKCancel) != DialogResult.OK) return;
                try { if (File.Exists(GameSettings.History)) File.Delete(GameSettings.History); history.Text = "暂无解压记录"; }
                catch (Exception ex) { MessageBox.Show(this, ex.Message); }
            };
            actions.Controls.Add(save);
            actions.Controls.Add(clear);
            layout.Controls.Add(actions, 0, 8);
            Controls.Add(layout);
        }

        private CheckBox Option(string label, bool value)
        {
            return new ThemeCheckBox { Text = label, AutoSize = true, Checked = value, Anchor = AnchorStyles.Left };
        }
    }
}
