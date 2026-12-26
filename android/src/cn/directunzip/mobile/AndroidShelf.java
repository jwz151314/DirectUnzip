package cn.directunzip.mobile;

import android.app.AlertDialog;
import android.content.*;
import android.graphics.*;
import android.net.Uri;
import android.view.*;
import android.widget.*;
import java.io.*;
import java.util.*;

final class AndroidShelf {
    private static final int GAME=40, COVER=41, WALL=42, BACKUP=43, RESTORE=44, TARGET=45, SEARCH=46, SCAN=47, AUTO=48, PLAY_FOLDER=49,
            SHARED_ROOT=50, SHARED_OUTPUT=51;
    private Uri pendingRoot;
    private String pendingScope;
    private final MainActivity app;
    final PageArtwork pictures;
    private final SharedPreferences prefs;
    private Uri selected, source;
    private float coverAspect=1.2f;
    private boolean restore;
    private SaveSearch.Folder detected;

    AndroidShelf(MainActivity activity, SharedPreferences preferences) {
        app=activity;
        prefs=preferences;
        pictures=new PageArtwork(app,this,preferences);
    }

    private void pick(int request, boolean image) {
        Intent intent=new Intent(image ? Intent.ACTION_OPEN_DOCUMENT : Intent.ACTION_OPEN_DOCUMENT_TREE);
        if (image) intent.addCategory(Intent.CATEGORY_OPENABLE).setType("image/*");
        intent.addFlags(Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION | Intent.FLAG_GRANT_READ_URI_PERMISSION);
        if (request==TARGET || request==AUTO || request==SHARED_OUTPUT || request==GAME || request==SCAN || request==SHARED_ROOT || request==SEARCH) intent.addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
        app.startActivityForResult(intent,request);
    }

    // Restrict bitmap decoding to sampled, locally granted content.
    Bitmap read(String value, int limit) {
        if (value.isEmpty()) return null;
        File local=pictures.local(value);
        Uri uri=Uri.parse(value);
        if(local==null && !"content".equals(uri.getScheme())) return null;
        BitmapFactory.Options opts=new BitmapFactory.Options();
        opts.inJustDecodeBounds=true;
        try {
            try (InputStream data=local==null?app.getContentResolver().openInputStream(uri):new android.util.AtomicFile(local).openRead()) {
                BitmapFactory.decodeStream(data,null,opts);
            }
            if (opts.outWidth<=0 || opts.outHeight<=0 || opts.outWidth>65536 || opts.outHeight>65536) return null;
            opts.inJustDecodeBounds=false;
            opts.inSampleSize=1;
            while (Math.max(opts.outWidth,opts.outHeight)/opts.inSampleSize>limit) opts.inSampleSize*=2;
            try (InputStream data=local==null?app.getContentResolver().openInputStream(uri):new android.util.AtomicFile(local).openRead()) {
                return BitmapFactory.decodeStream(data,null,opts);
            }
        } catch (IOException | RuntimeException error) { return null; }
    }

    void image(ImageView view,String key,int limit) {
        String uri=prefs.getString(key,"");
        if (uri.isEmpty()) return;
        java.lang.ref.WeakReference<ImageView> target=new java.lang.ref.WeakReference<>(view);
        app.background(() -> {
            if(target.get()==null || app.isDestroyed())return;
            Bitmap raw=read(uri,limit);
            Bitmap bmp=pictures.local(uri)!=null?pictures.managed(raw,key):raw;
            PictureStyle style=pictures.style(key);
            if (bmp!=null) app.runOnUiThread(() -> {
                ImageView image=target.get();
                if(image==null || app.isDestroyed() || !uri.equals(prefs.getString(key,"")))return;
                if(image instanceof PictureStyle.Photo)((PictureStyle.Photo)image).show(bmp,style);
                else image.setImageBitmap(bmp);
            });
        });
    }


    private Set<String> games() { return new LinkedHashSet<>(prefs.getStringSet("games",Collections.emptySet())); }

    private ScrollView page;
    private final SharedPreferences.OnSharedPreferenceChangeListener onClockChange=(settings,key)->{
        if("playToken".equals(key) && page!=null) page.post(this::refreshClock);
    };

    private void refreshClock() {
        if(page!=null && !app.isDestroyed()) show();
    }

    boolean hide() {
        if(page==null) return false;
        prefs.unregisterOnSharedPreferenceChangeListener(onClockChange);
        app.showHome(page);
        page=null;
        return true;
    }

    // Only an explicit entry from the home page triggers the opt-in scan.
    // Redrawing the library after an edit must not start another import.
    void open() {
        render("",prefs.getBoolean("scanOnOpen",false));
    }

    void show() {render("",false);}

    private void scanInstalled(boolean manual,Button scan,Button more,CheckBox automatic,TextView note) {
        ScrollView current=page;
        scan.setEnabled(false);
        more.setEnabled(false);
        automatic.setEnabled(false);
        note.setVisibility(View.VISIBLE);
        note.setText(manual?"正在读取应用…":"正在扫描已安装游戏…");
        app.background(()->{
            InstalledGames found;
            try {found=InstalledGames.scan(app);}
            catch(RuntimeException unavailable) {found=null;}
            InstalledGames result=found;
            app.runOnUiThread(()->{
                if(app.isDestroyed() || app.isFinishing() || page!=current) return;
                if(result==null) {render("无法读取应用列表，请检查系统的应用可见性设置。",false);return;}
                if(!manual) {
                    int added=result.merge(prefs,games(),null);
                    render(added==0?"没有发现新游戏。漏掉的游戏可点「从应用补充」。":"已添加 "+added+" 款游戏。",false);
                    return;
                }
                scan.setEnabled(true);
                more.setEnabled(true);
                automatic.setEnabled(true);
                note.setVisibility(View.GONE);
                Set<String> existing=InstalledGames.linked(prefs,games());
                List<GameResolver.Entry> options=new ArrayList<>();
                for(GameResolver.Entry entry:result.launchers.values())
                    if(!existing.contains(entry.component.getPackageName())) options.add(entry);
                if(options.isEmpty()) {render("没有其他可添加的应用。",false);return;}
                options.sort((a,b)->a.label.compareToIgnoreCase(b.label));
                String[] names=new String[options.size()];
                for(int i=0;i<names.length;i++) names[i]=options.get(i).description();
                Set<String> chosen=new HashSet<>();
                new AlertDialog.Builder(app).setTitle("补充未识别的游戏")
                    .setMultiChoiceItems(names,null,(d,i,on)->{
                        String pkg=options.get(i).component.getPackageName();
                        if(on) chosen.add(pkg); else chosen.remove(pkg);
                    }).setNegativeButton("取消",null).setPositiveButton("添加勾选项",(d,i)->{
                        if(!chosen.isEmpty()) render("已添加 "+result.merge(prefs,games(),chosen)+" 款游戏。",false);
                    }).show();
            });
        });
    }

    private void render(String message,boolean scanNow) {
        hide();
        Set<String> library=games();
        LinearLayout body=app.column();
        int edge=app.dp(14);
        body.setPadding(edge,edge,edge,edge);
        page=app.page();
        page.addView(body);
        LinearLayout header=app.hero(1),labels=app.column();
        header.setMinimumHeight(app.dp(175));
        labels.addView(app.heading("游戏资源库",20,Color.WHITE),MainActivity.wide());
        labels.addView(app.text("共 "+library.size()+" 款游戏",13,0xffffdfac),app.spaced(4));
        LinearLayout.LayoutParams artLayout=app.spaced(9);
        artLayout.width=LinearLayout.LayoutParams.WRAP_CONTENT;
        labels.addView(pictures.button(1),artLayout);
        header.addView(labels,MainActivity.weighted());
        Button close=app.button("返回解压",false);
        close.setOnClickListener(v->hide());
        if(!app.compact()) header.addView(close);
        body.addView(header,MainActivity.wide());
        if(app.compact()) body.addView(close,app.spaced(8));
        LinearLayout controls=app.column();
        LinearLayout imports=app.section(controls,"添加游戏");
        LinearLayout list=app.column();
        if(!library.isEmpty()) {
            LinearLayout index=app.row();
            index.addView(app.heading("我的游戏",17,app.INK),MainActivity.weighted());
            Button jump=app.button("添加与设置",false);
            app.icon(jump,ActionIcon.Kind.TOOLS);
            jump.setOnClickListener(v->page.smoothScrollTo(0,controls.getTop()));
            index.addView(jump);
            list.addView(index,app.spaced(12));
        }

        Button installed=app.button("扫描已安装游戏",true),more=app.button("从应用补充",false);
        app.icon(installed,ActionIcon.Kind.SCAN);
        app.icon(more,ActionIcon.Kind.ADD);
        app.pair(imports,installed,more,10);
        CheckBox automatic=new CheckBox(app);
        automatic.setText("进入游戏库时自动扫描");
        app.checkStyle(automatic);
        automatic.setTextSize(14);
        automatic.setMinHeight(app.dp(48));
        automatic.setChecked(prefs.getBoolean("scanOnOpen",false));
        imports.addView(automatic,MainActivity.wide());
        TextView note=app.text(message,13,app.MUTED);
        note.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        if(message.isEmpty()) note.setVisibility(View.GONE);
        body.addView(note,app.spaced(8));
        installed.setOnClickListener(v->scanInstalled(false,installed,more,automatic,note));
        more.setOnClickListener(v->scanInstalled(true,installed,more,automatic,note));
        automatic.setOnCheckedChangeListener((button,on)->{
            prefs.edit().putBoolean("scanOnOpen",on).apply();
            if(on) scanInstalled(false,installed,more,automatic,note);
        });

        Button add=app.button("添加游戏文件夹",false),scan=app.button("批量扫描添加",false);
        app.icon(add,ActionIcon.Kind.ADD);
        app.icon(scan,ActionIcon.Kind.SCAN);
        CheckBox immediate=new CheckBox(app);
        immediate.setText("添加后立即启动");
        immediate.setContentDescription("添加游戏文件夹后立即启动");
        app.checkStyle(immediate);
        immediate.setTextSize(14);
        immediate.setMinHeight(app.dp(48));
        add.setOnClickListener(v->{hide();pick(immediate.isChecked()?PLAY_FOLDER:GAME,false);});
        scan.setOnClickListener(v->{hide();pick(SCAN,false);});
        app.pair(imports,add,scan,4);
        if(!prefs.contains("playing")) imports.addView(immediate,MainActivity.wide());
        if(prefs.contains("playing")) {
            Button end=app.button("结束游玩 · "+GameLibrary.title(prefs,prefs.getString("playing","")),true);
            end.setOnClickListener(v->{hide();play(Uri.parse(prefs.getString("playing","")));});
            body.addView(end,app.spaced(10));
        }
        if(!prefs.contains("playing")) {
            String mode=prefs.getBoolean("autoClock",false)?"自动 · "+PlayClock.minutes(prefs)+" 分钟":"手动";
            Button timer=app.button("游戏计时 · "+mode,false);
            timer.setOnClickListener(v->{hide();timerSettings();});
            Button shared=app.button(prefs.contains(SharedSaves.ROOT)?"批量存档备份 · 已开启":"批量存档备份",false);
            shared.setOnClickListener(v->sharedSettings());
            LinearLayout session=app.section(controls,"计时与存档");
            app.pair(session,timer,shared,10);
            if(prefs.contains("playResult")) {
                TextView result=app.text("",14,app.MUTED);
                result.setText(prefs.getString("playResult",""));
                result.setPadding(0,app.dp(8),0,app.dp(8));
                body.addView(result,MainActivity.wide());
            }
        }
        if(library.isEmpty()) {
            LinearLayout empty=app.section(list,"添加第一款游戏");
            empty.addView(app.text("点「扫描已安装游戏」直接收录可识别的游戏。存档放在共享目录时，可用「批量存档备份」。",14,app.MUTED),app.spaced(6));
        }
        if(!library.isEmpty())browse(list,new ArrayList<>(library));
        body.addView(list,MainActivity.wide());
        body.addView(controls,MainActivity.wide());
        if(!library.isEmpty()) {
            Button top=app.button("回到我的游戏",false);
            top.setOnClickListener(v->page.smoothScrollTo(0,0));
            body.addView(top,app.spaced(10));
        }
        if(prefs.contains("playToken")) prefs.registerOnSharedPreferenceChangeListener(onClockChange);
        app.showLibrary(page);
        if(scanNow) scanInstalled(false,installed,more,automatic,note);
    }

    private static final String[] STAGES={"未开始","游玩中","已通关","暂时搁置"};
    private int stage(String key) {
        int value=prefs.getInt("stage:"+key,prefs.getLong("played:"+key,0)>0?1:0);
        return value>=0 && value<STAGES.length?value:0;
    }

    private Spinner categories(boolean all) {
        Spinner picker=new Spinner(app);
        List<String> labels=new ArrayList<>(Arrays.asList(STAGES));
        if(all)labels.add(0,"全部分类");
        ArrayAdapter<String> adapter=new ArrayAdapter<String>(app,android.R.layout.simple_spinner_item,labels){
            @Override public View getView(int i,View old,ViewGroup parent) {
                TextView text=(TextView)super.getView(i,old,parent);
                text.setTextColor(app.INK);
                return text;
            }
        };
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        picker.setAdapter(adapter);
        return picker;
    }

    private void browse(LinearLayout list,List<String> library) {
        EditText query=new EditText(app);
        query.setSingleLine(true);
        query.setHint("搜索名称或笔记");
        query.setHintTextColor(app.MUTED);
        query.setTextColor(app.INK);
        list.addView(query,app.spaced(8));
        Spinner category=categories(true);
        CheckBox favorite=new CheckBox(app);
        favorite.setText("仅收藏");
        favorite.setTextColor(app.INK);
        LinearLayout row=app.row();
        row.addView(category,MainActivity.weighted());
        row.addView(favorite);
        list.addView(row,app.spaced(6));
        LinearLayout output=app.column();
        list.addView(output,MainActivity.wide());
        library.sort(Comparator.comparing(key->!prefs.getBoolean("favorite:"+key,false)));
        Runnable filter=()->{
            output.removeAllViews();
            int value=category.getSelectedItemPosition()-1;
            String term=query.getText().toString().trim().toLowerCase(Locale.ROOT);
            List<String> matches=new ArrayList<>();
            for(String key:library) {
                if(value>=0 && stage(key)!=value || favorite.isChecked()&&!prefs.getBoolean("favorite:"+key,false))continue;
                if(!term.isEmpty() && !(GameLibrary.title(prefs,key)+" "+prefs.getString("notes:"+key,""))
                        .toLowerCase(Locale.ROOT).contains(term))continue;
                matches.add(key);
            }
            if(matches.isEmpty())output.addView(app.text("没有匹配的游戏",14,app.MUTED));
            else append(output,matches,0);
        };
        filter.run();
        query.addTextChangedListener(new android.text.TextWatcher(){
            public void beforeTextChanged(CharSequence s,int a,int b,int c){}
            public void onTextChanged(CharSequence s,int a,int b,int c){}
            public void afterTextChanged(android.text.Editable text) {
                query.removeCallbacks(filter);
                query.postDelayed(filter,180);
            }
        });
        category.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener(){
            int last=0;
            public void onItemSelected(AdapterView<?> v,View item,int position,long id){
                if(position!=last){last=position;filter.run();}
            }
            public void onNothingSelected(AdapterView<?> v){}
        });
        favorite.setOnCheckedChangeListener((v,on)->filter.run());
    }

    private void append(LinearLayout list,List<String> matches,int startAt) {
        int end=Math.min(matches.size(),startAt+8);
        List<String> library=matches.subList(startAt,end);
        LinearLayout line=null;
        int number=0;
        for (String key:library) {
            boolean grid=!app.compact();
            if(!grid || number%2==0){
                line=app.row();
                line.setGravity(Gravity.TOP);
                list.addView(line,app.spaced(10));
            }
            LinearLayout wrap=app.column();
            LinearLayout.LayoutParams bounds=MainActivity.weighted();
            if(grid && number%2==1) bounds.leftMargin=app.dp(10);
            line.addView(wrap,bounds);
            LinearLayout card=app.section(wrap,null);
            card.setPadding(app.dp(9),app.dp(9),app.dp(9),app.dp(10));
            int slot=1+(number++%5);
            Uri game=Uri.parse(key);
            LinearLayout row=new LinearLayout(app);
            row.setOrientation(LinearLayout.VERTICAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(0,0,0,app.dp(8));
            ImageView art=new PictureStyle.Photo(app);
            art.setScaleType(ImageView.ScaleType.CENTER_CROP);
            if(prefs.contains("art:"+key)) image(art,"art:"+key,512);
            else app.cover(art,slot);
            LinearLayout.LayoutParams params=new LinearLayout.LayoutParams(-1,app.dp(122));
            params.rightMargin=app.dp(12);
            art.setBackground(app.shape(app.FIELD,12,0));
            art.setClipToOutline(true);
            row.addView(art,params);
            TextView title=app.heading(GameLibrary.title(prefs,key),15,app.INK);
            title.setLineSpacing(app.dp(2),1f);
            title.setMinHeight(app.dp(48));
            title.setGravity(Gravity.CENTER_VERTICAL);
            title.setBackground(new android.graphics.drawable.RippleDrawable(
                    android.content.res.ColorStateList.valueOf(0x5091b3bd),null,app.shape(Color.WHITE,10,0)));
            title.setOnClickListener(v -> {
                selected=game;
                if(art.getHeight()>0 && art.getWidth()>0)coverAspect=art.getWidth()/(float)art.getHeight();
                if(InstalledGames.isApp(game)) {manageInstalled(game);return;}
                new AlertDialog.Builder(app).setTitle("游戏管理").setItems(
                        coverChoices(game,"打开游戏目录","选择封面","移出资源库（保留文件）","保存文件清单","核对文件","自动识别存档","关联已安装游戏","结束游玩时备份","重新识别启动程序","自定义名称"),(d,i)->{
                    if(i==10) {adjustCover(game);return;}
                    if(i==9) {rename(game);return;}
                    hide();
                    if (i==0) {
                        openFolder(game);
                    } else if (i==1) pick(COVER,true);
                    else if (i==3) new AlertDialog.Builder(app).setMessage("确认游戏正常后建立或替换本机文件清单？")
                            .setPositiveButton("保存",(a,b)->integrity(game,true)).setNegativeButton("取消",null).show();
                    else if (i==4) integrity(game,false);
                    else if (i==5) findSaves(game);
                    else if ((i==6 || i==7 || i==8) && key.equals(prefs.getString("playing","")))
                        app.setStatus("请结束游玩后再修改关联或备份。",true);
                    else if (i==6) bind(game,false);
                    else if (i==7) autoBackup(game);
                    else if (i==8) identify(game,false,false);
                    else removeGame(game);
                }).show();
            });
            art.setOnClickListener(v->profile(game,slot));
            art.setContentDescription("查看详情 "+title.getText());
            row.addView(title,MainActivity.wide());
            card.addView(row,app.spaced(4));
            String state=prefs.getString("entry:"+key,prefs.contains("app:"+key)?"已关联游戏":"点启动自动识别");
            card.addView(app.text((prefs.getBoolean("favorite:"+key,false)?"★ ":"")+STAGES[stage(key)],13,app.INK),MainActivity.wide());
            card.addView(app.text(state,13,app.MUTED),MainActivity.wide());
            long played=prefs.getLong("played:"+game,0);
            if(played>0 || prefs.contains("auto:"+game))
                card.addView(app.text("累计 "+GameLibrary.duration(played)+
                        (prefs.contains("auto:"+game)?" · 结束备份已开启":""),12,app.MUTED),app.spaced(3));
            card.addView(app.action("游戏详情",()->profile(game,slot),false),app.spaced(6));
            Button manage=app.button("管理",false);
            app.icon(manage,ActionIcon.Kind.MANAGE);
            manage.setOnClickListener(v->title.performClick());
            manage.setContentDescription("管理 "+title.getText());
            if(!prefs.contains("playing")) {
                Button start=app.button("启动",true);
                app.icon(start,ActionIcon.Kind.PLAY);
                start.setContentDescription("启动 "+title.getText());
                start.setOnClickListener(v->{hide();play(game);});
                card.addView(start,app.spaced(8));
                card.addView(manage,app.spaced(5));
            } else card.addView(manage,app.spaced(12));
        }
        if(!app.compact() && number%2==1)line.addView(new Space(app),MainActivity.weighted());
        if(end<matches.size()) {
            Button more=app.button("加载更多 · 还剩 "+(matches.size()-end)+" 款",false);
            more.setOnClickListener(v->{list.removeView(more);append(list,matches,end);});
            list.addView(more,app.spaced(10));
        }
    }

    private void profile(Uri game,int slot) {
        hide();
        String key=game.toString();
        page=app.page();
        LinearLayout body=app.column();
        int pad=app.dp(14);
        body.setPadding(pad,pad,pad,pad);
        page.addView(body);
        app.actions(body,app.action("返回游戏库",this::show,false),app.action("存档时间线",()->timeline(game),false));
        PictureStyle.Photo art=new PictureStyle.Photo(app);
        art.setScaleType(ImageView.ScaleType.CENTER_CROP);
        art.setBackground(app.shape(app.FIELD,16,0));
        art.setClipToOutline(true);
        body.addView(art,new LinearLayout.LayoutParams(-1,app.dp(210)));
        if(prefs.contains("art:"+key))image(art,"art:"+key,1024);
        else app.cover(art,slot);
        body.addView(app.heading(GameLibrary.title(prefs,key),21,app.INK),app.spaced(12));
        body.addView(app.text("累计 "+GameLibrary.duration(prefs.getLong("played:"+key,0))+
                (prefs.contains("auto:"+key)?" · 结束备份已开启":""),14,app.MUTED),app.spaced(5));
        LinearLayout panel=app.section(body,"游玩记录");
        LinearLayout row=app.row();
        Spinner status=categories(false);
        status.setSelection(stage(key));
        CheckBox favorite=new CheckBox(app);
        favorite.setText("收藏");
        favorite.setTextColor(app.INK);
        favorite.setChecked(prefs.getBoolean("favorite:"+key,false));
        row.addView(status,MainActivity.weighted());
        row.addView(favorite);
        panel.addView(row,MainActivity.wide());
        EditText notes=new EditText(app);
        notes.setMinLines(3);
        notes.setGravity(Gravity.TOP);
        notes.setHint("游玩笔记");
        notes.setTextColor(app.INK);
        notes.setHintTextColor(app.MUTED);
        notes.setFilters(new android.text.InputFilter[]{new android.text.InputFilter.LengthFilter(4096)});
        notes.setText(prefs.getString("notes:"+key,""));
        panel.addView(notes,app.spaced(6));
        Runnable save=()->prefs.edit().putString("notes:"+key,notes.getText().toString())
                .putBoolean("favorite:"+key,favorite.isChecked()).putInt("stage:"+key,status.getSelectedItemPosition()).apply();
        panel.addView(app.action("保存修改",()->{save.run();show();},true),app.spaced(8));
        if(!prefs.contains("playing"))panel.addView(app.action("启动游戏",()->{save.run();hide();play(game);},false),app.spaced(6));
        app.showLibrary(page);
    }

    private void removeGame(Uri game) {
        String key=game.toString();
        if(key.equals(prefs.getString("playing",""))) {
            Toast.makeText(app,"请先结束游玩。",Toast.LENGTH_SHORT).show();
            return;
        }
        Set<String> list=games();
        list.remove(key);
        pictures.forget("art:"+key);
        SharedPreferences.Editor edit=prefs.edit().putStringSet("games",list);
        for(String prefix:new String[]{"art:","game:","alias:","stage:","favorite:","notes:","played:","auto:","scope:","app:","entry:"})
            edit.remove(prefix+key);
        if(InstalledGames.isApp(game)) edit.putBoolean("skipGame:"+game.getSchemeSpecificPart(),true);
        else edit.remove(SaveHints.key(game));
        edit.apply();
        show();
    }

    private String[] coverChoices(Uri game,String... choices) {
        if(!prefs.contains("art:"+game))return choices;
        String[] more=Arrays.copyOf(choices,choices.length+1);
        more[choices.length]="调整当前封面";
        return more;
    }

    private void adjustCover(Uri game) {
        String key="art:"+game;
        if(!prefs.contains(key)) {
            Toast.makeText(app,"请先选择游戏封面",Toast.LENGTH_SHORT).show();
            return;
        }
        hide();
        pictures.customize(key,null,coverAspect);
    }

    private void manageInstalled(Uri game) {
        new AlertDialog.Builder(app).setTitle("游戏管理")
            .setItems(coverChoices(game,"自定义名称","选择封面","移出资源库（不会卸载）"),(d,i)->{
                if(i==3){adjustCover(game);return;}
                if(i==0) rename(game);
                else if(i==1) {hide();pick(COVER,true);}
                else removeGame(game);
            }).show();
    }

    private void rename(Uri game) {
        EditText name=new EditText(app);
        name.setSingleLine(true);
        name.setHint("留空恢复文件夹名");
        name.setFilters(new android.text.InputFilter[]{new android.text.InputFilter.LengthFilter(80)});
        name.setText(GameLibrary.title(prefs,game.toString()));
        name.selectAll();
        LinearLayout fields=app.column();
        fields.setPadding(app.dp(20),app.dp(8),app.dp(20),0);
        fields.addView(name,MainActivity.wide());
        new AlertDialog.Builder(app).setTitle("自定义名称").setView(fields)
                .setPositiveButton("保存",(d,i)->saveName(game,name.getText().toString().trim()))
                .setNeutralButton("恢复默认",(d,i)->saveName(game,""))
                .setNegativeButton("取消",null).show();
    }

    private void saveName(Uri game,String name) {
        if(!games().contains(game.toString())) return;
        SharedPreferences.Editor edit=prefs.edit();
        if(name.isEmpty()) edit.remove("alias:"+game);
        else edit.putString("alias:"+game,name);
        edit.apply();
        int y=page==null?0:page.getScrollY();
        show();
        ScrollView updated=page;
        updated.post(()->updated.scrollTo(0,y));
    }

    private String summary(Uri game) {
        return GameLibrary.title(prefs,game.toString())+"\n累计 "+GameLibrary.duration(prefs.getLong("played:"+game,0))+
                (prefs.contains("auto:"+game)?" · 结束备份已开启":"");
    }

    int importExtracted(Uri folder,ArchiveEngine.Cancellation task) {
        if(folder==null || !prefs.getBoolean("importGames",true))return 0;
        try {
            GameLibrary.Inventory found=GameLibrary.scan(app,folder,true,task);
            Set<String> library=games(),known=new HashSet<>();
            for(String key:library)known.add(GameLibrary.identity(Uri.parse(key)));
            SharedPreferences.Editor edit=prefs.edit();
            int count=0;
            for(GameLibrary.Game g:found.games) {
                if(!known.add(GameLibrary.identity(g.uri)))continue;
                library.add(g.uri.toString());
                edit.putString("game:"+g.uri,g.name);
                if(g.cover!=null)edit.putString("art:"+g.uri,g.cover.toString());
                count++;
            }
            if(count>0)edit.putStringSet("games",library).apply();
            return count;
        } catch(IOException | RuntimeException ignored) {return 0;}
    }

    private void discover(Uri folder) {
        app.begin("扫描游戏目录…",task->{
            GameLibrary.Inventory found=GameLibrary.scan(app,folder,true,task);
            Set<String> seen=new HashSet<>();
            for(String game:games()) seen.add(GameLibrary.identity(Uri.parse(game)));
            found.games.removeIf(g->!seen.add(GameLibrary.identity(g.uri)));
            return ()->{
                String note=found.partial?"（部分目录未扫描）":"";
                if(found.games.isEmpty()) {app.setStatus("没有找到新的游戏目录。"+note,false);return;}
                String[] names=new String[found.games.size()];
                boolean[] checked=new boolean[names.length];
                Arrays.fill(checked,true);
                for(int i=0;i<names.length;i++) names[i]=found.games.get(i).path;
                new AlertDialog.Builder(app).setTitle("选择游戏目录"+note)
                    .setMultiChoiceItems(names,checked,(d,i,on)->checked[i]=on)
                    .setPositiveButton("添加勾选项",(d,i)->{
                        app.begin("识别所选游戏的启动入口…",scan->{
                            List<GameResolver.Entry> apps=GameResolver.installed(app);
                            Set<String> library=games();
                            SharedPreferences.Editor edit=prefs.edit();
                            for(int j=0;j<names.length;j++) if(checked[j]) {
                                scan.check();
                                GameLibrary.Game g=found.games.get(j);
                                library.add(g.uri.toString());
                                edit.putString("game:"+g.uri,g.name);
                                remember(edit,library,g,GameResolver.resolve(app,g,apps,scan));
                            }
                            return ()->{
                                edit.putStringSet("games",library).apply();
                                app.setStatus("已添加所选游戏。",false);
                                show();
                            };
                        });
                    }).setNegativeButton("取消",null).show();
            };
        });
    }

    private void bind(Uri game,boolean start) {
        app.begin("读取可手动关联的应用…",task->{
            List<GameResolver.Entry> apps=GameResolver.installed(app);
            return ()->choose(game,apps,start,true);
        });
    }

    private void choose(Uri game,List<GameResolver.Entry> apps,boolean start,boolean manual) {
        if(apps.isEmpty()) {app.setStatus("未找到可启动的应用，请先安装游戏。",true);show();return;}
        String[] names=new String[apps.size()];
        for(int i=0;i<apps.size();i++) names[i]=apps.get(i).description();
        AlertDialog.Builder prompt=new AlertDialog.Builder(app).setTitle(manual?"手动关联已安装游戏":"确认匹配的游戏")
                .setItems(names,(d,i)->{
                    GameResolver.Entry entry=apps.get(i);
                    Set<String> library=games();
                    SharedPreferences.Editor edit=prefs.edit();
                    InstalledGames.attach(prefs,edit,library,game.toString(),entry.component);
                    edit.putStringSet("games",library).putString("app:"+game,entry.component.flattenToString())
                            .putString("entry:"+game,"已关联 · "+entry.label).apply();
                    if(start) play(game); else show();
                }).setNegativeButton("返回",(d,i)->show());
        if(!manual) prompt.setNeutralButton("手动关联",(d,i)->bind(game,start));
        prompt.show();
    }

    private void remember(SharedPreferences.Editor edit,Set<String> library,GameLibrary.Game game,GameResolver match) {
        if(game.cover!=null && !prefs.contains("art:"+game.uri))
            edit.putString("art:"+game.uri,game.cover.toString());
        if(match==null) return;
        edit.putString("entry:"+game.uri,match.status);
        if(match.direct!=null) {
            InstalledGames.attach(prefs,edit,library,game.uri.toString(),match.direct.component);
            edit.putString("app:"+game.uri,match.direct.component.flattenToString());
        }
        else edit.remove("app:"+game.uri);
    }

    private void identify(Uri game,boolean add,boolean start) {
        app.begin("正在识别文件夹里的启动程序…",task->{
            GameLibrary.Game folder=GameLibrary.scan(app,game,false,task).single();
            boolean refresh=!add && !start;
            GameResolver match=!refresh && prefs.contains("app:"+game)?null:
                    GameResolver.resolve(app,folder,GameResolver.installed(app),task);
            task.check();
            return ()->{
                SharedPreferences.Editor edit=prefs.edit();
                Set<String> library=games();
                if(add && library.add(game.toString()))
                    edit.putString("game:"+game,folder.name);
                if(!library.contains(game.toString())) return;
                remember(edit,library,folder,match);
                edit.putStringSet("games",library).apply();
                app.setStatus(match==null?"已关联游戏":match.status,false);
                if(!start || prefs.contains("playing")) {show();return;}
                if(match==null || match.direct!=null) {play(game);return;}
                if(!match.matches.isEmpty()) {choose(game,match.matches,true,false);return;}
                String help=folder.windows && folder.apks.isEmpty()?
                        "安卓不能直接运行 EXE。请使用游戏的安卓版。":
                        "请先在系统中安装来源可信的安卓版，再点「启动」重新识别。已安装但名称不同，可手动关联一次。";
                new AlertDialog.Builder(app).setTitle(match.status).setMessage(help)
                    .setPositiveButton("返回资源库",(d,i)->show())
                    .setNeutralButton("手动关联",(d,i)->bind(game,true))
                    .setNegativeButton("打开目录",(d,i)->openFolder(game)).show();
            };
        });
    }

    private void openFolder(Uri game) {
        try { app.startActivity(new Intent(Intent.ACTION_VIEW).setDataAndType(AndroidFiles.root(game),
                "vnd.android.document/directory").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)); }
        catch (RuntimeException e) { app.setStatus("系统无法打开该目录，请用文件管理器查看。",true); }
    }

    private void timerSettings() {
        String[] options={"手动计时","自动 · 离开 1 分钟后结束","自动 · 离开 3 分钟后结束",
                "自动 · 离开 5 分钟后结束","自动 · 离开 10 分钟后结束"};
        int index=0;
        if(prefs.getBoolean("autoClock",false))
            for(int i=0;i<PlayClock.MINUTES.length;i++) if(PlayClock.MINUTES[i]==PlayClock.minutes(prefs)) index=i+1;
        new AlertDialog.Builder(app).setTitle("游戏计时模式")
                .setSingleChoiceItems(options,index,(d,i)->{
                    d.dismiss();
                    if(i==0) {prefs.edit().putBoolean("autoClock",false).apply();show();return;}
                    new AlertDialog.Builder(app).setTitle(options[i])
                        .setMessage("仅检测从资源库启动的游戏。需允许使用情况访问和计时通知。切应用或锁屏会暂停，超时后按离开时间结算，即使游戏仍在后台。"+
                                "\n\n仅在本机处理，不记录其他应用的使用历史。从应用添加的游戏可用「批量存档备份」。文件夹游戏请单独开启「结束游玩时备份」。")
                        .setPositiveButton("启用",(a,b)->{
                            prefs.edit().putBoolean("autoClock",true).putInt("awayMinutes",PlayClock.MINUTES[i-1]).apply();
                            if(ready(null)) show();
                        }).setNegativeButton("取消",(a,b)->show()).show();
                }).setNegativeButton("返回",(d,i)->show()).show();
    }

    private boolean ready(Uri game) {
        boolean usage=PlayService.allowed(app);
        if(usage && PlayService.notifications(app)) return true;
        AlertDialog.Builder prompt=new AlertDialog.Builder(app).setTitle(usage?"允许游戏计时通知":"允许使用情况访问")
                .setMessage(usage?"自动模式需要常驻通知来显示时长和结束按钮。授权后请回到资源库重新启动游戏。":
                        "请在系统设置中允许「解读」访问使用情况，以判断游戏是否在前台。授权后请返回资源库启动游戏。")
                .setPositiveButton(usage?"设置通知":"前往设置",(d,i)->{
                    try {
                        if(!usage) app.startActivity(new Intent(android.provider.Settings.ACTION_USAGE_ACCESS_SETTINGS));
                        else if(android.os.Build.VERSION.SDK_INT>=33 && app.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS)
                                !=android.content.pm.PackageManager.PERMISSION_GRANTED && !prefs.getBoolean("timerAsked",false)) {
                            prefs.edit().putBoolean("timerAsked",true).apply();
                            app.requestPermissions(new String[]{android.Manifest.permission.POST_NOTIFICATIONS},119);
                        } else app.startActivity(new Intent(android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                                .putExtra(android.provider.Settings.EXTRA_APP_PACKAGE,app.getPackageName()));
                    } catch(RuntimeException unavailable) {app.setStatus("请在系统设置中手动授权，或改用手动计时。",true);}
                }).setNegativeButton("取消",null);
        if(game!=null) prompt.setNeutralButton("本次手动计时",(d,i)->launchSession(game,ComponentName.unflattenFromString(prefs.getString("app:"+game,"")),false));
        prompt.show();
        return false;
    }

    private void startAuto(Uri game,ComponentName component,String baseline) {
        if(app.isFinishing() || app.isDestroyed() || !ready(game)) return;
        try {
            PlayService.begin(app,prefs,game,component,baseline);
            app.setStatus("自动计时已开启，可从通知栏结束游玩。",false);
        } catch(ActivityNotFoundException missing) {
            prefs.edit().remove("app:"+game).remove("entry:"+game).apply();
            render(InstalledGames.isApp(game)?"原入口已失效，请重新扫描已安装游戏。":"原启动入口已失效，请点「启动」重新识别。",false);
        } catch(RuntimeException e) {app.setStatus("无法启动自动计时，请检查关联应用或改用手动模式。",true);}
    }

    private void sharedSettings() {
        boolean enabled=prefs.contains(SharedSaves.ROOT);
        AlertDialog.Builder dialog=new AlertDialog.Builder(app).setTitle("已安装游戏 · 批量存档备份")
                .setMessage("选一次存档总目录和独立的备份目录，适用于从应用添加的游戏。按包名或唯一的应用原名匹配子目录，只复制已识别的存档。\n\n"+
                        "例如 游戏存档 / com.example.game / saves。安卓私有目录无法读取。备份不加密，不会自动清理。\n\n"+
                        "开启自动计时后，离开游戏超时会自动备份。手动计时请点「结束游玩」。")
                .setPositiveButton(enabled?"重新设置":"选存档总目录",(d,i)->pick(SHARED_ROOT,false))
                .setNegativeButton("返回",null);
        if(enabled) dialog.setNeutralButton("查看匹配与关闭",(d,i)->{
            Uri root=Uri.parse(prefs.getString(SharedSaves.ROOT,""));
            Uri output=Uri.parse(prefs.getString(SharedSaves.OUTPUT,""));
            previewShared(root,output,false);
        });
        dialog.show();
    }

    private void previewShared(Uri root,Uri output,boolean setup) {
        hide();
        app.begin("正在匹配已安装游戏的存档…",task->{
            String report;
            try {
                report=new SharedSaves(app,prefs,root,output,task).report(prefs);
            } catch(IOException | RuntimeException error) {
                task.check();
                String why=error instanceof IOException?error.getMessage():"无法读取存档总目录，请重新授权。";
                if(setup) return ()->render(why,false);
                report=why;
            }
            String message=report+"\n\n来源 · "+AndroidFiles.name(app.getContentResolver(),AndroidFiles.root(root),"存档总目录")+
                    "\n备份到 · "+AndroidFiles.name(app.getContentResolver(),AndroidFiles.root(output),"备份目录");
            return ()->{
                show();
                AlertDialog.Builder dialog=new AlertDialog.Builder(app).setTitle("存档匹配结果").setMessage(message)
                        .setNegativeButton("返回",null);
                if(setup) dialog.setPositiveButton("启用批量备份",(d,i)->{
                    prefs.edit().putString(SharedSaves.ROOT,root.toString())
                            .putString(SharedSaves.OUTPUT,output.toString()).apply();
                    if(prefs.getBoolean("autoClock",false)) render("已启用批量存档备份。",false);
                    else {hide();timerSettings();}
                });
                else dialog.setNeutralButton("关闭批量备份",(d,i)->{
                    prefs.edit().remove(SharedSaves.ROOT).remove(SharedSaves.OUTPUT).apply();
                    render("已关闭批量备份，已有备份会保留。",false);
                });
                dialog.show();
            };
        });
    }

    private void launchSession(Uri game,ComponentName component,boolean automatic) {
        String target=SharedSaves.target(prefs,game);
        if(target.isEmpty() || (!automatic && !InstalledGames.isApp(game))) {
            launchSession(game,component,automatic,"");
            return;
        }
        app.begin("正在识别并记录启动前的存档…",task->{
            try {
                String baseline=SaveBackup.fingerprint(app,prefs,game,Uri.parse(target),task);
                return ()->launchSession(game,component,automatic,baseline);
            } catch(Exception error) {
                task.check();
                if(!InstalledGames.isApp(game)) throw error;
                String why=error instanceof IOException?error.getMessage():"请检查目录授权和存档设置。";
                return ()->new AlertDialog.Builder(app).setTitle("本次无法备份存档").setMessage(why)
                        .setPositiveButton("继续启动，本次不备份",(d,i)->launchSession(game,component,automatic,""))
                        .setNegativeButton("返回游戏库",(d,i)->show()).show();
            }
        });
    }

    private void launchSession(Uri game,ComponentName component,boolean automatic,String baseline) {
        if(automatic) {startAuto(game,component,baseline);return;}
        if(prefs.contains("playing")) return;
        try {
            app.startActivity(GameLibrary.launch(component));
            prefs.edit().putString("playing",game.toString()).putLong("started",System.currentTimeMillis())
                    .putString("manualBase",baseline).putString("manualScope",SharedSaves.scope(prefs,game))
                    .putString("manualOutput",SharedSaves.target(prefs,game)).apply();
            app.setStatus("计时中，退出游戏后请回到资源库点「结束游玩」。",false);
        } catch(RuntimeException e) {
            prefs.edit().remove("app:"+game).remove("entry:"+game).apply();
            render(InstalledGames.isApp(game)?"原入口已失效，请重新扫描已安装游戏。":"原启动入口已失效，请点「启动」重新识别。",false);
        }
    }

    private void endManual(Uri active,boolean keep) {
        String base=prefs.getString("manualBase","");
        String scope=prefs.getString("manualScope","");
        Uri output=Uri.parse(prefs.getString("manualOutput",""));
        GameLibrary.finish(prefs,active,System.currentTimeMillis(),keep);
        if(!keep) {show();return;}
        if(InstalledGames.isApp(active) && !base.isEmpty()) {
            app.beginTransfer("正在核对存档变化…",task->{
                String result=SaveBackup.changed(app,prefs,active,output,scope,base,task,2500);
                return ()->render(result,false);
            });
        } else if(prefs.contains("auto:"+active))
            snapshot(active,Uri.parse(prefs.getString("auto:"+active,"")),false,null,true);
        else {app.setStatus(summary(active),false);show();}
    }

    private void play(Uri game) {
        String running=prefs.getString("playing","");
        if(!running.isEmpty()) {
            Uri active=Uri.parse(running);
            String id=prefs.getString("playToken",null);
            if(id!=null) {
                new AlertDialog.Builder(app).setTitle("自动计时 · "+GameLibrary.title(prefs,active.toString()))
                        .setMessage("已记录 "+GameLibrary.duration(prefs.getLong("playElapsed",0))+
                                "\n离开游戏 "+PlayClock.minutes(prefs)+" 分钟后自动结束。手动结束前请先在游戏中保存。")
                        .setPositiveButton("结束游玩",(d,i)->PlayService.command(app,id,false))
                        .setNeutralButton("放弃本次",(d,i)->PlayService.command(app,id,true))
                        .setNegativeButton("继续计时",null).show();
                return;
            }
            long elapsed=Math.max(0,System.currentTimeMillis()-prefs.getLong("started",0));
            new AlertDialog.Builder(app).setTitle("结束游玩 · "+GameLibrary.title(prefs,active.toString()))
                .setMessage("本次计时 "+GameLibrary.duration(elapsed)+"。请先保存并退出游戏。"+
                        (!prefs.getString("manualBase","").isEmpty()?"确认后将检查并备份变化的存档。":
                        prefs.contains("auto:"+active)?"确认后将备份已记住的存档。":"")+
                        "\n切到后台也会计时。时间不准时可以放弃本次记录。")
                .setPositiveButton("结束游玩",(d,i)->endManual(active,true))
                .setNeutralButton("放弃本次",(d,i)->endManual(active,false))
                .setNegativeButton("继续计时",null).show();
            return;
        }
        ComponentName component=ComponentName.unflattenFromString(prefs.getString("app:"+game,""));
        if(component==null) {
            if(InstalledGames.isApp(game)) render("未找到启动入口。请确认游戏仍已安装，再扫描一次。",false);
            else identify(game,false,true);
            return;
        }
        boolean automatic=prefs.getBoolean("autoClock",false);
        if(!automatic || ready(game)) launchSession(game,component,automatic);
    }

    private void autoBackup(Uri game) {
        if(prefs.contains("auto:"+game)) {
            new AlertDialog.Builder(app).setMessage("关闭结束游玩时的备份？已有文件会保留。")
                .setPositiveButton("关闭备份",(d,i)->{prefs.edit().remove("auto:"+game).remove("scope:"+game).apply();show();})
                .setNegativeButton("取消",null).show();
            return;
        }
        app.begin("核对已记住的存档…",task->{
            String memory=prefs.getString(SaveHints.key(game),"");
            SaveSearch.Folder hit=GameLibrary.remembered(SaveSearch.detect(app,game,task,null,memory),memory);
            return ()->new AlertDialog.Builder(app).setTitle("结束游玩时备份")
                .setMessage(hit.path+"\n"+hit.scope()+"\n点「结束游玩」后将新建一份未加密备份，不自动清理。请选择存档目录之外的目标。")
                .setPositiveButton("选择备份位置",(d,i)->{
                    selected=game;
                    pendingScope=GameLibrary.scope(hit)+":"+memory;
                    pick(AUTO,false);
                }).setNegativeButton("取消",null).show();
        });
    }

    private void findSaves(Uri game) { findSaves(game,null); }

    private void startComparison(Uri game) {
        app.begin("正在记录文件大小和修改时间…",task -> {
            SaveSearch baseline=SaveSearch.find(app,game,task);
            return () -> {
                app.setStatus("等待游戏保存，返回后点「完成检测」。",false);
                new AlertDialog.Builder(app).setTitle("等待游戏保存")
                    .setMessage("保持解读打开，切换到游戏并保存一次。退出游戏后回到这里，点「完成检测」。"+
                        (baseline.partial?"\n部分目录未扫描，请选择更具体的目录。":"")+
                        (baseline.hints.missingTime?"\n部分文件没有修改时间，大小不变的修改可能无法识别。":""))
                    .setPositiveButton("完成检测",(d,i)->findSaves(game,baseline))
                    .setNegativeButton("取消对比",(d,i)->app.setStatus("已取消对比。",false))
                    .setOnCancelListener(d->app.setStatus("已取消对比。",false)).show();
            };
        });
    }

    private void findSaves(Uri game,SaveSearch before) {
        String key=SaveHints.key(game);
        String memory=prefs.getString(key,"");
        app.begin(before==null?"正在识别存档…":"正在对比文件变化…",task -> {
            SaveSearch scan=SaveSearch.detect(app,game,task,before,memory);
            return () -> {
                String title=(before==null?"智能识别存档":"存档变化")+" · "+scan.results.size()+" 个位置";
                if (scan.partial) title+="（部分目录未扫描）";
                String engine=scan.hints.engine();
                if (!engine.isEmpty()) title+="\n引擎线索 · "+engine;
                app.setStatus(title,false);
                AlertDialog.Builder dialog=new AlertDialog.Builder(app).setTitle(title)
                        .setNeutralButton("手动选择存档",(d,i)->pick(BACKUP,false));
                if (memory.isEmpty()) dialog.setNegativeButton("取消",null);
                else dialog.setNegativeButton("清除记忆",(d,i)->{
                    prefs.edit().remove(key).remove("auto:"+game).remove("scope:"+game).apply();
                    findSaves(game);
                });
                if (before==null) dialog.setPositiveButton("开始对比",(d,i)->startComparison(game));
                else dialog.setPositiveButton("返回全部",(d,i)->findSaves(game));
                if (scan.results.isEmpty()) {
                    dialog.setMessage((before==null ?
                            "没找到存档？点「开始对比」，再到游戏内保存一次。" :
                            "没有检测到新增或修改的候选文件。请确认游戏已保存到本地。")+
                            "\n只能查找已授权的目录，无法读取其他应用的私有数据。");
                } else {
                    String[] labels=new String[scan.results.size()];
                    for (int j=0;j<labels.length;j++) {
                        SaveSearch.Folder hit=scan.results.get(j);
                        labels[j]=hit.path+"\n"+hit.scope();
                    }
                    dialog.setItems(labels,(d,i)->confirmSave(game,scan.results.get(i)));
                }
                dialog.show();
            };
        });
    }

    private void confirmSave(Uri game,SaveSearch.Folder hit) {
        String preview="";
        if (hit.selected!=null) {
            List<String> names=new ArrayList<>(hit.selected);
            names.sort(String.CASE_INSENSITIVE_ORDER);
            int limit=hit.inferred?128:4;
            preview="\n"+String.join("、",names.subList(0,Math.min(names.size(),limit)))+
                    (names.size()>limit?"…":"");
        }
        new AlertDialog.Builder(app).setTitle("确认备份范围")
            .setMessage(hit.path+"\n"+hit.scope()+preview+
                    (hit.inferred?"\n文件变化也可能来自其他操作，请核对后再备份。":"")+
                    "\n\n请先退出游戏。备份将写入新目录，不覆盖原文件。")
            .setNeutralButton("记住位置",(a,b)->{
                try {
                    prefs.edit().putString(SaveHints.key(game),SaveHints.remember(hit)).remove("auto:"+game).remove("scope:"+game).apply();
                    findSaves(game);
                } catch (IllegalArgumentException e) {app.setStatus(e.getMessage(),true);}
            })
            .setPositiveButton("选择备份位置",(a,b)->{
                source=game; restore=false; detected=hit;
                pick(TARGET,false);
            }).setNegativeButton("取消",null).show();
    }

    private void integrity(Uri game,boolean create) {
        app.beginTransfer("正在核对游戏文件…",task -> {
            String id=GameIntegrity.hex(java.security.MessageDigest.getInstance("SHA-256").digest(
                    game.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8)));
            File index=new File(app.getNoBackupFilesDir(),id+".manifest");
            if (!create && !index.exists()) throw new IOException("请先在游戏正常时保存文件清单。");
            String result=GameIntegrity.compare(index,AndroidFiles.folderSources(app,game,Uri.EMPTY,task),create,task);
            return () -> {
                app.setStatus("文件检查完成。",false);
                new AlertDialog.Builder(app).setTitle("文件完整性").setMessage(result).setPositiveButton("确定",null).show();
            };
        });
    }

    void settings(LinearLayout body) {
        LinearLayout colors=app.section(body,"主题颜色");
        String[] names={"青绿","海蓝","藤紫","秋枫","星夜"};
        int[] palette={0xff0c6c5e,0xff2457ab,0xff6b41a3,0xffa4431c,0xff544bc2};
        Button[] shades=new Button[palette.length];
        for(int i=0;i<palette.length;i++){
            int color=palette[i];
            shades[i]=app.action(names[i],()->{
                prefs.edit().putInt("accent",color).putBoolean("adaptive",false).apply();
                app.redraw();
            },prefs.getInt("accent",0xff544bc2)==color);
        }
        app.actions(colors,shades[0],shades[1],shades[2]);
        app.actions(colors,shades[3],shades[4],app.action("切换明暗",app::switchTheme,false));
        LinearLayout art=app.section(body,"背景与每日换图");
        CheckBox adaptive=new CheckBox(app);
        adaptive.setText("主题色跟随背景图片");
        adaptive.setTextColor(app.INK);
        adaptive.setChecked(prefs.getBoolean("adaptive",false));
        adaptive.setOnCheckedChangeListener((v,on)->{
            prefs.edit().putBoolean("adaptive",on).apply();
            String path=prefs.getString("wall","");
            if(on && !path.isEmpty() && !prefs.contains("sample"))app.background(()->{
                Bitmap image=read(path,128);
                if(image!=null && path.equals(prefs.getString("wall","")))
                    prefs.edit().putInt("sample",PageArtwork.sample(image)).apply();
                app.runOnUiThread(()->{if(!app.isDestroyed())app.redraw();});
            });
            else app.redraw();
        });
        art.addView(adaptive,app.spaced(6));
        SeekBar opacity=new SeekBar(app);
        opacity.setMax(100);
        opacity.setProgress(prefs.getInt("transparency",32));
        TextView label=app.text("背景透明度    "+opacity.getProgress()+"%",14,app.INK);
        art.addView(label,app.spaced(8));
        art.addView(opacity,app.spaced(8));
        opacity.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener(){
            public void onProgressChanged(SeekBar bar,int value,boolean user) {
                label.setText("背景透明度    "+value+"%");
                if(user)prefs.edit().putInt("transparency",value).apply();
            }
            public void onStartTrackingTouch(SeekBar bar){}
            public void onStopTrackingTouch(SeekBar bar){app.redraw();}
        });
        String mode=prefs.getString("dailyScene","");
        app.actions(art,app.action("选择背景图片",()->pick(WALL,true),false),
                app.action("清除背景",()->{pictures.forget("wall");prefs.edit().remove("wall").remove("sample").apply();app.redraw();},false));
        if(prefs.contains("wall")) app.actions(art,app.action("调整当前背景",()->
                pictures.customize("wall",null,app.wallpaperAspect()),false));
        app.actions(art,app.action("内置手绘 · 不联网",()->app.selectScene(""),mode.isEmpty()));
        app.actions(art,app.action("每日手绘 · 彩 雅介",()->app.selectScene("art"),mode.equals("art")));
        app.actions(art,app.action("每日实景 · 维基共享资源",()->app.selectScene("photo"),mode.equals("photo")));
        CheckBox autoImport=new CheckBox(app);
        autoImport.setText("解压完成后自动添加识别到的游戏");
        autoImport.setTextColor(app.INK);
        autoImport.setChecked(prefs.getBoolean("importGames",true));
        autoImport.setOnCheckedChangeListener((v,on)->prefs.edit().putBoolean("importGames",on).apply());
        art.addView(autoImport,app.spaced(8));
        LinearLayout saves=app.section(body,"存档管理");
        saves.addView(app.text("先选择来源，再选择保存位置。恢复时会新建目录。",13,app.MUTED),app.spaced(5));
        app.actions(saves,app.action("存档时间线",()->timeline(null),false));
        app.actions(saves,app.action("自动识别存档",()->pick(SEARCH,false),false));
        app.actions(saves,app.action("备份存档",()->pick(BACKUP,false),false),
                app.action("恢复存档到新目录",()->pick(RESTORE,false),false));
        LinearLayout maintenance=app.section(body,"解压与存储");
        CheckBox floating=new CheckBox(app);
        app.checkStyle(floating);
        floating.setText("应用内悬浮进度");
        floating.setMinHeight(app.dp(48));
        floating.setChecked(prefs.getBoolean("float",true));
        floating.setOnCheckedChangeListener((v,on)->prefs.edit().putBoolean("float",on).apply());
        maintenance.addView(floating,MainActivity.wide());
        app.actions(maintenance,app.action("恢复可读文件 · ZIP / MP4",app::recover,false));
        app.actions(maintenance,app.action("清理临时文件和断点",()->{
                    new AlertDialog.Builder(app).setMessage("删除本应用临时文件和断点？断点无法恢复。")
                        .setPositiveButton("清理",(a,b)->app.begin("清理缓存…",task -> {
                            boolean done=clean(app.getCacheDir()) & TransferPolicy.clear(app);
                            return ()->app.setStatus(done?"已清理临时文件和断点。":"部分缓存未能清理。",!done);
                        })).setNegativeButton("取消",null).show();
        },false));
    }

    private static boolean clean(File cache) throws IOException {
        boolean ok=true;
        File[] files=cache.listFiles();
        if (files==null) return false;
        for (File item:files) {
            if (!item.getCanonicalFile().getParentFile().equals(cache.getCanonicalFile())) continue;
            if (item.isFile() && item.getName().matches("directunzip-(archive|input)-.+[.]tmp")) ok &= item.delete();
            if (item.isDirectory() && item.getName().matches("parts-[a-f0-9-]{36}")) {
                File[] parts=item.listFiles();
                if (parts!=null) for (File part:parts) if (part.isFile()) ok &= part.delete();
                ok &= item.delete();
            }
        }
        return ok;
    }

    void result(int request,Uri uri) {
        switch(request) {
            case SHARED_ROOT:
                pendingRoot=uri;
                new AlertDialog.Builder(app).setTitle("选择备份位置")
                        .setMessage("请选择存档总目录以外的文件夹。所有匹配的游戏共用此位置，已有文件会保留。")
                        .setPositiveButton("选备份目录",(d,i)->pick(SHARED_OUTPUT,false))
                        .setNegativeButton("取消",null).show();
                break;
            case SHARED_OUTPUT:
                if(pendingRoot!=null) previewShared(pendingRoot,uri,true);
                else render("请重新选择存档总目录。",false);
                pendingRoot=null;
                break;
            case SCAN: discover(uri); break;
            case AUTO:
                if(selected==null || pendingScope==null) {app.setStatus("请重新设置结束备份。",true);return;}
                if(GameLibrary.identity(selected).equals(GameLibrary.identity(uri))) {
                    app.setStatus("请选择游戏文件夹之外的目标。",true);return;
                }
                prefs.edit().putString("auto:"+selected,uri.toString()).putString("scope:"+selected,pendingScope).apply();
                pendingScope=null;
                app.setStatus("已开启结束游玩时备份。",false);show();break;
            case PLAY_FOLDER:
            case GAME:
                for(String item:games()) if(GameLibrary.identity(Uri.parse(item)).equals(GameLibrary.identity(uri))) {
                    if(request==PLAY_FOLDER && !prefs.contains("playing")) play(Uri.parse(item));
                    else show();
                    return;
                }
                identify(uri,true,request==PLAY_FOLDER); break;
            case COVER: if(selected!=null)pictures.customize("art:"+selected,uri,coverAspect); break;
            case WALL: pictures.customize("wall",uri,app.wallpaperAspect()); break;
            case SEARCH: findSaves(uri); break;
            case BACKUP: case RESTORE:
                detected=null; source=uri; restore=request==RESTORE; pick(TARGET,false); break;
            case TARGET:
                if (source==null || source.equals(uri)) { app.setStatus("请重新选择不同的来源和目标。",true);return; }
                snapshot(source,uri,restore,detected,false);
                source=null; detected=null;
        }
    }

    private void timeline(Uri game) {
        List<String[]> rows=SaveBackup.versions(prefs,game);
        if(rows.isEmpty()){Toast.makeText(app,"还没有备份版本",Toast.LENGTH_SHORT).show();return;}
        String[] labels=new String[rows.size()];
        java.text.SimpleDateFormat format=new java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss",Locale.ROOT);
        for(int i=0;i<rows.size();i++) {
            String[] row=rows.get(i);
            labels[i]=format.format(new Date(Long.parseLong(row[0])))+"\n"+
                    (row[1].isEmpty()?"手动备份":GameLibrary.title(prefs,row[1]));
        }
        new AlertDialog.Builder(app).setTitle("存档时间线").setItems(labels,(d,i)->{
            String[] row=rows.get(i);
            AlertDialog.Builder choice=new AlertDialog.Builder(app).setTitle(labels[i])
                    .setMessage(row[3].isEmpty()?"此版本可恢复到新目录，原进度会保留。":
                            "请先退出游戏。回滚会将当前存档保留为新版本，需要原目录写入权限。")
                    .setNegativeButton("取消",null).setNeutralButton("恢复到新目录",(x,y)->{
                        hide();source=Uri.parse(row[2]);restore=true;detected=null;pick(TARGET,false);
                    });
            if(!row[3].isEmpty()&&!prefs.contains("playing"))choice.setPositiveButton("回滚到此版本",(x,y)->{
                hide();
                app.beginTransfer("正在回滚存档…",task->{
                    task.startItem("回滚存档",0,1);
                    SaveBackup.rollback(app,prefs,row,task,task::progress);
                    return ()->app.setStatus("回滚完成，原存档已保留。",false);
                });
            });
            choice.show();
        }).setNegativeButton("关闭",null).show();
    }

    private void snapshot(Uri from, Uri to,boolean restore,SaveSearch.Folder selection,boolean automatic) {
        app.beginTransfer("正在整理存档…",task -> {
            task.startItem(restore ? "恢复存档" : "备份存档",0,1);
            SaveSearch.Folder match=automatic?SaveBackup.remembered(app,prefs,from,task):selection;
            List<VideoEngine.SourceEntry> entries=AndroidFiles.saveSources(app,from,to,task,match);
            String name=SaveBackup.copy(app,to,entries,restore,task,task::progress,prefs,from,match);
            task.progress(100);
            return ()->app.setStatus("存档已复制到 "+name+"，原文件未覆盖。",false);
        });
    }
}
