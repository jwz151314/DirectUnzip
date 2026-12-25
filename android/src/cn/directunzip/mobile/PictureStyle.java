package cn.directunzip.mobile;

import android.content.Context;
import android.graphics.*;
import android.widget.ImageView;

// Save the selected pixels separately so changing modes never blurs the foreground.
final class PictureStyle {
    static final String[] NAMES={"模糊延伸","全屏填充","渐变延伸","完整显示"};
    int mode,blur=55,light=72;
    boolean soft=true;
    final RectF view=new RectF(0,0,1,1);
    private static final int N=112;
    private final Paint brush=new Paint(Paint.FILTER_BITMAP_FLAG);
    private Bitmap overlay;
    private final RectF cachedFrame=new RectF(),cachedView=new RectF();
    private int cachedOptions;
    private int[] pixels,temp;

    static PictureStyle parse(String text) {
        try {
            String[] a=text.split("[|]");
            if(a.length!=8)return new PictureStyle();
            PictureStyle s=new PictureStyle();
            s.mode=Integer.parseInt(a[0]);s.blur=Integer.parseInt(a[1]);
            s.light=Integer.parseInt(a[2]);s.soft="1".equals(a[3]);
            float x=Float.parseFloat(a[4]),y=Float.parseFloat(a[5]),w=Float.parseFloat(a[6]),h=Float.parseFloat(a[7]);
            if(s.mode>=0 && s.mode<=3 && s.blur>=0 && s.blur<=100 && s.light>=0 && s.light<=100 &&
                    x<=.001f && y<=.001f && w>=.999f && h>=.999f && w<=21 && h<=21 && x+w>=.999f && y+h>=.999f) {
                s.view.set(x,y,x+w,y+h);
                return s;
            }
        } catch(NumberFormatException ignored) {}
        return new PictureStyle();
    }

    String encode() {
        return mode+"|"+blur+"|"+light+"|"+(soft?1:0)+"|"+view.left+"|"+view.top+"|"+view.width()+"|"+view.height();
    }

    RectF region(Bitmap image) {
        int w=image.getWidth(),h=image.getHeight();
        return new RectF(view.left*w,view.top*h,view.right*w,view.bottom*h);
    }

    Bitmap selection(Bitmap image,RectF r) {
        RectF v=new RectF(r);
        if(!v.intersect(0,0,image.getWidth(),image.getHeight()))throw new IllegalArgumentException("选区为空");
        view.set((r.left-v.left)/v.width(),(r.top-v.top)/v.height(),
                (r.right-v.left)/v.width(),(r.bottom-v.top)/v.height());
        int w=Math.max(1,Math.round(v.width())),h=Math.max(1,Math.round(v.height()));
        Bitmap result=Bitmap.createBitmap(w,h,Bitmap.Config.ARGB_8888);
        blit(new Canvas(result),image,v,new RectF(0,0,w,h));
        return result;
    }

    // Only inspect unstyled local copies made by older versions.
    static Bitmap legacy(Bitmap image) {
        final int matte=0xff0a0b0f;
        int w=image.getWidth(),h=image.getHeight();
        if(w<8 || h<8 || image.getPixel(0,0)!=matte || image.getPixel(w-1,h-1)!=matte)return image;
        int[] row=new int[w];
        int x0=w,x1=-1,y0=h,y1=-1;
        for(int y=0;y<h;y++) {
            image.getPixels(row,0,w,0,y,w,1);
            for(int x=0;x<w;x++)if(row[x]!=matte) {
                x0=Math.min(x0,x);x1=Math.max(x1,x);y0=Math.min(y0,y);y1=y;
            }
        }
        if(x1<=x0 || y1<=y0)return image;
        boolean sides=x0>=2 && Math.abs(w-1-x1-x0)<=1 && y0==0 && y1==h-1;
        boolean ends=y0>=2 && Math.abs(h-1-y1-y0)<=1 && x0==0 && x1==w-1;
        return sides || ends?Bitmap.createBitmap(image,x0,y0,x1-x0+1,y1-y0+1):image;
    }

    private void blit(Canvas c,Bitmap image,RectF src,RectF dst) {
        int save=c.save();
        c.clipRect(dst);
        float sx=dst.width()/src.width(),sy=dst.height()/src.height();
        float left=dst.left-src.left*sx,top=dst.top-src.top*sy;
        c.drawBitmap(image,null,new RectF(left,top,left+image.getWidth()*sx,top+image.getHeight()*sy),brush);
        c.restoreToCount(save);
    }
    private static RectF cover(RectF src,float ratio) {
        float w=Math.min(src.width(),src.height()*ratio)/2,h=w/ratio;
        return new RectF(src.centerX()-w,src.centerY()-h,src.centerX()+w,src.centerY()+h);
    }

    private static int clamp(int i) {return Math.max(0,Math.min(N-1,i));}
    private static void pass(int[] src,int[] dest,int radius) {
        int count=radius*2+1;
        for(int y=0;y<N;y++) {
            int r=0,g=0,b=0;
            for(int x=-radius;x<N+radius;x++) {
                int p=src[y*N+clamp(x)];
                r+=p>>16&255;g+=p>>8&255;b+=p&255;
                if(x<radius)continue;
                dest[(x-radius)*N+y]=(r/count<<16)|(g/count<<8)|b/count;
                p=src[y*N+clamp(x-2*radius)];
                r-=p>>16&255;g-=p>>8&255;b-=p&255;
            }
        }
    }
    private static int mix(int a,int b,float t) {
        float f=1-t;
        return ((int)((a>>16&255)*f+(b>>16&255)*t)<<16) |
                ((int)((a>>8&255)*f+(b>>8&255)*t)<<8) | (int)((a&255)*f+(b&255)*t);
    }

    // Cache the extension with a transparent opening for the full-resolution photo.
    private void texture(Bitmap image,RectF visible,RectF rect,float ratio) {
        if(overlay==null) {
            overlay=Bitmap.createBitmap(N,N,Bitmap.Config.ARGB_8888);
            pixels=new int[N*N];temp=new int[N*N];
        }
        overlay.eraseColor(0xff111323);
        blit(new Canvas(overlay),image,mode==0?cover(visible,ratio):visible,new RectF(0,0,N,N));
        int[] p=pixels,tmp=temp;
        overlay.getPixels(p,0,N,0,0,N,N);
        if(mode==0 && blur>0) {
            int radius=1+blur*17/100;
            for(int k=0;k<3;k++) {pass(p,tmp,radius);pass(tmp,p,radius);}
        }
        if(mode==2) {
            for(int y=0;y<N;y++)for(int x=0;x<N;x++) {
                float u=x/(float)(N-1),v=y/(float)(N-1);
                int across=mix(p[y*N],p[y*N+N-1],u);
                int down=mix(p[x],p[x+N*(N-1)],v);
                tmp[y*N+x]=mix(across,down,rect.width()<rect.height()?.18f:.82f);
            }
            pass(tmp,p,9);pass(p,tmp,9);
            p=tmp;
        }
        for(int y=0;y<N;y++)for(int x=0;x<N;x++) {
            float u=(x+.5f)/N,v=(y+.5f)/N,edge=1;
            if(rect.left>.001f)edge=Math.min(edge,(u-rect.left)/rect.width());
            if(rect.right<.999f)edge=Math.min(edge,(rect.right-u)/rect.width());
            if(rect.top>.001f)edge=Math.min(edge,(v-rect.top)/rect.height());
            if(rect.bottom<.999f)edge=Math.min(edge,(rect.bottom-v)/rect.height());
            float t=soft && mode!=3?Math.max(0,Math.min(1,edge/.11f)):(edge>=0?1:0);
            int alpha=(int)(255*(1-t*t*(3-2*t)));
            int rgb=mode==3?0x0a0b0f:mix(0,p[y*N+x],light/100f);
            p[y*N+x]=(alpha<<24)|rgb;
        }
        overlay.setPixels(p,0,N,0,0,N,N);
    }
    void paint(Canvas c,Bitmap image,RectF area,RectF target) {
        if(target.isEmpty())return;
        RectF v=new RectF(area);
        if(!v.intersect(0,0,image.getWidth(),image.getHeight()))return;
        float ratio=target.width()/target.height();
        if(mode==1) {blit(c,image,cover(v,ratio),target);return;}
        float scale=Math.min(target.width()/area.width(),target.height()/area.height());
        RectF dst=new RectF(target.centerX()+(v.left-area.centerX())*scale,target.centerY()+(v.top-area.centerY())*scale,
                target.centerX()+(v.right-area.centerX())*scale,target.centerY()+(v.bottom-area.centerY())*scale);
        blit(c,image,v,dst);
        RectF rect=new RectF((dst.left-target.left)/target.width(),(dst.top-target.top)/target.height(),
                (dst.right-target.left)/target.width(),(dst.bottom-target.top)/target.height());
        if(rect.width()>=.999f && rect.height()>=.999f)return;
        int options=mode*1000000+blur*1000+light*2+(soft?1:0);
        if(overlay==null || !cachedFrame.equals(rect) || !cachedView.equals(v) || cachedOptions!=options) {
            texture(image,v,rect,ratio);cachedFrame.set(rect);cachedView.set(v);cachedOptions=options;
        }
        c.drawBitmap(overlay,null,target,brush);
    }

    static LinearGradient shade(float left,float right) {
        return new LinearGradient(left,0,Math.max(left+1,right),0,
                new int[]{0xe20d0f27,0xbd0e1129,0x26151630,0x12161830},
                new float[]{0,.28f,.75f,1},Shader.TileMode.CLAMP);
    }

    static final class Photo extends ImageView {
        private PictureStyle style;
        private Bitmap photo;
        Photo(Context ctx) {super(ctx);}
        void show(Bitmap image,PictureStyle options) {
            photo=image;style=options;setImageBitmap(image);
        }
        @Override protected void onDraw(Canvas canvas) {
            if(photo==null)super.onDraw(canvas);
            else style.paint(canvas,photo,style.region(photo),new RectF(0,0,getWidth(),getHeight()));
        }
    }
}
