package lab.ns2;

import android.app.*;
import android.content.res.Configuration;
import android.graphics.*;
import android.os.*;
import android.view.*;
import android.view.WindowManager.LayoutParams;
import android.widget.*;
import java.io.IOException;
import java.util.*;
import java.util.concurrent.*;
import org.json.*;
import static lab.ns2.Reading.*;
import static lab.ns2.Records.obj;

/** No network or running Service is needed by this activity. */
public final class ReaderActivity extends Activity {
    NativeReader reader;
    @Override public void onCreate(Bundle saved){
        super.onCreate(saved);reader=new NativeReader(this,saved);
    }
    @Override public void onConfigurationChanged(Configuration config){
        super.onConfigurationChanged(config);reader.rotation();
    }
    @Override public void onUserInteraction(){
        super.onUserInteraction();if(reader!=null)reader.lastInput=SystemClock.elapsedRealtime();
    }
    @Override public boolean dispatchKeyEvent(KeyEvent event){
        if(reader!=null&&reader.key(event))return true;
        return super.dispatchKeyEvent(event);
    }
    @Override public boolean onGenericMotionEvent(MotionEvent event){
        if(reader!=null&&reader.pad!=null&&reader.pad.motion(event))return true;
        return super.onGenericMotionEvent(event);
    }
    @Override public void onBackPressed(){
        if(reader==null||!reader.back())super.onBackPressed();
    }
    @Override public void onWindowFocusChanged(boolean focus){
        super.onWindowFocusChanged(focus);
        if(reader!=null){
            if(!focus)reader.interrupt();else reader.window();
            reader.timePulse(focus);
        }
    }
    @Override public void onSaveInstanceState(Bundle b){
        if(reader!=null)reader.saveState(b);super.onSaveInstanceState(b);
    }
    @Override protected void onPause(){reader.store.log.phone("phone","readerPause");reader.pause();super.onPause();}
    @Override protected void onResume(){super.onResume();reader.store.log.phone("phone","readerResume");reader.resume();}
    @Override protected void onDestroy(){reader.destroy();super.onDestroy();}
}

final class NativeReader extends Ui {
    final ReadingStage stage;
    final FrameLayout root;
    final ReaderPad pad;
    ReaderSheet sheet;
    int plannedWidth,plannedHeight;
    final Paper paper;
    final TextView folio,banner;
    final LinearLayout tools;
    final Runnable hide=()->toolbar(false);
    final Runnable clearMessage;
    final Runnable fadeNumber;
    final Runnable checkConflict;
    final String initial;
    final int initialPage;
    final double initialY;
    final String initialImage;
    long initialRev;
    ReaderSession session;
    CropPanel cropPanel;
    Library library;
    JSONObject current=obj(),prefs=obj(),retry,painted=obj();
    boolean retryRefresh;
    JSONObject failedPoint;
    int repeatKey;
    long keyStart;
    long seq,order;
    Future<?> render;
    String operation="";
    long lastInput=SystemClock.elapsedRealtime();
    boolean paused,locked,showing,disposed,preparing,conflictOpen,forcePrevious,holding,repeated;
    boolean crossing;
    final Runnable repeat=this::repeat;
    final Runnable reflow=()->{
        if(live()&&current.has("vol")&&!disposed){
            if(showing)toolbar(true);
            rerender();
        }
    };
    NativeReader(ReaderActivity activity,Bundle saved){
        super(activity);
        initial=saved==null?a.getIntent().getStringExtra("vol"):saved.getString("vol","");
        initialPage=saved==null?a.getIntent().getIntExtra("page",0):saved.getInt("page");
        initialY=saved==null?a.getIntent().getDoubleExtra("y",0):saved.getDouble("y");
        initialImage=saved==null?a.getIntent().getStringExtra("image"):saved.getString("image","");
        initialRev=saved==null?a.getIntent().getLongExtra("base",0):saved.getLong("base");
        locked=saved!=null&&saved.getBoolean("locked");
        boolean restore=saved!=null&&saved.getBoolean("presented");
        stage=new ReadingStage(a);root=stage.surface;root.setBackgroundColor(Color.BLACK);
        activity.reader=this;
        paper=new Paper(activity);pad=new ReaderPad(this);root.addView(paper,new FrameLayout.LayoutParams(F,F));
        folio=overlay("",13,Gravity.END|Gravity.BOTTOM);folio.setAlpha(.72f);
        banner=overlay("正在打开…",14,Gravity.CENTER_HORIZONTAL|Gravity.TOP);
        clearMessage=()->banner.setVisibility(View.GONE);
        fadeNumber=()->folio.setVisibility(View.GONE);
        click(banner,()->{
            if(retry!=null){JSONObject copy=retry;retry=null;load(copy,retryRefresh);}
            else if(failedPoint!=null){JSONObject p=failedPoint;failedPoint=null;commit(p,false,-1);}
            else banner.setVisibility(View.GONE);
        });
        tools=group(null,false,0);tools.setBackground(round(0xf3222a2c,19));padding(tools,13,9);tools.setClickable(true);
        FrameLayout.LayoutParams bar=new FrameLayout.LayoutParams(F,W,Gravity.BOTTOM);
        bar.setMargins(dp(10),dp(8),dp(10),dp(14));
        root.addView(tools,bar);tools.setVisibility(View.GONE);
        a.setContentView(stage);
        stage.setOnApplyWindowInsetsListener((view,inset)->{
            Rect visible,safe;
            if(Build.VERSION.SDK_INT>=30){
                int system=WindowInsets.Type.systemBars()|WindowInsets.Type.displayCutout();
                Insets m=inset.getInsetsIgnoringVisibility(system),v=inset.getInsets(system|WindowInsets.Type.ime());
                safe=stage.margins(m.left,m.top,m.right,m.bottom);
                visible=stage.margins(v.left,v.top,v.right,v.bottom);
            }else{
                safe=stage.margins(inset.getStableInsetLeft(),inset.getStableInsetTop(),inset.getStableInsetRight(),inset.getStableInsetBottom());
                visible=stage.margins(inset.getSystemWindowInsetLeft(),inset.getSystemWindowInsetTop(),inset.getSystemWindowInsetRight(),inset.getSystemWindowInsetBottom());
            }
            insetMargins(tools,safe,10,8,10,10);insetMargins(banner,visible,12,18,14,12);insetMargins(folio,visible,12,18,14,16);
            if(sheet!=null)sheet.insets(visible);
            if(cropPanel!=null)cropPanel.overlay.setPadding(visible.left,visible.top,visible.right,visible.bottom);
            return inset;
        });
        checkConflict=new Runnable(){
            public void run(){
                if(!live()||paused||disposed)return;
                timePulse(true);
                if(session!=null&&!conflictOpen&&!preparing&&current.has("vol")&&!library.warning.isEmpty())
                    message(library.warning,false);
                if(session!=null&&cropPanel==null&&!preparing&&current.has("vol"))
                    conflict(session.conflict());
                ui.postDelayed(this,1400);
            }
        };
        store.io.execute(()->{
            try{
                Library db=store.await();
                ui.post(()->{
                    if(!live())return;
                    library=db;session=new ReaderSession(db,"phone");
                    JSONObject req=obj("vol",initial,"page",initialPage,"y",initialY,"image",initialImage==null?"":initialImage,"base",initialRev);
                    paper.post(()->{if(live())load(req,restore);});
                });
            }catch(Exception e){ui.post(()->message(PhoneStore.error(e),true));}
        });
    }
    void insetMargins(View child,Rect m,int l,int t,int right,int b){
        FrameLayout.LayoutParams p=(FrameLayout.LayoutParams)child.getLayoutParams();
        int x=dp(l)+m.left,y=dp(t)+m.top,z=dp(right)+m.right,w=dp(b)+m.bottom;
        if(p.leftMargin!=x||p.topMargin!=y||p.rightMargin!=z||p.bottomMargin!=w){
            p.setMargins(x,y,z,w);child.setLayoutParams(p);
        }
    }
    @Override int width(){return root!=null&&root.getWidth()>0?Math.round(root.getWidth()/density):super.width();}
    @Override void choose(String title,String[] options,Pick picked){
        if(live())new ReaderSheet(this,title,true).list(options,-1,picked);
    }
    @Override void input(String title,String hint,String value,boolean number,Input answer){
        if(live())new ReaderSheet(this,title,true).input(hint,value,number,answer);
    }
    TextView overlay(String text,int size,int gravity){
        TextView t=new TextView(a);t.setTextSize(size);t.setTextColor(Color.WHITE);t.setText(text);padding(t,11,6);
        t.setBackground(round(0xa51d2224,13));
        FrameLayout.LayoutParams p=new FrameLayout.LayoutParams(W,W,gravity);
        p.setMargins(dp(12),dp(28),dp(14),dp(16));root.addView(t,p);return t;
    }
    void message(String text,boolean stay){
        if(!live())return;
        ui.removeCallbacks(clearMessage);banner.setText(text);banner.setVisibility(View.VISIBLE);
        if(!stay)ui.postDelayed(clearMessage,1550);
    }
    void number(){
        ui.removeCallbacks(fadeNumber);
        if(!current.has("vol")||showing||prefs.optInt("folio")==2){folio.setVisibility(View.GONE);return;}
        JSONArray pages=array(current,"pages");
        String n=pages.length()>1?pages.optJSONObject(0).optInt("page")+"–"+pages.optJSONObject(1).optInt("page"):""+current.optInt("page");
        folio.setText(a.getString(R.string.page_indicator,n,current.optInt("total")));folio.setVisibility(View.VISIBLE);
        if(prefs.optInt("folio")==1)ui.postDelayed(fadeNumber,1750);
    }
    void window(){
        if(disposed||!live())return;
        Window w=a.getWindow();
        boolean full=!showing&&prefs.optInt("immersive")==0;
        if(Build.VERSION.SDK_INT>=30){
            w.setDecorFitsSystemWindows(false);
            WindowInsetsController c=w.getInsetsController();
            if(c!=null){
                c.setSystemBarsBehavior(WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
                if(full)c.hide(WindowInsets.Type.systemBars());else c.show(WindowInsets.Type.systemBars());
            }
        }else w.getDecorView().setSystemUiVisibility(full?
                View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY|View.SYSTEM_UI_FLAG_FULLSCREEN|View.SYSTEM_UI_FLAG_HIDE_NAVIGATION|
                        View.SYSTEM_UI_FLAG_LAYOUT_STABLE|View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN|View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION:
                View.SYSTEM_UI_FLAG_LAYOUT_STABLE|View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN|View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION);
        if(prefs.optInt("awake")==0&&!paused)w.addFlags(LayoutParams.FLAG_KEEP_SCREEN_ON);else w.clearFlags(LayoutParams.FLAG_KEEP_SCREEN_ON);
        LayoutParams lp=w.getAttributes();
        lp.screenBrightness=prefs.optInt("brightness")==0||paused?LayoutParams.BRIGHTNESS_OVERRIDE_NONE:
                Math.max(.02f,prefs.optInt("brightness")/100f);
        w.setAttributes(lp);
    }
    void timePulse(boolean reading){
        if(session==null||library==null)return;
        String id=session.id,book=painted.optString("book");
        boolean active=reading&&!disposed&&!paused&&a.hasWindowFocus()&&!showing&&!conflictOpen&&sheet==null&&cropPanel==null&&!book.isEmpty();
        long idle=SystemClock.elapsedRealtime()-lastInput,now=System.currentTimeMillis();
        store.io.execute(()->library.heartbeat(id,"phone",book,active,idle,now));
    }
    void pause(){
        timePulse(false);
        paused=true;pad.pause();interrupt();ui.removeCallbacks(checkConflict);paper.flush();paper.detail.clear();window();
    }
    void resume(){lastInput=SystemClock.elapsedRealtime();paused=false;pad.resume();window();paper.detail.schedule();ui.removeCallbacks(checkConflict);ui.post(checkConflict);}
    void saveState(Bundle b){
        boolean presented=painted.has("vol");
        JSONObject pos=presented?painted:obj("vol",initial,"page",initialPage,"image",initialImage,"y",initialY);
        b.putBoolean("presented",presented);
        b.putString("vol",pos.optString("vol"));b.putString("image",pos.optString("image"));b.putInt("page",pos.optInt("page"));
        b.putDouble("y",pos.optDouble("y",0));b.putBoolean("locked",locked);b.putLong("base",session==null?initialRev:session.revision());
    }
    void destroy(){
        if(cropPanel!=null)cropPanel.finish(false);
        disposed=true;if(sheet!=null)sheet.dismiss();pad.pause();interrupt();seq++;if(render!=null)render.cancel(true);
        ui.removeCallbacks(hide);ui.removeCallbacks(checkConflict);ui.removeCallbacks(clearMessage);ui.removeCallbacks(fadeNumber);
        ui.removeCallbacks(reflow);
        paper.dispose();
        if(session!=null)store.io.execute(session::close);
    }
    void interrupt(){
        queued=0;stopRepeat();pad.cancel();
        paper.stop();
    }
    void stopRepeat(){
        repeatKey=0;holding=false;ui.removeCallbacks(repeat);
        if(repeated&&preparing){cancel();repeated=false;}
    }
    void rotation(){
        if(cropPanel!=null)cropPanel.finish(false);
        interrupt();paper.detail.clear();
        if(!current.has("vol"))return;
        ui.removeCallbacks(reflow);ui.postDelayed(reflow,100);
    }
    boolean back(){
        if(sheet!=null){if(sheet.dismissible)sheet.dismiss();return true;}
        if(cropPanel!=null){if(!cropPanel.writing)cropPanel.finish(false);return true;}
        if(showing){toolbar(false);return true;}
        if(preparing&&current.has("vol")){cancel();return true;}
        paper.flush();return false;
    }
    void cancel(){
        seq++;preparing=false;crossing=false;
        if(render!=null)render.cancel(true);
        render=null;ui.removeCallbacks(clearMessage);
        banner.setVisibility(View.GONE);
    }
    JSONObject request(String volume,int page){
        JSONObject request=obj("vol",volume,"page",page);
        Catalog.Volume v=library.index.volumes.get(volume);
        if(v!=null)put(request,"base",library.revision(v.edition.book.id));
        return request;
    }
    void load(JSONObject req,boolean refresh){
        if(session==null||disposed)return;
        paper.flush();
        pad.cancel();paper.stop();retry=null;
        if(render!=null)render.cancel(true);
        long op=++seq;preparing=true;
        operation="m"+System.currentTimeMillis()+"-"+op;
        String operationId=operation;
        int physicalW=Math.max(1,stage.getWidth()),physicalH=Math.max(1,stage.getHeight());
        put(req,"seq",op);put(req,"physicalWide",physicalW>physicalH);
        long started=SystemClock.elapsedRealtime();
        render=store.reads.submit(()->{
            try{
                JSONObject plan=session.plan(req);
                if(plan.has("boundary")){
                    ui.post(()->{if(op==seq){preparing=false;boundary(plan.optInt("boundary"));}});return;
                }
                long planned=SystemClock.elapsedRealtime()-started;
                int angle=object(plan,"prefs").optInt("rotation");
                int width=angle==0?physicalW:physicalH,height=angle==0?physicalH:physicalW;
                Paper.Frame fresh=paper.build(plan,width,height,Math.max(width,height));
                if(Thread.currentThread().isInterrupted()){fresh.discard();return;}
                long decoded=SystemClock.elapsedRealtime()-started;
                store.log.phone("performance","phoneRender","plan",planned,"decode",decoded-planned,"op",op);
                ui.post(()->{
                    if(!live()||disposed||op!=seq||repeated&&!holding){fresh.discard();return;}
                    preparing=false;repeated=false;retry=null;crossing=false;
                    JSONObject last=current;current=plan;prefs=object(plan,"prefs");
                    plannedWidth=width;plannedHeight=height;stage.rotateTo(angle);
                    if(!refresh)toolbar(false);
                    banner.setVisibility(View.GONE);
                    paper.install(fresh,refresh,()->{
                        if(!live()||disposed)return;
                        if(req.has("accept"))commit(plan,false,req.optLong("accept",-1),true);
                        else if(!refresh)commit(plan,false,-1);
                        else commit(plan,true,-1);
                    });
                    number();window();
                    Catalog.Volume next=library.index.volumes.get(plan.optString("vol"));
                    if(next!=null&&!last.optString("vol").equals(plan.optString("vol"))&&last.has("vol"))
                        message(next.caption(),false);
                });
            }catch(Exception e){
                store.log.failure("readerLoad",e);
                ui.post(()->{
                    if(!live()||disposed||op!=seq)return;
                    preparing=false;repeated=false;retry=req;retryRefresh=refresh;crossing=false;interrupt();
                    message(PhoneStore.error(e)+" · 点此重试",true);
                });
            }
        });
    }
    void commit(JSONObject point,boolean refresh,long accept){commit(point,refresh,accept,false);}
    void commit(JSONObject point,boolean refresh,long accept,boolean follow){
        if(session==null||!point.has("seq"))return;
        JSONObject data=obj("order",++order,"seq",point.optLong("seq"),"page",point.optInt("page"),
                "y",point.optDouble("y",0),"end",point.optBoolean("end"),"refresh",refresh);
        if(accept>=0)put(data,"accept",accept);
        if(follow)put(data,"follow",true);
        String captured=operation;long start=SystemClock.elapsedRealtime();
        store.io.execute(()->{
            try{
                JSONObject saved=session.display(data);
                ui.post(()->{
                    if(!live()||disposed)return;
                    if(data.optLong("order")==order)timePulse(true);
                    if(saved.optBoolean("conflict")&&data.optLong("order")==order)conflict(saved);
                    else if(data.optLong("order")==order)failedPoint=null;
                });
            }catch(Exception e){store.log.failure("readerSave",e);ui.post(()->{
                if(live()&&!disposed&&data.optLong("order")==order){failedPoint=point;message("进度保存失败 · 点此重试",true);}
            });}
        });
    }
    long ignoredRevision=-1,offeredRevision=-1;
    boolean bothChanged;
    void conflict(JSONObject change){
        if(change==null||paused||disposed||!live()||preparing||cropPanel!=null)return;
        long rev=change.optLong("rev");
        boolean local=change.optBoolean("conflict");
        if(!local&&rev==ignoredRevision)return;
        if(conflictOpen){
            if(rev<=offeredRevision||sheet==null)return;
            sheet.dismiss();
        }else{
            if(sheet!=null)return;
            bothChanged=false;
        }
        bothChanged|=local;
        offeredRevision=rev;
        if(showing)toolbar(false);
        interrupt();conflictOpen=true;
        JSONObject p=object(change,"last");
        Catalog.Volume v=library.index.volumes.get(p.optString("vol"));
        ReaderSheet dialog=new ReaderSheet(this,bothChanged?"两端都更改了进度":"发现另一端的新进度",false);
        note(dialog.body,v==null?"阅读记录已更改":(p.optString("device").equals("ns")?"NS2":"手机")+"已读至 "+v.edition.name+" · "+v.caption()+" · 第 "+p.optInt("page")+" 页");
        if(v!=null)dialog.action("跳到新进度",true,()->{
            conflictOpen=false;
            JSONObject req=request(v.id,p.optInt("page"));
            put(req,"y",p.optDouble("y",0));put(req,"image",p.optString("image"));put(req,"accept",rev);load(req,false);
        });
        dialog.action("忽略",v==null,()->{conflictOpen=false;ignoredRevision=rev;});
        if(bothChanged)dialog.action("用当前页覆盖",false,()->{conflictOpen=false;commit(current,false,rev);});
    }

    int queued;
    void turn(int dir,boolean repeat){
        if(paper.temporary)return;
        if(!current.has("vol")||conflictOpen||disposed)return;
        if(showing){toolbar(false);return;}
        if(preparing){if(!repeat)queued=limit(queued+dir,-6,6);return;}
        if(current.optBoolean("strip")&&paper.shift(dir*.9,true))return;
        if(current.optBoolean("strip")){boundary(dir);return;}
        repeated=repeat;
        JSONObject next=request(current.optString("vol"),current.optInt("page"));
        put(next,"step",dir);load(next,false);
    }
    void drain(){
        if(queued==0||preparing||paused||conflictOpen)return;
        int step=Integer.signum(queued);queued-=step;turn(step,false);
    }
    void boundary(int direction){
        if(repeated){queued=0;interrupt();repeated=false;return;}
        Catalog.Volume now=library.index.volumes.get(current.optString("vol"));
        if(now==null||!now.available()){interrupt();message("当前卷已失效，请重新授权或定位",false);return;}
        Catalog.Volume other=now.adjacent(direction);
        if(other==null){
            int dest=now.index+direction;
            message(dest<0?"已是第一卷":dest>=now.edition.volumes.size()?"已读完":"缺卷、重号或来源异常，请在目录中手动选择",false);
            interrupt();queued=0;return;
        }
        crossing=true;queued=0;
        load(request(other.id,direction>0?1:-1),false);
        if(holding)keyStart=SystemClock.elapsedRealtime();
    }
    void physical(int dir){turn(prefs.optInt("direction")==1?-dir:dir,false);}
    boolean key(KeyEvent event){
        if(pad.key(event))return true;
        int code=event.getKeyCode();
        if(code!=KeyEvent.KEYCODE_VOLUME_UP&&code!=KeyEvent.KEYCODE_VOLUME_DOWN)return false;
        if(cropPanel!=null||sheet!=null)return false;
        if(paper.temporary)return true;
        if(prefs.optInt("volume")==1||!current.has("vol")||paused||conflictOpen)return false;
        if(event.getAction()==KeyEvent.ACTION_UP){if(repeatKey==code)stopRepeat();return true;}
        if(event.getAction()==KeyEvent.ACTION_DOWN&&event.getRepeatCount()==0){
            stopRepeat();paper.stop();holding=true;repeatKey=code;keyStart=SystemClock.elapsedRealtime();
            turn(code==KeyEvent.KEYCODE_VOLUME_DOWN?1:-1,false);
            if(prefs.optInt("repeat")!=2)ui.postDelayed(repeat,prefs.optInt("delay",500));
        }
        return true;
    }
    void repeat(){
        if(repeatKey==0||!holding||showing||disposed||paused)return;
        int dir=repeatKey==KeyEvent.KEYCODE_VOLUME_DOWN?1:-1;
        if(!preparing){
            if(current.optBoolean("strip")){
                if(!paper.shift(dir*.9,true)){interrupt();return;}
            }else turn(dir,true);
        }
        long duration=SystemClock.elapsedRealtime()-keyStart;
        int ms=prefs.optInt("interval",400);
        if(prefs.optInt("repeat")==0)ms=Math.max(150,(int)(ms*(duration>3000?.375:duration>1500?.625:1)));
        if(holding)ui.postDelayed(repeat,ms);
    }
    void rerender(){
        if(session==null||!current.has("vol"))return;
        JSONObject req=request(current.optString("vol"),current.optInt("page"));
        put(req,"y",current.optDouble("y",0));put(req,"image",current.optString("image"));
        load(req,true);
    }
    void toolbar(boolean show){
        ui.removeCallbacks(hide);showing=show&&current.has("vol");
        tools.setVisibility(showing?View.VISIBLE:View.GONE);
        window();number();
        if(!showing){paper.detail.schedule();return;}
        interrupt();
        tools.removeAllViews();
        Catalog.Volume v=library.index.volumes.get(current.optString("vol"));if(v==null)return;
        TextView title=line(tools,library.title(v.edition.book)+"   ·   "+v.caption(),15,Color.WHITE);
        LinearLayout row=group(tools,true,0);
        SeekBar seek=new SeekBar(a);row.addView(seek,new LinearLayout.LayoutParams(0,dp(44),1));
        boolean ribbon=current.optBoolean("strip");
        seek.setMax(ribbon?1000:Math.max(0,current.optInt("total")-1));
        seek.setProgress(ribbon?(int)(1000*paper.fraction()):current.optInt("page")-1);
        TextView pos=line(row,Studio.place(current),13,0xff8ee9d0);
        seek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener(){
            @Override public void onStartTrackingTouch(SeekBar s){ui.removeCallbacks(hide);}
            @Override public void onProgressChanged(SeekBar s,int n,boolean user){
                if(user){pos.setText(ribbon?n/10+"%":(n+1)+" / "+current.optInt("total"));ui.removeCallbacks(hide);}
            }
            @Override public void onStopTrackingTouch(SeekBar s){
                toolbar(false);
                if(ribbon)paper.fraction(s.getProgress()/1000.0);else load(request(v.id,s.getProgress()+1),false);
            }
        });
        LinearLayout items=group(tools,true,0);
        tool(items,"返回",a::finish);
        tool(items,"目录",this::directory);
        tool(items,"跳页",()->number("当前卷页码",current.optInt("page"),1,current.optInt("total"),n->load(request(v.id,n),false)));
        tool(items,"书签",this::marks);
        if(width()<620)items=group(tools,true,0);
        tool(items,"设置",this::options);
        tool(items,"推送",()->Services.push(this,current));
        tool(items,"适屏",paper::fit);
        tool(items,locked?"解锁方向":"锁定方向",this::lock);
        timer();animate(tools);
    }
    void tool(LinearLayout row,String text,Runnable action){
        TextView v=link(row,text,()->{toolbar(false);action.run();});v.setTextColor(0xffb2f6df);padding(v,2,9);flex(v);
    }
    void timer(){ui.removeCallbacks(hide);int timeout=Reading.toolbar(prefs);if(timeout>0)ui.postDelayed(hide,timeout);}
    void lock(){
        locked=!locked;
        a.setRequestedOrientation(locked?android.content.pm.ActivityInfo.SCREEN_ORIENTATION_LOCKED:
                android.content.pm.ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED);
        message(locked?"已锁定当前方向":"已恢复跟随系统",false);
    }
    void directory(){
        Catalog.Volume volume=library.index.volumes.get(current.optString("vol"));
        if(volume==null){message("原卷已移动，请重新定位",false);return;}
        new ReaderSheet(this,volume.edition.name+" · 目录",true).volumes(volume);
    }
    void marks(){
        String book=current.optString("book"),edition=current.optString("edition");
        List<JSONObject> marks=Studio.rows(array(library.record(book),"marks"));
        marks.removeIf(m->!edition.equals(m.optString("edition")));
        ReaderSheet dialog=new ReaderSheet(this,"阅读书签",true);
        LinearLayout box=dialog.body;
        boolean found=false;for(JSONObject m:marks)if(Library.samePlace(m,current))found=true;
        action(box,found?"取消当前书签":"添加当前书签",true,()->{
            dialog.dismiss();
            JSONObject here=copy(current);
            store.submit(()->library.mark(here),err->message(err.isEmpty()?"书签已更新":err,false));
        });
        for(JSONObject mark:marks){
            Catalog.Volume v=library.index.volumes.get(mark.optString("vol"));if(v==null)continue;
            LinearLayout row=group(box,true,8);padding(row,2,6);
            int page=v.ordinal(mark.optString("image"),mark.optInt("page"));
            cover(row,page<1?"":v.id,Math.max(1,page),"书签",53,76,null);space(row,10,0);
            TextView t=label(row,v.caption()+(page<1?" · 原图片已移走":" · 第 "+page+" 页")+"\n"+mark.optString("note"),14,fg,false);flex(t);
            click(row,()->{
                dialog.dismiss();
                if(page<=0){toast("原图片已移走");return;}
                JSONObject req=request(v.id,page);put(req,"y",mark.optDouble("y",0));load(req,false);
            });
            link(row,"备注",()->{
                dialog.dismiss();
                input("编辑书签","最多 500 字",mark.optString("note"),false,value->
                        store.submit(()->library.change(book,"note",obj("id",mark.optString("id"),"note",value)),
                                err->toast(err.isEmpty()?"已保存":err)));
            });
        }
    }
    void cropPreview(){
        if(paper.frame==null||paper.strip()||cropPanel!=null||preparing)return;
        cropPanel=new CropPanel(this);
    }
    void options(){
        List<String> names=new ArrayList<>(),keys=new ArrayList<>();
        if(!paper.strip()){names.add("预览与调整白边");keys.add("preview");}
        for(String k:TITLES.keySet()){
            if(GLOBAL_ONLY.contains(k)||NS_ONLY.contains(k))continue;
            if(k.equals("fit")&&prefs.optInt("layout")==3)continue;
            if(Arrays.asList("left","right","top","bottom").contains(k)&&prefs.optInt("crop")!=2)continue;
            if((k.equals("pixels")||k.equals("jpeg"))&&prefs.optInt("quality")!=3)continue;
            String value=CHOICES.containsKey(k)?CHOICES.get(k)[prefs.optInt(k)]:""+prefs.optInt(k);
            names.add(TITLES.get(k)+"    ·    "+value);keys.add(k);
        }
        names.add(locked?"跟随系统方向":"锁定当前方向");names.add("恢复全局偏好");
        choose("本书 · 手机阅读设置",names.toArray(new String[0]),n->{
            if(n==keys.size()){lock();return;}
            if(n>keys.size()){setting("",0);return;}
            String key=keys.get(n);
            if(key.equals("preview")){cropPreview();return;}
            if(CHOICES.containsKey(key))choose(TITLES.get(key),key.equals("layout")?java.util.Arrays.copyOf(CHOICES.get(key),4):CHOICES.get(key),choice->setting(key,choice));
            else{int[] range=RANGES.get(key);number(TITLES.get(key),prefs.optInt(key),range[0],range[1],value->setting(key,value));}
        });
    }
    void setting(String key,int value){
        String id=current.optString("book");
        store.submit(()->library.settings("phone",id,key.isEmpty()?obj():obj(key,value),key.isEmpty()),error->{
            if(!live())return;
            if(!error.isEmpty()){toast(error);return;}
            prefs=library.prefs("phone",id);window();number();
            if(Arrays.asList("volume","brightness","awake","immersive","folio","toolbar","minimap","hold","touch","repeat","delay","interval").contains(key))
                message("已应用",false);
            else rerender();
        });
    }
}
