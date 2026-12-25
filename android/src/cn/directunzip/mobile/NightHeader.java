package cn.directunzip.mobile;

import android.graphics.*;
import android.widget.LinearLayout;

// Keep the image behind the controls and crop to the current aspect ratio.
final class NightHeader extends LinearLayout {
    private Bitmap image;
    private PictureStyle style;
    private final Paint paint=new Paint(Paint.ANTI_ALIAS_FLAG|Paint.FILTER_BITMAP_FLAG);
    private final Path clip=new Path();
    private final float radius;
    private final RectF target=new RectF();
    private final Paint shade=new Paint();

    NightHeader(MainActivity app) {
        super(app);
        radius=app.dp(18);
        setGravity(android.view.Gravity.CENTER_VERTICAL);
        setWillNotDraw(false);
        setMinimumHeight(app.dp(112));
        setPadding(app.dp(18),app.dp(16),app.dp(16),app.dp(16));
        setBackground(app.shape(0xff1a1d41,18,0));
        setElevation(app.dp(3));
    }

    void picture(Bitmap next) {picture(next,null);}
    void picture(Bitmap next,PictureStyle options) {
        style=options;
        image=next;
        invalidate();
    }

    @Override protected void onSizeChanged(int w,int h,int oldW,int oldH) {
        super.onSizeChanged(w,h,oldW,oldH);
        clip.reset();
        clip.addRoundRect(0,0,w,h,radius,radius,Path.Direction.CW);
        shade.setShader(PictureStyle.shade(0,w));
    }

    @Override protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        if(image==null)return;
        int save=canvas.save();
        canvas.clipPath(clip);
        float scale=Math.max(getWidth()/(float)image.getWidth(),getHeight()/(float)image.getHeight());
        float x=(getWidth()-scale*image.getWidth())/2,y=(getHeight()-scale*image.getHeight())*.44f;
        target.set(x,y,x+scale*image.getWidth(),y+scale*image.getHeight());
        if(style==null)canvas.drawBitmap(image,null,target,paint);
        else style.paint(canvas,image,style.region(image),new RectF(0,0,getWidth(),getHeight()));
        canvas.drawPath(clip,shade);
        canvas.restoreToCount(save);
    }
}
