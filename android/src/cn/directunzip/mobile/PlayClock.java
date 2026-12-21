package cn.directunzip.mobile;

import android.app.usage.UsageEvents;
import android.content.SharedPreferences;

// Times use the same epoch as UsageEvents. Only the bound game's state is kept.
final class PlayClock {
    static final int[] MINUTES={1,3,5,10};
    static int minutes(SharedPreferences prefs) {
        int value=prefs.getInt("awayMinutes",3);
        for(int n:MINUTES) if(n==value) return n;
        return 3;
    }

    final String target;
    final long started,limit;
    long cursor,total,mark;
    boolean seen,front,locked,running,timedOut;
    String activity="";

    PlayClock(String target,long start,int minutes) {
        this.target=target;
        started=cursor=mark=start;
        limit=minutes*60000L;
    }

    void event(int type,String pkg,String name,long when) {
        if(when<cursor) return;
        switch(type) {
            case UsageEvents.Event.MOVE_TO_FOREGROUND:
                front=target.equals(pkg);
                activity=front && name!=null?name:"";
                break;
            case UsageEvents.Event.MOVE_TO_BACKGROUND:
            case UsageEvents.Event.ACTIVITY_STOPPED:
                if(!target.equals(pkg) || (!activity.isEmpty() && name!=null && !activity.equals(name))) return;
                front=false;
                break;
            case UsageEvents.Event.SCREEN_NON_INTERACTIVE:
            case UsageEvents.Event.KEYGUARD_SHOWN:
                locked=true;break;
            case UsageEvents.Event.KEYGUARD_HIDDEN:
                locked=false;break;
            case UsageEvents.Event.DEVICE_SHUTDOWN:
                front=false;break;
            default:return;
        }
        update(when);
    }

    void sample(long now,boolean unavailable) {
        locked=unavailable;
        update(now);
        cursor=now;
    }

    private void update(long now) {
        // A sleeping device can deliver both departure and return in a single poll.
        // Keep the first session closed even if the poll missed its deadline.
        if(seen && !running && now-mark>=limit) timedOut=true;
        boolean active=front && !locked && !timedOut;
        if(active==running) return;
        if(running) total+=Math.max(0,now-mark);
        running=active;
        seen|=active;
        mark=now;
    }
    long elapsed(long now) {return total+(running?Math.max(0,now-mark):0);}
    boolean expired(long now) {return timedOut || (seen && !running && now-mark>=limit);}
    String status(long now) {
        if(!seen) return "等待游戏进入前台";
        if(running) return "游玩中";
        long left=Math.max(0,limit-(now-mark));
        return "已暂停 · "+((left+59999)/60000)+" 分钟内自动结束";
    }
}
