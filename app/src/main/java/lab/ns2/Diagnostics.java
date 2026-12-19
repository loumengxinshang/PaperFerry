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
        if(name.matches("buffer|purge|pressure"))category="cache";
        else if(name.matches("raster|wait|scroll|frame|input|release|merged|hit|gap"))category="performance";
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
    private static final String[] METRICS=("width height zoom source action dir ms load decode wait gap peak count bytes up down "+
            "inflight pending released used fps frames blocked inputMs line column browser webkit clock code").split(" ");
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
            segment=null;size=0;missed.set(0);return true;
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
        void count(JSONObject r){
            String event=r.optString("event");
            switch(event){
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
                "\n手机本进程写入丢弃 "+missed.get()+" 条。断线或关闭前未抵达的事件无法补传。";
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
