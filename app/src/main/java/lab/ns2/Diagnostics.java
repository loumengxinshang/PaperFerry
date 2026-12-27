package lab.ns2;

import java.io.*;
import java.nio.file.Files;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicLong;
import java.util.zip.*;
import org.json.*;
import static java.nio.charset.StandardCharsets.UTF_8;
import static lab.ns2.Records.obj;
import static lab.ns2.Reading.put;

/** Private phone journal. All filesystem operations are serialized away from the UI. */
final class Diagnostics {
    static final Diagnostics OFF=new Diagnostics(null,false,false);
    static final long DAY=86400000L, LIMIT=20L<<20, SEGMENT=256L<<10;
    static final String[] CATEGORIES={"phone","ns2","network","performance","cache","sync","time","errors","novel"};
    static final String[] SCOPES={"全部保留日志","最近 24 小时","最近一次会话"};
    static final String[] DEVICES={"双端","手机","NS2"};
    final File dir;
    private final ThreadPoolExecutor writer=new ThreadPoolExecutor(0,1,8,TimeUnit.SECONDS,
            new ArrayBlockingQueue<>(2048),r->{Thread t=new Thread(r,"paper-log");t.setDaemon(true);return t;});
    private final AtomicLong missed=new AtomicLong();
    volatile boolean enabled,verbose;
    private File segment;
    private long size,rotateAt,nextSweep;
    private final String salt=UUID.randomUUID().toString();
    Diagnostics(File dir,boolean enabled,boolean detailed){
        this.dir=dir;this.enabled=enabled;this.verbose=detailed;
    }
    String alias(String v){return v.isEmpty()?"":Catalog.key(salt+v).substring(0,12);}
    int mode(){return !enabled?0:verbose?2:1;}
    void phone(String group,String name,Object... fields){event("phone",group,name,fields);}
    void detail(String group,String name,Object... fields){if(verbose)phone(group,name,fields);}
    void failure(String name,Throwable ex){phone("errors",name,"type",ex.getClass().getSimpleName());}
    void event(String side,String group,String name,Object... fields){
        if(!enabled||dir==null)return;
        JSONObject entry=obj(fields);
        put(entry,"at",System.currentTimeMillis());put(entry,"side",side);
        put(entry,"category",group);put(entry,"event",name);
        try{writer.execute(()->{
            try{append(entry.toString());}
            catch(Exception ignored){missed.incrementAndGet();}
        });}catch(RejectedExecutionException full){missed.incrementAndGet();}
    }
    // Remote strings (including URLs, user input, page titles and error messages)
    // are never accepted. A trace contains a fixed prefix and a counter only.
    static String trace(String value){
        if(value.matches("v[0-9]{10,15}-[0-9]{1,9}"))return "v"+value.substring(value.indexOf('-')+1);
        return value.matches("(warm|scroll|strip|v|lens|hd|cover|preview)[0-9]{0,10}")?value:"";
    }
    // Novel events carry numeric fields only. Never accept a title, path or excerpt.
    void novel(String side,String name,long ms,int count,int code){
        if(!enabled||!name.matches("novelTurn|novelBlock|novelLayout|novelSaveError|novelPicture|novelRelease|novelInput"))return;
        event(side,"novel",name,"ms",Math.min(600000,Math.max(0,ms)),
                "count",Math.min(1000000,Math.max(0,count)),"code",Math.min(99,Math.max(0,code)));
    }
    void remote(String reader,JSONObject input){
        if(!enabled)return;
        String name=input.optString("event");
        if(name.startsWith("novel")){
            novel("ns",name,input.optLong("ms"),input.optInt("count"),input.optInt("code"));return;
        }
        String category;
        if(name.matches("buffer|purge|pressure|tier"))category="cache";
        else if(name.matches("raster|wait|scroll|frame|input|release|merged|hit|gap|cadence|fullscreen"))category="performance";
        else if(name.matches("loadError|decodeError|scriptError|promiseError"))category="errors";
        else if(name.matches("ready|hidden|visible|offline|online|exit"))category="ns2";
        else return;
        if(!verbose&&name.matches("frame|hit"))return;
        ArrayList<Object> data=new ArrayList<>();
        Collections.addAll(data,"client",alias(reader),"trace",trace(input.optString("trace")));
        for(String field:METRICS){
            Object v=input.opt(field);
            if(v instanceof Number&&Math.abs(((Number)v).doubleValue())<=1e9)
                Collections.addAll(data,field,((Number)v).longValue());
        }
        event("ns",category,name,data.toArray());
    }
    private static final String MOTION_FIELDS="frameCount frameLate framePeak shortFrames readyShort shortPeak frameStalls readyStalls readyPeak guardPolls "+
            "pollPeak panPeak panStalls inputMs moveMs transformMs bandMs swapMs loadPeak decodePeak";
    private static final String[] METRICS=("width height zoom source action dir ms load decode wait gap peak count bytes up down "+
            "inflight pending released used fps frames blocked line column browser webkit clock code lead leadPx hits misses denied brakes ttfb receive dispatch blanks filled fillMs "+
            MOTION_FIELDS).split(" ");
    // A reading starts at the first confirmed comic frame. Only the phone keeps
    // checkpoints. Absence of a final measurement never implies a clean exit.
    private static final String[] CACHE_FIELDS=("startCount startBytes bytes peak tier t16 t32 t48 t64 samples load decode "+
            "hits misses denied brakes waits longest pressures before beforeBytes released left checked "+
            "selected fixed third quality speed gate longWaits waitMs maxJobs thirdStarts thirdStops zoomKept "+
            "blanks filled fillMs fillPeak "+MOTION_FIELDS).split(" ");
    private static final AtomicLong lastStart=new AtomicLong();
    private volatile long cleared;
    static final class Check {
        final long begin,generation;
        long savedAt;
        JSONObject values=new JSONObject();
        Check(long generation){
            this.generation=generation;
            begin=lastStart.updateAndGet(t->Math.max(t+1,System.currentTimeMillis()));
        }
    }
    private static JSONObject safeCounters(JSONObject data){
        JSONObject out=new JSONObject();
        if(data!=null)for(String k:CACHE_FIELDS){
            Object v=data.opt(k);
            if(v instanceof Number){
                double n=((Number)v).doubleValue();
                if(n>=0&&n<=1e9&&n==Math.floor(n))put(out,k,(long)n);
            }
        }
        return out;
    }
    Check beginCheck(){
        return enabled&&dir!=null?new Check(cleared):null;
    }
    // Reason: 0 active, 1 home, 2 pagehide, 3 lost, 4 retired without proof.
    void check(Check c,String reader,JSONObject data,int reason){
        if(c==null||c.generation!=cleared||!enabled)return;
        long time=System.currentTimeMillis();
        if(data!=null)c.values=safeCounters(data);
        if(reason==0&&c.savedAt!=0&&time-c.savedAt<10000)return;
        c.savedAt=time;
        JSONObject v=c.values;
        int result=0;
        if((reason==1||reason==2)&&data!=null&&v.optInt("checked")==1
                &&v.has("before")&&v.has("released")&&v.has("left")){
            if(v.optInt("left")>0)result=2;
            else if(v.optInt("released")==v.optInt("before"))result=1;
        }
        event("ns","cache","cacheCheck","client",alias(reader),"begin",c.begin,
                "reason",reason,"result",result,"metrics",v);
    }
    // Read only the bounded phone journal, on demand, never in the poll path.
    // Prefer the latest start so that a late disconnect cannot hide a newer exit.
    JSONObject previousCheck(Set<Long> active)throws Exception{
        if(!enabled||dir==null)return obj("enabled",false);
        return ordered(()->{
            sweep(System.currentTimeMillis(),0);
            JSONObject out=obj("enabled",true);
            long newest=0;
            File[] files=segments();
            for(int i=files.length-1;i>=0;i--){
                File file=files[i];
                try(BufferedReader r=Files.newBufferedReader(file.toPath(),UTF_8)){
                    String line;
                    while((line=r.readLine())!=null){
                        if(!line.contains("\"cacheCheck\""))continue;
                        JSONObject row;
                        try{row=new JSONObject(line);}catch(JSONException incomplete){continue;}
                        if(!"cacheCheck".equals(row.optString("event")))continue;
                        long begin=row.optLong("begin");
                        if(begin<=0||begin<newest||active.contains(begin))continue;
                        newest=begin;
                        put(out,"previous",obj("result",row.optInt("result"),"reason",row.optInt("reason"),
                                "metrics",safeCounters(row.optJSONObject("metrics"))));
                    }
                }
                if(newest>=Long.parseLong(file.getName().substring(0,13)))break;
            }
            return out;
        });
    }
    private File[] segments(){
        File[] all=dir.listFiles((d,n)->n.matches("[0-9]{13}-[0-9]+[.]jsonl"));
        if(all==null)return new File[0];
        Arrays.sort(all,Comparator.comparing(File::getName));return all;
    }
    private void sweep(long now,long space)throws IOException{
        File[] all=segments();size=0;
        for(File f:all)size+=f.length();
        for(File f:all){
            long start=Long.parseLong(f.getName().substring(0,13));
            if(start>now-7*DAY&&size+space<=LIMIT)break;
            long n=f.length();Files.deleteIfExists(f.toPath());size-=n;
            if(f.equals(segment))segment=null;
        }
        nextSweep=now+60000;
    }
    private void append(String line)throws IOException{
        long n=System.currentTimeMillis();
        byte[] bytes=(line+"\n").getBytes(UTF_8);
        if(n>=nextSweep||size+bytes.length>LIMIT)sweep(n,bytes.length);
        if(segment==null||n>=rotateAt||segment.length()+bytes.length>SEGMENT){
            Files.createDirectories(dir.toPath());
            int i=0;
            do{segment=new File(dir,n+"-"+(i++)+".jsonl");}while(segment.exists());
            rotateAt=n+3600000;
        }
        try(FileOutputStream f=new FileOutputStream(segment,true)){f.write(bytes);}
        size+=bytes.length;
    }
    private <T> T ordered(Callable<T> work)throws Exception{
        try{return writer.submit(work).get();}
        catch(ExecutionException e){throw new IOException("日志文件操作失败",e.getCause());}
    }
    void clear()throws Exception{
        ordered(()->{
            for(File f:segments())Files.deleteIfExists(f.toPath());
            cleared++;segment=null;size=0;missed.set(0);return true;
        });
    }
    private interface Visit {void row(JSONObject row,String text)throws Exception;}
    private static void scan(File[] files,Visit visit)throws Exception{
        for(File f:files)try(BufferedReader r=Files.newBufferedReader(f.toPath(),UTF_8)){
            String line;
            while((line=r.readLine())!=null){
                JSONObject o;
                try{o=new JSONObject(line);}catch(JSONException incomplete){continue;}
                visit.row(o,line);
            }
        }
    }
    static final class Stats {
        long bytes,start,last,nsLast,first,frames,waits,longest,gaps,gapMs,gapHeight,errors,marks,phone,ns,peak;
        int sessions;
        long novelTurns,novelMs,novelMax,novelRequests,novelHits,novelSaves;
        void session(JSONObject r){
            long at=r.optLong("at");
            if(r.optString("event").equals("join")){start=at;sessions++;}
            if(r.optString("side").equals("ns"))nsLast=at;
        }
        String stage="所选记录中没有连接阶段",lastError="";
        long scrollFrames,scrollShort,scrollReadyShort,scrollLong,scrollReadyLong;
        String motionText(){
            if(scrollFrames==0)return "";
            return "\n日常连读采样 "+scrollFrames+" 帧 · 50～94 ms "+scrollShort+" 次（已就绪 "+scrollReadyShort+
                    " 次） · ≥95 ms "+scrollLong+" 次（已就绪 "+scrollReadyLong+" 次）";
        }
        void count(JSONObject r){
            String event=r.optString("event");
            switch(event){
                case "scroll":
                    if(r.has("shortFrames")){
                        scrollFrames+=r.optLong("frameCount");scrollShort+=r.optLong("shortFrames");
                        scrollReadyShort+=r.optLong("readyShort");scrollLong+=r.optLong("frameStalls");
                        scrollReadyLong+=r.optLong("readyStalls");
                    }
                    break;
                case "novelTurn":
                    novelTurns++;novelMs+=r.optLong("ms");
                    novelMax=Math.max(novelMax,r.optLong("ms"));break;
                case "novelBlock":
                    if(r.optInt("code")!=3){
                        novelRequests++;
                        if(r.optInt("code")==1)novelHits++;
                    }
                    break;
                case "novelSaveError":novelSaves++;break;
                case "serviceStart":stage="网页已启动";lastError="";break;
                case "proxyStart":stage="认证代理已启动";break;
                case "portalSent":stage="已发送认证响应";break;
                case "portalShelf":stage="已响应书架请求";break;
                case "join":stage="主机已加入书架";break;
                case "display":if("ns".equals(r.optString("side")))stage="已收到阅读页显示确认";break;
                case "timeout":case "leave":stage="主机会话已中断或结束";break;
                case "serviceStop":stage="网页服务已停止";break;
            }
            if("errors".equals(r.optString("category")))lastError=event+" "+r.optString("reason");
            if(first==0)first=r.optLong("at");last=r.optLong("at");
            if(r.optString("side").equals("ns"))ns++;else phone++;
            if(r.optString("event").equals("markProblem"))marks++;
            if(r.optString("category").equals("errors"))errors++;
            if(r.optString("event").equals("raster"))frames++;
            if(r.optString("event").equals("wait")){waits++;longest=Math.max(longest,r.optLong("ms"));}
            if(r.optString("event").equals("gap")){gaps++;gapMs+=r.optLong("ms");gapHeight=Math.max(gapHeight,r.optLong("peak"));}
            if(r.optString("event").equals("buffer"))peak=Math.max(peak,r.optLong("bytes"));
        }
    }
    Stats stats()throws Exception{return ordered(()->snapshot(0,0,null));}
    private Stats snapshot(int scope,int source,File folder)throws Exception{
        long now=System.currentTimeMillis();sweep(now,0);
        File[] files=segments();Stats s=new Stats();s.bytes=size;
        scan(files,(r,line)->s.session(r));
        if(folder==null)return s;
        long since=scope==2?s.start:scope==1?now-DAY:0;
        Map<String,BufferedWriter> writers=new LinkedHashMap<>();
        try{
            for(String k:CATEGORIES)writers.put(k,Files.newBufferedWriter(new File(folder,k+".jsonl").toPath(),UTF_8));
            scan(files,(r,line)->{
                if(r.optLong("at")<since)return;
                boolean ns="ns".equals(r.optString("side"));
                if(source==1&&ns||source==2&&!ns)return;
                BufferedWriter w=writers.get(r.optString("category"));
                if(w==null)return;
                w.write(line);w.newLine();s.count(r);
            });
        }finally{
            IOException failure=null;
            for(BufferedWriter w:writers.values())try{w.close();}catch(IOException e){failure=e;}
            if(failure!=null)throw failure;
        }
        return s;
    }
    void export(OutputStream dest,int scope,int source,JSONObject environment)throws Exception{
        File folder=Files.createTempDirectory(dir.getParentFile().toPath(),"export-").toFile();
        try{
            Stats s=ordered(()->snapshot(scope,source,folder));
            String summary="纸渡 "+LabServer.VERSION+" · "+SCOPES[scope]+" · "+DEVICES[source]+
                "\n最近连接阶段 · "+s.stage+(s.lastError.isEmpty()?"":"\n最近异常分类 · "+s.lastError.trim())+
                "\n手机事件 "+s.phone+" · NS2 事件 "+s.ns+" · 异常 "+s.errors+" · 问题标记 "+s.marks+
                "\n图片加载 "+s.frames+" · 等待 "+s.waits+" 次 · 最长 "+s.longest+" ms · 预读峰值估算 "+s.peak+" 字节"+
                "\n加载空位 "+s.gaps+" 次 · 最大高度 "+s.gapHeight+" px · 累计 "+s.gapMs+" ms"+
                "\n小说翻页 "+s.novelTurns+" 次 · 平均 "+s.novelMs/Math.max(1,s.novelTurns)+" ms · 最长 "+s.novelMax+" ms"+
                "\n小说已预读命中 "+s.novelHits+" / "+s.novelRequests+" 次正文块切换（含打开） · 进度未确认 "+s.novelSaves+" 次"+
                "\nnovel.jsonl 中 novelTurn 计至下一次绘制回调，novelInput 记录按键响应。novelBlock 的 code 从 0 到 3 依次为按需、命中、等待预读、预读完成。"+
                "\nnovelSaveError 的 code 1 为进度冲突，2 为请求失败。novelLayout、novelPicture、novelRelease 分别记录排版、插图和缓冲释放。"+
                "\n记录区间 "+(s.first==0?"无记录":new Date(s.first)+" 至 "+new Date(s.last))+
                "\n按 category 分文件，side 为 phone 或 ns。at 是手机记录时间，clock 是浏览器单调时钟，耗时均为毫秒。"+
                "\naction 关联同一交互，trace 关联图带请求与手机渲染。source 取 1 触摸、2 摇杆、3 方向键。最近一次会话自最后一次 NS2 加入起算，无连接时包含全部。"+
                "\nqueue 为手机等待渲染名额的耗时，send 为手机写入响应的耗时，不代表 NS2 已收齐。浏览器支持时，ttfb、receive、dispatch 分别记录请求等待、接收和加载回调延迟。"+
                "\nwait 的 code 1 接手预读、2 按需请求、3 页面尺寸、4 缩放、5 交接。lead 为接手前已预读毫秒数。scroll 的 leadPx 为连续可移动像素，hits、misses、denied、brakes 为本次阅读累计次数。"+
                "\n2.1.4 起 scroll 合并原 cadence 统计。frames 为滚动调用数，blocked 为其中存在前台加载的次数。dir 为最长动画回调间隔时的方向，1 下、-1 上。fullscreen 的 code 1 成功、2 被拒绝或超时、3 无接口、4 已退出。"+
                "\nguardPolls 为定时器接管采样次数。pollPeak 为手柄采样最大间隔，inputMs 为采样处理最长耗时，panPeak（同 peak）为滚动调用最大间隔，panStalls 为其中至少 95 ms 的次数。"+
                "\nshortFrames 为 50～94 ms 的间隔数，readyShort 为其中画面两端就绪的次数，shortPeak 为短间隔峰值。与 ≥95 ms 分开统计。"+
                "\nframeStalls 为至少 95 ms 的动画回调间隔数，readyStalls 和 readyPeak 为其中起止均有画面且无占位、缺口或前台加载的次数和最长毫秒数。回调不代表屏幕实际出帧。"+
                "\nmoveMs、transformMs、bandMs、swapMs 分别为单次移动处理、位移写入、图带布局、原位补图的最长耗时。各阶段可嵌套，请勿相加。连读的 raster、buffer 为抽样，loadPeak 和 decodePeak 为加载与解码峰值。"+
                "\ncache.jsonl 的 cacheCheck 按 begin 分组取最后一条。result 为 0 未确认、1 已清理、2 存在残留。reason 为 0 采样、1 返回、2 关窗、3 失联、4 会话结束。"+
                "\nmetrics 的 t16、t32 是 16、32 MiB 下的毫秒数。startBytes、beforeBytes 为初始与退出前图片估值，peak 为预读峰值。仅核对网页资源，不能证明系统已回收。"+
                "\ntier 是当前预算。quality 依次为 0 均衡、1 流畅、2 高清、3 自定义。speed 依次为 0 慢速、1 标准、2 快速。"+
                "\nwaitMs 是交接等待总毫秒数（从 34 ms 计），longWaits 是至少 100 ms 的等待次数。maxJobs 为预读并发峰值，zoomKept 为缩放保留的图带数。"+
                "\ntier 的 count 为切换后的上限。frames、blocked、blanks、filled、fillMs 是切换时的累计值，可用相邻切换点的差值对比实际表现。"+
                "\nblanks 为进入视口时需占位的图带数，filled 是原位补图次数，fillMs 和 fillPeak 是已补图带的累计与最长占位毫秒数。已滑走的占位不计入补图时间。占位期间允许移动，与交接等待分开统计。"+
                "\nframeCount 为滚动采到的绘制回调间隔数，frameLate 为至少 34 ms 的次数，framePeak 为最大间隔毫秒数。累计值取每组最后一条，避免重复相加。"+
                "\n手机本进程写入丢弃 "+missed.get()+" 条。断线或关闭前未抵达的事件无法补传。"+s.motionText();
            try(ZipOutputStream zip=new ZipOutputStream(new FilterOutputStream(dest){
                public void close()throws IOException{flush();}
            })){
                zip.putNextEntry(new ZipEntry("summary.txt"));zip.write(summary.getBytes(UTF_8));zip.closeEntry();
                zip.putNextEntry(new ZipEntry("environment.json"));zip.write(environment.toString(2).getBytes(UTF_8));zip.closeEntry();
                for(String k:CATEGORIES){
                    zip.putNextEntry(new ZipEntry(k+".jsonl"));
                    Files.copy(new File(folder,k+".jsonl").toPath(),zip);zip.closeEntry();
                }
            }
        }finally{
            for(String k:CATEGORIES)Files.deleteIfExists(new File(folder,k+".jsonl").toPath());
            Files.deleteIfExists(folder.toPath());
        }
    }
}
