package lab.ns2;

import android.app.*;
import android.content.*;
import android.content.pm.PackageManager;
import android.graphics.*;
import android.graphics.drawable.GradientDrawable;
import android.os.*;
import android.text.InputType;
import android.view.*;
import android.widget.*;
import java.io.*;
import java.net.*;
import java.util.*;
import java.util.concurrent.*;

public final class MainActivity extends Activity {
    Studio studio;
    SharedPreferences prefs;
    Records db;
    private final Handler ui=new Handler(Looper.getMainLooper());
    private final Runnable tick=new Runnable(){
        public void run(){studio.tick();ui.postDelayed(this,1500);}
    };
    void toast(String t){Toast.makeText(this,t,Toast.LENGTH_LONG).show();}
    @Override public void onCreate(Bundle saved){
        setTheme(R.style.Lab);
        super.onCreate(saved);
        prefs=getSharedPreferences("lab",0);db=LabService.records(this);
        db.log.phone("phone","create","restore",saved!=null);
        studio=new Studio(this,saved);
        if(ServiceStatus.SHOW.equals(getIntent().getAction()))openService();
    }
    @Override protected void onNewIntent(Intent intent){
        super.onNewIntent(intent);setIntent(intent);
        if(ServiceStatus.SHOW.equals(intent.getAction()))openService();
    }
    private void openService(){studio.tab("service");getIntent().setAction(null);}
    @Override protected void onSaveInstanceState(Bundle b){super.onSaveInstanceState(b);studio.save(b);}
    @Override protected void onResume(){super.onResume();db.log.phone("phone","resume");ui.post(tick);studio.resume();}
    @Override public void onWindowFocusChanged(boolean focus){
        super.onWindowFocusChanged(focus);
        if(db!=null)db.log.detail("phone","windowFocus","focused",focus);
        if(focus&&studio!=null)studio.recoverCovers();
    }
    @Override public void onTrimMemory(int level){
        super.onTrimMemory(level);
        if(db!=null)db.log.phone("phone","trim","level",level);
        // UI_HIDDEN is a normal app switch, not a low-memory signal.
        if(studio!=null&&level>=TRIM_MEMORY_RUNNING_LOW&&level!=TRIM_MEMORY_UI_HIDDEN){
            studio.store.artwork.clear();
            LabServer server=LabService.server;
            if(server!=null&&server.hub!=null)server.hub.bands.clear();
        }
    }
    @Override protected void onPause(){db.log.phone("phone","pause");ui.removeCallbacks(tick);studio.services.wizard.pause();super.onPause();}
    @Override protected void onDestroy(){
        if(studio!=null)studio.about.dismiss();
        super.onDestroy();
    }
    @Override public void onBackPressed(){if(!studio.back())super.onBackPressed();}
    void launch(Intent intent){
        try{
            startForegroundService(intent);
            if(Build.VERSION.SDK_INT>=33&&checkSelfPermission("android.permission.POST_NOTIFICATIONS")!=PackageManager.PERMISSION_GRANTED)
                requestPermissions(new String[]{"android.permission.POST_NOTIFICATIONS"},17);
        }catch(Exception e){toast(LabService.error(this,"启动请求",prefs.getInt("port",8080),e));}
    }
    void chooseExport(int code){
        startActivityForResult(studio.store.picker(code>=40?PhoneStore.Folder.LOGS:PhoneStore.Folder.BACKUPS,null),code);
    }
    @Override protected void onActivityResult(int request,int result,Intent data){
        super.onActivityResult(request,result,data);
        if(request>=30){studio.result(request,result,data);return;}
    }
}
