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
    // Box coordinates are independent of the photo transform.
    private final RectF box=new RectF(),initial=new RectF();
    private final PointF origin=new PointF(),oldOrigin=new PointF();
    private int percent=100;
    private View sample;
    private Consumer<Integer> changed;
    private static final int LEFT=1,RIGHT=2,TOP=4,BOTTOM=8,MOVE=16,NEW=32;
    private int mode;
    private float startX,startY,span,focusX,focusY;
    private int startPercent;

    PictureCrop(MainActivity app,Bitmap image,float aspect) {
        super(app);
        this.image=image;
        this.aspect=Math.max(.01f,aspect);
        density=getResources().getDisplayMetrics().density;
        setBackgroundColor(0xff0a0b0f);
        setContentDescription("拖动白边单独裁剪，双指缩放或移动图片");
        center(false);
    }

    private static float clamp(float a) {return Math.max(0,Math.min(1,a));}

    // The frame can extend beyond the image when the user zooms out.
    static RectF crop(int w,int h,float aspect,float zoom,float x,float y) {
        float cw=Math.min(w,h*aspect)/Math.max(.05f,Math.min(8,zoom)),ch=cw/aspect;
        float left=(w-cw)*clamp(x),top=(h-ch)*clamp(y);
        return new RectF(left,top,left+cw,top+ch);
    }

    private float zoom() {return percent/100f;}
    RectF region() {
        float z=zoom();
        return new RectF((box.left-origin.x)/z,(box.top-origin.y)/z,
                (box.right-origin.x)/z,(box.bottom-origin.y)/z);
    }
    private float scaleFactor() {
        return Math.min(Math.max(1,getWidth()-32*density)/image.getWidth(),
                Math.max(1,getHeight()-32*density)/image.getHeight());
    }
    private float screenX() {return (getWidth()-image.getWidth()*scaleFactor())/2;}
    private float screenY() {return (getHeight()-image.getHeight()*scaleFactor())/2;}
    private RectF screen(RectF r) {
        float s=scaleFactor(),x=screenX(),y=screenY();
        return new RectF(x+r.left*s,y+r.top*s,x+r.right*s,y+r.bottom*s);
    }
    RectF frame() {return screen(box);}
    private static float limit(float n,float a,float b) {
        return Math.max(Math.min(a,b),Math.min(n,Math.max(a,b)));
    }
    private void place(float x,float y) {
        origin.set(limit(x,box.left,box.right-image.getWidth()*zoom()),
                limit(y,box.top,box.bottom-image.getHeight()*zoom()));
        invalidate();
        if(sample!=null)sample.invalidate();
    }
    private void transform(int value,float x,float y,float photoX,float photoY) {
        percent=Math.max(5,Math.min(800,value));
        place(x-photoX*zoom(),y-photoY*zoom());
        if(changed!=null)changed.accept(percent);
    }
    void setZoom(int value) {
        RectF r=region();
        transform(value,box.centerX(),box.centerY(),r.centerX(),r.centerY());
    }
    void center(boolean fit) {
        int w=image.getWidth(),h=image.getHeight();
        box.set(crop(w,h,aspect,1,.5f,.5f));
        int value=fit?(int)Math.floor(100*Math.min(box.width()/w,box.height()/h)):100;
        transform(value,w/2f,h/2f,w/2f,h/2f);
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

    static Bitmap result(Bitmap image,RectF r,float aspect) {
        // Custom shapes fit inside their destination without losing another strip of pixels.
        float width=Math.max(r.width(),r.height()*aspect),height=width/aspect;
        float s=Math.min(1,1600/Math.max(width,height));
        int w=Math.max(1,Math.round(width*s)),h=Math.max(1,Math.round(height*s));
        Bitmap output=Bitmap.createBitmap(w,h,Bitmap.Config.ARGB_8888);
        Canvas canvas=new Canvas(output);
        new PictureStyle().paint(canvas,image,r,new RectF(0,0,w,h));
        return output;
    }

    @Override protected void onDraw(Canvas canvas) {
        RectF f=frame();
        paint.setColor(Color.WHITE);
        paint.setStyle(Paint.Style.FILL);
        RectF photo=new RectF(origin.x,origin.y,origin.x+image.getWidth()*zoom(),origin.y+image.getHeight()*zoom());
        canvas.drawBitmap(image,null,screen(photo),paint);
        canvas.drawColor(0xaf000000);
        render(canvas,image,region(),f,paint);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(density);
        paint.setColor(0x55ffffff);
        for(int i=1;i<=2;i++) {
            float a=f.left+f.width()*i/3,b=f.top+f.height()*i/3;
            canvas.drawLine(a,f.top,a,f.bottom,paint);
            canvas.drawLine(f.left,b,f.right,b,paint);
        }
        paint.setColor(0xddffffff);
        canvas.drawRect(f,paint);
        float cx=f.centerX(),cy=f.centerY();
        float hx=Math.min(17*density,f.width()*.12f),hy=Math.min(17*density,f.height()*.12f);
        paint.setStrokeCap(Paint.Cap.SQUARE);
        for(int pass=0;pass<2;pass++) {
            paint.setColor(pass==0?0x99000000:Color.WHITE);
            paint.setStrokeWidth((pass==0?5:3)*density);
            for(float x:new float[]{f.left,f.right}) {
                canvas.drawLine(x,cy-hy,x,cy+hy,paint);
                for(float y:new float[]{f.top,f.bottom}) {
                    canvas.drawLine(x,y,x+(x<cx?hx:-hx),y,paint);
                    canvas.drawLine(x,y,x,y+(y<cy?hy:-hy),paint);
                }
            }
            for(float y:new float[]{f.top,f.bottom})canvas.drawLine(cx-hx,y,cx+hx,y,paint);
        }
        paint.setStrokeCap(Paint.Cap.BUTT);
    }

    private int hit(float x,float y) {
        RectF f=frame();
        float slop=20*density;
        if(x<f.left-slop || x>f.right+slop || y<f.top-slop || y>f.bottom+slop)return NEW;
        int edges=0;
        if(Math.abs(x-f.centerX())>=f.width()*.2f) {
            if(x<f.centerX() && Math.abs(x-f.left)<=slop)edges|=LEFT;
            if(x>=f.centerX() && Math.abs(x-f.right)<=slop)edges|=RIGHT;
        }
        if(Math.abs(y-f.centerY())>=f.height()*.2f) {
            if(y<f.centerY() && Math.abs(y-f.top)<=slop)edges|=TOP;
            if(y>=f.centerY() && Math.abs(y-f.bottom)<=slop)edges|=BOTTOM;
        }
        return edges==0?MOVE:edges;
    }

    private void drag(float x,float y) {
        float s=scaleFactor(),dx=(x-startX)/s,dy=(y-startY)/s;
        float w=image.getWidth(),h=image.getHeight();
        float minW=Math.min(48*density/s,initial.width()),minH=Math.min(48*density/s,initial.height());
        if(mode==MOVE) {
            float left=initial.width()<=w*zoom()?limit(initial.left+dx,0,w-initial.width()):initial.left;
            float top=initial.height()<=h*zoom()?limit(initial.top+dy,0,h-initial.height()):initial.top;
            box.set(initial);
            box.offsetTo(left,top);
            place(oldOrigin.x+(initial.width()>w*zoom()?dx:0),oldOrigin.y+(initial.height()>h*zoom()?dy:0));
            return;
        }
        if(mode==NEW) {
            float ax=limit((startX-screenX())/s,0,w),ay=limit((startY-screenY())/s,0,h);
            float px=limit((x-screenX())/s,0,w),py=limit((y-screenY())/s,0,h);
            if(Math.abs(px-ax)<minW || Math.abs(py-ay)<minH)return;
            box.set(Math.min(ax,px),Math.min(ay,py),Math.max(ax,px),Math.max(ay,py));
        } else {
            box.set(initial);
            if((mode&LEFT)!=0)box.left=limit(initial.left+dx,0,initial.right-minW);
            if((mode&RIGHT)!=0)box.right=limit(initial.right+dx,initial.left+minW,w);
            if((mode&TOP)!=0)box.top=limit(initial.top+dy,0,initial.bottom-minH);
            if((mode&BOTTOM)!=0)box.bottom=limit(initial.bottom+dy,initial.top+minH,h);
        }
        place(oldOrigin.x,oldOrigin.y);
    }

    private void pinch(MotionEvent e,boolean begin) {
        float x=e.getX(0),y=e.getY(0),a=e.getX(1),b=e.getY(1);
        float distance=(float)Math.hypot(x-a,y-b);
        float cx=((x+a)/2-screenX())/scaleFactor(),cy=((y+b)/2-screenY())/scaleFactor();
        if(begin) {
            startPercent=percent;
            span=Math.max(1,distance);
            focusX=(cx-origin.x)/zoom();
            focusY=(cy-origin.y)/zoom();
        } else if(span>0) {
            transform(Math.round(startPercent*distance/span),cx,cy,focusX,focusY);
        }
    }

    @Override public boolean onTouchEvent(MotionEvent e) {
        switch(e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                if(getParent()!=null)getParent().requestDisallowInterceptTouchEvent(true);
                startX=e.getX();startY=e.getY();
                initial.set(box);
                oldOrigin.set(origin.x,origin.y);
                mode=hit(startX,startY);
                span=0;
                break;
            case MotionEvent.ACTION_POINTER_DOWN:
                mode=0;
                if(e.getPointerCount()==2)pinch(e,true);
                else span=0;
                break;
            case MotionEvent.ACTION_MOVE:
                if(e.getPointerCount()==2)pinch(e,false);
                else if(e.getPointerCount()==1 && mode!=0)drag(e.getX(),e.getY());
                break;
            case MotionEvent.ACTION_POINTER_UP:
                // Lifting a finger must not resume an old edge drag.
                mode=0;span=0;
                break;
            case MotionEvent.ACTION_CANCEL:
            case MotionEvent.ACTION_UP:
                mode=0;span=0;
                if(getParent()!=null)getParent().requestDisallowInterceptTouchEvent(false);
                break;
        }
        return true;
    }

    private void all() {
        box.set(0,0,image.getWidth(),image.getHeight());
        transform(100,0,0,0,0);
    }
    static void edit(MainActivity app,Bitmap source,float aspect,String key,boolean current,
                     PictureStyle options,Consumer<RectF> save) {
        PictureCrop preview=new PictureCrop(app,source,aspect);
        LinearLayout body=app.column();
        body.setPadding(app.dp(14),app.dp(4),app.dp(14),app.dp(8));
        ScrollView scroll=new ScrollView(app);
        scroll.addView(body);
        int screen=app.getResources().getConfiguration().screenHeightDp;
        if(!current) {
            int height=Math.max(150,Math.min(340,screen/3));
            body.addView(preview,new LinearLayout.LayoutParams(-1,app.dp(height)));
            TextView note=app.text("",13,app.INK);
            body.addView(note,app.spaced(6));
            preview.changed=value->note.setText(value+"%  ·  拖动白边裁剪，双指缩放或移动");
            preview.all();
        }
        String caption=key.equals("home")?"开始解压":key.equals("library")?"游戏资源库":"";
        body.addView(app.text("实时预览",13,app.MUTED),app.spaced(8));
        View sample=new View(app) {
            final Paint text=new Paint(Paint.ANTI_ALIAS_FLAG);
            @Override protected void onDraw(Canvas canvas) {
                float w=Math.min(getWidth(),getHeight()*aspect),h=w/aspect;
                float x=(getWidth()-w)/2,y=(getHeight()-h)/2;
                RectF target=new RectF(x,y,x+w,y+h);
                options.paint(canvas,source,current?options.region(source):preview.region(),target);
                if(!caption.isEmpty()) {
                    text.setShader(PictureStyle.shade(x,x+w));
                    canvas.drawRect(target,text);
                    text.setShader(null);text.setColor(Color.WHITE);
                    text.setTextSize(Math.min(app.dp(16),Math.min(h/4,w/7)));
                    canvas.drawText(caption,x+w*.06f,y+h*.55f,text);
                } else if(key.equals("wall")) {
                    text.setColor((app.CANVAS&0xffffff)|0x52000000);
                    canvas.drawRect(target,text);
                }
            }
        };
        sample.setContentDescription("图片显示效果");
        preview.sample=sample;
        body.addView(sample,new LinearLayout.LayoutParams(-1,app.dp(current?Math.min(260,screen/3):124)));
        Spinner modes=new Spinner(app);
        modes.setContentDescription("显示模式");
        ArrayAdapter<String> adapter=new ArrayAdapter<>(app,android.R.layout.simple_spinner_dropdown_item,PictureStyle.NAMES);
        modes.setAdapter(adapter);
        modes.setSelection(options.mode);
        body.addView(modes,new LinearLayout.LayoutParams(-1,app.dp(48)));
        TextView tip=app.text("",13,app.MUTED);
        body.addView(tip);
        SeekBar blur=new SeekBar(app),light=new SeekBar(app);
        TextView blurNote=app.text("",13,app.INK),lightNote=app.text("",13,app.INK);
        CheckBox soft=new CheckBox(app);
        soft.setText("边缘柔化");soft.setTextColor(app.INK);soft.setChecked(options.soft);
        blur.setContentDescription("模糊程度");light.setContentDescription("背景亮度");
        blur.setProgress(options.blur);light.setProgress(options.light);
        body.addView(blurNote);body.addView(blur,new LinearLayout.LayoutParams(-1,app.dp(40)));
        body.addView(lightNote);body.addView(light,new LinearLayout.LayoutParams(-1,app.dp(40)));
        body.addView(soft);
        Runnable refresh=()->{
            options.mode=Math.max(0,modes.getSelectedItemPosition());
            options.blur=blur.getProgress();options.light=light.getProgress();options.soft=soft.isChecked();
            int ext=options.mode==0 || options.mode==2?VISIBLE:GONE;
            tip.setText(new String[]{"保留选区，用模糊的画面填满空白。","铺满整个区域，超出部分会裁掉。","用图片边缘的颜色填充空白。","完整保留选区，空白处显示深色边。"}[options.mode]);
            soft.setVisibility(ext);light.setVisibility(ext);lightNote.setVisibility(ext);
            blur.setVisibility(options.mode==0?VISIBLE:GONE);blurNote.setVisibility(blur.getVisibility());
            blurNote.setText("模糊程度   "+options.blur+"%");
            lightNote.setText("背景亮度   "+options.light+"%");
            sample.invalidate();
        };
        modes.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener(){
            public void onItemSelected(AdapterView<?> v,View row,int i,long id) {refresh.run();}
            public void onNothingSelected(AdapterView<?> v) {}
        });
        SeekBar.OnSeekBarChangeListener listener=new SeekBar.OnSeekBarChangeListener(){
            public void onProgressChanged(SeekBar bar,int value,boolean user) {refresh.run();}
            public void onStartTrackingTouch(SeekBar bar) {}
            public void onStopTrackingTouch(SeekBar bar) {}
        };
        blur.setOnSeekBarChangeListener(listener);light.setOnSeekBarChangeListener(listener);
        soft.setOnCheckedChangeListener((v,checked)->refresh.run());
        refresh.run();
        AlertDialog.Builder builder=new AlertDialog.Builder(app).setTitle(current?"调整当前图片":"调整图片").setView(scroll)
                .setNegativeButton("取消",null)
                .setPositiveButton("应用图片",(d,i)->{
                    refresh.run();
                    save.accept(current?options.region(source):preview.region());
                });
        if(!current) {
            Button reset=app.button("重置选框",false);
            reset.setOnClickListener(v->preview.center(false));
            body.addView(reset);
            builder.setNeutralButton("显示全图",null);
        }
        AlertDialog dialog=builder.show();
        if(!current)dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener(v->preview.all());
    }
}
