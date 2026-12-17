package lab.ns2;

import android.graphics.*;
import android.view.*;
import android.widget.*;
import java.util.*;
import org.json.*;
import static lab.ns2.Reading.*;
import static lab.ns2.Records.obj;

/** Live, reversible viewport edit. Only the currently drawn bitmaps are touched. */
final class CropPanel extends Ui {
    final NativeReader host;
    final Paper paper;
    final Paper.Frame frame;
    final FrameLayout overlay;
    final ArrayList<Rect> before=new ArrayList<>();
    final JSONObject fields=obj();
    final String[] sides={"left","top","right","bottom"};
    final String[] labels={"左","上","右","下"};
    final TextView[] choices=new TextView[4];
    final TextView mode,apply;
    final SeekBar percent;
    final float zoom,dx,dy;
    int edge,serial;
    boolean writing,waiting;
    CropPanel(NativeReader r){
        super(r.a);
        host=r;paper=r.paper;frame=paper.frame;
        zoom=paper.zoom;dx=paper.dx;dy=paper.dy;
        for(Paper.Leaf leaf:frame.leaves)before.add(new Rect(leaf.crop));
        put(fields,"crop",r.prefs.optInt("crop"));
        for(String side:sides)put(fields,side,r.prefs.optInt(side));
        r.interrupt();paper.detail.clear();
        paper.zoom=1;paper.dx=paper.dy=0;
        r.folio.setVisibility(View.GONE);
        overlay=new FrameLayout(a);overlay.setClickable(true);
        LinearLayout box=group(null,false,0);
        padding(box,12,7);box.setBackground(round(0xf821292c,18));
        FrameLayout.LayoutParams p=new FrameLayout.LayoutParams(F,W,Gravity.BOTTOM);
        p.setMargins(dp(10),0,dp(10),dp(23));overlay.addView(box,p);
        LinearLayout head=group(box,true,0);
        flex(label(head,"本书白边预览",16,Color.WHITE,true));
        mode=control(head,"",()->{
            if(!writing){put(fields,"crop",(fields.optInt("crop")+1)%3);preview();}
        });
        control(head,"重置",()->{
            if(writing)return;
            for(String k:sides)put(fields,k,0);
            put(fields,"crop",0);preview();
        });
        LinearLayout row=group(box,true,0);
        for(int i=0;i<4;i++){
            int n=i;
            choices[i]=control(row,labels[i],()->{edge=n;sync();});flex(choices[i]);
        }
        LinearLayout slide=group(box,true,0);
        control(slide,"−",()->change(fields.optInt(sides[edge])-1));
        percent=new SeekBar(a);percent.setMax(25);
        slide.addView(percent,new LinearLayout.LayoutParams(0,dp(42),1));
        percent.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener(){
            @Override public void onProgressChanged(SeekBar s,int n,boolean user){if(user)change(n);}
            @Override public void onStartTrackingTouch(SeekBar s){}
            @Override public void onStopTrackingTouch(SeekBar s){}
        });
        control(slide,"＋",()->change(fields.optInt(sides[edge])+1));
        LinearLayout actions=group(box,true,0);
        flex(control(actions,"取消",()->{if(!writing)finish(false);}));
        apply=control(actions,"应用",this::save);flex(apply);
        apply.setBackground(round(0xff84edd4,12));apply.setTextColor(0xff103028);
        box.addOnLayoutChangeListener((v,l,t,right,b,ol,ot,or,ob)->{
            int h=paper.getHeight();
            if(h<=0||host.cropPanel!=this)return;
            float factor=Math.max(.28f,Math.min(.93f,(t-dp(12))/(float)h));
            paper.setPivotX(paper.getWidth()/2f);paper.setPivotY(0);
            paper.setScaleX(factor);paper.setScaleY(factor);
        });
        r.root.addView(overlay,new FrameLayout.LayoutParams(F,F));
        r.stage.requestApplyInsets();sync();paper.invalidate();
    }
    private TextView control(LinearLayout row,String text,Runnable callback){
        TextView button=link(row,text,callback);button.setTextColor(0xffb2f6df);button.setMinWidth(dp(44));
        return button;
    }
    void change(int n){
        if(writing)return;
        put(fields,"crop",2);put(fields,sides[edge],limit(n,0,25));preview();
    }
    private void sync(){
        String[] names=CHOICES.get("crop");
        mode.setText(names[fields.optInt("crop")]);
        for(int i=0;i<4;i++){
            choices[i].setText(a.getString(R.string.crop_side,labels[i],fields.optInt(sides[i])));
            choices[i].setBackground(round(i==edge?0xff335951:Color.TRANSPARENT,10));
        }
        percent.setProgress(fields.optInt(sides[edge]));
        apply.setEnabled(!waiting&&!writing);apply.setAlpha(waiting||writing?.5f:1);
    }
    void preview(){
        int version=++serial;
        waiting=fields.optInt("crop")==1;sync();
        if(waiting){
            store.reads.execute(()->{
                List<Rect> result=new ArrayList<>();
                for(Paper.Leaf leaf:frame.leaves)result.add(AndroidEngine.trim(leaf.b));
                ui.post(()->{
                    if(host.cropPanel!=this||version!=serial||paper.frame!=frame)return;
                    for(int i=0;i<result.size();i++)frame.leaves.get(i).crop.set(result.get(i));
                    waiting=false;sync();paper.invalidate();
                });
            });
            return;
        }
        for(Paper.Leaf leaf:frame.leaves){
            int w=leaf.b.getWidth(),h=leaf.b.getHeight();
            if(fields.optInt("crop")==0)leaf.crop.set(0,0,w,h);
            else leaf.crop.set(w*fields.optInt("left")/100,h*fields.optInt("top")/100,
                    w-w*fields.optInt("right")/100,h-h*fields.optInt("bottom")/100);
        }
        paper.invalidate();
    }
    void save(){
        if(writing||waiting||host.cropPanel!=this||paper.frame!=frame)return;
        writing=true;sync();
        store.submit(()->host.library.settings("phone",frame.plan.optString("book"),fields,false),err->{
            if(host.cropPanel!=this||host.disposed)return;
            writing=false;
            if(!err.isEmpty()){sync();toast(err);return;}
            merge(frame.prefs,fields);host.prefs=frame.prefs;finish(true);
        });
    }
    void finish(boolean applied){
        if(host.cropPanel!=this)return;
        serial++;host.cropPanel=null;host.root.removeView(overlay);
        paper.setScaleX(1);paper.setScaleY(1);
        if(paper.frame==frame){
            if(!applied)for(int i=0;i<before.size();i++)frame.leaves.get(i).crop.set(before.get(i));
            paper.zoom=zoom;paper.dx=dx;paper.dy=dy;paper.detail.changed(false);
        }
        host.number();
    }
}
