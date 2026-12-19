package lab.ns2;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.os.SystemClock;
import android.view.View;

/** Fixed-size, non-interactive part of the home service card. */
final class ConnectionStrip extends View {
    private static final String[] LABEL={"主机检测","认证响应","载入书架","建立会话"};
    private static final String[] FAILURE={"检测失败","响应失败","载入失败","会话失败"};
    private static final int CHECK=180, MOVE=270, HOLD=1800, FADE=320;
    private final Paint pen=new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Typeface medium=Typeface.create("sans-serif-medium",Typeface.NORMAL);
    private final float density,scale;
    private int accent,ink,background,warning,error;
    private boolean animate;
    private Runnable refresh;
    private ReaderHub source;
    private final Runnable update=()->{if(refresh!=null&&isAttachedToWindow()&&getWindowVisibility()==VISIBLE)refresh.run();};
    private final Runnable signal=()->post(update);
    private final Timeline timeline=new Timeline();
    private boolean proxy;
    private long waiting;
    private String description="";

    /** Coalesce fast network replies without inventing skipped proxy events. */
    static final class Timeline {
        ReaderHub.Link state;
        int active;
        long start,success=-1;
        void accept(ReaderHub.Link next,long now,boolean motion){
            if(next==state)return;
            ReaderHub.Link old=state;
            state=next;
            if(next==null||old==null||next.round!=old.round||next.done<old.done){
                active=next==null?0:next.done;start=now;success=-1;
                // A view attached to a live session should stay quiet.
                if(old==null||next==null||next.done==0)return;
                active=0;
            }
            if(!motion){
                active=next.done;
                if(active==4&&success<0)success=now;
            }else if(active>=old.done)start=now;
            advance(now);
        }
        boolean fast(){return state.done-active>1||state.done==4&&active<3;}
        int check(){return fast()?80:CHECK;}
        int move(){return fast()?105:MOVE;}
        void advance(long now){
            while(state!=null&&active<state.done){
                if((state.mask&(1<<active))!=0){
                    int duration=check()+move();
                    if(now-start<duration)break;
                    start+=duration;
                }
                if(++active==4)success=start;
            }
        }
        boolean complete(long now){return success>=0&&now-success<HOLD+FADE;}
    }

    public ConnectionStrip(Context context){
        super(context);
        density=getResources().getDisplayMetrics().density;
        scale=density*Math.min(1.2f,getResources().getConfiguration().fontScale);
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_YES);
        pen.setStrokeCap(Paint.Cap.ROUND);
    }
    void configure(Ui ui,Runnable refresh){
        this.refresh=refresh;
        accent=ui.accent;ink=ui.fg;background=ui.card;error=ui.alert;
        warning=ui.light?0xffaa690e:0xffffbf64;
        animate=ui.motion&&ValueAnimator.areAnimatorsEnabled();
    }
    boolean completing(){return timeline.state!=null&&timeline.state.done==4&&timeline.active<4;}
    void bind(ReaderHub hub,ReaderHub.Link link,boolean proxyReady){
        if(source!=hub){
            unbind();
            source=hub;
            if(hub!=null)hub.linkChanged=signal;
        }
        proxy=proxyReady;
        long now=SystemClock.uptimeMillis();
        if(timeline.state!=link)waiting=now;
        timeline.accept(link,now,animate);
        updateLabel(now);
        invalidate();
    }
    void unbind(){
        if(source!=null&&source.linkChanged==signal)source.linkChanged=null;
        source=null;removeCallbacks(update);
        timeline.accept(null,0,false);
        invalidate();
    }
    @Override protected void onDetachedFromWindow(){unbind();super.onDetachedFromWindow();}
    @Override protected void onWindowVisibilityChanged(int visibility){
        super.onWindowVisibilityChanged(visibility);
        if(visibility!=VISIBLE)unbind();
        else if(isAttachedToWindow())post(update);
    }
    private void updateLabel(long now){
        ReaderHub.Link link=timeline.state;
        String text="";
        if(link!=null){
            if(link.done==4)text=timeline.complete(now)?"连接成功！":"";
            else if(link.failed>=0)text=FAILURE[link.failed];
            else if(!proxy&&link.done<3)text="等待直连";
            else text=LABEL[link.done];
        }
        if(!text.equals(description)){description=text;setContentDescription(text.isEmpty()?null:text);}
    }
    private static float unit(float x){return Math.max(0,Math.min(1,x));}
    private static float ease(float x){float v=1-unit(x);return 1-v*v*v;}
    private void color(int color,float opacity){
        pen.setColor(color);pen.setAlpha(Math.round(255*unit(opacity)));
    }
    private float text(Canvas canvas,String label,float y,float size,int color,float opacity,boolean bold,float reserve){
        pen.setStyle(Paint.Style.FILL);pen.setTypeface(bold?medium:Typeface.DEFAULT);
        pen.setTextSize(size*scale);
        float w=pen.measureText(label),available=Math.max(1,getWidth()-reserve);
        if(w>available){pen.setTextSize(pen.getTextSize()*available/w);w=pen.measureText(label);}
        float x=(getWidth()-w-reserve)*.5f;
        color(color,opacity);canvas.drawText(label,x,y-(pen.ascent()+pen.descent())*.5f,pen);
        return x+w;
    }
    private void mark(Canvas canvas,float x,float y,float opacity,float progress,int tint,boolean fill,boolean fail,long now){
        float r=(fill?8.1f:6.5f)*density;
        pen.setStyle(fill?Paint.Style.FILL:Paint.Style.STROKE);pen.setStrokeWidth(density*1.35f);
        color(tint,opacity*(progress>0||fail?1:.22f));canvas.drawCircle(x,y,r,pen);
        pen.setStyle(Paint.Style.STROKE);
        color(fill?background:tint,opacity);
        if(fail){
            canvas.drawLine(x,y-r*.49f,x,y+r*.1f,pen);canvas.drawPoint(x,y+r*.53f,pen);
        }else if(progress<=0){
            canvas.drawArc(x-r,y-r,x+r,y+r,animate?(now%1250)*.288f:260,102,false,pen);
        }else{
            float t=unit(progress*2.5f),q=unit((progress-.4f)/.6f);
            canvas.drawLine(x-.46f*r,y,x+(-.46f+.33f*t)*r,y+.32f*r*t,pen);
            if(q>0)canvas.drawLine(x-.13f*r,y+.32f*r,x+(-.13f+.63f*q)*r,y+(.32f-.67f*q)*r,pen);
        }
    }
    @Override protected void onDraw(Canvas canvas){
        ReaderHub.Link link=timeline.state;
        if(link==null)return;
        long now=SystemClock.uptimeMillis();
        boolean pending=completing();
        timeline.advance(now);
        if(pending&&!completing())post(update);
        float center=getHeight()*.5f,step=getHeight()/3f;
        if(timeline.active==4){
            updateLabel(now);
            if(!timeline.complete(now))return;
            long elapsed=now-timeline.success;
            float alpha=animate?Math.min(ease(elapsed/170f),unit((HOLD+FADE-elapsed)/(float)FADE)):1;
            float x=text(canvas,"连接成功！",center,15,accent,alpha,true,20*density);
            mark(canvas,x+10*density,center,alpha,1,accent,true,false,now);
            if(animate&&(elapsed<180||elapsed>=HOLD))postInvalidateOnAnimation();
            else postInvalidateDelayed(Math.max(1,(animate?HOLD:HOLD+FADE)-elapsed));
            return;
        }
        if(!proxy&&link.done<3){
            text(canvas,"等待直连",center,13,ink,.65f,false,0);return;
        }
        int active=timeline.active;
        boolean finishing=active<link.done;
        float elapsed=now-timeline.start;
        float tick=finishing?unit(elapsed/timeline.check()):0;
        float travel=finishing?ease((elapsed-timeline.check())/timeline.move()):0;
        canvas.save();
        canvas.clipRect(0,0,getWidth(),getHeight());
        for(int i=Math.max(0,active-1);i<Math.min(4,active+3);i++){
            if(i<active&&(link.mask&(1<<i))==0)continue;
            float delta=i-active-travel,dist=Math.abs(delta),strength=unit(1-dist);
            float opacity=(.50f+.50f*strength)*unit(2-dist);
            if(active==3)opacity*=1-travel;
            if(opacity<=0)continue;
            boolean failed=i==link.failed;
            boolean slow=i==link.done&&now-waiting>=10000;
            int tone=failed?error:slow?warning:accent;
            float y=center+delta*step;
            float x=text(canvas,failed?FAILURE[i]:LABEL[i],y,12.5f+1.5f*strength,
                    Ui.mix(ink,tone,strength),opacity,strength>.52f,23*density);
            if(i<=active||strength>0)
                mark(canvas,x+15*density,y,i>active?opacity*strength:opacity,i<active?1:i==active?tick:0,tone,false,failed,now);
        }
        canvas.restore();
        if(animate&&getWindowVisibility()==VISIBLE&&isShown()&&(finishing||link.failed<0)){
            if(finishing)postInvalidateOnAnimation();else postInvalidateDelayed(34);
        }
    }
}
