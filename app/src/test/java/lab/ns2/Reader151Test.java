package lab.ns2;

import android.app.Activity;
import android.graphics.Bitmap;
import android.os.Looper;
import java.io.*;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipEntry;
import static java.nio.charset.StandardCharsets.UTF_8;
import java.nio.file.Files;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import org.json.JSONObject;
import java.time.LocalDate;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.*;
import org.robolectric.annotation.*;
import static lab.ns2.Catalog.*;
import static lab.ns2.Reading.*;
import static lab.ns2.Records.obj;
import static org.junit.Assert.*;
import static org.robolectric.Shadows.shadowOf;

@RunWith(RobolectricTestRunner.class)
@Config(sdk=35)
@LooperMode(LooperMode.Mode.PAUSED)
public class Reader151Test {
    final Library db;
    final Volume vol;
    final String book;
    public Reader151Test() throws Exception {
        db=new Library(Files.createTempDirectory("pf151").toFile(),new Engine(){
            public Document open(Volume v){
                return new Document(){
                    public int count(){return 100;}
                    public int[] size(int page){return new int[]{800,1200};}
                    public void close(){}
                };
            }
            public byte[] jpeg(Volume v,Render r){throw new AssertionError();}
        });
        Source src=new ImportTest.Files("PDF单页/01.pdf","PDF单页/02.pdf").scan("海岛",AUTO,db.index);
        db.update(src);
        vol=db.index.volumes.values().iterator().next();book=vol.edition.book.id;
    }
    JSONObject show(ReaderSession s,int seq,int page,long follow) throws Exception {
        s.plan(obj("vol",vol.id,"seq",seq,"page",page));
        JSONObject input=obj("seq",seq,"order",seq,"page",page);
        if(follow>=0){put(input,"accept",follow);put(input,"follow",true);}
        return s.display(input);
    }
    static long at(java.time.LocalDate day,int seconds){
        return day.atStartOfDay(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli()+seconds*1000L;
    }
    @Test public void timeUnionCorrectionsAndBackupStayIndependent()throws Exception {
        java.time.LocalDate day=java.time.LocalDate.now().minusDays(1);
        long start=at(day,19*3600),gen=db.generation,stamp=db.phoneGeneration;
        ReadingTime time=db.time;
        for(int t=0;t<=3600;t+=5){
            if(t<=1800)time.beat("a","phone",book,start+t*1000L,t<1800,0);
            if(t>=1200)time.beat("b","ns",book,start+t*1000L,t<3600,0);
        }
        ReadingTime.Summary sum=time.summary("",day);
        assertEquals(1800,sum.phone);assertEquals(2400,sum.ns);assertEquals(3600,sum.total);
        assertEquals(1,sum.days);assertEquals(1,sum.streak);
        db.editTime(book,"phone",day,2100);
        assertEquals(3900,time.summary(book,day).total);
        JSONObject backup=db.backup(false);
        db.editTime(book,"phone",day,0);assertEquals(2400,time.summary("",day).total);
        db.editTime(book,"phone",day,-1);assertEquals(3600,time.summary("",day).total);
        assertEquals(gen,db.generation);assertEquals(stamp,db.phoneGeneration);assertEquals(0,db.revision(book));
        db.restore(backup,false,true);
        Library reopened=new Library(db.root,db.engine);
        assertEquals(3900,reopened.time.summary("",day).total);
        backup.remove("readingTime");
        reopened.restore(backup,false,true);
        assertEquals(3900,reopened.time.summary("",day).total);
        reopened.editTime(book,"phone",day,-1);
        assertEquals(3600,reopened.time.summary("",day).total);
    }
    @Test public void idleAndGapsDoNotBillAndMidnightSplits(){
        java.time.LocalDate day=java.time.LocalDate.now().minusDays(2);
        long start=at(day,86398);ReadingTime t=db.time;
        t.beat("x","ns",book,start,true,0);
        t.beat("x","ns",book,start+5000,true,0);
        t.beat("x","ns",book,start+100000,true,301000);
        t.beat("x","ns",book,start+101000,false,301000);
        ReadingTime.Summary s=t.summary("",day.plusDays(1));
        assertEquals(2,s.days);assertEquals(5,s.total);assertEquals(3,s.today);assertEquals(2,s.streak);
        t.beat("x","ns",book,start+102000,true,600000);
        t.beat("x","ns",book,start+104000,true,600000);
        assertEquals(5,t.summary("",day.plusDays(1)).total);
    }
    @Test public void timeCheckpointsAndRejectsDamagedBackup()throws Exception {
        java.time.LocalDate day=java.time.LocalDate.now().minusDays(1);
        long start=at(day,3600);
        for(int t=0;t<=30;t+=2)db.heartbeat("phone","phone",book,true,0,start+t*1000);
        assertEquals(30,new Library(db.root,db.engine).time.summary("",day).total);
        JSONObject bad=db.backup(false);
        bad.getJSONArray("readingTime").getJSONObject(0).getJSONArray("spans").put(1,90000);
        try{db.restore(bad,false,true);fail("out-of-day span accepted");}catch(IllegalArgumentException expected){}
        assertEquals(30,db.time.summary("",day).total);
        db.heartbeat("phone","phone",book,false,0,start+32100);
        assertEquals(32,new Library(db.root,db.engine).time.summary("",day).total);
    }
    @Test public void idleCutoffAndEditsKeepTheOtherDeviceAccurate()throws Exception{
        ReadingTime t=new ReadingTime();
        java.time.LocalDate day=java.time.LocalDate.now().minusDays(2);
        long start=at(day,100);
        t.beat("s","ns",book,start,true,299000);
        t.beat("s","ns",book,start+3000,true,302000);
        assertFalse(t.tracking("s"));
        assertEquals(1,t.summary(book,day).total);
        t.beat("s","ns",book,start+8000,true,0);
        ReadingTime changed=ReadingTime.parse(t.export());
        changed.edit(book,"phone",day,60);t.applyEdit(changed);
        assertTrue(t.tracking("s"));
        t.beat("s","ns",book,start+11000,false,0);
        assertEquals(64,t.summary(book,day).total);
    }
    @Test public void cardWaitsForVisiblePollAndResetsAfterLastPeer()throws Exception{
        try(ReaderHub hub=new ReaderHub(db)){
            long[] t={101};hub.clock=()->t[0];
            int[] posts={0};hub.linkChanged=()->posts[0]++;
            assertEquals(0,hub.connection().done);
            hub.portalStep("local","a",1,true);
            assertEquals(1,hub.connection().done);
            hub.portalStep("local","a",2,true);
            assertEquals(2,hub.connection().done);
            hub.portalStep("other","a",3,true);
            assertEquals(2,hub.connection().done);
            hub.portalStep("local","a",3,true);
            String id=landed(hub,10).getString("id");
            assertEquals(3,hub.connection().done);
            assertEquals("等待连接",hub.presence().state);
            hub.request("local",obj("op","poll","id",id,"poll",1,"visible",false));
            assertEquals(3,hub.connection().done);
            hub.request("local",obj("op","poll","id",id,"poll",2,"visible",true));
            ReaderHub.Link live=hub.connection();
            assertEquals(4,live.done);assertEquals(15,live.mask);
            int calls=posts[0];
            hub.request("local",obj("op","poll","id",id,"poll",3));
            hub.portalStep("local","b",1,true);
            assertSame(live,hub.connection());assertEquals(calls,posts[0]);
            String other=hub.request("two",obj("op","join","run",31)).getString("id");
            hub.request("two",obj("op","poll","id",other,"poll",1));
            hub.request("local",obj("op","leave","id",id));
            assertSame(live,hub.connection());
            t[0]+=ReaderHub.LIVE+1;
            assertEquals(0,hub.connection().done);
            hub.portalStep("local","a",3,true);
            assertEquals(0,hub.connection().done);
            hub.request("two",obj("op","poll","id",other,"poll",2));
            assertEquals(8,hub.connection().mask);
            hub.request("two",obj("op","leave","id",other));
            assertEquals(0,hub.connection().done);
        }
    }
    @Test public void newAttemptDropsEarlierFailureAndUnrelatedResponses()throws Exception{
        try(ReaderHub hub=new ReaderHub(db)){
            hub.portalStep("local","a",1,true);
            hub.portalStep("local","a",2,false);
            assertEquals(1,hub.connection().failed);
            long round=hub.link.round;
            hub.portalStep("local","b",1,true);
            hub.portalStep("local","a",2,true);
            assertTrue(hub.link.round>round);assertEquals(-1,hub.link.failed);
            assertEquals(1,hub.link.done);
            hub.portalStep("local","b",2,true);
            hub.portalStep("local","b",3,false);
            assertEquals(2,hub.link.failed);
            hub.portalStep("local","b",3,true);
            assertEquals(-1,hub.link.failed);assertEquals(3,hub.link.done);
        }
    }
    @Test public void animationCoalescesEventsAndCannotReplayOnAttach(){
        ConnectionStrip.Timeline track=new ConnectionStrip.Timeline();
        ReaderHub.Link first=new ReaderHub.Link(0,0,-1,0,0);
        ReaderHub.Link last=new ReaderHub.Link(4,15,-1,0,10);
        track.accept(first,0,true);track.accept(last,10,true);
        track.advance(90);assertEquals(0,track.active);
        track.advance(201);assertEquals(1,track.active);
        track.advance(1100);assertEquals(4,track.active);assertTrue(track.complete(1100));
        track.accept(last,5000,true);assertFalse(track.complete(5000));
        track.accept(null,5000,false);track.accept(last,5001,true);
        assertFalse(track.complete(5001));
        track.accept(new ReaderHub.Link(0,0,-1,1,0),5200,true);
        assertEquals(0,track.active);
        track.accept(new ReaderHub.Link(4,8,-1,1,10),5300,true);
        assertEquals(3,track.active);
        track.advance(5800);assertTrue(track.complete(5800));
        track.accept(null,5810,false);assertFalse(track.complete(5810));
    }
    @Test @Config(qualifiers="zh-rCN-w320dp-h640dp")
    public void compactLinkReservesSpaceAndReleasesListener()throws Exception{
        try(org.robolectric.android.controller.ActivityController<MainActivity> c=Robolectric.buildActivity(MainActivity.class).setup()){
            Studio studio=c.get().studio;
            studio.tab("home");
            Services ui=studio.services;
            ConnectionStrip lane=ui.connection;
            assertNotNull(lane);
            android.view.View row=(android.view.View)lane.getParent();
            int width=ui.dp(264);
            row.measure(android.view.View.MeasureSpec.makeMeasureSpec(width,android.view.View.MeasureSpec.EXACTLY),0);
            row.layout(0,0,width,row.getMeasuredHeight());
            int x=lane.getLeft(),y=ui.compactPower.getLeft(),height=row.getHeight();
            assertTrue(x>=ui.dp(116));assertTrue(x+lane.getWidth()<=y);
            assertTrue(y+ui.compactPower.getWidth()<=width);
            assertTrue(ui.compactPower.getWidth()>=ui.dp(48));
            try(ReaderHub hub=new ReaderHub(db)){
                android.graphics.Canvas canvas=new android.graphics.Canvas();
                lane.bind(hub,hub.connection(),true);
                assertEquals("主机检测",lane.getContentDescription());
                hub.portalStep("test","entry",1,true);
                lane.bind(hub,hub.connection(),true);lane.draw(canvas);
                assertEquals("认证响应",lane.getContentDescription());
                hub.portalStep("test","entry",2,false);
                lane.bind(hub,hub.connection(),true);lane.draw(canvas);
                assertEquals("响应失败",lane.getContentDescription());
                assertEquals(x,lane.getLeft());assertEquals(y,ui.compactPower.getLeft());
                assertEquals(height,row.getHeight());assertNotNull(hub.linkChanged);
                lane.bind(null,null,false);
                assertNull(lane.getContentDescription());assertNull(hub.linkChanged);
                lane.bind(hub,hub.connection(),false);
                studio.tab("service");assertNull(hub.linkChanged);
            }
        }
    }
    private String beginAudit(ReaderHub hub,int run)throws Exception{
        String id=landed(hub,run).getString("id");
        hub.request("local",obj("id",id,"op","plan","vol",vol.id,"seq",1,"page",50));
        hub.request("local",obj("id",id,"op","display","seq",1,"order",1,"page",50,
                "audit",obj("seq",1,"startCount",2,"peak",100)));
        return id;
    }
    @Test public void cacheSummarySurvivesRestartAndRespectsClear()throws Exception{
        File dir=Files.createTempDirectory("pf-cache-history").toFile();
        Diagnostics log=db.log=new Diagnostics(dir,true,false);
        try(ReaderHub hub=new ReaderHub(db)){
            String id=beginAudit(hub,11);
            assertFalse(hub.request("local",obj("op","cacheHistory","id",id)).has("previous"));
            JSONObject done=obj("seq",1,"before",5,"released",5,"left",0,"checked",1,
                    "peak",38701002,"t48",999,"name","do-not-store","tier","not-a-number");
            hub.request("local",obj("op","home","id",id,"seq",2,"audit",done));
            // A late poll after home cannot reopen the completed reading.
            hub.request("local",obj("op","poll","id",id,"poll",1,"scene","read","audit",done));
            JSONObject result=hub.request("local",obj("op","cacheHistory","id",id)).getJSONObject("previous");
            assertEquals(1,result.getInt("result"));
            assertEquals(999,result.getJSONObject("metrics").getLong("t48"));
            assertFalse(result.has("client"));
            assertFalse(result.getJSONObject("metrics").has("tier"));
        }
        String text=archive(log,0,0).get("cache.jsonl");
        assertTrue(text.contains("cacheCheck"));
        assertFalse(text.contains("do-not-store"));
        Diagnostics fresh=new Diagnostics(dir,true,false);
        assertEquals(38701002,fresh.previousCheck(Collections.emptySet()).getJSONObject("previous")
                .getJSONObject("metrics").getInt("peak"));
        fresh.clear();
        assertFalse(fresh.previousCheck(Collections.emptySet()).has("previous"));
    }
    @Test public void readingTrialExportsOnlyBoundedCounters()throws Exception{
        Diagnostics log=new Diagnostics(Files.createTempDirectory("pf-trial").toFile(),true,true);
        Diagnostics.Check check=log.beginCheck();
        JSONObject sample=obj("selected",64,"fixed",1,"third",1,"quality",2,"speed",2,
                "gate",4,"t64",2021,"longWaits",1,"waitMs",167,"maxJobs",3,"thirdStarts",6,
                "thirdStops",2,"zoomKept",4,"frameCount",138,"frameLate",3,"framePeak",208,
                "shortFrames",2,"readyShort",1,"shortPeak",92,
                "blanks",3,"filled",2,"fillMs",156,"fillPeak",91,
                "guardPolls",11,"pollPeak",32,"panPeak",32,"panStalls",0,"inputMs",2,
                "frameStalls",1,"readyStalls",1,"readyPeak",208,"moveMs",4,"transformMs",1,
                "bandMs",2,"swapMs",2,"loadPeak",305,"decodePeak",17);
        JSONObject input=new JSONObject(sample.toString());
        input.put("path","do-not-export");input.put("client","do-not-export");
        input.put("peak",-7);input.put("denied",1.5);input.put("t16",1000000001);
        log.check(check,"anonymous",input,0);
        JSONObject counters=log.previousCheck(Collections.emptySet()).getJSONObject("previous").getJSONObject("metrics");
        assertEquals(sample.length(),counters.length());
        for(Iterator<String> it=sample.keys();it.hasNext();){
            String key=it.next();assertEquals(sample.getLong(key),counters.getLong(key));
        }
        input.put("event","scroll");input.put("dir",-1);log.remote("anonymous",input);
        Map<String,String> bundle=archive(log,0,0);
        assertTrue(bundle.get("summary.txt").contains("maxJobs"));
        assertFalse(bundle.get("summary.txt").contains("第三请求"));
        assertTrue(bundle.get("summary.txt").contains("readyStalls"));
        assertTrue(bundle.get("summary.txt").contains("日常连读采样 138 帧 · 50～94 ms 2 次（已就绪 1 次）"));
        JSONObject window=new JSONObject(bundle.get("performance.jsonl").trim());
        assertEquals(-1,window.getInt("dir"));
        assertEquals(208,window.getInt("readyPeak"));
        assertEquals(11,window.getInt("guardPolls"));
        assertFalse(bundle.get("performance.jsonl").contains("do-not-export"));
        assertFalse(bundle.get("cache.jsonl").contains("do-not-export"));
    }
    @Test public void timeoutCannotBeConvertedToSuccessfulCleanupByLateLeave()throws Exception{
        db.log=new Diagnostics(Files.createTempDirectory("pf-lost").toFile(),true,false);
        try(ReaderHub hub=new ReaderHub(db)){
            long[] t={1};hub.clock=()->t[0];
            String id=beginAudit(hub,12);
            t[0]+=ReaderHub.LIVE+2;
            hub.request("local",obj("op","leave","id",id,
                    "audit",obj("seq",1,"before",2,"released",2,"left",0,"checked",1)));
            JSONObject last=db.log.previousCheck(Collections.emptySet()).getJSONObject("previous");
            assertEquals(0,last.getInt("result"));assertEquals(3,last.getInt("reason"));
            assertEquals(100,last.getJSONObject("metrics").getInt("peak"));
        }
    }
    @Test public void previousCheckKeepsUnknownAndResidualDistinct()throws Exception{
        Diagnostics log=new Diagnostics(Files.createTempDirectory("pf-residual").toFile(),true,true);
        Diagnostics.Check old=log.beginCheck(),now=log.beginCheck();
        log.check(now,"a",obj("before",3,"left",1,"released",2,"checked",1),2);
        log.check(old,"b",obj("before",4,"left",0,"released",4,"checked",1),1);
        assertEquals(2,log.previousCheck(Collections.emptySet()).getJSONObject("previous").getInt("result"));
        assertEquals(1,log.previousCheck(Collections.singleton(now.begin)).getJSONObject("previous").getInt("result"));
        log.check(log.beginCheck(),"c",obj("before",4,"left",0,"released",3,"checked",1),1);
        assertEquals(0,log.previousCheck(Collections.emptySet()).getJSONObject("previous").getInt("result"));
        Diagnostics.Check stale=log.beginCheck();
        log.clear();log.check(stale,"d",obj("peak",7),3);
        assertFalse(log.previousCheck(Collections.emptySet()).has("previous"));
        log.enabled=false;
        assertNull(log.beginCheck());
        assertFalse(log.previousCheck(Collections.emptySet()).getBoolean("enabled"));
    }
    private JSONObject landed(ReaderHub hub,int run)throws Exception{
        hub.arrival("check"+run,"local");
        hub.landing("check"+run,"page-"+run,"local","synthetic-agent");
        return hub.request("local",obj("op","join","run",run,"shape","pad|1280|720|1|zh"));
    }
    @Test public void reentryUsesNewestConfirmedViewWithoutWritingProgress()throws Exception{
        db.settings("ns","",obj("layout",4,"rotation",1,"windowNotice",2),false);
        db.aheadMode=0;
        try(ReaderHub hub=new ReaderHub(db)){
            String id=landed(hub,1).getString("id");
            hub.request("local",obj("id",id,"op","plan","vol",vol.id,"seq",1,"page",50));
            JSONObject anchor=obj("seq",1,"serial",10,"top",49,"page",50,"zoom",.8,"x",0,"y",.87,"rotation",1);
            JSONObject saved=hub.request("local",obj("id",id,"op","display","seq",1,"order",1,"page",50,"anchor",anchor));
            assertTrue(saved.getBoolean("saved"));
            long rev=db.revision(book);
            hub.request("local",obj("id",id,"op","viewport","anchor",anchor.put("serial",11).put("y",.92)));
            hub.request("local",obj("id",id,"op","viewport","anchor",anchor.put("serial",12).put("page",51).put("y",.2)));
            hub.request("local",obj("id",id,"op","leave","anchor",anchor.put("serial",9).put("page",50)));
            JSONObject next=landed(hub,2),point=next.getJSONObject("resume").getJSONObject("anchor");
            assertEquals(.92,point.getDouble("y"),.00001);assertEquals(.8,point.getDouble("zoom"),.00001);
            assertEquals(49,point.getInt("top"));assertEquals(1,point.getInt("rotation"));
            assertEquals(rev,db.revision(book));
            id=next.getString("id");
            hub.request("local",obj("id",id,"op","plan","vol",vol.id,"seq",1,"page",50));
            hub.request("local",obj("id",id,"op","display","seq",1,"order",1,"page",50,"follow",true));
            hub.request("local",obj("id",id,"op","home","seq",2));
            hub.request("local",obj("id",id,"op","leave"));
            assertFalse(landed(hub,3).has("resume"));
            assertEquals(rev,db.revision(book));
        }
    }
    @Test public void continuousQualityAndNoticeDefaults()throws Exception{
        JSONObject prefs=db.prefs("ns","");
        assertEquals(2,prefs.getInt("windowNotice"));
        assertEquals(1,prefs.getInt("fullscreen"));
        db.settings("ns","",obj("windowNotice",0),false);
        assertEquals(0,db.prefs("ns","").getInt("windowNotice"));
        for(int quality=0;quality<3;quality++){
            prefs.put("quality",quality);
            Render band=new Render(1,1728,prefs,0,0,1,.2);
            assertEquals(new int[]{2039,1440,2851}[quality],band.edge);
            assertEquals(new int[]{90,80,95}[quality],band.compression);
            int[] size=band.dimensions(1000,1417,2100000);
            assertTrue((long)size[0]*size[1]<=2100000);
        }
    }
    @Test public void sharedForegroundAndBackgroundBandEncodeOnce()throws Exception{
        java.util.concurrent.CountDownLatch first=new java.util.concurrent.CountDownLatch(1);
        java.util.concurrent.CountDownLatch release=new java.util.concurrent.CountDownLatch(1);
        AtomicInteger calls=new AtomicInteger();
        Library library=new Library(db.root,new Engine(){
            public Document open(Volume v)throws Exception{return db.engine.open(v);}
            public byte[] jpeg(Volume v,Render spec)throws Exception{
                calls.incrementAndGet();first.countDown();
                if(!release.await(3,java.util.concurrent.TimeUnit.SECONDS))throw new IOException("timeout");
                return new byte[8];
            }
        });
        try(PhoneBands bands=new PhoneBands(library,new java.util.concurrent.Semaphore(2))){
            Render r=new Render(1,640,library.prefs("ns",book),0,.2,1,.4);
            java.util.concurrent.FutureTask<byte[]> a=new java.util.concurrent.FutureTask<>(()->bands.render(vol,r));
            java.util.concurrent.FutureTask<byte[]> b=new java.util.concurrent.FutureTask<>(()->bands.render(vol,r));
            new Thread(a).start();
            assertTrue(first.await(2,java.util.concurrent.TimeUnit.SECONDS));
            Thread waiter=new Thread(b);waiter.start();
            long until=System.nanoTime()+1000000000L;
            while(waiter.getState()!=Thread.State.WAITING&&System.nanoTime()<until)Thread.yield();
            release.countDown();
            assertSame(a.get(),b.get());assertEquals(1,calls.get());
        }finally{release.countDown();}
    }
    @Test public void phonePreparesBothDirectionsAndDropsOnExit()throws Exception {
        AtomicInteger count=new AtomicInteger();
        Library library=new Library(db.root,new Engine(){
            public Document open(Volume v)throws Exception{return db.engine.open(v);}
            public byte[] jpeg(Volume v,Render spec){count.incrementAndGet();return new byte[128];}
        });
        Volume v=library.index.volumes.get(vol.id);
        library.settings("ns","",obj("layout",4,"crop",0),false);
        try(PhoneBands bands=new PhoneBands(library,new java.util.concurrent.Semaphore(2))){
            JSONObject view=obj("vol",v.id,"stamp",v.stamp,"strip",true,"continuous",true,"total",100,"seq",1);
            JSONObject window=obj("seq",1,"first",50,"last",50,"top",.4,"bottom",.6,"edge",1280,"span",.75,"dir",0);
            bands.update("r",view,window);
            ImportTest.await(()->bands.diagnostics().optInt("bands")>=4);
            JSONObject prefs=library.prefs("ns",book);
            assertNotNull(bands.take(v,new Render(50,1280,prefs,0,.2,1,.4)));
            assertNotNull(bands.take(v,new Render(50,1280,prefs,0,.6,1,.8)));
            // A reversal can reuse the same immutable JPEG until the window expires.
            assertNotNull(bands.take(v,new Render(50,1280,prefs,0,.6,1,.8)));
            assertNull(bands.take(v,new Render(50,1440,prefs,0,.6,1,.8)));
            bands.drop("r");assertEquals(0,bands.diagnostics().optInt("kb"));
            assertEquals(0,bands.diagnostics().optInt("bands"));
            library.aheadMode=0;
            bands.update("r",view,window);assertEquals(0,bands.diagnostics().optInt("bands"));
            assertEquals(0,PhoneBands.budget(0));
        }
    }
    @Test public void nativeTimeEditorAndSettingsNavigation()throws Exception {
        try(org.robolectric.android.controller.ActivityController<MainActivity> c=Robolectric.buildActivity(MainActivity.class).setup()){
            Studio ui=c.get().studio;
            ImportTest.await(()->ui.ready&&!ui.loading);
            ui.lib=db;ui.seen=db.phoneGeneration;ui.books.clear();
            ui.books.add(db.view(true).getJSONArray("books").getJSONObject(0));
            ui.tab("settings");
            assertNotNull(ImportTest.find(ui.content,"阅读统计"));
            assertNull(ImportTest.find(ui.content,"缓存"));
            assertTrue(ImportTest.find(ui.content,"日志导出").getParent() instanceof android.view.View);
            ui.go("logs");
            for(String label:new String[]{"标记刚刚发生的问题","导出双端日志","仅导出手机日志","仅导出 NS2 日志","清空日志"})
                assertNotNull(label,ImportTest.find(ui.content,label));
            ui.back();
            ui.pref("ns","");assertNotNull(ImportTest.find(ui.content,"手机端双向预读"));
            java.time.LocalDate day=java.time.LocalDate.now().minusDays(1);
            db.editTime(book,"phone",day,3600);
            ui.times.open(book);
            android.view.View label=ImportTest.find(ui.content,day+" · 手机");
            assertNotNull(label);assertTrue(((android.view.View)label.getParent()).performClick());
            android.app.AlertDialog editor=org.robolectric.shadows.ShadowAlertDialog.getLatestAlertDialog();
            android.view.View root=editor.getWindow().getDecorView();
            ((android.widget.EditText)ImportTest.find(root,"小时")).setText("2");
            ((android.widget.EditText)ImportTest.find(root,"分钟")).setText("15");
            editor.getButton(android.app.AlertDialog.BUTTON_POSITIVE).performClick();
            ImportTest.await(()->db.time.summary(book,day).total==8100);
            ui.times.open("");assertNotNull(ImportTest.find(ui.content,"阅读时长排行"));
            ui.tab("home");assertNotNull(ImportTest.find(ui.content,"今日阅读"));
            assertEquals(0,db.revision(book));
        }
    }
    @Test public void noEchoInBothDirections()throws Exception {
        ReaderSession phone=new ReaderSession(db,"phone"),ns=new ReaderSession(db,"ns");
        show(phone,1,50,-1);
        long base=db.revision(book);
        assertTrue(show(ns,1,50,-1).getBoolean("unchanged"));
        assertNull(phone.conflict());
        assertEquals(base,db.revision(book));
        for(int n=2;n<=8;n++){
            ReaderSession writer=n%2==0?ns:phone,reader=writer==ns?phone:ns;
            assertTrue(show(writer,n,n+49,-1).getBoolean("saved"));
            long rev=reader.conflict().getLong("rev");
            assertEquals(base+n-1,rev);
            assertTrue(show(reader,n,n+49,rev).getBoolean("unchanged"));
            assertEquals(writer.id,db.last(book).getString("writer"));
            assertEquals(rev,db.revision(book));assertEquals(rev,reader.revision());
            assertNull(reader.conflict());assertNull(writer.conflict());
        }
    }
    @Test public void recoveryBoundRevisionGuardAndSourceChecks()throws Exception{
        ReaderSession reader=new ReaderSession(db,"ns");
        for(int i=1;i<=16;i++)show(reader,i,i*5,-1);
        assertEquals(Library.CHECKPOINT_LIMIT,db.checkpoints(book).size());
        long old=db.checkpoints(book).get(0).getLong("rev"),base=db.revision(book);
        assertEquals(75,db.checkpoints(book).get(0).getInt("page"));
        show(reader,17,90,-1);
        assertThrows(IllegalArgumentException.class,()->db.recoverPosition(book,base,old));
        assertEquals(90,db.last(book).getInt("page"));
        String stamp=vol.stamp;vol.stamp="changed";
        assertTrue(db.checkpoints(book).isEmpty());
        assertThrows(IllegalArgumentException.class,()->db.recoverPosition(book,db.revision(book),old));
        vol.stamp=stamp;
        db.recoverPosition(book,db.revision(book),old);
        assertEquals(75,db.position(vol).getInt("page"));
        assertEquals(90,db.checkpoints(book).get(0).getInt("page"));
        assertNotNull(reader.conflict());
        assertFalse(db.backup(false).toString().contains("lastStamp"));
        db.change(Collections.singletonList(book),"reset",true);
        assertTrue(db.checkpoints(book).isEmpty());
        assertEquals(0,db.last(book).length());
    }
    @Test public void staleFollowAndSimultaneousEditCannotOverwrite()throws Exception {
        ReaderSession phone=new ReaderSession(db,"phone"),ns=new ReaderSession(db,"ns");
        show(phone,1,50,-1);show(ns,1,50,-1);
        long second=show(phone,2,51,-1).getLong("rev");
        long newest=show(phone,3,52,-1).getLong("rev");
        assertTrue(show(ns,2,51,second).getBoolean("conflict"));
        assertTrue(show(ns,3,49,-1).getBoolean("conflict"));
        assertEquals(newest,db.revision(book));assertEquals(52,db.last(book).getInt("page"));
        assertTrue(ns.display(obj("seq",3,"order",4,"page",49,"accept",newest)).getBoolean("saved"));
        assertEquals(newest+1,db.revision(book));assertEquals(49,db.last(book).getInt("page"));
    }
    @Test public void preferenceWritesLeavePhoneShelfAlone()throws Exception {
        long gen=db.phoneGeneration,shape=db.phoneStructure(),before=db.generation;
        db.settings("phone","",obj("theme",1),false);
        db.settings("ns",book,obj("layout",4),false);
        db.inherit("ns",book,"layout");
        db.viewSettings(book,obj("paper",3),new org.json.JSONArray(),db.preferenceVersion);
        assertEquals(before+4,db.generation);assertEquals(gen,db.phoneGeneration);
        assertEquals(shape,db.phoneStructure());
        db.change(book,"favorite",true);
        assertTrue(db.phoneGeneration>gen);assertTrue(db.phoneStructure()>shape);
    }
    @Test public void remoteMinimumFollowsLayout()throws Exception {
        ReaderHub.Client client=new ReaderHub.Client(db,"127.0.0.1",0,1);
        client.scene="read";show(client.reader,1,3,-1);
        client.status(obj("zoom",70,"scene","read"));
        assertEquals(100,client.zoom);assertFalse(client.possible("smaller"));
        db.settings("ns","",obj("layout",4),false);show(client.reader,2,3,-1);
        client.status(obj("zoom",100,"scene","read"));assertTrue(client.possible("smaller"));
        client.status(obj("zoom",30,"scene","read"));assertFalse(client.possible("smaller"));
        assertEquals(50,client.zoom);assertTrue(client.possible("larger"));
    }
    @Test public void visibleCoversRetryShareDecodeAndSurviveEviction() throws Exception {
        try(org.robolectric.android.controller.ActivityController<Activity> controller=Robolectric.buildActivity(Activity.class).setup()){
            Activity activity=controller.get();
            PhoneStore store=PhoneStore.get(activity);
            Library before=store.await();
            AtomicInteger reads=new AtomicInteger();
            CoverLoader loader=new CoverLoader(store,(v,page,edge)->{
                if(reads.incrementAndGet()==1)throw new IOException("transient");
                return Bitmap.createBitmap(20,30,Bitmap.Config.ARGB_8888);
            });
            try{
                store.library=db;
                Ui ui=new Ui(activity){@Override CoverLoader coverLoader(){return loader;}};
                android.widget.LinearLayout row=new android.widget.LinearLayout(activity);
                Ui.Art a=ui.cover(row,vol.id,1,"海岛",60,80,null);
                Ui.Art b=ui.cover(row,vol.id,1,"海岛",60,80,null);
                activity.setContentView(row);
                controller.visible().windowFocusChanged(true);
                // Advance through a real traversal before expecting a visible image request.
                shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(48));
                // Robolectric's attached decor starts with a hidden window. Supply
                // the window-manager transition and keep real layout/visibility checks.
                Object info=org.robolectric.util.ReflectionHelpers.getField(a,"mAttachInfo");
                org.robolectric.util.ReflectionHelpers.setField(info,"mWindowVisibility",android.view.View.VISIBLE);
                row.dispatchWindowVisibilityChanged(android.view.View.VISIBLE);
                assertTrue(a.visibleNow());
                assertTrue("cover B: "+b.getWidth()+" x "+b.getHeight(),b.visibleNow());
                ImportTest.await(()->a.retryPending&&b.retryPending);
                assertEquals(1,reads.get());
                shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(300));
                ImportTest.await(()->a.getDrawable()!=null&&b.getDrawable()!=null);
                assertEquals(2,reads.get());
                AtomicInteger paints=new AtomicInteger();
                android.graphics.Canvas canvas=new android.graphics.Canvas(){
                    @Override public void drawRoundRect(android.graphics.RectF area,float rx,float ry,android.graphics.Paint paint){
                        assertTrue(area.width()>0&&area.height()>0);
                        assertTrue(paint.getShader() instanceof android.graphics.BitmapShader);
                        assertEquals(255,paint.getAlpha());
                        paints.incrementAndGet();
                    }
                };
                for(int turn=0;turn<50;turn++){
                    a.setAlpha(0);b.setAlpha(0);
                    org.robolectric.util.ReflectionHelpers.setField(info,"mWindowVisibility",android.view.View.GONE);
                    row.dispatchWindowVisibilityChanged(android.view.View.GONE);
                    a.check();b.check();
                    if(turn%10==0)loader.clear();
                    org.robolectric.util.ReflectionHelpers.setField(info,"mWindowVisibility",android.view.View.VISIBLE);
                    row.dispatchWindowVisibilityChanged(android.view.View.VISIBLE);
                    shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(32));
                    assertNotNull(a.getDrawable());assertNotNull(b.getDrawable());
                    assertEquals(1f,a.getAlpha(),0);assertEquals(1f,b.getAlpha(),0);
                    assertFalse(a.getClipToOutline());
                    a.draw(canvas);b.draw(canvas);
                    assertEquals((turn+1)*2,paints.get());
                }
                assertEquals(2,reads.get());
                a.release();a.check();ImportTest.await(()->a.getDrawable()!=null);assertEquals(3,reads.get());
                a.release();a.check();assertNotNull(a.getDrawable());assertEquals(3,reads.get());
                loader.clear();
                assertFalse(((android.graphics.drawable.BitmapDrawable)b.getDrawable()).getBitmap().isRecycled());
                a.release();a.check();ImportTest.await(()->a.getDrawable()!=null);
                assertEquals(4,reads.get());
            }finally{store.library=before;}
        }
    }

    @Test @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Config(qualifiers="w400dp-h900dp-mdpi")
    public void homeCoverPixelsSurviveForegroundAndMemoryPressure()throws Exception{
        show(new ReaderSession(db,"phone"),1,31,-1);
        try(org.robolectric.android.controller.ActivityController<MainActivity> c=Robolectric.buildActivity(MainActivity.class).setup()){
            MainActivity activity=c.get();
            Studio ui=activity.studio;
            ImportTest.await(()->ui.ready&&!ui.loading);
            Library original=ui.store.library;
            try{
                ui.lib=db;ui.store.library=db;ui.seen=db.phoneGeneration;
                ui.books.clear();ui.books.add(db.view(true).getJSONArray("books").getJSONObject(0));
                ui.tab("home");c.visible().windowFocusChanged(true);
                shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(350));
                Object info=org.robolectric.util.ReflectionHelpers.getField(ui.content,"mAttachInfo");
                org.robolectric.util.ReflectionHelpers.setField(info,"mWindowVisibility",android.view.View.VISIBLE);
                ui.root.dispatchWindowVisibilityChanged(android.view.View.VISIBLE);
                shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(60));
                Ui.Art art=ui.findArt(ui.content,vol.id);
                Ui.Art recent=ui.findArt(ui.rails.get("最近阅读"),vol.id);
                assertNotNull("home hero",art);assertNotNull("recent rail",recent);
                assertNotSame(art,recent);art.cancelRequest();recent.cancelRequest();
                Bitmap photo=Bitmap.createBitmap(32,48,Bitmap.Config.ARGB_8888);
                photo.eraseColor(0xff1b6991);
                CoverLoader.Picture picture=new CoverLoader.Picture(photo);
                art.showPicture(picture);recent.showPicture(picture);
                Bitmap output=Bitmap.createBitmap(ui.root.getWidth(),ui.root.getHeight(),Bitmap.Config.ARGB_8888);
                android.graphics.Canvas canvas=new android.graphics.Canvas(output);
                for(int i=0;i<12;i++){
                    c.windowFocusChanged(false).pause().stop();
                    activity.onTrimMemory(i==0?20:40);
                    art.setAlpha(0);recent.setAlpha(0);
                    c.restart().start().resume().visible().windowFocusChanged(true);
                    org.robolectric.util.ReflectionHelpers.setField(info,"mWindowVisibility",android.view.View.VISIBLE);
                    ui.root.dispatchWindowVisibilityChanged(android.view.View.VISIBLE);
                    shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(80));
                    assertSame(art,ui.findArt(ui.content,vol.id));
                    int[] xy=new int[2],origin=new int[2];
                    ui.root.getLocationInWindow(origin);
                    output.eraseColor(0);ui.root.draw(canvas);
                    for(Ui.Art cover:Arrays.asList(art,recent)){
                        cover.getLocationInWindow(xy);
                        assertEquals("Rendered cover on home after resume "+i,0xff1b6991,
                            output.getPixel(xy[0]-origin[0]+cover.getWidth()/2,xy[1]-origin[1]+cover.getHeight()/2));
                    }
                }
            }finally{ui.store.library=original;}
        }
    }

    @Test public void diskCoverSurvivesLoaderRecreationButHonorsRevision()throws Exception{
        PhoneStore store=PhoneStore.get(RuntimeEnvironment.getApplication());
        File folder=Files.createTempDirectory("pf-art").toFile();
        AtomicInteger loads=new AtomicInteger(),shows=new AtomicInteger();
        CoverLoader.Decoder d=(v,p,e)->{
            loads.incrementAndGet();
            return Bitmap.createBitmap(32,48,Bitmap.Config.ARGB_8888);
        };
        CoverLoader.Listener done=image->{assertNotNull(image);shows.incrementAndGet();};
        new CoverLoader(store,folder,d).request(vol,1,320,done);
        ImportTest.await(()->shows.get()==1&&folder.listFiles((f,n)->n.endsWith(".png")).length==1);
        new CoverLoader(store,folder,d).request(vol,1,320,done);
        ImportTest.await(()->shows.get()==2);
        assertEquals(1,loads.get());
        vol.stamp+="changed";
        new CoverLoader(store,folder,d).request(vol,1,320,done);
        ImportTest.await(()->shows.get()==3);
        assertEquals(2,loads.get());
        for(String name:folder.list())assertFalse(name.contains(vol.id));
    }
    static Map<String,String> archive(Diagnostics log,int scope,int device)throws Exception{
        ByteArrayOutputStream stream=new ByteArrayOutputStream();
        log.export(stream,scope,device,obj("version",LabServer.VERSION));
        Map<String,String> out=new HashMap<>();
        try(ZipInputStream zip=new ZipInputStream(new ByteArrayInputStream(stream.toByteArray()))){
            ZipEntry e;
            while((e=zip.getNextEntry())!=null){
                ByteArrayOutputStream bytes=new ByteArrayOutputStream();int n;
                while((n=zip.read())!=-1)bytes.write(n);
                out.put(e.getName(),new String(bytes.toByteArray(),UTF_8));
            }
        }
        return out;
    }
    @Test public void removedBookBackupRoundTripAndIsolation()throws Exception{
        ReaderSession session=new ReaderSession(db,"ns");
        show(session,1,12,-1);
        assertTrue(db.mark(db.last(book)));
        db.editTime(book,"phone",LocalDate.now(),73);
        db.change(book,"cover",vol.id);
        db.change(book,"removed",true);
        assertArrayEquals(new int[]{1,1},db.removedSummary());
        assertFalse(db.backup(true,false).toString().contains(book));
        JSONObject partial=db.backup(false,false);
        assertFalse(partial.toString().contains(book));
        JSONObject config=db.backup(true,true),progress=db.backup(false,true);
        assertEquals(book,progress.getJSONArray("removedBooks").getString(0));
        db.verifyFiles(config);db.verifyFiles(progress);
        db.restore(config,true,false);db.restore(progress,false,false);
        assertThrows(IllegalArgumentException.class,()->db.anyVolume(vol.id));
        db.change(book,"removed",false);
        db.change(book,"reset",true);
        db.editTime(book,"phone",LocalDate.now(),5);
        db.restore(config,true,true);
        db.restore(progress,false,true);
        db.restore(partial,false,true);
        Library fresh=new Library(db.root,db.engine);
        assertFalse(fresh.enabled(book));
        fresh.change(book,"removed",false);
        assertEquals(12,fresh.last(book).getInt("page"));
        assertEquals(1,fresh.record(book).getJSONArray("marks").length());
        assertEquals(73,fresh.time.summary(book,LocalDate.now()).total);
        assertEquals(vol.id,fresh.record(book).getString("cover"));
    }
    @Test public void legacyMissingRelatedTargetIsSkippedWithoutRelaxingValidation()throws Exception{
        db.change(book,"favorite",true);
        JSONObject input=db.backup(true);
        JSONObject links=obj("续作",Catalog.key("missing"));
        input.getJSONObject("books").getJSONObject(book).put("related",links);
        assertEquals(1,db.missingRelations(input));
        assertEquals(1,db.restore(input,true,true));
        assertEquals(0,db.record(book).getJSONObject("related").length());
        links.put("续作","malformed");
        assertThrows(IllegalArgumentException.class,()->db.restore(input,true,false));
    }
    @Test public void viewportOrderSurvivesLateRepliesAndDoesNotChangeProgress()throws Exception{
        db.settings("ns","",obj("layout",4),false);
        try(ReaderHub hub=new ReaderHub(db)){
            String id=landed(hub,1).getString("id");
            hub.request("local",obj("id",id,"op","plan","vol",vol.id,"seq",1,"page",50));
            JSONObject hint=obj("seq",1,"first",50,"last",50,"top",.4,"bottom",.6,"edge",1280,"span",.75,"dir",1);
            hub.request("local",obj("id",id,"op","display","seq",1,"order",1,"page",50,
                    "viewport",hint,"viewportOrder",3));
            long rev=db.revision(book);
            assertEquals(3,hub.clients.get(id).lastViewportOrder);
            hub.request("local",obj("id",id,"op","poll","poll",1,"visible",true,"scene","read",
                    "viewport",hint,"viewportOrder",6));
            assertEquals(6,hub.clients.get(id).lastViewportOrder);
            hub.request("local",obj("id",id,"op","viewport","viewport",hint,"viewportOrder",4));
            hub.request("local",obj("id",id,"op","viewport","viewport",obj("seq",2),"viewportOrder",50));
            assertEquals(6,hub.clients.get(id).lastViewportOrder);
            hub.request("local",obj("id",id,"op","viewport","viewport",hint,"viewportOrder",7));
            assertEquals(7,hub.clients.get(id).lastViewportOrder);
            assertEquals(rev,db.revision(book));
        }
    }
    @Test public void novelMetricsAreExportedWithoutContent()throws Exception{
        Diagnostics log=new Diagnostics(Files.createTempDirectory("pf-novel-log").toFile(),true,false);
        log.novel("phone","novelLayout",16,2,2);
        log.remote("private",obj("event","novelTurn","ms",35,"count",3,"chapter","private","excerpt","secret text"));
        log.remote("private",obj("event","novelBlock","code",1,"path","private"));
        log.remote("private",obj("event","novelUntrusted","ms",60));
        log.novel("phone","novelSaveError",0,0,2);
        Map<String,String> data=archive(log,0,0);
        String items=data.get("novel.jsonl");
        assertTrue(items.contains("novelTurn")&&items.contains("novelLayout"));
        assertFalse(items.contains("private")||items.contains("secret")||items.contains("Untrusted"));
        assertTrue(data.get("summary.txt").contains("平均 35 ms"));
        assertTrue(data.get("summary.txt").contains("已预读命中 1 / 1"));
        assertFalse(archive(log,0,1).get("novel.jsonl").contains("novelTurn"));
        assertFalse(archive(log,0,2).get("novel.jsonl").contains("novelLayout"));
        log.clear();
    }
    @Test public void logsAreOrderedFilteredAnonymousAndClearable()throws Exception{
        File folder=Files.createTempDirectory("pf-log").toFile();
        Diagnostics log=new Diagnostics(folder,true,false);
        long yesterday=System.currentTimeMillis()-2*Diagnostics.DAY;
        Files.write(new File(folder,yesterday+"-0.jsonl").toPath(),
                (obj("at",yesterday,"category","phone","event","oldEntry","side","phone")+"\n").getBytes(UTF_8));
        log.phone("phone","resume");Thread.sleep(5);
        log.event("ns","ns2","join");
        log.phone("phone","markProblem");
        log.remote("secret",obj("event","wait","trace","scroll38","ms",123,"path","/secret","code","secret","ip","10.0.0.3"));
        log.remote("secret",obj("event","secret","trace","secret"));
        log.remote("secret",obj("event","buffer","bytes",58,"trace","secret"));
        log.remote("secret",obj("event","frame","ms",120));
        log.remote("secret",obj("event","cadence","peak",55,"url","secret","path","secret"));
        log.remote("secret",obj("event","fullscreen","code",2,"result","secret"));
        log.remote("secret",obj("event","raster","receive",36,"dispatch",3,"ttfb",27,"name","secret"));
        log.failure("coverError",new IOException("secret.jpg"));
        Map<String,String> all=archive(log,0,0);
        assertEquals(11,all.size());
        assertTrue(all.get("performance.jsonl").contains("scroll38"));
        assertTrue(all.get("performance.jsonl").contains("cadence"));
        assertTrue(all.get("performance.jsonl").contains("fullscreen"));
        assertTrue(all.get("performance.jsonl").contains("\"receive\":36"));
        assertFalse(all.get("performance.jsonl").contains("frame"));
        assertTrue(all.get("summary.txt").contains("123 ms"));
        assertTrue(all.get("phone.jsonl").contains("oldEntry"));
        assertFalse(all.toString().contains("secret"));assertFalse(all.toString().contains("10.0.0.3"));
        assertFalse(archive(log,1,0).get("phone.jsonl").contains("oldEntry"));
        assertFalse(archive(log,2,0).get("phone.jsonl").contains("resume"));
        assertTrue(archive(log,0,1).get("ns2.jsonl").isEmpty());
        assertTrue(archive(log,0,2).get("phone.jsonl").isEmpty());
        assertEquals(1,log.stats().sessions);
        log.enabled=false;log.clear();log.phone("phone","disabled");
        assertEquals(0,log.stats().bytes);
    }
    @Test public void loggingPickerKeepsSourceAndRangeAcrossCancellation()throws Exception{
        try(org.robolectric.android.controller.ActivityController<MainActivity> c=Robolectric.buildActivity(MainActivity.class).setup()){
            MainActivity a=c.get();Studio ui=a.studio;
            ImportTest.await(()->ui.ready&&!ui.loading);
            ui.tab("settings");
            ((android.view.View)ImportTest.find(ui.content,"日志导出").getParent()).performClick();
            assertEquals("logs",ui.page);
            assertEquals(0,ui.options.getInt("logScope",0));
            String[] labels={"导出双端日志","仅导出手机日志","仅导出 NS2 日志"};
            for(int range=0;range<3;range++){
                ui.options.edit().putInt("logScope",range).apply();ui.redraw();
                for(int device=0;device<3;device++){
                    android.view.View button=(android.view.View)ImportTest.find(ui.content,labels[device]).getParent();
                    assertTrue(button.performClick());
                    org.robolectric.shadows.ShadowActivity.IntentForResult selection=shadowOf(a).getNextStartedActivityForResult();
                    assertEquals(android.content.Intent.ACTION_OPEN_DOCUMENT_TREE,selection.intent.getAction());
                    assertEquals(40+range*3+device,selection.requestCode);
                    a.onActivityResult(selection.requestCode,Activity.RESULT_CANCELED,null);
                    assertEquals("logs",ui.page);
                }
            }
            ui.options.edit().remove("logScope").apply();
        }
    }
    @Test public void phoneLogAgeAndSizeLimits()throws Exception{
        File folder=Files.createTempDirectory("pf-log").toFile();
        Diagnostics log=new Diagnostics(folder,true,true);
        File old=new File(folder,(System.currentTimeMillis()-8*Diagnostics.DAY)+"-0.jsonl");
        Files.write(old.toPath(),new byte[]{10});
        File large=new File(folder,(System.currentTimeMillis()-500)+"-0.jsonl");
        try(RandomAccessFile f=new RandomAccessFile(large,"rw")){f.setLength(Diagnostics.LIMIT);}
        log.phone("phone","create");
        assertTrue(log.stats().bytes<1024);
        assertFalse(old.exists());assertFalse(large.exists());
    }
}
