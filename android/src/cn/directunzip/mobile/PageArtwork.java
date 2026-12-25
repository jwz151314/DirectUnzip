package cn.directunzip.mobile;

import android.app.AlertDialog;
import android.content.*;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.net.Uri;
import android.util.AtomicFile;
import android.widget.Button;
import android.widget.Toast;
import java.io.*;
import java.lang.ref.WeakReference;

// Only the two large page headers use these private copies. Game covers have their own settings.
final class PageArtwork {
    static final int PICK_HOME=52, PICK_LIBRARY=53;
    private final MainActivity app;
    private final AndroidShelf shelf;
    private final SharedPreferences prefs;
    private final AtomicFile[] files;
    private WeakReference<NightHeader> home=new WeakReference<>(null),library=new WeakReference<>(null);

    PageArtwork(MainActivity app,AndroidShelf shelf,SharedPreferences prefs) {
        this.app=app;
        this.shelf=shelf;
        this.prefs=prefs;
        files=new AtomicFile[]{new AtomicFile(new File(app.getFilesDir(),"home-scene.png")),
                new AtomicFile(new File(app.getFilesDir(),"library-scene.png"))};
    }

    Button button(int slot) {
        Button change=app.button("更换图片",false);
        change.setTextSize(13);
        String title=slot==0?"首页图片":"游戏库图片";
        change.setContentDescription("更换"+title);
        change.setOnClickListener(v->new AlertDialog.Builder(app).setTitle(title)
                .setItems(new String[]{"选择图片","恢复默认"},(dialog,choice)->{
                    if(choice==1) {update(slot,null);return;}
                    Intent select=new Intent(Intent.ACTION_OPEN_DOCUMENT).setType("image/*")
                            .addCategory(Intent.CATEGORY_OPENABLE).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                    app.startActivityForResult(select,slot==0?PICK_HOME:PICK_LIBRARY);
                }).setNegativeButton("取消",null).show());
        return change;
    }

    void bind(NightHeader target,int slot) {
        if(slot==0)home=new WeakReference<>(target);
        else library=new WeakReference<>(target);
        app.background(()->{
            Bitmap image=null;
            try(InputStream in=files[slot].openRead()) {
                image=BitmapFactory.decodeStream(in);
            } catch(IOException | RuntimeException ignored) {}
            if(image==null && slot==0 && !prefs.getBoolean("homeSceneReset",false))
                image=shelf.read(prefs.getString("wall",""),1280);
            display(slot,image,null);
        });
    }

    private void display(int slot,Bitmap image,String note) {
        app.runOnUiThread(()->{
            if(app.isDestroyed() || app.isFinishing())return;
            NightHeader target=(slot==0?home:library).get();
            if(target!=null) {
                app.scenes.unbind(target);
                target.picture(image);
                if(image==null)app.scenes.bind(target,slot);
            }
            if(note!=null)Toast.makeText(app,note,Toast.LENGTH_SHORT).show();
        });
    }

    // Save only a confirmed crop. Opening or cancelling the editor never touches existing artwork.
    void update(int slot,Uri source) {
        if(source!=null) {
            NightHeader header=(slot==0?home:library).get();
            float ratio=header!=null && header.getWidth()>0 && header.getHeight()>0?
                    (float)header.getWidth()/header.getHeight():(slot==0?1.55f:1.8f);
            edit(source,ratio,(image)->{
                write(files[slot],image);
                display(slot,image,"已保存图片，不参与每日换图");
            });
            return;
        }
        app.background(()->{
            AtomicFile file=files[slot];
            file.delete();
            if(file.getBaseFile().exists()){failed();return;}
            if(slot==0)prefs.edit().putBoolean("homeSceneReset",true).apply();
            display(slot,null,"已恢复默认图片");
        });
    }

    private interface Save {void store(Bitmap image) throws IOException;}

    private void failed() {
        app.runOnUiThread(()->{
            if(!app.isDestroyed())Toast.makeText(app,"无法更新图片，请检查文件和存储空间。",Toast.LENGTH_LONG).show();
        });
    }

    private void edit(Uri uri,float aspect,Save save) {
        app.background(()->{
            Bitmap source=shelf.read(uri.toString(),1600);
            if(source==null){failed();return;}
            app.runOnUiThread(()->{
                if(app.isDestroyed() || app.isFinishing())return;
                PictureCrop.edit(app,source,aspect,r->app.background(()->{
                    try {save.store(Bitmap.createBitmap(source,r.left,r.top,r.width(),r.height()));}
                    catch(IOException | RuntimeException error){failed();}
                }));
            });
        });
    }

    private static void write(AtomicFile file,Bitmap image) throws IOException {
        FileOutputStream output=file.startWrite();
        try {
            if(!image.compress(Bitmap.CompressFormat.PNG,100,output))throw new IOException();
            file.finishWrite(output);
        } catch(IOException | RuntimeException e) {
            file.failWrite(output);
            throw e;
        }
    }

    File local(String value) {
        return value.matches("art-[a-f0-9-]{36}[.]png")?new File(app.getFilesDir(),value):null;
    }

    void forget(String key) {
        File old=local(prefs.getString(key,""));
        if(old!=null)new AtomicFile(old).delete();
    }

    void customize(String key,Uri uri,float aspect) {
        edit(uri,aspect,image->{
            String previous=prefs.getString(key,"");
            String id=local(previous)!=null?previous:"art-"+java.util.UUID.randomUUID()+".png";
            write(new AtomicFile(local(id)),image);
            SharedPreferences.Editor change=prefs.edit().putString(key,id);
            if("wall".equals(key))change.putBoolean("homeSceneReset",true);
            change.apply();
            app.runOnUiThread(()->{
                if(app.isDestroyed() || app.isFinishing())return;
                if("wall".equals(key))app.redraw();
                else if(app.activeScreenIsHome())shelf.show();
            });
        });
    }
}
