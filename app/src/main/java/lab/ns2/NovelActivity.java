package lab.ns2;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.webkit.*;
import android.view.*;
import android.os.BatteryManager;
import android.widget.Toast;
import java.io.*;
import java.util.concurrent.*;
import org.json.JSONObject;
import static java.nio.charset.StandardCharsets.UTF_8;
import static lab.ns2.Records.obj;

/** Offline shell. Only the three bundled reader assets execute. The JavaScript
 * interface can access one selected volume, never a URL or filesystem path. */
public final class NovelActivity extends Activity {
    private WebView web;
    private final ExecutorService queue=Executors.newSingleThreadExecutor();
    private final Handler ui=new Handler(Looper.getMainLooper());
    private PhoneStore store;
    private volatile Fiction.Session session;
    private String volume;
    private volatile boolean disposed;
    private boolean immersive=true,awake=true,keys=true,paused,menu;
    private volatile int brightness;
    private int orientation=-1,volumeInterval=240;
    private boolean volumeReverse;
    private long lastVolumeKey;
    private void display(){
        if(disposed||web==null)return;
        Window win=getWindow();
        if(android.os.Build.VERSION.SDK_INT>=30){
            WindowInsetsController c=win.getInsetsController();
            if(c!=null){
                c.setSystemBarsBehavior(WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
                if(immersive)c.hide(WindowInsets.Type.systemBars());else c.show(WindowInsets.Type.systemBars());
            }
        }else win.getDecorView().setSystemUiVisibility(immersive?
                View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY|View.SYSTEM_UI_FLAG_FULLSCREEN|View.SYSTEM_UI_FLAG_HIDE_NAVIGATION|
                View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION|View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN|View.SYSTEM_UI_FLAG_LAYOUT_STABLE:0);
        if(awake&&!paused)win.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        else win.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        WindowManager.LayoutParams lp=win.getAttributes();
        float target=brightness==0||paused?WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE:brightness/100f;
        if(lp.screenBrightness!=target){lp.screenBrightness=target;win.setAttributes(lp);}
        web.requestApplyInsets();
    }
    @Override public void onWindowFocusChanged(boolean focus){
        super.onWindowFocusChanged(focus);
        if(focus)display();
    }
    @Override public boolean dispatchKeyEvent(KeyEvent e){
        int code=e.getKeyCode();
        if(!disposed&&web!=null&&!paused&&keys&&!menu&&
                (code==KeyEvent.KEYCODE_VOLUME_UP||code==KeyEvent.KEYCODE_VOLUME_DOWN)){
            if(e.getAction()==KeyEvent.ACTION_DOWN&&(e.getRepeatCount()==0||e.getEventTime()-lastVolumeKey>=volumeInterval)){
                lastVolumeKey=e.getEventTime();
                String action=(code==KeyEvent.KEYCODE_VOLUME_DOWN)!=volumeReverse?"next":"prev";
                web.evaluateJavascript("window.PaperNovel && PaperNovel.key('"+action+"',false,'volume')",null);
            }
            return true;
        }
        return super.dispatchKeyEvent(e);
    }
    private String asset(String file)throws IOException{
        try(InputStream in=getAssets().open(file);ByteArrayOutputStream bytes=new ByteArrayOutputStream()){
            Novel.copy(in,bytes,512*1024);return bytes.toString("UTF-8");
        }
    }
    @SuppressLint({"SetJavaScriptEnabled","JavascriptInterface"})
    @Override protected void onCreate(Bundle state){
        super.onCreate(state);
        volume=getIntent().getStringExtra("vol");
        if(volume==null||!volume.matches("[a-f0-9]{32}")){finish();return;}
        store=PhoneStore.get(this);
        try{
            web=new WebView(this);
            WebSettings s=web.getSettings();
            s.setAllowFileAccess(false);s.setAllowContentAccess(false);s.setBlockNetworkLoads(true);
            s.setDomStorageEnabled(false);s.setJavaScriptCanOpenWindowsAutomatically(false);
            s.setCacheMode(WebSettings.LOAD_NO_CACHE);s.setJavaScriptEnabled(true);
            web.setWebViewClient(new WebViewClient(){
                @Override public boolean shouldOverrideUrlLoading(WebView v,WebResourceRequest r){return true;}
                @Override public WebResourceResponse shouldInterceptRequest(WebView v,WebResourceRequest r){
                    return new WebResourceResponse("text/plain","utf-8",new ByteArrayInputStream(new byte[0]));
                }
            });
            web.addJavascriptInterface(new Bridge(),"FerryPhone");
            setContentView(web);
            if(android.os.Build.VERSION.SDK_INT>=30){
                getWindow().setDecorFitsSystemWindows(false);
                web.setOnApplyWindowInsetsListener((v,insets)->{
                    int mask=WindowInsets.Type.displayCutout()|(immersive?0:WindowInsets.Type.systemBars());
                    android.graphics.Insets i=insets.getInsets(mask);
                    ViewGroup.MarginLayoutParams lp=(ViewGroup.MarginLayoutParams)v.getLayoutParams();
                    if(lp.leftMargin!=i.left||lp.topMargin!=i.top||lp.rightMargin!=i.right||lp.bottomMargin!=i.bottom){
                        lp.setMargins(i.left,i.top,i.right,i.bottom);v.setLayoutParams(lp);
                    }
                    return WindowInsets.CONSUMED;
                });
            }
            display();
            boolean begin=state==null&&getIntent().getBooleanExtra("begin",false);
            String html="<!doctype html><html lang='zh-CN'><head><meta charset='utf-8'>"+
                "<meta name='viewport' content='width=device-width,initial-scale=1,maximum-scale=1'>"+
                "<meta http-equiv='Content-Security-Policy' content=\"default-src 'none'; img-src data:; style-src 'unsafe-inline'; script-src 'unsafe-inline'\">"+
                "<style>body{margin:0}"+asset("novel.css")+"</style></head><body><script>"+
                asset("novel.js")+"\nPaperNovel.open('"+volume+"',"+begin+");</script></body></html>";
            web.loadDataWithBaseURL("https://paperferry.invalid/",html,"text/html","utf-8",null);
        }catch(Exception e){Toast.makeText(this,"无法启动小说阅读器，请检查系统 WebView",Toast.LENGTH_LONG).show();finish();}
    }
    private final class Bridge {
        @JavascriptInterface public void request(int callback,String payload){
            if(disposed||payload==null||payload.length()>4096)return;
            try{queue.execute(()->{
                if(disposed)return;
                JSONObject answer;
                try{
                    if(session==null)session=store.await().novels.new Session("phone");
                    JSONObject input=new JSONObject(payload);
                    input.put("vol",volume);
                    answer=session.request(input);
                }catch(Exception e){answer=obj("error",PhoneStore.error(e));}
                String json=JSONObject.quote(answer.toString()).replace("\u2028","\\u2028").replace("\u2029","\\u2029");
                ui.post(()->{if(!disposed)web.evaluateJavascript("PaperNovel.reply("+callback+","+json+")",null);});
            });}catch(RejectedExecutionException stopped){/* Destroyed while returning to the shelf. */}
        }
        @JavascriptInterface public void displayOptions(boolean full,boolean on,boolean volumeKeys,int level,boolean hasMenu){
            ui.post(()->{
                if(disposed)return;
                menu=hasMenu;
                if(immersive==full&&awake==on&&keys==volumeKeys&&brightness==level)return;
                immersive=full;awake=on;keys=volumeKeys;brightness=Math.max(0,Math.min(100,level));display();
            });
        }
        @JavascriptInterface public int currentLight(){
            if(brightness>0)return brightness;
            int value=android.provider.Settings.System.getInt(getContentResolver(),
                    android.provider.Settings.System.SCREEN_BRIGHTNESS,191);
            return Math.round(Math.max(1,Math.min(255,value))*100f/255);
        }
        @JavascriptInterface public void readingKeys(boolean swap,int speed,int lock){
            ui.post(()->{
                if(disposed)return;
                volumeReverse=swap;
                volumeInterval=speed==0?420:speed==2?135:240;
                if(lock==orientation)return;
                orientation=lock;
                int mode=lock==1?android.content.pm.ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT:
                        lock==2?android.content.pm.ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE:
                                android.content.pm.ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED;
                if(getRequestedOrientation()!=mode)setRequestedOrientation(mode);
            });
        }
        @JavascriptInterface public void metric(String name,int ms,int count,int code){
            if(!disposed&&name!=null)store.log.novel("phone",name,ms,count,code);
        }
        @JavascriptInterface public int battery(){
            BatteryManager b=getSystemService(BatteryManager.class);
            return b==null?-1:b.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY);
        }
        @JavascriptInterface public void push(){
            ui.post(()->{
                if(disposed||paused||session==null||!volume.equals(session.shown.optString("vol")))return;
                Services.push(new Ui(NovelActivity.this),session.shown);
            });
        }
        @JavascriptInterface public void exit(){ui.post(()->{if(!disposed)finish();});}
    }
    @Override public void onBackPressed(){
        if(web==null){finish();return;}
        web.evaluateJavascript("window.PaperNovel ? PaperNovel.back() : false",value->{
            if(!"true".equals(value)&&!disposed)finish();
        });
    }
    @Override protected void onPause(){
        paused=true;display();
        if(web!=null){
            // Let the page submit its last scroll anchor before suspending the WebView.
            web.evaluateJavascript("window.PaperNovel && PaperNovel.pause()",result->{
                if(paused&&!disposed&&web!=null)web.onPause();
            });
        }
        queue.execute(()->{if(session!=null)session.pause();});super.onPause();
    }
    @Override protected void onResume(){
        super.onResume();paused=false;display();
        if(web!=null){web.onResume();web.evaluateJavascript("window.PaperNovel && PaperNovel.resume()",null);}
    }
    @Override protected void onDestroy(){
        disposed=true;
        if(web!=null){web.removeJavascriptInterface("FerryPhone");web.stopLoading();web.destroy();web=null;}
        queue.execute(()->{if(session!=null)session.close();});queue.shutdown();
        super.onDestroy();
    }
}
