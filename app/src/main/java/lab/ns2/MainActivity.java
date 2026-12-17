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
        studio=new Studio(this,saved);
        if(ServiceStatus.SHOW.equals(getIntent().getAction()))openService();
    }
    @Override protected void onNewIntent(Intent intent){
        super.onNewIntent(intent);setIntent(intent);
        if(ServiceStatus.SHOW.equals(intent.getAction()))openService();
    }
    private void openService(){studio.tab("service");getIntent().setAction(null);}
    @Override protected void onSaveInstanceState(Bundle b){super.onSaveInstanceState(b);studio.save(b);}
    @Override protected void onResume(){super.onResume();ui.post(tick);studio.resume();}
    @Override protected void onPause(){ui.removeCallbacks(tick);super.onPause();}
    @Override public void onBackPressed(){if(!studio.back())super.onBackPressed();}
    void launch(Intent intent){
        try{
            startForegroundService(intent);
            if(Build.VERSION.SDK_INT>=33&&checkSelfPermission("android.permission.POST_NOTIFICATIONS")!=PackageManager.PERMISSION_GRANTED)
                requestPermissions(new String[]{"android.permission.POST_NOTIFICATIONS"},17);
        }catch(Exception e){toast(LabService.error(this,"启动请求",prefs.getInt("port",8080),e));}
    }
    void chooseExport(int code){
        toast("请在书库来源以外选择导出文件夹");
        startActivityForResult(PhoneStore.picker(true),code);
    }
    @Override protected void onActivityResult(int request,int result,Intent data){
        super.onActivityResult(request,result,data);
        if(request>=30){studio.result(request,result,data);return;}
    }
}
