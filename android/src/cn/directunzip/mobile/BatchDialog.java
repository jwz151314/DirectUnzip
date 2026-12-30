package cn.directunzip.mobile;

import android.widget.Button;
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

    private int offset;
    private Item retryFocus;
    private boolean refreshPending;
    private void scheduleRefresh() {
        if(refreshPending || activity.isDestroyed())return;
        refreshPending=true;
        activity.getWindow().getDecorView().postDelayed(()->{
            refreshPending=false;
            if(running && !activity.isDestroyed())activity.refreshTasks();
        },150);
    }
    private static final int PAGE_SIZE=12;

    void finished() { current=null;running=false; }

    void render(LinearLayout parent,boolean idle,CharSequence path) {
        List<Item> ordered=queue.snapshot();
        int pending=ordered.size();
        java.util.HashSet<Item> waiting=new java.util.HashSet<>(ordered);
        for(Item item:items)if(!waiting.contains(item))ordered.add(item);
        LinearLayout bar=activity.section(parent,"批量解压  ·  待处理 "+pending+" 项");
        bar.addView(activity.text(path.toString(),13,activity.MUTED),activity.spaced(6));
        Button folder=activity.action("更改目录",()->activity.chooseFolder(null),false);
        folder.setEnabled(idle);
        Button add=activity.action("添加文件",activity::pickBatch,false);
        add.setEnabled(idle || running);
        activity.actions(bar,folder,add);
        if(ordered.isEmpty()){
            bar.addView(activity.text("暂无任务，添加压缩包后即可开始。",14,activity.MUTED),activity.spaced(12));
            return;
        }
        Button start=activity.action("开始批量解压",()->run(null,null),true);
        start.setEnabled(idle && pending>0);
        Button clear=activity.action("清空列表",()->{
            if(!running){
                queue.clear();
                items.clear();
                offset=0;
                activity.refreshTasks();
            }
        },false);
        clear.setEnabled(idle);
        activity.actions(bar,start,clear);
        if(offset>=ordered.size())offset=(ordered.size()-1)/PAGE_SIZE*PAGE_SIZE;
        int end=Math.min(offset+PAGE_SIZE,ordered.size());
        if(ordered.size()>PAGE_SIZE) {
            Button prev=activity.action("上一页",()->{offset-=PAGE_SIZE;activity.refreshTasks();},false);
            Button next=activity.action("下一页",()->{offset+=PAGE_SIZE;activity.refreshTasks();},false);
            prev.setEnabled(offset>0);
            next.setEnabled(end<ordered.size());
            activity.actions(bar,prev,next);
        }
        for(int i=offset;i<end;i++) {
            Item item=ordered.get(i);
            LinearLayout card=activity.section(parent,null);
            card.addView(activity.heading(item.name,15,activity.INK),MainActivity.wide());
            boolean processing=item==current;
            String note=processing?"正在解压":item.label();
            if(!processing && !item.details.isEmpty())note+=" · "+item.details;
            card.addView(activity.text(note,13,item.state==State.WRONG_CODE?activity.ERROR:activity.MUTED),activity.spaced(4));
            if(i<pending && !processing) {
                Button up=activity.action("上移",()->{queue.move(item,-1);activity.refreshTasks();},false);
                Button down=activity.action("下移",()->{queue.move(item,1);activity.refreshTasks();},false);
                up.setEnabled(i>0);
                down.setEnabled(i+1<pending);
                activity.actions(card,up,down,activity.action("移除",()->{
                    if(queue.remove(item))items.remove(item);
                    activity.refreshTasks();
                },false));
            } else if(idle && (item.state==State.NEEDS_CODE || item.state==State.WRONG_CODE)) {
                EditText input=activity.secretField();
                input.setHint("解压码");
                if (item.state==State.WRONG_CODE) input.setError("解压码错误，请重新输入");
                if (retryFocus == item) {
                    retryFocus=null;
                    input.post(()->MainActivity.focusCode(input));
                }
                card.addView(input,activity.spaced(6));
                activity.actions(card,activity.action("解压此项",()->{
                    String code=input.getText().toString();
                    if(code.isEmpty()){input.setError("请输入解压码。");return;}
                    input.setText("");
                    run(Collections.singletonList(item),code);
                },true));
            }
        }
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
                activity.runOnUiThread(this::scheduleRefresh);
                task.startItem("解压", i, i + 1 + (selected == null ? queue.size() : 0));
                i++;
                task.status("正在读取或解压 " + item.name);
                try {
                    task.check();
                    try (AndroidFiles.ArchiveInput file = AndroidFiles.openArchive(activity, item.source, task)) {
                        ArchiveEngine.Package archive = file.inspect(code, task);
                        if (archive.unsupported) throw new IOException("包内包含暂不支持的条目。");
                        if (archive.encrypted && code == null) {
                            item.details = "队列结束后可在下方输入解压码。";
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
                    item.details = "请检查大小写和前后空格后重试。";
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
                int completed = 0, waiting = 0, failed = 0, wrong = 0;
                for (Item item : items) {
                    if (item.state == State.COMPLETED) completed++;
                    if (item.state == State.NEEDS_CODE) waiting++;
                    if (item.state == State.WRONG_CODE) wrong++;
                    if (item.state == State.FAILED) failed++;
                }
                activity.setStatus((task.cancelled ? "已停止批量解压。" : "批次已处理。")
                        + (wrong>0 ? " 解压码错误 " + wrong + " 项。" : "")
                        + " 已解压 " + completed + "，等待解压码 " + waiting + "，失败 " + failed + "。"
                        + (task.expand ? task.budget.summary() : ""), failed > 0 || wrong > 0);
                if (!task.cancelled && selected != null && selected.get(0).state == State.WRONG_CODE)
                    activity.promptWrongCode(()->{
                        retryFocus=selected.get(0);
                        activity.showTasks();
                    });

            };
        });
    }
}
