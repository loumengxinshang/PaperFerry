package lab.ns2;

import android.graphics.Rect;
import android.text.InputType;
import android.view.*;
import android.view.inputmethod.InputMethodManager;
import android.widget.*;
import android.widget.FrameLayout.LayoutParams;
import static android.view.View.*;

/** Reader-owned modal. The system IME may retain the physical orientation. */
final class ReaderSheet {
    final FrameLayout overlay;
    final NativeReader host;
    final LinearLayout panel,body;
    final ScrollView scroll;
    final boolean dismissible;
    boolean directory;
    EditText edit;
    ReaderSheet(NativeReader r,String title,boolean cancel){
        host=r;dismissible=cancel;
        if(r.sheet!=null)r.sheet.dismiss();
        r.interrupt();r.sheet=this;
        panel=r.group(null,false,0);panel.setClickable(true);
        overlay=new FrameLayout(r.a){
            @Override protected void onMeasure(int width,int height){
                int w=MeasureSpec.getSize(width),h=MeasureSpec.getSize(height);
                setMeasuredDimension(w,h);
                int maxW=Math.min(host.dp(directory?940:520),w-getPaddingLeft()-getPaddingRight()-host.dp(24));
                int maxH=h-getPaddingTop()-getPaddingBottom()-host.dp(24);
                panel.measure(MeasureSpec.makeMeasureSpec(Math.max(1,maxW),MeasureSpec.EXACTLY),
                        MeasureSpec.makeMeasureSpec(Math.max(1,maxH),MeasureSpec.AT_MOST));
            }
        };
        overlay.setBackgroundColor(0x8803080a);overlay.setClickable(true);
        if(cancel)overlay.setOnClickListener(v->dismiss());
        panel.setBackground(r.round(r.card,22));r.padding(panel,17,12);
        LinearLayout head=r.group(panel,true,4);
        TextView label=r.label(head,title,18,r.fg,true);r.flex(label);label.setMaxLines(2);
        label.setEllipsize(android.text.TextUtils.TruncateAt.END);
        if(cancel)r.link(head,"关闭",this::dismiss);
        body=r.group(null,false,0);
        scroll=new ScrollView(r.a);scroll.addView(body);scroll.setOverScrollMode(OVER_SCROLL_IF_CONTENT_SCROLLS);
        panel.addView(scroll,r.params(-1,-2,0));
        overlay.addView(panel,new LayoutParams(-1,-2,Gravity.CENTER));
        r.root.addView(overlay,new LayoutParams(-1,-1));r.folio.setVisibility(GONE);
        r.paper.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
        r.animate(panel);r.stage.requestApplyInsets();
    }
    void insets(Rect m){overlay.setPadding(m.left,m.top,m.right,m.bottom);}
    /** Only attach volume cards intersecting this rail, even for long series. */
    void volumes(Catalog.Volume current){
        directory=true;
        LayoutParams layout=(LayoutParams)panel.getLayoutParams();
        layout.gravity=Gravity.BOTTOM|Gravity.CENTER_HORIZONTAL;layout.bottomMargin=host.dp(12);
        panel.setLayoutParams(layout);
        panel.setBackground(host.round((host.card&0x00ffffff)|0xf6000000,22));
        java.util.List<Catalog.Volume> volumes=current.edition.volumes;
        HorizontalScrollView rail=new HorizontalScrollView(host.a);
        rail.setHorizontalScrollBarEnabled(false);rail.setOverScrollMode(OVER_SCROLL_IF_CONTENT_SCROLLS);
        int step=host.dp(107),height=host.dp(202);
        FrameLayout track=new FrameLayout(host.a);
        // HorizontalScrollView measures its child with an unrestricted width.
        // Reserve the full logical range even if only a few cards are attached.
        track.setMinimumWidth(volumes.size()*step);
        rail.addView(track,new LayoutParams(Math.max(1,volumes.size()*step),height));
        body.addView(rail,host.params(-1,height,0));
        Runnable visible=()->{
            if(host.sheet!=this||rail.getWidth()==0)return;
            int first=Math.max(0,rail.getScrollX()/step);
            int last=Math.min(volumes.size()-1,(rail.getScrollX()+rail.getWidth()-1)/step);
            for(int i=track.getChildCount()-1;i>=0;i--){
                int n=(Integer)track.getChildAt(i).getTag();
                if(n<first||n>last)track.removeViewAt(i);
            }
            for(int i=first;i<=last;i++){
                if(track.findViewWithTag(i)!=null)continue;
                Catalog.Volume v=volumes.get(i);
                boolean here=v.id.equals(current.id);
                LinearLayout item=host.group(null,false,0);item.setTag(i);item.setGravity(Gravity.CENTER_HORIZONTAL);
                host.padding(item,5,7);
                if(here)item.setBackground(host.round(host.tint,14));
                host.cover(item,v.id,1,v.caption(),85,125,null);
                host.space(item,0,6);
                TextView name=host.line(item,v.caption(),14,here?host.accent:host.fg);
                name.setGravity(Gravity.CENTER);
                String text=!v.available()?"来源不可用":v.duplicate?"重号 · "+v.order:v.gap?"前方缺卷":
                        v.number<0?v.order:Studio.place(host.library.position(v));
                TextView sub=host.line(item,text,12,host.muted);sub.setGravity(Gravity.CENTER);
                item.setSelected(here);
                item.setContentDescription(v.caption()+" · "+text+(here?" · 当前卷":""));
                host.click(item,()->{
                    if(!v.available()){host.toast("请先重新授权或定位该卷");return;}
                    dismiss();
                    Runnable open=()->host.load(host.request(v.id,0),false);
                    if(v.duplicate||v.gap){
                        ReaderSheet check=new ReaderSheet(host,"请核对卷册",true);
                        host.note(check.body,(v.duplicate?"卷号重复":"前方缺卷")+"\n"+v.name);
                        check.action("打开本卷",true,open);
                    }else open.run();
                });
                LayoutParams slot=new LayoutParams(step-host.dp(6),height);
                slot.leftMargin=i*step;track.addView(item,slot);
            }
        };
        rail.setOnScrollChangeListener((v,x,y,oldX,oldY)->visible.run());
        rail.addOnLayoutChangeListener((v,l,t,right,b,ol,ot,or,ob)->{
            if(right-l!=or-ol)rail.scrollTo(current.index*step+(step-rail.getWidth())/2,0);
            visible.run();
        });
    }
    void dismiss(){
        if(host.sheet!=this)return;
        if(edit!=null){
            InputMethodManager ime=host.a.getSystemService(InputMethodManager.class);
            if(ime!=null)ime.hideSoftInputFromWindow(edit.getWindowToken(),0);
        }
        host.sheet=null;host.root.removeView(overlay);host.number();
        host.paper.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_AUTO);
        host.paper.detail.schedule();
    }
    TextView action(String title,boolean primary,Runnable onClick){
        host.space(body,0,9);
        return host.action(body,title,primary,()->{dismiss();onClick.run();});
    }
    void list(String[] choices,int selected,Ui.Pick result){
        for(int i=0;i<choices.length;i++){
            int n=i;
            TextView row=host.label(body,choices[i],15,n==selected?host.accent:host.fg,n==selected);
            row.setMinHeight(host.dp(48));row.setGravity(Gravity.CENTER_VERTICAL);
            host.padding(row,10,11);
            host.click(row,()->{dismiss();result.choose(n);});
            if(n==selected){
                row.setBackground(host.round(host.tint,12));
                scroll.post(()->scroll.scrollTo(0,Math.max(0,row.getTop()-scroll.getHeight()/3)));
            }
        }
    }
    void input(String hint,String value,boolean numeric,Ui.Input result){
        edit=new EditText(host.a);
        edit.setHint(hint);edit.setTextSize(18);edit.setTextColor(host.fg);edit.setHintTextColor(host.muted);
        edit.setSingleLine();if(numeric)edit.setInputType(InputType.TYPE_CLASS_NUMBER);
        edit.setText(value);edit.selectAll();body.addView(edit,host.params(-1,-2,0));
        TextView ok=action("确定",true,()->result.enter(edit.getText().toString().trim()));
        edit.setOnEditorActionListener((v,k,event)->ok.performClick());
        edit.requestFocus();
    }
}
