package cn.directunzip.mobile;

import android.content.*;
import android.content.pm.*;
import android.net.Uri;
import java.util.*;

/** A package: key identifies a launcher, never a document tree or a grant. */
final class InstalledGames {
    static String key(String pkg) { return Uri.fromParts("package",pkg,null).toString(); }
    static boolean isApp(Uri id) { return "package".equals(id.getScheme()); }

    @SuppressWarnings("deprecation")
    static boolean recognized(ActivityInfo activity) {
        ApplicationInfo info=activity.applicationInfo;
        if(info.category==ApplicationInfo.CATEGORY_GAME || (info.flags & ApplicationInfo.FLAG_IS_GAME)!=0)
            return true;
        if(info.category!=ApplicationInfo.CATEGORY_UNDEFINED || (info.flags & ApplicationInfo.FLAG_SYSTEM)!=0)
            return false;
        // Some sideloaded visual novels have no category. Avoid guessing from display names.
        String pkg=activity.packageName.toLowerCase(Locale.ROOT);
        return pkg.startsWith("com.siglus.") || pkg.startsWith("org.renpy.") ||
                activity.name.equals("org.renpy.android.PythonActivity") ||
                activity.name.equals("org.cocos2dx.cpp.AppActivity") ||
                activity.name.equals("org.godotengine.godot.GodotApp") ||
                activity.name.equals("com.unity3d.player.UnityPlayerActivity") ||
                activity.name.equals("com.unity3d.player.UnityPlayerGameActivity") ||
                activity.name.equals("com.epicgames.unreal.GameActivity") ||
                activity.name.equals("com.epicgames.ue4.GameActivity");
    }

    final Map<String,GameResolver.Entry> launchers=new LinkedHashMap<>();
    final Set<String> games=new HashSet<>();

    static InstalledGames scan(Context context) {
        InstalledGames result=new InstalledGames();
        PackageManager pm=context.getPackageManager();
        for(ResolveInfo item:GameLibrary.launchers(context)) {
            ActivityInfo activity=item.activityInfo;
            ApplicationInfo app=activity.applicationInfo;
            if(app==null || !app.enabled || !activity.enabled || (app.flags & ApplicationInfo.FLAG_SUSPENDED)!=0 ||
                    (activity.permission!=null && context.checkSelfPermission(activity.permission)!=PackageManager.PERMISSION_GRANTED))
                continue;
            String pkg=activity.packageName;
            if(recognized(activity)) result.games.add(pkg);
            ComponentName id=new ComponentName(pkg,activity.name);
            if(result.launchers.containsKey(pkg)) {
                Intent main=pm.getLaunchIntentForPackage(pkg);
                if(main==null || !id.equals(main.getComponent())) continue;
            }
            CharSequence label=item.loadLabel(pm);
            result.launchers.put(pkg,new GameResolver.Entry(id,label==null?pkg:label.toString()));
        }
        return result;
    }

    static Set<String> linked(SharedPreferences prefs,Set<String> library) {
        Set<String> packages=new HashSet<>();
        for(String item:library) {
            Uri uri=Uri.parse(item);
            if(isApp(uri)) packages.add(uri.getSchemeSpecificPart());
            else {
                ComponentName component=ComponentName.unflattenFromString(prefs.getString("app:"+item,""));
                if(component!=null) packages.add(component.getPackageName());
            }
        }
        return packages;
    }

    // Apply on the UI thread against the latest library. An absent launcher need not mean
    // uninstallation (e.g. a disabled app), so keep its cover, alias and play time.
    int merge(SharedPreferences prefs,Set<String> library,Set<String> selection) {
        SharedPreferences.Editor edit=prefs.edit();
        Set<String> present=linked(prefs,library);
        int added=0;
        boolean manual=selection!=null;
        for(String pkg:manual?selection:games) {
            if(present.contains(pkg) || !launchers.containsKey(pkg)) continue;
            if(!manual && prefs.getBoolean("skipGame:"+pkg,false)) continue;
            library.add(key(pkg));
            edit.remove("skipGame:"+pkg);
            added++;
        }
        for(String item:library) {
            Uri uri=Uri.parse(item);
            if(!isApp(uri) || item.equals(prefs.getString("playing",""))) continue;
            String pkg=uri.getSchemeSpecificPart();
            GameResolver.Entry entry=launchers.get(pkg);
            if(entry==null) {
                edit.remove("app:"+item).putString("entry:"+item,"未找到启动入口 · 安装后重新扫描");
            } else {
                edit.putString("app:"+item,entry.component.flattenToString())
                        .putString("game:"+item,entry.label)
                        .putString("entry:"+item,"已安装 · "+pkg);
            }
        }
        edit.putStringSet("games",library).apply();
        return added;
    }

    // Adding a matching folder upgrades a package-only card to a folder-backed card.
    static void attach(SharedPreferences prefs,SharedPreferences.Editor edit,Set<String> library,
                       String folder,ComponentName component) {
        String old=key(component.getPackageName());
        if(old.equals(prefs.getString("playing","")) || !library.remove(old)) return;
        for(String field:new String[]{"alias:","art:"}) {
            if(prefs.contains(field+old) && !prefs.contains(field+folder))
                edit.putString(field+folder,prefs.getString(field+old,""));
            edit.remove(field+old);
        }
        edit.putLong("played:"+folder,prefs.getLong("played:"+folder,0)+prefs.getLong("played:"+old,0))
                .remove("played:"+old).remove("game:"+old).remove("entry:"+old).remove("app:"+old);
    }
}
