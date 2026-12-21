using System;
using System.Collections.Generic;
using System.Drawing;
using System.Windows.Forms;

namespace DirectUnzip
{
    internal sealed class MemberPicker : Form
    {
        private readonly TreeView tree = new TreeView { CheckBoxes = true, Dock = DockStyle.Fill };
        private readonly Button confirm = new ActionButton { Text = "确认选择", Width = 108 };
        internal Action<string> Preview;
        private bool changing;
        internal readonly HashSet<string> Selected = new HashSet<string>(StringComparer.Ordinal);

        internal MemberPicker(ZipPackage archive, HashSet<string> current)
        {
            Text = "目录树与选择性解压";
            Font = new Font("Microsoft YaHei UI", 9);
            BackColor = AppTheme.Canvas;
            ForeColor = AppTheme.Ink;
            StartPosition = FormStartPosition.CenterParent;
            ClientSize = new Size(550, 470);
            MinimumSize = new Size(460, 320);
            var layout = AppTheme.Grid(1, 3);
            layout.Padding = new Padding(14);
            layout.RowStyles.Add(new RowStyle(SizeType.Absolute, 38));
            layout.RowStyles.Add(new RowStyle(SizeType.Percent, 100));
            layout.RowStyles.Add(new RowStyle(SizeType.Absolute, 48));
            layout.Controls.Add(AppTheme.Label("勾选要解压的内容。选中文本或图片后点击「预览」。"), 0, 0);
            tree.BackColor = AppTheme.Field;
            tree.ForeColor = AppTheme.Ink;
            tree.ItemHeight = 24;
            tree.AccessibleName = "包内目录树";
            layout.Controls.Add(tree, 0, 1);
            var actions = new FlowLayoutPanel { Dock = DockStyle.Fill, WrapContents = false };
            var all = new ActionButton { Text = "全选" };
            var clear = new ActionButton { Text = "清空" };
            var preview = new ActionButton { Text = "预览" };
            preview.Click += delegate {
                var node = tree.SelectedNode;
                if (node == null || node.Tag == null || node.Nodes.Count != 0)
                    MessageBox.Show(this, "请先选中文件名。");
                else if (Preview != null) Preview((string)node.Tag);
            };
            foreach (Button button in new[] { all, clear, preview, confirm })
            {
                AppTheme.StyleButton(button, primary: button == confirm);
                button.Height = 34;
                actions.Controls.Add(button);
            }
            layout.Controls.Add(actions, 0, 2);
            Controls.Add(layout);
            var nodes = new Dictionary<string, TreeNode>(StringComparer.Ordinal);
            foreach (ZipItem item in archive.Items)
            {
                string key = "";
                TreeNode parent = null;
                foreach (string part in item.Name.Replace('\\', '/').TrimEnd('/').Split('/'))
                {
                    key += "/" + part;
                    TreeNode node;
                    if (!nodes.TryGetValue(key, out node))
                    {
                        node = (parent == null ? tree.Nodes : parent.Nodes).Add(part);
                        nodes.Add(key, node);
                    }
                    parent = node;
                }
                parent.Tag = item.Name;
                parent.Checked = current == null || current.Contains(item.Name);
                if (!item.Directory) parent.Text += "    " + MainForm.FormatSize(item.Size);
            }
            foreach (TreeNode node in nodes.Values)
                if (node.Checked)
                    for (TreeNode p = node.Parent; p != null && !p.Checked; p = p.Parent) p.Checked = true;
            if (tree.Nodes.Count == 1) tree.Nodes[0].Expand();
            tree.AfterCheck += delegate(object sender, TreeViewEventArgs e)
            {
                if (changing) return;
                changing = true;
                try
                {
                    SetChildren(e.Node.Nodes, e.Node.Checked);
                    for (TreeNode p = e.Node.Parent; p != null; p = p.Parent)
                    {
                        bool any = false;
                        foreach (TreeNode child in p.Nodes) any |= child.Checked;
                        p.Checked = any;
                    }
                }
                finally { changing = false; }
            };
            all.Click += delegate { SetRoots(true); };
            clear.Click += delegate { SetRoots(false); };
            confirm.Click += delegate
            {
                Selected.Clear();
                foreach (TreeNode node in nodes.Values)
                    if (node.Checked && node.Tag != null) Selected.Add((string)node.Tag);
                if (Selected.Count > 0) DialogResult = DialogResult.OK;
                else MessageBox.Show(this, "请至少选择一项。", Text);
            };
        }

        private void SetRoots(bool value)
        {
            changing = true;
            try { SetChildren(tree.Nodes, value); }
            finally { changing = false; }
        }

        private static void SetChildren(TreeNodeCollection children, bool value)
        {
            var pending = new Stack<TreeNode>();
            foreach (TreeNode child in children) pending.Push(child);
            while (pending.Count != 0)
            {
                TreeNode node = pending.Pop();
                node.Checked = value;
                foreach (TreeNode child in node.Nodes) pending.Push(child);
            }
        }
    }
}
