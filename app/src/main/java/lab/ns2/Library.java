package lab.ns2;

import java.io.*;
import java.nio.file.*;
import java.util.*;
import org.json.*;
import static java.nio.charset.StandardCharsets.UTF_8;
import static lab.ns2.Catalog.*;
import static lab.ns2.Reading.*;
import static lab.ns2.Records.obj;

/**
 * Single-process authority. Independent index and user records keep page commits
 * small. Writes are serialised by the caller's I/O worker and swapped atomically.
 */
final class Library {
    final File root;
    final Engine engine;
    final Fiction novels;
    volatile Catalog index=new Catalog(Collections.emptyList());
    private volatile JSONObject data=obj();
    volatile long generation,phoneGeneration;
    volatile int aheadMode=2;
    final ReadingTime time=new ReadingTime();
    volatile Diagnostics log=Diagnostics.OFF;
    // Only a commit to the same current book and volume may reuse bound phone views.
    volatile long structure;
    private String foregroundVolume="";
    volatile long preferenceVersion,resumeEpoch;
    volatile String warning="";
    private boolean locked,indexLocked;
    final Set<String> retired=new LinkedHashSet<>();
    Library(File root,Engine engine){
        this.root=root;this.engine=engine;novels=new Fiction(this);
        if(!root.isDirectory()&&!root.mkdirs())warning="无法创建应用数据目录";
        try{
            JSONObject existing=read("index.json");
            require(existing.length()==0||existing.optJSONArray("sources")!=null,"缺少目录索引");
            index=Catalog.parse(array(existing,"sources"));
        }
        catch(Exception invalid){indexLocked=true;warning="目录索引异常，已保护旧文件，请恢复或重新扫描";}
        try{
            JSONObject existing=read("shelf.json");
            require(!existing.has("books")||existing.optJSONObject("books")!=null,"书籍记录异常");
            for(String device:Arrays.asList("phone","ns"))validate(object(existing,device),device.equals("phone"),false);
            for(String book:keys(object(existing,"books"))){
                JSONObject r=object(object(existing,"books"),book);
                for(String device:Arrays.asList("phone","ns"))validate(object(r,device),device.equals("phone"),true);
            }
            migrateZoomOrder(object(existing,"ns"),existing);
            put(existing,"zoomOrderVersion",1);
            data=realign(existing,index,false);
            if(data.has("readingTime"))time.replace(ReadingTime.parse(data.optJSONArray("readingTime")));
        }
        catch(Exception invalid){locked=true;warning="阅读数据异常，已保护旧文件，请从备份恢复";}
    }
    private static void migrateZoomOrder(JSONObject ns,JSONObject source){
        // The old recommended preset wrote 0 explicitly. Only migrate old presets,
        // leaving calibrated keys and subsequent manual reversals intact.
        if(!source.has("zoomOrderVersion")&&ns.optInt("shoulders",1)!=0&&ns.optInt("zoomOrder",-1)==0)
            ns.remove("zoomOrder");
    }
    boolean requiresIndexRecovery(){return indexLocked;}
    boolean requiresDataRecovery(){return locked;}
    private void protect(String filename)throws IOException{
        File file=new File(root,filename);
        if(file.exists())Files.copy(file.toPath(),new File(root,filename+".damaged-"+UUID.randomUUID()).toPath());
    }
    /** Explicit manual recovery retains the damaged metadata and all user progress. */
    synchronized void startIndexRecovery()throws IOException{
        if(!indexLocked)return;
        protect("index.json");indexLocked=false;
        warning=locked?"阅读记录异常，请恢复备份":"请重新授权原书目录";
    }
    JSONObject read(String name)throws Exception{
        File file=new File(root,name);
        if(!file.exists())return obj();
        JSONObject value=new JSONObject(new String(Files.readAllBytes(file.toPath()),UTF_8));
        require(value.optInt("schema")==1,"不兼容的书库格式");return value;
    }
    private void write(String name,JSONObject value)throws IOException{
        put(value,"schema",1);
        File tmp=new File(root,name+".new");
        try(FileOutputStream out=new FileOutputStream(tmp)){
            out.write(value.toString().getBytes(UTF_8));out.getFD().sync();
        }
        Files.move(tmp.toPath(),new File(root,name).toPath(),StandardCopyOption.REPLACE_EXISTING,StandardCopyOption.ATOMIC_MOVE);
    }
    synchronized void replace(List<Source> sources)throws IOException{
        require(!indexLocked,"索引异常，请先保护并恢复原数据");
        Catalog next=new Catalog(sources);
        JSONObject aligned=locked?data:realign(data,next,false);
        write("index.json",obj("sources",Catalog.serialize(sources)));
        index=next;foregroundVolume="";structure++;phoneGeneration=++generation;
        // The index carries old ownership, so an interrupted second write can
        // be replayed safely on startup without moving a bookmark twice.
        if(aligned!=data){
            data=aligned;
            write("shelf.json",data);
        }
    }

    /** Only move records whose exact volume and previous edition are known.
     * Volume numbers, display names and file sizes are not identity keys. */
    private static JSONObject realign(JSONObject input,Catalog catalog,boolean backup){
        if(catalog.reassigned.isEmpty()||!input.has("books"))return input;
        JSONObject next=copy(input),books=object(next,"books");
        Set<String> refresh=new HashSet<>();
        boolean changed=false;
        for(Map.Entry<String,List<Volume>> row:catalog.reassigned.entrySet()){
            String from=row.getKey();
            JSONObject old=books.optJSONObject(from);
            if(old==null)continue;
            JSONObject positions=object(old,"positions");
            Map<String,Volume> moved=new HashMap<>();
            boolean resume=old.has("last");
            for(Volume v:row.getValue()){
                String to=v.edition.book.id;
                Entry e=v.entry(1);
                boolean split=!to.equals(from);
                if(!backup&&split&&!books.has(to)){
                    JSONObject inherited=ensure(books,to);
                    for(String key:Arrays.asList("favorite","group","phone","ns","removed"))
                        if(old.has(key))put(inherited,key,old.opt(key));
                    changed=true;
                }
                // An edition can be selected before any page has been read.
                Book remaining=catalog.books.get(from);
                if(e.priorEdition.equals(old.optString("edition"))&&
                        (remaining==null||remaining.find(e.priorEdition)==null)){
                    old.remove("edition");
                    JSONObject dest=ensure(books,to);
                    if(!dest.has("edition"))put(dest,"edition",v.edition.id);
                    changed=true;
                }
                if(split&&v.id.equals(old.optString("cover"))){
                    JSONObject dest=ensure(books,to);
                    if(!dest.has("cover"))put(dest,"cover",v.id);
                    old.remove("cover");changed=true;
                }
                JSONObject saved=positions.optJSONObject(v.id);
                if(saved!=null&&v.id.equals(saved.optString("vol"))&&from.equals(saved.optString("book"))
                        &&e.priorEdition.equals(saved.optString("edition"))){
                    JSONObject dest=ensure(books,to),target=ensure(dest,"positions");
                    JSONObject existing=target.optJSONObject(v.id);
                    if(split)positions.remove(v.id);
                    if(existing==null||!split||saved.optLong("rev")>existing.optLong("rev")){
                        put(saved,"book",to);put(saved,"edition",v.edition.id);
                        put(target,v.id,saved);
                    }
                    if(!backup){
                        if(split)object(old,"labels").remove(v.id);
                        put(ensure(dest,"labels"),v.id,v.edition.book.title+" · "+v.edition.name+" · "+v.caption());
                    }
                    if(resume){refresh.add(from);refresh.add(to);}
                    changed=true;
                }
                moved.put(v.id,v);
            }
            JSONArray marks=array(old,"marks"),keep=new JSONArray();
            for(int i=0;i<marks.length();i++){
                JSONObject mark=marks.optJSONObject(i);
                Volume v=mark==null?null:moved.get(mark.optString("vol"));
                if(v==null||!v.entry(1).priorEdition.equals(mark.optString("edition"))){
                    keep.put(marks.opt(i));continue;
                }
                String to=v.edition.book.id;
                put(mark,"edition",v.edition.id);changed=true;
                if(to.equals(from)){keep.put(mark);continue;}
                JSONObject dest=ensure(books,to);
                JSONArray destMarks=array(dest,"marks");
                destMarks.put(mark);put(dest,"marks",destMarks);
            }
            if(old.optJSONArray("marks")!=null)put(old,"marks",keep);
        }
        for(String id:refresh){
            JSONObject record=object(books,id),positions=object(record,"positions"),latest=null;
            for(String vol:keys(positions)){
                JSONObject position=object(positions,vol);
                if(latest==null||position.optLong("rev")>latest.optLong("rev"))latest=position;
            }
            if(latest==null){record.remove("last");record.remove("edition");continue;}
            put(record,"last",latest);put(record,"edition",latest.optString("edition"));
            put(record,"rev",Math.max(record.optLong("rev"),latest.optLong("rev")));
        }
        return changed?next:input;
    }
    synchronized void update(Source source)throws IOException{
        List<Source> list=new ArrayList<>(index.sources);
        int i=0;while(i<list.size()&&!list.get(i).tree.equals(source.tree))i++;
        if(i<list.size())list.set(i,source);else list.add(source);
        replace(list);
    }
    synchronized void remove(String tree)throws IOException{
        List<Source> list=new ArrayList<>(index.sources);
        list.removeIf(s->s.tree.equals(tree));replace(list);
    }
    private void save(JSONObject next)throws IOException{save(next,null);}
    private void save(JSONObject next,String volume)throws IOException{
        require(!locked,"阅读数据受保护，请先恢复备份");
        write("shelf.json",next);data=next;
        if(volume==null||!volume.equals(foregroundVolume))structure++;
        if(volume!=null)foregroundVolume=volume;
        else foregroundVolume="";
        phoneGeneration=++generation;
    }
    // Reading preferences affect web sync, but do not invalidate native book cards.
    private void savePreferences(JSONObject next)throws IOException{
        require(!locked,"阅读数据受保护，请先恢复备份");
        write("shelf.json",next);data=next;generation++;
    }
    JSONObject record(String book){return object(object(data,"books"),book);}
    boolean enabled(String id){return index.books.containsKey(id)&&!record(id).optBoolean("removed");}
    Volume volume(String id){
        Volume v=anyVolume(id);
        require(!v.edition.book.novel,"请使用小说阅读器打开");
        return v;
    }
    Volume anyVolume(String id){
        Volume v=index.volumes.get(id);
        require(v!=null&&enabled(v.edition.book.id),"未找到原卷，请在手机重新定位");
        return v;
    }
    String title(Book book){return record(book.id).optString("name",book.title);}
    JSONObject last(String id){return object(record(id),"last");}
    long revision(String id){return record(id).optLong("rev");}
    JSONObject position(Volume volume){return object(object(record(volume.edition.book.id),"positions"),volume.id);}
    JSONObject prefs(String device,String id){
        JSONObject local=object(data,device);
        JSONObject p=copy(DEFAULTS);
        if(device.equals("phone"))put(p,"theme",2);
        merge(p,local);return merge(p,object(record(id),device));
    }
    synchronized void settings(String device,String book,JSONObject fields,boolean reset)throws IOException{
        require(device.equals("phone")||device.equals("ns"),"设备无效");
        require(book.isEmpty()||enabled(book),"书籍不存在");
        validate(fields,device.equals("phone"),!book.isEmpty());
        JSONObject next=copy(data);
        JSONObject scope=book.isEmpty()?next:ensure(ensure(next,"books"),book);
        if(reset)scope.remove(device);
        merge(ensure(scope,device),fields);savePreferences(next);
        if(device.equals("ns")&&book.isEmpty()&&prefs("ns","").optInt("resume")!=0)resumeEpoch++;
        if(device.equals("ns"))preferenceVersion++;
    }
    // Validate the entire book-scoped change before replacing any stored preference.
    synchronized JSONObject viewSettings(String book,JSONObject fields,JSONArray inherit,long version)throws IOException{
        require(version==preferenceVersion&&enabled(book),"手机已更新设置，请重新核对");
        validate(fields,false,true);
        JSONObject next=copy(data),scope=ensure(ensure(ensure(next,"books"),book),"ns");
        for(String k:keys(fields))require(ReaderSession.VIEW_KEYS.contains(k),"不支持的视图选项");
        for(int i=0;i<inherit.length();i++){
            String k=inherit.optString(i);
            require(ReaderSession.VIEW_KEYS.contains(k)&&!fields.has(k),"无效的继承项");
            scope.remove(k);
        }
        merge(scope,fields);savePreferences(next);preferenceVersion++;
        return obj("version",preferenceVersion,"custom",copy(scope),"prefs",prefs("ns",book));
    }
    synchronized void inherit(String device,String id,String key)throws IOException{
        require(enabled(id)&&DEFAULTS.has(key)&&!GLOBAL_ONLY.contains(key)&&
                ("ns".equals(device)?!PHONE_ONLY.contains(key):"phone".equals(device)&&!NS_ONLY.contains(key)),"无法恢复该项");
        JSONObject next=copy(data);
        object(object(object(next,"books"),id),device).remove(key);
        savePreferences(next);
        if(device.equals("ns"))preferenceVersion++;
    }
    /** Resolve inserted images for display without changing the saved revision or backup. */
    private JSONObject resolved(JSONObject point){
        if(point.length()==0)return point;
        Volume v=index.volumes.get(point.optString("vol"));
        if(v==null)return put(copy(point),"missing",true);
        if(v.pdf||v.edition.book.novel)return point;
        int page=v.ordinal(point.optString("image"),point.optInt("page"));
        if(page<1)return put(copy(point),"missing",true);
        JSONObject out=copy(point);put(out,"page",page);
        if(out.has("total"))put(out,"total",v.pages.size());
        return out;
    }
    private JSONObject item(Book b,boolean phone){
        JSONObject r=record(b.id),last=object(r,"last"),positions=object(r,"positions");
        boolean finished=false;
        // Consider every saved volume, including an offline or moved one. Falling
        // back to an older surviving volume here would silently change the book.
        Map<String,JSONObject> latest=new HashMap<>();
        for(String volume:keys(positions)){
            JSONObject p=object(positions,volume);
            String version=p.optString("edition");
            JSONObject previous=latest.get(version);
            if(previous==null||p.optLong("rev")>previous.optLong("rev"))latest.put(version,p);
        }
        JSONArray versions=new JSONArray();
        for(Edition ed:b.versions){
            JSONArray vols=new JSONArray();
            JSONObject recent=latest.get(ed.id);
            String resume=recent==null?"":recent.optString("vol");
            Volume active=ed.find(resume);
            boolean missing=recent!=null&&(active==null||!active.available()||
                    active.ordinal(recent.optString("image"),recent.optInt("page"))<1);
            for(Volume v:ed.volumes){
                JSONObject point=object(positions,v.id);
                if(v.id.equals(last.optString("vol"))&&last.optBoolean("end")&&v.index+1==ed.volumes.size())
                    finished=v.pdf||v.pages.size()<=last.optInt("total");
                String problem=!v.available()?v.source.issue:v.issue;
                JSONObject row=obj("id",v.id,"stamp",v.stamp,"label",v.label(),"caption",v.caption(),"name",v.name,
                        "number",v.number,"duplicate",v.duplicate,"gap",v.gap,"issue",problem,
                        "available",v.available(),"pdf",v.pdf,"strip",v.strip,"joined",v.joined,"pos",resolved(point),
                        "count",v.pdf||b.novel?point.optInt("total"):v.pages.size());
                if(phone){
                    put(row,"path",v.order);put(row,"bytes",v.bytes);put(row,"source",v.source.title);
                    put(row,"format",v.pdf?"PDF":b.novel?ed.name:"图片");
                }
                vols.put(row);
            }
            versions.put(obj("id",ed.id,"name",ed.name,"volumes",vols,"resume",resume,"missing",missing));
        }
        String chosen=r.optString("edition",last.optString("edition",b.versions.get(0).id));
        String cover=r.optString("cover");
        if(!index.volumes.containsKey(cover))cover=b.versions.get(0).volumes.get(0).id;
        JSONArray savedMarks=array(r,"marks"),currentMarks=new JSONArray();
        for(int m=0;m<savedMarks.length();m++)currentMarks.put(resolved(savedMarks.optJSONObject(m)));
        JSONObject out=obj("id",b.id,"title",r.optString("name",b.title),"novel",b.novel,
                "favorite",r.optBoolean("favorite"),"added",b.added,"last",resolved(last),"rev",r.optLong("rev"),
                "finished",finished,"editions",versions,"picked",chosen,"editionChosen",r.has("edition"),"cover",cover,
                "marks",currentMarks,"prefs",object(r,phone?"phone":"ns"));
        if(phone){
            put(out,"group",r.optString("group"));put(out,"related",object(r,"related"));
            put(out,"original",b.original);
        }
        return out;
    }
    JSONObject view(boolean phone){
        long snapshot=generation;
        ArrayList<Book> books=new ArrayList<>(index.books.values());
        books.sort((a,b)->natural(title(a),title(b)));
        JSONArray list=new JSONArray();
        for(Book b:books)if(enabled(b.id))list.put(item(b,phone));
        return obj("books",list,"prefs",prefs(phone?"phone":"ns",""),"custom",object(data,phone?"phone":"ns"),"generation",snapshot);
    }
    static String text(String s,int max){
        s=s.trim();require(s.length()<=max&&!s.contains("\0"),"文字过长或含无效字符");return s;
    }
    JSONObject novelStyle(String device){return copy(object(data,"novel-"+device));}
    synchronized void novelStyle(String device,JSONObject settings)throws IOException{
        JSONObject next=copy(data);put(next,"novel-"+device,settings);savePreferences(next);
    }
    synchronized void change(List<String> ids,String field,Object value)throws IOException{
        JSONObject next=copy(data),books=ensure(next,"books");
        for(String id:ids){
            require(index.books.containsKey(id),"作品不存在");
            Book b=index.books.get(id);
            JSONObject r=ensure(books,id);
            switch(field){
                case "favorite":case "removed":
                    require(value instanceof Boolean,"无效的选项");put(r,field,value);break;
                case "name":case "group":
                    String s=text((String)value,field.equals("name")?160:60);
                    if(s.isEmpty())r.remove(field);else put(r,field,s);break;
                case "cover":
                    require(volume((String)value).edition.book==b,"封面来源错误");put(r,field,value);break;
                case "edition":
                    require(b.find((String)value)!=null,"版本不存在");put(r,field,value);break;
                case "related":{
                    JSONObject pair=(JSONObject)value;String kind=pair.optString("type"),to=pair.optString("to");
                    require(kind.matches("前传|续作|外传"),"关系无效");
                    if(to.isEmpty())ensure(r,field).remove(kind);
                    else{require(!to.equals(id)&&enabled(to),"作品无效");put(ensure(r,field),kind,to);}
                    break;
                }
                case "history":case "reset":{
                    long n=next.optLong("counter")+1;put(next,"counter",n);put(r,"rev",n);
                    r.remove("last");r.remove("checkpoints");r.remove("lastStamp");
                    if(field.equals("reset"))r.remove("positions");
                    break;
                }
                case "note":case "unmark":{
                    JSONObject edit=(JSONObject)value;
                    JSONArray old=array(r,"marks"),out=new JSONArray();
                    for(int i=0;i<old.length();i++){
                        JSONObject m=old.optJSONObject(i);
                        if(m.optString("id").equals(edit.optString("id"))){
                            if(field.equals("unmark"))continue;
                            put(m,"note",text(edit.optString("note"),500));
                        }
                        out.put(m);
                    }
                    put(r,"marks",out);break;
                }
                default:throw new IllegalArgumentException("不支持的书库操作");
            }
        }
        save(next);
    }
    synchronized void change(String id,String field,Object value)throws IOException{
        change(Collections.singletonList(id),field,value);
    }
    static boolean samePlace(JSONObject a,JSONObject b){
        if(a.has("offset")||b.has("offset"))return a.optString("vol").equals(b.optString("vol"))&&
                a.optInt("page")==b.optInt("page")&&a.optInt("offset",-1)==b.optInt("offset",-1)&&
                a.optString("encoding").equals(b.optString("encoding"))&&a.optString("stamp").equals(b.optString("stamp"));
        boolean image=!a.optString("image").isEmpty()&&!b.optString("image").isEmpty();
        return a.optString("vol").equals(b.optString("vol"))&&(image?a.optString("image").equals(b.optString("image")):a.optInt("page")==b.optInt("page"))
                &&Math.abs(a.optDouble("y",0)-b.optDouble("y",0))<.0005;
    }
    synchronized boolean mark(JSONObject point)throws IOException{
        Volume v=volume(point.optString("vol"));String book=v.edition.book.id;
        require(v.stamp.equals(point.optString("stamp",v.stamp)),"卷册已更新，请返回书架刷新");
        int page=point.optInt("page");
        require(page>=1&&page<=point.optInt("total")&&(v.pdf||page<=v.pages.size()),"书签页码无效");
        JSONObject next=copy(data),r=ensure(ensure(next,"books"),book);
        JSONArray marks=array(r,"marks");
        for(int i=0;i<marks.length();i++)if(samePlace(marks.optJSONObject(i),point)){
            marks.remove(i);save(next);return false;
        }
        marks.put(obj("id",key(UUID.randomUUID().toString()),"edition",v.edition.id,"vol",v.id,
                "page",page,"y",point.optDouble("y",0),"image",v.pdf?"":v.entry(page).id,
                "time",System.currentTimeMillis(),"note",""));
        put(r,"marks",marks);save(next);return true;
    }
    synchronized boolean novelMark(Volume v,String encoding,int chapter,int offset,boolean add)throws IOException{
        String id=v.edition.book.id;
        require(enabled(id)&&anyVolume(v.id).stamp.equals(v.stamp)&&v.edition.book.novel,"书籍已变更");
        JSONObject next=copy(data),r=ensure(ensure(next,"books"),id);
        JSONArray list=array(r,"novelMarks");
        for(int i=0;i<list.length();i++){
            JSONObject m=list.optJSONObject(i);
            if(v.id.equals(m.optString("vol"))&&v.stamp.equals(m.optString("stamp"))&&
                    encoding.equals(m.optString("encoding"))&&chapter==m.optInt("chapter")&&offset==m.optInt("offset")){
                if(add)return true;
                list.remove(i);save(next);return false;
            }
        }
        if(!add)return false;
        require(list.length()<500,"本书已有 500 个书签，请先删除部分书签");
        list.put(obj("vol",v.id,"stamp",v.stamp,"encoding",encoding,"chapter",chapter,
            "offset",offset,"time",System.currentTimeMillis()));
        put(r,"novelMarks",list);save(next);return true;
    }
    private void validateNovelMarks(Book b,JSONArray marks){
        require(b.novel&&marks!=null&&marks.length()<=500,"小说书签格式无效");
        for(int i=0;i<marks.length();i++){
            JSONObject m=marks.optJSONObject(i);
            require(m!=null,"书签格式无效");
            subset(m,Arrays.asList("vol","stamp","encoding","chapter","offset","time"));
            Volume v=indexedVolume(m.optString("vol"));
            require(v.edition.book==b&&v.stamp.equals(m.optString("stamp"))&&m.optInt("chapter",-1)>=0&&
                m.optInt("chapter")<Novel.MAX_CHAPTERS&&m.optInt("offset",-1)>=0&&m.optInt("offset")<64000000&&
                m.optLong("time")>0&&(v.entry(1).ext.equals("epub")?"EPUB".equals(m.optString("encoding")):
                    Arrays.asList(Novel.ENCODINGS).contains(m.optString("encoding"))),"小说书签与当前文件不符");
        }
    }
    // Local to the phone. The rolling positions and the new current point share
    // one atomic shelf write. Never include this list in the console view or exports.
    static final int CHECKPOINT_LIMIT=10;
    private void rememberPosition(JSONObject row,JSONObject before,JSONObject after,boolean jump){
        Volume old=index.volumes.get(before.optString("vol"));
        Volume next=index.volumes.get(after.optString("vol"));
        String stamp=before.optString("stamp",row.optString("lastStamp",old==null?"":old.stamp));
        if(next!=null)put(row,"lastStamp",next.stamp);else row.remove("lastStamp");
        if(old==null||!old.stamp.equals(stamp)||before.optLong("rev")<=0||samePlace(before,after))return;
        JSONArray past=array(row,"checkpoints"),list=new JSONArray();
        long anchor=0;
        for(int i=0;i<past.length();i++){
            JSONObject item=past.optJSONObject(i);
            if(item!=null&&item.optBoolean("pin")){anchor=object(item,"point").optLong("time");break;}
        }
        // Keep two immediate undo steps. Routine scrolling cannot evict locations
        // saved before a jump, a session change, or a three-minute interval.
        int delta=Math.abs(before.optInt("page")-after.optInt("page"));
        boolean pin=jump||old!=next||!before.optString("writer").equals(after.optString("writer"))||
                before.optLong("time")-anchor>=180000||(old.edition.book.novel?
                delta>0||Math.abs(before.optInt("offset")-after.optInt("offset"))>3000:delta>2);
        list.put(obj("point",before,"stamp",stamp,"pin",pin));
        int recent=pin?0:1;
        for(int i=0;i<past.length()&&list.length()<CHECKPOINT_LIMIT;i++){
            JSONObject item=past.optJSONObject(i);if(item==null)continue;
            JSONObject p=object(item,"point");
            if(samePlace(p,before)||samePlace(p,after))continue;
            if(!item.optBoolean("pin")&&++recent>2)continue;
            list.put(item);
        }
        put(row,"checkpoints",list);
    }
    synchronized List<JSONObject> checkpoints(String id){
        List<JSONObject> result=new ArrayList<>();
        if(!enabled(id))return result;
        JSONArray saved=array(record(id),"checkpoints");
        for(int i=0;i<saved.length()&&result.size()<CHECKPOINT_LIMIT;i++){
            JSONObject item=saved.optJSONObject(i);if(item==null)continue;
            JSONObject p=object(item,"point");
            Volume v=index.volumes.get(p.optString("vol"));
            if(v==null||!v.available()||!v.issue.isEmpty()||!v.stamp.equals(item.optString("stamp"))||
                    !id.equals(v.edition.book.id)||!v.edition.id.equals(p.optString("edition"))||
                    !id.equals(p.optString("book"))||samePlace(p,last(id)))continue;
            result.add(copy(p));
        }
        return result;
    }
    private JSONObject checkpoint(String id,long base,long revision){
        require(revision(id)==base,"阅读位置已变化，请重新选择");
        for(JSONObject p:checkpoints(id))if(p.optLong("rev")==revision)return p;
        throw new IllegalArgumentException("旧位置已失效，请检查原文件");
    }
    void recoverPosition(String id,long base,long revision)throws Exception{
        JSONObject point;Volume v;
        synchronized(this){
            point=checkpoint(id,base,revision);
            validatePoint(id,point,false);
            v=anyVolume(point.optString("vol"));
        }
        // Opening a document can take time. Check the revision and source again
        // under the commit lock instead of blocking either reader during I/O.
        if(v.edition.book.novel)novels.verify(v,point);
        else if(v.pdf)try(Document doc=engine.open(v)){
            require(doc.count()==point.optInt("total"),"PDF 页数已变化，请核实版本");
        }else require(v.ordinal(point.optString("image"),-1)==point.optInt("page")&&
                v.pages.size()==point.optInt("total"),"原图或页序已变化，请检查原卷");
        synchronized(this){
            JSONObject target=checkpoint(id,base,revision);
            require(v==anyVolume(target.optString("vol"))&&samePlace(point,target),"原文件已变化，请重新选择");
            put(target,"stamp",v.stamp);put(target,"jump",true);
            // A fresh writer prevents delayed frames from the previous reader
            // overwriting the explicit recovery. The previous point is reversible.
            JSONObject result=commit(Catalog.key(UUID.randomUUID().toString()),"phone",1,base,target);
            require(result.optBoolean("saved"),"阅读位置已变化，请重新选择");
        }
    }
    JSONObject observed(String id){return obj("rev",revision(id),"last",last(id));}
    synchronized JSONObject commit(String session,String device,long step,long base,JSONObject point)throws IOException{
        Volume v=anyVolume(point.optString("vol"));
        boolean novel=v.edition.book.novel;
        require(novel==point.has("offset"),"阅读类型已变化");
        String id=v.edition.book.id;JSONObject current=last(id);
        require(v.available()&&v.stamp.equals(point.optString("stamp",v.stamp)),"卷册已更新，请返回书架刷新");
        require(!retired.contains(session)&&v.edition.id.equals(point.optString("edition"))&&
                id.equals(point.optString("book"))&&step>0&&point.optInt("page")>=1&&
                point.optInt("page")<=point.optInt("total"),"该阅读会话或位置已失效");
        boolean own=session.equals(current.optString("writer"));
        if(own&&step<=current.optLong("step")){
            require(step==current.optLong("step")&&samePlace(current,point),"操作已过期");
            return obj("saved",true,"rev",revision(id),"position",current);
        }
        // A second reader acknowledging a displayed position must not become
        // its author. Keep the original revision, timestamp and recovery receipt.
        if(current.optLong("rev",-1)==revision(id)&&v.edition.id.equals(current.optString("edition"))
                &&samePlace(current,point)&&current.optInt("total")==point.optInt("total"))
            return obj("saved",true,"unchanged",true,"rev",revision(id),"position",current);
        if(base!=revision(id)&&!own)
            return obj("conflict",true,"rev",revision(id),"last",current);
        JSONObject next=copy(data);
        long n=next.optLong("counter")+1;
        put(next,"counter",n);
        JSONObject r=ensure(ensure(next,"books"),id),position=obj(
                "book",id,"edition",v.edition.id,"vol",v.id,"page",point.optInt("page"),
                "image",v.pdf||novel?"":v.entry(point.optInt("page")).id,
                "y",clamp(point.optDouble("y",0),0,1),"total",point.optInt("total"),
                "end",point.optBoolean("end"),"time",System.currentTimeMillis(),
                "rev",n,"device",device,"writer",session,"step",step);
        if(novel)for(String field:Arrays.asList("offset","stamp","percent","encoding"))put(position,field,point.opt(field));
        rememberPosition(r,current,position,point.optBoolean("jump"));
        put(ensure(r,"positions"),v.id,position);put(r,"last",position);
        put(ensure(r,"labels"),v.id,title(v.edition.book)+" · "+v.edition.name+" · "+v.caption());
        put(r,"rev",n);put(r,"edition",v.edition.id);
        save(next,v.id);
        return obj("saved",true,"rev",n,"position",position);
    }
    synchronized long phoneStructure(){
        if(foregroundVolume.isEmpty()){
            long rev=0;
            for(String id:index.books.keySet()){
                JSONObject latest=last(id);
                if(enabled(id)&&latest.optLong("rev")>rev&&index.volumes.containsKey(latest.optString("vol"))){
                    rev=latest.optLong("rev");foregroundVolume=latest.optString("vol");
                }
            }
        }
        return structure;
    }
    synchronized JSONObject currentPoint(){return foregroundVolume.isEmpty()?obj():last(anyVolume(foregroundVolume).edition.book.id);}
    // Time has its own revision. A heartbeat must never reload covers or publish a page turn.
    synchronized void heartbeat(String session,String device,String book,boolean active,long idle,long now){
        if(locked||retired.contains(session))return;
        boolean was=time.tracking(session);
        boolean save=time.beat(session,device,book,now,active&&enabled(book),idle);
        boolean tracking=time.tracking(session);
        if(was!=tracking&&log.enabled)log.event(device,"time",tracking?"start":"pause",
                "client",log.alias(session),"overlap",tracking&&time.overlapping(now));
        if(save){
            try{persistTime(now);}
            catch(IOException err){log.failure("timeWriteError",err);warning="阅读时间暂未保存，请检查手机可用空间";}
        }
    }
    private void persistTime(long now)throws IOException{
        JSONObject next=copy(data);put(next,"readingTime",time.export());
        write("shelf.json",next);data=next;time.saved(now);
    }
    synchronized void editTime(String book,String device,java.time.LocalDate day,int seconds)throws IOException{
        require(!locked&&enabled(book),"书籍不可用");
        ReadingTime next=ReadingTime.parse(time.export());
        next.edit(book,device,day,seconds);
        JSONObject state=copy(data);put(state,"readingTime",next.export());
        write("shelf.json",state);data=state;time.applyEdit(next);
        log.phone("time",seconds<0?"undo":"edit","device",device);
    }
    synchronized void retire(String session){
        heartbeat(session,"ns","",false,0,System.currentTimeMillis());
        retired.add(session);if(retired.size()>256)retired.remove(retired.iterator().next());
    }
    /** Missing volumes are retained until explicit relinking. */
    List<JSONObject> missing(){
        List<JSONObject> list=new ArrayList<>();
        JSONObject books=object(data,"books");
        for(String id:keys(books)){
            JSONObject r=object(books,id);if(r.optBoolean("removed"))continue;
            JSONObject positions=object(r,"positions");
            for(String volume:keys(positions)){
                Volume original=index.volumes.get(volume);
                if(original==null&&Catalog.retiredVolume(volume))continue;
                JSONObject point=copy(object(positions,volume));
                if(original!=null){
                    if(original.pdf||original.ordinal(point.optString("image"),point.optInt("page"))>0)continue;
                    put(point,"missingImage",true);
                }
                put(point,"label",object(r,"labels").optString(volume,"缺失卷册 "+volume.substring(0,Math.min(6,volume.length()))));
                list.add(point);
            }
        }
        return list;
    }
    /** Explicitly re-anchor one missing image. Never silently select a neighbour. */
    synchronized void relocateImage(JSONObject from,int page)throws IOException{
        Volume v=volume(from.optString("vol"));
        String book=v.edition.book.id,oldImage=from.optString("image");
        require(v.available()&&!v.pdf&&book.equals(from.optString("book"))&&page>0&&page<=v.pages.size()
                &&v.ordinal(oldImage,0)<0,"原图已恢复或位置已变化，请重新扫描");
        JSONObject next=copy(data),r=object(object(next,"books"),book);
        JSONObject point=object(object(r,"positions"),v.id);
        require(oldImage.equals(point.optString("image"))&&point.optLong("rev")==from.optLong("rev"),"进度已变化，未覆盖");
        Entry entry=v.entry(page);
        require(entry.width>0&&entry.height>0&&entry.problem.isEmpty(),"目标图像无法读取");
        put(point,"page",page);put(point,"image",entry.id);put(point,"total",v.pages.size());put(point,"end",false);
        JSONArray marks=array(r,"marks");
        for(int i=0;i<marks.length();i++){
            JSONObject m=marks.optJSONObject(i);
            if(v.id.equals(m.optString("vol"))&&oldImage.equals(m.optString("image"))){
                put(m,"page",page);put(m,"image",entry.id);
            }
        }
        long seq=next.optLong("counter")+1;put(next,"counter",seq);put(r,"rev",seq);
        if(v.id.equals(object(r,"last").optString("vol"))){
            put(point,"writer","restore");put(point,"rev",seq);put(r,"last",point);
        }
        save(next);
    }
    synchronized void relink(JSONObject from,String target,int count)throws IOException{
        Volume v=volume(target);
        String oldId=from.optString("book"),vol=from.optString("vol"),id=v.edition.book.id;
        require(!index.volumes.containsKey(vol)&&count>=from.optInt("page"),"原卷已恢复或目标页数不足");
        JSONObject next=copy(data),books=ensure(next,"books"),old=object(books,oldId),now=ensure(books,id);
        JSONObject point=object(object(old,"positions"),vol);
        require(point.length()>0&&!object(now,"positions").has(target),"目标已有进度，未覆盖");
        put(point,"book",id);put(point,"edition",v.edition.id);put(point,"vol",target);
        put(point,"total",count);put(point,"image",v.pdf?"":v.entry(point.optInt("page")).id);
        ensure(old,"positions").remove(vol);put(ensure(now,"positions"),target,point);
        ensure(old,"labels").remove(vol);
        put(ensure(now,"labels"),target,title(v.edition.book)+" · "+v.edition.name+" · "+v.caption());
        if(object(old,"last").optString("vol").equals(vol)){
            old.remove("last");
            if(object(now,"last").optLong("rev")<point.optLong("rev")){
                put(now,"last",point);put(now,"edition",v.edition.id);
            }
        }
        JSONArray keep=new JSONArray(),move=new JSONArray(),marks=array(old,"marks");
        for(int i=0;i<marks.length();i++){
            JSONObject m=marks.optJSONObject(i);
            if(m.optString("vol").equals(vol)&&m.optInt("page")<=count){
                put(m,"vol",target);put(m,"edition",v.edition.id);
                put(m,"image",v.pdf?"":v.entry(m.optInt("page")).id);move.put(m);
            }else keep.put(m);
        }
        put(old,"marks",keep);
        JSONArray dest=array(now,"marks");
        for(int i=0;i<move.length();i++)dest.put(move.opt(i));
        put(now,"marks",dest);
        long seq=next.optLong("counter")+1;put(next,"counter",seq);put(now,"rev",seq);put(old,"rev",seq);
        save(next);
    }
    // Backup format deliberately omits all grants, document URIs and filenames.
    private static final List<String> PROGRESS=Arrays.asList("last","positions","marks","novelMarks","edition","rev");
    private static final List<String> CONFIG=Arrays.asList("name","group","favorite","related","cover","ns","phone");

    synchronized int[] removedSummary(){
        Set<String> timed=new HashSet<>();
        for(ReadingTime.Row row:time.entries(""))timed.add(row.book);
        int count=0,read=0;
        for(String id:index.books.keySet()){
            JSONObject r=record(id);
            if(!r.optBoolean("removed"))continue;
            count++;
            if(r.has("last")||object(r,"positions").length()>0||array(r,"marks").length()>0||
                    array(r,"novelMarks").length()>0||timed.contains(id))read++;
        }
        return new int[]{count,read};
    }
    private Volume indexedVolume(String id){
        Volume v=index.volumes.get(id);
        require(v!=null,"未找到原卷，请先重新授权原目录");
        return v;
    }
    synchronized JSONObject backup(boolean config){return backup(config,false);}
    synchronized JSONObject backup(boolean config,boolean includeRemoved){
        JSONObject books=obj(),all=object(data,"books");
        Set<String> hidden=new LinkedHashSet<>();
        for(String id:keys(all))if(object(all,id).optBoolean("removed"))hidden.add(id);
        JSONArray removed=new JSONArray();
        for(String id:keys(all)){
            JSONObject item=obj(),r=object(all,id);
            if(!index.books.containsKey(id)||!includeRemoved&&hidden.contains(id))continue;
            if(hidden.contains(id))removed.put(id);
            for(String key:config?CONFIG:PROGRESS)if(r.has(key)){
                if(key.equals("related")){
                    JSONObject links=copy(object(r,key));
                    for(String kind:keys(links)){
                        String target=links.optString(kind);
                        if(!index.books.containsKey(target)||!includeRemoved&&hidden.contains(target))links.remove(kind);
                    }
                    if(links.length()>0)put(item,key,links);
                }else put(item,key,r.opt(key));
            }
            if(item.length()>0)put(books,id,item);
        }
        JSONObject out=obj("format","NS2-Reader/1","kind",config?"config":"progress","books",books);
        if(removed.length()>0)put(out,"removedBooks",removed);
        if(config){
            if(object(data,"ns").optInt("zoomOrder",-1)==0)put(out,"zoomOrderVersion",1);
            for(String target:Arrays.asList("phone","ns","novel-phone","novel-ns")){
                if(!target.startsWith("novel-")||data.has(target))put(out,target,object(data,target));
            }
        }else{
            if(data.has("readingTime")||time.dirty){
                JSONArray rows=time.export();
                if(!includeRemoved&&!hidden.isEmpty()){
                    JSONArray kept=new JSONArray();
                    for(int i=0;i<rows.length();i++){
                        JSONObject row=rows.optJSONObject(i);
                        if(!hidden.contains(row.optString("book")))kept.put(row);
                    }
                    rows=kept;put(out,"partialTime",true);
                }
                put(out,"readingTime",rows);
            }
            for(String id:keys(books))if(object(books,id).has("novelMarks")){
                put(out,"novelMarkVersion",1);break;
            }
        }
        return copy(out);
    }
    // Old exports can contain a relation to a book omitted by the exporter.
    // Keep format and ownership validation strict. Skip only a missing target.
    synchronized int missingRelations(JSONObject input){
        int n=0;
        JSONObject books=object(input,"books");
        for(String id:keys(books)){
            JSONObject links=object(object(books,id),"related");
            for(String kind:keys(links))if(!index.books.containsKey(links.optString(kind)))n++;
        }
        return n;
    }
    private ReadingTime restoredTime(JSONObject input){
        if(!input.has("readingTime"))return null;
        ReadingTime imported=ReadingTime.parse(input.optJSONArray("readingTime"));
        if(!input.optBoolean("partialTime"))return imported;
        JSONArray merged=imported.export();
        Set<String> covered=new HashSet<>(keys(object(input,"books")));
        for(int i=0;i<merged.length();i++)covered.add(merged.optJSONObject(i).optString("book"));
        JSONArray local=time.export();
        for(int i=0;i<local.length();i++){
            JSONObject row=local.optJSONObject(i);
            if(!covered.contains(row.optString("book")))merged.put(row);
        }
        return ReadingTime.parse(merged);
    }
    private static void subset(JSONObject j,List<String> allowed){
        require(allowed.containsAll(keys(j)),"备份包含未知字段");
    }
    private void validatePoint(String book,JSONObject p,boolean mark){
        require(p!=null,"缺少位置");
        Volume v=indexedVolume(p.optString("vol"));
        require(v.available()&&v.edition.book.id.equals(book)&&v.edition.id.equals(p.optString("edition")),"来源失效或卷册不匹配");
        int page=p.optInt("page");double y=p.optDouble("y",-1);
        require(p.opt("page") instanceof Number&&p.optDouble("page")==page&&p.opt("y") instanceof Number&&
                page>=1&&page<=1000000&&y>=0&&y<=1&&p.opt("time") instanceof Number&&p.optLong("time")>0&&
                (v.edition.book.novel?p.optString("image").isEmpty()&&!mark&&p.optInt("offset",-1)>=0&&
                    p.optInt("offset")<=64000000&&p.optDouble("offset")==p.optInt("offset")&&
                    p.optInt("percent",-1)>=0&&p.optInt("percent")<=100&&p.optString("stamp").equals(v.stamp)&&
                    (v.entry(1).ext.equals("epub")?p.optString("encoding").equals("EPUB"):Arrays.asList(Novel.ENCODINGS).contains(p.optString("encoding"))):
                    v.pdf?p.optString("image").isEmpty()&&y==0:p.optString("image").matches("[0-9a-f]{32}")
                        &&v.ordinal(p.optString("image"),page)>0),"位置超出范围");
        if(mark){
            subset(p,Arrays.asList("id","edition","vol","page","y","image","time","note"));
            require(p.optString("id").matches("[0-9a-f]{32}")&&p.opt("note") instanceof String,"无效的书签");
            text(p.optString("note"),500);
        }else{
            List<String> fields=new ArrayList<>(Arrays.asList("book","edition","vol","page","image","y","total","end","time","rev","writer","step","device"));
            if(v.edition.book.novel)Collections.addAll(fields,"offset","stamp","percent","encoding");
            subset(p,fields);
            require(p.optString("book").equals(book)&&p.opt("total") instanceof Number&&p.optDouble("total")==p.optInt("total")
                    &&p.optInt("total")>=page&&p.optInt("total")<=1000000
                    &&p.optString("device").matches("ns|phone")&&p.optLong("rev")>0&&p.optLong("rev")<9000000000000000L
                    &&p.opt("end") instanceof Boolean&&p.optString("writer").matches("restore|[0-9a-f]{32}"),"无效的阅读进度");
        }
    }
    /** Run on the I/O worker between structural validation and user confirmation.
     * A PDF count is read once per affected volume. No pages are rendered. */
    void verifyFiles(JSONObject input)throws Exception{
        JSONObject books=object(input,"books");
        for(String id:keys(books)){
            JSONObject row=object(books,id),positions=object(row,"positions");
            Map<String,Integer> required=new HashMap<>();
            for(String vol:keys(positions))required.put(vol,object(positions,vol).optInt("page"));
            if(row.has("cover"))required.put(row.optString("cover"),1);
            JSONArray marks=array(row,"marks");
            for(int i=0;i<marks.length();i++){
                JSONObject m=marks.optJSONObject(i);String vol=m.optString("vol");
                required.put(vol,Math.max(required.getOrDefault(vol,1),m.optInt("page")));
            }
            JSONArray pins=array(row,"novelMarks");
            for(int i=0;i<pins.length();i++){
                JSONObject pin=pins.optJSONObject(i);require(pin!=null,"小说书签格式无效");
                required.putIfAbsent(pin.optString("vol"),1);
            }
            for(Map.Entry<String,Integer> target:required.entrySet()){
                Volume v=indexedVolume(target.getKey());
                if(v.edition.book.novel){
                    JSONObject point=positions.optJSONObject(v.id);
                    if(point!=null)novels.verify(v,point);
                    if(pins.length()>0)novels.verifyMarks(v,pins);
                }else if(v.pdf)try(Document document=engine.open(v)){
                    int pages=document.count();
                    require(target.getValue()<=pages,"原 PDF 页数已变化，请核实版本");
                    JSONObject saved=positions.optJSONObject(v.id);
                    if(saved!=null)require(saved.optInt("total")==pages,"备份与当前 PDF 页数不一致");
                }
            }
        }
    }
    synchronized int restore(JSONObject input,boolean config,boolean apply)throws IOException{
        require("NS2-Reader/1".equals(input.optString("format"))&&
                (config?"config":"progress").equals(input.optString("kind"))&&input.optJSONObject("books")!=null,"备份类型或格式不匹配");
        subset(input,config?Arrays.asList("format","kind","books","ns","phone","app","mapping","novel-phone","novel-ns","zoomOrderVersion","removedBooks"):Arrays.asList("format","kind","books","readingTime","novelMarkVersion","removedBooks","partialTime"));
        require(!input.has("partialTime")||Boolean.TRUE.equals(input.opt("partialTime"))&&input.has("readingTime"),"时间备份范围无效");
        input=realign(input,index,true);
        ReadingTime restored=config?null:restoredTime(input);
        JSONObject next=copy(data),all=ensure(next,"books"),books=object(input,"books");
        require(!input.has("removedBooks")||input.optJSONArray("removedBooks")!=null,"移出清单格式无效");
        JSONArray removed=array(input,"removedBooks");
        Set<String> seen=new HashSet<>();
        for(int i=0;i<removed.length();i++){
            String id=removed.optString(i);
            require(index.books.containsKey(id)&&seen.add(id),"移出清单有作品尚未关联或重复，请核对原目录");
            put(ensure(all,id),"removed",true);
        }
        if(config)for(String target:new String[]{"ns","phone"}){
            require(input.optJSONObject(target)!=null,"缺少配置");
            JSONObject settings=copy(object(input,target));
            validate(settings,target.equals("phone"),false);
            if(target.equals("ns"))migrateZoomOrder(settings,input);
            put(next,target,settings);
            if(input.has("novel-"+target)){
                require(input.optJSONObject("novel-"+target)!=null,"小说排版格式无效");
                put(next,"novel-"+target,Fiction.style(object(input,"novel-"+target)));
            }
        }
        long counter=next.optLong("counter");
        List<String> ids=keys(books);
        ids.sort(Comparator.comparingLong(id->object(object(books,id),"last").optLong("rev")));
        for(String id:ids){
            require(index.books.containsKey(id)&&books.optJSONObject(id)!=null,"有书籍未关联，请先重新授权原目录");
            Book b=index.books.get(id);
            JSONObject in=object(books,id),out=ensure(all,id);
            subset(in,config?CONFIG:PROGRESS);
            if(config){
                require(!in.has("related")||in.optJSONObject("related")!=null,"作品关系格式错误");
                for(String field:Arrays.asList("name","group","cover"))require(!in.has(field)||in.opt(field) instanceof String,"配置文本无效");
                text(in.optString("name"),160);text(in.optString("group"),60);
                require(!in.has("favorite")||in.opt("favorite") instanceof Boolean,"收藏格式错误");
                if(in.has("cover"))require(!b.novel&&indexedVolume(in.optString("cover")).edition.book==b,"封面卷册错误");
                if(in.has("related")){
                    in=copy(in);
                    JSONObject links=object(in,"related");
                    for(String key:keys(links)){
                        String target=links.optString(key);
                        require(key.matches("前传|续作|外传")&&links.opt(key) instanceof String&&
                                target.matches("[0-9a-f]{32}")&&!target.equals(id),"作品关联无效");
                        if(!index.books.containsKey(target))links.remove(key);
                    }
                }
                for(String key:new String[]{"phone","ns"})if(in.has(key)){
                    require(in.optJSONObject(key)!=null,"偏好格式无效");validate(object(in,key),key.equals("phone"),true);
                }
            }else{
                require(!in.has("edition")||b.find(in.optString("edition"))!=null,"版本已失效");
                require(!in.has("positions")||in.optJSONObject("positions")!=null,"卷进度类型无效");
                JSONObject positions=object(in,"positions");
                for(String vol:keys(positions)){
                    JSONObject p=positions.optJSONObject(vol);validatePoint(id,p,false);
                    require(vol.equals(p.optString("vol")),"卷标识不符");
                    counter=Math.max(counter,p.optLong("rev"));
                    require(counter<9000000000000000L,"修订号超限");
                }
                if(in.has("last")){
                    JSONObject p=in.optJSONObject("last");validatePoint(id,p,false);
                    // verifyFiles checks positions, but applying a restore promotes last into positions.
                    JSONObject position=object(positions,p.optString("vol"));
                    require(samePlace(position,p)&&position.optInt("total")==p.optInt("total"),"续读位置与卷进度不符");
                }
                if(in.has("novelMarks"))validateNovelMarks(b,in.optJSONArray("novelMarks"));
                require(!in.has("marks")||in.optJSONArray("marks")!=null,"书签类型无效");
                JSONArray marks=array(in,"marks");for(int i=0;i<marks.length();i++)validatePoint(id,marks.optJSONObject(i),true);
            }
            JSONObject prior=object(out,"last");
            for(String key:config?CONFIG:PROGRESS){
                if(key.equals("novelMarks")&&!in.has(key)&&!input.has("novelMarkVersion"))continue;
                out.remove(key);
            }
            merge(out,copy(in));
            if(!config){
                rememberPosition(out,prior,object(out,"last"),true);
                put(out,"rev",++counter);
                if(out.has("last")){
                    JSONObject point=object(out,"last");
                    put(point,"rev",counter);put(point,"writer","restore");
                    put(ensure(out,"positions"),point.optString("vol"),point);
                }
            }
        }
        put(next,"counter",counter);
        if(apply){
            if(restored!=null)put(next,"readingTime",restored.export());
            if(locked){
                protect("shelf.json");
                write("shelf.json",next);data=next;locked=false;foregroundVolume="";structure++;phoneGeneration=++generation;
                warning=indexLocked?"请重新关联来源":"";
            }else save(next);
            if(restored!=null)time.replace(restored);
            if(config){preferenceVersion++;resumeEpoch++;}
        }
        return ids.size();
    }
}
