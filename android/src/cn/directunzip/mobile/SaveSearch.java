package cn.directunzip.mobile;

import android.content.ContentResolver;
import android.database.Cursor;
import android.net.Uri;
import android.provider.DocumentsContract;
import android.provider.DocumentsContract.Document;
import java.io.IOException;
import java.util.*;
import java.util.regex.Pattern;

final class SaveSearch {
    private static final Pattern FOLDER=Pattern.compile("^(?:saves?|save[ _-]?data|save[ _-]?games?|saved[ _-]?games?|userdata|存档|存檔|セーブ(?:データ)?)$",Pattern.CASE_INSENSITIVE);
    private static final Pattern SLOT=Pattern.compile("^(?:.+[.](?:sav|save|rpgsave|rmmzsave|ksd|lsd|ess|sl2)|save[0-9]+[.](?:rxdata|rvdata2?)|(?:save|slot|autosave|quicksave)[ _-]?[0-9]*[.](?:dat|bin|json)|persistent)$",Pattern.CASE_INSENSITIVE);
    private static final Pattern DATA=Pattern.compile("[.](?:dat|bin|json|db|ini|data|slt|xml|bak)$",Pattern.CASE_INSENSITIVE);
    private static final Pattern IGNORE=Pattern.compile("^(?:backup(?:-.*)?|backups|restored-.*|[.]save-.*|[.]git|cache|node_modules|logs?|temp|备份)$",Pattern.CASE_INSENSITIVE);
    static boolean isSlot(String name) { return SLOT.matcher(name).matches(); }

    static final class Folder {
        final String id, path, name;
        final int depth;
        final boolean filesOnly;
        Folder parent;
        String database;
        Set<String> bgiFiles;
        int slots, data;

        Folder(String id,String path,String name,int depth) {
            this.id=id;
            this.path=path;
            this.name=name;
            this.depth=depth;
            filesOnly=!FOLDER.matcher(name).matches();
        }
        Folder bgiMatch(List<String> saves) {
            boolean paired=parent!=null && parent.database!=null;
            Folder source=paired ? parent : this;
            Folder hit=new Folder(source.id,source.path,source.name,source.depth);
            hit.bgiFiles=new HashSet<>();
            if (paired) hit.bgiFiles.add(parent.database);
            for (String slot:saves) hit.bgiFiles.add(paired ? name+"/"+slot : slot);
            hit.slots=saves.size();
            hit.database=paired ? parent.database : null;
            return hit;
        }
        int score() {
            if (bgiFiles!=null) return database!=null ? 210 : 200;
            return (slots>0?100:0)+(filesOnly?0:10)+Math.min(slots,9);
        }
        String scope() {
            if (bgiFiles!=null)
                return "BGI · "+(database!=null?"BGI.gdb + UserData/":"")+"*.sud（"+slots+" 个）";
            return (slots>0?"存档特征 "+slots+" 个":"疑似存档 · 数据文件 "+data+" 个")+
                    (filesOnly?" · 仅匹配文件":" · 整个目录");
        }
    }

    final List<Folder> results=new ArrayList<>();
    boolean partial;

    // Query metadata only. IDs are opaque and must be used under the original tree grant.
    static SaveSearch find(ContentResolver resolver,Uri tree,ArchiveEngine.Cancellation task) throws IOException {
        SaveSearch scan=new SaveSearch();
        String root=DocumentsContract.getTreeDocumentId(tree);
        String title=AndroidFiles.name(resolver,AndroidFiles.root(tree),"游戏");
        Deque<Folder> queue=new ArrayDeque<>();
        queue.add(new Folder(root,title,title,0));
        Set<String> visited=new HashSet<>();
        visited.add(root);
        String[] columns={Document.COLUMN_DOCUMENT_ID,Document.COLUMN_DISPLAY_NAME,Document.COLUMN_MIME_TYPE};
        int remaining=25000;
        while (!queue.isEmpty()) {
            task.check();
            Folder dir=queue.remove();
            boolean userData="UserData".equalsIgnoreCase(dir.name);
            List<String> sud=new ArrayList<>();
            Uri children=DocumentsContract.buildChildDocumentsUriUsingTree(tree,dir.id);
            try (Cursor rows=resolver.query(children,columns,null,null,null)) {
                if (rows==null) {scan.partial=true;continue;}
                while (rows.moveToNext()) {
                    task.check();
                    if (--remaining<0) {scan.partial=true;break;}
                    String id=rows.getString(0),name=rows.getString(1);
                    if (id==null || name==null || name.isEmpty() || name.contains("/") || name.contains("\\")) {
                        scan.partial=true;continue;
                    }
                    if (Document.MIME_TYPE_DIR.equals(rows.getString(2))) {
                        if (IGNORE.matcher(name).matches()) continue;
                        if (dir.depth>=5 || visited.size()>=512) {scan.partial=true;continue;}
                        if (visited.add(id)) {
                            Folder child=new Folder(id,dir.path+"/"+name,name,dir.depth+1);
                            child.parent=dir;
                            queue.add(child);
                        }
                    } else if ("BGI.gdb".equalsIgnoreCase(name)) dir.database=name;
                    else if (userData && name.length()>4 && name.toLowerCase(Locale.ROOT).endsWith(".sud")) sud.add(name);
                    else if (isSlot(name)) dir.slots++;
                    else if (!dir.filesOnly && DATA.matcher(name).find()) dir.data++;
                }
            } catch (SecurityException | IllegalArgumentException e) {
                if (dir.depth==0) throw new IOException("无法读取游戏文件夹，请重新选择并授权。",e);
                scan.partial=true;
                continue;
            }
            if (remaining<0) break;
            if (!sud.isEmpty()) {
                scan.results.add(dir.bgiMatch(sud));
                if (dir.slots==0) continue;
            }
            if (dir.slots+dir.data>0) scan.results.add(dir);
        }
        scan.results.sort((a,b)->a.score()!=b.score()?Integer.compare(b.score(),a.score()):
                a.path.compareToIgnoreCase(b.path));
        return scan;
    }
}
