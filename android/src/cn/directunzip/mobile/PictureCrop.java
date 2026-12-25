package cn.directunzip.mobile;

import android.app.AlertDialog;
import android.graphics.*;
import android.view.*;
import android.widget.*;
import java.util.function.Consumer;

final class PictureCrop extends View {
    private final Bitmap image;
    private final float aspect,density;
    private final Paint paint=new Paint(Paint.ANTI_ALIAS_FLAG|Paint.FILTER_BITMAP_FLAG);
    private float x=.5f,y=.5f;
    private int percent=100;
    private Consumer<Integer> changed;
    private float startX,startY,anchorX,anchorY,dragScale,pointerX,pointerY;
    private RectF initial;
    private boolean sizing;
    private final ScaleGestureDetector pinch;

    PictureCrop(MainActivity app,Bitmap image,float aspect) {
        super(app);
        this.image=image;
        this.aspect=Math.max(.01f,aspect);
        density=getResources().getDisplayMetrics().density;
        setBackgroundColor(app.FIELD);
        setContentDescription("拖动选框移动，拖动四角或双指缩放，框外拖动重新框选");
        pinch=new ScaleGestureDetector(app,new ScaleGestureDetector.SimpleOnScaleGestureListener() {
            float scale;
            @Override public boolean onScaleBegin(ScaleGestureDetector detector) {
                scale=percent;
                return true;
            }
            @Override public boolean onScale(ScaleGestureDetector detector) {
                scale=Math.max(5,Math.min(800,scale*detector.getScaleFactor()));
                setZoom(Math.round(scale));
                return true;
            }
        });
        pinch.setQuickScaleEnabled(false);
    }

    private static float clamp(float a) {return Math.max(0,Math.min(1,a));}

    // The frame can extend beyond the image when the user zooms out.
    static RectF crop(int w,int h,float aspect,float zoom,float x,float y) {
        float cw=Math.min(w,h*aspect)/Math.max(.05f,Math.min(8,zoom)),ch=cw/aspect;
        float left=(w-cw)*clamp(x),top=(h-ch)*clamp(y);
        return new RectF(left,top,left+cw,top+ch);
    }

    RectF region() {return crop(image.getWidth(),image.getHeight(),aspect,percent/100f,x,y);}
    private float baseWidth() {return Math.min(image.getWidth(),image.getHeight()*aspect);}
    private float scaleFactor() {
        RectF r=region();
        return Math.min(Math.max(1,getWidth()-24*density)/Math.max(image.getWidth(),r.width()),
                Math.max(1,getHeight()-24*density)/Math.max(image.getHeight(),r.height()));
    }

    private RectF original() {
        float s=scaleFactor(),w=image.getWidth()*s,h=image.getHeight()*s;
        RectF r=region();
        float left=(getWidth()-w)/2+Math.max(0,r.width()*s-w)*(x-.5f);
        float top=(getHeight()-h)/2+Math.max(0,r.height()*s-h)*(y-.5f);
        return new RectF(left,top,left+w,top+h);
    }
    RectF frame() {
        RectF r=region(),o=original();
        float s=scaleFactor();
        return new RectF(o.left+r.left*s,o.top+r.top*s,o.left+r.right*s,o.top+r.bottom*s);
    }

    private void position(float left,float top) {
        RectF r=region();
        float dx=image.getWidth()-r.width(),dy=image.getHeight()-r.height();
        x=Math.abs(dx)<.001f?.5f:clamp(left/dx);
        y=Math.abs(dy)<.001f?.5f:clamp(top/dy);
        invalidate();
    }

    void setZoom(int value) {
        if(percent==value)return;
        RectF old=region();
        percent=Math.min(800,Math.max(5,value));
        RectF r=region();
        position(old.centerX()-r.width()/2,old.centerY()-r.height()/2);
        if(changed!=null)changed.accept(percent);
    }

    void center(boolean fit) {
        setZoom(fit?(int)Math.floor(100*baseWidth()/Math.max(image.getWidth(),image.getHeight()*aspect)):100);
        x=y=.5f;
        invalidate();
    }

    // Use exactly the same image coordinates for the preview and saved PNG.
    private static void render(Canvas canvas,Bitmap image,RectF r,RectF target,Paint brush) {
        int save=canvas.save();
        canvas.clipRect(target);
        int w=image.getWidth(),h=image.getHeight();
        if(r.width()>w+.001f || r.height()>h+.001f) {
            float cover=Math.max(target.width()/w,target.height()/h);
            float dx=w*cover/2,dy=h*cover/2;
            canvas.drawBitmap(image,null,new RectF(target.centerX()-dx,target.centerY()-dy,
                    target.centerX()+dx,target.centerY()+dy),brush);
            canvas.drawColor(0xa00d121f);
        }
        float sx=target.width()/r.width(),sy=target.height()/r.height();
        float left=target.left-r.left*sx,top=target.top-r.top*sy;
        canvas.drawBitmap(image,null,new RectF(left,top,left+w*sx,top+h*sy),brush);
        canvas.restoreToCount(save);
    }

    static Bitmap result(Bitmap image,RectF r) {
        float s=Math.min(1,1600/Math.max(r.width(),r.height()));
        int w=Math.max(1,Math.round(r.width()*s)),h=Math.max(1,Math.round(r.height()*s));
        Bitmap output=Bitmap.createBitmap(w,h,Bitmap.Config.ARGB_8888);
        render(new Canvas(output),image,r,new RectF(0,0,w,h),new Paint(Paint.FILTER_BITMAP_FLAG));
        return output;
    }

    @Override protected void onDraw(Canvas canvas) {
        RectF f=frame();
        paint.setColor(Color.WHITE);
        paint.setStyle(Paint.Style.FILL);
        canvas.drawBitmap(image,null,original(),paint);
        canvas.drawColor(0x910a0f1e);
        render(canvas,image,region(),f,paint);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(density);
        paint.setColor(0x69ffffff);
        for(int i=1;i<=2;i++) {
            float a=f.left+f.width()*i/3,b=f.top+f.height()*i/3;
            canvas.drawLine(a,f.top,a,f.bottom,paint);
            canvas.drawLine(f.left,b,f.right,b,paint);
        }
        paint.setColor(0xff29d2b9);
        paint.setStrokeWidth(2*density);
        canvas.drawRect(f,paint);
        for(float a:new float[]{f.left,f.right})for(float b:new float[]{f.top,f.bottom}) {
            paint.setColor(Color.WHITE);
            paint.setStyle(Paint.Style.FILL);
            canvas.drawCircle(a,b,5*density,paint);
            paint.setStyle(Paint.Style.STROKE);
            paint.setColor(0xff29d2b9);
            canvas.drawCircle(a,b,5*density,paint);
        }
    }

    @Override public boolean onTouchEvent(MotionEvent e) {
        float px=e.getX(),py=e.getY();
        pinch.onTouchEvent(e);
        switch(e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                if(getParent()!=null)getParent().requestDisallowInterceptTouchEvent(true);
                startX=px;startY=py;
                initial=region();
                dragScale=scaleFactor();
                RectF f=frame(),o=original();
                boolean corner=Math.min(Math.abs(px-f.left),Math.abs(px-f.right))<18*density &&
                        Math.min(Math.abs(py-f.top),Math.abs(py-f.bottom))<18*density &&
                        (Math.abs(px-f.centerX())>f.width()*.2f || Math.abs(py-f.centerY())>f.height()*.2f);
                sizing=corner || !f.contains(px,py);
                pointerX=(px-o.left)/dragScale;
                pointerY=(py-o.top)/dragScale;
                anchorX=corner?(px<f.centerX()?initial.right:initial.left):pointerX;
                anchorY=corner?(py<f.centerY()?initial.bottom:initial.top):pointerY;
                break;
            case MotionEvent.ACTION_MOVE:
                if(initial==null || e.getPointerCount()!=1)break;
                float dx=(px-startX)/dragScale,dy=(py-startY)/dragScale;
                if(!sizing) {
                    // Drag the photo itself on axes where the selection fills the viewport.
                    position(initial.left+(initial.width()>image.getWidth()?-dx:dx),
                            initial.top+(initial.height()>image.getHeight()?-dy:dy));
                    break;
                }
                float a=pointerX+dx,b=pointerY+dy;
                float width=Math.max(Math.abs(a-anchorX),Math.abs(b-anchorY)*aspect);
                if(width*dragScale<2*density)break;
                setZoom(Math.round(100*baseWidth()/width));
                RectF r=region();
                position(a<anchorX?anchorX-r.width():anchorX,b<anchorY?anchorY-r.height():anchorY);
                break;
            case MotionEvent.ACTION_POINTER_DOWN:
                initial=null;
                break;
            case MotionEvent.ACTION_CANCEL:
            case MotionEvent.ACTION_UP:
                initial=null;
                if(getParent()!=null)getParent().requestDisallowInterceptTouchEvent(false);
                break;
        }
        return true;
    }

    static void edit(MainActivity app,Bitmap source,float aspect,Consumer<RectF> save) {
        PictureCrop preview=new PictureCrop(app,source,aspect);
        LinearLayout body=app.column();
        body.setPadding(app.dp(14),app.dp(4),app.dp(14),app.dp(8));
        ScrollView scroll=new ScrollView(app);
        scroll.addView(body);
        int height=Math.max(165,Math.min(390,app.getResources().getConfiguration().screenHeightDp*2/5));
        body.addView(preview,new LinearLayout.LayoutParams(-1,app.dp(height)));
        TextView note=app.text("",14,app.INK);
        body.addView(note,app.spaced(10));
        SeekBar scale=new SeekBar(app);
        scale.setContentDescription("缩放图片");
        scale.setMin(5);
        scale.setMax(800);
        preview.changed=value->{
            scale.setProgress(value);
            note.setText(value+"%  ·  框内移动，四角或双指缩放，框外拖动重新框选");
        };
        preview.changed.accept(100);
        scale.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener(){
            public void onProgressChanged(SeekBar bar,int value,boolean user) {
                if(user)preview.setZoom(value);
            }
            public void onStartTrackingTouch(SeekBar bar){}
            public void onStopTrackingTouch(SeekBar bar){}
        });
        body.addView(scale,new LinearLayout.LayoutParams(-1,app.dp(48)));
        Button fit=app.button("显示全图",false);
        fit.setOnClickListener(v->preview.center(true));
        body.addView(fit);
        AlertDialog dialog=new AlertDialog.Builder(app).setTitle("调整图片").setView(scroll)
                .setNegativeButton("取消",null).setNeutralButton("重置",null)
                .setPositiveButton("应用图片",(d,i)->save.accept(preview.region())).show();
        dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener(v->preview.center(false));
    }
}
