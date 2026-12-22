package cn.directunzip.mobile;

import android.content.Context;
import android.content.SharedPreferences;
import android.net.Uri;
import java.io.IOException;
import java.util.*;

// A single user-selected tree for shared saves. A package: game is never a document URI.
final class SharedSaves {
    static final String ROOT="sharedSaveRoot", OUTPUT="sharedSaveOutput";
    static String target(SharedPreferences prefs,Uri game) {
        return prefs.getString(InstalledGames.isApp(game)?OUTPUT:"auto:"+game,"");
    }
    static String scope(SharedPreferences prefs,Uri game) {
        return prefs.getString(InstalledGames.isApp(game)?ROOT:"scope:"+game,"");
    }

    final Map<String,SaveSearch.Folder> matches=new HashMap<>();
    final Set<String> ambiguous=new HashSet<>();
    private final Map<String,String> owners=new HashMap<>();
    private final List<String> games=new ArrayList<>();

    private void register(String name,String game) {
        if(name.isEmpty()) return;
        String key=name.toLowerCase(Locale.ROOT);
        String prior=owners.putIfAbsent(key,game);
        if(prior!=null && !prior.equals(game)) owners.put(key,"");
    }

    SharedSaves(Context app,SharedPreferences prefs,Uri root,Uri output,ArchiveEngine.Cancellation task)
            throws IOException {
        if(GameLibrary.identity(root).equals(GameLibrary.identity(output)))
            throw new IOException("请选择存档总目录之外的备份位置。");
        for(String key:prefs.getStringSet("games",Collections.emptySet())) {
            Uri game=Uri.parse(key);
            if(!InstalledGames.isApp(game)) continue;
            games.add(key);
            register(game.getSchemeSpecificPart(),key);
            String title=prefs.getString("game:"+key,"").trim();
            if(title.length()>=2 && !title.matches("(?i)saves?|savedata|files|data|games?|存档|游戏"))
                register(title,key);
        }
        SaveSearch scan=SaveSearch.find(app,root,task);
        if(scan.partial) throw new IOException("无法完整读取存档总目录，请重新授权或选择更小的目录。");
        if(Objects.equals(root.getAuthority(),output.getAuthority()) &&
                scan.directories.contains(AndroidFiles.rootId(output)))
            throw new IOException("请选择存档总目录之外的备份位置。");
        for(SaveSearch.Folder hit:scan.results) {
            task.check();
            if(hit.inferred || hit.slots==0) continue;
            Set<String> keys=new HashSet<>();
            for(String part:hit.path.split("/")) {
                String key=owners.get(part.toLowerCase(Locale.ROOT));
                if(key!=null) keys.add(key);
            }
            if(keys.size()!=1 || keys.contains("")) {ambiguous.addAll(keys);continue;}
            String key=keys.iterator().next();
            // Even inside a folder named "saves", never auto-copy unrelated files.
            if(hit.selected==null) hit.selected=hit.matched;
            if(hit.selected==null || hit.selected.isEmpty()) continue;
            if(matches.put(key,hit)!=null) ambiguous.add(key);
        }
        for(String key:ambiguous) matches.remove(key);
    }

    SaveSearch.Folder find(Uri game) throws IOException {
        if(ambiguous.contains(game.toString()))
            throw new IOException("发现多个存档候选，无法确定位置。");
        return matches.get(game.toString());
    }

    String report(SharedPreferences prefs) {
        StringBuilder result=new StringBuilder("已匹配 "+matches.size()+" / "+games.size()+" 款应用游戏");
        for(String key:games) {
            SaveSearch.Folder hit=matches.get(key);
            result.append("\n\n").append(GameLibrary.title(prefs,key)).append("\n")
                    .append(hit!=null?hit.path+" · "+hit.selected.size()+" 个文件":
                            ambiguous.contains(key)?"多个候选，跳过":"未找到唯一匹配，保存后会再查找");
        }
        return result.toString();
    }
}
