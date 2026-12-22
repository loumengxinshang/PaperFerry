package lab.ns2;

import android.app.*;
import android.content.*;
import android.content.res.*;
import android.graphics.*;
import android.graphics.drawable.*;
import android.os.*;
import android.text.*;
import android.view.*;
import android.view.animation.*;
import android.widget.*;
import java.util.*;
import java.util.concurrent.*;
import org.json.*;
import static lab.ns2.Reading.*;
import static lab.ns2.Records.obj;

/** Shared native controls. All sizes here are dp, all text uses scaled system type. */
class Ui {
    final Activity a;
    final PhoneStore store;
    final Handler ui;
    final float density;
    int bg,card,soft,fg,muted,accent,tint,onAccent,nav,alert;
    boolean light,motion=true,haptics=true,dynamic=true;
    final int F=-1,W=-2;
    Ui(Activity context){
        a=context;store=PhoneStore.get(a);ui=store.main;
        density=a.getResources().getDisplayMetrics().density;
        theme();
    }
    void theme(){
        JSONObject p=store.library==null?obj("theme",2):store.library.prefs("phone","");
        boolean daylight=(a.getResources().getConfiguration().uiMode&Configuration.UI_MODE_NIGHT_MASK)!=Configuration.UI_MODE_NIGHT_YES;
        light=p.optInt("theme")==1||p.optInt("theme")==2&&daylight;
        motion=p.optInt("motion")==0;haptics=p.optInt("haptic")==0;dynamic=p.optInt("color")==0;
        bg=light?0xfff3f6f5:0xff101516;
        card=light?0xffffffff:0xff1b2224;
        soft=light?0xffe8eeed:0xff242e30;
        fg=light?0xff142324:0xfff0f6f5;
        muted=light?0xff58696b:0xffa3b4b6;
        accent=light?0xff007863:0xff76e9cb;
        onAccent=light?Color.WHITE:0xff092921;
        tint=light?0xffd6f2e9:0xff1c4039;
        nav=light?0xfffcfdfc:0xff151c1d;
        alert=light?0xffb14b30:0xffffb298;
    }
    boolean live(){return !a.isFinishing()&&!a.isDestroyed();}
    int dp(float d){return Math.round(d*density);}
    int width(){return a.getResources().getConfiguration().screenWidthDp;}
    void toast(String t){if(live())Toast.makeText(a,t,Toast.LENGTH_SHORT).show();}
    static int mix(int color,int other,float weight){
        return Color.rgb(Math.round(Color.red(color)*(1-weight)+Color.red(other)*weight),
                Math.round(Color.green(color)*(1-weight)+Color.green(other)*weight),
                Math.round(Color.blue(color)*(1-weight)+Color.blue(other)*weight));
    }
    void bars(View root){
        Window w=a.getWindow();
        if(Build.VERSION.SDK_INT>=30){
            w.setDecorFitsSystemWindows(false);
            WindowInsetsController ctl=w.getInsetsController();
            int mask=WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS|WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS;
            if(ctl!=null)ctl.setSystemBarsAppearance(light?mask:0,mask);
            root.setOnApplyWindowInsetsListener((v,i)->{
                Insets m=i.getInsets(WindowInsets.Type.systemBars()|WindowInsets.Type.displayCutout()|WindowInsets.Type.ime());
                v.setPadding(m.left,m.top,m.right,m.bottom);return i;
            });
        }else{
            w.setStatusBarColor(bg);w.setNavigationBarColor(nav);
            w.getDecorView().setSystemUiVisibility(light?View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR|View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR:0);
        }
        root.requestApplyInsets();
    }
    GradientDrawable round(int color,int radius){
        GradientDrawable g=new GradientDrawable();g.setColor(color);g.setCornerRadius(dp(radius));return g;
    }
    GradientDrawable wash(int start,int end,int radius){
        GradientDrawable g=new GradientDrawable(GradientDrawable.Orientation.TL_BR,new int[]{start,end});
        g.setCornerRadius(dp(radius));return g;
    }
    void padding(View v,int x,int y){v.setPadding(dp(x),dp(y),dp(x),dp(y));}
    LinearLayout.LayoutParams params(int w,int h,int gap){
        LinearLayout.LayoutParams p=new LinearLayout.LayoutParams(w,h);p.bottomMargin=dp(gap);return p;
    }
    LinearLayout group(LinearLayout parent,boolean row,int gap){
        LinearLayout l=new LinearLayout(a);l.setOrientation(row?LinearLayout.HORIZONTAL:LinearLayout.VERTICAL);
        if(row)l.setGravity(Gravity.CENTER_VERTICAL);
        if(parent!=null)parent.addView(l,params(F,W,gap));return l;
    }
    LinearLayout tile(LinearLayout parent){
        LinearLayout box=group(parent,false,12);box.setBackground(round(card,20));padding(box,16,14);return box;
    }
    void space(LinearLayout l,int x,int y){l.addView(new Space(a),new LinearLayout.LayoutParams(dp(x),dp(y)));}
    void flex(View v){
        LinearLayout.LayoutParams p=(LinearLayout.LayoutParams)v.getLayoutParams();p.width=0;p.weight=1;v.setLayoutParams(p);
    }
    TextView label(LinearLayout parent,String text,int size,int color,boolean strong){
        TextView v=new TextView(a);v.setText(text);v.setTextSize(size);v.setTextColor(color);
        v.setIncludeFontPadding(false);v.setLineSpacing(dp(3),1);
        if(strong)v.setTypeface(Typeface.create("sans-serif-medium",Typeface.NORMAL));
        parent.addView(v,params(parent.getOrientation()==LinearLayout.HORIZONTAL?W:F,W,0));return v;
    }
    TextView line(LinearLayout parent,String text,int size,int color){
        TextView t=label(parent,text,size,color,false);t.setMaxLines(1);t.setEllipsize(TextUtils.TruncateAt.END);return t;
    }
    TextView note(LinearLayout parent,String s){
        TextView v=label(parent,s,13,muted,false);v.setPadding(0,dp(5),0,dp(5));return v;
    }
    TextView heading(LinearLayout parent,String s){
        TextView t=label(parent,s,19,fg,true);t.setPadding(dp(1),dp(9),0,dp(11));return t;
    }
    TextView action(LinearLayout l,String title,boolean primary,Runnable work){
        TextView t=label(l,title,15,primary?onAccent:fg,true);
        t.setGravity(Gravity.CENTER);t.setMinHeight(dp(47));padding(t,12,10);
        t.setBackground(round(primary?accent:soft,14));
        if(l.getOrientation()==LinearLayout.HORIZONTAL)flex(t);
        click(t,work);return t;
    }
    TextView link(LinearLayout l,String title,Runnable work){
        TextView v=label(l,title,14,accent,true);
        padding(v,6,9);v.setGravity(Gravity.CENTER);v.setMinHeight(dp(40));click(v,work);return v;
    }
    void click(View v,Runnable fn){
        v.setFocusable(true);v.setClickable(true);
        v.setForeground(new RippleDrawable(ColorStateList.valueOf(light?0x18004d42:0x24bfffe9),null,round(Color.WHITE,14)));
        v.setOnClickListener(x->{if(haptics)x.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);fn.run();});
    }
    TextView setting(LinearLayout box,String title,String value,Runnable action){
        LinearLayout row=group(box,true,0);padding(row,2,8);row.setMinimumHeight(dp(51));
        TextView key=label(row,title,15,fg,false);flex(key);
        TextView v=line(row,value,14,muted);v.setMaxWidth(dp(Math.max(88,width()/2-38)));
        space(row,10,0);icon(row,"chevron",16,muted);click(row,action);return v;
    }
    void pair(LinearLayout l,String first,Runnable onFirst,String second,Runnable onSecond){
        LinearLayout row=group(l,true,0);
        action(row,first,false,onFirst);space(row,9,0);action(row,second,false,onSecond);
    }
    AlertDialog.Builder dialog(String title){
        return new AlertDialog.Builder(a,light?android.R.style.Theme_Material_Light_Dialog_Alert:android.R.style.Theme_Material_Dialog_Alert)
                .setTitle(title).setNegativeButton("取消",null);
    }
    void confirm(String title,String body,String positive,Runnable action){
        if(live())dialog(title).setMessage(body).setPositiveButton(positive,(d,n)->action.run()).show();
    }
    interface Pick{void choose(int index);}
    interface Input{void enter(String value);}
    void choose(String title,String[] options,Pick picked){
        if(live())dialog(title).setItems(options,(d,n)->picked.choose(n)).show();
    }
    void input(String title,String hint,String value,boolean number,Input answer){
        EditText edit=new EditText(a);edit.setHint(hint);edit.setText(value);edit.setTextSize(17);
        edit.setTextColor(fg);edit.setHintTextColor(muted);edit.setSingleLine();edit.setSelection(value.length());
        if(number)edit.setInputType(InputType.TYPE_CLASS_NUMBER);
        LinearLayout box=group(null,false,0);padding(box,22,8);box.addView(edit);
        dialog(title).setView(box).setPositiveButton("确定",(d,n)->answer.enter(edit.getText().toString().trim())).show();
    }
    void number(String title,int value,int min,int max,Pick picked){
        input(title,min+" – "+max,String.valueOf(value),true,s->{
            try{int n=Integer.parseInt(s);if(n<min||n>max)throw new NumberFormatException();picked.choose(n);}
            catch(NumberFormatException e){toast("请输入 "+min+" – "+max+" 范围内的数字");}
        });
    }
    void animate(View view){
        if(!motion)return;
        view.setTranslationY(dp(10));view.setAlpha(.4f);
        view.animate().translationY(0).alpha(1f).setInterpolator(new DecelerateInterpolator()).setDuration(210).start();
    }
    View icon(LinearLayout box,String key,int size,int color){
        View v=new View(a){
            final Paint p=new Paint(Paint.ANTI_ALIAS_FLAG);
            final Path path=new Path();
            @Override public void onDraw(Canvas c){
                float scale=Math.min(getWidth(),getHeight())/24f;c.scale(scale,scale);
                p.setStyle(Paint.Style.STROKE);p.setColor(color);p.setStrokeWidth(1.75f);
                p.setStrokeCap(Paint.Cap.ROUND);p.setStrokeJoin(Paint.Join.ROUND);
                path.rewind();
                switch(key){
                    case "home":path.moveTo(2,10);path.lineTo(12,2);path.lineTo(22,10);path.lineTo(20,10);path.lineTo(20,21);path.lineTo(4,21);path.lineTo(4,10);path.close();c.drawLine(10,16,14,16,p);break;
                    case "books":c.drawRoundRect(3,4,8,21,1,1,p);c.drawRoundRect(9,4,14,21,1,1,p);c.rotate(-13,18,12);c.drawRoundRect(16,5,20,21,1,1,p);break;
                    case "service":c.drawRoundRect(2,4,22,17,3,3,p);c.drawLine(8,21,16,21,p);c.drawLine(12,17,12,21,p);c.drawLine(6,10,9,10,p);c.drawLine(7.5f,8.5f,7.5f,11.5f,p);c.drawPoint(16,11,p);c.drawPoint(18,9,p);break;
                    case "settings":for(int i=0;i<3;i++){float x=i==1?15:8,y=5+i*7;c.drawLine(3,y,x-2,y,p);c.drawLine(x+2,y,21,y,p);c.drawCircle(x,y,2.3f,p);}break;
                    case "add":c.drawLine(12,4,12,20,p);c.drawLine(4,12,20,12,p);break;
                    case "close":c.drawLine(5,5,19,19,p);c.drawLine(5,19,19,5,p);break;
                    case "back":path.moveTo(14,5);path.lineTo(7,12);path.lineTo(14,19);break;
                    case "external":c.drawLine(5,19,19,5,p);path.moveTo(6,5);path.lineTo(19,5);path.lineTo(19,18);break;
                    case "chevron":path.moveTo(9,5);path.lineTo(16,12);path.lineTo(9,19);break;
                    case "search":c.drawCircle(10.5f,10.5f,6.7f,p);c.drawLine(15.5f,15.5f,21,21,p);break;
                    case "list":for(int i=0;i<3;i++){c.drawLine(8,5+i*7,21,5+i*7,p);c.drawPoint(3,5+i*7,p);}break;
                    case "grid":for(int i=0;i<4;i++){int x=3+i%2*11,y=3+i/2*11;c.drawRoundRect(x,y,x+7,y+7,1,1,p);}break;
                    case "power":c.drawArc(3,3,21,21,-53,286,false,p);c.drawLine(12,2,12,11,p);break;
                    case "folder":path.moveTo(2,6);path.lineTo(2,20);path.lineTo(22,20);path.lineTo(22,7);path.lineTo(12,7);path.lineTo(10,4);path.lineTo(2,4);path.close();break;
                    case "mark":path.moveTo(6,3);path.lineTo(18,3);path.lineTo(18,21);path.lineTo(12,16);path.lineTo(6,21);path.close();break;
                    default:c.drawCircle(12,12,8,p);c.drawPoint(12,12,p);
                }
                c.drawPath(path,p);
            }
        };
        box.addView(v,new LinearLayout.LayoutParams(dp(size),dp(size)));return v;
    }
    View iconButton(LinearLayout parent,String key,String name,Runnable action){
        LinearLayout box=group(parent,true,0);box.setGravity(Gravity.CENTER);
        box.setLayoutParams(new LinearLayout.LayoutParams(dp(44),dp(44)));
        box.setContentDescription(name);icon(box,key,23,fg);click(box,action);return box;
    }
    CoverLoader coverLoader(){return store.artwork;}
    interface PaintColor{void apply(int color);}
    Art cover(LinearLayout l,String id,int page,String text,int w,int h,PaintColor sample){
        Art art=new Art(id,page,text,sample);
        l.addView(art,new LinearLayout.LayoutParams(w==0?F:dp(w),dp(h)));return art;
    }
    class Art extends View implements ViewTreeObserver.OnScrollChangedListener {
        final String volume,title;
        final int page;
        final PaintColor sample;
        final Rect visible=new Rect();
        final Paint type=new Paint(Paint.ANTI_ALIAS_FLAG);
        final GradientDrawable placeholder;
        final Paint ink=new Paint(Paint.ANTI_ALIAS_FLAG|Paint.FILTER_BITMAP_FLAG);
        final RectF fit=new RectF();
        final Matrix matrix=new Matrix();
        BitmapDrawable bound;
        int boundW,boundH;
        boolean reportDraw;
        final Runnable verifyDraw=()->{
            if(reportDraw&&hasPicture()&&visibleNow()){
                // The entire next traversal skipped this visible card. Rebuild
                // only this card's local paint and request a fresh display list.
                store.log.detail("cache","coverDrawRetry","width",getWidth(),"height",getHeight());
                resetPaint();postInvalidateOnAnimation();
            }
        };
        long requestedAt;
        BitmapDrawable getDrawable(){return bound;}
        boolean hasPicture(){return bound!=null&&!bound.getBitmap().isRecycled();}
        void resetPaint(){
            ink.setShader(null);ink.setAlpha(255);boundW=boundH=0;
            setAlpha(1);invalidate();
        }
        Runnable unsubscribe;
        final Runnable recheck=this::check;
        int failures;
        String unavailable="";
        boolean retryPending;
        long token;
        Art(String id,int page,String text,PaintColor sample){
            super(a);
            volume=id;this.page=page;title=text;this.sample=sample;
            setContentDescription(text);setWillNotDraw(false);
            int hue=volume.hashCode()&255;
            int c=Color.HSVToColor(new float[]{hue,.36f,light?.93f:.43f});
            placeholder=wash(mix(c,soft,.25f),mix(c,card,.5f),8);
            setBackground(placeholder);
        }
        @Override protected void onDraw(Canvas c){
            if(hasPicture()&&getWidth()>0&&getHeight()>0){
                Bitmap photo=bound.getBitmap();
                // One drawing pass. No background-dependent outline, path clip or
                // animated alpha to carry over when the window surface is replaced.
                if(ink.getShader()==null||getWidth()!=boundW||getHeight()!=boundH){
                    boundW=getWidth();boundH=getHeight();
                    float scale=Math.min((float)boundW/photo.getWidth(),(float)boundH/photo.getHeight());
                    float x=(boundW-photo.getWidth()*scale)/2,y=(boundH-photo.getHeight()*scale)/2;
                    fit.set(x,y,boundW-x,boundH-y);
                    matrix.setScale(scale,scale);matrix.postTranslate(x,y);
                    BitmapShader shader=new BitmapShader(photo,Shader.TileMode.CLAMP,Shader.TileMode.CLAMP);
                    shader.setLocalMatrix(matrix);ink.setShader(shader);
                }
                c.drawRoundRect(fit,dp(6),dp(6),ink);
                if(reportDraw){
                    reportDraw=false;
                    store.log.detail("cache","coverDraw","width",boundW,"height",boundH,
                            "hardware",c.isHardwareAccelerated(),"alpha",Math.round(255*getAlpha()));
                }
                return;
            }
            type.setColor(fg);type.setTextSize(dp(13));type.setTextAlign(Paint.Align.CENTER);
            int chars=Math.max(1,(getWidth()-dp(8))/Math.max(1,dp(14)));
            if(!unavailable.isEmpty()){
                type.setTextSize(Math.min(dp(12),getWidth()/(float)(unavailable.length()+1)));
                c.drawText(unavailable,getWidth()/2f,getHeight()/2f,type);return;
            }
            for(int i=0;i<Math.min(3,(title.length()+chars-1)/chars);i++)
                c.drawText(title.substring(i*chars,Math.min(title.length(),(i+1)*chars)),getWidth()/2f,getHeight()*.42f+dp(19)*i,type);
        }
        @Override protected void onAttachedToWindow(){
            super.onAttachedToWindow();store.log.detail("cache","coverAttach");getViewTreeObserver().addOnScrollChangedListener(this);wake();
        }
        @Override protected void onDetachedFromWindow(){
            if(getViewTreeObserver().isAlive())getViewTreeObserver().removeOnScrollChangedListener(this);
            store.log.detail("cache","coverDetach");release();super.onDetachedFromWindow();
        }
        @Override protected void onLayout(boolean changed,int l,int t,int r,int b){
            super.onLayout(changed,l,t,r,b);
            if(changed&&getDrawable()==null&&!retryPending)check();
        }
        @Override public void onScrollChanged(){check();}
        @Override public void onVisibilityAggregated(boolean visible){
            super.onVisibilityAggregated(visible);
            if(visible)wake();
        }
        @Override protected void onWindowVisibilityChanged(int visibility){
            super.onWindowVisibilityChanged(visibility);
            // Keep the visible cards through ordinary app switches. Detached and
            // scrolled-away cards still relinquish their images.
            store.log.detail("cache","coverWindow","visible",visibility==View.VISIBLE,"bound",hasPicture());
            if(visibility==View.VISIBLE)wake();else cancelRequest();
        }
        void wake(){
            if(hasPicture()){
                // Recreate the paint binding even if dimensions and bitmap survived.
                store.log.detail("cache","coverRebind","width",getWidth(),"height",getHeight());
                reportDraw=true;resetPaint();removeCallbacks(verifyDraw);postDelayed(verifyDraw,240);return;
            }
            if(unsubscribe!=null&&SystemClock.uptimeMillis()-requestedAt<CoverLoader.TIMEOUT_MS)return;
            if(unsubscribe!=null)cancelRequest();
            removeCallbacks(recheck);removeCallbacks(recheckLater);retryPending=false;failures=0;unavailable="";
            post(recheck);
        }
        void cancelRequest(){
            token++;removeCallbacks(verifyDraw);removeCallbacks(recheck);removeCallbacks(recheckLater);retryPending=false;
            if(unsubscribe!=null){unsubscribe.run();unsubscribe=null;}
        }
        void release(){
            cancelRequest();
            if(getDrawable()!=null)store.log.detail("cache","coverRelease");
            bound=null;resetPaint();setBackground(placeholder);
        }
        boolean visibleNow(){
            return live()&&isAttachedToWindow()&&getWindowVisibility()==View.VISIBLE&&isShown()
                    &&getWidth()>0&&getHeight()>0&&getGlobalVisibleRect(visible);
        }
        void retry(boolean busy){
            store.log.phone("cache","coverRetry","busy",busy,"attempt",failures+1);
            if(!busy&&++failures>3){unavailable="封面读取失败";invalidate();return;}
            retryPending=true;
            postDelayed(recheckLater,busy?240:250L<<(failures-1));
        }
        final Runnable recheckLater=()->{retryPending=false;check();};
        void showPicture(CoverLoader.Picture picture){
            store.log.detail("cache","coverShow");
            failures=0;unavailable="";setBackground(null);
            bound=new BitmapDrawable(getResources(),picture.bitmap);
            reportDraw=true;resetPaint();
            removeCallbacks(verifyDraw);postDelayed(verifyDraw,240);
            if(sample!=null&&dynamic)sample.apply(picture.color);
        }
        void check(){
            if(getWindowVisibility()!=View.VISIBLE&&isAttachedToWindow())return;
            if(!visibleNow()){
                if(unsubscribe!=null||getDrawable()!=null||retryPending)release();
                return;
            }
            if(bound!=null&&!hasPicture())release();
            if(unsubscribe!=null&&SystemClock.uptimeMillis()-requestedAt>=CoverLoader.TIMEOUT_MS){
                store.log.phone("cache","coverTimeout");cancelRequest();retry(false);return;
            }
            if(hasPicture()||unsubscribe!=null||retryPending||!unavailable.isEmpty()||volume.isEmpty()||store.library==null)return;
            Catalog.Volume v=store.library.index.volumes.get(volume);
            if(v!=null&&v.edition.book.novel)return;
            if(v==null||!v.available()){unavailable="请检查来源";invalidate();return;}
            int edge=limit((Math.max(getWidth(),getHeight())+63)/64*64,160,850);
            CoverLoader.Picture cached=coverLoader().get(CoverLoader.key(v,page,edge));
            if(cached!=null){store.log.detail("cache","coverMemoryHit");showPicture(cached);return;}
            long request=++token;
            try{
                requestedAt=SystemClock.uptimeMillis();
                store.log.detail("cache","coverRequest","edge",edge);
                unsubscribe=coverLoader().request(v,page,edge,picture->{
                    if(request!=token)return;
                    unsubscribe=null;
                    if(!visibleNow())return;
                    if(store.library.index.volumes.get(volume)!=v){wake();return;}
                    if(picture==null)retry(false);else showPicture(picture);
                });
            }catch(RejectedExecutionException busy){retry(true);}
        }
    }
}
