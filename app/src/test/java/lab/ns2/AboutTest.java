package lab.ns2;

import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Intent;
import android.net.Uri;
import android.os.Looper;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.LooperMode;
import org.robolectric.shadows.ShadowDialog;
import org.robolectric.util.ReflectionHelpers;
import static lab.ns2.ImportTest.find;
import static org.junit.Assert.*;
import static org.robolectric.Shadows.shadowOf;

@RunWith(RobolectricTestRunner.class)
@Config(sdk=35)
@LooperMode(LooperMode.Mode.PAUSED)
public class AboutTest {
    static final String GITHUB="https://github.com/loumengxinshang/PaperFerry";
    static final String BAIDU="https://pan.baidu.com/s/13ASSmEvAa1wQIhvqdr8mjg";
    ActivityController<MainActivity> controller;
    MainActivity activity;
    Studio ui;
    ClipboardManager clipboard;

    @Before public void start()throws Exception{
        ReflectionHelpers.setStaticField(PhoneStore.class,"shared",null);
        controller=Robolectric.buildActivity(MainActivity.class).setup();
        activity=controller.get();ui=activity.studio;
        ImportTest.await(()->ui.ready&&!ui.loading);
        clipboard=activity.getSystemService(ClipboardManager.class);
        clipboard.setPrimaryClip(ClipData.newPlainText("test","unchanged"));
        ui.tab("settings");
        assertNull(find(ui.content,"百度网盘"));
        tap(ui.content,"关于纸渡");
        assertEquals("about",ui.page);
        assertNull(next());
        assertEquals("unchanged",clip());
    }
    @After public void finish(){
        if(controller!=null)controller.close();
    }
    private View button(View root,String text){
        View node=find(root,text);
        assertNotNull(text,node);
        while(!node.isClickable())node=(View)node.getParent();
        return node;
    }
    private void tap(View root,String text){assertTrue(button(root,text).performClick());}
    private Intent next(){return shadowOf(activity).getNextStartedActivity();}
    private String clip(){return clipboard.getPrimaryClip().getItemAt(0).getText().toString();}
    private void opened(String address){
        Intent i=next();
        assertNotNull(i);assertEquals(Intent.ACTION_VIEW,i.getAction());
        assertEquals(address,Uri.decode(i.getDataString()));assertNull(next());
    }

    @Test public void aboutHasLocalInfoAndReturnsToSettingsAfterRecreation(){
        assertNotNull(find(ui.content,"纸渡 PaperFerry"));
        assertNotNull(find(ui.content,LabServer.VERSION));
        assertTrue(GuideTest.text(ui.content).contains("明文 HTTP"));
        assertNull(find(ui.content,"检查更新"));
        controller.recreate();
        activity=controller.get();ui=activity.studio;
        shadowOf(Looper.getMainLooper()).idle();
        assertEquals("about",ui.page);
        assertNull(next());
        assertTrue(ui.back());assertEquals("settings",ui.page);
    }

    @Test public void repositoryAndHelpOnlyCopyTheirExactUrls(){
        assertFalse(find(ui.content,"GitHub").isClickable());
        tap(ui.content,"复制GitHub 仓库地址");
        assertEquals(GITHUB,clip());assertNull(next());
        tap(ui.content,"使用教程");
        assertEquals(GITHUB+"/blob/main/docs/使用指南.md",clip());assertNull(next());
        tap(ui.content,"更新记录");
        assertEquals(GITHUB+"/releases",clip());assertNull(next());
        tap(ui.content,"问题反馈");
        assertEquals(GITHUB+"/issues",clip());assertNull(next());
        assertEquals("about",ui.page);
        tap(ui.content,"返回");assertEquals("settings",ui.page);
    }

    private void assertAddress(String url,String action){
        TextView text=(TextView)find(ui.content,url);
        assertNotNull(text);assertFalse(text.isClickable());
        assertEquals(0,text.getUrls().length);
        assertNull(text.getEllipsize());
        LinearLayout row=(LinearLayout)text.getParent();
        TextView copy=(TextView)button(row,action);
        assertEquals("复制",copy.getText().toString());
        assertSame(row,copy.getParent());
        row.measure(View.MeasureSpec.makeMeasureSpec(ui.dp(248),View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(0,View.MeasureSpec.UNSPECIFIED));
        row.layout(0,0,row.getMeasuredWidth(),row.getMeasuredHeight());
        assertTrue(text.getWidth()>0);
        assertTrue(copy.getLeft()>text.getRight());
        assertTrue(copy.getRight()<=row.getWidth());
        assertTrue(copy.getHeight()>=ui.dp(48));
        assertTrue(copy.getWidth()>=ui.dp(48));
        assertEquals(url.length(),text.getLayout().getLineEnd(text.getLineCount()-1));
    }

    @Test @Config(qualifiers="w320dp-h568dp-night")
    public void bothFullAddressesHaveAdjacentCopyButtonsOnNarrowScreens(){
        assertAddress(BAIDU,"复制网盘链接和提取码");
        assertAddress(GITHUB,"复制GitHub 仓库地址");
        assertNotNull(find(ui.content,"m9dx"));
        assertEquals("unchanged",clip());assertNull(next());
    }

    @Test public void inlineBaiduActionsCopyOrExplicitlyOpen(){
        tap(ui.content,"复制提取码");
        assertEquals("m9dx",clip());assertNull(next());
        tap(ui.content,"复制网盘链接和提取码");
        assertEquals(BAIDU+"\n提取码：m9dx",clip());assertNull(next());
        tap(ui.content,"打开百度网盘");
        opened(BAIDU+"?pwd=m9dx");
        assertEquals("about",ui.page);
    }

    @Test public void shareUsesSystemChooserWithOnlyPublicText(){
        tap(ui.content,"分享纸渡给朋友");
        Intent chooser=next();
        assertEquals(Intent.ACTION_CHOOSER,chooser.getAction());
        Intent send=chooser.getParcelableExtra(Intent.EXTRA_INTENT);
        assertEquals(Intent.ACTION_SEND,send.getAction());assertEquals("text/plain",send.getType());
        assertEquals("纸渡 PaperFerry\n用 Switch 2 看漫画、读小说。\n\n百度网盘下载：\n"+
                BAIDU+"\n提取码：m9dx\n\nGitHub：\n"+GITHUB,send.getStringExtra(Intent.EXTRA_TEXT));
        assertNull(send.getData());assertFalse(send.hasExtra(Intent.EXTRA_STREAM));
        assertNull(send.getPackage());assertNull(next());assertEquals("unchanged",clip());
    }

    @Test public void missingBrowserOffersCopyWithoutWritingClipboardOnFailure(){
        shadowOf(activity.getApplication()).checkActivities(true);
        try{
            tap(ui.content,"打开百度网盘");
            AlertDialog fallback=(AlertDialog)ShadowDialog.getLatestDialog();
            assertTrue(fallback.isShowing());assertEquals("unchanged",clip());
            assertTrue(fallback.getButton(AlertDialog.BUTTON_POSITIVE).performClick());
            shadowOf(Looper.getMainLooper()).idle();
            assertEquals(BAIDU+"\n提取码：m9dx",clip());assertEquals("about",ui.page);
        }finally{shadowOf(activity.getApplication()).checkActivities(false);}
    }
}
