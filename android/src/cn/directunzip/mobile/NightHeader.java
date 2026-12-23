package cn.directunzip.mobile;

import android.graphics.*;
import android.widget.LinearLayout;

// Both pages share the decoded strip. The moon and cat stay between the title and the action.
final class NightHeader extends LinearLayout {
    private final Bitmap image;
    private final Paint paint=new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final Matrix transform=new Matrix();
    private final Path clip=new Path();
    private final float radius;
    private final boolean stacked;

    NightHeader(MainActivity app,Bitmap image,boolean stacked) {
        super(app);
        this.image=image;
        this.stacked=stacked;
        radius=app.dp(18);
        setOrientation(HORIZONTAL);
        setGravity(android.view.Gravity.CENTER_VERTICAL);
        setWillNotDraw(false);
        setMinimumHeight(app.dp(96));
        setPadding(app.dp(14),app.dp(12),app.dp(12),app.dp(12));
        setBackground(app.shape(0xff1a1d41,18,0));
        setElevation(app.dp(3));
        paint.setShader(new BitmapShader(image,Shader.TileMode.CLAMP,Shader.TileMode.CLAMP));
    }

    @Override protected void onSizeChanged(int w,int h,int oldW,int oldH) {
        super.onSizeChanged(w,h,oldW,oldH);
        clip.reset();
        clip.addRoundRect(0,0,w,h,radius,radius,Path.Direction.CW);
        float scale=h/(float)image.getHeight();
        transform.setScale(scale,scale);
        transform.postTranslate(w*(stacked?.75f:.55f)-image.getWidth()*scale*.5f,0);
        paint.getShader().setLocalMatrix(transform);
    }

    @Override protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        canvas.drawPath(clip,paint);
    }
}
