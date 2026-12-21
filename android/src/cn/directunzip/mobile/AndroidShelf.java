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
    private static final int GAME=40, COVER=41, WALL=42, BACKUP=43, RESTORE=44, TARGET=45, SEARCH=46, SCAN=47, AUTO=48;
    private String pendingScope;
    private final MainActivity app;
    private final SharedPreferences prefs;
    private Uri selected, source;
    private boolean restore;
    private SaveSearch.Folder detected;

    AndroidShelf(MainActivity activity, SharedPreferences preferences) {
        app=activity;
        prefs=preferences;
    }

    private void pick(int request, boolean image) {
        Intent intent=new Intent(image ? Intent.ACTION_OPEN_DOCUMENT : Intent.ACTION_OPEN_DOCUMENT_TREE);
        if (image) intent.addCategory(Intent.CATEGORY_OPENABLE).setType("image/*");
        intent.addFlags(Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION | Intent.FLAG_GRANT_READ_URI_PERMISSION);
        if (request==TARGET || request==AUTO) intent.addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
        app.startActivityForResult(intent,request);
    }

    // Restrict bitmap decoding to sampled, locally granted content.
    private Bitmap read(String value, int limit) {
        if (value.isEmpty()) return null;
        Uri uri=Uri.parse(value);
        if (!"content".equals(uri.getScheme())) return null;
        BitmapFactory.Options opts=new BitmapFactory.Options();
        opts.inJustDecodeBounds=true;
        try {
            try (InputStream data=app.getContentResolver().openInputStream(uri)) {
                BitmapFactory.decodeStream(data,null,opts);
            }
            if (opts.outWidth<=0 || opts.outHeight<=0 || opts.outWidth>65536 || opts.outHeight>65536) return null;
            opts.inJustDecodeBounds=false;
            opts.inSampleSize=1;
            while (Math.max(opts.outWidth,opts.outHeight)/opts.inSampleSize>limit) opts.inSampleSize*=2;
            try (InputStream data=app.getContentResolver().openInputStream(uri)) {
                return BitmapFactory.decodeStream(data,null,opts);
            }
        } catch (IOException | RuntimeException error) { return null; }
    }

    void image(ImageView view,String key,int limit) {
        String uri=prefs.getString(key,"");
        if (uri.isEmpty()) return;
        app.background(() -> {
            Bitmap bmp=read(uri,limit);
            if (bmp!=null) app.runOnUiThread(() -> { if (!app.isDestroyed()) view.setImageBitmap(bmp); });
        });
    }

    private Set<String> games() { return new LinkedHashSet<>(prefs.getStringSet("games",Collections.emptySet())); }

    void show() {
        LinearLayout body=app.column();
        body.setPadding(app.dp(16),app.dp(8),app.dp(16),app.dp(12));
        ScrollView scroll=new ScrollView(app);
        scroll.addView(body);
        AlertDialog dialog=new AlertDialog.Builder(app).setTitle("游戏资源库").setView(scroll).setNegativeButton("关闭",null).create();
        if(prefs.contains("playing")) {
            Button end=app.button("结束游玩 · "+prefs.getString("game:"+prefs.getString("playing",""),"游戏"),true);
            end.setOnClickListener(v->{dialog.dismiss();play(Uri.parse(prefs.getString("playing","")));});
            body.addView(end,MainActivity.wide());
        }
        for (String key:games()) {
            Uri game=Uri.parse(key);
            LinearLayout row=new LinearLayout(app);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(0,0,0,app.dp(8));
            ImageView art=new ImageView(app);
            art.setScaleType(ImageView.ScaleType.CENTER_CROP);
            art.setImageResource(app.getApplicationInfo().icon);
            if(prefs.contains("art:"+key)) image(art,"art:"+key,256);
            else if(prefs.contains("app:"+key)) {
                try {art.setImageDrawable(app.getPackageManager().getActivityIcon(ComponentName.unflattenFromString(prefs.getString("app:"+key,""))));}
                catch (Exception ignored) { }
            }
            LinearLayout.LayoutParams params=new LinearLayout.LayoutParams(app.dp(68),app.dp(68));
            params.rightMargin=app.dp(12);
            row.addView(art,params);
            Button title=app.button(prefs.getString("game:"+key,"游戏"),false);
            title.setOnClickListener(v -> {
                dialog.dismiss();
                selected=game;
                new AlertDialog.Builder(app).setTitle(summary(game)).setItems(
                        new String[]{"打开游戏目录","选择封面","移出资源库（保留文件）","保存文件清单","核对文件","自动识别存档","关联已安装游戏","结束游玩时备份"},(d,i)->{
                    if (i==0) {
                        try { app.startActivity(new Intent(Intent.ACTION_VIEW).setDataAndType(AndroidFiles.root(game),
                                "vnd.android.document/directory").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)); }
                        catch (RuntimeException e) { app.setStatus("系统无法打开该目录，请用文件管理器查看。",true); }
                    } else if (i==1) pick(COVER,true);
                    else if (i==3) new AlertDialog.Builder(app).setMessage("确认游戏正常后建立或替换本机文件清单？")
                            .setPositiveButton("保存",(a,b)->integrity(game,true)).setNegativeButton("取消",null).show();
                    else if (i==4) integrity(game,false);
                    else if (i==5) findSaves(game);
                    else if (i==6) bind(game,false);
                    else if (i==7) autoBackup(game);
                    else {
                        if(key.equals(prefs.getString("playing",""))) {app.setStatus("请先结束游玩。",true);return;}
                        Set<String> list=games(); list.remove(key);
                        prefs.edit().putStringSet("games",list).remove("art:"+key).remove("game:"+key).remove("played:"+key)
                                .remove("auto:"+key).remove("scope:"+key).remove("app:"+key).remove(SaveHints.key(game)).apply();
                        show();
                    }
                }).show();
            });
            row.addView(title,MainActivity.weighted());
            if(!prefs.contains("playing")) {
                Button start=app.button("启动",true);
                start.setOnClickListener(v->{dialog.dismiss();play(game);});
                row.addView(start);
            }
            body.addView(row,MainActivity.wide());
        }
        Button add=app.button("添加游戏文件夹",true);
        add.setOnClickListener(v -> {dialog.dismiss();pick(GAME,false);});
        body.addView(add,MainActivity.wide());
        Button scan=app.button("批量扫描添加",false);
        scan.setOnClickListener(v->{dialog.dismiss();pick(SCAN,false);});
        body.addView(scan,MainActivity.wide());
        dialog.show();
    }

    private String summary(Uri game) {
        return prefs.getString("game:"+game,"游戏")+"\n累计 "+GameLibrary.duration(prefs.getLong("played:"+game,0))+
                (prefs.contains("auto:"+game)?" · 结束备份已开启":"");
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
                        Set<String> library=games();
                        SharedPreferences.Editor edit=prefs.edit();
                        for(int j=0;j<names.length;j++) if(checked[j]) {
                            GameLibrary.Game g=found.games.get(j);
                            library.add(g.uri.toString());
                            edit.putString("game:"+g.uri,g.name);
                            if(g.cover!=null) edit.putString("art:"+g.uri,g.cover.toString());
                        }
                        edit.putStringSet("games",library).apply();
                        show();
                    }).setNegativeButton("取消",null).show();
            };
        });
    }

    private void bind(Uri game,boolean start) {
        app.begin("查找有启动图标的应用…",task->{
            List<android.content.pm.ResolveInfo> apps=GameLibrary.launchers(app);
            String[] names=new String[apps.size()];
            for(int i=0;i<apps.size();i++) {
                android.content.pm.ResolveInfo item=apps.get(i);
                names[i]=item.loadLabel(app.getPackageManager())+"\n"+item.activityInfo.packageName;
            }
            return ()->{
                if(names.length==0) {app.setStatus("未找到可启动的应用，请先安装游戏。",true);return;}
                new AlertDialog.Builder(app).setTitle(start?"选择并启动已安装的游戏":"选择关联的游戏应用")
                    .setItems(names,(d,i)->{
                        android.content.pm.ActivityInfo item=apps.get(i).activityInfo;
                        ComponentName component=new ComponentName(item.packageName,item.name);
                        prefs.edit().putString("app:"+game,component.flattenToString()).apply();
                        if(start) play(game); else show();
                    }).setNegativeButton("取消",null).show();
            };
        });
    }

    private void play(Uri game) {
        String running=prefs.getString("playing","");
        if(!running.isEmpty()) {
            Uri active=Uri.parse(running);
            long elapsed=Math.max(0,System.currentTimeMillis()-prefs.getLong("started",0));
            new AlertDialog.Builder(app).setTitle("结束游玩 · "+prefs.getString("game:"+active,"游戏"))
                .setMessage("本次计时 "+GameLibrary.duration(elapsed)+"。请先保存并退出游戏。"+
                        (prefs.contains("auto:"+active)?"确认后将备份已记住的存档。":"")+
                        "\n切到后台也会计时。时间不准时可以放弃本次记录。")
                .setPositiveButton("结束游玩",(d,i)->{
                    GameLibrary.finish(prefs,active,System.currentTimeMillis(),true);
                    if(prefs.contains("auto:"+active))
                        snapshot(active,Uri.parse(prefs.getString("auto:"+active,"")),false,null,true);
                    else {app.setStatus(summary(active),false);show();}
                }).setNeutralButton("放弃本次",(d,i)->{GameLibrary.finish(prefs,active,0,false);show();})
                .setNegativeButton("继续计时",null).show();
            return;
        }
        ComponentName component=ComponentName.unflattenFromString(prefs.getString("app:"+game,""));
        if(component==null) {bind(game,true);return;}
        try {
            app.startActivity(GameLibrary.launch(component));
            prefs.edit().putString("playing",game.toString()).putLong("started",System.currentTimeMillis()).apply();
            app.setStatus("计时中，退出游戏后请回到资源库点「结束游玩」。",false);
        } catch (RuntimeException e) {
            prefs.edit().remove("app:"+game).apply();
            app.setStatus("应用无法启动，请重新关联已安装的游戏。",true);
        }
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

    void tools() {
        boolean floating=prefs.getBoolean("float",true);
        new AlertDialog.Builder(app).setTitle("工具与外观").setItems(new String[]{
                "恢复可读文件 · ZIP / MP4","备份存档","恢复存档到新目录","主题颜色","选择背景图片","清除背景",
                (floating?"关闭":"开启")+"应用内悬浮进度","清理临时文件和断点","自动识别存档"},(d,i)->{
            switch(i) {
                case 0: app.recover(); break;
                case 1: case 2:
                    new AlertDialog.Builder(app).setTitle(i==1?"选择游戏存档文件夹":"选择备份文件夹")
                            .setMessage("接着选择保存位置。将创建新目录，不覆盖现有文件。")
                            .setPositiveButton("选择来源",(a,b)->pick(i==1?BACKUP:RESTORE,false)).setNegativeButton("取消",null).show();
                    break;
                case 3:
                    new AlertDialog.Builder(app).setTitle("主题颜色").setItems(new String[]{"青绿","海蓝","藤紫","秋枫"},(a,b)->{
                        prefs.edit().putInt("accent",new int[]{0xff0c6c5e,0xff2457ab,0xff6b41a3,0xffa4431c}[b]).apply();
                        app.redraw();
                    }).show(); break;
                case 4: pick(WALL,true); break;
                case 5: prefs.edit().remove("wall").apply(); app.redraw(); break;
                case 6: prefs.edit().putBoolean("float",!floating).apply(); app.setStatus("下次任务生效。",false); break;
                case 8: pick(SEARCH,false); break;
                case 7:
                    new AlertDialog.Builder(app).setMessage("删除本应用临时文件和断点？断点无法恢复。")
                        .setPositiveButton("清理",(a,b)->app.begin("清理缓存…",task -> {
                            boolean done=clean(app.getCacheDir()) & TransferPolicy.clear(app);
                            return ()->app.setStatus(done?"已清理临时文件和断点。":"部分缓存未能清理。",!done);
                        })).setNegativeButton("取消",null).show();
            }
        }).show();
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
            case SCAN: discover(uri); break;
            case AUTO:
                if(selected==null || pendingScope==null) {app.setStatus("请重新设置结束备份。",true);return;}
                if(GameLibrary.identity(selected).equals(GameLibrary.identity(uri))) {
                    app.setStatus("请选择游戏文件夹之外的目标。",true);return;
                }
                prefs.edit().putString("auto:"+selected,uri.toString()).putString("scope:"+selected,pendingScope).apply();
                pendingScope=null;
                app.setStatus("已开启结束游玩时备份。",false);show();break;
            case GAME:
                Set<String> list=games();
                for(String item:list) if(GameLibrary.identity(Uri.parse(item)).equals(GameLibrary.identity(uri))) {
                    show();return;
                }
                list.add(uri.toString());
                prefs.edit().putStringSet("games",list).putString("game:"+uri,
                        AndroidFiles.name(app.getContentResolver(),AndroidFiles.root(uri),"游戏")).apply();
                app.background(()->{
                    try {
                        GameLibrary.Inventory found=GameLibrary.scan(app,uri,false,()->{});
                        if(!found.games.isEmpty() && found.games.get(0).cover!=null) app.runOnUiThread(()->{
                            if(games().contains(uri.toString()) && !prefs.contains("art:"+uri))
                                prefs.edit().putString("art:"+uri,found.games.get(0).cover.toString()).apply();
                        });
                    } catch(IOException | RuntimeException ignored) { }
                });
                show(); break;
            case COVER: if (selected!=null) prefs.edit().putString("art:"+selected,uri.toString()).apply(); show(); break;
            case WALL: prefs.edit().putString("wall",uri.toString()).apply(); app.redraw(); break;
            case SEARCH: findSaves(uri); break;
            case BACKUP: case RESTORE:
                detected=null; source=uri; restore=request==RESTORE; pick(TARGET,false); break;
            case TARGET:
                if (source==null || source.equals(uri)) { app.setStatus("请重新选择不同的来源和目标。",true);return; }
                snapshot(source,uri,restore,detected,false);
                source=null; detected=null;
        }
    }

    private void snapshot(Uri from, Uri to,boolean restore,SaveSearch.Folder selection,boolean automatic) {
        app.beginTransfer("正在整理存档…",task -> {
            task.startItem(restore ? "恢复存档" : "备份存档",0,1);
            SaveSearch.Folder match=selection;
            if(automatic) {
                String memory=prefs.getString(SaveHints.key(from),"");
                match=GameLibrary.remembered(SaveSearch.detect(app,from,task,null,memory),memory);
                if(!prefs.getString("scope:"+from,"").equals(GameLibrary.scope(match)+":"+memory))
                    throw new IOException("备份范围已变化，请重新设置结束备份。");
            }
            List<VideoEngine.SourceEntry> entries=AndroidFiles.saveSources(app,from,to,task,match);
            long total=0,done=0;
            int count=0;
            for (VideoEngine.SourceEntry entry:entries) if (entry.source!=null) {total=Math.addExact(total,entry.size);count++;}
            if (count==0) throw new IOException("没有找到存档文件。");
            byte[] buffer=new byte[131072];
            try (AndroidFiles.Tree tree=new AndroidFiles.Tree(app.getContentResolver(),to)) {
                for (VideoEngine.SourceEntry entry:entries) {
                    task.check();
                    String full=new String(entry.name,java.nio.charset.StandardCharsets.UTF_8);
                    String name=full.substring(full.indexOf('/')+1);
                    if (name.isEmpty()) continue;
                    if (entry.source==null) {tree.directory(name.substring(0,name.length()-1));continue;}
                    try (InputStream input=entry.source.open(); OutputStream output=tree.file(name)) {
                        long left=entry.size;
                        for (int n;(n=input.read(buffer))!=-1;) {
                            task.check();
                            if (n>left) throw new IOException("来源文件已变化。");
                            output.write(buffer,0,n); left-=n; done+=n;
                            task.progress((int)(99.0*done/Math.max(total,1)));
                        }
                        if (left!=0) throw new IOException("存档读取不完整。");
                    }
                }
                task.check();
                String name=tree.publish((restore?"Restored-":"Backup-")+System.currentTimeMillis());
                task.progress(100);
                return ()->app.setStatus("存档已复制到 "+name+"，原文件未覆盖。",false);
            }
        });
    }
}
