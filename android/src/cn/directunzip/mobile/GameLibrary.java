package cn.directunzip.mobile;

import android.content.*;
import android.content.pm.*;
import android.database.Cursor;
import android.net.Uri;
import android.provider.DocumentsContract;
import android.provider.DocumentsContract.Document;
import java.io.IOException;
import java.util.*;
import java.util.regex.Pattern;

final class GameLibrary {
    static final class Game {
        final Uri uri;
        final String name,path;
        final int depth;
        Uri cover;
        final Map<Uri,String> apks=new LinkedHashMap<>();
        boolean windows,overflow;
        void addApk(Uri file,String name) {
            if(apks.size()<GameResolver.MAX_APKS) apks.put(file,name);
            else overflow=true;
        }
        Game(Uri uri,String name,String path,int depth) {
            this.uri=uri;this.name=name;this.path=path;this.depth=depth;
        }
    }
    static final class Inventory {
        final List<Game> games=new ArrayList<>();
        boolean partial;
        Game root;
        Game single() {
            if(root.apks.isEmpty()) {
                for(Game dir:games) {
                    if(dir==root) continue;
                    dir.apks.forEach(root::addApk);
                    root.overflow|=dir.overflow;
                    root.windows|=dir.windows;
                    if(root.cover==null && games.size()==1) root.cover=dir.cover;
                }
            }
            root.overflow|=partial;
            return root;
        }
    }
    private static final Pattern MARKER=Pattern.compile(
            "(?:.+[.](?:apk|xp3|rpa|godot|uproject)|nscript.dat|scene.pck|unityplayer.dll|rpg_rt.ldb|(?!(?:bandizip|winrar|unrar|rar[.]|7z(?:g|fm)?[.]|unitycrashhandler|setup|unins|install|config|patch|update|crash|vc_redist|dxsetup|redist|安装|卸载|补丁))(?!.+(?:patch[0-9_.-]|_crack[.])).+[.]exe)");
    private static final Pattern ART=Pattern.compile("(?:cover|folder|poster|title|icon)[.](?:jpg|png|jpeg|webp)");
    private static final String[] COLUMNS={Document.COLUMN_DOCUMENT_ID,Document.COLUMN_DISPLAY_NAME,Document.COLUMN_MIME_TYPE};
    static boolean mayContainGame(ArchiveEngine.Package archive) {
        for(ArchiveEngine.Entry entry:archive.items) {
            if(entry.directory || entry.name==null)continue;
            int cut=Math.max(entry.name.lastIndexOf('/'),entry.name.lastIndexOf('\\'));
            if(MARKER.matcher(entry.name.substring(cut+1).toLowerCase(Locale.ROOT)).matches())return true;
        }
        return false;
    }

    static Inventory scan(Context app,Uri tree,boolean batch,ArchiveEngine.Cancellation task) throws IOException {
        ContentResolver resolver=app.getContentResolver();
        String title=AndroidFiles.name(resolver,AndroidFiles.root(tree),"游戏");
        Inventory found=new Inventory();
        Deque<Game> queue=new ArrayDeque<>();
        Set<String> visited=new HashSet<>();
        visited.add(AndroidFiles.rootId(tree));
        found.root=new Game(tree,title,title,0);
        queue.add(found.root);
        int remaining=25000;
        while(!queue.isEmpty() && remaining>=0) {
            task.check();
            Game dir=queue.remove();
            boolean marker=false;
            Uri children=DocumentsContract.buildChildDocumentsUriUsingTree(tree,AndroidFiles.rootId(dir.uri));
            try(Cursor rows=resolver.query(children,COLUMNS,null,null,null)) {
                if(rows==null) {found.partial=true;continue;}
                while(rows.moveToNext()) {
                    task.check();
                    if (--remaining<0) {found.partial=true;break;}
                    String id=rows.getString(0),name=rows.getString(1);
                    if(id==null || name==null || name.isEmpty() || name.contains("/") || name.contains("\\")) continue;
                    String lower=name.toLowerCase(Locale.ROOT);
                    if(Document.MIME_TYPE_DIR.equals(rows.getString(2))) {
                        if(lower.startsWith(".") || lower.startsWith("backup-") ||
                                lower.startsWith("restored-") || lower.contains("补丁") || lower.endsWith("备份") ||
                                lower.matches("cache|saves?|savedata|userdata|plugins|_?redist|_commonredist|.*_data|patch(?:es)?|backups?|winrar|bandizip|7-zip")) continue;
                        if(dir.depth>=7 || visited.size()>=512) {found.partial=true;continue;}
                        if(visited.add(id)) queue.add(new Game(DocumentsContract.buildDocumentUriUsingTree(tree,id),
                                name,dir.path+"/"+name,dir.depth+1));
                    } else {
                        if(MARKER.matcher(lower).matches()) {
                            marker=true;
                            if(lower.endsWith(".apk")) dir.addApk(DocumentsContract.buildDocumentUriUsingTree(tree,id),name);
                            if(lower.endsWith(".exe")) dir.windows=true;
                        }
                        if(ART.matcher(lower).matches() && (dir.cover==null || lower.startsWith("cover.")))
                            dir.cover=DocumentsContract.buildDocumentUriUsingTree(tree,id);
                    }
                }
            } catch (SecurityException | IllegalArgumentException e) {
                if(dir.depth==0) throw new IOException("无法读取游戏目录，请重新授权。",e);
                found.partial=true;
            }
            if(marker) found.games.add(dir);
            // A single game's root APK takes precedence over utilities in subdirectories.
            if(!batch && dir==found.root && !dir.apks.isEmpty()) break;
        }
        found.games.sort((a,b)->a.path.compareToIgnoreCase(b.path));
        return found;
    }
    static String title(SharedPreferences prefs,String key) {
        return prefs.getString("alias:"+key,prefs.getString("game:"+key,"游戏"));
    }
    static String identity(Uri uri) {
        return InstalledGames.isApp(uri)?uri.toString():uri.getAuthority()+"\n"+AndroidFiles.rootId(uri);
    }
    static List<ResolveInfo> launchers(Context context) {
        PackageManager pm=context.getPackageManager();
        List<ResolveInfo> apps=new ArrayList<>(pm.queryIntentActivities(
                new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER),0));
        apps.removeIf(item->item.activityInfo==null || !item.activityInfo.exported ||
                context.getPackageName().equals(item.activityInfo.packageName));
        return apps;
    }
    static Intent launch(ComponentName component) {
        return Intent.makeMainActivity(component).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK |
                Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED);
    }
    static String duration(long ms) {
        long seconds=ms/1000;
        return seconds/3600+" 小时 "+seconds/60%60+" 分 "+seconds%60+" 秒";
    }
    static long finish(SharedPreferences prefs,Uri game,long now,boolean keep) {
        if(prefs.contains("playToken") || !game.toString().equals(prefs.getString("playing",""))) return 0;
        long elapsed=Math.max(0,now-prefs.getLong("started",now));
        SharedPreferences.Editor edit=prefs.edit().remove("playing").remove("started")
                .remove("manualBase").remove("manualScope").remove("manualOutput");
        if(keep) edit.putLong("played:"+game,prefs.getLong("played:"+game,0)+elapsed);
        edit.apply();
        return elapsed;
    }
    static String scope(SaveSearch.Folder hit) {
        return hit.inferred?"inferred":hit.selected==null?"folder":"group";
    }
    static SaveSearch.Folder remembered(SaveSearch scan,String memory) throws IOException {
        if(scan.partial || memory.isEmpty()) throw new IOException("请先完整识别存档并点「记住位置」。");
        SaveSearch.Folder match=null;
        Set<String> wanted=new HashSet<>(Arrays.asList(memory.split("[|]")));
        for(SaveSearch.Folder hit:scan.results) {
            if(hit.bonus<500 || !wanted.equals(new HashSet<>(Arrays.asList(SaveHints.remember(hit).split("[|]"))))) continue;
            if(match!=null) throw new IOException("找到了多个匹配的存档位置，请手动备份。");
            match=hit;
        }
        if(match==null) throw new IOException("未能匹配已记住的存档，请重新确认位置。");
        return match;
    }
}
