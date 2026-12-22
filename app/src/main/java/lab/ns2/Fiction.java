package lab.ns2;

import java.io.*;
import java.util.*;
import org.json.*;
import static lab.ns2.Catalog.*;
import static lab.ns2.Reading.*;
import static lab.ns2.Records.obj;

/** One phone-managed store for the local reader and authenticated shelf sessions. */
final class Fiction {
    final Library library;
    private final Map<String,Novel> opened=new HashMap<>();
    private File directory;
    private NovelIndex indexes;
    Fiction(Library library){this.library=library;}
    private synchronized File dir()throws IOException{
        if(directory==null){
            File cache=library.engine.privateCache(library.root);
            directory=new File(cache,"novel-session");
            indexes=new NovelIndex(cache);
            File[] stale=directory.listFiles();
            if(stale!=null)for(File f:stale)if(f.isFile()&&f.getName().matches("pf(body|book)-[0-9]+\\.(bin|epub)"))f.delete();
        }
        if(!directory.isDirectory()&&!directory.mkdirs())throw new IOException("请检查手机可用空间");
        return directory;
    }
    private synchronized Novel acquire(Volume v,String charset)throws Exception{
        boolean epub=v.entry(1).ext.equals("epub");
        String prefix=v.id+":"+v.stamp+":";
        String key=prefix+(epub?"EPUB":charset);
        Novel n=opened.get(key);
        if(n==null&&!epub){
            Novel automatic=opened.get(prefix+"自动");
            if(automatic!=null&&automatic.encoding.equals(charset))n=automatic;
        }
        if(n==null){
            require(opened.size()<6,"打开的小说太多，请先退出其他阅读页");
            Entry src=v.entry(1);
            String diskKey=Catalog.key(key);
            boolean reuse=src.modified>0&&src.size>0;
            File folder=dir();
            // Re-open through the provider even on a hit, so a lost grant never
            // exposes cached text. Unknown file versions are session-only.
            try(InputStream in=library.engine.text(v)){
                require(in!=null,"来源不可用");
                if(reuse)n=indexes.read(diskKey,epub);
                if(n==null&&reuse&&!epub&&!"自动".equals(charset)&&!opened.containsKey(prefix+"自动")){
                    Novel old=indexes.read(Catalog.key(prefix+"自动"),false);
                    if(old!=null&&old.encoding.equals(charset)){n=old;key=prefix+"自动";}
                }
                if(n==null)n=Novel.build(folder,in,epub,charset);
            }
            opened.put(key,n);
            if(reuse&&n.cacheId==null)indexes.publish(diskKey,n,opened.values());
        }
        n.refs++;return n;
    }
    private synchronized void release(Novel n){
        if(n!=null&&--n.refs==0){opened.values().remove(n);indexes.release(n,opened.values());}
    }
    void verify(Volume v,JSONObject point)throws Exception{
        Novel n=acquire(v,point.optString("encoding","自动"));
        try{
            int index=point.optInt("page")-1;
            require(n.chapters.size()==point.optInt("total")&&index>=0&&index<n.chapters.size()
                    &&point.optInt("offset")<n.chapters.get(index).size,"小说或章节已变化，无法恢复到原位置");
        }finally{release(n);}
    }
    void verifyMarks(Volume v,JSONArray list)throws Exception{
        Set<String> checked=new HashSet<>();
        for(int i=0;i<list.length();i++){
            JSONObject first=list.optJSONObject(i);
            if(!v.id.equals(first.optString("vol")))continue;
            String encoding=first.optString("encoding");
            if(!checked.add(encoding))continue;
            Novel n=acquire(v,encoding);
            try{
                for(int k=i;k<list.length();k++){
                    JSONObject m=list.optJSONObject(k);
                    if(!v.id.equals(m.optString("vol"))||!encoding.equals(m.optString("encoding")))continue;
                    int ch=m.optInt("chapter",-1),pos=m.optInt("offset",-1);
                    require(ch>=0&&ch<n.chapters.size()&&pos>=0&&pos<n.chapters.get(ch).size,"小说书签已超出正文范围");
                }
            }finally{release(n);}
        }
    }
    // Only geometry and page animation vary with the effective reading direction.
    // Never apply a saved screen rotation or a device setting from a profile.
    private static final List<String> LAYOUT=Arrays.asList("size","line","leading","spacing","paragraph",
            "rowSpace","pageMargin","margin","marginRight","outerSplit","indent","align","heading",
            "top","bottom","columns","divider","gap","motion");
    static JSONObject style(JSONObject raw){
        JSONObject result=styleFields(raw);
        for(String side:Arrays.asList("landscape","portrait")){
            if(!raw.has(side))continue;
            JSONObject profile=raw.optJSONObject(side);
            require(profile!=null&&LAYOUT.containsAll(keys(profile)),"横竖屏排版参数无效");
            put(result,side,styleFields(profile));
        }
        return result;
    }
    private static JSONObject styleFields(JSONObject raw){
        JSONObject sanitized=obj();
        String[] names={"size","line","spacing","margin","columns","theme","font","indent","paragraph",
                "top","bottom","gap","heading","align","divider","motion","left","zone","pinch",
                "immersive","awake","volume","header","footer","day","night","light","dark","follow",
                "speed","inset","ahead","reverse","ink","nightInk","leading",
                "remaining","vertical","swipeLight","nightFollow","animation","lite","inkVersion",
                "turnAxis","textRate","hand","volumeReverse","volumeRate","orientation","marginRight",
                "quiet","autoSeconds","autoClock","fastSkip","outerSplit","rowSpace","pageMargin","rotation"};
        int[] min={12,12,0,0,0,0,0,0,0, 0,0,2,100,0,0,0,0,20,0, 0,0,0,0,0,0,3,1,1,0, 0,0,0,0,0,0,120, 0,0,0,0,0,0,0, 0,0,0,0,0,0,0, 0,3,0,0,0,0,0,0};
        int[] max={48,26,6,15,3,5,2,2,24, 15,15,12,175,1,1,2,1,44,1, 1,1,1,1,1,5,4,100,100,1, 2,96,1,1,2,2,260, 1,1,1,1,2,1,1, 2,2,2,1,2,2,15, 1,300,1,2,1,8,15,2};
        for(int i=0;i<names.length;i++)if(raw.has(names[i])){
            int value=raw.optInt(names[i],-1);
            require(value>=min[i]&&value<=max[i],"排版参数无效");put(sanitized,names[i],names[i].equals("font")?0:value);
        }
        if(sanitized.has("day"))require(sanitized.optInt("day")!=3&&sanitized.optInt("day")!=4,"日间主题无效");
        return sanitized;
    }
    final class Session implements AutoCloseable {
        final String device,writer=Catalog.key(UUID.randomUUID().toString());
        private Novel book;
        private Volume volume;
        private long order;
        private String token="";
        private boolean closed;
        volatile String reading="";
        volatile JSONObject shown=obj();
        Session(String device){this.device=device;}
        private JSONObject open(JSONObject input)throws Exception{
            Volume v=library.anyVolume(input.optString("vol"));
            require(v.edition.book.novel&&v.available()&&v.issue.isEmpty(),"小说不可用，请刷新书库或重新授权");
            require(input.optString("stamp",v.stamp).equals(v.stamp),"文件已更改，请重新打开");
            JSONObject last;long revision;
            synchronized(library){
                last=library.last(v.edition.book.id);revision=library.revision(v.edition.book.id);
            }
            String encoding=input.optString("encoding",v.stamp.equals(last.optString("stamp"))?last.optString("encoding","自动"):"自动");
            if(encoding.equals("EPUB"))encoding="自动";
            Novel n=acquire(v,encoding);
            if(!valid(v)){release(n);throw new IllegalArgumentException("文件已更改，请重新打开");}
            stop();volume=v;book=n;token=UUID.randomUUID().toString();
            String name=library.title(v.edition.book);
            if(!n.title.isEmpty()&&!library.record(v.edition.book.id).has("name"))name=n.title;
            boolean resume=!input.optBoolean("begin")&&v.id.equals(last.optString("vol"));
            boolean changed=resume&&!v.stamp.equals(last.optString("stamp"));
            int page=limit((resume?last.optInt("page",1):1)-1,0,n.chapters.size()-1);
            int offset=resume&&!changed?limit(last.optInt("offset"),0,Math.max(0,n.chapters.get(page).size-1)):0;
            return obj("token",token,"stamp",v.stamp,"title",name,"author",n.author,"encoding",n.encoding,"changed",changed,
                    "encodings",new JSONArray(Arrays.asList(Novel.ENCODINGS)),"chapters",n.chapters.size(),
                    "parts",n.parts.size(),"length",n.length,"rev",revision,
                    "offset",offset,"part",n.locate(page,offset),"cover",!n.cover.isEmpty(),
                    "prefs",library.novelStyle(device),"prefetch",library.aheadMode>0,
                    "groups",n.volumes(),"marks",marks(v.edition.book.id));
        }
        JSONArray marks(String id){
            JSONArray result=new JSONArray(),all=array(library.record(id),"novelMarks");
            for(int i=all.length()-1;i>=0;i--){
                JSONObject m=all.optJSONObject(i);
                if(m!=null&&volume.id.equals(m.optString("vol"))&&volume.stamp.equals(m.optString("stamp"))&&
                        book.encoding.equals(m.optString("encoding"))){
                    int chapter=m.optInt("chapter",-1),off=m.optInt("offset",-1);
                    if(chapter>=0&&chapter<book.chapters.size()&&off>=0&&off<book.chapters.get(chapter).size)
                        result.put(obj("chapter",chapter,"offset",off,"title",book.chapters.get(chapter).name,
                                "part",book.locate(chapter,off),"time",m.optLong("time"),"percent",
                                Math.min(99,(int)(100L*(book.chapters.get(chapter).start+off)/book.length))));
                }
            }
            return result;
        }
        boolean valid(Volume v){
            Volume current=library.index.volumes.get(v.id);
            return current!=null&&current.available()&&current.stamp.equals(v.stamp)
                    &&current.edition.book.novel&&library.enabled(current.edition.book.id);
        }
        synchronized JSONObject request(JSONObject input)throws Exception{
            require(!closed,"会话已结束");
            String op=input.optString("job");
            if(op.equals("open"))return open(input);
            require(book!=null&&token.equals(input.optString("token")),"小说会话已变化，请重新打开");
            if(op.equals("close")){stop();return obj("ok",true);}
            require(valid(volume),"小说已更新或来源不可用，请重新打开");
            String id=volume.edition.book.id;
            switch(op){
                case "position":return book.position(input.optInt("absolute",-1));
                case "marks":{
                    JSONArray list=marks(id);
                    if(input.optBoolean("preview"))book.excerpts(list);
                    return obj("marks",list);
                }
                case "bookmark":{
                    int ch=input.optInt("chapter",-1),pos=input.optInt("offset",-1);
                    require(ch>=0&&ch<book.chapters.size()&&pos>=0&&pos<book.chapters.get(ch).size,"书签位置无效");
                    boolean added=library.novelMark(volume,book.encoding,ch,pos,input.optBoolean("add"));
                    return obj("added",added,"marks",marks(id));
                }
                case "toc":return obj("rows",book.toc(input.optInt("start",0)));
                case "locate":{
                    int page=input.optInt("chapter",-1),offset=input.optInt("offset",0);
                    return obj("part",book.locate(page,offset));
                }
                case "block":return book.block(input.optInt("part",-1));
                case "picture":{
                    int image=input.optInt("picture",-2);
                    byte[] bytes=library.engine.illustration(book.image(image));
                    if(input.optBoolean("preview")&&bytes.length>128*1024)return obj("skipped",true);
                    require(bytes.length<=2<<20,"插图过大");
                    return obj("jpeg",Base64.getEncoder().encodeToString(bytes));
                }
                case "style":{
                    JSONObject settings=style(object(input,"prefs"));
                    library.novelStyle(device,settings);return obj("ok",true);
                }
                case "state":{
                    boolean active=input.optBoolean("active")&&!reading.isEmpty();
                    library.heartbeat(writer,device,id,active,Math.max(0,input.optLong("idle")),System.currentTimeMillis());
                    return state(id);
                }
                case "save":{
                    int i=input.optInt("part",-1);
                    require(i>=0&&i<book.parts.size(),"正文位置无效");
                    Novel.Part p=book.parts.get(i);
                    Novel.Chapter c=book.chapters.get(p.chapter);
                    int offset=input.optInt("offset",-1);
                    require(offset>=p.start&&offset<p.start+p.size,"正文位置无效");
                    boolean end=i+1==book.parts.size()&&input.optBoolean("end");
                    int percent=end?100:Math.min(99,(int)(100L*(c.start+offset)/book.length));
                    JSONObject point=obj("book",id,"edition",volume.edition.id,"vol",volume.id,"page",p.chapter+1,
                            "total",book.chapters.size(),"stamp",volume.stamp,"end",end,"y",(double)offset/c.size,
                            "encoding",book.encoding,"offset",offset,"percent",percent,"jump",input.optBoolean("jump"));
                    synchronized(library){
                        long base=input.optLong("base",-1);
                        if(base!=library.revision(id))return put(state(id),"conflict",true);
                        JSONObject result=library.commit(writer,device,++order,base,point);
                        if(result.optBoolean("saved")){
                            shown=result.optJSONObject("position");reading=id;
                        }
                        return result;
                    }
                }
                default:throw new IllegalArgumentException("无效的小说操作");
            }
        }
        JSONObject state(String id){
            synchronized(library){
                JSONObject last=library.last(id);
                return obj("rev",library.revision(id),"last",last,"mine",writer.equals(last.optString("writer")),
                        "prefetch",library.aheadMode>0);
            }
        }
        synchronized void pause(){if(!reading.isEmpty())library.heartbeat(writer,device,reading,false,0,System.currentTimeMillis());}
        private void stop(){
            pause();reading="";shown=obj();token="";release(book);book=null;volume=null;
        }
        public synchronized void close(){if(!closed){closed=true;stop();library.retire(writer);}}
    }
}
