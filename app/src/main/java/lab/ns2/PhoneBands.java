package lab.ns2;

import java.util.*;
import java.util.concurrent.*;
import org.json.*;
import static lab.ns2.Reading.*;
import static lab.ns2.Records.obj;

/** Phone-side compressed JPEGs feed visible and bounded client prefetch requests. */
final class PhoneBands implements AutoCloseable {
    private final Library library;
    private final Semaphore renders;
    private final ExecutorService worker=Executors.newSingleThreadExecutor(task->{
        Thread t=new Thread(task,"PaperFerry-bands");t.setDaemon(true);t.setPriority(Thread.MIN_PRIORITY);return t;
    });
    private static final class Window {
        final String owner,identity;
        final Catalog.Volume volume;
        final JSONObject frame,hint;
        final long version;
        volatile long touched=System.nanoTime();
        Window(String owner,Catalog.Volume v,JSONObject f,JSONObject h,long version){
            this.owner=owner;volume=v;frame=f;hint=h;this.version=version;
            identity=v.stamp+"|"+version+"|"+h.toString();
        }
    }
    private final Map<String,Window> windows=new HashMap<>();
    private final Map<String,Set<String>> wanted=new HashMap<>();
    private final LinkedHashMap<String,byte[]> ready=new LinkedHashMap<>(32,.75f,true);
    // Only keep a short tail for a live view. All entries count against the
    // original compressed-phone budget and are discarded on drop/expiry.
    private final Map<String,LinkedHashSet<String>> recent=new HashMap<>();
    private final Set<String> queued=new HashSet<>();
    private int bytes;
    private boolean closed;
    private long hits,requests,lastMs;
    PhoneBands(Library lib,Semaphore slots){library=lib;renders=slots;}
    static int budget(int mode){
        int cap=new int[]{0,16,32,64,96}[limit(mode,0,4)]<<20;
        return (int)Math.min(cap,Runtime.getRuntime().maxMemory()/8);
    }
    private static String key(Catalog.Volume v,Render r){
        return v.id+"|"+v.stamp+"|"+r.page+"|"+r.edge+"|"+r.compression+"|"+r.detail+
                "|"+r.left+"|"+r.from+"|"+r.right+"|"+r.to;
    }
    synchronized byte[] take(Catalog.Volume v,Render spec){
        if(closed||library.aheadMode==0)return null;
        requests++;
        byte[] image=ready.get(key(v,spec));
        if(image!=null){hits++;remember(v,spec,image);}
        return image;
    }
    synchronized void remember(Catalog.Volume v,Render spec,byte[] data){
        if(closed||library.aheadMode==0||data.length>budget(library.aheadMode))return;
        String id=key(v,spec);
        boolean active=false;
        for(Window w:windows.values()){
            if(w.volume!=v||!current(w))continue;
            active=true;
            LinkedHashSet<String> tail=recent.computeIfAbsent(w.owner,k->new LinkedHashSet<>());
            tail.remove(id);tail.add(id);
            while(tail.size()>8)tail.remove(tail.iterator().next());
        }
        if(!active)return;
        byte[] old=ready.put(id,data);
        bytes+=data.length-(old==null?0:old.length);trim();
    }
    // Foreground and speculative requests for the same JPEG share a render.
    private final ConcurrentMap<String,FutureTask<byte[]>> encoding=new ConcurrentHashMap<>();
    byte[] render(Catalog.Volume v,Render spec)throws Exception{
        String id=key(v,spec);
        FutureTask<byte[]> job=new FutureTask<>(()->{
            synchronized(this){
                byte[] cached=library.aheadMode==0?null:ready.get(id);
                if(cached!=null)return cached;
            }
            return library.engine.jpeg(v,spec);
        });
        FutureTask<byte[]> other=encoding.putIfAbsent(id,job);
        try{
            if(other!=null)return other.get();
            job.run();return job.get();
        }catch(ExecutionException failure){
            if(failure.getCause() instanceof Exception)throw (Exception)failure.getCause();
            throw failure;
        }finally{if(other==null)encoding.remove(id,job);}
    }
    synchronized void record(long ms){lastMs=ms;}
    synchronized JSONObject diagnostics(){
        return obj("hits",hits,"requests",requests,"render",lastMs,"bands",ready.size(),"kb",bytes/1024);
    }
    synchronized void update(String owner,JSONObject frame,JSONObject hint){
        Catalog.Volume v=library.index.volumes.get(frame.optString("vol"));
        if(closed||library.aheadMode==0||v==null||!frame.optBoolean("strip")||!v.available()
                ||!v.stamp.equals(frame.optString("stamp"))){drop(owner);return;}
        if(hint==null||hint.optLong("seq")!=frame.optLong("seq"))return;
        int first=hint.optInt("first"),last=hint.optInt("last");
        if(first<1||last<first||last>frame.optInt("total")||last-first>64)return;
        Window next=new Window(owner,v,frame,hint,library.preferenceVersion),old=windows.get(owner);
        if(old!=null&&old.identity.equals(next.identity)){old.touched=next.touched;return;}
        if(old!=null&&old.volume!=v)drop(owner);
        windows.put(owner,next);
        if(queued.add(owner))worker.execute(()->run(owner));
    }
    private synchronized boolean current(Window w){
        return !closed&&library.aheadMode!=0&&windows.get(w.owner)==w&&w.version==library.preferenceVersion&&
                library.index.volumes.get(w.volume.id)==w.volume&&library.enabled(w.volume.edition.book.id);
    }
    private void run(String owner){
        Window w;
        synchronized(this){w=windows.get(owner);}
        try{
            if(w==null||!current(w))return;
            List<Render> jobs=plan(w);
            synchronized(this){
                if(!current(w))return;
                Set<String> keys=new HashSet<>();
                for(Render spec:jobs)keys.add(key(w.volume,spec));
                wanted.put(owner,keys);trim();
            }
            for(Render spec:jobs){
                String key=key(w.volume,spec);
                synchronized(this){if(!current(w))break;if(ready.containsKey(key))continue;}
                // One background decode at most. Give waiting foreground work both permits.
                while(renders.availablePermits()<2||renders.hasQueuedThreads()){
                    if(!current(w))return;
                    Thread.sleep(14);
                }
                if(!renders.tryAcquire())return;
                byte[] data;
                try{if(!current(w))return;data=render(w.volume,spec);}
                finally{renders.release();}
                synchronized(this){
                    if(!current(w)){
                        // A moving viewport may have advanced during encoding.
                        // Reuse the result only for the same active volume and generation.
                        Window next=windows.get(owner);
                        if(next==null||next.volume!=w.volume||next.version!=w.version||!current(next))break;
                    }
                    if(data.length>budget(library.aheadMode))continue;
                    byte[] old=ready.put(key,data);bytes+=data.length-(old==null?0:old.length);trim();
                }
            }
        }catch(InterruptedException stop){Thread.currentThread().interrupt();}
        catch(Exception ignored){/* Foreground requests handle file and decoding failures. */}
        finally{
            synchronized(this){
                if(!closed&&windows.get(owner)!=null&&windows.get(owner)!=w)worker.execute(()->run(owner));
                else queued.remove(owner);
            }
        }
    }
    private List<Render> plan(Window w)throws Exception{
        JSONObject h=w.hint,p=library.prefs("ns",w.volume.edition.book.id);
        int dir=limit(h.optInt("dir"),-1,1);
        int front=dir==0?2:h.optBoolean("fast")?5:h.optBoolean("start")?3:4;
        List<Render> a=new ArrayList<>(),b=new ArrayList<>(),out=new ArrayList<>();
        try(Document doc=library.engine.open(w.volume)){
            side(w,doc,p,dir<0?-1:1,front,a);
            side(w,doc,p,dir<0?1:-1,dir==0||h.optBoolean("turn")?2:1,b);
        }
        int lead=dir==0?0:Math.min(h.optBoolean("fast")?4:2,a.size());
        out.addAll(a.subList(0,lead));
        for(int i=lead,k=0;i<a.size()||k<b.size();i++,k++){
            if(i<a.size())out.add(a.get(i));
            if(k<b.size())out.add(b.get(k));
        }
        return out;
    }
    private void side(Window w,Document doc,JSONObject p,int step,int screens,List<Render> out)throws Exception{
        JSONObject h=w.hint;
        boolean continuous=w.frame.optBoolean("continuous");
        int edge=limit(h.optInt("edge"),96,4096),total=w.frame.optInt("total");
        double span=clamp(h.optDouble("span",1),.04,5)*screens;
        int page=h.optInt(step>0?"last":"first"),origin=page;
        double start=clamp(h.optDouble(step>0?"bottom":"top",0),0,1);
        double x1=clamp(h.optDouble("x1",0),0,.45),x2=clamp(h.optDouble("x2",1),.55,1);
        double y1=clamp(h.optDouble("y1",0),0,.45),y2=clamp(h.optDouble("y2",1),.55,1);
        for(;page>=1&&page<=total&&Math.abs(page-origin)<12&&span>0&&out.size()<24;page+=step){
            if(!current(w))return;
            int[] size=doc.size(page);
            double height=(double)size[1]/size[0]*(y2-y1)/(x2-x1);
            int n=Math.max(1,(int)Math.ceil(height/(continuous?.35:1.6)));
            if(n>100000)return;
            int i=page==origin?(int)Math.round((start-y1)*n/(y2-y1))-(step<0?1:0):(step>0?0:n-1);
            for(;i>=0&&i<n&&out.size()<24&&span>0;i+=step){
                double from=Math.round((y1+(y2-y1)*i/n)*1e6)/1e6,to=Math.round((y1+(y2-y1)*(i+1)/n)*1e6)/1e6;
                int pixels=limit((int)Math.ceil(edge*Math.max(1,height/n)),96,4096);
                out.add(continuous?new Render(page,pixels,p,x1,from,x2,to):new Render(page,pixels,p,from,to));
                span-=height/n;
            }
        }
    }
    private void trim(){
        int budget=budget(library.aheadMode);
        Iterator<Map.Entry<String,byte[]>> it=ready.entrySet().iterator();
        while(it.hasNext()){
            Map.Entry<String,byte[]> item=it.next();boolean used=false;
            for(Set<String> set:wanted.values())if(set.contains(item.getKey())){used=true;break;}
            if(!used)for(Set<String> tail:recent.values())if(tail.contains(item.getKey())){used=true;break;}
            if(!used||bytes>budget){bytes-=item.getValue().length;it.remove();}
        }
    }
    synchronized void expire(){
        long now=System.nanoTime();
        for(Window w:new ArrayList<>(windows.values()))
            if(!current(w)||now-w.touched>7000000000L)drop(w.owner);
    }
    synchronized void drop(String owner){
        windows.remove(owner);recent.remove(owner);wanted.remove(owner);trim();
    }
    synchronized void clear(){windows.clear();wanted.clear();recent.clear();ready.clear();bytes=0;}
    public synchronized void close(){closed=true;clear();worker.shutdownNow();}
}
