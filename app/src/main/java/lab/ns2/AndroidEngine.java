package lab.ns2;

import android.content.ContentResolver;
import android.graphics.*;
import android.graphics.pdf.PdfRenderer;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import java.io.*;
import java.util.concurrent.*;
import static lab.ns2.Catalog.*;
import static lab.ns2.Reading.*;

/** No byte-array PDF, application page cache or intermediary file. */
final class AndroidEngine implements Engine {
    final ContentResolver resolver;
    final long pixelLimit=Math.min(5000000L,Math.max(1000000L,Runtime.getRuntime().maxMemory()/56));
    private final Semaphore work=new Semaphore(2,true);
    private final Semaphore pdfFiles=new Semaphore(2,true);
    private final File cache;
    AndroidEngine(ContentResolver resolver){this(resolver,null);}
    AndroidEngine(ContentResolver resolver,File cache){this.resolver=resolver;this.cache=cache;}
    @Override public File privateCache(File root){return cache==null?root:cache;}
    @Override public InputStream text(Volume volume)throws IOException{
        if(GuideSamples.story(volume.entry(1).uri))return GuideSamples.text();
        Uri uri=Uri.parse(volume.entry(1).uri);
        if(!"content".equals(uri.getScheme()))throw new FileNotFoundException();
        InputStream stream=resolver.openInputStream(uri);
        if(stream==null)throw new FileNotFoundException();
        return stream;
    }
    @Override public byte[] illustration(byte[] data)throws IOException{
        BitmapFactory.Options opts=new BitmapFactory.Options();
        opts.inJustDecodeBounds=true;BitmapFactory.decodeByteArray(data,0,data.length,opts);
        if(opts.outWidth<1||opts.outHeight<1||opts.outWidth>32768||opts.outHeight>32768)throw new IOException("插图不可用");
        int size=1;
        while(Math.max(opts.outWidth,opts.outHeight)>1280*size)size*=2;
        opts.inJustDecodeBounds=false;opts.inSampleSize=size;
        Bitmap b=BitmapFactory.decodeByteArray(data,0,data.length,opts);
        if(b==null)throw new IOException("插图解码失败");
        try{
            ByteArrayOutputStream out=new ByteArrayOutputStream();
            if(!b.compress(Bitmap.CompressFormat.JPEG,84,out))throw new IOException("插图处理失败");
            return out.toByteArray();
        }finally{b.recycle();}
    }
    private ParcelFileDescriptor file(Entry e)throws IOException{
        Uri uri=Uri.parse(e.uri);
        if(!"content".equals(uri.getScheme()))throw new FileNotFoundException();
        ParcelFileDescriptor fd=resolver.openFileDescriptor(uri,"r");
        if(fd==null)throw new FileNotFoundException();
        return fd;
    }
    @Override public Document open(Volume volume)throws IOException{
        if(!volume.available())throw new FileNotFoundException();
        if(!volume.pdf)return new Pictures(volume);
        try{
            if(!pdfFiles.tryAcquire(6,TimeUnit.SECONDS))throw new IOException("PDF 正忙，请重试");
        }catch(InterruptedException e){
            Thread.currentThread().interrupt();throw new InterruptedIOException();
        }
        try{return new Pdf(file(volume.entry(1)),pdfFiles);}
        catch(IOException|RuntimeException|Error e){pdfFiles.release();throw e;}
    }
    static final class Pdf implements Document {
        final PdfRenderer renderer;
        final Semaphore permits;
        boolean closed;
        Pdf(ParcelFileDescriptor fd,Semaphore permits)throws IOException{
            this.permits=permits;
            try{renderer=new PdfRenderer(fd);}
            catch(IOException|RuntimeException|Error e){
                try{fd.close();}catch(IOException ignored){}
                throw e;
            }
        }
        @Override public int count(){return renderer.getPageCount();}
        @Override public int[] size(int n){
            try(PdfRenderer.Page page=renderer.openPage(n-1)){return new int[]{page.getWidth(),page.getHeight()};}
        }
        @Override public void close(){
            if(!closed){closed=true;try{renderer.close();}finally{permits.release();}}
        }
    }
    @Override public byte[] jpeg(Volume volume,Render render)throws Exception{
        return execute(volume,render,b->{
            ByteArrayOutputStream stream=new ByteArrayOutputStream();
            try{
                if(!b.compress(Bitmap.CompressFormat.JPEG,render.compression,stream))throw new IOException("压缩失败");
                return stream.toByteArray();
            }finally{b.recycle();}
        });
    }
    Bitmap bitmap(Volume volume,Render render)throws Exception{
        return execute(volume,render,b->b);
    }
    interface Sink<T>{T take(Bitmap bitmap)throws IOException;}
    private <T> T execute(Volume volume,Render spec,Sink<T> consumer)throws Exception{
        if(!work.tryAcquire(6,TimeUnit.SECONDS))throw new IOException("渲染繁忙，请重试");
        try{
            if(Thread.currentThread().isInterrupted())throw new InterruptedIOException();
            try(Document document=open(volume)){
                if(spec.page>document.count())throw new IOException("页码已变化，请刷新");
                Bitmap result;
                if(document instanceof Pdf){
                    try(PdfRenderer.Page p=((Pdf)document).renderer.openPage(spec.page-1)){
                        int[] out=spec.dimensions(p.getWidth(),p.getHeight(),pixelLimit);
                        result=Bitmap.createBitmap(out[0],out[1],Bitmap.Config.ARGB_8888);
                        try{
                            result.eraseColor(Color.WHITE);
                            Matrix matrix=regionMatrix(spec,p.getWidth(),p.getHeight(),out[0],out[1]);
                            p.render(result,null,matrix,PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY);
                        }catch(RuntimeException|OutOfMemoryError failure){result.recycle();throw failure;}
                    }
                }else{
                    int[] nativeSize=document.size(spec.page);
                    int[] out=spec.dimensions(nativeSize[0],nativeSize[1],pixelLimit);
                    result=picture(volume.entry(spec.page),spec,nativeSize,out);
                }
                if(Thread.currentThread().isInterrupted()){result.recycle();throw new InterruptedIOException();}
                return consumer.take(result);
            }
        }catch(OutOfMemoryError memory){throw new IOException("渲染内存不足，请调至流畅画质",memory);}
        finally{work.release();}
    }
    static Matrix regionMatrix(Render spec,int width,int height,int destWidth,int destHeight){
        // Source coordinates always refer to the renderer's visible page, also
        // for PDFs whose adjacent pages have different embedded crop boxes.
        double w=destWidth/(spec.right-spec.left),h=destHeight/(spec.to-spec.from);
        Matrix matrix=new Matrix();
        matrix.setScale((float)(w/width),(float)(h/height));
        matrix.postTranslate((float)(-w*spec.left),(float)(-h*spec.from));
        return matrix;
    }
    @SuppressWarnings("deprecation")
    private Bitmap picture(Entry e,Render request,int[] size,int[] out)throws IOException{
        int w=size[0],h=size[1];
        int first=(int)Math.floor(h*request.from),last=(int)Math.ceil(h*request.to);
        Rect region=new Rect((int)Math.floor(w*request.left),Math.min(h-1,first),
                (int)Math.ceil(w*request.right),Math.min(h,last));
        if(region.isEmpty())throw new IOException("图像区域为空");
        BitmapFactory.Options o=new BitmapFactory.Options();
        o.inPreferredConfig=Bitmap.Config.ARGB_8888;
        int sample=1;
        while(sample<1<<24&&((long)region.width()*region.height()/sample/sample>pixelLimit||
                region.width()/(sample*2)>=out[0]&&region.height()/(sample*2)>=out[1]))sample*=2;
        o.inSampleSize=sample;
        Bitmap raw=null;
        if(GuideSamples.picture(e.uri))raw=GuideSamples.draw(e.uri,region,sample);
        else if(region.left==0&&region.right==w&&first==0&&last==h){
            Uri uri=Uri.parse(e.uri);
            if(!"content".equals(uri.getScheme()))throw new FileNotFoundException();
            try(InputStream source=resolver.openInputStream(uri)){
                if(source==null)throw new FileNotFoundException();
                raw=BitmapFactory.decodeStream(source,null,o);
            }
        }else try(ParcelFileDescriptor fd=file(e)){
            BitmapRegionDecoder decoder=BitmapRegionDecoder.newInstance(fd.getFileDescriptor(),false);
            if(decoder!=null)try{raw=decoder.decodeRegion(region,o);}finally{decoder.recycle();}
        }
        if(raw==null)throw new IOException("图像损坏或不支持分区解码");
        // Preserve source resolution on small images. Flatten alpha only in the transient display buffer.
        int width=Math.min(raw.getWidth(),out[0]),height=Math.min(raw.getHeight(),out[1]);
        boolean exact=region.left==w*request.left&&region.right==w*request.right&&first==h*request.from&&last==h*request.to;
        if(exact&&raw.getWidth()==width&&raw.getHeight()==height&&!raw.hasAlpha())return raw;
        try{
            Bitmap display=Bitmap.createBitmap(width,height,Bitmap.Config.ARGB_8888);
            display.eraseColor(Color.WHITE);
            RectF dest=new RectF(region);
            regionMatrix(request,w,h,width,height).mapRect(dest);
            new Canvas(display).drawBitmap(raw,null,dest,new Paint(Paint.FILTER_BITMAP_FLAG));
            return display;
        }finally{raw.recycle();}
    }
    static Rect trim(Bitmap b){
        int w=b.getWidth(),h=b.getHeight();
        int l=0,r=w,t=0,bot=h;
        for(int x=0;x<w/5;x+=Math.max(1,w/400)){
            if(!whiteLine(b,x,true))break;l=x;
        }
        for(int x=w-1;x>w*4/5;x-=Math.max(1,w/400)){
            if(!whiteLine(b,x,true))break;r=x+1;
        }
        for(int y=0;y<h/5;y+=Math.max(1,h/400)){
            if(!whiteLine(b,y,false))break;t=y;
        }
        for(int y=h-1;y>h*4/5;y-=Math.max(1,h/400)){
            if(!whiteLine(b,y,false))break;bot=y+1;
        }
        return new Rect(l,t,r,bot);
    }
    private static boolean whiteLine(Bitmap b,int n,boolean vertical){
        int count=vertical?b.getHeight():b.getWidth(),dark=0;
        for(int i=0;i<count;i+=Math.max(1,count/160)){
            int pixel=vertical?b.getPixel(n,i):b.getPixel(i,n);
            if(Math.min(Color.red(pixel),Math.min(Color.green(pixel),Color.blue(pixel)))<236&&++dark>1)return false;
        }
        return true;
    }
}
