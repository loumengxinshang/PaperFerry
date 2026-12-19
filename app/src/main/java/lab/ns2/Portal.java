package lab.ns2;

import java.io.*;
import java.net.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicLong;
import org.json.JSONObject;
import static lab.ns2.Records.obj;
import static lab.ns2.LabServer.Bad;

/** Explicit client proxy. There is deliberately no upstream socket or resolver. */
final class Portal implements Closeable {
    static final Set<String> HOSTS=Collections.unmodifiableSet(new HashSet<>(Arrays.asList(
        "ctest.cdn.nintendo.net","conntest.nintendowifi.net","ctest.p01.ctest.srv.nintendo.net",
        "api.p01.lp1.ctest.srv.nintendo.net","ctest-dl.p01.lp1.ctest.srv.nintendo.net",
        "ctest-ul.p01.lp1.ctest.srv.nintendo.net","ctest-ipv6.p01.ctest.srv.nintendo.net")));
    enum Mode { REDIRECT, HTML, META, JS, MANUAL }
    static final String[] PATHS={"/shelf","/shelf","/shelf","/shelf","/shelf"};
    static final class Config {
        final Mode mode;
        final String path;
        Config(int m,int p){mode=Mode.values()[m];path=PATHS[p];}
    }
    final LabServer web;

    final ServerSocket listener=new ServerSocket();
    final Set<Socket> active=ConcurrentHashMap.newKeySet();
    final ThreadPoolExecutor workers=new ThreadPoolExecutor(0,10,8,TimeUnit.SECONDS,new SynchronousQueue<>());
    final String address;
    final int port;
    final AtomicLong checks=new AtomicLong(),denied=new AtomicLong(),landings=new AtomicLong();
    final AtomicLong responses=new AtomicLong();
    volatile Config config;
    volatile String failure="";
    final Thread accept;
    volatile boolean closed;
    Portal(LabServer web,Records log,String ip,int port,Config c)throws IOException{
        this.web=web;config=c;
        try{
            InetAddress local=ipv4(ip);
            listener.setReuseAddress(true);
            listener.bind(new InetSocketAddress(local,port),10);
            address=listener.getInetAddress().getHostAddress();
            this.port=listener.getLocalPort();
        }catch(IOException|RuntimeException e){LabServer.shut(listener);throw e;}

        accept=new Thread(this::listen,"lab-portal");
        accept.start();
        web.db.log.phone("network","proxyStart","mode",config.mode.name());
    }
    static InetAddress ipv4(String ip)throws IOException{
        if(!ip.matches("[0-9]{1,3}(\\.[0-9]{1,3}){3}"))throw new IOException("需要热点 IPv4");
        String[] parts=ip.split("\\.");
        byte[] b=new byte[4];
        for(int i=0;i<4;i++){
            int n=Integer.parseInt(parts[i]);
            if(n>255||!Integer.toString(n).equals(parts[i]))throw new IOException("IPv4 格式错误");
            b[i]=(byte)n;
        }
        InetAddress a=InetAddress.getByAddress(b);
        if(!a.isSiteLocalAddress()&&!a.isLinkLocalAddress()&&!a.isLoopbackAddress())throw new IOException("仅限本机和私网 IPv4");
        return a;
    }
    private void listen(){
        while(!listener.isClosed()){
            try{
                Socket s=listener.accept();
                active.add(s);
                if(closed||listener.isClosed()){active.remove(s);LabServer.shut(s);break;}
                try{workers.execute(()->web.new Exchange(s,this).run());}
                catch(RejectedExecutionException e){active.remove(s);LabServer.shut(s);denied.incrementAndGet();}
            }catch(IOException e){
                if(!listener.isClosed()){failure=e.toString();LabServer.shut(listener);}
            }
        }
        if(!closed)web.lost();
    }
    boolean listening(){return !closed&&!listener.isClosed()&&accept.isAlive();}
    void configure(Config c){config=c;web.db.log.phone("network","proxyMode","mode",c.mode.name());}
    public void close(){
        if(closed)return;
        closed=true;
        web.db.log.phone("network","proxyStop","checks",checks.get(),"sent",responses.get(),"denied",denied.get());
        LabServer.shut(listener);
        workers.shutdownNow();
        for(Socket s:active)LabServer.shut(s);
        try{accept.join(500);workers.awaitTermination(1,TimeUnit.SECONDS);}
        catch(InterruptedException e){Thread.currentThread().interrupt();}

    }

    static String authority(String s)throws Bad{
        String v=s.toLowerCase(Locale.ROOT);
        if(!v.matches("[a-z0-9.-]+(:[0-9]{1,5})?"))throw new Bad(403);
        if(v.endsWith(":80"))v=v.substring(0,v.length()-3);
        if(v.endsWith("."))v=v.substring(0,v.length()-1);
        return v;
    }
    void parseTarget(LabServer.Exchange x,String target)throws Bad{
        if(x.method.equals("CONNECT"))throw new Bad(403);
        if(target.length()>2048||target.contains("#")||target.contains("\\"))throw new Bad(400);
        String host=authority(x.h("host"));
        if(target.regionMatches(true,0,"http://",0,7)){
            x.absolute=true;
            int k=target.indexOf('/',7);
            String auth=k<0?target.substring(7):target.substring(7,k);
            if(!authority(auth).equals(host))throw new Bad(403);
            target=k<0?"/":target.substring(k);
        }
        if(!target.startsWith("/")||target.startsWith("//"))throw new Bad(403);
        if(host.equals(address+":"+web.port)&&x.h("host").equals(host)){
            x.url=target;
            x.localRoute=true;
            return;
        }
        if(!HOSTS.contains(host))throw new Bad(403);
        x.checkHost=host;
        x.checkConfig=config;
        checks.incrementAndGet();
        if(web.hub!=null&&web.portal==this)web.hub.portalStep(x.ip,x.id,1,true);
        x.path=target.split("\\?",2)[0];
        if(!x.path.matches("/[a-zA-Z0-9._%/+~-]*")){x.path="[已省略]";throw new Bad(400);}
        if(!x.method.matches("GET|HEAD"))throw new Bad(405);
        if(!x.h("transfer-encoding").isEmpty())throw new Bad(400);
    }
    void respond(LabServer.Exchange x)throws IOException{
        Config c=x.checkConfig;
        String dest="http://"+x.s.getLocalAddress().getHostAddress()+":"+web.port+c.path+"?entry="+x.id;
        if(web.hub!=null&&c.path.equals("/shelf"))web.hub.arrival(x.id,x.ip,address,port);
        x.destination=dest;
        if(c.mode==Mode.REDIRECT){
            x.extra="Location: "+dest+"\r\n";
            x.text(302,"text/plain; charset=utf-8","纸渡 PaperFerry");
            return;
        }

        String tag=c.mode==Mode.META?"<meta http-equiv=\"refresh\" content=\"1;url="+dest+"\">":"";
        String js=c.mode==Mode.JS?"<script>location.replace('"+dest+"')</script>":"";
        String page="<!doctype html><html lang=zh><head><meta charset=utf-8><meta name=viewport content=\"width=device-width\">"+
            tag+"<title>纸渡 PaperFerry</title><style>body{background:#344A50;color:#EDE9DF;font:24px sans-serif;margin:8%}"+
            "a{display:inline-block;border-radius:12px;text-decoration:none;background:#EDE9DF;color:#344A50;padding:18px 30px}small{overflow-wrap:anywhere}</style></head>"+
            "<body><h1>纸渡 PaperFerry</h1><p>让故事抵达另一块屏幕。</p>"+
            "<a href=\""+dest+"\">进入本地书架</a>"+
            "<p><small>"+dest+"</small></p>"+js+"</body></html>";
        x.text(200,"text/html; charset=utf-8",page);
    }
    void finished(LabServer.Exchange x){
        boolean check=!x.checkHost.isEmpty();
        boolean sent=check&&(x.status==200||x.status==302)&&x.problem.isEmpty();
        if(sent)responses.incrementAndGet();
        if(check&&web.hub!=null&&web.portal==this)web.hub.portalStep(x.ip,x.id,2,sent);
        if(!check)denied.incrementAndGet();
        // The category and status suffice. Never retain the target, address or request.
        web.db.log.phone(sent?"network":"errors",sent?"portalSent":check?"portalFailed":"proxyDenied",
                "status",x.status,"mode",x.checkConfig==null?"":x.checkConfig.mode.name(),
                "ms",(System.nanoTime()-x.nano)/1000000);
    }
    void landing(LabServer.Exchange x){
        if(!x.path.equals("/shelf")||!x.query.containsKey("entry"))return;
        boolean sent=x.status==200&&x.problem.isEmpty();
        if(web.hub!=null&&web.portal==this)web.hub.portalStep(x.ip,x.query.get("entry"),3,sent);
        if(sent){
            landings.incrementAndGet();web.db.log.phone("network","portalShelf");
        }
    }
    static String diagnosis(Exception e){
        String msg=e.toString(),s=msg.toLowerCase(Locale.ROOT);
        if(e instanceof SecurityException||s.contains("permission")||s.contains("eacces")||s.contains("eperm")||s.contains("not permitted"))return "权限受限 · "+msg;
        if(s.contains("eaddrinuse")||s.contains("already in use"))return "端口占用 · "+msg;
        if(s.contains("eaddrnotavail")||s.contains("cannot assign"))return "地址不可用，请核对热点 · "+msg;
        return "绑定失败 · "+msg;
    }
}
