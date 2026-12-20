package cn.directunzip.mobile;

import android.content.ContentResolver;
import android.database.Cursor;
import android.net.Uri;
import android.provider.DocumentsContract;
import android.provider.DocumentsContract.Document;
import android.content.Context;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.regex.Pattern;

final class SaveSearch {
    private static final Pattern FOLDER=Pattern.compile("^(?:saves?|save[ _-]?data|save[ _-]?games?|saved[ _-]?games?|userdata|存档|存檔|セーブ(?:データ)?)$",Pattern.CASE_INSENSITIVE);
    private static final Pattern DATA=Pattern.compile("[.](?:dat|bin|json|db|ini|data|slt|xml|bak)$",Pattern.CASE_INSENSITIVE);
    private static final Pattern IGNORE=Pattern.compile("^(?:backup(?:-.*)?|backups|restored-.*|[.]save-.*|[.]git|cache|node_modules|logs?|temp|备份)$",Pattern.CASE_INSENSITIVE);
    private static final Pattern ONS_SLOT=Pattern.compile("save[0-9]+[.]dat",Pattern.CASE_INSENSITIVE);
    private static final class Format {
        final String label;
        final Pattern primary, companion, marker;
        Format(String line) {
            String[] row=line.split(";");
            label=row[0];
            primary=Pattern.compile(row[1],Pattern.CASE_INSENSITIVE);
            companion=row.length>=3 ? Pattern.compile(row[2],Pattern.CASE_INSENSITIVE) : null;
            marker=row.length==4 ? Pattern.compile(row[3],Pattern.CASE_INSENSITIVE) : null;
        }
    }

    private static List<Format> formats(Context app) throws IOException {
        List<Format> rules=new ArrayList<>();
        try (BufferedReader in=new BufferedReader(new InputStreamReader(
                app.getAssets().open("save-formats.txt"),StandardCharsets.UTF_8))) {
            String line;
            while ((line=in.readLine())!=null)
                if (!line.isEmpty() && !line.startsWith("#")) rules.add(new Format(line));
        }
        return rules;
    }

    private static void select(Folder dir,List<String> names,List<Format> rules) {
        if (dir.parent!=null && "sav".equalsIgnoreCase(dir.name)
                && "ONScripter / NScripter".equals(dir.parent.label) && dir.parent.filesOnly) {
            names.removeIf(n->ONS_SLOT.matcher(n).matches() && dir.parent.selected.add(dir.name+"/"+n));
        }
        Set<String> files=new HashSet<>();
        for (Format rule:rules) {
            if (rule.marker!=null && names.stream().noneMatch(n->rule.marker.matcher(n).matches())) continue;
            boolean active=false;
            for (String name:names) {
                if (!rule.primary.matcher(name).matches()) continue;
                files.add(name);
                active=true;
            }
            if (!active) continue;
            if (dir.label==null) dir.label=rule.label;
            if (rule.companion!=null)
                for (String name:names) if (rule.companion.matcher(name).matches()) files.add(name);
        }
        if (files.isEmpty()) return;
        if ("通用存档".equals(dir.label) && "SaveGames".equalsIgnoreCase(dir.name) &&
                dir.parent!=null && "Saved".equalsIgnoreCase(dir.parent.name)) dir.label="Unreal / SAV";
        Set<String> known=new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
        known.addAll(files);
        for (String name:names) {
            int dot=name.lastIndexOf('.');
            if (dot<1) continue;
            String stem=name.substring(0,dot);
            switch (name.substring(dot).toLowerCase(Locale.ROOT)) {
                case ".bak": if (known.contains(stem)) files.add(name); break;
                case ".skse": if (known.contains(stem+".ess")) files.add(name); break;
                case ".f4se": if (known.contains(stem+".fos")) files.add(name); break;
            }
        }
        dir.slots=files.size();
        if (dir.filesOnly) dir.selected=files;
    }

    static final class Folder {
        final String id, path, name;
        final int depth;
        final boolean filesOnly;
        Folder parent;
        String database;
        Set<String> selected;
        String label;
        boolean bgi;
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
            hit.bgi=true;
            hit.selected=new HashSet<>();
            if (paired) hit.selected.add(parent.database);
            for (String slot:saves) hit.selected.add(paired ? name+"/"+slot : slot);
            hit.slots=saves.size();
            hit.database=paired ? parent.database : null;
            return hit;
        }
        int score() {
            if (bgi) return database!=null ? 210 : 200;
            return (slots>0?100:0)+(filesOnly?0:10)+Math.min(slots,9);
        }
        String scope() {
            if (bgi)
                return "BGI · "+(database!=null?"BGI.gdb + UserData/":"")+"*.sud（"+slots+" 个）";
            return (slots>0?label+" · "+(filesOnly?selected.size():slots)+" 个":"疑似存档 · 数据文件 "+data+" 个")+
                    (filesOnly?" · 仅匹配文件":" · 整个目录");
        }
    }

    final List<Folder> results=new ArrayList<>();
    boolean partial;

    // Query metadata only. IDs are opaque and must be used under the original tree grant.
    static SaveSearch find(Context app,Uri tree,ArchiveEngine.Cancellation task) throws IOException {
        ContentResolver resolver=app.getContentResolver();
        List<Format> rules=formats(app);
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
            List<String> sud=new ArrayList<>(), names=new ArrayList<>();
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
                    else {
                        names.add(name);
                        if (!dir.filesOnly && DATA.matcher(name).find()) dir.data++;
                    }
                }
            } catch (SecurityException | IllegalArgumentException e) {
                if (dir.depth==0) throw new IOException("无法读取游戏文件夹，请重新选择并授权。",e);
                scan.partial=true;
                continue;
            }
            if (remaining<0) break;
            select(dir,names,rules);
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
