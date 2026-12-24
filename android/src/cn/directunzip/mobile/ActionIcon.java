package cn.directunzip.mobile;

import android.graphics.*;
import android.graphics.drawable.Drawable;

/** Consistent 24-unit line icons; text remains the accessible action label. */
final class ActionIcon extends Drawable {
    enum Kind { HOME, LIBRARY, TOOLS, PLAY, ADD, SCAN, MANAGE, FILE, VIDEO, STAR, LAYERS }
    private final Kind kind;
    private final Paint ink=new Paint(Paint.ANTI_ALIAS_FLAG);
    ActionIcon(Kind kind,int color,int size) {
        this.kind=kind;
        ink.setColor(color);
        ink.setStyle(Paint.Style.STROKE);
        ink.setStrokeWidth(1.8f);
        ink.setStrokeCap(Paint.Cap.ROUND);
        ink.setStrokeJoin(Paint.Join.ROUND);
        setBounds(0,0,size,size);
    }
    @Override public void draw(Canvas c) {
        Rect b=getBounds();
        int save=c.save();
        c.translate(b.left,b.top);
        c.scale(b.width()/24f,b.height()/24f);
        Path p=new Path();
        switch(kind) {
            case HOME:
                p.moveTo(2,11);p.lineTo(12,3);p.lineTo(22,11);p.moveTo(5,9);p.lineTo(5,21);
                p.lineTo(10,21);p.lineTo(10,15);p.lineTo(14,15);p.lineTo(14,21);p.lineTo(19,21);
                p.lineTo(19,9);c.drawPath(p,ink);break;
            case STAR:
                ink.setStyle(Paint.Style.FILL);
                p.moveTo(11,1);p.quadTo(12,11,21,12);p.quadTo(12,13,11,23);
                p.quadTo(10,13,1,12);p.quadTo(10,11,11,1);
                c.drawPath(p,ink);c.drawCircle(20,4,1.8f,ink);break;
            case LAYERS:
                p.moveTo(2,8);p.lineTo(12,3);p.lineTo(22,8);p.lineTo(12,13);p.close();
                for(int y:new int[]{12,16}) {p.moveTo(2,y);p.lineTo(12,y+5);p.lineTo(22,y);}
                c.drawPath(p,ink);break;
            case LIBRARY:
                for(int x:new int[]{3,13}) for(int y:new int[]{3,13})
                    c.drawRoundRect(x,y,x+7,y+7,2,2,ink);
                break;
            case TOOLS:
                for(int y:new int[]{6,12,18}) {
                    int x=y==12?15:9;
                    c.drawLine(3,y,x-2,y,ink);c.drawCircle(x,y,2,ink);c.drawLine(x+2,y,21,y,ink);
                }
                break;
            case PLAY:
                p.moveTo(7,4);p.lineTo(20,12);p.lineTo(7,20);p.close();
                ink.setStyle(Paint.Style.FILL);c.drawPath(p,ink);break;
            case ADD:
                c.drawLine(4,12,20,12,ink);c.drawLine(12,4,12,20,ink);break;
            case SCAN:
                for(int i=0;i<4;i++) {
                    c.drawLine(3,8,3,4,ink);c.drawLine(3,4,7,4,ink);c.rotate(90,12,12);
                }
                c.drawLine(5,12,19,12,ink);break;
            case MANAGE:
                for(int x:new int[]{5,12,19}) c.drawCircle(x,12,1,ink);
                break;
            case FILE:
                p.moveTo(2,18);p.lineTo(2,5);p.lineTo(9,5);p.lineTo(12,8);
                p.lineTo(22,8);p.lineTo(22,19);p.lineTo(2,19);p.close();
                c.drawPath(p,ink);break;
            case VIDEO:
                c.drawRoundRect(2,5,16,19,3,3,ink);
                p.moveTo(16,10);p.lineTo(22,7);p.lineTo(22,17);p.lineTo(16,14);
                c.drawPath(p,ink);break;
        }
        c.restoreToCount(save);
    }
    @Override public void setAlpha(int alpha) {ink.setAlpha(alpha);invalidateSelf();}
    @Override public void setColorFilter(ColorFilter filter) {ink.setColorFilter(filter);invalidateSelf();}
    @Override public int getOpacity() {return PixelFormat.TRANSLUCENT;}
}
