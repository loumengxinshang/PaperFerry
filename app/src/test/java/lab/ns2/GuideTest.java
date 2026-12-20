package lab.ns2;

import android.os.Bundle;
import android.view.*;
import android.widget.TextView;
import java.io.*;
import java.nio.file.Files;
import java.util.*;
import org.junit.*;
import org.junit.runner.RunWith;
import org.robolectric.*;
import org.robolectric.annotation.*;
import org.robolectric.shadows.ShadowToast;
import static lab.ns2.ImportTest.*;
import static lab.ns2.Records.obj;
import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
@Config(sdk=35)
@LooperMode(LooperMode.Mode.PAUSED)
public class GuideTest {
    static final String LOCKED="刚打开就提示「无法使用该功能」";
    static final String WINDOW="读了约 20 分钟，窗口关了";
    static final String IP="192.168.43.1";
    static String text(View v){
        StringBuilder b=new StringBuilder(Objects.toString(v.getContentDescription(),""));
        if(v instanceof TextView)b.append(((TextView)v).getText());
        if(v instanceof ViewGroup){
            ViewGroup g=(ViewGroup)v;
            for(int i=0;i<g.getChildCount();i++)b.append(text(g.getChildAt(i)));
        }
        return b.toString();
    }
    static void clean(Studio s){
        String ui=text(s.root);
        for(String forbidden:new String[]{"eShop","风控","无法使用该功能"})assertFalse(ui,ui.contains(forbidden));
    }
    static void tap(Studio s,String label){
        View v=find(s.root,label);assertNotNull(label+" in "+text(s.root),v);
        if(!v.isClickable())v=(View)v.getParent();
        assertTrue(label,v.performClick());
    }
    @Test public void firstRunHidesRecoveryEvenAfterFailuresAndRestore()throws Exception{
        try(org.robolectric.android.controller.ActivityController<MainActivity> c=Robolectric.buildActivity(MainActivity.class).setup()){
            Studio s=c.get().studio;
            await(()->s.ready);
            s.options.edit().putString("proxyIp",IP).putInt("proxyPort",9999).apply();
            s.tab("home");clean(s);tap(s,"第一次连接 Switch 2？查看引导");clean(s);
            tap(s,"遇到问题");clean(s);tap(s,"找不到代理设置");clean(s);
            tap(s,"遇到问题");tap(s,"保存后没有出现登录提示");
            await(()->find(s.content,"检查手机服务")!=null);
            clean(s);tap(s,"遇到问题");clean(s);tap(s,"回到刚才的步骤");
            Bundle state=new Bundle();s.save(state);
            Studio restored=new Studio(c.get(),state);await(()->restored.ready);
            assertEquals("guide",restored.page);tap(restored,"遇到问题");clean(restored);
            assertFalse(restored.services.wizard.known());
        }
    }
    @Test public void onlyExplicitChoiceOnSubsequentAttemptOpensRecovery()throws Exception{
        try(org.robolectric.android.controller.ActivityController<MainActivity> c=Robolectric.buildActivity(MainActivity.class).setup()){
            Studio s=c.get().studio;await(()->s.ready);
            s.go("guide");
            ConnectionGuide.remember(s.options,IP,9585,true);
            s.redraw();tap(s,"遇到问题");clean(s); // still the first attempt
            s.tab("home");
            assertNull(find(s.content,"第一次连接 Switch 2？查看引导"));
            s.go("guide");clean(s);tap(s,"遇到问题");
            assertFalse(text(s.root).contains("eShop"));
            tap(s,WINDOW);clean(s);assertTrue(text(s.root).contains("继续阅读"));
            assertTrue(s.back());tap(s,LOCKED);assertTrue(text(s.root).contains("Nintendo eShop"));
            assertTrue(text(s.root).contains("恢复代理设置"));
            Bundle state=new Bundle();s.save(state);
            assertTrue(s.back());assertFalse(text(s.root).contains("eShop"));
            Studio restored=new Studio(c.get(),state);await(()->restored.ready);
            clean(restored);
        }
    }
    @Test public void staleHistoryDoesNotAuthorizeRecoveryAndDiagnosticsDoNotTriggerIt()throws Exception{
        try(org.robolectric.android.controller.ActivityController<MainActivity> c=Robolectric.buildActivity(MainActivity.class).setup()){
            Studio s=c.get().studio;await(()->s.ready);
            ConnectionGuide.remember(s.options,IP,9555,true);s.go("guide");tap(s,"遇到问题");
            tap(s,"保存后没有出现登录提示");
            await(()->find(s.content,"检查手机服务")!=null);clean(s);
            tap(s,"遇到问题");assertFalse(text(s.root).contains("eShop"));
            s.options.edit().clear().commit();s.redraw();clean(s);
            tap(s,"回到刚才的步骤");clean(s);
        }
    }
    @Test public void candidatesIgnoreMobileAndVpnAndDontGuessOnAmbiguity(){
        Map<String,String> local=new LinkedHashMap<>();
        local.put("10.2.3.4","rmnet_data0");local.put("10.3.1.2","tun0");
        local.put("169.254.0.3","ap1");local.put("192.168.0.36","wlan0");local.put(IP,"ap0");
        Map<String,String> allowed=ConnectionGuide.gateways(local);
        assertEquals(2,allowed.size());
        assertEquals(IP,ConnectionGuide.suggest(allowed,Collections.singletonList("192.168.0.36")));
        allowed.put("172.18.10.1","swlan0");
        assertEquals("",ConnectionGuide.suggest(allowed,null));
        assertEquals("",ConnectionGuide.suggest(allowed,new ArrayList<>()));
        assertEquals("",ConnectionGuide.suggest(Collections.emptyMap(),null));
        allowed.remove("172.18.10.1");allowed.put(IP,"bridge0");
        assertEquals("",ConnectionGuide.suggest(allowed,null));
    }
    @Test public void noConfirmationFromOtherClientsOrIncompletePages()throws Exception{
        Library db=PhoneStore.get(RuntimeEnvironment.getApplication()).await();
        try(ReaderHub hub=new ReaderHub(db)){
            List<String> hits=new ArrayList<>();
            hub.onOpened=(ip,port,home)->hits.add(ip+":"+port+":"+home);
            hub.arrival("a","pad",IP,9876);hub.landing("a","page-1","other","test");
            String direct=hub.request("other",obj("op","join","run",1)).getString("id");
            hub.request("other",obj("op","poll","id",direct,"poll",1,"scene","home","visible",true));
            assertFalse(hub.portalOnline());
            hub.arrival("b","pad",IP,9876);hub.landing("b","page-2","pad","test");
            String valid=hub.request("pad",obj("op","join","run",2)).getString("id");
            hub.request("pad",obj("op","poll","id",valid,"poll",1,"scene","home","visible",false));
            hub.request("pad",obj("op","poll","id",valid,"poll",2,"scene","home","busy",true,"visible",true));
            hub.request("pad",obj("op","poll","id",valid,"poll",3,"scene","home"));
            hub.request("pad",obj("op","poll","id",valid,"poll",4,"visible",true));
            assertTrue(hits.isEmpty());assertFalse(hub.portalOnline());
            for(int seq=5;seq<8;seq++)hub.request("pad",obj("op","poll","id",valid,"poll",seq,"scene","novel","busy",true,"visible",true));
            assertTrue(hub.portalOnline());assertEquals(Collections.singletonList(IP+":9876:false"),hits);
            for(int seq=8;seq<11;seq++)hub.request("pad",obj("op","poll","id",valid,"poll",seq,"scene","home","visible",true));
            assertEquals(Arrays.asList(IP+":9876:false",IP+":9876:true"),hits);
            hub.request("pad",obj("op","leave","id",valid));assertFalse(hub.portalOnline());
        }
    }

    private static String local(String ip,int port,String host,String url)throws IOException{
        try(java.net.Socket socket=new java.net.Socket(ip,port,java.net.InetAddress.getByName("127.0.0.1"),0)){
            socket.setSoTimeout(3000);
            socket.getOutputStream().write(("GET "+url+" HTTP/1.1\r\nHost: "+host+"\r\nUser-Agent: guide-test\r\n\r\n").getBytes("UTF-8"));
            ByteArrayOutputStream out=new ByteArrayOutputStream();byte[] buffer=new byte[4096];
            int count;while((count=socket.getInputStream().read(buffer))>0)out.write(buffer,0,count);
            return out.toString("UTF-8");
        }
    }
    private static void expectStep(Studio s,String step){
        assertNotNull(text(s.content),find(s.content,"当前步骤，"+step));
        if(!step.equals("进入书架")){
            TextView last=(TextView)find(s.content,"进入书架");
            assertEquals(s.muted,last.getCurrentTextColor());
            assertNull(find(s.content,"当前步骤，进入书架"));
        }
    }
    private static void expectEndpoint(Studio s,Portal p){
        TextView value=(TextView)find(s.content,p.address);
        assertNotNull(text(s.content),value);
        assertNotNull(find(s.content,String.valueOf(p.port)));
        assertFalse(text(s.content).contains(IP));
        int w=s.dp(s.width()),h=s.dp(680);
        s.root.measure(View.MeasureSpec.makeMeasureSpec(w,View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(h,View.MeasureSpec.EXACTLY));
        s.root.layout(0,0,w,h);
        assertTrue(value.getWidth()>0);
        assertEquals(1,value.getLineCount());
        assertEquals(0,value.getLayout().getEllipsisCount(0));
        assertEquals(p.address.length(),value.getLayout().getLineEnd(0));
        assertTrue(value.getPaint().measureText(p.address)<=value.getWidth()-value.getPaddingLeft()-value.getPaddingRight()+1);
    }
    @Test public void closeAlwaysReturnsHomeFromNestedHelp(){
        try(org.robolectric.android.controller.ActivityController<MainActivity> c=Robolectric.buildActivity(MainActivity.class).setup()){
            Studio s=c.get().studio;
            s.tab("service");tap(s,"连接向导");expectStep(s,"手机热点");
            tap(s,"遇到问题");clean(s);expectStep(s,"手机热点");
            tap(s,"找不到代理设置");expectStep(s,"主机设置");
            tap(s,"退出向导，返回首页");
            assertEquals("home",s.page);assertTrue(s.trail.isEmpty());assertFalse(s.back());
        }
    }
    @Test @Config(qualifiers="zh-rCN-w360dp-h720dp")
    public void changedListenerReplacesDisplayedValuesAndClearsOldConfirmation()throws Exception{
        try(org.robolectric.android.controller.ActivityController<MainActivity> c=Robolectric.buildActivity(MainActivity.class).setup()){
            MainActivity a=c.get();Studio s=a.studio;await(()->s.ready);
            try(LabServer web=new LabServer(null,a.db,obj(),0,true,s.lib)){
                LabService.server=web;
                Portal first=web.portal=new Portal(web,a.db,"127.100.110.120",0,new Portal.Config(0,4));
                web.readerAddress=first.address;
                s.options.edit().putString("proxyIp",IP).putInt("proxyPort",9999).apply();
                ConnectionGuide.remember(s.options,IP,9999,true);
                s.tab("service");assertEquals(first.address,s.services.gateway.getText().toString());
                tap(s,"连接向导");expectEndpoint(s,first);expectStep(s,"主机设置");
                tap(s,"找不到这个页面");expectEndpoint(s,first);
                assertNotNull(find(s.content,"主机代理设置示意图，服务器 "+first.address+"，端口 "+first.port+"，自动验证关闭"));
                tap(s,"下一项");assertNotNull(find(s.content,"服务器   "+first.address));
                tap(s,"查看需要填写的值");assertNull(find(s.root,"查看连接进度"));
                expectStep(s,"主机设置");expectEndpoint(s,first);
                web.hub.arrival("old","pad",first.address,first.port);
                web.hub.landing("old","page-2","pad","test");
                String id=web.hub.request("pad",obj("op","join","run",2)).getString("id");
                web.hub.request("pad",obj("op","poll","id",id,"poll",1,"scene","home","visible",true));
                s.tick();expectStep(s,"进入书架");
                web.stopPortal();
                Portal next=web.portal=new Portal(web,a.db,"127.0.0.3",0,new Portal.Config(0,4));
                web.readerAddress=next.address;
                s.tick();expectStep(s,"主机设置");expectEndpoint(s,next);
                assertFalse(text(s.content).contains(first.address));
                assertTrue(s.content.getKeepScreenOn());
                tap(s,"退出向导，返回首页");assertEquals("home",s.page);
                assertTrue(s.trail.isEmpty());assertTrue(web.listening()&&next.listening());
                s.go("guide");assertTrue(s.content.getKeepScreenOn());
                tap(s,"退出向导，返回首页");
                assertEquals("home",s.page);assertFalse(s.content.getKeepScreenOn());
                assertTrue(web.listening()&&next.listening());s.tick();assertEquals("home",s.page);
            }finally{LabService.server=null;}
        }
    }
    @Test @Config(qualifiers="zh-rCN-w320dp-h640dp-night")
    public void runningProxyShowsRealPortAndWaitsForVisibleShelf()throws Exception{
        try(org.robolectric.android.controller.ActivityController<MainActivity> c=Robolectric.buildActivity(MainActivity.class).setup()){
            MainActivity a=c.get();Studio s=a.studio;await(()->s.ready);
            LabServer.Assets assets=new LabServer.Assets(){
                public InputStream open(String name)throws IOException{return a.getAssets().open(name);}
                public long size(String name)throws IOException{try(InputStream in=open(name)){return in.available();}}
            };
            try(LabServer web=new LabServer(assets,a.db,obj(),0,true,s.lib)){
                LabService.server=web;
                Portal p=web.portal=new Portal(web,a.db,"127.0.0.2",0,new Portal.Config(0,4));
                web.hub.onOpened=(addr,port,home)->ConnectionGuide.confirm(s.options,addr,port,home);
                assertTrue(Services.ping(web));assertFalse(s.services.wizard.known());
                s.options.edit().putString("proxyIp",IP).putInt("proxyPort",9999).apply();
                s.go("guide");assertNotNull(find(s.content,"在主机上填写代理"));
                expectStep(s,"主机设置");expectEndpoint(s,p);
                assertFalse(text(s.content).contains("/shelf"));clean(s);
                assertTrue(s.content.getKeepScreenOn());
                tap(s,"遇到问题");assertFalse(s.content.getKeepScreenOn());
                tap(s,"回到刚才的步骤");assertTrue(s.content.getKeepScreenOn());
                assertNull(find(s.root,"填写时保持手机亮屏"));
                assertNull(find(s.root,"查看连接进度"));
                s.tick();expectStep(s,"主机设置");expectEndpoint(s,p);
                assertNull(find(s.content,"已收到主机请求"));
                String reply=local(p.address,p.port,"ctest.cdn.nintendo.net","/");
                assertTrue(reply,reply.startsWith("HTTP/1.1 302"));
                await(()->web.hub.connection().done==2);
                await(()->find(s.content,"请在主机上点 OK")!=null);
                clean(s);assertFalse(s.content.getKeepScreenOn());
                tap(s,"退出向导，返回首页");
                tap(s,"第一次连接 Switch 2？查看引导");
                assertNotNull(find(s.content,"请在主机上点 OK"));
                expectStep(s,"主机设置");assertNull(find(s.content,p.address));
                tap(s,"查看代理设置");expectEndpoint(s,p);
                tap(s,"收起代理设置");assertNull(find(s.content,p.address));
                tap(s,"遇到问题");clean(s);tap(s,"回到刚才的步骤");clean(s);
                String route=reply.substring(reply.indexOf("/shelf?entry=")).split("\r\n")[0];
                String html=local("127.0.0.1",web.port,"127.0.0.1:"+web.port,route);
                assertTrue(html.contains("data-run=\""+web.session+"-"));
                String run=html.split("data-run=\"")[1].split("\"")[0];
                long doc=Long.parseLong(run.substring(run.lastIndexOf('-')+1));
                String id=web.hub.request("127.0.0.1",obj("op","join","run",doc)).getString("id");
                s.tick();assertNotNull(find(s.content,"正在打开书架"));clean(s);
                expectStep(s,"主机设置");tap(s,"查看代理设置");expectEndpoint(s,p);
                assertFalse(s.services.wizard.known());
                web.hub.request("127.0.0.1",obj("op","poll","id",id,"poll",1,"scene","home","visible",true));
                s.tick();assertTrue(s.services.wizard.known());assertNotNull(find(s.content,"已连接到 Switch 2"));
                expectStep(s,"进入书架");assertNull(find(s.content,p.address));
                assertNotNull(find(s.bar,"完成"));
                assertFalse(text(s.root).contains("试读"));
                assertNull(find(s.content,"导入自己的书"));
                assertNull(find(s.content,"先跳过，完成连接"));
                assertTrue(s.lib.index.sources.isEmpty());
                web.hub.request("127.0.0.1",obj("op","poll","id",id,"poll",2,"scene","home","visible",false));
                s.tick();tap(s,"遇到问题");clean(s);tap(s,"回到刚才的步骤");clean(s);
                web.hub.request("127.0.0.1",obj("op","poll","id",id,"poll",3,"scene","home","visible",true));
                s.tick();assertNotNull(find(s.content,"已连接到 Switch 2"));
                tap(s,"完成");assertEquals("home",s.page);
                assertNull(find(s.content,"第一次连接 Switch 2？查看引导"));
                assertTrue(s.lib.index.sources.isEmpty());assertTrue(web.hub.portalOnline());
                s.tab("service");tap(s,"连接向导");clean(s);
                assertNotNull(find(s.content,"先选中已经连过的热点"));expectEndpoint(s,p);
                web.hub.request("127.0.0.1",obj("op","leave","id",id));s.tick();
                expectStep(s,"主机设置");expectEndpoint(s,p);
                clean(s);tap(s,"遇到问题");assertNotNull(find(s.content,LOCKED));
                assertFalse(text(s.root).contains("eShop"));tap(s,LOCKED);
                assertTrue(text(s.root).contains("Nintendo eShop"));
                s.tab("service");assertNull(web.hub.linkChanged);
            }finally{LabService.server=null;}
        }
    }
    @Test public void homeIntroWaitsForRealShelfAndOnlyRemindsInForegroundOnce()throws Exception{
        try(org.robolectric.android.controller.ActivityController<MainActivity> c=Robolectric.buildActivity(MainActivity.class).setup()){
            MainActivity a=c.get();Studio s=a.studio;await(()->s.ready);
            c.windowFocusChanged(true);
            try(LabServer web=new LabServer(null,a.db,obj(),0,true,s.lib)){
                LabService.server=web;
                Portal p=web.portal=new Portal(web,a.db,"127.0.0.2",0,new Portal.Config(0,4));
                web.hub.onOpened=(addr,port,home)->ConnectionGuide.confirm(s.options,addr,port,home);
                String intro="第一次连接 Switch 2？查看引导";
                s.tab("home");tap(s,intro);tap(s,"退出向导，返回首页");
                int count=ShadowToast.shownToastCount();
                ConnectionGuide.confirm(s.options,p.address,p.port+1,true);s.tick();
                assertFalse(s.services.wizard.known());
                web.hub.arrival("key","pad",p.address,p.port);web.hub.landing("key","page-1","pad","test");
                String id=web.hub.request("pad",obj("op","join","run",1)).getString("id");
                web.hub.request("pad",obj("op","poll","id",id,"poll",1,"scene","novel","busy",true,"visible",true));
                assertTrue(s.services.wizard.known());assertFalse(s.services.wizard.hasSeenHome());
                s.redraw();s.tick();assertEquals(View.VISIBLE,find(s.content,intro).getVisibility());
                web.hub.request("pad",obj("op","poll","id",id,"poll",2,"scene","home","visible",false));
                web.hub.request("pad",obj("op","poll","id",id,"poll",3,"scene","home","busy",true,"visible",true));
                s.tick();assertEquals(View.VISIBLE,find(s.content,intro).getVisibility());
                c.windowFocusChanged(false);c.pause();
                web.hub.request("pad",obj("op","poll","id",id,"poll",4,"scene","home","visible",true));
                assertTrue(s.services.wizard.hasSeenHome());s.tick();
                assertEquals(count,ShadowToast.shownToastCount());
                c.resume();c.windowFocusChanged(true);s.tick();
                assertEquals(View.GONE,find(s.content,intro).getVisibility());
                assertEquals("以后可在「服务 → 连接向导」重新查看教程",ShadowToast.getTextOfLatestToast());
                ConnectionGuide.confirm(s.options,p.address,p.port,true);
                web.hub.request("pad",obj("op","leave","id",id));s.tick();s.tab("home");
                assertNull(find(s.content,intro));assertEquals(count+1,ShadowToast.shownToastCount());
                s.tab("service");tap(s,"连接向导");expectEndpoint(s,p);
            }finally{LabService.server=null;}
        }
    }
    @Test public void priorConfirmedInstallSkipsIntroAndReminder()throws Exception{
        try(org.robolectric.android.controller.ActivityController<MainActivity> c=Robolectric.buildActivity(MainActivity.class).setup()){
            Studio s=c.get().studio;await(()->s.ready);c.windowFocusChanged(true);
            s.options.edit().putBoolean("confirmedShelf",true).apply();
            int count=ShadowToast.shownToastCount();
            s.tab("home");assertNull(find(s.content,"第一次连接 Switch 2？查看引导"));
            ConnectionGuide.remember(s.options,IP,8888,true);s.tick();
            assertEquals(count,ShadowToast.shownToastCount());
            s.tab("service");tap(s,"连接向导");expectStep(s,"手机热点");
        }
    }
    @Test public void upgradeSkipsRetiredSourcesWithoutTouchingUsersBooksOrHistory()throws Exception{
        File root=Files.createTempDirectory("guideUpgrade").toFile();
        AndroidEngine engine=new AndroidEngine(RuntimeEnvironment.getApplication().getContentResolver());
        Library old=new Library(root,engine);
        Catalog.Source real=new ImportTest.Files("晚渡.txt","纸船/01.jpg").scan("书库",Catalog.AUTO,old.index);
        old.update(real);
        assertEquals(2,old.index.books.size());
        org.json.JSONObject positions=obj();
        for(String tree:new String[]{"paperferry:evening-v1","paperferry:boat-v1"}){
            boolean novel=tree.contains("evening");
            Catalog.Source source=new Catalog.Source(tree,novel?"晚渡":"纸船","book");
            String uri=tree+"/1";
            Catalog.Entry e=new Catalog.Entry(Catalog.key(uri),uri,novel?"晚渡.txt":"01.jpg",100,1);
            if(!novel){e.width=900;e.height=1260;}
            e.classify(source,Collections.singletonList(Catalog.key(tree)));
            source.files.add(e);old.update(source);
            positions.put(e.vol,obj("vol",e.vol,"page",1));
        }
        positions.put("missing",obj("vol","missing","page",2));
        File shelf=new File(root,"shelf.json");
        byte[] records=obj("schema",1,"books",obj("history",obj("positions",positions))).toString().getBytes("UTF-8");
        Files.write(shelf.toPath(),records);
        Library now=new Library(root,engine);
        assertFalse(now.requiresDataRecovery());assertFalse(now.requiresIndexRecovery());
        assertEquals(1,now.index.sources.size());assertEquals(real.tree,now.index.sources.get(0).tree);
        assertEquals(2,now.index.books.size());
        for(Catalog.Entry entry:real.files)assertTrue(now.enabled(entry.book));
        assertEquals(1,now.missing().size());assertEquals("missing",now.missing().get(0).getString("vol"));
        assertArrayEquals(records,Files.readAllBytes(shelf.toPath()));
        now.update(real);
        assertEquals(1,now.read("index.json").getJSONArray("sources").length());
    }
}
