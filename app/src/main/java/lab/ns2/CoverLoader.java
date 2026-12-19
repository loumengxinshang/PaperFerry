package lab.ns2;

import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.BitmapFactory;
import java.io.*;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import android.util.LruCache;
import java.util.*;
import java.util.concurrent.*;
import static lab.ns2.Reading.Render;

/** Native phone only. All subscriptions and cache mutations run on the UI thread. */
final class CoverLoader {
    interface Decoder { Bitmap load(Catalog.Volume volume,int page,int edge) throws Exception; }
    interface Listener { void loaded(Picture image); }
    static final class Picture {
        final Bitmap bitmap;
        final int color;
        Picture(Bitmap bitmap){
            this.bitmap=bitmap;
            int r=0,g=0,b=0;
            for(int i=1;i<=6;i++)for(int j=1;j<=6;j++){
                int rgb=bitmap.getPixel(bitmap.getWidth()*i/7,bitmap.getHeight()*j/7);
                r+=Color.red(rgb);g+=Color.green(rgb);b+=Color.blue(rgb);
            }
            color=Color.rgb(r/36,g/36,b/36);
        }
    }
    static final long TIMEOUT_MS=12000;
    private static final class Job {
        final long started=android.os.SystemClock.uptimeMillis();
        final Set<Listener> listeners=new HashSet<>();
        Future<?> work;
    }
    private final Map<String,Job> pending=new HashMap<>();
    private final LruCache<String,Picture> images=new LruCache<String,Picture>(
            (int)Math.min(24L<<20,Runtime.getRuntime().maxMemory()/10)){
        @Override protected int sizeOf(String key,Picture image){return image.bitmap.getAllocationByteCount();}
    };
    private final PhoneStore store;
    private final Decoder decoder;
    private long epoch;
    CoverLoader(PhoneStore store,Decoder decoder){this.store=store;this.decoder=decoder;}
    private File disk;
    private long diskBytes=-1;
    private static final long MAX_DISK=96L<<20;
    CoverLoader(PhoneStore store,File directory){
        this(store);disk=directory;
    }
    CoverLoader(PhoneStore store,File directory,Decoder decode){
        this(store,decode);disk=directory;
    }
    // File names include the source revision, selected page and target size.
    // Only derived thumbnails are stored in the application's private cache.
    private Picture fromDisk(File file){
        if(!file.isFile())return null;
        try{
            Bitmap b=BitmapFactory.decodeFile(file.getPath());
            if(b!=null){file.setLastModified(System.currentTimeMillis());return new Picture(b);}
        }catch(RuntimeException ignored){}
        return null;
    }
    private synchronized void persist(File file,Bitmap bitmap)throws IOException{
        Files.createDirectories(disk.toPath());
        File temp=new File(disk,file.getName()+".tmp");
        try{
            try(OutputStream stream=new BufferedOutputStream(new FileOutputStream(temp))){
                if(!bitmap.compress(Bitmap.CompressFormat.PNG,100,stream))return;
            }
            long delta=temp.length()-file.length();
            Files.move(temp.toPath(),file.toPath(),StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);
            if(diskBytes>=0&&(diskBytes+=delta)<=MAX_DISK)return;
            File[] entries=disk.listFiles();
            if(entries==null){diskBytes=-1;return;}
            diskBytes=0;
            for(File entry:entries)diskBytes+=entry.length();
            if(diskBytes>MAX_DISK){
                Arrays.sort(entries,Comparator.comparingLong(File::lastModified));
                for(File entry:entries){
                    long size=entry.length();
                    if(entry.delete())diskBytes-=size;
                    if(diskBytes<=MAX_DISK*7/8)break;
                }
            }
        }finally{Files.deleteIfExists(temp.toPath());}
    }
    CoverLoader(PhoneStore store){
        this(store,(v,page,edge)->store.renderer.bitmap(v,new Render(page,edge,0,0,0,0,1)));
    }
    void clear(){epoch++;images.evictAll();}
    static String key(Catalog.Volume v,int page,int edge){
        return v.id+":"+v.stamp+":"+page+":"+edge;
    }
    Picture get(String key){
        Picture p=images.get(key);
        if(p!=null&&p.bitmap.isRecycled()){images.remove(key);return null;}
        return p;
    }
    Runnable request(Catalog.Volume volume,int page,int edge,Listener listener){
        String key=key(volume,page,edge);
        Job job=pending.get(key);
        if(job==null){
            job=new Job();
            Job task=job;
            long start=epoch;
            task.work=store.covers.submit(()->{
                long at=System.nanoTime();
                File file=disk==null?null:new File(disk,Catalog.key(key)+".png");
                Picture picture=null;boolean cached=false;
                try{
                    if(file!=null)picture=fromDisk(file);
                    cached=picture!=null;
                    if(!cached)picture=new Picture(decoder.load(volume,page,edge));
                }catch(OutOfMemoryError pressure){
                    // Release cache references on the UI thread before a bounded retry.
                    store.main.post(this::clear);
                    store.log.failure("coverMemoryPressure",pressure);
                }catch(Exception unavailable){store.log.failure("coverError",unavailable);}
                store.log.phone("cache",cached?"coverDiskHit":"coverDecode","ms",(System.nanoTime()-at)/1000000,"ok",picture!=null,"edge",edge);
                Picture result=picture;
                store.main.post(()->{
                    if(pending.get(key)!=task)return;
                    pending.remove(key);
                    // A displayed bitmap can outlive the LRU entry. Never recycle shared images.
                    if(result!=null&&start==epoch)images.put(key,result);
                    for(Listener l:new ArrayList<>(task.listeners))l.loaded(result);
                    task.listeners.clear();
                });
                if(!cached&&file!=null&&result!=null)try{persist(file,result.bitmap);}
                catch(IOException|RuntimeException e){store.log.failure("coverWriteError",e);}
            });
            pending.put(key,job);
        }
        job.listeners.add(listener);
        Job task=job;
        return ()->{
            task.listeners.remove(listener);
            if(!task.listeners.isEmpty()||pending.get(key)!=task)return;
            // Keep a short running decode for a quick return. A timed-out job
            // must not capture every subsequent retry for this cover.
            boolean expired=android.os.SystemClock.uptimeMillis()-task.started>=TIMEOUT_MS;
            if(store.covers.remove((Runnable)task.work)||expired||task.work.isDone()){
                pending.remove(key);task.work.cancel(expired);
            }
        };
    }
}
