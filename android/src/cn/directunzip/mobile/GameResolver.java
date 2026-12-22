package cn.directunzip.mobile;

import android.content.*;
import android.content.pm.*;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import java.io.*;
import java.text.Normalizer;
import java.util.*;
import java.util.zip.*;

/** Resolve only launcher activities visible to this app. Never send files to a launcher. */
final class GameResolver {
    static final int MAX_APKS=12;
    static final class Entry {
        final ComponentName component;
        final String label;
        Entry(ComponentName component,String label) { this.component=component;this.label=label; }
        String description() { return label+"\n"+component.getPackageName(); }
    }
    static List<Entry> installed(Context context) {
        Map<ComponentName,Entry> apps=new LinkedHashMap<>();
        for(ResolveInfo item:GameLibrary.launchers(context)) {
            ActivityInfo a=item.activityInfo;
            ComponentName id=new ComponentName(a.packageName,a.name);
            CharSequence label=item.loadLabel(context.getPackageManager());
            apps.put(id,new Entry(id,label==null?a.packageName:label.toString()));
        }
        List<Entry> result=new ArrayList<>(apps.values());
        result.sort((a,b)->a.label.compareToIgnoreCase(b.label));
        return result;
    }

    // SAF supplies a descriptor, not a path. Some parsers require a .apk suffix.
    // In that case present just the manifest to PackageManager, never stage a multi-GB game.
    static String packageId(Context app,Uri apk,ArchiveEngine.Cancellation task) throws IOException {
        try {
            ParcelFileDescriptor fd=app.getContentResolver().openFileDescriptor(apk,"r");
            if(fd==null) return null;
            try(ParcelFileDescriptor.AutoCloseInputStream input=new ParcelFileDescriptor.AutoCloseInputStream(fd)) {
                if(input.getChannel().size()<=0) return null;
                if(fd.getFd()>=0) {
                    try {
                        String path="/proc/self/fd/"+fd.getFd();
                        PackageInfo info=app.getPackageManager().getPackageArchiveInfo(path,0);
                        if(info!=null) return info.packageName;
                    } catch(RuntimeException unsupported) { /* The provider may allow only descriptor reads. */ }
                }
                return manifestPackage(app,input.getChannel(),task);
            }
        } catch(IOException | RuntimeException | java.security.GeneralSecurityException unavailable) {
            task.check();
            return null;
        }
    }

    private static String manifestPackage(Context app,java.nio.channels.FileChannel input,
            ArchiveEngine.Cancellation task) throws IOException,java.security.GeneralSecurityException {
        ArchiveEngine.Package archive=ArchiveEngine.inspectApk(input,task);
        ArchiveEngine.select(archive,Collections.singleton("AndroidManifest.xml"));
        if(archive.encrypted || archive.total<=0 || archive.total>2*1024*1024) return null;
        File temp=File.createTempFile("game-manifest-",".apk",app.getCacheDir());
        try {
            try(ZipOutputStream out=new ZipOutputStream(new FileOutputStream(temp))) {
                ArchiveEngine.extract(input,archive,"",new ArchiveEngine.OutputTree() {
                    public void directory(String path) throws IOException {throw new IOException("无效的安装包清单");}
                    public OutputStream file(String path) throws IOException {
                        out.putNextEntry(new ZipEntry("AndroidManifest.xml"));
                        return out;
                    }
                },percent->{},task);
            }
            PackageInfo info=app.getPackageManager().getPackageArchiveInfo(temp.getPath(),0);
            return info==null?null:info.packageName;
        } finally {
            // Host-side Android resource loaders on Windows can retain mapped files until shutdown.
            if(!temp.delete() && temp.exists()) temp.deleteOnExit();
        }
    }

    private static String clean(String value) {
        return Normalizer.normalize(value,Normalizer.Form.NFKC).toLowerCase(Locale.ROOT)
                .replaceAll("【[^】]*】|\\[[^\\]]*\\]","")
                .replaceAll("[^\\p{L}\\p{N}]","");
    }
    // A second localized title is often appended after a dash. Require a real
    // separator so "星光物语" never silently opens for the sequel "星光物语2".
    private static boolean titleBeforeSeparator(String name,String label) {
        if(label.length()<4) return false;
        String normalized=Normalizer.normalize(name,Normalizer.Form.NFKC)
                .replaceAll("【[^】]*】|\\[[^\\]]*\\]","");
        StringBuilder part=new StringBuilder();
        for(int i=0;i<normalized.length();) {
            int cp=normalized.codePointAt(i);
            i+=Character.charCount(cp);
            if(Character.isLetterOrDigit(cp)) part.appendCodePoint(Character.toLowerCase(cp));
            else if("-–—~～:|／/（(".indexOf(cp)>=0 && label.contentEquals(part)) return true;
            if(part.length()>label.length()) return false;
        }
        return false;
    }

    private static boolean specific(String s) {
        return s.length()>=2 && !s.matches("game|games|base|release|download|android|游戏|安卓|安装包|直装|[0-9]+");
    }

    final List<Entry> matches=new ArrayList<>();
    String status;
    Entry direct;

    static GameResolver resolve(Context app,GameLibrary.Game game,List<Entry> installed,
                                ArchiveEngine.Cancellation task) throws IOException {
        Set<String> ids=new HashSet<>();
        for(Uri file:game.apks.keySet()) {
            task.check();
            String id=packageId(app,file,task);
            if(id!=null) ids.add(id);
        }
        return match(game,ids,installed);
    }

    static GameResolver match(GameLibrary.Game game,Set<String> ids,List<Entry> installed) {
        GameResolver result=new GameResolver();
        if(ids.isEmpty() && game.apks.isEmpty() && game.windows) {
            result.status="仅找到 Windows 程序";
            return result;
        }
        Set<String> names=new HashSet<>();
        names.add(clean(game.name));
        for(String name:game.apks.values()) names.add(clean(name.substring(0,name.length()-4)));
        List<Entry> exact=new ArrayList<>(),possible=new ArrayList<>();
        for(Entry item:installed) {
            String pkg=item.component.getPackageName();
            if(!ids.isEmpty()) {
                if(ids.contains(pkg)) exact.add(item);
                continue;
            }
            String label=clean(item.label);
            if(pkg.equals(game.name) || (specific(label) && names.contains(label))) exact.add(item);
            else if(specific(label) && titleBeforeSeparator(game.name,label)) possible.add(item);
        }
        result.matches.addAll(exact.isEmpty()?possible:exact);
        if(result.matches.size()==1 && (!game.overflow || !ids.isEmpty())) {
            result.direct=result.matches.get(0);
            result.status="已识别 · "+result.direct.label;
        } else if(!result.matches.isEmpty()) result.status="待确认 · "+result.matches.size()+" 个匹配";
        else if(!ids.isEmpty()) result.status="未找到已安装的对应游戏";
        else if(!game.apks.isEmpty()) result.status="未能确认 APK 的启动入口";
        else result.status="未找到安卓启动入口";
        return result;
    }
}
