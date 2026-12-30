package cn.directunzip.mobile;

import android.app.Activity;
import static cn.directunzip.mobile.TransferMeter.formatSize;
import android.app.AlertDialog;
import android.content.*;
import android.content.res.ColorStateList;
import android.graphics.*;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.graphics.drawable.StateListDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.text.InputType;
import android.text.TextUtils;
import android.view.*;
import android.widget.*;

import java.io.*;
import java.util.LinkedHashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.ArrayList;
import android.provider.DocumentsContract;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public final class MainActivity extends Activity {
    private static final int OPEN = 1, FOLDER = 2, PACK_SOURCE = 3, PACK_VIDEO = 4, SAVE_VIDEO = 5, PACK_FOLDER = 6, BATCH = 7, PACK_OUTPUT = 8;
    private int ACCENT;
    private AndroidShelf shelf;
    private Button games, tools,createArchive;
    private Uri compressionSource;
    private boolean compressFolder,compressSeven;
    private TextView overlay;
    void background(Runnable action) { worker.execute(action); }

    void redraw() {
        boolean settings=utility!=null && tools.isSelected();
        int scrollY=settings?utility.getScrollY():0;
        leaveUtility();
        String secret = code.getText().toString();
        CharSequence summary = preview.getText(), message = status.getText();
        boolean recursive = nested.isChecked();
        createScreen();
        nested.setChecked(recursive);
        code.setText(secret);
        if (selected != null) selectedName.setText(selectedLabel);
        preview.setText(summary);
        status.setText(message);
        if(settings) {
            openUtility(false);
            ScrollView restored=utility;
            restored.post(()->restored.scrollTo(0,scrollY));
        }
    }

    void recover() {
        if (!canExtract()) { setStatus("请选择可读取目录的 ZIP 或封装 MP4。",true);return; }
        String secret=code.getText().toString();
        beginTransfer("逐项检测可恢复文件…", task -> {
            try (AndroidFiles.ArchiveInput input=openSelected(task)) {
                Set<String> good=input.recoverable(secret,task);
                return () -> {
                    selectMembers(good);
                    setStatus("已勾选 " + good.size() + " 个校验通过的文件。点解压保存，原包不变。",false);
                };
            }
        });
    }
    int INK, MUTED, CANVAS, FIELD, BORDER;
    int ERROR;
    private boolean dark;
    private Button members, theme, advanced, organize, pauseButton, verifyButton, vaultButton;
    private CheckBox nested;
    private Set<String> selection;
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private SharedPreferences config;
    private TextView selectedName, preview, outputName, status;
    EditText code;
    private CheckBox show;
    private Button choose, batchButton, folder, unpack, pack, stop;
    private ProgressBar progress;
    Uri selected, outputTree;
    private Uri packVideo;
    private final LinkedHashMap<Uri, Boolean> packInputs = new LinkedHashMap<>();
    private CheckBox separate, autoVerify, packResume;
    private Spinner splitSize;
    private long splitLimit() { return new long[] {0, 100, 1024, 2048}[splitSize.getSelectedItemPosition()] << 20; }

    private void estimateVideo() {
        if (packInputs.isEmpty() || packVideo == null) { packError.setText("请先选择来源和封面。"); return; }
        int count = separate.isChecked() ? packInputs.size() : 1;
        long limit = splitLimit();
        int passes = 1 + (autoVerify.isChecked() ? 1 : 0) + (limit > 0 ? 1 : 0);
        Job task = new Job();
        AlertDialog wait = new AlertDialog.Builder(this).setMessage("正在统计文件…")
                .setNegativeButton("取消",null).setCancelable(false).create();
        wait.show();
        wait.getButton(-2).setOnClickListener(v -> task.cancel());
        worker.execute(() -> {
            String message;
            try (AndroidFiles.Input cover = AndroidFiles.open(this,packVideo,task)) {
                List<VideoEngine.SourceEntry> items = new ArrayList<>();
                for (Uri uri : packInputs.keySet()) items.addAll(sources(uri,Uri.EMPTY,task));
                long size = VideoEngine.estimate(items,VideoEngine.coverLength(cover.channel,task),count);
                message = "成品约 " + formatSize(size) + " · 约 " + (long)Math.ceil(size / (20.0 * 1048576) * passes)
                        + " 秒（按 20 MiB/秒）" + (limit > 0 ? "。保留完整视频，分卷另需同等空间。" : "");
            } catch (Exception e) { message = task.cancelled ? "已取消估算" : e.getMessage(); }
            String detail = message;
            runOnUiThread(() -> {
                if (isDestroyed()) return;
                wait.dismiss();
                new AlertDialog.Builder(this).setTitle("封装估算").setMessage(detail).setPositiveButton("确定",null).show();
            });
        });
    }
    private String selectedLabel, videoCode;
    private List<Uri> parts;
    private VolumeSet volumes;
    private ArchiveEngine.Package archive;
    private Job active;
    private Runnable afterFolder;
    private TextView packInputLabel, packVideoLabel, packError;
    private EditText packCode;
    private boolean videoDraft,draftSeparate,draftVerify,draftResume;
    private int draftSplit,videoScroll;
    private Uri seededSource;
    private BatchDialog batch;

    interface Work { Runnable perform(Job job) throws Exception; }

    final class Job extends TaskControl implements TransferService.Controls {
        boolean foreground;
        private volatile boolean resetSpeed;
        @Override public boolean paused() { return paused; }
        @Override public boolean stopped() { return cancelled; }
        @Override public void toggle() {
            if (active != this || cancelled) return;
            if (paused) resetSpeed = true;
            pause(!paused);
            String label = paused ? "已暂停，点击「继续」恢复。" : "正在继续…";
            pauseButton.setText(paused ? "继续" : "暂停");
            setStatus(label,false);
            TransferService.update(this,label,progress.getProgress());
        }
        @Override public void stopWork() {
            if (active != this) return;
            cancel();
            stop.setEnabled(false);
            pauseButton.setEnabled(false);
            setStatus("正在取消…",false);
            TransferService.update(this,"正在取消…",progress.getProgress());
        }
        final boolean expand = nested.isChecked();
        final boolean english = config.getBoolean("english",false), compact = config.getBoolean("compact",false);
        String launcherHint = "";
        final TransferPolicy policy = new TransferPolicy(MainActivity.this, config);
        final AndroidFiles.Tree.Expansion budget = policy.budget;
        private String operation = "解压";
        private int index, count = 1, lastPercent = -1;
        private final TransferMeter meter = new TransferMeter();

        void startItem(String label, int position, int items) {
            operation = label;
            index = position;
            count = items;
            meter.reset();
            lastPercent = -1;
        }

        @Override public void resuming(long size) {
            meter.reset();
            status("正在校验断点 " + formatSize(size));
        }

        @Override public void bytes(long done, long total) { transfer(false, done, total); }
        @Override public void writing(long done, long total) { transfer(true, done, total); }

        private void transfer(boolean finalWrite, long done, long total) {
            if (resetSpeed) { meter.reset(); resetSpeed = false; }
            String text = meter.update(operation, finalWrite, done, total, android.os.SystemClock.elapsedRealtime());
            if (text == null) return;
            progress(meter.percent());
            status((count > 1 ? (index + 1) + "/" + count + "  " : "") + text);
        }


        void progress(int percent) {
            int overall = (int)((index * 100L + percent) / count);
            if (overall == lastPercent) return;
            lastPercent = overall;
            runOnUiThread(() -> {
                if (active != this || cancelled || paused) return;
                progress.setIndeterminate(false);
                progress.setProgress(overall);
                syncTaskProgress();
                if (overlay.getVisibility()==View.VISIBLE) overlay.setText(operation + " " + overall + "%");
                TransferService.update(this,null,overall);
            });
        }
        void status(String message) {
            runOnUiThread(() -> {
                if (active == this && !cancelled && !paused) {
                    setStatus(message, false);
                    TransferService.update(this,message,progress.getProgress());
                }
            });
        }
    }

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        TransferPolicy.usage(this);
        config = getSharedPreferences("direct-unzip", MODE_PRIVATE);
        scenes=new SceneGallery(this,config);
        String saved = config.getString("output", "");
        if (!saved.isEmpty()) outputTree = Uri.parse(saved);
        dark = config.getBoolean("dark", true);
        shelf=new AndroidShelf(this,config);
        createScreen();
        Uri initial = Intent.ACTION_VIEW.equals(getIntent().getAction()) ? getIntent().getData() : null;
        if (initial != null && "content".equals(initial.getScheme())) load(initial);
    }

    SceneGallery scenes;
    private TextView recent;
    private NightHeader movieArt;
    private Button homeTab;
    private final Runnable dailyCheck=new Runnable(){
        public void run() {
            scenes.refresh(false);
            getWindow().getDecorView().postDelayed(this,60000);
        }
    };
    @Override protected void onResume() {
        super.onResume();
        dailyCheck.run();
    }
    @Override protected void onPause() {
        getWindow().getDecorView().removeCallbacks(dailyCheck);
        super.onPause();
    }
    private void reveal(View view) {
        view.animate().cancel();
        view.setVisibility(View.VISIBLE);
        if(!android.animation.ValueAnimator.areAnimatorsEnabled()) {
            view.setTranslationY(0);
            view.setAlpha(1f);
            return;
        }
        view.setTranslationY(dp(9));
        view.setAlpha(.45f);
        view.animate().translationY(0).alpha(1).setDuration(170)
            .setInterpolator(new android.view.animation.DecelerateInterpolator()).start();
    }
    private void updateHistory() {
        String[] rows=config.getString("history","").split("\\n",4);
        StringBuilder summary=new StringBuilder();
        for(int i=0;i<Math.min(3,rows.length);i++){
            if(rows[i].isEmpty())continue;
            if(summary.length()>0)summary.append("\n\n");
            summary.append(rows[i].split(" → ",2)[0]);
        }
        recent.setText(summary.length()==0?"暂无解压记录":summary);
    }
    private ScrollView utility;
    private Button tasks,taskPause,taskStop;
    private TextView utilityStatus;
    private LinearLayout utilityBody;
    private ProgressBar taskProgress;

    // Drop the views when leaving. The queue and the active job outlive their page.
    boolean activeScreenIsHome() {return homeTab.isSelected();}
    float wallpaperAspect() {
        if(stage.getHeight()>0 && stage.getWidth()>0)return stage.getWidth()/(float)stage.getHeight();
        android.util.DisplayMetrics metrics=getResources().getDisplayMetrics();
        return metrics.widthPixels/(float)Math.max(1,metrics.heightPixels);
    }

    private boolean leaveUtility() {
        if(utility==null)return false;
        ScrollView old=utility;
        if(pack.isSelected()) {
            pack.setSelected(false);
            videoScroll=old.getScrollY();
            draftSeparate=separate.isChecked();
            draftVerify=autoVerify.isChecked();
            draftResume=packResume.isChecked();
            draftSplit=splitSize.getSelectedItemPosition();
            packCode.setText("");
            if(movieArt!=null)scenes.unbind(movieArt);
            movieArt=null;
        }
        utility=null;
        utilityBody=null;
        utilityStatus=null;
        taskProgress=null;
        taskPause=taskStop=null;
        tasks.setSelected(false);
        tools.setSelected(false);
        showHome(old);
        return true;
    }

    Button action(String name,Runnable work,boolean primary) {
        Button b=button(name,primary);
        b.setOnClickListener(v->work.run());
        return b;
    }

    void actions(LinearLayout parent,Button... buttons) {
        LinearLayout line=row();
        for(int i=0;i<buttons.length;i++) {
            LinearLayout.LayoutParams cell=weighted();
            if(i>0)cell.leftMargin=dp(7);
            line.addView(buttons[i],cell);
        }
        parent.addView(line,spaced(8));
    }

    private void openUtility(boolean queue) {
        shelf.hide();
        leaveUtility();
        utility=page();
        LinearLayout body=column();
        body.setPadding(dp(16),dp(16),dp(16),dp(24));
        utility.addView(body);
        body.addView(heading(queue?"任务队列":"应用设置",23,INK),wide());
        LinearLayout card=section(body,queue?"当前进度":"偏好与工具");
        utilityStatus=text("",14,MUTED);
        card.addView(utilityStatus,spaced(5));
        if(queue) {
            taskProgress=new ProgressBar(this,null,android.R.attr.progressBarStyleHorizontal);
            taskProgress.setProgressTintList(ColorStateList.valueOf(ACCENT));
            card.addView(taskProgress,spaced(8));
            taskPause=action("暂停任务",()->{if(active!=null)active.toggle();},false);
            taskStop=action("取消任务",()->{if(active!=null)active.stopWork();},false);
            actions(card,taskPause,taskStop);
        } else {
            utilityStatus.setText("自选图片优先显示，文件处理始终在本机完成。");
        }
        utilityBody=column();
        body.addView(utilityBody,wide());
        home.animate().cancel();
        home.setVisibility(View.GONE);
        homeTab.setSelected(false);
        (queue?tasks:tools).setSelected(true);
        stage.addView(utility,stage.indexOfChild(overlay),new FrameLayout.LayoutParams(-1,-1));
        if(queue) {
            if(batch==null)batch=new BatchDialog(this,new ArrayList<>());
            refreshTasks();
        } else shelf.settings(utilityBody);
        reveal(utility);
    }

    void refreshTasks() {
        if(utility==null || !tasks.isSelected())return;
        syncTaskProgress();
        utilityBody.removeAllViews();
        batch.render(utilityBody,active==null,outputName.getText());
    }

    private void syncTaskProgress() {
        if(taskProgress==null)return;
        utilityStatus.setText(status.getText());
        utilityStatus.setTextColor(status.getCurrentTextColor());
        taskProgress.setIndeterminate(progress.isIndeterminate());
        taskProgress.setProgress(progress.getProgress());
        boolean busy=active!=null;
        taskProgress.setVisibility(busy?View.VISIBLE:View.GONE);
        ((View)taskPause.getParent()).setVisibility(busy?View.VISIBLE:View.GONE);
        taskPause.setVisibility(busy && active.foreground?View.VISIBLE:View.GONE);
        taskStop.setVisibility(busy?View.VISIBLE:View.GONE);
        boolean canStop=busy && !active.cancelled;
        taskPause.setEnabled(canStop && active.foreground);
        taskPause.setText(active!=null && active.paused?"继续任务":"暂停任务");
        taskStop.setEnabled(canStop);
    }

    void showTasks() {
        if(utility!=null && tasks.isSelected())refreshTasks();
        else openUtility(true);
    }

    private ScrollView home;
    private FrameLayout stage;

    ScrollView page() {
        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.setClipToPadding(false);
        scroll.setBackgroundColor(CANVAS);
        return scroll;
    }

    void showLibrary(ScrollView library) {
        leaveUtility();
        home.animate().cancel();
        home.setVisibility(View.GONE);
        stage.addView(library,stage.indexOfChild(overlay),new FrameLayout.LayoutParams(-1,-1));
        reveal(library);
        games.setSelected(true);
        homeTab.setSelected(false);
    }

    void showHome(ScrollView library) {
        library.animate().cancel();
        stage.removeView(library);
        reveal(home);
        games.setSelected(false);
        homeTab.setSelected(true);
    }

    private void createScreen() {
        ACCENT=config.getInt("accent",dark?0xff6c5ad7:0xff544bc2);
        if(config.getBoolean("adaptive",false) && config.contains("wall"))ACCENT=config.getInt("sample",ACCENT);
        INK = dark ? 0xfff4f3ff : 0xff232649;
        MUTED = dark ? 0xffbec3e4 : 0xff5b6085;
        ERROR = dark ? 0xffff9b92 : 0xff9e2c2c;
        CANVAS=dark?0xff101224:0xffeff0fa;
        FIELD=dark?0xff181b30:0xfff6f7ff;
        BORDER=dark?0xff393d5a:0xffd6daef;
        setTheme(dark ? android.R.style.Theme_Material_NoActionBar : android.R.style.Theme_Material_Light_NoActionBar);
        getWindow().setStatusBarColor(CANVAS);
        getWindow().setNavigationBarColor(CANVAS);
        getWindow().getDecorView().setSystemUiVisibility(dark ? 0 :
                View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR | View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR);
        ScrollView scroll = home = page();
        LinearLayout body = column();
        body.setPadding(dp(16), dp(12), dp(16), dp(16));
        scroll.addView(body);
        stage=new FrameLayout(this);
        stage.setBackgroundColor(CANVAS);
        if (config.contains("wall")) {
            ImageView wallpaper=new PictureStyle.Photo(this);
            wallpaper.setScaleType(ImageView.ScaleType.CENTER_CROP);
            wallpaper.setAlpha(1f-config.getInt("transparency",32)/100f);
            stage.addView(wallpaper,new FrameLayout.LayoutParams(-1,-1));
            shelf.image(wallpaper,"wall",1920);
            scroll.setBackgroundColor(Color.TRANSPARENT);
        }
        stage.addView(scroll,new FrameLayout.LayoutParams(-1,-1));
        overlay=text("",13,Color.WHITE);
        overlay.setBackground(shape(ACCENT,18,0));
        overlay.setPadding(dp(14),dp(9),dp(14),dp(9));
        overlay.setMaxLines(2);
        overlay.setVisibility(View.GONE);
        overlay.setOnClickListener(v->v.setVisibility(View.GONE));
        FrameLayout.LayoutParams floatSize=new FrameLayout.LayoutParams(-2,-2,Gravity.TOP|Gravity.CENTER_HORIZONTAL);
        floatSize.topMargin=dp(36);
        stage.addView(overlay,floatSize);
        LinearLayout shell=column();
        shell.setBackgroundColor(CANVAS);
        shell.setOnApplyWindowInsetsListener((v,insets)->{
            v.setPadding(insets.getSystemWindowInsetLeft(),insets.getSystemWindowInsetTop(),
                    insets.getSystemWindowInsetRight(),insets.getSystemWindowInsetBottom());
            return insets;
        });
        shell.addView(stage,new LinearLayout.LayoutParams(-1,0,1));
        setContentView(shell);
        body.addView(banner(),wide());
        games=button("游戏库",false);
        tools=button("设置",false);
        homeTab=button("首页",false);
        homeTab.setSelected(true);
        homeTab.setOnClickListener(v->{shelf.hide();leaveUtility();home.smoothScrollTo(0,0);});
        games.setOnClickListener(v->{if(!games.isSelected())shelf.open();});
        tools.setOnClickListener(v->{if(!tools.isSelected())openUtility(false);});
        pack=button("视频封装",false);
        LinearLayout nav=row();
        nav.setPadding(dp(6),dp(5),dp(6),dp(6));
        nav.setBackgroundColor(dark?0xff1b1e36:Color.WHITE);
        tasks=button("任务中心",false);
        tasks.setOnClickListener(v->{if(!tasks.isSelected())showTasks();});
        Button[] tabs={homeTab,games,pack,tasks,tools};
        ActionIcon.Kind[] symbols={ActionIcon.Kind.HOME,ActionIcon.Kind.LIBRARY,ActionIcon.Kind.VIDEO,ActionIcon.Kind.LAYERS,ActionIcon.Kind.TOOLS};
        for(int i=0;i<tabs.length;i++) {
            Button tab=tabs[i];
            tab.setTextSize(compact()?11:12);
            tab.setCompoundDrawablesRelative(null,new ActionIcon(symbols[i],tab.getCurrentTextColor(),dp(19)),null,null);
            tab.setCompoundDrawablePadding(dp(3));
            tab.setPadding(dp(1),dp(6),dp(1),dp(6));
            tab.setBackground(new RippleDrawable(ColorStateList.valueOf(0x44766bda),
                    new android.graphics.drawable.StateListDrawable(){{
                        addState(new int[]{android.R.attr.state_selected},shape(tint(FIELD,.34f),12,0));
                        addState(new int[]{},shape(Color.TRANSPARENT,12,0));
                    }},shape(Color.WHITE,12,0)));
            nav.addView(tab,weighted());
        }
        shell.addView(nav,wide());

        NightHeader quick=hero(0);
        quick.setOrientation(LinearLayout.VERTICAL);
        quick.setGravity(Gravity.CENTER_VERTICAL);
        quick.setMinimumHeight(dp(212));
        LinearLayout quickBar=row();
        quickBar.addView(heading("✦   快速解压",13,0xffffdd99),weighted());
        quickBar.addView(shelf.pictures.button(0));
        quick.addView(quickBar,wide());
        quick.addView(heading("开始解压",24,Color.WHITE),spaced(6));
        quick.addView(text("ZIP   ·   RAR   ·   7z   ·   MP4",13,Color.WHITE),spaced(5));
        batchButton=button("批量解压",false);
        organize=button("整理与历史",false);
        organize.setOnClickListener(view->organizeSettings());
        choose=button("选择文件",true);
        icon(choose,ActionIcon.Kind.FILE);
        icon(batchButton,ActionIcon.Kind.LAYERS);
        pair(quick,choose,batchButton,18);
        body.addView(quick,spaced(10));
        LinearLayout fileSection=section(body,"打开压缩包");
        selectedName=text("分卷请长按并选齐整组",13,MUTED);
        fileSection.addView(selectedName,spaced(5));
        preview = text("选择文件后可预览包内内容", 13, MUTED);
        preview.setMaxLines(8);
        preview.setEllipsize(TextUtils.TruncateAt.END);
        preview.setPadding(dp(12), dp(9), dp(12), dp(9));
        preview.setBackground(shape(FIELD, 10, BORDER));
        fileSection.addView(preview, spaced(6));
        createArchive=action("新建压缩包 · ZIP / 7z",()->new AlertDialog.Builder(this)
            .setTitle("创建普通压缩包（不加密）")
            .setItems(new String[]{"ZIP · 文件","ZIP · 文件夹","7z · 文件","7z · 文件夹"},(d,i)->{
                if(i%2==0)openFile(60+i);
                else startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE)
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION),60+i);
            }).show(),false);
        fileSection.addView(createArchive,spaced(6));

        members = button("目录树与选择", false);
        members.setOnClickListener(view -> openMembers());
        fileSection.addView(members, spaced(6));
        LinearLayout settings = section(body, null);
        LinearLayout options = row();
        options.addView(heading("解压设置", 17, INK), weighted());
        if ("cn.directunzip.publicapp".equals(getPackageName())) {
            advanced = button("高级设置", false);
            advanced.setOnClickListener(view -> advancedSettings());
            if(!compact()) options.addView(advanced);
        }
        nested = new CheckBox(this);
        nested.setText("自动解压内层包");
        nested.setOnCheckedChangeListener((button, enabled) -> {
            if (enabled) setStatus("内层视频会沿用本次解压码，密码不同的会保留原包。", false);
        });
        checkStyle(nested);
        nested.setMinHeight(dp(40));
        settings.addView(options, wide());
        if(compact() && advanced!=null) settings.addView(advanced,spaced(6));
        LinearLayout output = row();
        outputName = text("", 14, MUTED);
        outputName.setSingleLine(false);
        output.addView(outputName, weighted());
        folder = button("选择目录", false);
        if(!compact()) output.addView(folder);
        settings.addView(output, spaced(5));
        if(compact()) settings.addView(folder,spaced(6));
        showOutput();

        LinearLayout credentials = row();
        code = secretField();
        code.setHint("解压码（加密时填写）");
        code.addTextChangedListener(new android.text.TextWatcher() {
            public void beforeTextChanged(CharSequence s,int start,int count,int after) {}
            public void onTextChanged(CharSequence s,int start,int before,int count) {}
            public void afterTextChanged(android.text.Editable value) {
                if (code.getError() == null) return;
                code.setError(null);
                if (ArchiveEngine.WrongCode.HINT.contentEquals(status.getText()))
                    setStatus("输入解压码，然后点「解压」。",false);
            }
        });
        credentials.addView(code, weighted());
        show = new CheckBox(this);
        show.setText("显示");
        checkStyle(show);
        show.setMinHeight(dp(44));
        show.setOnCheckedChangeListener((button, checked) -> {
            code.setInputType(InputType.TYPE_CLASS_TEXT |
                    (checked ? InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD : InputType.TYPE_TEXT_VARIATION_PASSWORD));
            code.setSelection(code.length());
        });
        credentials.addView(show);
        settings.addView(credentials, spaced(6));
        verifyButton = button("完整性检测",false);
        verifyButton.setOnClickListener(view -> checkArchive("verify"));
        vaultButton = button("本地密码本",false);
        vaultButton.setOnClickListener(view -> vaultMenu());
        pair(settings,verifyButton,vaultButton,8);
        if(compact()) {
            settings.addView(nested,spaced(6));
            settings.addView(organize,spaced(4));
        } else {
            LinearLayout extras=row();
            extras.addView(nested,weighted());
            extras.addView(organize);
            settings.addView(extras,spaced(6));
        }

        LinearLayout extraction = row();
        unpack = button("解压", true);
        LinearLayout.LayoutParams unpackSize = weighted();
        extraction.addView(unpack, unpackSize);
        settings.addView(extraction, spaced(10));

        LinearLayout footer = section(body, null);
        footer.setPadding(dp(15),dp(6),dp(15),dp(10));
        progress = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        progress.setMax(100);
        progress.setProgressTintList(ColorStateList.valueOf(ACCENT));
        LinearLayout.LayoutParams progressSize = spaced(7);
        progressSize.height = dp(8);
        footer.addView(progress, progressSize);
        LinearLayout footerStatus = row();
        status = text("等待选择文件", 13, MUTED);
        status.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        footer.addView(status,spaced(6));
        pauseButton = button("暂停",false);
        pauseButton.setOnClickListener(view -> { if (active != null) active.toggle(); });
        footerStatus.addView(pauseButton,weighted());
        stop = button("取消", false);
        LinearLayout.LayoutParams stopSize=weighted();
        stopSize.leftMargin=dp(8);
        footerStatus.addView(stop,stopSize);
        footer.addView(footerStatus, spaced(5));
        body.removeView(footer);
        body.addView(footer,2);
        LinearLayout history=section(body,null);
        LinearLayout recentTitle=row();
        recentTitle.addView(heading("最近使用",17,INK),weighted());
        Button all=button("查看全部",false);
        all.setOnClickListener(v->organizeSettings());
        recentTitle.addView(all);
        history.addView(recentTitle,wide());
        recent=text("",13,MUTED);
        updateHistory();
        history.addView(recent,spaced(8));
        body.removeView(history);
        body.addView(history,3);
        choose.setOnClickListener(view -> openFile(OPEN));
        batchButton.setOnClickListener(view -> showTasks());
        folder.setOnClickListener(view -> chooseFolder(null));
        unpack.setOnClickListener(view -> extract());
        pack.setOnClickListener(view -> packaging());
        stop.setOnClickListener(view -> {
            if (active == null) return;
            active.stopWork();
        });
        updateControls();
    }

    int dp(int size) { return Math.round(size * getResources().getDisplayMetrics().density); }

    LinearLayout column() {
        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        return layout;
    }

    LinearLayout row() {
        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.HORIZONTAL);
        layout.setGravity(Gravity.CENTER_VERTICAL);
        return layout;
    }

    LinearLayout.LayoutParams spaced(int top) {
        LinearLayout.LayoutParams layout = wide();
        layout.topMargin = dp(top);
        return layout;
    }

    GradientDrawable shape(int color, int radius, int stroke) {
        GradientDrawable shape = new GradientDrawable();
        shape.setColor(color);
        shape.setCornerRadius(dp(radius));
        if (stroke != 0) shape.setStroke(dp(1), stroke);
        return shape;
    }

    LinearLayout section(LinearLayout body, String title) {
        LinearLayout section = column();
        section.setPadding(dp(15), dp(13), dp(15), dp(14));
        section.setBackground(shape(dark ? 0xff1e2139 : 0xffffffff, 16, BORDER));
        section.setElevation(dp(2));
        if(Build.VERSION.SDK_INT>=28) section.setOutlineSpotShadowColor(0xff7776ab);
        if (title != null) {
            TextView label = heading(title, 17, INK);
            if (Build.VERSION.SDK_INT >= 28) label.setAccessibilityHeading(true);
            section.addView(label, wide());
        }
        body.addView(section, spaced(10));
        return section;
    }

    void switchTheme() {theme.performClick();}

    private LinearLayout banner() {
        LinearLayout banner=row();
        ImageView mark = new ImageView(this);
        mark.setImageResource(getApplicationInfo().icon);
        mark.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        LinearLayout.LayoutParams icon = new LinearLayout.LayoutParams(dp(38), dp(38));
        icon.rightMargin = dp(8);
        banner.addView(mark, icon);
        LinearLayout labels = column();
        TextView title = heading("解读", 24, INK);
        if (Build.VERSION.SDK_INT >= 28) title.setAccessibilityHeading(true);
        labels.addView(title, wide());
        labels.addView(text(config.getString("dailyScene","").isEmpty()?"仅在本机处理":"每日换图已开启",11,MUTED),spaced(2));
        banner.addView(labels, weighted());
        theme = button(dark ? "浅色模式" : "深色模式", false);
        theme.setOnClickListener(view -> {
            dark = !dark;
            config.edit().putBoolean("dark", dark).apply();
            redraw();
        });
        if(compact()) {
            LinearLayout header=column();
            header.addView(banner,wide());
            header.addView(theme,spaced(8));
            return header;
        }
        banner.addView(theme);
        return banner;
    }

    TextView heading(String contents, int size, int color) {
        TextView label = text(contents, size, color);
        label.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        if(color==Color.WHITE) label.setShadowLayer(dp(5),0,dp(1),0xcc151637);
        if(size==17 && color==INK) {
            label.setCompoundDrawablesRelative(new ActionIcon(ActionIcon.Kind.STAR,
                    dark?0xffffcf84:ACCENT,dp(18)),null,null,null);
            label.setCompoundDrawablePadding(dp(6));
        }
        return label;
    }

    TextView text(String contents, int size, int color) {
        TextView text = new TextView(this);
        text.setText(contents);
        text.setTextSize(size);
        text.setTextColor(color);
        return text;
    }

    private int tint(int base,float amount) {
        return Color.rgb(Math.round(Color.red(base)*(1-amount)+Color.red(ACCENT)*amount),
                Math.round(Color.green(base)*(1-amount)+Color.green(ACCENT)*amount),
                Math.round(Color.blue(base)*(1-amount)+Color.blue(ACCENT)*amount));
    }

    NightHeader hero(int slot) {
        NightHeader hero=new NightHeader(this);
        if(slot==0 || slot==1)shelf.pictures.bind(hero,slot);
        else scenes.bind(hero,slot);
        return hero;
    }
    void cover(ImageView image,int slot) {scenes.bind(image,slot);}
    void selectScene(String mode) {
        if(mode.equals(config.getString("dailyScene","")))return;
        Runnable save=()->{
            config.edit().putString("dailyScene",mode).apply();
            scenes.refresh(true);
            redraw();
        };
        if(mode.isEmpty()){save.run();return;}
        String site="art".equals(mode)?"gakaisozai.up.seesaa.net":"thumb.wikimedia.org";
        new AlertDialog.Builder(this).setTitle("开启每日换图？")
            .setMessage("每天按需加载背景。"+site+" 可见 IP 地址。文件、游戏信息和自选图片留在本机。")
            .setNegativeButton("取消",null).setPositiveButton("开启",(a,b)->save.run()).show();
    }

    void checkStyle(CheckBox check) {
        check.setTextColor(new ColorStateList(new int[][]{{-android.R.attr.state_enabled},{}},
                new int[]{MUTED,INK}));
        check.setButtonTintList(new ColorStateList(new int[][]{{android.R.attr.state_checked},{}},
                new int[]{dark?tint(Color.WHITE,.40f):ACCENT,MUTED}));
    }

    boolean compact() {
        android.content.res.Configuration cfg=getResources().getConfiguration();
        return cfg.screenWidthDp<350*cfg.fontScale;
    }

    void pair(LinearLayout parent,View left,View right,int margin) {
        if(compact()) {
            parent.addView(left,spaced(margin));
            parent.addView(right,spaced(7));
        } else {
            LinearLayout line=row();
            line.addView(left,weighted());
            LinearLayout.LayoutParams second=weighted();
            second.leftMargin=dp(9);
            line.addView(right,second);
            parent.addView(line,spaced(margin));
        }
    }

    void icon(Button button,ActionIcon.Kind kind) {
        button.setCompoundDrawablePadding(dp(5));
        button.setCompoundDrawablesRelative(new ActionIcon(kind,button.getCurrentTextColor(),dp(18)),null,null,null);
    }

    private android.animation.Animator scale(Button button,float value,int ms) {
        android.animation.ObjectAnimator move=android.animation.ObjectAnimator.ofPropertyValuesHolder(button,
                android.animation.PropertyValuesHolder.ofFloat(View.SCALE_X,value),
                android.animation.PropertyValuesHolder.ofFloat(View.SCALE_Y,value));
        move.setDuration(ms);
        return move;
    }

    Button button(String title, boolean primary) {
        Button button = new Button(this);
        button.setAllCaps(false);
        button.setText(title);
        button.setTextSize(14);
        button.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        button.setSingleLine(false);
        button.setEllipsize(null);
        button.setMinHeight(dp(48));
        button.setMinimumHeight(dp(48));
        button.setMinWidth(0);
        button.setMinimumWidth(0);
        int[] disabled={-android.R.attr.state_enabled};
        int[] pressed={android.R.attr.state_pressed,android.R.attr.state_enabled};
        int[] normal={};
        StateListDrawable surface=new StateListDrawable();
        surface.addState(disabled,shape(FIELD,13,BORDER));
        surface.addState(pressed,shape(primary?tint(Color.BLACK,0.76f):tint(FIELD,0.30f),13,0));
        surface.addState(new int[]{android.R.attr.state_focused},shape(primary?ACCENT:FIELD,13,primary?INK:ACCENT));
        if(primary) {
            GradientDrawable gradient=new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                    new int[]{tint(Color.WHITE,0.91f),ACCENT,tint(Color.BLACK,0.84f)});
            gradient.setCornerRadius(dp(13));
            gradient.setStroke(dp(1),0x18ffffff);
            surface.addState(normal,gradient);
        } else surface.addState(normal,shape(tint(dark?FIELD:Color.WHITE,dark?0.18f:0.045f),13,tint(BORDER,0.06f)));
        button.setBackground(new RippleDrawable(ColorStateList.valueOf(primary || dark?0x55ffffff:
                (ACCENT & 0x00ffffff) | 0x38000000),surface,shape(Color.WHITE,13,0)));
        button.setPadding(dp(10),dp(7),dp(10),dp(7));
        button.setTextColor(new ColorStateList(new int[][]{disabled,normal},
                new int[]{MUTED,primary?Color.WHITE:dark?INK:tint(Color.BLACK,0.86f)}));
        android.animation.StateListAnimator feedback=new android.animation.StateListAnimator();
        feedback.addState(pressed,scale(button,0.95f,68));
        feedback.addState(normal,scale(button,1f,170));
        button.setStateListAnimator(feedback);
        return button;
    }

    EditText secretField() {
        EditText field = new EditText(this);
        field.setSingleLine(true);
        field.setTextSize(14);
        field.setTextColor(INK);
        field.setHintTextColor(MUTED);
        field.setPadding(dp(10), 0, dp(6), 0);
        field.setMinHeight(dp(44));
        StateListDrawable frame=new StateListDrawable();
        frame.addState(new int[]{android.R.attr.state_focused},shape(FIELD,10,dark?0xffbfb8ff:ACCENT));
        frame.addState(new int[]{},shape(FIELD,10,BORDER));
        field.setBackground(frame);
        field.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        return field;
    }

    static LinearLayout.LayoutParams weighted() { return new LinearLayout.LayoutParams(0, -2, 1); }
    static LinearLayout.LayoutParams wide() { return new LinearLayout.LayoutParams(-1, -2); }

    void setStatus(String message, boolean error) {
        status.setText(message);
        if (overlay != null && overlay.getVisibility()==View.VISIBLE) overlay.setText(message);
        status.setTextColor(error ? ERROR : MUTED);
        if(utilityStatus!=null) {
            utilityStatus.setText(message);
            utilityStatus.setTextColor(status.getCurrentTextColor());
            syncTaskProgress();
        }
    }

    private void updateControls() {
        boolean idle = active == null;
        boolean available = idle && archive != null && !archive.unsupported;
        createArchive.setEnabled(idle);
        choose.setEnabled(idle);
        theme.setEnabled(idle);
        games.setEnabled(idle);
        tools.setEnabled(idle);
        if (idle) overlay.setVisibility(View.GONE);
        nested.setEnabled(idle);
        updateHistory();
        if (advanced != null) advanced.setEnabled(idle);
        preview.setVisibility(selected==null && archive==null ? View.GONE : View.VISIBLE);
        members.setVisibility(archive == null ? View.GONE : View.VISIBLE);
        members.setEnabled(available);
        batchButton.setEnabled(idle || batch != null && batch.running);
        verifyButton.setEnabled(available);
        vaultButton.setEnabled(idle);
        pauseButton.setVisibility(!idle && active.foreground ? View.VISIBLE : View.GONE);
        pauseButton.setEnabled(!idle && !active.cancelled);
        pauseButton.setText(!idle && active.paused ? "继续" : "暂停");
        organize.setEnabled(idle);
        folder.setEnabled(idle);
        pack.setEnabled(idle);
        unpack.setEnabled(available);
        code.setEnabled(available && archive.encrypted);
        show.setEnabled(code.isEnabled());
        stop.setEnabled(!idle && !active.cancelled);
        stop.setVisibility(idle ? View.GONE : View.VISIBLE);
        if(utility!=null && tools.isSelected()) {
            if(!idle)showTasks();
        } else refreshTasks();
    }

    void begin(String message, Work work) { startWork(message,work,false); }
    void beginTransfer(String message, Work work) { startWork(message,work,true); }

    static void focusCode(EditText field) {
        field.requestFocus();
        field.selectAll();
        field.post(() -> {
            if (!field.isShown() || !field.hasFocus()) return;
            field.requestRectangleOnScreen(new Rect(0,0,field.getWidth(),field.getHeight()));
            android.view.inputmethod.InputMethodManager keyboard =
                    (android.view.inputmethod.InputMethodManager)field.getContext().getSystemService(INPUT_METHOD_SERVICE);
            if (keyboard != null) keyboard.showSoftInput(field,android.view.inputmethod.InputMethodManager.SHOW_IMPLICIT);
        });
    }

    void promptWrongCode(Runnable retry) {
        if (isDestroyed() || isFinishing()) return;
        new AlertDialog.Builder(this).setTitle("解压码错误")
                .setMessage("请检查大小写以及开头或结尾是否多了空格。")
                .setNegativeButton("关闭",null)
                .setPositiveButton("重新输入",(d,i)->retry.run()).show();
    }

    private void wrongCode() {
        show.setChecked(false);
        setStatus(ArchiveEngine.WrongCode.HINT,true);
        code.setError("解压码错误，请重新输入");
        promptWrongCode(()->{
            shelf.hide();
            leaveUtility();
            focusCode(code);
        });
    }

    private void startWork(String message, Work work, boolean foreground) {
        if (active != null) return;
        Job task = new Job();
        active = task;
        task.foreground = foreground;
        if (config.getBoolean("float",true)) overlay.setVisibility(View.VISIBLE);
        if (foreground) {
            if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS)
                    != android.content.pm.PackageManager.PERMISSION_GRANTED && !config.getBoolean("notificationAsked",false)) {
                config.edit().putBoolean("notificationAsked",true).apply();
                requestPermissions(new String[]{android.Manifest.permission.POST_NOTIFICATIONS}, 118);
            }
            if (!TransferService.begin(this,task,message))
                Toast.makeText(this,"后台服务不可用，请保持应用在前台。",Toast.LENGTH_LONG).show();
        }
        progress.setProgress(0);
        progress.setIndeterminate(true);
        setStatus(message, false);
        updateControls();
        worker.execute(() -> {
            Runnable result;
            try {
                task.check();
                result = work.perform(task);
            } catch (Exception failure) {
                String detail = failure.getMessage();
                boolean cancelled = task.cancelled;
                if (!cancelled && failure instanceof ArchiveEngine.WrongCode) result = this::wrongCode;
                else result = () -> setStatus(cancelled ? "操作已取消。" + (task.policy.canResume ? "大文件可用相同设置重试续传。" : "")
                        : detail == null || detail.isEmpty() ? "操作失败。" : detail, !cancelled);
            }
            Runnable complete = result;
            runOnUiThread(() -> {
                if (task.foreground) TransferService.finish(task);
                if (batch != null && batch.running) batch.finished();
                if (isDestroyed() || active != task) return;
                active = null;
                progress.setIndeterminate(false);
                complete.run();
                updateControls();
            });
        });
    }

    private void openFile(int action) {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT).setType("*/*");
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
        if (action == BATCH || action == PACK_SOURCE || action == OPEN) intent.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
        startActivityForResult(intent, action);
    }

    void pickBatch() { openFile(BATCH); }

    void chooseFolder(Runnable action) {
        afterFolder = action;
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE);
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION |
                Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
        startActivityForResult(intent, FOLDER);
    }

    @Override protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (result != RESULT_OK || data == null || (request != OPEN && request != BATCH && request != PACK_SOURCE && data.getData() == null)) {
            if (request == FOLDER) afterFolder = null;
            if(request==64)compressionSource=null;
            if (request == SAVE_VIDEO || request == PACK_OUTPUT) videoCode = null;
            return;
        }
        Uri uri = data.getData();
        if(request>=60 && request<=63) {
            compressionSource=uri;
            compressFolder=request%2==1;
            compressSeven=request>=62;
            startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE)
                .putExtra(Intent.EXTRA_TITLE,"选择压缩包保存目录")
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION|Intent.FLAG_GRANT_WRITE_URI_PERMISSION),64);
            return;
        }
        if(request==64) {
            final Uri original=compressionSource;
            compressionSource=null;
            final boolean folderSource=compressFolder,seven=compressSeven;
            if(original==null){setStatus("请重新选择压缩来源。",true);return;}
            beginTransfer("正在创建压缩包…",task->{
                task.startItem(seven?"创建 7z":"创建 ZIP",0,1);
                String file=OrdinaryArchive.create(this,original,folderSource,uri,seven,task,task::progress);
                return ()->{progress.setProgress(100);setStatus("压缩完成 · "+file,false);};
            });
            return;
        }
        if (request == BATCH || request == PACK_SOURCE || (request == OPEN && data.getClipData() != null)) {
            Set<Uri> sources = new LinkedHashSet<>();
            ClipData clips = data.getClipData();
            if (clips != null) {
                for (int i = 0; i < clips.getItemCount(); i++) {
                    Uri source = clips.getItemAt(i).getUri();
                    if (source != null) sources.add(source);
                }
            }
            if (uri != null) sources.add(uri);
            if (request == OPEN) {
                if (sources.size() == 1) load(sources.iterator().next());
                else if (!sources.isEmpty()) {
                    try {
                        List<String> labels = new ArrayList<>();
                        for (Uri source : sources) labels.add(label(source));
                        VolumeSet group = new VolumeSet(labels);
                        parts = new ArrayList<>(sources);
                        volumes = group;
                        loadSelected(parts.get(group.indices.get(group.lead)));
                    } catch (IOException error) {
                        selected = null;
                        selection = null;
                        archive = null;
                        parts = null;
                        volumes = null;
                        selectedName.setText("分卷请长按并选齐整组");
                        preview.setText("选择文件后可预览包内内容");
                        code.setText("");
                        show.setChecked(false);
                        updateControls();
                        setStatus(error.getMessage(), true);
                    }
                }
            } else if (request == PACK_SOURCE) {
                for (Uri source : sources) packInputs.put(source, false);
                if (packInputLabel != null) packInputLabel.setText(packSourceName());
            } else if (!sources.isEmpty()) {
                if (batch == null) batch = new BatchDialog(this, sources);
                else batch.append(sources);
                showTasks();
            }
            return;
        }
        if (uri == null) return;
        if(request==PageArtwork.PICK_HOME || request==PageArtwork.PICK_LIBRARY) {
            shelf.pictures.update(request-PageArtwork.PICK_HOME,uri);
            return;
        }
        if(request==41 || request==42) {shelf.result(request,uri);return;}
        if (request != SAVE_VIDEO) {
            try { getContentResolver().takePersistableUriPermission(uri,
                    data.getFlags() & (Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION)); }
            catch (SecurityException ignored) { }
        }
        if (request >= 40 && request <= 51) { shelf.result(request,uri); return; }
        switch (request) {
            case OPEN: load(uri); break;
            case FOLDER:
                outputTree = uri;
                config.edit().putString("output", uri.toString()).apply();
                showOutput();
                refreshTasks();
                Runnable action = afterFolder;
                afterFolder = null;
                if (action != null) action.run();
                break;
            case PACK_FOLDER:
                packInputs.put(uri, true);
                if (packInputLabel != null) packInputLabel.setText(packSourceName());
                break;
            case PACK_VIDEO:
                packVideo = uri;
                if(movieArt!=null)videoFrame(uri,movieArt);
                if (packVideoLabel != null) packVideoLabel.setText(label(uri));
                break;
            case SAVE_VIDEO: createVideos(uri, false); break;
            case PACK_OUTPUT: createVideos(uri, true); break;
            default: break;
        }
    }

    String label(Uri uri) { return AndroidFiles.name(getContentResolver(), uri, "已选择文件"); }

    private String sourceName(Uri uri) {
        return Boolean.TRUE.equals(packInputs.get(uri)) ?
                AndroidFiles.name(getContentResolver(), AndroidFiles.root(uri), "文件夹") : label(uri);
    }

    private String packSourceName() {
        if (packInputs.isEmpty()) return "尚未选择文件或文件夹";
        StringBuilder names = new StringBuilder();
        for (Uri uri : packInputs.keySet()) {
            if (names.length() > 0) names.append("、");
            names.append(sourceName(uri));
        }
        return packInputs.size() + " 项 · " + names;
    }

    private String videoName(Uri source) {
        String name = sourceName(source);
        return AndroidFiles.fileName(packInputs.get(source) ? name : AndroidFiles.withoutExtension(name), "封装视频") + ".封装.mp4";
    }

    private void showOutput() {
        outputName.setText(outputTree == null ? "输出目录 · 尚未选择"
                : "输出目录 · " + AndroidFiles.name(getContentResolver(), AndroidFiles.root(outputTree), "已授权目录"));
    }

    private AndroidFiles.ArchiveInput openSelected(Job task) throws IOException {
        if (volumes == null) return AndroidFiles.openArchive(this, selected, task);
        task.status("正在缓存 " + parts.size() + " 卷，请留出足够空间…");
        return AndroidFiles.openVolumes(this, parts, volumes, task);
    }

    private void load(Uri uri) {
        parts = null;
        volumes = null;
        loadSelected(uri);
    }

    private void loadSelected(Uri uri) {
        if (active != null) return;
        selected = uri;
        selection = null;
        selectedLabel = label(uri);
        selectedName.setText(selectedLabel);
        archive = null;
        code.setText("");
        show.setChecked(false);
        preview.setText("识别后可预览包内内容");
        begin("正在识别压缩包…", task -> {
            ArchiveEngine.Package found;
            if (volumes == null && selectedLabel.matches("(?i).+\\.(part[0-9]+\\.rar|z[0-9]{2,}|[0-9]{3,})"))
                throw new IOException("请长按文件，一次选齐同一组分卷，包括 ZIP 末卷。");
            try (AndroidFiles.ArchiveInput file = openSelected(task)) {
                found = file.inspect(null, task);
            }
            return () -> {
                archive = found;
                StringBuilder summary = new StringBuilder(found.format());
                if (found.hiddenDirectory) summary.append(" · 文件列表已加密");
                else summary.append(" · ").append(found.items.size()).append(" 项 · ").append(formatSize(found.total));
                long risky=found.items.stream().filter(i -> !i.directory && ArchiveEngine.runnable(i.name)).count();
                if (risky>0) summary.append("\n含 ").append(risky).append(" 个程序或脚本，请核对来源。");
                int count = Math.min(risky>0 ? 5 : 6, found.items.size());
                for (int i = 0; i < count; i++) {
                    ArchiveEngine.Entry entry = found.items.get(i);
                    summary.append('\n').append(entry.name.replace('\n', ' ').replace('\r', ' '));
                    if (entry.keyBytes != 0) summary.append(" · AES-").append(entry.keyBytes * 8);
                }
                preview.setText(summary);
                setStatus(ArchiveEngine.formatHint(selectedLabel,found) + (found.unsupported ? "包内包含暂不支持的条目。"
                        : found.encrypted ? "输入解压码，然后点「解压」。" : GamePlan.risky(selectedLabel) ? "路径较长或含特殊字符，可在「整理与历史」启用英文路径。" : "选择输出目录后即可解压。"),
                        found.unsupported);
            };
        });
    }

    void previewMember(String name) {
        if (!canExtract()) return;
        String password = code.getText().toString();
        Job task = new Job();
        active = task;
        updateControls();
        AlertDialog wait = new AlertDialog.Builder(this).setTitle("文件预览")
                .setMessage("正在读取并校验文件…").setNegativeButton("取消", null).create();
        wait.setCancelable(false);
        wait.show();
        wait.getButton(AlertDialog.BUTTON_NEGATIVE).setOnClickListener(v -> {
            task.cancelled = true;
            wait.setMessage("正在取消…");
        });
        worker.execute(() -> {
            Bitmap image = null;
            boolean rejected = false;
            String message = "";
            try (AndroidFiles.ArchiveInput file = openSelected(task)) {
                ArchiveEngine.Package fresh = file.inspect(password, task);
                FilePreview output = new FilePreview(fresh, name, password);
                file.extract(fresh, password, output, ignored -> {}, task);
                task.check();
                if (output.image) {
                    byte[] bytes = output.bytes.toByteArray();
                    BitmapFactory.Options options = new BitmapFactory.Options();
                    options.inJustDecodeBounds = true;
                    BitmapFactory.decodeByteArray(bytes,0,bytes.length,options);
                    if (!("image/jpeg".equals(options.outMimeType) || "image/png".equals(options.outMimeType) || "image/webp".equals(options.outMimeType))
                            || options.outWidth <= 0 || options.outHeight <= 0 || (long)options.outWidth * options.outHeight > 12000000)
                        throw new IOException("图片格式无效或超过 1200 万像素。");
                    options.inJustDecodeBounds = false;
                    options.inSampleSize = 1;
                    while (Math.max(options.outWidth,options.outHeight) / options.inSampleSize > 2048) options.inSampleSize *= 2;
                    image = BitmapFactory.decodeByteArray(bytes,0,bytes.length,options);
                    if (image == null) throw new IOException("图片解码失败。");
                } else message = output.text();
            } catch (ArchiveEngine.WrongCode wrong) { rejected = true; }
            catch (Exception error) { image = null; message = "无法预览。 " + error.getMessage(); }
            boolean invalidCode = rejected;
            String contents = message;
            Bitmap bitmap = image;
            runOnUiThread(() -> {
                if (isDestroyed() || active != task) return;
                active = null;
                wait.dismiss();
                updateControls();
                if (task.cancelled) return;
                if (invalidCode) { wrongCode(); return; }
                AlertDialog.Builder view = new AlertDialog.Builder(this).setTitle(name).setPositiveButton("关闭",null);
                if (bitmap != null) {
                    ImageView picture = new ImageView(this);
                    picture.setAdjustViewBounds(true);
                    picture.setImageBitmap(bitmap);
                    view.setView(picture);
                } else {
                    ScrollView scroll = new ScrollView(this);
                    TextView text = text(contents,14,INK);
                    text.setPadding(dp(20),dp(12),dp(20),dp(12));
                    text.setTextIsSelectable(true);
                    scroll.addView(text);
                    view.setView(scroll);
                }
                view.show();
            });
        });
    }

    private void openMembers() {
        if (!canExtract()) return;
        if (!archive.hiddenDirectory) {
            new MemberPicker(this, archive, selection).show();
            return;
        }
        String entered = code.getText().toString();
        if (entered.isEmpty()) { setStatus("请输入解压码以查看加密目录。", true); return; }
        begin("正在读取加密目录…", task -> {
            try (AndroidFiles.ArchiveInput file = openSelected(task)) {
                ArchiveEngine.Package unlocked = file.inspect(entered, task);
                if (unlocked.hiddenDirectory) throw new IOException("无法读取加密目录。");
                return () -> {
                    archive = unlocked;
                    preview.setText(unlocked.format() + " · " + unlocked.items.size() + " 项");
                    new MemberPicker(this, archive, selection).show();
                    setStatus("目录已解锁。", false);
                };
            }
        });
    }

    void selectMembers(Set<String> chosen) {
        selection = chosen.size() == archive.items.size() ? null : chosen;
        long bytes=archive.items.stream().filter(i -> chosen.contains(i.name)).mapToLong(i -> i.size).sum();
        preview.setText(archive.format() + " · 已选 " + chosen.size() + " / " + archive.items.size() + " 项 · " + formatSize(bytes));
        setStatus("点击「解压」提取勾选的内容。", false);
    }

    boolean canExtract() {
        return active == null && archive != null && !archive.unsupported;
    }

    String extractionName() {
        return AndroidFiles.fileName(volumes == null ? AndroidFiles.withoutExtension(selectedLabel) : volumes.stem, "解压结果");
    }

    private EditText limitField(LinearLayout form, String title, String key, int fallback) {
        LinearLayout line = row();
        line.addView(text(title, 14, INK), weighted());
        EditText input = new EditText(this);
        input.setInputType(InputType.TYPE_CLASS_NUMBER);
        input.setTextColor(INK);
        input.setSingleLine(true);
        input.setText(Integer.toString(config.getInt(key, fallback)));
        input.setSelectAllOnFocus(true);
        input.setContentDescription(title);
        line.addView(input, new LinearLayout.LayoutParams(dp(94), -2));
        form.addView(line, wide());
        return input;
    }

    private int readLimit(EditText input, int maximum) {
        try {
            int value = Integer.parseInt(input.getText().toString());
            if (value >= 1 && value <= maximum) return value;
        } catch (NumberFormatException ignored) { }
        input.requestFocus();
        input.setError("请输入 1 到 " + maximum + " 的整数");
        return 0;
    }

    private CheckBox option(LinearLayout parent, String title, String key, boolean fallback) {
        CheckBox box = new CheckBox(this);
        box.setTextColor(INK);
        box.setText(title);
        box.setChecked(config.getBoolean(key, fallback));
        parent.addView(box, spaced(6));
        return box;
    }

    private void organizeSettings() {
        ScrollView scroll = new ScrollView(this);
        LinearLayout form = column();
        form.setPadding(dp(20),dp(6),dp(20),dp(12));
        scroll.addView(form);
        CheckBox english = option(form,"智能英文路径","english",false);
        String parent = outputTree == null ? "" : DocumentsContract.getTreeDocumentId(outputTree);
        form.addView(text("用 Game 或 Game_启动程序名作为结果目录，包内文件不改名。"
                + (GamePlan.risky(parent) ? "建议选择简短的英文父目录。" : ""),13,MUTED));
        CheckBox compact = option(form,"智能目录整理","compact",false);
        form.addView(text("合并所选内容共同的外层目录，保留分支和空目录。",13,MUTED));
        CheckBox remember = option(form,"本机保留最近 30 条成功记录","remember",true);
        form.addView(text("仅记录时间、文件名、结果位置和启动程序提示。不保存密码。",13,MUTED));
        form.addView(heading("解压历史",16,INK),spaced(12));
        TextView rows = text(config.getString("history","暂无解压记录").replace("\n","\n\n"),14,MUTED);
        rows.setTextIsSelectable(true);
        Button clear = button("清空历史", false);
        clear.setOnClickListener(v -> new AlertDialog.Builder(this).setMessage("清空本机解压记录？不会删除解压文件。")
                .setNegativeButton("取消",null).setPositiveButton("清空",(d,w) -> {
                    config.edit().remove("history").apply();
                    rows.setText("暂无解压记录");
                    updateHistory();
                }).show());
        form.addView(clear,spaced(6));
        form.addView(rows,spaced(10));
        new AlertDialog.Builder(this).setTitle("目录整理与解压历史").setView(scroll)
                .setNegativeButton("取消",null).setPositiveButton("保存",(d,w) -> {
                    config.edit().putBoolean("english",english.isChecked()).putBoolean("compact",compact.isChecked())
                            .putBoolean("remember",remember.isChecked()).apply();
                    setStatus("目录整理设置已保存。",false);
                }).show();
    }

    private void advancedSettings() {
        ScrollView scroll = new ScrollView(this);
        LinearLayout form = column();
        form.setBackgroundColor(CANVAS);
        form.setPadding(dp(18), dp(12), dp(18), dp(16));
        scroll.addView(form);
        EditText size = limitField(form, "内层累计上限（GiB）", "capacity", 4);
        CheckBox unlimited = new CheckBox(this);
        unlimited.setText("解除容量限制，仍检查磁盘空间");
        unlimited.setTextColor(INK);
        unlimited.setChecked(config.getBoolean("unlimited", false));
        size.setEnabled(!unlimited.isChecked());
        unlimited.setOnCheckedChangeListener((button, checked) -> size.setEnabled(!checked));
        form.addView(unlimited);
        EditText depth = limitField(form, "普通内层包深度", "depth", 3);
        EditText video = limitField(form, "同密码视频深度", "videoDepth", 64);
        form.addView(text("深度 1–64 层。内层最多 64 个包、2 万项，预留 64 MiB。", 13, MUTED));
        form.addView(heading("解压模式", 15, INK), spaced(10));
        RadioGroup modes = new RadioGroup(this);
        modes.setOrientation(RadioGroup.HORIZONTAL);
        for (String label : new String[] { "极速", "稳定", "智能" }) {
            RadioButton option = new RadioButton(this);
            option.setId(View.generateViewId());
            option.setText(label);
            option.setTextColor(INK);
            option.setTextSize(14);
            option.setButtonTintList(ColorStateList.valueOf(ACCENT));
            modes.addView(option, new RadioGroup.LayoutParams(0, dp(44), 1));
        }
        form.addView(modes, wide());
        TextView explanation = text("", 13, MUTED);
        form.addView(explanation, wide());
        modes.setOnCheckedChangeListener((group, id) -> {
            int mode = group.indexOfChild(group.findViewById(id));
            explanation.setText(mode == TransferPolicy.STABLE
                    ? "稳定模式：单个文件从 8 MiB 起使用加密断点。中断后用原设置重试，额外占用空间和写入时间。"
                    : mode == TransferPolicy.SMART
                    ? "智能模式：优先续传已有断点。单个文件达到 4 GiB 且缓存空间充足时自动启用断点。"
                    : "极速模式：直接写入，不创建断点。适合日常解压，中断后需重新开始。");
        });
        int selectedMode = config.getInt("extractionMode", TransferPolicy.FAST);
        modes.check(modes.getChildAt(selectedMode >= 0 && selectedMode < 3 ? selectedMode : 0).getId());
        CheckBox resume = new CheckBox(this);
        resume.setText("视频封装断点续传（8 MiB 起，关闭更快）");
        resume.setTextColor(INK);
        resume.setChecked(config.getBoolean("resume", false));
        form.addView(resume, spaced(10));
        form.addView(text("断点使用设备密钥加密，超过 7 天自动清理。", 13, MUTED));
        TextView usage = text("断点占用 " + formatSize(TransferPolicy.usage(this)), 13, MUTED);
        form.addView(usage, spaced(4));
        Button clear = button("清除断点", false);
        clear.setOnClickListener(v -> new AlertDialog.Builder(this).setMessage("清除未完成的断点？之后需要从头开始。")
                .setNegativeButton("取消", null).setPositiveButton("清除", (dlg, which) ->
                    { clear.setText(TransferPolicy.clear(this) ? "已清除" : "部分未清除");
                        usage.setText("断点占用 " + formatSize(TransferPolicy.usage(this))); }).show());
        form.addView(clear, spaced(8));
        AlertDialog dialog = new AlertDialog.Builder(this).setTitle("高级设置").setView(scroll)
                .setNeutralButton("关于", (dialogView, whichButton) -> new AlertDialog.Builder(this)
                        .setTitle("解读 1.29.0")
                        .setMessage("原创代码采用 GPL-3.0-only。文件和解压码在本机处理。\n\n"
                            + "7-Zip 26.06 © Igor Pavlov，含 LGPL、BSD 和 unRAR 相关条款。"
                            + "Android 组件来自 Termux，使用 LLVM libc++。\n"
                            + "组件源码与许可见 APK 内的 assets/ArchiveEngineSources.zip 和项目 licenses 目录。")
                        .setPositiveButton("关闭", null).show())
                .setNegativeButton("取消", null).setPositiveButton("保存", null).create();
        dialog.setOnShowListener(ignored -> dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            int cap = unlimited.isChecked() ? config.getInt("capacity", 4) : readLimit(size, 1048576);
            if (cap == 0) return;
            int levels = readLimit(depth, 64);
            if (levels == 0) return;
            int videos = readLimit(video, 64);
            if (videos == 0) return;
            config.edit().putInt("capacity", cap).putInt("depth", levels).putInt("videoDepth", videos)
                    .putInt("extractionMode", modes.indexOfChild(modes.findViewById(modes.getCheckedRadioButtonId())))
                    .putBoolean("unlimited", unlimited.isChecked()).putBoolean("resume", resume.isChecked()).apply();
            dialog.dismiss();
            setStatus("高级设置已保存。", false);
        }));
        dialog.show();
    }

    private void vaultMenu() {
        SharedPreferences book = getSharedPreferences("local-vault",MODE_PRIVATE);
        boolean encrypted = canExtract() && archive.encrypted;
        String[] choices = encrypted ? new String[]{"匹配并填入本包解压码","校验并保存本包解压码","忘记本包解压码","清空本机密码本"}
                : new String[]{"清空本机密码本"};
        new AlertDialog.Builder(this).setTitle("本地密码本 · " + book.getAll().size() + " 条")
                .setItems(choices,(d,i) -> {
                    if (i == choices.length-1) {
                        new AlertDialog.Builder(this).setMessage("删除应用在本机保存的全部解压码？")
                                .setNegativeButton("取消",null).setPositiveButton("清空",(window,which) -> {
                                    book.edit().clear().apply();
                                    code.setText("");
                                    setStatus("密码本已清空。",false);
                                }).show();
                    } else checkArchive(new String[]{"read","save","forget"}[i]);
                }).setNegativeButton("返回",null)
                .setNeutralButton("说明",(d,w) -> new AlertDialog.Builder(this)
                        .setMessage("打开加密压缩包后可保存或填入解压码。仅匹配内容相同的文件，分卷需选齐。密码用本机密钥加密，卸载前请自行备份。")
                        .setPositiveButton("知道了",null).show()).show();
    }

    private void checkArchive(String action) {
        if (!canExtract()) return;
        String entered = code.getText().toString();
        boolean verifyAll = action.equals("verify") || action.equals("save");
        if (verifyAll && archive.encrypted && entered.isEmpty()) { setStatus("请先输入整包解压码。",true); return; }
        beginTransfer(verifyAll ? "正在检测整包完整性…" : "正在匹配文件内容…", task -> {
            task.startItem(verifyAll ? "完整性检测" : "匹配文件",0,1);
            try (AndroidFiles.ArchiveInput file = openSelected(task)) {
                if (verifyAll) {
                    int count = file.verifyAll(entered,task::progress,task);
                    if (action.equals("verify")) return () -> {
                        progress.setProgress(100);
                        setStatus("整包检测通过，共 " + count + " 项。未写出文件。",false);
                    };
                }
                task.status("正在匹配文件内容…");
                String id = file.identity(task);
                task.check();
                SharedPreferences book = getSharedPreferences("local-vault",MODE_PRIVATE);
                String alias = "directunzip-user-vault-v1";
                if (action.equals("save")) {
                    String record = LocalVault.protect(PartKey.open(alias),id,entered);
                    task.check();
                    if (!book.edit().putString(id,record).commit()) throw new IOException("无法保存本地记录。");
                    return () -> setStatus("整包检测通过，解压码已加密保存。",false);
                }
                if (action.equals("forget")) {
                    if (!book.edit().remove(id).commit()) throw new IOException("无法删除本地记录。");
                    return () -> { code.setText(""); setStatus("已忘记本包解压码。",false); };
                }
                String saved = book.getString(id,null);
                if (saved == null) return () -> setStatus("本机没有匹配的解压码。",false);
                String secret = LocalVault.read(PartKey.open(alias),id,saved);
                return () -> {
                    show.setChecked(false);
                    code.setText(secret);
                    setStatus("已填入本包解压码。",false);
                };
            }
        });
    }

    private void extract() {
        if (!canExtract()) return;
        String entered = code.getText().toString();
        boolean needsCode = archive.encrypted && (selection == null ||
                archive.items.stream().anyMatch(item -> selection.contains(item.name) && item.encrypted()));
        if (needsCode && entered.isEmpty()) {
            setStatus("请输入解压码。", true);
            code.setError("请输入解压码。");
            code.requestFocus();
            return;
        }
        if (outputTree == null) { chooseFolder(this::extract); return; }
        Uri destination = outputTree;
        String name = extractionName();
        beginTransfer("正在解压…", task -> {
            try (AndroidFiles.ArchiveInput file = openSelected(task)) {
                return saveExtraction(file, file.inspect(entered, task), entered, destination, name, task);
            }
        });
    }

    Runnable saveExtraction(AndroidFiles.ArchiveInput file, ArchiveEngine.Package archive, String password,
            Uri destination, String name, Job task) throws IOException, java.security.GeneralSecurityException {
        if (archive.hiddenDirectory) archive = file.inspect(password, task);
        ArchiveEngine.select(archive, selection);
        String published = publishExtraction(file, archive, password, destination, name, selectedLabel, task::progress, task);
        return () -> {
            progress.setProgress(100);
            code.setText("");
            show.setChecked(false);
            setStatus("解压完成。已保存到「" + published + "」。" + task.launcherHint + task.budget.warning() + (task.expand ? task.budget.summary() : ""), false);
        };
    }

    String publishExtraction(AndroidFiles.ArchiveInput file, ArchiveEngine.Package archive, String password,
            Uri destination, String name, String originalName, ArchiveEngine.Progress progress, Job task)
            throws IOException, java.security.GeneralSecurityException {
        task.budget.inspect(archive);
        try (AndroidFiles.Tree tree = new AndroidFiles.Tree(getContentResolver(), destination)) {
            GamePlan plan = new GamePlan(archive, name, task.english, task.compact);
            tree.applyPlan(plan);
            if (!task.compact && !task.english) name = plan.folder;
            task.launcherHint = plan.launcher == null ? "" : " 可能的启动程序 " + plan.launcher + "。";
            ArchiveEngine.OutputTree target = task.policy.extraction(tree, archive, name, destination, task);
            file.extract(archive, password, target, progress, task);
            if (task.expand) {
                task.status("正在检查内层压缩包…");
                tree.expand(this, task.budget, 0, password, task);
            }
            task.check();
            String published = tree.publish(AndroidFiles.fileName(plan.folder,"Game"));
            if(shelf!=null && (task.expand || GameLibrary.mayContainGame(archive))) {
                int added=shelf.importExtracted(tree.publishedUri,task);
                if(added>0)task.launcherHint+=" 已入库 "+added+" 款游戏。";
            }
            if (config.getBoolean("remember",true)) {
                String row = new java.text.SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.ROOT).format(new java.util.Date())
                        + "   " + originalName + " → " + AndroidFiles.name(getContentResolver(), AndroidFiles.root(destination),"")
                        + "/" + published + task.launcherHint;
                config.edit().putString("history",GamePlan.prepend(row,config.getString("history",""))).apply();
            }
            return published;
        }
    }

    private void videoFrame(Uri uri,NightHeader panel) {
        scenes.unbind(panel);
        background(()->{
            android.media.MediaMetadataRetriever reader=new android.media.MediaMetadataRetriever();
            try {
                reader.setDataSource(this,uri);
                Bitmap bitmap=reader.getScaledFrameAtTime(0,android.media.MediaMetadataRetriever.OPTION_CLOSEST_SYNC,640,360);
                if(bitmap!=null)runOnUiThread(()->{
                    if(panel==movieArt && uri.equals(packVideo) && !isDestroyed())panel.picture(bitmap);
                });
            }catch(RuntimeException ignored){}finally{try{reader.release();}catch(Exception ignored){}}
        });
    }

    private void packaging() {
        if(pack.isSelected() || active!=null)return;
        shelf.hide();
        leaveUtility();
        if (selected != null && !selected.equals(seededSource)) {
            seededSource=selected;
            boolean videoSelected = archive != null ? archive.mp4 : selectedLabel.toLowerCase(Locale.ROOT).endsWith(".mp4");
            if (packInputs.isEmpty() && !videoSelected) packInputs.put(selected, false);
            if (packVideo == null && videoSelected) packVideo = selected;
        }
        LinearLayout fields = column();
        fields.setPadding(dp(14),dp(6),dp(14),dp(8));
        LinearLayout body=fields;
        body.addView(heading("视频封装",23,INK),spaced(10));
        fields=section(body,"封装内容");
        Button input = button("选择文件", false);
        Button inputFolder = button("选择文件夹", false);
        Button cover = button("选择封面 MP4", false);
        packInputLabel = text(packSourceName(), 14, MUTED);
        packVideoLabel = text(packVideo == null ? "尚未选择封面" : label(packVideo), 14, MUTED);
        packCode = secretField();
        packCode.setHint("设置新视频的解压码");
        packError = text("", 14, ERROR);
        fields.addView(text("可多选文件或逐次添加文件夹", 13, MUTED), wide());
        pair(fields,input,inputFolder,6);
        fields.addView(packInputLabel, spaced(5));
        LinearLayout modes = row();
        separate = new CheckBox(this);
        separate.setText("分别生成视频");
        separate.setTextColor(INK);
        modes.addView(separate, weighted());
        Button clear = button("清空来源", false);
        clear.setOnClickListener(view -> { packInputs.clear(); packInputLabel.setText(packSourceName()); });
        if(!compact()) modes.addView(clear);
        fields.addView(modes, spaced(5));
        if(compact()) fields.addView(clear,spaced(5));
        fields=section(body,"封面视频");
        movieArt=hero(6);
        movieArt.setMinimumHeight(dp(142));
        movieArt.setGravity(Gravity.CENTER);
        movieArt.setOnClickListener(v->cover.performClick());
        movieArt.setContentDescription("选择封面 MP4");
        if(packVideo!=null)videoFrame(packVideo,movieArt);
        fields.addView(movieArt,spaced(9));
        fields.addView(cover, spaced(10));
        fields.addView(packVideoLabel, spaced(5));
        fields=section(body,"输出设置");
        autoVerify = option(fields,"完成后自动校验","verifyPack",true);
        packResume = option(fields,"断点续传（关闭更快，中断后需重来）","resume",false);
        splitSize = new Spinner(this);
        splitSize.setAdapter(new ArrayAdapter<String>(this,android.R.layout.simple_spinner_dropdown_item,
                new String[]{"不分卷","另存分卷 · 100 MiB","另存分卷 · 1 GiB","另存分卷 · 2 GiB"}));
        fields.addView(splitSize, spaced(6));
        Button estimate = button("估算大小与时间",false);
        estimate.setOnClickListener(v -> estimateVideo());
        fields.addView(estimate,spaced(6));
        fields.addView(packCode, spaced(10));
        fields.addView(packError, spaced(5));
        input.setOnClickListener(view -> openFile(PACK_SOURCE));
        inputFolder.setOnClickListener(view -> {
            Intent picker = new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE);
            picker.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
            startActivityForResult(picker, PACK_FOLDER);
        });
        cover.setOnClickListener(view -> openFile(PACK_VIDEO));
        if(videoDraft) {
            separate.setChecked(draftSeparate);
            autoVerify.setChecked(draftVerify);
            packResume.setChecked(draftResume);
            splitSize.setSelection(draftSplit);
        }
        videoDraft=true;
        ScrollView form=page();
        form.addView(body);
        utility=form;
        Button save=button("选择保存位置",true);
        body.addView(save,spaced(12));
        save.setOnClickListener(view -> {
            try {
                if (packInputs.isEmpty() || packVideo == null) throw new IOException("请选择文件或文件夹，以及封面 MP4。");
                String entered = packCode.getText().toString();
                ArchiveEngine.checkCode(entered);
                videoCode = entered;
            } catch (IOException error) { packError.setText(error.getMessage()); return; }
            SharedPreferences.Editor packPrefs = config.edit().putBoolean("verifyPack",autoVerify.isChecked());
            if (config.contains("resume") || packResume.isChecked()) packPrefs.putBoolean("resume",packResume.isChecked());
            packPrefs.apply();
            if (separate.isChecked() || splitLimit() > 0) {
                Intent picker = new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE);
                picker.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
                startActivityForResult(picker, PACK_OUTPUT);
                return;
            }
            String name = packInputs.size() == 1 ? videoName(packInputs.keySet().iterator().next()) : "文件合集.封装.mp4";
            Intent intent = new Intent(Intent.ACTION_CREATE_DOCUMENT).setType("video/mp4");
            intent.addCategory(Intent.CATEGORY_OPENABLE);
            intent.putExtra(Intent.EXTRA_TITLE, name);
            intent.addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION | Intent.FLAG_GRANT_READ_URI_PERMISSION);
            startActivityForResult(intent, SAVE_VIDEO);
        });
        home.animate().cancel();
        home.setVisibility(View.GONE);
        homeTab.setSelected(false);
        pack.setSelected(true);
        stage.addView(form,stage.indexOfChild(overlay),new FrameLayout.LayoutParams(-1,-1));
        reveal(form);
        if(videoScroll>0)form.post(()->{if(form==utility)form.scrollTo(0,videoScroll);});
    }

    private List<VideoEngine.SourceEntry> sources(Uri source, Uri output, Job task) throws IOException {
        if (packInputs.get(source)) return AndroidFiles.folderSources(this, source, output, task);
        String name = AndroidFiles.fileName(sourceName(source), "原文件");
        long size;
        try (AndroidFiles.Input file = AndroidFiles.open(this, source, task)) { size = file.channel.size(); }
        return java.util.Collections.singletonList(new VideoEngine.SourceEntry(name, size, () -> {
            InputStream data = getContentResolver().openInputStream(source);
            if (data == null) throw new IOException("无法读取 " + name);
            return data;
        }));
    }

    private void createVideos(Uri output, boolean folderMode) {
        boolean batchMode = folderMode && separate.isChecked();
        boolean verify = autoVerify.isChecked();
        long limit = splitLimit();
        int[] savedParts = { 0 }, partErrors = { 0 }, unverified = { 0 };
        String secret = videoCode;
        videoCode = null;
        if(packCode!=null)packCode.setText("");
        showTasks();
        if (packInputs.isEmpty() || packVideo == null || secret == null) {
            setStatus("封装会话已结束，请重新选择文件。", true);
            return;
        }
        if (!folderMode && (packInputs.containsKey(output) || output.equals(packVideo))) {
            setStatus("请使用新文件保存封装结果。", true);
            return;
        }
        List<Uri> inputs = new ArrayList<>(packInputs.keySet());
        beginTransfer("正在整理封装来源…", task -> {
            task.startItem("封装",0,1);
            List<Uri> completed = new ArrayList<>();
            List<String> failed = new ArrayList<>();
            List<List<VideoEngine.SourceEntry>> groups = new ArrayList<>();
            if (!batchMode) groups.add(new ArrayList<>());
            boolean ownsOutput = !folderMode;
            try {
                for (Uri source : inputs) {
                    task.check();
                    try {
                        List<VideoEngine.SourceEntry> entries = sources(source, output, task);
                        if (batchMode) groups.add(entries);
                        else groups.get(0).addAll(entries);
                    } catch (IOException | SecurityException error) {
                        task.check();
                        if (!batchMode) throw error;
                        failed.add(sourceName(source) + " · " + error.getMessage());
                        groups.add(null);
                    }
                }
                try (AndroidFiles.Input video = AndroidFiles.open(this, packVideo, task)) {
                    for (int i = 0; i < groups.size(); i++) {
                        task.check();
                        List<VideoEngine.SourceEntry> group = groups.get(i);
                        if (group == null) continue;
                        task.startItem("封装", i, groups.size());
                        Uri target = null;
                        boolean success = false;
                        try {
                            task.status("封装 " + (i + 1) + " / " + groups.size());
                            target = folderMode ? DocumentsContract.createDocument(getContentResolver(),
                                    AndroidFiles.root(output), "video/mp4", !batchMode && inputs.size() > 1
                                    ? "文件合集.封装.mp4" : videoName(inputs.get(i))) : output;
                            if (target == null) throw new IOException("无法创建输出视频。");
                            if (packInputs.containsKey(target) || target.equals(packVideo)) {
                                target = null;
                                throw new IOException("输出文件和来源相同。");
                            }
                            OutputStream raw = getContentResolver().openOutputStream(target, "wt");
                            if (raw == null) throw new IOException("无法写入所选文件。");
                            String identity = packVideo + "\n" + (batchMode ? inputs.get(i) : inputs);
                            try (OutputStream destination = task.policy.video(raw, target, identity, task)) {
                                VideoEngine.create(group, video.channel, secret, destination,
                                        task::progress, task);
                            }
                            success = true;
                            ownsOutput = false;
                            completed.add(target);
                            if (verify) {
                                task.startItem("校验",i,groups.size());
                                task.status("正在自动校验…");
                                try (AndroidFiles.Input check = AndroidFiles.open(this,target,task)) {
                                    ArchiveEngine.verifyVideo(check.channel,secret,task::progress,task);
                                } catch (IOException | SecurityException | java.security.GeneralSecurityException error) {
                                    task.check();
                                    unverified[0]++;
                                    failed.add(sourceName(inputs.get(i)) + " · 文件已保留，自动校验未通过。请核对后再使用。"
                                            + (limit>0 ? " 已跳过分卷。" : "") + " " + error.getMessage());
                                    continue;
                                }
                            }
                            if (limit > 0) {
                                task.status("正在另存分卷，保留完整 MP4…");
                                try { savedParts[0] += AndroidFiles.splitVideo(this,target,output,limit,task); }
                                catch (IOException | SecurityException error) {
                                    task.check();
                                    partErrors[0]++;
                                    failed.add("原视频已保留，另存分卷失败 · " + error.getMessage());
                                }
                            }
                        } catch (IOException | SecurityException | java.security.GeneralSecurityException error) {
                            task.check();
                            failed.add(sourceName(inputs.get(i)) + " · " + error.getMessage());
                        } finally {
                            if (folderMode && !success && target != null) AndroidFiles.tryDelete(getContentResolver(), target);
                        }
                    }
                }
            } finally {
                if (ownsOutput) AndroidFiles.tryDelete(getContentResolver(), output);
            }
            return () -> {
                progress.setProgress(100);
                String summary = "已生成 " + completed.size() + " 个视频，失败 " + (failed.size() - partErrors[0] - unverified[0]) + " 个。"
                        + (unverified[0]>0 ? " 校验未通过 " + unverified[0] + " 个。" : "");
                setStatus(summary, !failed.isEmpty());
                String details = summary + (completed.size() == 1 ? "\n" + label(completed.get(0)) : "");
                for (String reason : failed) details += "\n" + reason;
                if (verify && !completed.isEmpty()) details += "\n自动校验通过 " + (completed.size()-unverified[0]) + " 个。";
                if (limit > 0) details += "\n另存 " + savedParts[0] + " 卷。解压时长按选齐同组分卷。";
                if (task.policy.videoSpaceUnknown)
                    details += "\n保存位置未提供剩余空间，已按实际写入结果统计。";
                AlertDialog.Builder result = new AlertDialog.Builder(this).setTitle("封装结果").setMessage(details)
                        .setNegativeButton("完成", null);
                if (!completed.isEmpty()) result.setPositiveButton("验证封装",
                        (dialog, button) -> verifyVideos(completed, secret));
                result.show();
            };
        });
    }

    private void verifyVideos(List<Uri> videos, String secret) {
        begin("正在校验封装内的文件…", task -> {
            long count = 0, size = 0;
            for (int i = 0; i < videos.size(); i++) {
                task.startItem("验证", i, videos.size());
                Uri uri = videos.get(i);
                try (AndroidFiles.Input video = AndroidFiles.open(this, uri, task)) {
                    ArchiveEngine.Package verified = ArchiveEngine.verifyVideo(video.channel, secret,
                            task::progress, task);
                    count += verified.items.size();
                    size += verified.total;
                } catch (Exception error) {
                    task.check();
                    String message = label(uri) + " · " + error.getMessage();
                    return () -> showVerification("验证失败", message, true);
                }
            }
            String detail = videos.size() + " 个视频，包内共 " + count + " 项，解压后 " + formatSize(size) + "。";
            return () -> {
                progress.setProgress(100);
                showVerification("验证通过", detail, false);
            };
        });
    }

    private void showVerification(String title, String message, boolean error) {
        setStatus(title + "。 " + message, error);
        new AlertDialog.Builder(this).setTitle(title).setMessage(message).setPositiveButton("完成", null).show();
    }

    @Override public void onBackPressed() {
        if(leaveUtility() || shelf.hide()) return;
        if (active != null && active.foreground) moveTaskToBack(true);
        else super.onBackPressed();
    }

    @Override protected void onDestroy() {
        if(scenes!=null)scenes.close();
        if(shelf!=null) shelf.hide();
        if (active != null) {
            active.cancel();
            TransferService.finish(active);
        }
        worker.shutdown();
        super.onDestroy();
    }
}
