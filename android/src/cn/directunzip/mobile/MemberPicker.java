package cn.directunzip.mobile;

import android.app.AlertDialog;
import android.view.View;
import android.view.ViewGroup;
import android.widget.*;
import java.util.*;

final class MemberPicker extends BaseAdapter {
    private static final class Node {
        final String name;
        final Node parent;
        final int depth;
        final Map<String, Node> children = new LinkedHashMap<>();
        ArchiveEngine.Entry entry;
        boolean checked, expanded;

        Node(String name, Node parent) {
            this.name = name;
            this.parent = parent;
            depth = parent == null ? -1 : parent.depth + 1;
        }

        void refreshParents() {
            for (Node p = parent; p != null; p = p.parent) {
                p.checked = false;
                for (Node child : p.children.values()) {
                    if (child.checked) { p.checked = true; break; }
                }
            }
        }
    }

    private final MainActivity activity;
    private final Node root = new Node("", null);
    private final List<Node> visible = new ArrayList<>();
    private final List<Node> entries = new ArrayList<>();

    MemberPicker(MainActivity activity, ArchiveEngine.Package archive, Set<String> selected) {
        this.activity = activity;
        for (ArchiveEngine.Entry entry : archive.items) {
            Node node = root;
            for (String part : entry.name.replace('\\', '/').split("/")) {
                Node child = node.children.get(part);
                if (child == null) {
                    child = new Node(part, node);
                    node.children.put(part, child);
                }
                node = child;
            }
            node.entry = entry;
            entries.add(node);
            if (selected == null || selected.contains(entry.name))
                for (Node p = node; p != null && !p.checked; p = p.parent) p.checked = true;
        }
        if (root.children.size() == 1) root.children.values().iterator().next().expanded = true;
        refresh();
    }

    private void refresh() {
        visible.clear();
        Deque<Node> pending = new ArrayDeque<>(root.children.values());
        while (!pending.isEmpty()) {
            Node node = pending.removeFirst();
            visible.add(node);
            if (!node.expanded) continue;
            List<Node> children = new ArrayList<>(node.children.values());
            for (int i = children.size() - 1; i >= 0; i--) pending.addFirst(children.get(i));
        }
        notifyDataSetChanged();
    }

    private void check(Node node, boolean checked) {
        Deque<Node> pending = new ArrayDeque<>();
        pending.push(node);
        while (!pending.isEmpty()) {
            Node next = pending.pop();
            next.checked = checked;
            pending.addAll(next.children.values());
        }
        node.refreshParents();
        notifyDataSetChanged();
    }

    @Override public int getCount() { return visible.size(); }
    @Override public Node getItem(int position) { return visible.get(position); }
    @Override public long getItemId(int position) { return position; }

    @Override public View getView(int position, View convert, ViewGroup parent) {
        Node node = getItem(position);
        LinearLayout row = new LinearLayout(activity);
        row.setPadding(activity.dp(8 + Math.min(node.depth, 6) * 12), 0, activity.dp(10), 0);
        row.setGravity(android.view.Gravity.CENTER_VERTICAL);
        CheckBox box = new CheckBox(activity);
        box.setContentDescription("选择 " + node.name);
        box.setChecked(node.checked);
        box.setOnClickListener(view -> check(node, box.isChecked()));
        row.addView(box);
        TextView label = new TextView(activity);
        label.setTextSize(15);
        label.setMinHeight(activity.dp(46));
        label.setGravity(android.view.Gravity.CENTER_VERTICAL);
        String prefix = node.children.isEmpty() ? "" : node.expanded ? "▾  " : "▸  ";
        label.setText(prefix + node.name);
        label.setOnClickListener(view -> {
            if (node.children.isEmpty()) check(node, !node.checked);
            else { node.expanded = !node.expanded; refresh(); }
        });
        row.addView(label, MainActivity.weighted());
        if (node.entry != null && !node.entry.directory && FilePreview.supported(node.entry.name)) {
            Button preview = activity.button("预览", false);
            preview.setOnClickListener(v -> activity.previewMember(node.entry.name));
            row.addView(preview);
        }
        return row;
    }

    void show() {
        LinearLayout body = activity.column();
        LinearLayout actions = new LinearLayout(activity);
        Button all = activity.button("全选", false);
        Button clear = activity.button("清空", false);
        all.setOnClickListener(view -> check(root, true));
        clear.setOnClickListener(view -> check(root, false));
        actions.addView(all, MainActivity.weighted());
        actions.addView(clear, MainActivity.weighted());
        body.addView(actions, MainActivity.wide());
        ListView list = new ListView(activity);
        list.setAdapter(this);
        body.addView(list, new LinearLayout.LayoutParams(-1, 0, 1));
        AlertDialog dialog = new AlertDialog.Builder(activity).setTitle("目录树与选择性解压")
                .setView(body).setPositiveButton("确认选择", null).setNegativeButton("取消", null).create();
        dialog.setOnShowListener(window -> dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(button -> {
            Set<String> chosen = new HashSet<>();
            for (Node node : entries) if (node.checked) chosen.add(node.entry.name);
            if (chosen.isEmpty()) { Toast.makeText(activity, "请至少选择一项。", Toast.LENGTH_SHORT).show(); return; }
            activity.selectMembers(chosen);
            dialog.dismiss();
        }));
        dialog.show();
        dialog.getWindow().setLayout(ViewGroup.LayoutParams.MATCH_PARENT,
                (int)(activity.getResources().getDisplayMetrics().heightPixels * 0.82));
    }
}
