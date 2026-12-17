package lab.ns2;

import android.os.Looper;
import android.content.Intent;
import java.io.File;
import java.util.Arrays;
import org.json.JSONObject;
import org.junit.Test;
import static org.junit.Assert.*;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.LooperMode;
import static org.robolectric.Shadows.shadowOf;

@RunWith(RobolectricTestRunner.class)
@Config(sdk=35)
@LooperMode(LooperMode.Mode.PAUSED)
public class PublicReaderTest {
    @Test public void launchAndService() throws Exception {
        try(org.robolectric.android.controller.ActivityController<MainActivity> c=Robolectric.buildActivity(MainActivity.class).setup()){
            MainActivity a=c.get();
            assertNotNull(a.studio);
            a.studio.tab("service");
            shadowOf(Looper.getMainLooper()).idle();
            assertNotNull(a.getWindow().getDecorView());
            assertEquals("lab.ns2.browser",a.getPackageName());
            assertEquals("1.5.0+13",LabServer.VERSION);
            assertNull(LabService.server);
        }
    }
    @Test @Config(qualifiers="zh-rCN")
    public void chineseLauncher() {
        android.content.Context ctx=RuntimeEnvironment.getApplication();
        assertEquals("纸渡",ctx.getString(R.string.app_name));
        assertEquals(R.string.app_name,ctx.getApplicationInfo().labelRes);
        assertNotNull(ctx.getDrawable(R.mipmap.paperferry));
        assertNotNull(ctx.getDrawable(R.drawable.pf_notification));
    }
    @Test @Config(sdk=34,qualifiers="en-rUS")
    public void englishLauncherAndSplashDrawable() {
        android.content.Context ctx=RuntimeEnvironment.getApplication();
        assertEquals("PaperFerry",ctx.getString(R.string.app_name));
        assertNotNull(ctx.getDrawable(R.mipmap.paperferry));
        assertNotNull(ctx.getDrawable(R.drawable.pf_start));
    }
    @Test public void oldEntryTargets() throws Exception {
        for(int n=0;n<5;n++){
            Portal.Config c=new Portal.Config(0,n);
            assertEquals("/shelf",c.path);
        }
        android.content.Context a=RuntimeEnvironment.getApplication();
        ServicePlan both=ServicePlan.request(a,new Intent(LabService.ENABLE).putExtra("ip","127.0.0.1").putExtra("target",0),null);
        assertTrue(both.serveProxy);assertEquals(4,both.target);
        ServicePlan web=ServicePlan.request(a,new Intent(LabService.DISABLE),both);
        assertFalse(web.serveProxy);assertEquals(both.port,web.port);
        assertEquals(both.ip,web.ip);
    }
    @Test public void onlyReadingAssets() throws Exception {
        String[] files=RuntimeEnvironment.getApplication().getAssets().list("");
        assertTrue(Arrays.asList(files).contains("shelf.html"));
        for(String old:new String[]{"index.html","app.js","plain.html","media","a.js","j.js"})
            assertFalse(Arrays.asList(files).contains(old));
    }
}
