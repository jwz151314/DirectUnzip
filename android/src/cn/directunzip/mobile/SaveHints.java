package cn.directunzip.mobile;

import android.net.Uri;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.*;
import java.util.regex.Pattern;
import cn.directunzip.mobile.SaveSearch.Folder;

// Never open game files for discovery. Document IDs come only from the current tree walk.
final class SaveHints {
    private static final Pattern IGNORE=Pattern.compile("(?:^\\.|(?:^|[._-])(?:cache|crash|debug|trace|log|temp|telemetry)(?:[._0-9-]|$)|[.](?:exe|com|dll|msi|apk|bat|cmd|ps1|vbs|lnk|url|scr|sh|so|jar|js|py|rpyc?|ks|tjs|html?|log|tmp|dmp|img|md|txt|cfg|ini|xml|cfu|int|hvl|lst|sig|key|map|idx|css|csv|binlog|shader|mesh|class|dex|otf|lock|pdb|bak|old|part|zip|rar|7z|pak|arc|xp3|rpa|pck|png|jpe?g|webp|gif|bmp|mp[34]|wav|ogg|avi|mkv|g00|gan|nwa|ovk|omv|ttf|assets|uasset|rvdata2?|rxdata)$)",Pattern.CASE_INSENSITIVE);
    private static final Pattern HINT=Pattern.compile("save|slot|progress|checkpoint|record|profile|存档|存檔|セーブ|进度|進度",Pattern.CASE_INSENSITIVE);
    private static final Pattern NUMBER=Pattern.compile("[0-9]+(?=(?:[.][a-zA-Z_][^.]*|)$)");
    private static final Pattern SAVE_DATA=Pattern.compile("^(?:save|slot)[_-]?[0-9]+[.](?:rxdata|rvdata2?|txt|cfg|ini|xml)$");
    private static final Pattern ASSETS=Pattern.compile("^(?:assets?|images?|audio|bgm|mov|video|movies?|textures?|fonts?|scripts?|resources?|maps?|wwwroot|shadercache|_?redist)$",Pattern.CASE_INSENSITIVE);
    private static final class Stamp {
        final long bytes,time;
        Stamp(long bytes,long time) {this.bytes=bytes;this.time=time;}
    }
    private final Map<String,Map<String,Stamp>> folders=new HashMap<>();
    private final Map<String,Folder> sources=new HashMap<>();
    private final Set<String> engines=new TreeSet<>();
    boolean compared, missingTime;
    String engine() { return String.join("、",engines); }
    private static String family(String name) {
        return NUMBER.matcher(name.toLowerCase(Locale.ROOT)).replaceAll("#");
    }
    private static String id(String name) {
        try {
            return GameIntegrity.hex(MessageDigest.getInstance("SHA-256").digest(name.getBytes(StandardCharsets.UTF_8)));
        } catch(NoSuchAlgorithmException impossible) {throw new AssertionError(impossible);}
    }
    static String key(Uri game) {return "saveHint."+id(game.toString());}
    static String remember(Folder hit) {
        String folder=id(hit.id);
        if (!hit.inferred) return folder+"|known";
        Set<String> patterns=new HashSet<>();
        for (String name:hit.selected) {
            patterns.add(id(family(name)));
            if (patterns.size()>128) throw new IllegalArgumentException("文件种类过多，请缩小检测目录。");
        }
        return folder+"|"+String.join("|",patterns);
    }
    void observe(Folder dir,String filename,long bytes,long time) {
        String name=filename.toLowerCase(Locale.ROOT);
        if (name.equals("unityplayer.dll") || name.equals("globalgamemanagers")) engines.add("Unity");
        else if (name.equals("bgi.exe") || name.equals("bgi.hvl")) engines.add("BGI");
        else if (name.equals("siglusengine.exe") || name.equals("scene.pck")) engines.add("Siglus");
        else if (name.endsWith(".xp3")) engines.add("吉里吉里");
        else if (name.endsWith(".rpa") || name.endsWith(".rpy")) engines.add("Ren'Py");
        else if (name.equals("project.godot") || name.endsWith(".godot")) engines.add("Godot");
        else if (name.endsWith(".uproject") || name.endsWith("-win64-shipping.exe")) engines.add("Unreal");
        else if (name.equals("rpg_rt.exe") || name.equals("rpg_core.js") || name.equals("rmmz_core.js")) engines.add("RPG Maker");
        else if (name.equals("nscript.dat") || name.equals("onscripter.exe")) engines.add("NScripter");
        if (name.equals("savecheck") || (IGNORE.matcher(name).find() && !SAVE_DATA.matcher(name).matches()) || bytes>128L*1024*1024 || bytes==0) return;
        for (Folder p=dir;p!=null;p=p.parent) if (ASSETS.matcher(p.name).matches()) return;
        if (time<=0) missingTime=true;
        sources.put(dir.path,dir);
        folders.computeIfAbsent(dir.path,k->new HashMap<>()).put(filename,new Stamp(bytes,time));
    }
    private static int fresh(long time) {
        long age=System.currentTimeMillis()-time;
        return time<=0 || age<0 ? 0 : age<86400000L ? 8 : age<604800000L ? 5 : age<2592000000L ? 2 : 0;
    }
    void rank(List<Folder> results,SaveHints before,String memory,ArchiveEngine.Cancellation task)
            throws java.io.IOException {
        compared=before!=null;
        List<String> remembered=Arrays.asList(memory.split("[|]"));
        Set<String> covered=new HashSet<>(),whole=new HashSet<>(),changed=new HashSet<>();
        if (compared) {
            for (Map.Entry<String,Map<String,Stamp>> pair:folders.entrySet()) {
                task.check();
                Map<String,Stamp> old=before.folders.get(pair.getKey());
                for (Map.Entry<String,Stamp> file:pair.getValue().entrySet()) {
                    Stamp prior=old==null?null:old.get(file.getKey()), now=file.getValue();
                    if (prior==null || (now.bytes>=0 && prior.bytes>=0 && prior.bytes!=now.bytes) ||
                            (now.time>0 && prior.time>0 && prior.time!=now.time))
                        changed.add(pair.getKey()+"/"+file.getKey());
                }
            }
        }
        for (Iterator<Folder> it=results.iterator();it.hasNext();) {
            task.check();
            Folder hit=it.next();
            if (hit.selected==null) whole.add(hit.path);
            Set<String> names=hit.selected!=null ? hit.selected :
                    folders.getOrDefault(hit.path,Collections.emptyMap()).keySet();
            int edits=0, recency=0;
            for (String relative:names) {
                String path=hit.path+"/"+relative;
                covered.add(path);
                if (changed.contains(path)) edits++;
                int split=path.lastIndexOf('/');
                Map<String,Stamp> sub=folders.get(path.substring(0,split));
                Stamp f=sub==null ? null : sub.get(path.substring(split+1));
                if(f!=null) recency=Math.max(recency,fresh(f.time));
            }
            if (compared && edits==0) {it.remove();continue;}
            hit.bonus=recency;
            if (compared) hit.reason="变化 "+edits+" 个 · ";
            if (remembered.size()==2 && remembered.get(1).equals("known") && remembered.get(0).equals(id(hit.id))) {
                hit.bonus+=500;
                hit.reason="已记住 · "+hit.reason;
            }
        }
        for (Map.Entry<String,Map<String,Stamp>> pair:folders.entrySet()) {
            task.check();
            String path=pair.getKey();
            if (whole.contains(path)) continue;
            Folder dir=sources.get(path);
            boolean learned=remembered.size()>1 && remembered.get(0).equals(id(dir.id)) && !remembered.get(1).equals("known");
            Map<String,List<String>> groups=new HashMap<>();
            for (String name:pair.getValue().keySet())
                if (!covered.contains(path+"/"+name)) groups.computeIfAbsent(family(name),k->new ArrayList<>()).add(name);
            Set<String> candidates=new HashSet<>();
            int score=0;
            Set<String> confirmed=new HashSet<>();
            for (Map.Entry<String,List<String>> series:groups.entrySet()) {
                String family=series.getKey();
                List<String> files=series.getValue();
                boolean known=learned && remembered.contains(id(family));
                long min=Long.MAX_VALUE,max=0,time=0,oldest=Long.MAX_VALUE;
                for(String name:files) {
                    Stamp f=pair.getValue().get(name);
                    min=Math.min(min,f.bytes);max=Math.max(max,f.bytes);time=Math.max(time,f.time);
                    if(f.time>0) oldest=Math.min(oldest,f.time);
                }
                boolean numbered=family.contains("#") && files.size()>=2 && files.size()<=128 &&
                        min>=0 && max<=Math.max(4096,min*16);
                boolean hint=HINT.matcher(family).find() || HINT.matcher(dir.name).find();
                int recent=fresh(time);
                int weight=(hint?35:0)+(numbered?28:0)+recent+(engines.isEmpty()?0:4);
                if (!compared && !known && !(hint && (numbered || NUMBER.matcher(files.get(0)).find()) ||
                        numbered && files.size()<=32 && recent>0 && !engines.isEmpty() && oldest<time)) continue;
                for(String name:files) {
                    if (compared && !changed.contains(path+"/"+name)) continue;
                    candidates.add(name);
                    score=Math.max(score,weight);
                    if (known) confirmed.add(name);
                }
            }
            if (candidates.isEmpty()) continue;
            // Never expand a remembered selection with unrelated guesses.
            boolean reused=!confirmed.isEmpty();
            if (reused && !compared) candidates=confirmed;
            Folder hit=new Folder(dir.id,dir.path,dir.name,dir.depth);
            hit.selected=candidates;
            hit.inferred=true;
            hit.bonus=score+(compared?160:0)+(reused?500:0);
            hit.label=(reused?"已记住 · ":"")+(compared?"新增或修改":score>=60?"编号相近 · 疑似存档":"疑似存档")+
                    " "+candidates.size()+" 个 · 仅匹配文件";
            results.add(hit);
        }
    }
}
