package cn.directunzip.mobile;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.*;
import android.util.LruCache;
import android.view.View;
import android.widget.ImageView;
import java.io.*;
import java.net.URL;
import java.security.MessageDigest;
import java.time.LocalDate;
import java.util.*;
import java.util.concurrent.*;
import javax.net.ssl.HttpsURLConnection;

// No file names, package names, component identifiers or user-supplied URLs enter the downloader.
final class SceneGallery {
    private final Context app;
    private final SharedPreferences settings;
    private final ExecutorService disk=Executors.newSingleThreadExecutor();
    private final ExecutorService network=Executors.newSingleThreadExecutor();
    private final List<String> catalog=new ArrayList<>();
    private final WeakHashMap<View,Integer> visible=new WeakHashMap<>();
    private final LruCache<Integer,Bitmap> artwork=new LruCache<>(8);
    private volatile int generation;
    private volatile HttpsURLConnection connection;
    private long date=LocalDate.now().toEpochDay();

    SceneGallery(Context context,SharedPreferences settings) {
        this.app=context.getApplicationContext();
        this.settings=settings;
        try(BufferedReader in=new BufferedReader(new InputStreamReader(app.getAssets().open("scenes.txt"),"UTF-8"))) {
            String line;
            while((line=in.readLine())!=null)catalog.add(line);
        } catch(IOException ignored) {catalog.clear();}
    }
    static int index(String source,int slot,long day) {
        if("art".equals(source))return (int)((day+slot)%10);
        if("photo".equals(source))return 10+(int)((day+slot)%14);
        return -1;
    }
    void refresh(boolean force) {
        long day=LocalDate.now().toEpochDay();
        if(!force && date==day)return;
        date=day;
        cancel();
        for(View v:new ArrayList<>(visible.keySet())) {
            Integer slot=visible.get(v);
            if(slot!=null && v.isAttachedToWindow())bind(v,slot);
        }
    }
    private void cancel() {
        generation++;
        HttpsURLConnection pending=connection;
        if(pending!=null)new Thread(pending::disconnect).start();
    }
    void close() {
        cancel();
        disk.shutdownNow();
        network.shutdownNow();
        visible.clear();
    }
    private void display(View target,int slot,int version,Bitmap image) {
        if(image==null)return;
        target.post(()->{
            if(version!=generation || !Integer.valueOf(slot).equals(visible.get(target)))return;
            if(target instanceof NightHeader)((NightHeader)target).picture(image);
            else ((ImageView)target).setImageBitmap(image);
        });
    }
    void unbind(View target) {visible.remove(target);}
    void bind(View target,int slot) {
        visible.put(target,slot);
        int version=generation;
        int remote=index(settings.getString("dailyScene",""),slot,date);
        long today=date;
        disk.execute(()->{
            if(version!=generation)return;
            Bitmap local=artwork.get(slot);
            if(local==null) {
                try(InputStream input=app.getAssets().open("scene"+slot+".jpg")){
                    BitmapFactory.Options opts=new BitmapFactory.Options();
                    opts.inSampleSize=slot==0 || slot==6?2:slot==1?1:4;
                    local=BitmapFactory.decodeStream(input,null,opts);
                    if(local!=null)artwork.put(slot,local);
                }catch(IOException ignored){}
            }
            display(target,slot,version,local);
            if(remote<0 || version!=generation || catalog.size()!=24)return;
            try {
                network.execute(()->{
                    if(version!=generation)return;
                    try {display(target,slot,version,download(remote,today,version));}
                    catch(Exception ignored) { /* The embedded scene remains visible. */ }
                });
            } catch(RejectedExecutionException closed) { /* Activity closed during decode. */ }
        });
    }
    private Bitmap download(int index,long day,int version) throws Exception {
        String[] entry=catalog.get(index).split(" ");
        URL url=new URL(entry[0]);
        String allowed=index<10?"gakaisozai.up.seesaa.net":"thumb.wikimedia.org";
        if(!url.getProtocol().equals("https") || !allowed.equals(url.getHost()) || url.getPort()!=-1 || url.getUserInfo()!=null)return null;
        File file=new File(app.getCacheDir(),"scene-"+index+".jpg");
        if(file.isFile() && java.time.Instant.ofEpochMilli(file.lastModified()).atZone(java.time.ZoneId.systemDefault()).toLocalDate().toEpochDay()==day) {
            Bitmap cached=decode(file);
            if(cached!=null)return cached;
        }
        HttpsURLConnection client=(HttpsURLConnection)url.openConnection();
        connection=client;
        File temp=File.createTempFile("scene-",".tmp",app.getCacheDir());
        try {
            client.setInstanceFollowRedirects(false);
            client.setConnectTimeout(12000);
            client.setReadTimeout(12000);
            client.setRequestProperty("User-Agent","Jiedu/2.0 (optional scene backgrounds)");
            int max=5*1024*1024;
            if(generation!=version || client.getResponseCode()!=200 || client.getContentLengthLong()>max ||
                !String.valueOf(client.getContentType()).startsWith("image/jpeg"))return null;
            MessageDigest digest=MessageDigest.getInstance("SHA-256");
            try(InputStream in=client.getInputStream();OutputStream out=new FileOutputStream(temp)) {
                byte[] bytes=new byte[32768];
                int n,total=0;
                while((n=in.read(bytes))!=-1) {
                    if(generation!=version || (total+=n)>max)return null;
                    digest.update(bytes,0,n);
                    out.write(bytes,0,n);
                }
            }
            if(index<10) {
                StringBuilder hash=new StringBuilder();
                for(byte b:digest.digest())hash.append(String.format(Locale.ROOT,"%02X",b&255));
                if(!hash.toString().equals(entry[1]))return null;
            }
            Bitmap result=decode(temp);
            if(result!=null && version==generation)temp.renameTo(file);
            return result;
        } finally {temp.delete();client.disconnect();connection=null;}
    }
    private static Bitmap decode(File file) {
        BitmapFactory.Options opts=new BitmapFactory.Options();
        opts.inJustDecodeBounds=true;
        BitmapFactory.decodeFile(file.getPath(),opts);
        if(!"image/jpeg".equals(opts.outMimeType) || opts.outWidth<=0 || opts.outHeight<=0 ||
                (long)opts.outWidth*opts.outHeight>24000000)return null;
        opts.inJustDecodeBounds=false;
        opts.inSampleSize=1;
        while(opts.outWidth/opts.inSampleSize>1280)opts.inSampleSize*=2;
        return BitmapFactory.decodeFile(file.getPath(),opts);
    }
}
