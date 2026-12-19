package cn.directunzip.mobile;

import android.app.AlertDialog;
import android.net.Uri;
import android.widget.EditText;
import android.widget.LinearLayout;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

final class BatchDialog {
    private enum State { PENDING, NEEDS_CODE, WRONG_CODE, COMPLETED, FAILED }

    private static final class Item {
        final Uri source;
        final String name;
        volatile State state = State.PENDING;
        String details = "";

        Item(Uri source, String name) {
            this.source = source;
            this.name = name.replace('\n', ' ').replace('\r', ' ');
        }

        String label() {
            switch (state) {
                case NEEDS_CODE: return "等待解压码";
                case WRONG_CODE: return "解压码错误";
                case COMPLETED: return "已解压";
                case FAILED: return "失败";
                default: return "待解压";
            }
        }
    }

    private final MainActivity activity;
    private final List<Item> items = new ArrayList<>();
    private final TaskQueue<Item> queue = new TaskQueue<>();
    private volatile Item current;
    boolean running;
    private AlertDialog visible;

    BatchDialog(MainActivity activity, Iterable<Uri> sources) {
        this.activity = activity;
        append(sources);
    }

    void append(Iterable<Uri> sources) {
        for (Uri source : sources) {
            boolean exists = false;
            for (Item item : items) if (item.source.equals(source) && item.state == State.PENDING) exists = true;
            if (exists) continue;
            Item item = new Item(source,activity.label(source));
            items.add(item);
            queue.append(item);
        }
    }

    void show() {
        if (visible != null && visible.isShowing()) visible.dismiss();
        List<Item> ordered = queue.snapshot();
        int pending = ordered.size();
        for (Item item : items) if (!ordered.contains(item)) ordered.add(item);
        CharSequence[] lines = new CharSequence[ordered.size()];
        for (int i = 0; i < ordered.size(); i++) {
            Item item = ordered.get(i);
            lines[i] = item.name + "\n" + (item == current ? "正在解压" : item.label());
        }
        AlertDialog.Builder dialog = new AlertDialog.Builder(activity).setTitle("任务队列 · 待处理 " + pending)
                .setItems(lines, (window, index) -> openItem(ordered.get(index)))
                .setNegativeButton("返回", null)
                .setNeutralButton("添加文件", (window, button) -> activity.pickBatch());
        if (pending > 0 && !running)
            dialog.setPositiveButton("开始解压", (window, button) -> run(null, null));
        else if (!running)
            dialog.setPositiveButton("清空列表",(window,button) -> items.clear());
        visible = dialog.show();
    }

    private void openItem(Item item) {
        if (item == current) { show(); return; }
        if (item.state == State.PENDING) {
            new AlertDialog.Builder(activity).setTitle(item.name)
                    .setItems(new String[]{"上移","下移","移除待处理任务"},(d,index) -> {
                        if (index < 2) queue.move(item,index == 0 ? -1 : 1);
                        else if (queue.remove(item)) items.remove(item);
                        show();
                    }).setNegativeButton("返回",(d,w) -> show()).show();
            return;
        }
        if (!running && (item.state == State.NEEDS_CODE || item.state == State.WRONG_CODE)) {
            LinearLayout body = activity.column();
            body.setPadding(activity.dp(20), activity.dp(8), activity.dp(20), activity.dp(4));
            EditText input = activity.secretField();
            input.setHint("解压码");
            body.addView(input, MainActivity.wide());
            AlertDialog dialog = new AlertDialog.Builder(activity).setTitle(item.name).setView(body)
                    .setNegativeButton("返回批次", (window, button) -> show())
                    .setPositiveButton("解压", null).create();
            dialog.setOnCancelListener(window -> show());
            dialog.setOnShowListener(window -> dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(button -> {
                String code = input.getText().toString();
                if (code.isEmpty()) { input.setError("请输入解压码。"); return; }
                input.setText("");
                dialog.dismiss();
                run(Collections.singletonList(item), code);
            }));
            dialog.show();
            return;
        }

        new AlertDialog.Builder(activity).setTitle(item.name).setMessage(item.details)
                .setPositiveButton("返回批次", (window, button) -> show())
                .setOnCancelListener(window -> show()).show();
    }

    private void run(List<Item> selected, String code) {
        Uri destination = activity.outputTree;
        if (destination == null) {
            activity.chooseFolder(() -> run(selected, code));
            return;
        }
        running = true;
        activity.beginTransfer("正在批量解压…", task -> {
            int i = 0;
            while (!task.cancelled) {
                Item item = selected == null ? queue.take() : i == 0 ? selected.get(0) : null;
                if (item == null) break;
                current = item;
                task.startItem("解压", i, i + 1 + (selected == null ? queue.size() : 0));
                i++;
                task.status("正在读取或解压 " + item.name);
                try {
                    task.check();
                    try (AndroidFiles.ArchiveInput file = AndroidFiles.openArchive(activity, item.source, task)) {
                        ArchiveEngine.Package archive = file.inspect(code, task);
                        if (archive.unsupported) throw new IOException("包内包含暂不支持的条目。");
                        if (archive.encrypted && code == null) {
                            item.details = "请在队列结束后点选此项输入解压码。";
                            item.state = State.NEEDS_CODE;
                        } else {
                            String name = AndroidFiles.fileName(AndroidFiles.withoutExtension(item.name), "解压结果");
                            String result = activity.publishExtraction(file, archive, code, destination, name, item.name,
                                    task::progress, task);
                            item.details = "已保存到「" + result + "」。" + task.launcherHint;
                            item.state = State.COMPLETED;
                        }
                    }
                } catch (ArchiveEngine.WrongCode wrong) {
                    item.state = State.WRONG_CODE;
                    item.details = "解压码未通过校验。请在队列结束后重新输入。";
                } catch (Exception error) {
                    if (task.cancelled) {
                        if (selected == null) queue.append(item);
                        break;
                    }
                    item.details = error.getMessage() == null ? "无法解压所选文件。" : error.getMessage();
                    item.state = State.FAILED;
                }
            }
            return () -> {
                current = null;
                running = false;
                int completed = 0, waiting = 0, failed = 0;
                for (Item item : items) {
                    if (item.state == State.COMPLETED) completed++;
                    if (item.state == State.NEEDS_CODE || item.state == State.WRONG_CODE) waiting++;
                    if (item.state == State.FAILED) failed++;
                }
                activity.setStatus((task.cancelled ? "已停止批量解压。" : "批次已处理。")
                        + " 已解压 " + completed + "，等待解压码 " + waiting + "，失败 " + failed + "。", failed > 0);
                if (task.expand) activity.setStatus("已解压 " + completed + "，等待解压码 " + waiting + "，失败 " + failed + "。" + task.budget.summary(), failed > 0);
                if (visible != null && visible.isShowing()) show();
            };
        });
    }
}
