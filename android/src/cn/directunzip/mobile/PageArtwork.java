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

    // Run import and reset on the same worker as loading, in user action order.
    void update(int slot,Uri source) {
        app.background(()->{
            AtomicFile file=files[slot];
            try {
                if(source==null) {
                    file.delete();
                    if(file.getBaseFile().exists())throw new IOException();
                    if(slot==0)prefs.edit().putBoolean("homeSceneReset",true).apply();
                    display(slot,null,"已恢复默认图片");
                    return;
                }
                Bitmap image=shelf.read(source.toString(),1600);
                if(image==null)throw new IOException();
                FileOutputStream output=file.startWrite();
                try {
                    if(!image.compress(Bitmap.CompressFormat.PNG,100,output))throw new IOException();
                    file.finishWrite(output);
                } catch(IOException | RuntimeException e) {
                    file.failWrite(output);
                    throw e;
                }
                display(slot,image,"已保存图片，不参与每日换图");
            } catch(IOException | RuntimeException e) {
                app.runOnUiThread(()->{
                    if(!app.isDestroyed())Toast.makeText(app,"无法更新图片，请检查文件和存储空间。",Toast.LENGTH_LONG).show();
                });
            }
        });
    }
}
