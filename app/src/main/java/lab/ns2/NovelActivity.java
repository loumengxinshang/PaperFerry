package lab.ns2;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.webkit.*;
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
    private Fiction.Session session;
    private String volume;
    private volatile boolean disposed;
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
                    android.graphics.Insets i=insets.getInsets(android.view.WindowInsets.Type.systemBars()|
                        android.view.WindowInsets.Type.displayCutout());
                    v.setPadding(i.left,i.top,i.right,i.bottom);return insets;
                });
            }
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
        @JavascriptInterface public void exit(){ui.post(()->{if(!disposed)finish();});}
    }
    @Override public void onBackPressed(){
        if(web==null){finish();return;}
        web.evaluateJavascript("window.PaperNovel ? PaperNovel.back() : false",value->{
            if(!"true".equals(value)&&!disposed)finish();
        });
    }
    @Override protected void onPause(){
        if(web!=null){web.evaluateJavascript("window.PaperNovel && PaperNovel.pause()",null);web.onPause();}
        queue.execute(()->{if(session!=null)session.pause();});super.onPause();
    }
    @Override protected void onResume(){
        super.onResume();
        if(web!=null){web.onResume();web.evaluateJavascript("window.PaperNovel && PaperNovel.resume()",null);}
    }
    @Override protected void onDestroy(){
        disposed=true;
        if(web!=null){web.removeJavascriptInterface("FerryPhone");web.stopLoading();web.destroy();web=null;}
        queue.execute(()->{if(session!=null)session.close();});queue.shutdown();
        super.onDestroy();
    }
}
