package lab.ns2;

import android.content.*;
import android.graphics.*;
import android.view.*;
import android.widget.OverScroller;
import java.util.*;
import java.util.concurrent.Future;
import org.json.*;
import static lab.ns2.Reading.*;

/** A single drawing pass presents an entire group. Only the active frame and
 * a cancellable replacement own decoded pixels. Never clear while loading. */
final class Paper extends View {
    final NativeReader r;
    final Paint paint=new Paint(Paint.ANTI_ALIAS_FLAG|Paint.FILTER_BITMAP_FLAG);
    final PaperDetail detail;
    Frame frame;
    Runnable afterDraw;
    float zoom=1,dx,dy,drawW,drawH,left,top;
    float x,y,downX,downY,span,startPan;
    int gesture;
    void classify(float toX,float toY){
        float horizontal=toX-downX,vertical=toY-downY;
        if(moved||Math.hypot(horizontal,vertical)<=r.dp(8))return;
        moved=true;removeCallbacks(hold);
        float limit=Math.max(0,(drawW-getWidth())/2);
        boolean canMove=horizontal>0?startPan<limit-1:startPan>-limit+1;
        gesture=!strip()&&!canMove&&Math.abs(horizontal)>Math.abs(vertical)*1.25?(horizontal>0?1:-1):0;
    }
    boolean moved,pinch,temporary,dirty,contact,anchor;
    float holdX,holdY,holdScale=1;
    VelocityTracker velocity;
    final OverScroller scroller;
    long ribbonToken;
    Future<?> pending;
    double targetTop;
    float targetZoom=1,targetPan;
    boolean loading;
    final Runnable hold=this::temporary;
    final Runnable save=this::saveStrip;
    Paper(Context context){
        super(context);r=((ReaderActivity)context).reader;scroller=new OverScroller(context);detail=new PaperDetail(this);
        setFocusable(true);setContentDescription("漫画正文，轻点中央显示工具栏，长按中央临时放大，拖动平移，松开恢复");
        setBackgroundColor(Color.BLACK);
    }
    @Override protected void onSizeChanged(int w,int h,int oldW,int oldH){
        super.onSizeChanged(w,h,oldW,oldH);
        if(w>0&&h>0&&oldW>0&&oldH>0&&r!=null&&frame!=null){
            if(!strip()&&!anchor){
                // Preserve the viewport's relative location across changes in
                // the logical stage, including the extremes of a width-fit page.
                float mx=Math.max(0,(drawW-oldW)/2),my=Math.max(0,(drawH-oldH)/2);
                float fx=mx>.1f?dx/mx:-1,fy=my>.1f?dy/my:1;
                geometry();dx=fx*Math.max(0,(drawW-w)/2);dy=fy*Math.max(0,(drawH-h)/2);
            }
            detail.clear();
            if(w!=r.plannedWidth||h!=r.plannedHeight)r.rotation();
        }
    }
    static final class Leaf {
        final Bitmap b;
        final Rect crop;
        final int page,slice;
        final double start,end;
        final RectF dest=new RectF();
        double from,to=1;
        Leaf(Bitmap b,Rect crop,int p,int slice,double start,double end){
            this.b=b;this.crop=crop;page=p;this.slice=slice;this.start=start;this.end=end;
        }
    }
    static final class Frame {
        final ArrayList<Leaf> leaves=new ArrayList<>();
        final JSONObject plan,prefs;
        final Ribbon ribbon;
        double top;
        float zoom=1,pan;
        Frame(JSONObject data){
            plan=data;prefs=object(data,"prefs");
            ribbon=data.optBoolean("strip")?new Ribbon(array(data,"ratios")):null;
        }
        // Only unpresented, unshared candidates can be recycled synchronously.
        void discard(){discardExcept(null);}
        void discardExcept(Frame visible){
            for(Leaf leaf:leaves)if(visible==null||!visible.leaves.contains(leaf))leaf.b.recycle();
            leaves.clear();
        }
    }
    Frame build(JSONObject data,int width,int height,int pixels)throws Exception{
        Frame next=new Frame(data);
        Catalog.Volume volume=r.library.volume(data.optString("vol"));
        require(volume.stamp.equals(data.optString("stamp")),"卷册已更新，请返回书架刷新");
        if(next.ribbon!=null){
            next.top=next.ribbon.position(data.optInt("page"),data.optDouble("y",0),(double)height/width);
            try{fill(next,null,width,height);return next;}
            catch(Exception e){next.discard();throw e;}
        }
        JSONArray pages=array(data,"pages");
        try{
            for(int i=0;i<pages.length();i++){
                int index=next.prefs.optInt("order")==0?pages.length()-1-i:i;
                JSONObject spec=pages.optJSONObject(index);
                int p=spec.optInt("page");
                double aspect=spec.optDouble("w",1)/Math.max(1,spec.optDouble("h",1));
                double available=width/(double)pages.length();
                int fit=Reading.fit(next.prefs);
                double h=fit==3?available/aspect:fit==2?height:Math.min(height,available/aspect);
                int edge=(int)Math.ceil(Math.min(pixels*1.55,Math.max(h,h*aspect)));
                Bitmap b=r.store.renderer.bitmap(volume,new Render(p,Math.max(96,edge),next.prefs,0,1));
                Rect source=new Rect(0,0,b.getWidth(),b.getHeight());
                if(next.prefs.optInt("crop")==1)source=AndroidEngine.trim(b);
                if(next.prefs.optInt("crop")==2){
                    source.left=b.getWidth()*next.prefs.optInt("left")/100;source.top=b.getHeight()*next.prefs.optInt("top")/100;
                    source.right-=b.getWidth()*next.prefs.optInt("right")/100;source.bottom-=b.getHeight()*next.prefs.optInt("bottom")/100;
                }
                next.leaves.add(new Leaf(b,source,p,0,0,0));
            }
            return next;
        }catch(Exception error){next.discard();throw error;}
    }
    private void fill(Frame next,Frame current,int width,int height)throws Exception{
        Ribbon line=next.ribbon;
        int first=line.page(next.top);
        double end=Math.min(line.length(),next.top+height/(double)(width*next.zoom));
        Catalog.Volume v=r.library.volume(next.plan.optString("vol"));
        require(v.stamp.equals(next.plan.optString("stamp")),"条漫已更新，请返回书架刷新");
        for(int page=first;page<line.points.length&&line.points[page-1]<end;page++){
            double pos=line.points[page-1],ratio=line.points[page]-pos;
            int steps=Math.max(1,(int)Math.ceil(ratio/1.6));
            int start=Math.max(0,(int)((next.top-pos)/ratio*steps));
            for(int k=start;k<steps;k++){
                double a=pos+ratio*k/steps,b=pos+ratio*(k+1)/steps;
                if(a>=end)break;
                if(b<=next.top)continue;
                Leaf same=null;
                if(current!=null){
                    for(Leaf leaf:current.leaves)if(leaf.page==page&&leaf.slice==k){
                        same=leaf;break;
                    }
                }
                if(same!=null)next.leaves.add(same);
                else{
                    int edge=(int)Math.min(4096,width*Math.max(1,b-a));
                    Bitmap bitmap=r.store.renderer.bitmap(v,new Render(page,edge,next.prefs,(double)k/steps,(double)(k+1)/steps));
                    Leaf slice=new Leaf(bitmap,null,page,k,a,b);slice.from=(double)k/steps;slice.to=(double)(k+1)/steps;
                    next.leaves.add(slice);
                }
                if(Thread.currentThread().isInterrupted())throw new java.io.InterruptedIOException();
            }
        }
    }
    void install(Frame next,boolean refresh,Runnable displayed){
        stop();cancelRibbon();detail.clear();dirty=false;
        Frame prior=frame;
        boolean sameBook=prior!=null&&prior.ribbon==null&&next.ribbon==null&&
                prior.plan.optString("book").equals(next.plan.optString("book"));
        boolean samePage=sameBook&&refresh&&prior.plan.optString("vol").equals(next.plan.optString("vol"))&&
                prior.plan.optInt("page")==next.plan.optInt("page");
        if(!sameBook){dx=dy=0;zoom=1;}
        anchor=!samePage||Reading.fit(prior.prefs)!=Reading.fit(next.prefs);
        frame=next;
        targetTop=next.top;targetZoom=next.zoom;targetPan=next.pan;
        setBackgroundColor(next.prefs.optInt("paper")==1?0xff242526:Color.BLACK);
        afterDraw=displayed;invalidate();
    }
    void geometry(){
        Frame now=frame;
        if(now==null)return;
        if(now.ribbon!=null){
            drawW=getWidth()*now.zoom;drawH=(float)(drawW*now.ribbon.length());
            left=(getWidth()-drawW)/2+now.pan;top=(float)(-now.top*drawW);
            for(Leaf leaf:now.leaves)
                leaf.dest.set(left,Math.round((leaf.start-now.top)*drawW),left+drawW,Math.round((leaf.end-now.top)*drawW));
            return;
        }
        float proportion=0;
        for(Leaf leaf:now.leaves)proportion+=leaf.crop.width()/(float)leaf.crop.height();
        float gap=(now.leaves.size()-1)*now.prefs.optInt("gap")*2;
        float height=getHeight(),byWidth=(getWidth()-gap)/proportion;
        int fit=Reading.fit(now.prefs);
        drawH=(fit==3?byWidth:fit==2?height:Math.min(height,byWidth))*zoom;drawW=drawH*proportion+gap;
        if(anchor){
            dx=-Math.max(0,(drawW-getWidth())/2);dy=Math.max(0,(drawH-height)/2);
            anchor=false;
        }
        dx=confine(dx,drawW,getWidth());dy=confine(dy,drawH,height);
        left=(getWidth()-drawW)/2+dx;top=(height-drawH)/2+dy;
        float start=left;
        for(Leaf leaf:now.leaves){
            float right=start+drawH*leaf.crop.width()/leaf.crop.height();
            leaf.dest.set(start,top,right,top+drawH);
            start=right+gap;
        }
    }
    void drawPages(Canvas canvas){
        for(Leaf leaf:frame.leaves)canvas.drawBitmap(leaf.b,leaf.crop,leaf.dest,paint);
        detail.drawLayer(canvas,detail.layer);
    }
    @Override protected void onDraw(Canvas canvas){
        super.onDraw(canvas);
        Frame now=frame;if(now==null||now.leaves.isEmpty())return;
        geometry();
        if(temporary)detail.drawLens(canvas);else{drawPages(canvas);detail.drawMap(canvas);}
        if(afterDraw!=null){
            Runnable callback=afterDraw;afterDraw=null;
            if(now.ribbon!=null)updateStripPoint(now);
            // Time belongs to the painted book, even while a different volume is loading.
            r.painted=Records.obj("book",now.plan.optString("book"),"vol",now.plan.optString("vol"),"page",now.plan.optInt("page"),
                    "image",now.plan.optString("image"),"y",now.plan.optDouble("y",0));
            callback.run();detail.schedule();
            post(r::drain);
        }
    }
    private static float confine(float value,float length,float bound){
        float radius=Math.max(0,(length-bound)/2);return Math.max(-radius,Math.min(radius,value));
    }
    void updateStripPoint(Frame f){
        Ribbon line=f.ribbon;int p=line.page(f.top);
        put(f.plan,"page",p);put(f.plan,"y",line.offset(f.top));
        put(f.plan,"end",f.top+(double)getHeight()/(getWidth()*f.zoom)>=line.length()-.00001);
        Catalog.Volume v=r.library.index.volumes.get(f.plan.optString("vol"));
        if(v!=null&&p<=v.pages.size())put(f.plan,"image",v.entry(p).id);
    }
    boolean strip(){return frame!=null&&frame.ribbon!=null;}
    void cancelRibbon(){
        ribbonToken++;loading=false;
        if(pending!=null)pending.cancel(true);pending=null;
        removeCallbacks(save);detail.cancel();scroller.forceFinished(true);
    }
    double maxTop(){
        return strip()?Math.max(0,frame.ribbon.length()-getHeight()/(double)(getWidth()*targetZoom)):0;
    }
    double fraction(){return maxTop()>0?targetTop/maxTop():0;}
    void fraction(double value){moveTo(value*maxTop());}
    void moveTo(double top){
        if(!strip()||r.disposed||r.preparing||temporary)return;
        detail.cancel();
        targetTop=clamp(top,0,maxTop());
        if(loading)return;
        Frame previous=frame;
        Frame next=new Frame(previous.plan);
        next.top=targetTop;next.zoom=targetZoom;next.pan=targetPan;
        int w=getWidth(),h=getHeight();long ticket=++ribbonToken;
        loading=true;
        pending=r.store.reads.submit(()->{
            try{
                fill(next,previous,w,h);
                r.ui.post(()->{
                    if(ticket!=ribbonToken||r.disposed||frame!=previous){next.discardExcept(previous);return;}
                    loading=false;pending=null;frame=next;detail.changed(true);
                    afterDraw=()->{
                        if(Math.abs(next.top-previous.top)>.000001||Math.abs(next.zoom-previous.zoom)>.0001){
                            dirty=true;r.number();removeCallbacks(save);postDelayed(save,180);
                        }
                        if(Math.abs(targetTop-next.top)>.00001||targetZoom!=next.zoom||targetPan!=next.pan)post(()->{if(ticket==ribbonToken)moveTo(targetTop);});
                    };
                    invalidate();
                });
            }catch(Exception e){next.discardExcept(previous);r.ui.post(()->{
                if(ticket!=ribbonToken)return;
                loading=false;pending=null;targetTop=previous.top;targetZoom=previous.zoom;targetPan=previous.pan;
                scroller.forceFinished(true);r.message(PhoneStore.error(e)+" · 再次滑动重试",false);
            });}
        });
    }
    boolean shift(double screens,boolean smooth){
        if(!strip()||temporary)return false;
        double y=clamp(targetTop+screens*getHeight()/(double)(getWidth()*targetZoom),0,maxTop());
        if(Math.abs(y-targetTop)<.00001)return false;
        if(smooth&&r.motion){
            int from=unit(targetTop);scroller.startScroll(0,from,0,unit(y)-from,220);postInvalidateOnAnimation();
        }else moveTo(y);
        return true;
    }
    int unit(double top){return (int)Math.min(Integer.MAX_VALUE,Math.round(top*getWidth()*targetZoom));}
    @Override public void computeScroll(){
        if(strip()&&scroller.computeScrollOffset()){
            moveTo(scroller.getCurrY()/(double)(getWidth()*targetZoom));postInvalidateOnAnimation();
        }
    }
    void saveStrip(){
        if(dirty&&strip()&&r.current==frame.plan&&!r.disposed){
            dirty=false;
            if(hasPendingSave())r.commit(r.current,false,-1);
        }
    }
    void flush(){
        if(dirty){removeCallbacks(save);saveStrip();}
    }
    private boolean hasPendingSave(){return frame!=null&&frame.plan.optLong("seq")>0&&r.session!=null&&
            (!Library.samePlace(frame.plan,r.session.frame)||frame.plan.optBoolean("end")!=r.session.frame.optBoolean("end"));}
    void stop(){
        contact=false;removeCallbacks(hold);releaseHold();scroller.forceFinished(true);
        if(strip()&&loading){
            flush();cancelRibbon();targetTop=frame.top;targetZoom=frame.zoom;targetPan=frame.pan;
        }
        detail.cancel();detail.clearMap();
        if(velocity!=null){velocity.recycle();velocity=null;}
    }
    void dispose(){
        stop();cancelRibbon();detail.clear();afterDraw=null;frame=null;
    }
    void fit(){
        if(strip()){double at=targetTop;targetZoom=1;targetPan=0;moveTo(at);}
        else{zoom=1;dx=dy=0;anchor=true;geometry();detail.changed(true);}
    }
    void scale(float desired,float fx,float fy){
        if(temporary||frame==null||r.preparing)return;
        float newZoom=(float)clamp(desired,1,4);
        if(strip()){
            double at=targetTop+fy/(getWidth()*targetZoom);
            targetPan=confine((targetPan+getWidth()/2f-fx)*newZoom/targetZoom+fx-getWidth()/2f,getWidth()*newZoom,getWidth());
            targetZoom=newZoom;moveTo(at-fy/(getWidth()*targetZoom));
        }else{
            dx=(dx+getWidth()/2f-fx)*newZoom/zoom+fx-getWidth()/2f;
            dy=(dy+getHeight()/2f-fy)*newZoom/zoom+fy-getHeight()/2f;
            zoom=newZoom;geometry();detail.changed(true);
        }
    }
    void pan(float x,float y){
        if(temporary){detail.move(holdX-x/holdScale,holdY-y/holdScale);return;}
        if(frame==null||r.preparing)return;
        if(strip()){
            targetPan=confine(targetPan+x,getWidth()*targetZoom,getWidth());
            moveTo(targetTop-y/(getWidth()*targetZoom));return;
        }
        float beforeX=dx,beforeY=dy;dx+=x;dy+=y;geometry();
        if(beforeX!=dx||beforeY!=dy)detail.changed(true);
    }
    void temporary(){
        if(!moved&&!pinch)startLens(x,y,true);
    }
    void startLens(float atX,float atY,boolean finger){
        int i=r.prefs.optInt("hold",1);
        if(r.showing||frame==null||i==4||temporary||r.preparing||r.paused||r.sheet!=null||r.cropPanel!=null)return;
        if(strip()){
            flush();cancelRibbon();targetTop=frame.top;targetZoom=frame.zoom;targetPan=frame.pan;
        }
        r.stopRepeat();temporary=true;holdScale=new float[]{2,1.5f,2.5f,3}[i];
        detail.clearMap();detail.finger=finger;detail.move(atX,atY);
    }
    void releaseHold(){
        if(!temporary)return;
        r.pad.stopMotion();
        temporary=false;detail.endLens();
    }
    static float span(MotionEvent e){return Math.max(1,(float)Math.hypot(e.getX(0)-e.getX(1),e.getY(0)-e.getY(1)));}
    @Override public boolean performClick(){
        super.performClick();
        if(frame!=null)r.toolbar(!r.showing);
        return true;
    }
    @Override public boolean onTouchEvent(MotionEvent e){
        int action=e.getActionMasked(),kind=r.prefs.optInt("touch");
        float toX=e.getX(),toY=e.getY();
        if(frame==null)return true;
        if(action==MotionEvent.ACTION_DOWN){
            stop();downX=x=toX;downY=y=toY;pinch=moved=false;contact=true;startPan=dx;gesture=0;
            if(r.showing){r.toolbar(false);moved=pinch=true;return true;}
            velocity=VelocityTracker.obtain();velocity.addMovement(e);
            if(x>=getWidth()*.4f&&x<=getWidth()*.6f)postDelayed(hold,350);
        }else if(action==MotionEvent.ACTION_CANCEL){stop();detail.schedule();}
        else if(!contact)return true;
        else if(action==MotionEvent.ACTION_POINTER_DOWN&&e.getPointerCount()>=2){
            releaseHold();pinch=true;removeCallbacks(hold);span=span(e);
        }else if(action==MotionEvent.ACTION_MOVE){
            if(velocity!=null)velocity.addMovement(e);
            if(e.getPointerCount()>=2){
                float dist=span(e);
                if(span>0)scale((strip()?targetZoom:zoom)*dist/span,(toX+e.getX(1))/2,(toY+e.getY(1))/2);
                span=dist;pinch=true;
            }else if(!pinch){
                classify(toX,toY);
                if(temporary)pan(toX-x,toY-y);
                else if(moved&&gesture==0&&(strip()||zoom>1||drawW>getWidth()+1||drawH>getHeight()+1))pan(toX-x,toY-y);
            }
            x=toX;y=toY;
        }else if(action==MotionEvent.ACTION_UP){
            contact=false;removeCallbacks(hold);classify(toX,toY);
            if(temporary)releaseHold();
            else if(pinch)detail.schedule();
            else if(moved&&strip()&&velocity!=null){
                velocity.computeCurrentVelocity(1000,r.dp(4000));
                scroller.fling(0,unit(targetTop),0,(int)-velocity.getYVelocity(),0,0,0,unit(maxTop()));postInvalidateOnAnimation();
            }else if(!moved){
                float zone=toX/getWidth();
                if(zone>=.4f&&zone<=.6f||kind==1||kind==3)performClick();
                else r.physical(zone<.4f?-1:1);
            }else if(gesture*(toX-downX)>r.dp(44)
                    &&Math.abs(toX-downX)>Math.abs(toY-downY)*1.25&&kind!=2&&kind!=3)
                r.physical(toX<downX?1:-1);
            if(velocity!=null){velocity.recycle();velocity=null;}
            if(!r.showing&&!r.preparing)detail.schedule();
        }
        return true;
    }
}
