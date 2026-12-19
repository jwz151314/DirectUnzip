package cn.directunzip.mobile;

import android.app.*;
import android.content.*;
import android.os.*;

// A single live activity owns the worker. The service keeps that process foreground
// while the user has an active task. Notification commands are scoped to its serial.
public final class TransferService extends Service {
    private static final String CHANNEL = "unpack";
    private static final int ID = 118;
    interface Controls {
        void toggle();
        void stopWork();
        boolean paused();
        boolean stopped();
    }
    private static Controls current;
    private static TransferService service;
    private static int serial;
    private static String label;
    private static int percent;
    private static long last;
    private static boolean previousPause;

    static boolean begin(Context context, Controls controls, String title) {
        if (current != null) return false;
        current = controls;
        serial++;
        label = title;
        percent = -1;
        last = 0;
        try {
            context.startForegroundService(new Intent(context, TransferService.class));
            return true;
        } catch (RuntimeException error) { current = null; return false; }
    }

    static void update(Controls controls, String message, int value) {
        if (controls != current) return;
        if (message != null) label = message;
        if (value >= 0) percent = value;
        long now = SystemClock.elapsedRealtime();
        if (service == null || (previousPause == controls.paused() && !controls.stopped() && now - last < 400)) return;
        previousPause = controls.paused();
        last = now;
        try { service.getSystemService(NotificationManager.class).notify(ID, service.render()); }
        catch (SecurityException denied) { /* In-app controls remain available. */ }
    }

    static void finish(Controls controls) {
        if (controls != current) return;
        current = null;
        if (service != null) {
            service.stopForeground(STOP_FOREGROUND_REMOVE);
            service.stopSelf();
            service = null;
        }
    }

    private PendingIntent action(String command) {
        Intent intent = new Intent(this,TransferService.class).setAction(command).putExtra("serial",serial);
        return PendingIntent.getService(this,serial,intent,PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
    }

    private Notification render() {
        Intent open = new Intent(this,MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        PendingIntent content = PendingIntent.getActivity(this,0,open,PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        boolean paused = current != null && current.paused();
        Notification.Builder builder = new Notification.Builder(this,CHANNEL)
                .setSmallIcon(android.R.drawable.stat_sys_download)
                .setContentTitle(paused ? "解读 · 已暂停" : "解读 · 本地任务")
                .setContentText(label).setContentIntent(content).setOnlyAlertOnce(true)
                .setVisibility(Notification.VISIBILITY_PRIVATE).setOngoing(true)
                .setProgress(100,Math.max(0,percent),percent < 0);
        if (Build.VERSION.SDK_INT >= 31) builder.setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE);
        if (current != null && !current.stopped()) {
            builder.addAction(new Notification.Action.Builder(null,paused ? "继续" : "暂停", action("toggle")).build());
            builder.addAction(new Notification.Action.Builder(null,"取消", action("cancel")).build());
        }
        return builder.build();
    }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        getSystemService(NotificationManager.class).createNotificationChannel(
                new NotificationChannel(CHANNEL,"解压任务进度",NotificationManager.IMPORTANCE_LOW));
        service = this;
        try { startForeground(ID,render()); }
        catch (RuntimeException failure) { service = null; stopSelf(); return START_NOT_STICKY; }
        if (current == null) { stopForeground(STOP_FOREGROUND_REMOVE); stopSelf(); service = null; }
        else if (intent != null && intent.getIntExtra("serial",-1) == serial) {
            if ("toggle".equals(intent.getAction())) current.toggle();
            else if ("cancel".equals(intent.getAction())) current.stopWork();
        }
        return START_NOT_STICKY;
    }
    @Override public void onTimeout(int startId, int type) {
        if (current != null) current.stopWork();
        stopForeground(STOP_FOREGROUND_REMOVE);
        stopSelf();
    }
    @Override public void onDestroy() { if (service == this) service = null; super.onDestroy(); }
    @Override public IBinder onBind(Intent intent) { return null; }
}
