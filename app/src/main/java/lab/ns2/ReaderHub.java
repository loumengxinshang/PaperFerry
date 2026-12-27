package lab.ns2;

import java.io.*;
import java.util.*;
import java.util.concurrent.*;
import org.json.*;
import static lab.ns2.Catalog.*;
import static lab.ns2.Records.obj;
import static lab.ns2.Reading.*;

/** Phone-originated remote control. There is no HTTP send-command endpoint. */
final class ReaderHub implements Closeable {
    static final long LIVE=6500, GRACE=90000;
    static final String[] ACTIONS={"prev","next","backVol","nextVol","jump","smaller","larger","up","down",
            "left","right","fit","dual","toc","mark","home","push"};
    final Library library;
    final LinkedHashMap<String,Client> clients=new LinkedHashMap<>();
    volatile boolean closed;
    volatile long lastActivity;
    volatile String lastReading="";
    volatile long lastReadTime;
    volatile String selected="";
    private String selectedIp="";
    volatile java.util.function.LongSupplier clock=()->System.nanoTime()/1000000;
    long serial;
    // Progress belongs to this running service, never to a screen or a saved
    // preference. Counters in Portal are cumulative and cannot drive retries.
    static final class Link {
        final int done,mask,failed;
        final long round,since;
        Link(int done,int mask,int failed,long round,long since){
            this.done=done;this.mask=mask;this.failed=failed;this.round=round;this.since=since;
        }
    }
    volatile Link link=new Link(0,0,-1,0,0);
    volatile Runnable linkChanged;
    interface OnOpened { void opened(String address,int port,boolean home); }
    volatile OnOpened onOpened;
    // Keep the actual endpoint of this one-time portal entry, even across a rebind.
    static final class Arrival {
        final String ip,address;
        final int port;
        String agent="";
        Arrival(String ip,String address,int port){this.ip=ip;this.address=address;this.port=port;}
    }
    boolean portalOnline(){return portalClient(null,false)!=null;}
    // A rebind can leave the previous document alive. It cannot confirm the new endpoint.
    synchronized Client portalClient(Portal endpoint,boolean includeHidden){
        long t=now();
        for(Client c:clients.values()){
            if(!c.opened||c.origin==null||c.reader.closed||t-c.touched>=LIVE)continue;
            if(endpoint!=null&&(!endpoint.address.equals(c.origin.address)||endpoint.port!=c.origin.port))continue;
            if(includeHidden||c.ready(t))return c;
        }
        return null;
    }
    private String connecting="";
    private final LinkedHashMap<String,Boolean> probes=new LinkedHashMap<>();
    private void publish(int done,int mask,int failed,boolean reset){
        Link old=link;
        if(!reset&&old.done==done&&old.mask==mask&&old.failed==failed)return;
        link=new Link(done,mask,failed,old.round+(reset?1:0),now());
        Runnable listener=linkChanged;
        if(listener!=null)listener.run(); // posts to the UI thread, never waits for it
    }
    private void resetLink(){
        probes.clear();connecting="";publish(0,0,-1,true);
    }
    private void updateLiveness(long t){
        for(Client client:clients.values())if(client.ready(t)){
            if(link.done!=4){
                probes.clear();connecting="";
                publish(4,link.mask|8,-1,false);
            }
            return;
        }
        if(link.done==4)resetLink();
    }
    synchronized void portalStep(String ip,String entry,int step,boolean success){
        if(closed||entry==null||entry.isEmpty())return;
        updateLiveness(now());
        if(link.done==4)return;
        if(step==1){
            if(!connecting.equals(ip)||link.failed>=0||now()-link.since>15000){
                resetLink();connecting=ip;
            }
            bounded(probes,entry,true);
        }else if(!connecting.equals(ip)||!probes.containsKey(entry))return;
        if(step<=link.done)return;
        if(!success){publish(link.done,link.mask,step-1,false);return;}
        publish(step,link.mask|(1<<(step-1)),-1,false);
    }
    synchronized Link connection(){
        updateLiveness(now());
        return link;
    }
    // Short-lived, phone-only portal receipts. Session expiry does not expire an
    // acknowledged position. An address alone never authenticates a landing.
    private final Map<String,Arrival> arrivals=new LinkedHashMap<>(),landings=new LinkedHashMap<>();
    private final Map<String,JSONObject> receipts=new LinkedHashMap<>();
    private static <V> void bounded(Map<String,V> m,String key,V value){
        m.put(key,value);if(m.size()>48)m.remove(m.keySet().iterator().next());
    }
    void arrival(String id,String ip){arrival(id,ip,"",0);}
    synchronized void arrival(String id,String ip,String address,int port){
        bounded(arrivals,id,new Arrival(ip,address,port));
    }
    synchronized void landing(String entry,String run,String ip,String agent){
        if(entry==null||agent.isEmpty())return;
        Arrival origin=arrivals.remove(entry);
        if(origin==null||!ip.equals(origin.ip))return;
        String key=ip+"|"+run.substring(run.lastIndexOf('-')+1);
        origin.agent=Catalog.key(agent);
        bounded(landings,key,origin);
    }
    private synchronized void confirmed(Client c,JSONObject result){
        if(c.identity.isEmpty()||!result.optBoolean("saved")||clients.get(c.reader.id)!=c||
                result.optJSONObject("frame")!=c.reader.frame)return;
        JSONObject pos=result.optJSONObject("position");
        if(library.prefs("ns","").optInt("resume")!=0){receipts.clear();return;}
        if(pos!=null&&pos.optString("vol").equals(c.reader.frame.optString("vol")))
            bounded(receipts,c.identity,obj("rev",pos.optLong("rev"),"vol",pos.optString("vol"),
                    "writer",pos.optString("writer"),"session",c.reader.id,"stamp",result.optJSONObject("frame").optString("stamp"),"at",now(),"epoch",library.resumeEpoch));
    }
    // Transient, per authenticated document. Never write an anchor as book progress.
    private synchronized void rememberView(Client c,JSONObject request){
        if(c.identity.isEmpty()||clients.get(c.reader.id)!=c)return;
        JSONObject input=request.optJSONObject("anchor"),ticket=receipts.get(c.identity),f=c.reader.frame;
        if(input==null||ticket==null||!c.reader.id.equals(ticket.optString("session"))||
                ticket.optLong("epoch")!=library.resumeEpoch||!ticket.optString("vol").equals(f.optString("vol"))||
                input.optLong("seq")!=f.optLong("seq")||input.optInt("page")!=f.optInt("page")||
                input.optLong("serial")<=c.lastAnchor)return;
        double zoom=input.optDouble("zoom",0),x=input.optDouble("x",2),y=input.optDouble("y",2);
        int top=input.optInt("top"),rotation=input.optInt("rotation",-1);
        if(!(zoom>=(f.optBoolean("continuous")?.5:1)&&zoom<=4&&x>=-1&&x<=1&&y>=-1&&y<=1)
                ||rotation<0||rotation>2||top<1||top>f.optInt("total")||Math.abs(top-f.optInt("page"))>64)return;
        c.lastAnchor=input.optLong("serial");
        put(ticket,"anchor",obj("top",top,"x",x,"y",y,"zoom",zoom,"rotation",rotation,
                "strip",f.optBoolean("strip"),"continuous",f.optBoolean("continuous")));
        put(ticket,"at",now());
    }
    private synchronized void restoreIdentity(Client c,String previous){
        for(Map.Entry<String,JSONObject> receipt:receipts.entrySet()){
            if(!previous.isEmpty()&&previous.equals(receipt.getValue().optString("session"))&&
                    c.reader.frame.optString("vol").equals(receipt.getValue().optString("vol"))){
                c.identity=receipt.getKey();
                put(receipt.getValue(),"session",c.reader.id);return;
            }
        }
    }
    private synchronized void forget(Client c){receipts.remove(c.identity);}

    final PhoneBands bands;
    ReaderHub(Library library){this(library,new Semaphore(2,true));}
    ReaderHub(Library library,Semaphore renders){this.library=library;bands=new PhoneBands(library,renders);}
    long now(){return clock.getAsLong();}
    static final class Client {
        final ReaderSession reader;
        final Fiction.Session novel;
        final String ip;
        String identity="";
        Arrival origin;
        boolean opened,homeShown;
        volatile long touched;
        volatile long lastPoll;
        long lastAnchor,lastViewportOrder;
        final long doc,joined;
        boolean disconnected;
        Diagnostics.Check check;
        volatile boolean visible=true,busy,dialog;
        volatile String scene="home",panel="";
        volatile int zoom=100,pan;
        Command command;
        Client(Library library,String ip,long time,long doc){
            this.ip=ip;touched=time;joined=time;this.doc=doc;reader=new ReaderSession(library,"ns");novel=library.novels.new Session("ns");
        }
        boolean ready(long t){return lastPoll>0&&visible&&!reader.closed&&t-touched<LIVE;}
        int minimumZoom(){return reader.frame.optBoolean("continuous")?50:100;}
        void status(JSONObject data){
            busy=data.optBoolean("busy");dialog=data.optBoolean("dialog");
            String view=data.optString("scene");
            if(view.matches("home|detail|read|menu|novel"))scene=view;
            String name=data.optString("panel");
            panel=name.matches("directory|marks|settings|tools|crop")?name:"";
            zoom=limit(data.optInt("zoom",100),minimumZoom(),400);pan=limit(data.optInt("pan"),0,15);
        }
        boolean possible(String action){
            if(!reader.frame.has("vol")||busy||dialog)return false;
            if(scene.equals("menu"))return action.equals("home")||panel.equals("directory")&&action.equals("toc");
            if(!scene.equals("read"))return false;
            switch(action){
                case "up":return (pan&1)!=0;
                case "down":return (pan&2)!=0;
                case "left":return (pan&4)!=0;
                case "right":return (pan&8)!=0;
                case "smaller":return zoom>minimumZoom();
                case "larger":return zoom<400;
                case "jump":return reader.frame.optInt("total")>1;
                default:return true;
            }
        }
    }
    static final class Command {
        final String id,action;
        final JSONObject payload;
        final long deadline;
        volatile String state="sent";
        volatile String reason="";
        boolean delivered;
        Command(long n,String action,JSONObject data,long now){
            id="cmd"+n;this.action=action;
            deadline=now+(action.equals("push")?30000:10000);
            payload=put(put(data,"action",action),"id",id);
        }
        boolean pending(){return state.equals("sent")||state.equals("confirm")||state.equals("running");}
        void finish(String result,String why){reason=why;state=result;}
        String label(){
            switch(state){
                case "sent":return "已发送，等待阅读页接收";
                case "confirm":return "等待 NS2 确认";
                case "running":return "执行中";
                case "shown":return "目标阅读页已回报显示";
                case "done":return "已执行";
                case "declined":return "NS2 已拒绝";
                case "timeout":return "已超时，未确认";
                case "lost":return "目标已断开，请重新选择";
                default:return "操作失败"+(reason.isEmpty()?"":" · "+reason);
            }
        }
    }
    synchronized void expire(){
        long t=now();
        Iterator<Client> it=clients.values().iterator();
        while(it.hasNext()){
            Client c=it.next();Command cmd=c.command;
            if(cmd!=null&&cmd.pending()){
                if(!c.ready(t))cmd.finish("lost","");
                else if(t>=cmd.deadline)cmd.finish("timeout","");
            }
            if(t-c.touched>LIVE&&!c.disconnected){
                c.disconnected=true;
                endReading(c,null,3);
                c.novel.pause();
                bands.drop(c.reader.id);
                library.heartbeat(c.reader.id,"ns","",false,0,System.currentTimeMillis());
                library.log.event("ns","ns2","timeout","client",library.log.alias(c.reader.id),"duration",c.touched-c.joined);
            }
            if(t-c.touched>GRACE){bands.drop(c.reader.id);c.novel.close();c.reader.close();it.remove();}
        }
        updateLiveness(t);
    }
    private synchronized void sampleReading(Client c,JSONObject data){
        if(closed||clients.get(c.reader.id)!=c||c.disconnected||!c.reader.frame.has("book"))return;
        if(!library.log.enabled){c.check=null;return;}
        if(c.check==null)c.check=library.log.beginCheck();
        JSONObject sample=data.optJSONObject("audit");
        if(sample!=null&&sample.optLong("seq",-1)!=c.reader.frame.optLong("seq"))return;
        library.log.check(c.check,c.reader.id,sample,0);
    }
    private synchronized void endReading(Client c,JSONObject proof,int reason){
        if(c.check!=null)library.log.check(c.check,c.reader.id,proof,reason);
        c.check=null;
    }
    private synchronized Set<Long> liveChecks(){
        Set<Long> active=new HashSet<>();
        for(Client c:clients.values())if(c.check!=null)active.add(c.check.begin);
        return active;
    }
    private synchronized void home(Client c,JSONObject input){
        long seq=c.reader.frame.optLong("seq");
        c.reader.home(input.optLong("seq"));
        JSONObject proof=input.optJSONObject("audit");
        endReading(c,proof!=null&&proof.optLong("seq",-1)==seq?proof:null,1);
        bands.drop(c.reader.id);
        library.heartbeat(c.reader.id,"ns","",false,0,System.currentTimeMillis());
        forget(c);c.scene="home";
    }
    synchronized void retire(Client c){
        endReading(c,null,4);
        if(c.command!=null&&c.command.pending())c.command.finish("lost","");
        library.log.event("ns","ns2","leave","client",library.log.alias(c.reader.id),"duration",now()-c.joined);
        bands.drop(c.reader.id);c.novel.close();c.reader.close();clients.remove(c.reader.id);updateLiveness(now());
    }
    public synchronized void close(){
        closed=true;linkChanged=null;onOpened=null;bands.close();
        for(Client c:new ArrayList<>(clients.values()))retire(c);
    }
    synchronized List<Client> targets(){
        expire();List<Client> out=new ArrayList<>();
        for(Client c:clients.values())if(c.ready(now()))out.add(c);
        return out;
    }
    /** Only confirmed frames can name a book. Speed and HTTP traffic are not liveness signals. */
    static final class Presence {
        final String state,title,volume;
        Presence(String state,String title,String volume){this.state=state;this.title=title;this.volume=volume;}
        Presence(String state){this(state,"","");}
    }
    synchronized void select(String target){
        Client client=clients.get(target);
        if(client!=null){selectedIp=client.ip;selected=target;}
    }
    synchronized Presence presence(){
        if(closed)return new Presence("已停止");
        long t=now();int count=0;
        Client only=null,chosen=null;
        for(Client c:clients.values()){
            if(!c.ready(t))continue;
            count++;only=c;
            if(c.reader.id.equals(selected))chosen=c;
        }
        if(count==0)return new Presence(link.done>0||lastActivity==0?"等待连接":"连接中断");
        if(chosen==null){
            if(!selected.isEmpty())return new Presence("目标已断开");
            if(count!=1)return new Presence("待选择目标");
            chosen=only;
        }
        if(chosen.scene.equals("novel")&&!chosen.novel.reading.isEmpty()){
            Book b=library.index.books.get(chosen.novel.reading);
            if(b!=null)return new Presence("小说阅读中",library.title(b),"第 "+chosen.novel.shown.optInt("page")+" 章");
        }
        JSONObject frame=chosen.reader.frame;
        Volume v=library.index.volumes.get(frame.optString("vol"));
        if(v==null||!library.enabled(v.edition.book.id)||!v.stamp.equals(frame.optString("stamp"))
                ||!("read".equals(chosen.scene)||"menu".equals(chosen.scene)))return new Presence("已连接");
        String label=v.caption();
        if(v.number>=0&&label.contains(" · "))label=label.substring(label.lastIndexOf(" · ")+3);
        return new Presence("已连接",library.title(v.edition.book),label);
    }
    synchronized Command send(String target,String action,String vol,int page,double y){
        expire();Client c=clients.get(target);
        require(!closed&&c!=null&&c.ready(now()),"当前没有可接收指令的阅读页");
        require(Arrays.asList(ACTIONS).contains(action),"未知的操作");
        require(c.command==null||!c.command.pending(),"上一条指令尚未结束");
        require(!c.busy&&!c.dialog,"阅读页正在加载或等待选择");
        JSONObject f=c.reader.frame;
        boolean push=action.equals("push");
        if(push){
            Volume v=library.anyVolume(vol);
            require(!c.scene.equals("novel")&&(!v.edition.book.novel||c.scene.equals("home")||c.scene.equals("detail")),"请先让主机回到书架");
            require(v.available()&&page>=1&&page<=1000000&&y>=0&&y<=1,"推送位置无效");
        }else{
            require(c.possible(action),"暂不可操作，请核对目标页、弹层和可移动范围");
            vol=f.optString("vol");
            if(action.equals("jump"))require(page>0&&page<=f.optInt("total"),"页码超出范围");
            if(action.equals("dual"))require(!f.optBoolean("strip")&&!library.volume(vol).joined,"原始跨页或条漫不能拼页");
        }
        JSONObject payload=obj("vol",vol,"page",page,"y",y,"screen",f.optLong("screen"),"scene",c.scene);
        if(targets().size()>1)select(target);
        c.command=new Command(++serial,action,payload,now());
        library.log.phone("sync","send","command",serial,"action",action);
        return c.command;
    }
    String label(Client c){
        JSONObject frame=c.reader.frame;
        Volume v=library.index.volumes.get(frame.optString("vol"));
        String name=v==null?"书架":library.title(v.edition.book)+" · "+v.edition.name+" · "+v.caption()
                +" · "+frame.optInt("page")+" / "+frame.optInt("total");
        return name;
    }
    private synchronized JSONObject join(String ip,JSONObject input){
        expire();require(!closed,"本次服务已停止");
        long run=input.optLong("run");
        require(run>0,"请从正式首页进入");
        for(Client old:clients.values())if(old.ip.equals(ip)&&old.doc==run){
            return obj("id",old.reader.id);
        }
        require(clients.size()<12,"会话较多，请稍后重新连接");
        Client c=new Client(library,ip,now(),run);clients.put(c.reader.id,c);
        lastActivity=System.currentTimeMillis();
        // Direct shelf opens skip the proxy. Joining alone never signals success.
        if(link.done<4){
            if(!connecting.isEmpty()&&!connecting.equals(ip))resetLink();
            connecting=ip;publish(3,link.mask|4,-1,false);
        }
        JSONObject out=obj("id",c.reader.id,"logging",library.log.mode(),"ahead",library.aheadMode>0);
        library.log.event("ns","ns2","join","client",library.log.alias(c.reader.id));
        c.origin=landings.remove(ip+"|"+run);
        String shape=input.optString("shape");
        if(c.origin!=null&&shape.length()<=128&&shape.matches("[^|]+[|][1-9][0-9]{1,4}[|][1-9][0-9]{1,4}[|][0-9.]+[|][^|]+")){
            c.identity=Catalog.key(ip+"|"+c.origin.agent+"|"+shape);
            JSONObject old=receipts.remove(c.identity);
            boolean other=false;
            for(Client existing:clients.values())if(existing!=c&&existing.ready(now()))other=true;
            if(!other&&old!=null&&old.optLong("epoch")==library.resumeEpoch&&now()-old.optLong("at")<30*60*1000L&&library.prefs("ns","").optInt("resume")==0)
                put(out,"resume",old);
        }
        return out;
    }
    private synchronized void reselect(Client c,String previous){
        // Restore an explicit selection only for the verified surviving document.
        if(!previous.isEmpty()&&selected.equals(previous)&&!clients.containsKey(previous)
                &&selectedIp.equals(c.ip)&&clients.get(c.reader.id)==c)select(c.reader.id);
    }
    private synchronized Client get(String ip,String id){
        expire();Client c=clients.get(id);
        if(c==null||closed||!ip.equals(c.ip))throw new Expired();
        lastActivity=System.currentTimeMillis();
        return c;
    }
    static final class Expired extends IllegalArgumentException {
        Expired(){super("阅读会话已过期，正在重新连接");}
    }
    // A timed-out request can still reach the phone after its successor.
    // The sequence is independent of the hint used for PhoneBands identity.
    private synchronized void updateBands(Client c,JSONObject request){
        JSONObject hint=request.optJSONObject("viewport"),frame=c.reader.frame;
        if(hint==null||hint.optLong("seq",-1)!=frame.optLong("seq",-2))return;
        long order=request.optLong("viewportOrder");
        if(order>0){
            if(order<=c.lastViewportOrder)return;
            c.lastViewportOrder=order;
        }
        bands.update(c.reader.id,frame,hint);
    }
    private synchronized JSONObject poll(Client c,JSONObject data,JSONObject other){
        long seq=data.optLong("poll");
        if(seq<=c.lastPoll)return obj("stale",true);
        if(c.disconnected||data.optBoolean("resync"))library.log.event("ns","ns2","reconnect","client",library.log.alias(c.reader.id));
        c.disconnected=false;
        c.lastPoll=seq;c.visible=data.optBoolean("visible",true);
        c.touched=now();c.status(data);updateLiveness(c.touched);
        String scene=c.scene;
        if(data.has("audit"))sampleReading(c,data);
        // A successful ping, redirect, direct browser visit or background tab is insufficient.
        // The novel surface reports busy to disable comic remote controls.
        // A restored reader can reach the shelf later in the same document.
        boolean home=scene.equals("home");
        if((!c.opened||home&&!c.homeShown)&&c.origin!=null&&data.optBoolean("visible",false)&&
                (!c.busy||scene.equals("novel"))&&scene.equals(data.optString("scene"))&&c.ready(c.touched)){
            c.opened=true;
            c.homeShown|=home;
            OnOpened callback=onOpened;
            if(callback!=null)callback.opened(c.origin.address,c.origin.port,home);
        }
        library.heartbeat(c.reader.id,"ns",c.reader.frame.optString("book"),
                c.visible&&scene.equals("read")&&!c.dialog&&!data.optBoolean("resync"),
                Math.max(0,data.optLong("inactive")),System.currentTimeMillis());
        JSONObject out=obj("generation",library.generation,"preferenceVersion",library.preferenceVersion);
        if(c.visible&&scene.equals("read")&&!c.dialog){
            if(other==null&&!data.optBoolean("resync"))rememberView(c,data);
            updateBands(c,data);
        }
        else bands.drop(c.reader.id);
        put(out,"logging",library.log.mode());
        put(out,"ahead",library.aheadMode>0);
        if(other!=null)put(out,"conflict",other);
        Command cmd=c.command;
        if(cmd!=null&&cmd.pending()){
            if(!c.visible||data.optBoolean("resync"))cmd.finish("lost","");
            else if(!cmd.delivered){
                if(cmd.payload.optLong("screen")!=c.reader.frame.optLong("screen")
                        ||!cmd.payload.optString("scene").equals(scene)||c.dialog){
                    cmd.finish("failed","目标页面已变化");
                }else if(!c.busy){
                    cmd.delivered=true;
                    put(out,"command",put(copy(cmd.payload),"ttl",cmd.deadline-now()));
                }
            }else put(out,"active",cmd.id);
        }
        return out;
    }
    private synchronized JSONObject ack(Client c,JSONObject input){
        Command cmd=c.command;
        if(cmd==null||!cmd.pending()||!cmd.delivered||!cmd.id.equals(input.optString("cmd")))
            return obj("stale",true);
        String result=input.optString("result");
        require(result.matches("confirm|running|shown|done|declined|failed|timeout"),"无效的回执");
        if(result.equals("shown")&&cmd.action.equals("push")&&cmd.payload.optString("vol").equals(c.novel.shown.optString("vol"))){
            require(!c.novel.reading.isEmpty(),"小说尚未显示");
        }else if(result.equals("shown")||result.equals("done")){
            JSONObject f=c.reader.frame;
            if(cmd.action.equals("push")){
                require(result.equals("shown")&&cmd.payload.optString("vol").equals(f.optString("vol"))
                        &&(f.optBoolean("strip")||cmd.payload.optInt("page")==f.optInt("page")),"尚未确认目标画面");
            }
            if(result.equals("shown"))require(f.has("vol")&&f.optLong("seq")==input.optLong("seq"),"显示回执已过期");
        }
        if(result.equals("confirm")&&!cmd.state.equals("sent"))return obj("stale",true);
        String reason=input.optString("reason");
        if(!reason.matches("目标变化|加载失败|不可执行|进度冲突|已到边界|连接中断"))reason="";
        if(!result.equals("confirm")&&!result.equals("running")){
            c.status(input);
        }
        library.log.event("ns","sync","ack","result",result,"command",cmd.id);
        cmd.finish(result,reason);
        return obj("ok",true);
    }
    private synchronized void novelPosition(Client c){
        if(clients.get(c.reader.id)!=c||c.novel.reading.isEmpty())return;
        JSONObject p=c.novel.shown;
        c.scene="novel";
        if(!c.identity.isEmpty()&&library.prefs("ns","").optInt("resume")==0)
            bounded(receipts,c.identity,obj("vol",p.optString("vol"),"stamp",p.optString("stamp"),"rev",p.optLong("rev"),
                "writer",p.optString("writer"),"session",c.reader.id,"at",now(),"epoch",library.resumeEpoch));
    }
    JSONObject request(String ip,JSONObject input)throws Exception{
        String op=input.optString("op");
        if(op.equals("join"))return join(ip,input);
        Client c=get(ip,input.optString("id"));
        ReaderSession reader=c.reader;
        switch(op){
            case "novel":{
                JSONObject out=c.novel.request(input);
                String job=input.optString("job");
                if(job.equals("open")){bands.drop(reader.id);c.scene="novel";}
                if(job.equals("save")&&out.optBoolean("saved"))novelPosition(c);
                if(job.equals("close")){forget(c);c.scene="home";}
                return out;
            }
            case "cacheHistory":return library.log.previousCheck(liveChecks());
            case "diagnostic":library.log.remote(reader.id,input);return obj("ok",true);
            case "poll":return poll(c,input,reader.conflict());
            case "ack":return ack(c,input);
            case "time":{
                java.time.LocalDate today=java.time.LocalDate.now();
                JSONObject summary=library.time.summary("",today).json();
                if(reader.frame.has("book"))put(summary,"current",library.time.summary(reader.frame.optString("book"),today).total);
                return summary;
            }
            case "viewport":
                rememberView(c,input);
                if(c.visible&&!c.dialog&&c.scene.equals("read"))updateBands(c,input);
                return obj("ok",true);
            case "leave":{
                rememberView(c,input);
                JSONObject proof=input.optJSONObject("audit");
                endReading(c,proof!=null&&proof.optLong("seq",-1)==reader.frame.optLong("seq")?proof:null,2);
                retire(c);return obj("ok",true);
            }
            case "home":home(c,input);return obj("ok",true);
            case "plan":return reader.plan(input);
            case "applyView":return reader.applyView(input);
            case "dimensions":return reader.dimensions(input);
            case "recover":{
                JSONObject result=reader.recover(input);
                sampleReading(c,input);
                restoreIdentity(c,input.optString("previous"));reselect(c,input.optString("previous"));
                c.scene="read";c.busy=false;
                lastReading=label(c);lastReadTime=System.currentTimeMillis();
                return result;
            }
            case "display":{
                String previous=reader.frame.optString("vol");
                JSONObject result=reader.display(input);confirmed(c,result);
                sampleReading(c,input);
                if(!result.optBoolean("conflict"))rememberView(c,input);
                if(!previous.equals(reader.frame.optString("vol"))){
                    bands.drop(reader.id);
                    library.heartbeat(reader.id,"ns",reader.frame.optString("book"),c.visible,0,System.currentTimeMillis());
                }
                updateBands(c,input);
                c.scene="read";c.busy=false;c.dialog=false;lastReading=label(c);lastReadTime=System.currentTimeMillis();
                return result;
            }
            case "view":return put(put(library.view(false),"settings",array(schema(false),"settings")),"preferenceVersion",library.preferenceVersion);
            case "mark":return obj("added",reader.mark());
            case "favorite":case "edition":{
                String book=input.optString("book");
                require(library.enabled(book),"找不到书籍");
                library.change(book,op,input.opt("value"));return obj("ok",true);
            }
            case "prefs":{
                String book=input.optString("book");
                require(input.optJSONObject("fields")!=null,"缺少设置");
                synchronized(library){
                    require(input.optLong("version",library.preferenceVersion)==library.preferenceVersion,"手机已更新设置，请核对后重试");
                    if(input.has("inherit"))library.inherit("ns",book,input.optString("inherit"));
                    else library.settings("ns",book,input.optJSONObject("fields"),input.optBoolean("reset"));
                    return put(library.prefs("ns",book),"version",library.preferenceVersion);
                }
            }
            default:throw new IllegalArgumentException("不支持的阅读操作");
        }
    }
}
