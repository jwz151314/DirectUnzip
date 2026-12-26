package cn.directunzip.mobile;

import android.content.Context;
import android.content.SharedPreferences;
import android.net.Uri;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;
import java.util.function.IntConsumer;

// The foreground timer and the manual picker use the same scoped, staged writer.
final class SaveBackup {
    static SaveSearch.Folder remembered(Context app,SharedPreferences prefs,Uri game,
            ArchiveEngine.Cancellation task) throws IOException {
        String memory=prefs.getString(SaveHints.key(game),"");
        SaveSearch.Folder match=GameLibrary.remembered(SaveSearch.detect(app,game,task,null,memory),memory);
        if(!prefs.getString("scope:"+game,"").equals(GameLibrary.scope(match)+":"+memory))
            throw new IOException("备份范围已变化，请重新设置结束备份。");
        return match;
    }

    private static final String EMPTY="no-shared-save";

    private static final class Snapshot {
        final String location;
        final SaveSearch.Folder folder;
        final Uri origin;
        final List<VideoEngine.SourceEntry> files;
        Snapshot(Context app,SharedPreferences prefs,Uri game,Uri target,
                ArchiveEngine.Cancellation task) throws IOException {
            Uri source=game;
            SaveSearch.Folder match;
            if(InstalledGames.isApp(game)) {
                source=Uri.parse(SharedSaves.scope(prefs,game));
                match=new SharedSaves(app,prefs,source,target,task).find(game);
                location=match==null?EMPTY:SaveHints.remember(match)+":";
            } else {
                match=remembered(app,prefs,game,task);
                location="";
            }
            folder=match;
            origin=source;
            files=match==null?Collections.emptyList():AndroidFiles.saveSources(app,source,target,task,match);
        }
        String digest(AndroidFiles.Tree tree,ArchiveEngine.Cancellation task) throws Exception {
            return location.equals(EMPTY)?EMPTY:location+stream(files,tree,task,n->{},true);
        }
    }

    static String fingerprint(Context app,SharedPreferences prefs,Uri game,Uri target,
            ArchiveEngine.Cancellation task) throws Exception {
        return new Snapshot(app,prefs,game,target,task).digest(null,task);
    }

    private static void checkSettings(SharedPreferences prefs,Uri game,Uri target,String scope)
            throws IOException {
        if(scope.isEmpty() || !scope.equals(SharedSaves.scope(prefs,game)) ||
                !target.toString().equals(SharedSaves.target(prefs,game)))
            throw new IOException("备份设置已变化，请手动备份。");
    }

    // Compare contents as well as names. Providers may omit timestamps or round them to seconds.
    private static String stream(List<VideoEngine.SourceEntry> entries,AndroidFiles.Tree tree,
            ArchiveEngine.Cancellation task,IntConsumer progress,boolean verify) throws Exception {
        long total=0,done=0;
        int count=0;
        for(VideoEngine.SourceEntry e:entries) if(e.source!=null) {total=Math.addExact(total,e.size);count++;}
        if(count==0) throw new IOException("没有找到存档文件。");
        MessageDigest hash=MessageDigest.getInstance("SHA-256");
        Map<String,String> files=new TreeMap<>();
        byte[] buffer=new byte[131072];
        for(VideoEngine.SourceEntry entry:entries) {
            task.check();
            String full=new String(entry.name,StandardCharsets.UTF_8);
            String name=full.substring(full.indexOf('/')+1);
            if(name.isEmpty()) continue;
            if(entry.source==null) {
                if(tree!=null) tree.directory(name.substring(0,name.length()-1));
                continue;
            }
            try(InputStream input=entry.source.open(); OutputStream output=tree==null?null:tree.file(name)) {
                long left=entry.size;
                for(int n;(n=input.read(buffer))!=-1;) {
                    task.check();
                    if(n>left) throw new IOException("来源文件已变化。");
                    if(output!=null) output.write(buffer,0,n);
                    if(verify) hash.update(buffer,0,n);
                    left-=n;done+=n;
                    progress.accept((int)(99.0*done/Math.max(total,1)));
                }
                if(left!=0) throw new IOException("存档读取不完整。");
            }
            if(verify && files.put(name,GameIntegrity.hex(hash.digest()))!=null)
                throw new IOException("存在重名存档。");
        }
        task.check();
        if(!verify) return "";
        for(Map.Entry<String,String> item:files.entrySet()) {
            hash.update(item.getKey().getBytes(StandardCharsets.UTF_8));
            hash.update((byte)0);
            hash.update(item.getValue().getBytes(StandardCharsets.US_ASCII));
        }
        return GameIntegrity.hex(hash.digest());
    }

    static String copy(Context app,Uri target,List<VideoEngine.SourceEntry> files,boolean restore,
            ArchiveEngine.Cancellation task,IntConsumer progress) throws Exception {
        return copy(app,target,files,restore,task,progress,null,null,null);
    }

    static String copy(Context app,Uri target,List<VideoEngine.SourceEntry> files,boolean restore,
            ArchiveEngine.Cancellation task,IntConsumer progress,SharedPreferences prefs,Uri from,SaveSearch.Folder match) throws Exception {
        try(AndroidFiles.Tree tree=new AndroidFiles.Tree(app.getContentResolver(),target)) {
            stream(files,tree,task,progress,false);
            String name=tree.publish((restore?"Restored-":"Backup-")+System.currentTimeMillis());
            if(!restore && prefs!=null)record(prefs,match==null?null:from,tree.publishedUri,from,match);
            return name;
        }
    }

    static synchronized void record(SharedPreferences prefs,Uri game,Uri version,Uri source,SaveSearch.Folder match) {
        Uri parent=null;
        String name="";
        if(match!=null && match.parent!=null && match.selected==null && dedicated(match.name)) {
            parent=android.provider.DocumentsContract.buildDocumentUriUsingTree(source,match.parent.id);
            name=match.name;
        }
        add(prefs,game==null?"":game.toString(),version,parent,name);
    }

    private static boolean dedicated(String name) {
        return name.matches("(?i)saves?|savedata|save_data|savegames?|存档");
    }

    private static synchronized void add(SharedPreferences prefs,String game,Uri version,Uri parent,String name) {
        String row=System.currentTimeMillis()+"\t"+game+"\t"+version+"\t"+(parent==null?"":parent)+"\t"+name;
        StringBuilder history=new StringBuilder(row);
        int count=1;
        for(String old:prefs.getString("versions","").split("\n")) {
            if(!old.isEmpty() && count++<100)history.append('\n').append(old);
        }
        prefs.edit().putString("versions",history.toString()).apply();
    }

    static List<String[]> versions(SharedPreferences prefs,Uri game) {
        List<String[]> rows=new ArrayList<>();
        for(String line:prefs.getString("versions","").split("\n")) {
            String[] fields=line.split("\t",-1);
            if(fields.length==5 && fields[0].matches("[0-9]{1,15}") && (game==null || fields[1].equals(game.toString())))
                rows.add(fields);
        }
        return rows;
    }

    static void rollback(Context app,SharedPreferences prefs,String[] row,ArchiveEngine.Cancellation task,
            IntConsumer progress) throws Exception {
        if(prefs.contains("playing") || row[3].isEmpty() || !dedicated(row[4]))
            throw new IOException("请结束游戏或恢复到新目录。");
        Uri parent=Uri.parse(row[3]),backup=Uri.parse(row[2]);
        android.content.ContentResolver resolver=app.getContentResolver();
        Uri current=null;
        Uri children=android.provider.DocumentsContract.buildChildDocumentsUriUsingTree(parent,AndroidFiles.rootId(parent));
        try(android.database.Cursor cursor=resolver.query(children,new String[]{"document_id","_display_name","mime_type"},null,null,null)){
            if(cursor!=null)while(cursor.moveToNext()) {
                if(row[4].equals(cursor.getString(1)) && android.provider.DocumentsContract.Document.MIME_TYPE_DIR.equals(cursor.getString(2))){
                    if(current!=null)throw new IOException("找到多个同名存档目录。");
                    current=android.provider.DocumentsContract.buildDocumentUriUsingTree(parent,cursor.getString(0));
                }
            }
        }
        if(current==null)throw new IOException("找不到原存档目录，请恢复到新目录。");
        List<VideoEngine.SourceEntry> files=AndroidFiles.folderSources(app,backup,Uri.EMPTY,task);
        try(AndroidFiles.Tree staged=new AndroidFiles.Tree(resolver,parent)) {
            stream(files,staged,task,progress,false);
            task.check();
            String keep="Backup-"+System.currentTimeMillis();
            Uri previous=android.provider.DocumentsContract.renameDocument(resolver,current,keep);
            if(previous==null)throw new IOException("当前目录无法重命名，请恢复到新目录。");
            try {
                String published=staged.publish(row[4]);
                if(!row[4].equals(published))throw new IOException("目录名已变化，新进度已保存在 "+published);
            } catch(Exception failure) {
                try {
                    if(android.provider.DocumentsContract.renameDocument(resolver,previous,row[4])==null)
                        throw new IOException("无法撤销重命名。");
                } catch(Exception undo) {throw new IOException("回滚未完成，原存档保留在 "+keep,undo);}
                throw failure;
            }
            add(prefs,row[1],previous,parent,row[4]);
        }
    }

    static String changed(Context app,SharedPreferences prefs,Uri game,Uri target,String scope,
            String baseline,ArchiveEngine.Cancellation task,long interval) throws Exception {
        if(baseline.isEmpty()) throw new IOException("缺少启动前的存档记录，请手动备份。");
        checkSettings(prefs,game,target,scope);
        String previous=fingerprint(app,prefs,game,target,task);
        for(int pass=0;pass<4;pass++) {
            task.check();
            Thread.sleep(interval);
            task.check();
            checkSettings(prefs,game,target,scope);
            Snapshot snapshot=new Snapshot(app,prefs,game,target,task);
            String current=snapshot.digest(null,task);
            if(!previous.equals(current)) {previous=current;continue;}
            if(current.equals(EMPTY)) return "未找到可访问的匹配存档，未备份。";
            if(!baseline.equals(EMPTY) && !baseline.startsWith(snapshot.location))
                throw new IOException("存档位置已变化，请核对后再备份。");
            if(current.equals(baseline)) return "存档没有变化，已跳过备份。";
            try(AndroidFiles.Tree tree=new AndroidFiles.Tree(app.getContentResolver(),target)) {
                String copied=snapshot.digest(tree,task);
                if(current.equals(copied) && current.equals(fingerprint(app,prefs,game,target,task))) {
                    task.check();
                    checkSettings(prefs,game,target,scope);
                    String prefix=InstalledGames.isApp(game)?"Backup-"+game.getSchemeSpecificPart()+"-":"Backup-";
                    String name=tree.publish(prefix+System.currentTimeMillis());
                    record(prefs,game,tree.publishedUri,snapshot.origin,snapshot.folder);
                    return "存档已备份到 "+name;
                }
                previous=copied;
            }
        }
        throw new IOException("存档仍在写入，请稍后手动备份。");
    }
}
