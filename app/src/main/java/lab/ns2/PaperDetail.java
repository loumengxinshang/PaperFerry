package lab.ns2;

import android.graphics.*;
import android.os.SystemClock;
import java.util.*;
import java.util.concurrent.Future;
import static lab.ns2.Reading.*;

/** Only stores pixels for the current viewport. A detail pass never plans a
 * new group, takes a ticket from ReaderSession or commits a position. */
final class PaperDetail {
    static final int SETTLE=350;
    final Paper paper;
    final NativeReader reader;
    final RectF window=new RectF(),sample=new RectF();
    final RectF outline=new RectF(),visible=new RectF();
    final Paint ink=new Paint(Paint.ANTI_ALIAS_FLAG);
    private Future<?> pending;
    private long token;
    private final Runnable sharpen=this::render;
    private final Runnable fade=this::fadeMap;
    long until;
    float opacity;
    boolean finger;
    List<Patch> layer=Collections.emptyList(),magnified=Collections.emptyList();
    PaperDetail(Paper p){paper=p;reader=p.r;}
    static final class Patch {
        final RectF dest;
        final int page;
        final double x1,y1,x2,y2;
        int edge;
        Bitmap bitmap;
        Patch(int n,RectF d,int pixels,double left,double top,double right,double bottom){
            page=n;dest=d;edge=pixels;x1=left;y1=top;x2=right;y2=bottom;
        }
    }
    void cancel(){
        token++;reader.ui.removeCallbacks(sharpen);
        if(pending!=null)pending.cancel(true);
        pending=null;
    }
    void clear(){
        cancel();clearMap();
        layer=magnified=Collections.emptyList();
    }
    void clearMap(){
        reader.ui.removeCallbacks(fade);
        if(opacity!=0){opacity=0;paper.invalidate();}
    }
    void showMap(){
        if(reader.prefs.optInt("minimap")!=0||paper.temporary||reader.showing||reader.paused)return;
        opacity=1;until=SystemClock.uptimeMillis()+1000;
        reader.ui.removeCallbacks(fade);reader.ui.postDelayed(fade,1000);
    }
    private void fadeMap(){
        opacity=reader.motion?(float)clamp(1-(SystemClock.uptimeMillis()-until)/180.0,0,1):0;
        paper.invalidate();
        if(opacity>0)reader.ui.postDelayed(fade,16);
    }
    private boolean active(){
        return !reader.disposed&&!reader.paused&&!reader.showing&&!reader.preparing&&!reader.conflictOpen&&
                reader.sheet==null&&reader.cropPanel==null&&reader.live()&&paper.frame!=null&&!paper.loading&&
                paper.getWidth()>0&&paper.getHeight()>0&&paper.scroller.isFinished();
    }
    void schedule(){
        cancel();if(active())reader.ui.postDelayed(sharpen,SETTLE);
    }
    void changed(boolean map){
        layer=magnified=Collections.emptyList();
        if(map)showMap();
        schedule();paper.invalidate();
    }
    private void render(){
        if(!active()||paper.afterDraw!=null)return;
        Paper.Frame frame=paper.frame;
        Catalog.Volume vol=reader.library.index.volumes.get(frame.plan.optString("vol"));
        if(vol==null||!vol.stamp.equals(frame.plan.optString("stamp")))return;
        boolean lens=paper.temporary;
        if(!lens&&!layer.isEmpty())return;
        float multiplier=lens?paper.holdScale:1;
        ArrayList<Patch> work=new ArrayList<>();
        float factor=new float[]{1.18f,.85f,1.65f,1}[frame.prefs.optInt("quality")];
        double estimate=0;
        for(Paper.Leaf leaf:frame.leaves){
            RectF a=leaf.dest,box=new RectF(a);
            if(!box.intersect(0,0,paper.getWidth(),paper.getHeight())||lens&&!box.intersect(sample)
                    ||box.width()<2||box.height()<2)continue;
            int bw=leaf.b.getWidth(),bh=leaf.b.getHeight();
            if(!vol.pdf&&bw>=vol.entry(leaf.page).width*.97)continue;
            Rect crop=leaf.crop;
            double u=crop==null?0:crop.left/(double)bw,v=crop==null?leaf.from:crop.top/(double)bh;
            double sx=(crop==null?1:crop.width()/(double)bw)/a.width();
            double sy=(crop==null?leaf.to-leaf.from:crop.height()/(double)bh)/a.height();
            double x1=clamp(u+(box.left-a.left)*sx,0,1),x2=clamp(u+(box.right-a.left)*sx,0,1);
            double y1=clamp(v+(box.top-a.top)*sy,0,1),y2=clamp(v+(box.bottom-a.top)*sy,0,1);
            if(x2<=x1||y2<=y1)continue;
            int edge=(int)Math.ceil(multiplier*Math.max(box.width(),box.height()));
            Render spec=new Render(leaf.page,edge,frame.prefs,x1,y1,x2,y2);
            double sourcePixels=Math.max((x2-x1)*bw,(y2-y1)*bh/(leaf.to-leaf.from));
            double wanted=Math.min(spec.edge,Math.sqrt(2100000.0/(box.width()*box.height()))*Math.max(box.width(),box.height()));
            if(wanted<=sourcePixels*1.12)continue;
            estimate+=box.width()*box.height()*multiplier*multiplier*factor*factor;
            work.add(new Patch(leaf.page,box,edge,x1,y1,x2,y2));
            if(work.size()>8)return;
        }
        if(work.isEmpty())return;
        if(estimate>3300000)for(Patch area:work)area.edge=Math.max(1,(int)(area.edge*Math.sqrt(3300000/estimate)));
        long ticket=++token;
        pending=reader.store.reads.submit(()->{
            try{
                for(Patch area:work){
                    if(Thread.currentThread().isInterrupted()){discard(work);return;}
                    Render spec=new Render(area.page,area.edge,frame.prefs,area.x1,area.y1,area.x2,area.y2);
                    area.bitmap=reader.store.renderer.bitmap(vol,spec);
                }
                reader.ui.post(()->{
                    if(ticket!=token||paper.frame!=frame||lens!=paper.temporary||!active()){
                        discard(work);return;
                    }
                    pending=null;
                    if(lens)magnified=work;else layer=work;
                    paper.invalidate();
                });
            }catch(Exception|OutOfMemoryError ignored){
                discard(work);
                reader.ui.post(()->{if(ticket==token)pending=null;});
            }
        });
    }
    static void discard(List<Patch> work){
        for(Patch p:work)if(p.bitmap!=null)p.bitmap.recycle();
    }
    void drawLayer(Canvas canvas,List<Patch> items){
        for(Patch item:items)canvas.drawBitmap(item.bitmap,null,item.dest,paper.paint);
    }
    void move(float x,float y){
        if(!paper.temporary)return;
        float w=paper.getWidth(),h=paper.getHeight();
        float width=w/paper.holdScale,height=h/paper.holdScale;
        float l=(float)clamp(x-width/2,0,w-width),t=(float)clamp(y-height/2,0,h-height);
        if(!sample.isEmpty()&&sample.left==l&&sample.top==t&&window.width()==w&&window.height()==h)return;
        paper.holdX=l+width/2;paper.holdY=t+height/2;
        window.set(0,0,w,h);
        sample.set(l,t,l+width,t+height);
        magnified=Collections.emptyList();
        schedule();paper.invalidate();
    }
    void endLens(){
        sample.setEmpty();
        magnified=Collections.emptyList();
        cancel();paper.invalidate();
        if(layer.isEmpty())schedule();
    }
    void drawLens(Canvas c){
        int save=c.save();
        c.clipRect(window);
        c.scale(paper.holdScale,paper.holdScale);
        c.translate(-sample.left,-sample.top);
        paper.drawPages(c);drawLayer(c,magnified);
        c.restoreToCount(save);
    }
    void drawMap(Canvas c){
        if(opacity<=0||paper.drawW<=0||paper.drawH<=0)return;
        float width=paper.getWidth(),height=paper.getHeight(),w=paper.drawW,h=paper.drawH;
        float scale=Math.min(Math.min(width*.17f,reader.dp(98))/w,Math.min(height*.22f,reader.dp(114))/h);
        float left=reader.dp(16),bottom=height-reader.dp(22);
        float ww=Math.max(reader.dp(10),w*scale),hh=Math.max(reader.dp(8),h*scale);
        float vw=Math.max(reader.dp(2),ww*Math.min(1,width/w)),vh=Math.max(reader.dp(2),hh*Math.min(1,height/h));
        float x=left+(float)clamp(-paper.left/w*ww,0,ww-vw);
        float y=bottom-hh+(float)clamp(-paper.top/h*hh,0,hh-vh);
        outline.set(left,bottom-hh,left+ww,bottom);visible.set(x,y,x+vw,y+vh);
        ink.setStyle(Paint.Style.FILL);ink.setColor(0xff071617);ink.setAlpha((int)(156*opacity));
        c.drawRect(outline,ink);
        ink.setColor(0xff75ead0);ink.setAlpha((int)(85*opacity));c.drawRect(visible,ink);
        ink.setStyle(Paint.Style.STROKE);ink.setStrokeWidth(reader.dp(1));ink.setColor(Color.WHITE);
        ink.setAlpha((int)(173*opacity));c.drawRect(outline,ink);
        ink.setColor(0xff95f3d8);ink.setStrokeWidth(reader.dp(1.5f));ink.setAlpha((int)(255*opacity));c.drawRect(visible,ink);
    }
}
