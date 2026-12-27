package lab.ns2;

import java.io.*;
import java.net.*;
import java.security.MessageDigest;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import org.json.*;
import static java.nio.charset.StandardCharsets.*;
import static lab.ns2.Records.obj;

/** One exchange per socket. HTTP/1.x subset shared with the desktop harness. */
final class LabServer implements Closeable {
    interface Assets { InputStream open(String path)throws IOException; long size(String path)throws IOException; }
    static final String VERSION="2.2.0";
    static final String POLICY="Cache-Control: no-store, no-cache, must-revalidate, max-age=0\r\n"+
        "Pragma: no-cache\r\nExpires: Thu, 01 Jan 1970 00:00:00 GMT\r\n";
    final String session=UUID.randomUUID().toString().substring(0,12);
    final long started=System.currentTimeMillis();
    final AtomicLong requests=new AtomicLong(),bytes=new AtomicLong();
    final Set<String> clients=ConcurrentHashMap.newKeySet();
    volatile String error="";
    final Assets assets;
    final Records db;
    final JSONObject profile;
    final ReaderHub hub;
    final Semaphore renders=new Semaphore(2,true);
    // An enhancement may run alongside reading, but cannot occupy both encoders.
    private final Semaphore enhancement=new Semaphore(1,true);
    volatile Portal portal;
    volatile ServerSocket listener;
    private final boolean loopback;
    volatile boolean closed;
    volatile Runnable listenerLost;
    volatile long lastRequest,lastResponse;
    static final class RenderSample {
        final String id;
        final long start,end,ms;
        RenderSample(String id,long start,long end,long ms){
            this.id=id;this.start=start;this.end=end;this.ms=ms;
        }
    }
    // Concurrent renders must not split the timing pair of a completed page.
    volatile RenderSample rendered=new RenderSample("",0,0,-1);
    final ConcurrentHashMap<String,Long> rendering=new ConcurrentHashMap<>();

    final int port;
    volatile String readerAddress="";
    final Set<Socket> open=ConcurrentHashMap.newKeySet();
    final ThreadPoolExecutor pool=new ThreadPoolExecutor(0,12,10,TimeUnit.SECONDS,new SynchronousQueue<>());
    final ScheduledThreadPoolExecutor timer=new ScheduledThreadPoolExecutor(1);
    volatile Thread accept;
    long window;
    int rate;
    synchronized boolean allowed(){
        long now=System.nanoTime()/1000000000;
        if(window!=now){rate=0;window=now;}
        return ++rate<=120;
    }
    LabServer(Assets assets,Records db,JSONObject profile,int port,boolean local)throws IOException{
        this(assets,db,profile,port,local,null);
    }
    LabServer(Assets assets,Records db,JSONObject profile,int port,boolean local,Library library)throws IOException{
        hub=library==null?null:new ReaderHub(library,renders);
        this.assets=assets;this.db=db;this.profile=profile;
        loopback=local;
        listener=bind(port);
        this.port=listener.getLocalPort();
        timer.setRemoveOnCancelPolicy(true);
        if(hub!=null)timer.scheduleWithFixedDelay(hub.bands::expire,2,2,TimeUnit.SECONDS);
        if(hub!=null)timer.scheduleWithFixedDelay(hub::expire,5,5,TimeUnit.SECONDS);
        db.log.phone("network","serviceStart");
        startListener(listener);
    }
    private ServerSocket bind(int number)throws IOException{
        ServerSocket socket=new ServerSocket();
        try{
            socket.setReuseAddress(true);
            socket.bind(new InetSocketAddress(loopback?"127.0.0.1":"0.0.0.0",number),12);
            return socket;
        }catch(IOException|RuntimeException e){shut(socket);throw e;}
    }
    private void startListener(ServerSocket socket){
        accept=new Thread(()->listen(socket),"lab-listener");
        accept.start();
    }
    boolean listening(){
        Thread worker=accept;
        return !closed&&!listener.isClosed()&&worker!=null&&worker.isAlive();
    }
    // Keep the hub, proxy, active sockets and session when only accept() has failed.
    synchronized void repair()throws IOException{
        if(closed)throw new IOException("服务已停止");
        if(listening())return;
        shut(listener);
        listener=bind(port);
        startListener(listener);
    }
    void lost(){
        Runnable callback=listenerLost;
        if(!closed&&callback!=null)callback.run();
    }
    static void shut(Closeable s){try{s.close();}catch(IOException ignored){}}
    void listen(ServerSocket socket){
        while(!closed&&!socket.isClosed()){
            try{
                Socket s=socket.accept();
                open.add(s);
                if(closed||socket.isClosed()){shut(s);open.remove(s);break;}
                try{pool.execute(()->new Exchange(s).run());}
                catch(RejectedExecutionException busy){shut(s);open.remove(s);}
            }catch(IOException e){
                if(!socket.isClosed())error=e.getClass().getSimpleName();
                shut(socket);break;
            }
        }
        if(socket==listener)lost();
    }
    void stopPortal(){
        Portal p=portal;portal=null;
        if(p!=null)p.close();
    }
    public void close(){
        synchronized(this){
            if(closed)return;
            closed=true;listenerLost=null;
        }
        db.log.phone("network","serviceStop","requests",requests.get());
        stopPortal();
        shut(listener);
        pool.shutdownNow();
        for(Socket s:open)shut(s);
        timer.shutdownNow();
        if(hub!=null)hub.close();
        try{accept.join(500);pool.awaitTermination(2,TimeUnit.SECONDS);}
        catch(InterruptedException e){Thread.currentThread().interrupt();}
    }
    static final class Bad extends IOException {final int code; Bad(int code){super("HTTP "+code);this.code=code;}}
    static long[] range(String header,long size)throws Bad{
        if(header.isEmpty())return new long[]{0,size-1};
        try{
            if(!header.matches("bytes=[0-9]*-[0-9]*"))throw new Bad(416);
            String[] p=header.substring(6).split("-",-1);
            long from=p[0].isEmpty()?Math.max(0,size-Long.parseLong(p[1])):Long.parseLong(p[0]);
            long to=p[1].isEmpty()||p[0].isEmpty()?size-1:Math.min(size-1,Long.parseLong(p[1]));
            if(from>to||from>=size)throw new Bad(416);
            return new long[]{from,to};
        }catch(NumberFormatException e){throw new Bad(416);}
    }
    static String mime(String file){
        switch(file.substring(file.lastIndexOf('.')+1)){
            case "html":return "text/html; charset=utf-8";
            case "css":return "text/css; charset=utf-8";
            case "js":return "application/javascript; charset=utf-8";
            case "jpg":return "image/jpeg";
            case "mp4":return "video/mp4";
            case "webm":return "video/webm";
            case "wav":return "audio/wav";
            case "m4a":return "audio/mp4";
            case "mp3":return "audio/mpeg";
            default:return "image/"+file.substring(file.lastIndexOf('.')+1);
        }
    }
    static String html(String s){return s.replace("&","&amp;").replace("<","&lt;").replace(">","&gt;").replace("\"","&quot;").replace("'","&#39;");}
    final class Exchange {
        final Socket s;
        final String ip,id;
        final long begin=System.currentTimeMillis(),nano=System.nanoTime();
        String method="",url="",path="",problem="",extra="";
        final Map<String,String> headers=new HashMap<>(),query=new HashMap<>();
        int status,frames;
        long sent;
        long renderAt,renderDuration=-1;
        OutputStream out;
        DataInputStream in;
        ScheduledFuture<?> deadline;
        final Portal proxy;
        boolean localRoute,absolute;
        String checkHost="",destination="";
        Portal.Config checkConfig;
        Exchange(Socket s){this(s,null);}
        Exchange(Socket s,Portal proxy){this.proxy=proxy;this.s=s;ip=s.getInetAddress().getHostAddress();id=session+"-"+requests.incrementAndGet();}
        String h(String name){return headers.getOrDefault(name,"");}
        void limit(int seconds){
            if(deadline!=null)deadline.cancel(false);
            deadline=timer.schedule(()->shut(s),seconds,TimeUnit.SECONDS);
        }
        void run(){
            try{
                limit(12);s.setSoTimeout(6000);s.setTcpNoDelay(true);
                in=new DataInputStream(new BufferedInputStream(s.getInputStream()));
                out=s.getOutputStream();
                InetAddress a=s.getInetAddress();
                if(!a.isLoopbackAddress()&&!a.isSiteLocalAddress()&&!a.isLinkLocalAddress())throw new Bad(403);
                // Fail closed until the owner has selected an active hotspot.
                if(!a.isLoopbackAddress()&&!s.getLocalAddress().getHostAddress().equals(readerAddress))throw new Bad(403);
                parse();
                if(!allowed())throw new Bad(429);
                lastRequest=begin;
                if(proxy!=null&&!localRoute){proxy.respond(this);return;}
                if(clients.size()<256)clients.add(ip);
                route();
            }catch(Exception e){
                problem=e.toString();
                if(status==0&&out!=null){
                    int n=e instanceof Bad?((Bad)e).code:e instanceof SocketTimeoutException?408:
                        e instanceof JSONException||e instanceof IllegalArgumentException||e instanceof EOFException?400:500;
                    try{text(n,"text/plain","HTTP "+n);}catch(IOException ignored){}
                }
                if(proxy==null||localRoute)error=problem+" "+path;
            }finally{
                if(deadline!=null)deadline.cancel(false);
                shut(s);open.remove(s);
                if(status>0&&problem.isEmpty())lastResponse=System.currentTimeMillis();
                if(proxy!=null)proxy.active.remove(s);
                if(proxy!=null&&!localRoute)proxy.finished(this);
                else logWeb();
            }
        }
        boolean bandHit;
        long queueMs,sendMs;
        String operation="",reasonCode="";
        Bad conflict(String reason){reasonCode=reason;return new Bad(409);}
        void logWeb(){
            Portal p=portal;if(p!=null)p.landing(this);
            Diagnostics log=db.log;
            if(!log.enabled||operation.equals("diagnostic"))return;
            boolean failed=status>=400||!problem.isEmpty()||status==0;
            if(quietPoll&&!failed&&!log.verbose)return;
            String route=path.equals("/leaf")?"image":path.equals("/api/shelf")?"api":"resource";
            if(path.equals("/api/ping"))route=s.getInetAddress().isLoopbackAddress()?"localCheck":"ping";
            log.phone(failed?"errors":"network",route,"status",status,"op",operation,"reason",reasonCode,
                "trace",Diagnostics.trace(query.getOrDefault("op","")),"bytes",sent,"hit",bandHit,
                "ms",(System.nanoTime()-nano)/1000000,"render",renderDuration,"queue",queueMs,"send",sendMs);
        }
        int budget=16384;
        String line()throws IOException{
            StringBuilder b=new StringBuilder();
            while(--budget>=0){
                int c=in.readUnsignedByte();
                if(c==13){if(in.readUnsignedByte()!=10)throw new Bad(400);return b.toString();}
                if(c<32&&c!=9)throw new Bad(400);
                b.append((char)c);
            }
            throw new Bad(431);
        }
        void parse()throws IOException{
            String[] first=line().split(" ");
            if(first.length!=3||!first[2].matches("HTTP/1\\.[01]"))throw new Bad(400);
            method=first[0];
            if(proxy!=null){
                readHeaders();
                proxy.parseTarget(this,first[1]);
                if(!localRoute)return;
            }else url=first[1];
            if(url.length()>2048||!url.matches("/[a-zA-Z0-9./_-]*(\\?[a-zA-Z0-9_=&.%+-]*)?")||url.contains(".."))throw new Bad(400);
            String[] p=url.split("\\?",2);path=p[0];
            if(p.length>1)for(String v:p[1].split("&")){
                String[] kv=v.split("=",2);if(kv.length==2)query.put(kv[0],kv[1]);
            }
            if(proxy==null)readHeaders();
            validateHeaders();
        }
        void readHeaders()throws IOException{
            for(;;){
                String l=line();if(l.isEmpty())break;
                int k=l.indexOf(':');if(k<1)throw new Bad(400);
                String key=l.substring(0,k).toLowerCase(Locale.ROOT);
                if(!key.matches("[a-z0-9_-]+")||headers.put(key,l.substring(k+1).trim())!=null)throw new Bad(400);
            }
        }
        void validateHeaders()throws Bad{
            String host=h("host");
            if(!host.matches("(?i)(localhost|[0-9.]+)(:[0-9]{1,5})?")&&!host.isEmpty())throw new Bad(403);
            if(!h("origin").isEmpty()&&!h("origin").equalsIgnoreCase("http://"+host))throw new Bad(403);
            if(!h("transfer-encoding").isEmpty())throw new Bad(400);
            if(!method.matches("GET|HEAD|POST"))throw new Bad(405);
        }
        void head(int code,String type,long length)throws IOException{
            status=code;
            String hdr="HTTP/1.1 "+code+" "+(code==101?"Switching Protocols":code==206?"Partial Content":code==200?"OK":code==302?"Found":"Error")+"\r\n"+
                POLICY+"X-Lab-Request: "+id+"\r\nX-Lab-Version: "+VERSION+"\r\nX-Content-Type-Options: nosniff\r\n"+
                "Referrer-Policy: no-referrer\r\nX-Frame-Options: DENY\r\n"+
                (code==101?"Connection: Upgrade\r\n":"Connection: close\r\nContent-Type: "+type+"\r\n")+
                (length>=0?"Content-Length: "+length+"\r\n":"")+extra+"\r\n";
            out.write(hdr.getBytes(US_ASCII));
        }
        // Count successful payload writes as they happen, including ranged and proxy responses.
        void send(byte[] data,int n)throws IOException{send(data,0,n);}
        void send(byte[] data,int start,int length)throws IOException{
            while(length>0){
                int n=Math.min(length,16384);
                out.write(data,start,n);sent+=n;bytes.addAndGet(n);
                start+=n;length-=n;
            }
        }
        void text(int code,String type,String value)throws IOException{
            byte[] b=value.getBytes(UTF_8);head(code,type,b.length);
            if(!method.equals("HEAD"))send(b,b.length);
        }
        void json(JSONObject j)throws IOException{text(200,"application/json; charset=utf-8",j.toString());}
        int option(String name,String regex)throws Bad{
            String v=query.getOrDefault(name,"");if(!v.matches(regex))throw new Bad(400);return Integer.parseInt(v);
        }
        boolean quietPoll;
        void leaf()throws Exception{
            if(hub==null||!session.equals(query.get("sid")))throw conflict("imageSession");
            String v=query.getOrDefault("v","");
            if(!v.matches("[a-f0-9]{32}"))throw new Bad(400);
            final Catalog.Volume volume=hub.library.index.volumes.get(v);
            if(volume==null||!volume.available()||volume.edition.book.novel||!hub.library.enabled(volume.edition.book.id))throw new Bad(404);
            if(!volume.stamp.equals(query.getOrDefault("stamp",volume.stamp)))throw conflict("volumeChanged");
            int page=option("p","[1-9][0-9]{0,5}"),edge=option("edge","[1-9][0-9]{1,3}");
            int from=query.containsKey("from")?option("from","[0-9]{1,7}"):0;
            int to=query.containsKey("to")?option("to","[0-9]{1,7}"):1000000;
            JSONObject prefs=hub.library.prefs("ns",volume.edition.book.id);
            boolean region=query.containsKey("left")||query.containsKey("right");
            Reading.Render spec;
            if(region){
                int left=option("left","[0-9]{1,7}"),right=option("right","[0-9]{1,7}");
                if(!query.containsKey("from")||!query.containsKey("to"))throw new Bad(400);
                spec=new Reading.Render(page,edge,prefs,left/1000000.0,from/1000000.0,right/1000000.0,to/1000000.0);
            }else spec=new Reading.Render(page,edge,prefs,from/1000000.0,to/1000000.0);
            if(!volume.pdf&&page>volume.pages.size())throw new Bad(404);
            limit(24);
            if(s.isClosed()||hub.closed)throw new Bad(409);
            String op=query.getOrDefault("op","");
            boolean pageImage=!op.equals("cover")&&!op.equals("preview")&&!method.equals("HEAD");
            boolean hd=op.startsWith("hd");
            boolean band=pageImage&&query.containsKey("from")&&!hd&&!op.startsWith("lens");
            long queued=System.nanoTime();
            byte[] bytes=band?hub.bands.take(volume,spec):null;
            bandHit=bytes!=null;
            renderAt=System.currentTimeMillis();
            renderDuration=0;
            if(bytes==null){
                if(hd&&!enhancement.tryAcquire(5,TimeUnit.SECONDS))throw new Bad(429);
                try{
                    if(!renders.tryAcquire(5,TimeUnit.SECONDS))throw new Bad(429);
                    try{
                        if(s.isClosed()||hub.closed)throw new Bad(409);
                        long before=System.nanoTime();
                        queueMs=(before-queued)/1000000;
                        renderAt=System.currentTimeMillis();
                        bytes=band?hub.bands.render(volume,spec):hub.library.engine.jpeg(volume,spec);
                        renderDuration=(System.nanoTime()-before)/1000000;
                        if(band){
                            hub.bands.record(renderDuration);
                            hub.bands.remember(volume,spec,bytes);
                        }
                    }finally{renders.release();}
                }finally{if(hd)enhancement.release();}
            }
            if(pageImage)rendered=new RenderSample(id,renderAt,System.currentTimeMillis(),renderDuration);
            if(s.isClosed()||hub.closed)throw new Bad(409);
            long[] range;
            try{range=range(h("range"),bytes.length);}
            catch(Bad e){extra="Content-Range: bytes */"+bytes.length+"\r\n";throw e;}
            boolean partial=!h("range").isEmpty();
            extra="Accept-Ranges: bytes\r\n"+(partial?"Content-Range: bytes "+range[0]+"-"+range[1]+"/"+bytes.length+"\r\n":"");
            int length=(int)(range[1]-range[0]+1);
            long sending=System.nanoTime();
            try{
                head(partial?206:200,"image/jpeg",length);
                if(!method.equals("HEAD"))send(bytes,(int)range[0],length);
                out.flush();
            }finally{sendMs=(System.nanoTime()-sending)/1000000;}
        }
        void route()throws Exception{
            if(method.equals("POST")){post();return;}
            if(path.equals("/api/reader")){
                if(!session.equals(h("x-lab")))throw conflict(h("x-lab").isEmpty()?"missingSession":"staleSession");
                json(db.settings());return;
            }
            if(path.equals("/leaf")){leaf();return;}
            if(path.equals("/basic")){
                if(hub==null)throw new Bad(409);
                StringBuilder page=new StringBuilder("<!doctype html><html lang=zh><meta charset=utf-8>"+
                        "<meta name=viewport content=\"width=device-width\"><title>纸渡 PaperFerry · 简易阅读</title>"+
                        "<style>body{background:#111;color:white;text-align:center;font:20px sans-serif;margin:0}"+
                        "a{color:#89f3cf;display:inline-block;padding:12px}img{display:block;max-width:100%;max-height:80vh;margin:auto}</style>"+
                        "<body><a href=\"/shelf?run="+id+"\">重新连接</a><a href=\"/basic?run="+id+"\">简易书架</a>");
                if(query.containsKey("v")){
                    Catalog.Volume volume=hub.library.volume(query.get("v"));
                    int p=option("p","[1-9][0-9]{0,5}");
                    try(Reading.Document doc=hub.library.engine.open(volume)){
                        int n=doc.count();if(p>n)throw new Bad(404);
                        String base="/basic?run="+id+"&amp;v="+volume.id+"&amp;p=";
                        page.append("<img alt=\"当前页加载失败\" src=\"/leaf?sid="+session+"&amp;edge=1440&amp;v="+volume.id+"&amp;p="+p+"&amp;run="+id+"\">");
                        if(p>1)page.append("<a href=\""+base+(p-1)+"\">上一页</a>");
                        page.append(p+" / "+n);
                        if(p<n)page.append("<a href=\""+base+(p+1)+"\">下一页</a>");
                    }
                }else{
                    page.append("<p>无脚本模式 · 仅单页阅读，不更新正式进度</p>");
                    int novels=0;
                    for(Catalog.Book b:hub.library.index.books.values())if(hub.library.enabled(b.id)&&b.novel)novels++;
                    if(novels>0)page.append("<p><a href=\"/shelf?run="+id+"#novels\">小说 · "+novels+" 本 · 进入完整书架阅读</a></p>");
                    for(Catalog.Book b:hub.library.index.books.values())if(hub.library.enabled(b.id)&&!b.novel){
                        page.append("<h3>").append(html(hub.library.title(b))).append("</h3>");
                        for(Catalog.Edition ed:b.versions){
                            page.append("<p>").append(html(ed.name)).append("</p>");
                            for(Catalog.Volume v:ed.volumes)page.append("<a href=\"/basic?run="+id+"&amp;v="+v.id+"&amp;p="+
                                    hub.library.position(v).optInt("page",1)+"\">").append(html(v.caption())).append("</a>");
                        }
                    }
                }
                text(200,mime("basic.html"),page+"</body></html>");return;
            }
            if(path.equals("/api/ping")){json(obj("session",session,"time",System.currentTimeMillis(),"id",id,"version",VERSION));return;}
            if(path.equals("/")||path.equals("/shelf")){
                String page="shelf.html";
                if(hub!=null&&path.equals("/shelf")&&method.equals("GET"))
                    hub.landing(query.get("entry"),id,ip,h("user-agent"));
                try(InputStream src=assets.open(page)){
                    ByteArrayOutputStream buf=new ByteArrayOutputStream();byte[] b=new byte[4096];int n;
                    while((n=src.read(b))!=-1)buf.write(b,0,n);
                    text(200,mime(page),buf.toString("UTF-8").replace("@RUN@",id).replace("@SID@",session)
                        .replace("@BUILD@",VERSION).replace("@START@",new Date(started).toString())
                        .replace("@TIME@",new Date().toString()).replace("@HOST@",html(h("host")))
                        .replace("@UA@",html(h("user-agent"))));
                }return;
            }
            if(!Arrays.asList("/shelf.css","/shelf.js","/reader.js","/controls.js","/preferences.js","/screen.js","/input.js","/detail.js","/novel.js","/novel.css").contains(path))throw new Bad(404);
            String file=path.substring(1);
            long size;
            try{size=assets.size(file);}catch(IOException e){throw new Bad(404);}
            long[] r;
            try{r=range(h("range"),size);}catch(Bad e){extra="Content-Range: bytes */"+size+"\r\n";throw e;}
            boolean partial=!h("range").isEmpty();
            extra="Accept-Ranges: bytes\r\n"+(partial?"Content-Range: bytes "+r[0]+"-"+r[1]+"/"+size+"\r\n":"");
            long count=r[1]-r[0]+1;
            try(InputStream src=assets.open(file)){
                for(long left=r[0];left>0;){long skip=src.skip(left);if(skip<=0)throw new EOFException();left-=skip;}
                head(partial?206:200,mime(file),count);
                if(!method.equals("HEAD")){
                    copy(src,count,new byte[16384]);

                }
            }
        }
        void copy(InputStream src,long count,byte[] buf)throws IOException{
            while(count>0){
                int n=src.read(buf,0,(int)Math.min(buf.length,count));
                if(n<0)throw new EOFException();
                send(buf,n);count-=n;
            }
        }
        void post()throws Exception{
            if(!path.equals("/api/shelf")&&!path.equals("/api/reader"))throw new Bad(404);
            if(!session.equals(h("x-lab")))throw conflict(h("x-lab").isEmpty()?"missingSession":"staleSession");
            if(!h("content-length").matches("[0-9]{1,9}"))throw new Bad(411);
            int len=Integer.parseInt(h("content-length"));if(len>65536)throw new Bad(413);
            byte[] b=new byte[len];in.readFully(b);
            String body=new String(b,UTF_8);
            int depth=0;boolean quoted=false,escape=false;
            for(char c:body.toCharArray()){
                if(escape){escape=false;continue;}
                if(quoted&&c=='\\'){escape=true;continue;}
                if(c=='"'){quoted=!quoted;continue;}
                if(!quoted){
                    if(c=='\''||c=='/'||c=='#')throw new Bad(400);
                    if((c=='['||c=='{')&&++depth>24)throw new Bad(400);
                    if((c==']'||c=='}')&&--depth<0)throw new Bad(400);
                }
            }
            if(depth!=0||quoted)throw new Bad(400);
            JSONObject data=new JSONObject(body);
            if(path.equals("/api/reader")){
                db.settings(data);
                json(obj("saved",true));return;
            }
            if(path.equals("/api/shelf")){
                if(hub==null)throw conflict("hubUnavailable");
                String op=data.optString("op");
                if(op.matches("novel|join|poll|diagnostic|cacheHistory|ack|time|viewport|leave|home|plan|applyView|dimensions|recover|display|view|mark|favorite|edition|prefs"))operation=op;
                quietPoll=op.equals("poll");
                if(data.optString("op").equals("join")&&data.optLong("run")>requests.get())throw new Bad(400);
                try{json(hub.request(ip,data));}
                catch(ReaderHub.Expired e){
                    reasonCode="clientExpired";
                    text(409,"application/json; charset=utf-8",obj("error",e.getMessage(),"expired",true).toString());
                }catch(IllegalArgumentException e){
                    reasonCode="rejectedOperation";
                    text(409,"application/json; charset=utf-8",obj("error",e.getMessage()).toString());
                }catch(Exception e){
                    String reason=e instanceof SecurityException?"无法读取，请在手机重新授权或检查加密":
                        e instanceof FileNotFoundException?"文件不可用，请在手机刷新书库":
                        e instanceof IOException?"文件损坏、加密、无法随机读取或存储异常":"加载失败，请重试";
                    problem=e.getClass().getSimpleName();
                    text(500,"application/json; charset=utf-8",obj("error",reason).toString());
                }
                return;
            }
        }
    }
}
