package cn.directunzip.mobile;

import android.app.*;
import android.app.usage.*;
import android.content.*;
import android.net.Uri;
import android.os.*;
import java.io.IOException;
import java.util.UUID;
import java.util.concurrent.*;

// Started while the library is visible. No receiver, boot job or device-wide game watch.
public final class PlayService extends Service {
    static final String CHANNEL="play-session";
    static final int ID=123;
    private final ScheduledExecutorService worker=Executors.newSingleThreadScheduledExecutor();
    private SharedPreferences prefs;
    private volatile boolean stopped;
    private String token,game,title;
    private PlayClock clock;
    private String last="";
    private long savedAt;

    static boolean allowed(Context context) {
        AppOpsManager ops=context.getSystemService(AppOpsManager.class);
        try {
            return ops.checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS,android.os.Process.myUid(),
                    context.getPackageName())==AppOpsManager.MODE_ALLOWED;
        } catch(RuntimeException unavailable) {return false;}
    }

    static boolean notifications(Context context) {
        NotificationManager nm=context.getSystemService(NotificationManager.class);
        NotificationChannel channel=nm.getNotificationChannel(CHANNEL);
        return nm.areNotificationsEnabled() && (channel==null || channel.getImportance()!=NotificationManager.IMPORTANCE_NONE)
                && (Build.VERSION.SDK_INT<33 || context.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS)
                    ==android.content.pm.PackageManager.PERMISSION_GRANTED);
    }

    static void begin(Context app,SharedPreferences prefs,Uri game,ComponentName component,String baseline) {
        if(prefs.contains("playing")) throw new IllegalStateException("已有计时中的游戏。");
        String id=UUID.randomUUID().toString();
        prefs.edit().putString("playing",game.toString()).putLong("started",System.currentTimeMillis())
                .putString("playToken",id).putString("playPackage",component.getPackageName())
                .putString("playBase",baseline).putString("playTarget",InstalledGames.isApp(game) && baseline.isEmpty()?"":SharedSaves.target(prefs,game))
                .putString("playScope",SharedSaves.scope(prefs,game)).remove("playResult")
                .putLong("playElapsed",0).apply();
        try {
            app.startForegroundService(new Intent(app,PlayService.class).putExtra("session",id));
            app.startActivity(GameLibrary.launch(component));
        } catch(RuntimeException error) {
            settle(prefs,id,0,false,"启动失败，请检查应用或切换手动模式。");
            throw error;
        }
    }

    static synchronized boolean settle(SharedPreferences prefs,String id,long elapsed,boolean keep,String message) {
        if(id==null || !id.equals(prefs.getString("playToken",null))) return false;
        String key="played:"+prefs.getString("playing","");
        SharedPreferences.Editor edit=prefs.edit().remove("playing").remove("started").remove("playToken")
                .remove("playElapsed").remove("playPackage").remove("playBase").remove("playTarget")
                .remove("playScope").putString("playResult",message);
        if(keep) edit.putLong(key,prefs.getLong(key,0)+elapsed);
        edit.apply();
        return true;
    }

    static void command(Context app,String id,boolean discard) {
        app.startService(new Intent(app,PlayService.class).setAction(discard?"discard":"end").putExtra("session",id));
    }

    @Override public void onCreate() {
        super.onCreate();
        prefs=getSharedPreferences("direct-unzip",MODE_PRIVATE);
        getSystemService(NotificationManager.class).createNotificationChannel(
                new NotificationChannel(CHANNEL,"游戏计时与备份",NotificationManager.IMPORTANCE_LOW));
    }

    private Notification render(String text,long ms,boolean ticking,boolean controls) {
        Intent open=new Intent(this,MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP|Intent.FLAG_ACTIVITY_CLEAR_TOP);
        Notification.Builder b=new Notification.Builder(this,CHANNEL).setSmallIcon(android.R.drawable.ic_media_play)
                .setContentTitle(title).setContentText(text).setOnlyAlertOnce(true).setOngoing(controls)
                .setVisibility(Notification.VISIBILITY_PRIVATE).setShowWhen(ticking)
                .setContentIntent(PendingIntent.getActivity(this,ID,open,PendingIntent.FLAG_IMMUTABLE));
        if(Build.VERSION.SDK_INT>=31) b.setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE);
        if(ticking) b.setWhen(System.currentTimeMillis()-ms).setUsesChronometer(true);
        if(controls) {
            Intent end=new Intent(this,PlayService.class).setAction("end").putExtra("session",token)
                    .setData(Uri.fromParts("session",token,null));
            b.addAction(new Notification.Action.Builder(null,"结束游玩",
                    PendingIntent.getService(this,ID,end,PendingIntent.FLAG_IMMUTABLE)).build());
        }
        return b.build();
    }

    @Override public int onStartCommand(Intent intent,int flags,int startId) {
        String id=prefs.getString("playToken",null);
        if(id==null || (intent!=null && !id.equals(intent.getStringExtra("session")))) {
            if(token==null) stopSelf(startId);
            return START_NOT_STICKY;
        }
        boolean initial=token==null;
        if(initial) {
            token=id;
            game=prefs.getString("playing","");
            title="解读 · "+GameLibrary.title(prefs,game);
            clock=new PlayClock(prefs.getString("playPackage",""),prefs.getLong("started",0),PlayClock.minutes(prefs));
            try {startForeground(ID,render("正在读取游戏状态…",0,false,true));}
            catch(RuntimeException failure) {
                settle(prefs,token,prefs.getLong("playElapsed",0),true,"无法保持后台计时，请切换手动模式。");
                stopSelf(startId);
                return START_NOT_STICKY;
            }
        }
        String action=intent==null?null:intent.getAction();
        if(initial || action!=null) worker.execute(()->tick(action));
        return START_STICKY;
    }

    private boolean active() {return !stopped && token.equals(prefs.getString("playToken",null));}

    // queryEvents uses an exclusive end time. A restart replays just this session.
    private void read(long now) throws IOException {
        if(!allowed(this)) throw new IOException("使用情况访问权限已关闭");
        if(now<clock.cursor) throw new IOException("系统时间已变更");
        boolean locked=!getSystemService(PowerManager.class).isInteractive() ||
                getSystemService(KeyguardManager.class).isKeyguardLocked();
        if(now>clock.cursor) {
            UsageEvents events=getSystemService(UsageStatsManager.class).queryEvents(clock.cursor,now);
            if(events==null && !locked) throw new IOException("无法读取游戏状态");
            UsageEvents.Event event=new UsageEvents.Event();
            while(events!=null && events.hasNextEvent()) {
                events.getNextEvent(event);
                clock.event(event.getEventType(),event.getPackageName(),event.getClassName(),event.getTimeStamp());
            }
        }
        clock.sample(now,locked);
    }

    private void tick(String action) {
        if(!active()) {stopSelf();return;}
        long now=System.currentTimeMillis();
        if("discard".equals(action)) {complete(0,false,"已放弃本次游玩记录。");return;}
        try {
            read(now);
            long ms=clock.elapsed(now);
            if(clock.expired(now) && clock.front && !clock.locked) {
                complete(ms,true,"上局已超时，已记录 "+GameLibrary.duration(ms)+"。游戏已回到前台，请手动检查存档。");
                return;
            }
            if("end".equals(action) || clock.expired(now)) {
                finish(Math.max(ms,prefs.getLong("playElapsed",0)));
                return;
            }
            if(!clock.seen && now-clock.started>=90000) {
                complete(prefs.getLong("playElapsed",0),true,"未检测到游戏进入前台，请检查关联应用或改用手动模式。");
                return;
            }
            String text=clock.status(now)+(clock.running?"":" · "+GameLibrary.duration(ms));
            if(!text.equals(last) || now-savedAt>=15000) {
                prefs.edit().putLong("playElapsed",ms).apply();
                savedAt=now;
            }
            if(!text.equals(last)) {
                getSystemService(NotificationManager.class).notify(ID,render(text,ms,clock.running,true));
                last=text;
            }
            worker.schedule(()->tick(null),clock.locked?5:2,TimeUnit.SECONDS);
        } catch(Exception error) {
            if(active()) complete(prefs.getLong("playElapsed",0),true,"计时中断，已保留已记录时长，请手动检查存档。");
        }
    }

    private void finish(long elapsed) {
        String message="本次游玩 "+GameLibrary.duration(elapsed);
        String target=prefs.getString("playTarget","");
        if(!target.isEmpty() && elapsed>0) {
            try {
                getSystemService(NotificationManager.class).notify(ID,render("检查存档变化，等待写入稳定…",0,false,false));
                boolean timedOut=clock.expired(System.currentTimeMillis());
                message+=" · "+SaveBackup.changed(this,prefs,Uri.parse(game),Uri.parse(target),
                        prefs.getString("playScope",""),prefs.getString("playBase",""),()->{
                            if(!active() || Thread.currentThread().isInterrupted()) throw new IOException("任务已停止。");
                            long now=System.currentTimeMillis();
                            if(timedOut && now-clock.cursor>=1000) {
                                read(now);
                                if(clock.front && !clock.locked) throw new IOException("游戏已返回前台。");
                            }
                        },2500);
            } catch(Exception error) {
                message+=" · 备份未完成，请手动检查。"+(error instanceof IOException?error.getMessage():"");
            }
        }
        complete(elapsed,true,message);
    }

    private void complete(long elapsed,boolean keep,String message) {
        if(!active()) return;
        stopped=true;
        if(settle(prefs,token,elapsed,keep,message)) {
            stopForeground(STOP_FOREGROUND_REMOVE);
            try {getSystemService(NotificationManager.class).notify(ID+1,render(message,0,false,false));}
            catch(RuntimeException ignored) { }
        }
        stopSelf();
    }

    @Override public void onDestroy() {
        stopped=true;
        worker.shutdownNow();
        super.onDestroy();
    }
    @Override public IBinder onBind(Intent intent) {return null;}
}
