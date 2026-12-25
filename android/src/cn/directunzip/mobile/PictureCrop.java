package cn.directunzip.mobile;

import android.app.AlertDialog;
import android.graphics.*;
import android.view.*;
import android.widget.*;
import java.util.function.Consumer;

final class PictureCrop extends View {
    private final Bitmap image;
    private final float aspect;
    private final Paint paint=new Paint(Paint.ANTI_ALIAS_FLAG|Paint.FILTER_BITMAP_FLAG);
    private float x=.5f,y=.5f,zoom=1f,lastX,lastY;

    PictureCrop(MainActivity app,Bitmap image,float aspect) {
        super(app);
        this.image=image;
        this.aspect=aspect;
        setBackgroundColor(app.FIELD);
        setContentDescription("拖动图片调整位置");
    }

    static Rect crop(int w,int h,float aspect,float zoom,float x,float y) {
        float width=Math.min(w,h*aspect)/Math.max(1f,zoom);
        int cw=Math.max(1,Math.min(w,Math.round(width)));
        int ch=Math.max(1,Math.min(h,Math.round(width/aspect)));
        int left=Math.round((w-cw)*Math.min(1f,Math.max(0f,x)));
        int top=Math.round((h-ch)*Math.min(1f,Math.max(0f,y)));
        return new Rect(left,top,left+cw,top+ch);
    }

    Rect region() {return crop(image.getWidth(),image.getHeight(),aspect,zoom,x,y);}

    private RectF frame() {
        float w=Math.min(getWidth(),getHeight()*aspect);
        int cx=getWidth()/2,cy=getHeight()/2;
        return new RectF(cx-w/2,cy-w/aspect/2,cx+w/2,cy+w/aspect/2);
    }

    @Override protected void onDraw(Canvas canvas) {
        canvas.drawBitmap(image,region(),frame(),paint);
    }

    @Override public boolean onTouchEvent(android.view.MotionEvent e) {
        float px=e.getX(),py=e.getY();
        switch(e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                getParent().requestDisallowInterceptTouchEvent(true);
                break;
            case MotionEvent.ACTION_MOVE:
                Rect r=region();
                int dx=image.getWidth()-r.width(),dy=image.getHeight()-r.height();
                float scale=r.width()/Math.max(1f,frame().width());
                if(dx>0)x=Math.min(1f,Math.max(0f,x-(px-lastX)*scale/dx));
                if(dy>0)y=Math.min(1f,Math.max(0f,y-(py-lastY)*scale/dy));
                invalidate();
                break;
            case MotionEvent.ACTION_CANCEL:
            case MotionEvent.ACTION_UP:
                getParent().requestDisallowInterceptTouchEvent(false);
                break;
        }
        lastX=px;
        lastY=py;
        return true;
    }

    static void edit(MainActivity app,Bitmap source,float aspect,Consumer<Rect> save) {
        PictureCrop preview=new PictureCrop(app,source,aspect);
        LinearLayout body=app.column();
        body.setPadding(app.dp(16),app.dp(4),app.dp(16),app.dp(8));
        ScrollView scroll=new ScrollView(app);
        scroll.addView(body);
        int height=Math.max(140,Math.min(310,app.getResources().getConfiguration().screenHeightDp/3));
        body.addView(preview,new LinearLayout.LayoutParams(-1,app.dp(height)));
        TextView note=app.text("拖动图片调整位置 · 100%",14,app.INK);
        body.addView(note,app.spaced(12));
        SeekBar scale=new SeekBar(app);
        scale.setContentDescription("缩放图片");
        scale.setMax(300);
        scale.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener(){
            public void onProgressChanged(SeekBar bar,int value,boolean user) {
                preview.zoom=1+value/100f;
                note.setText("拖动图片调整位置 · "+(100+value)+"%");
                preview.invalidate();
            }
            public void onStartTrackingTouch(SeekBar bar){}
            public void onStopTrackingTouch(SeekBar bar){}
        });
        body.addView(scale,new LinearLayout.LayoutParams(-1,app.dp(48)));
        AlertDialog dialog=new AlertDialog.Builder(app).setTitle("调整图片").setView(scroll)
                .setNegativeButton("取消",null).setNeutralButton("重置",null)
                .setPositiveButton("应用图片",(d,i)->save.accept(preview.region())).show();
        dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener(v->{
            preview.x=preview.y=.5f;
            scale.setProgress(0);
            preview.invalidate();
        });
    }
}
