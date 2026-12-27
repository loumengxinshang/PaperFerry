package lab.ns2;

import java.io.*;
import java.util.*;
import org.json.*;
import static lab.ns2.Catalog.*;
import static lab.ns2.Records.obj;
import static lab.ns2.Reading.*;

/**
 * A page or a native reader owns one session. A plan grants a bounded display
 * ticket. Merely requesting a plan, thumbnail or command changes no progress.
 */
final class ReaderSession {
    final Library library;
    final String id=key(UUID.randomUUID().toString()),device;
    private final LinkedHashMap<Long,JSONObject> planned=new LinkedHashMap<>();
    private long shown,operation,base,stored;
    static final List<String> VIEW_KEYS=Arrays.asList("layout","rotation","fit","paper");
    // One replaceable, read-only ticket. It is never accepted by display().
    private JSONObject draft;
    private void checkView(JSONObject input,Volume v){
        require(device.equals("ns")&&!closed&&v.available()&&frame.optString("vol").equals(v.id)
                &&v.stamp.equals(input.optString("stamp"))&&frame.optString("stamp").equals(v.stamp)
                &&frame.optLong("seq")==input.optLong("origin",-1)
                &&library.preferenceVersion==input.optLong("version",-1),"卷册或设置已变化，请重新核对");
    }
    synchronized JSONObject applyView(JSONObject input)throws IOException{
        synchronized(library){
            Volume v=library.volume(input.optString("vol"));
            checkView(input,v);
            long seq=input.optLong("seq");
            boolean promote=seq!=frame.optLong("seq");
            if(promote)require(draft!=null&&draft.optLong("seq")==seq&&operation==seq
                    &&v.id.equals(draft.optString("vol")),"试看的位置已过期");
            JSONObject result=library.viewSettings(v.edition.book.id,object(input,"fields"),
                    array(input,"inherit"),input.optLong("version"));
            if(promote)register(seq,draft);
            draft=null;
            return result;
        }
    }
    private void register(long op,JSONObject ticket){
        if(planned.size()>=5){
            for(Long key:new ArrayList<>(planned.keySet())){
                if(key!=frame.optLong("seq")){planned.remove(key);break;}
            }
        }
        planned.put(op,ticket);
    }
    // At most one volume's dimension index. No raster, file or document handle.
    private String sizeStamp="",sizeVolume="";
    private double[] ratios=new double[0];
    private synchronized void fillSizes(JSONObject result,Volume v,long seq)throws Exception{
        if(closed||seq!=operation)return;
        JSONArray a=result.getJSONArray("ratios");
        if(!sizeStamp.equals(v.stamp)||!sizeVolume.equals(v.id)||a.length()!=ratios.length){
            sizeStamp=v.stamp;sizeVolume=v.id;ratios=new double[a.length()];
        }
        for(int n=0;n<ratios.length;n++){
            if(a.getDouble(n)>0)ratios[n]=a.getDouble(n);
            else if(ratios[n]>0)a.put(n,ratios[n]);
        }
    }
    private final Object sizeLock=new Object();
    JSONObject dimensions(JSONObject req)throws Exception{
        // Coalesce overlapping metadata reads without blocking progress writes.
        synchronized(sizeLock){return readDimensions(req);}
    }
    private JSONObject readDimensions(JSONObject req)throws Exception{
        Volume v=library.volume(req.optString("vol"));
        long seq=req.optLong("seq");
        int page=req.optInt("page"),count=req.optInt("total");
        require(v.available()&&v.pdf&&v.stamp.equals(req.optString("stamp"))&&
                page>=1&&page<=count&&count<=10000,"卷册已变化，请重新打开");
        synchronized(this){
            JSONObject plan=draft!=null&&draft.optLong("seq")==seq?draft:planned.get(seq);
            require(!closed&&plan!=null&&plan.optBoolean("strip")&&v.id.equals(plan.optString("vol"))
                    &&plan.optInt("total")==count&&seq>=frame.optLong("seq"),"阅读位置已变化");
        }
        int lo=Math.max(1,page-4),hi=Math.min(count,page+4);
        JSONArray data=new JSONArray();
        synchronized(this){
            if(!closed&&sizeStamp.equals(v.stamp)&&sizeVolume.equals(v.id)&&ratios.length==count){
                for(int n=lo;n<=hi&&ratios[n-1]>0;n++)data.put(ratios[n-1]);
                if(data.length()==hi-lo+1)return obj("start",lo,"sizes",data);
                data=new JSONArray();
            }
        }
        try(Document doc=library.engine.open(v)){
            require(doc.count()==count,"页数已变化，请刷新");
            for(int p=lo;p<=hi;p++){
                double known;
                synchronized(this){
                    known=v.id.equals(sizeVolume)&&sizeStamp.equals(v.stamp)&&ratios.length==count?ratios[p-1]:0;
                }
                if(known<=0){
                    int[] size=doc.size(p);
                    require(size[0]>0&&size[1]>0,"无法读取页面尺寸");
                    known=(double)size[1]/size[0];
                }
                data.put(known);
            }
        }
        require(library.volume(v.id).stamp.equals(v.stamp),"卷册已变化");
        synchronized(this){
            if(!closed&&sizeStamp.equals(v.stamp)&&sizeVolume.equals(v.id)&&ratios.length==count)
                for(int p=lo;p<=hi;p++)ratios[p-1]=data.getDouble(p-lo);
        }
        return obj("start",lo,"sizes",data);
    }
    private JSONObject receipt;
    volatile JSONObject frame=obj();
    volatile boolean closed;
    ReaderSession(Library library,String device){this.library=library;this.device=device;}
    void close(){closed=true;library.retire(id);synchronized(this){planned.clear();draft=null;ratios=new double[0];frame=obj();}}
    synchronized void home(long op){
        require(op>operation,"页面已切换");operation=op;planned.clear();draft=null;ratios=new double[0];frame=obj();base=0;
    }
    JSONObject plan(JSONObject req)throws Exception{
        long op=req.optLong("seq");
        synchronized(this){
            require(!closed&&op>operation&&op<9000000000000000L,"过期的阅读请求");operation=op;
        }
        Volume v=library.volume(req.optString("vol"));
        require(v.stamp.equals(req.optString("stamp",v.stamp)),"卷册已更新，请返回书架刷新");
        String book=v.edition.book.id;
        long expected=req.optLong("base",library.revision(book));
        int target=req.optInt("page"),step=req.optInt("step");
        if(!req.optString("image").isEmpty()){
            target=v.ordinal(req.optString("image"),target);
            require(target>0,"原图片不可用，请重新定位");
        }
        JSONObject pref=library.prefs(device,book);
        boolean preview=req.has("viewDraft");
        if(preview){
            JSONObject changes=req.optJSONObject("viewDraft");
            checkView(req,v);
            require(changes!=null&&step==0&&target==frame.optInt("page"),"试读页面已变化");
            validate(changes,false,true);
            for(String k:keys(changes))require(VIEW_KEYS.contains(k),"不支持的视图选项");
            merge(pref,changes);
        }
        boolean wide=req.optBoolean("wide",true);
        if(device.equals("phone")&&req.has("physicalWide"))
            wide=req.optBoolean("physicalWide")!=(pref.optInt("rotation")!=0);
        JSONObject result=Reading.plan(library.engine,v,library.position(v),target,req.optDouble("y",0),
                step,pref,wide);
        if(result.has("boundary"))return result;
        if(v.pdf&&result.optBoolean("strip"))fillSizes(result,v,op);
        if(result.optBoolean("strip")&&!v.pdf&&device.equals("ns")){
            JSONArray images=new JSONArray();
            for(Entry image:v.pages)images.put(image.id);
            put(result,"images",images);
        }
        put(result,"base",expected);put(result,"seq",op);put(result,"prefs",pref);put(result,"stamp",v.stamp);
        synchronized(this){
            require(!closed&&op==operation,"过期的阅读请求");
            // Only verification fields survive until the display acknowledgement.
            JSONObject ticket=obj();
            for(String key:keys(result))if(!key.equals("ratios")&&!key.equals("images")&&!key.equals("prefs"))
                put(ticket,key,result.opt(key));
            if(preview)draft=ticket;else{draft=null;register(op,ticket);}
        }
        return result;
    }
    /**
     * Re-attach a surviving document to a fresh HTTP session. This validates
     * metadata only. It cannot decode, replace the user's view, or commit. The
     * client must separately submit any position that never reached the phone.
     */
    JSONObject recover(JSONObject input)throws Exception{
        final String book=input.optString("book"),edition=input.optString("edition");
        final Volume v=library.volume(input.optString("vol"));
        final long seq=input.optLong("seq"),order=input.optLong("order"),expected=input.optLong("base",-1);
        final int page=input.optInt("page");
        final double y=input.optDouble("y",0);
        require(device.equals("ns")&&seq>0&&seq<9000000000000000L&&order>=0&&order<9000000000000000L
                &&expected>=0&&expected<9000000000000000L,"恢复序号无效");
        synchronized(this){
            require(!closed&&operation==0&&!frame.has("vol"),"请重新建立阅读会话");
            operation=seq;
        }
        require(v.available()&&v.edition.id.equals(edition)&&v.edition.book.id.equals(book)
                &&v.stamp.equals(input.optString("stamp")),"原卷或版本已更新，请核对后重新打开");
        require(page>0&&page<=input.optInt("total")&&y>=0&&y<=1,"原页超出范围");
        JSONObject prefs=library.prefs("ns",book);
        boolean strip=Reading.strip(v,prefs);
        require(strip==input.optBoolean("strip")&&(strip||y==0),"漫画类型已变化，请核对后重新打开");
        try(Document doc=library.engine.open(v)){
            require(doc.count()==input.optInt("total"),"原卷页数已变化，请核对后重新打开");
            int[] size=doc.size(page);
            require(size[0]>0&&size[1]>0,"无法读取原页");
        }
        String image=v.pdf?"":v.entry(page).id;
        require(image.equals(input.optString("image")),"原图片已变化，请核对后重新打开");
        int first=input.optInt("first",page),count=input.optInt("pair") == 2?2:1;
        require(strip||first>0&&first<=page&&page<first+count&&first+count-1<=input.optInt("total"),"原页组合无效");
        JSONArray pages=new JSONArray().put(obj("page",strip?page:first));
        if(count==2&&!strip)pages.put(obj("page",first+1));
        boolean end=strip?input.optBoolean("end"):first+count-1==input.optInt("total");
        JSONObject plan=obj("book",book,"edition",edition,"vol",v.id,"page",page,"total",input.optInt("total"),
                "stamp",v.stamp,"strip",strip,"continuous",Reading.continuous(v,prefs),"pages",pages,"image",image,"y",y,"end",end,"seq",seq);
        synchronized(this){
            require(!closed&&operation==seq,"恢复请求已过期");
            synchronized(library){
                require(library.volume(v.id).stamp.equals(v.stamp),"恢复期间卷册已更新");
                JSONObject last=library.last(book);
                long rev=library.revision(book);
                // A successful commit may have lost just its HTTP response.
                boolean received=last.optString("writer").equals(input.optString("previous"))
                        &&last.optLong("step")==order&&last.optLong("rev")==rev&&Library.samePlace(last,plan);
                base=received?rev:expected;
                planned.put(seq,put(plan,"base",base));
                frame=put(put(copy(plan),"pair",pages.length()>1),"screen",seq);
                frame.remove("pages");
                JSONObject out=obj("frame",frame,"rev",base,"received",received);
                if(rev!=base)merge(out,put(library.observed(book),"conflict",true));
                return out;
            }
        }
    }
    synchronized JSONObject display(JSONObject input)throws IOException{
        long ticket=input.optLong("seq"),order=input.optLong("order");
        require(!closed&&order>=shown&&order>0&&order<9000000000000000L,"过期的位置");
        if(order==shown&&receipt!=null){
            require(ticket==frame.optLong("seq")&&frame.optInt("page")==input.optInt("page",frame.optInt("page"))
                    &&Math.abs(frame.optDouble("y",0)-input.optDouble("y",0))<.000001,"重复操作的位置不一致");
            return receipt;
        }
        JSONObject plan=planned.get(ticket);
        require(plan!=null&&ticket>=frame.optLong("seq"),"过期的显示回调");
        Volume v=library.volume(plan.optString("vol"));
        require(v.available()&&v.stamp.equals(plan.optString("stamp")),"卷册已更新，请返回书架刷新");
        int page=plan.optInt("page"),total=plan.optInt("total");
        double offset=0;
        boolean end=plan.optBoolean("end");
        if(plan.optBoolean("strip")){
            page=input.optInt("page",page);
            offset=input.optDouble("y",plan.optDouble("y",0));
            require(page>0&&page<=total&&(v.pdf?offset==0:page<=v.pages.size())&&offset>=0&&offset<=1,"无效的图片位置");
            end=input.optBoolean("end");
        }else require(page==input.optInt("page",page),"位置不属于已打开的页面");
        boolean same=frame.optString("book").equals(v.edition.book.id);
        if(!same)base=plan.optLong("base");
        if(input.has("accept")){
            long rev=input.optLong("accept",-1);
            require(rev>=base&&rev<=library.revision(v.edition.book.id),"进度版本无效");base=rev;
        }
        JSONObject point=obj("seq",ticket,"book",v.edition.book.id,"edition",v.edition.id,"vol",v.id,
                "page",page,"y",offset,"total",total,"end",end,"strip",plan.optBoolean("strip"),"stamp",v.stamp,
                "continuous",plan.optBoolean("continuous"),"image",v.pdf?"":v.entry(page).id,"pair",array(plan,"pages").length()>1);
        JSONObject result;
        if(input.optBoolean("follow")){
            // The phone and the console may frame the same page differently.
            // Following an observed revision is read-only even if a strip was clamped.
            put(point,"screen",ticket);
            synchronized(library){
                String book=v.edition.book.id;
                JSONObject last=library.last(book);
                if(base!=library.revision(book)||!v.id.equals(last.optString("vol")))
                    result=put(library.observed(book),"conflict",true);
                else result=obj("saved",true,"unchanged",true,"rev",base,"position",last);
            }
        }else if(input.optBoolean("refresh")&&(same&&frame.optString("vol").equals(v.id)||device.equals("phone")&&!frame.has("vol"))){
            put(point,"screen",frame.optLong("screen",frame.optLong("seq",ticket)));
            result=obj("refresh",true,"rev",base);
        }else{
            put(point,"screen",ticket);
            result=library.commit(id,device,order,base,point);
            if(result.optBoolean("saved")){stored=order;base=result.optLong("rev");}
        }
        if(library.log.enabled)library.log.event(device,"sync","display","client",library.log.alias(id),
            "op",ticket,"follow",input.optBoolean("follow"),"duplicate",result.optBoolean("unchanged"),
            "conflict",result.optBoolean("conflict"),"saved",result.optBoolean("saved"));
        shown=order;frame=point;
        receipt=put(result,"frame",point);
        return receipt;
    }
    synchronized JSONObject conflict(){
        String book=frame.optString("book");
        if(book.isEmpty()||closed||library.revision(book)==base)return null;
        JSONObject last=library.last(book);
        if(last.optString("writer").equals(id))return null;
        if(Library.samePlace(last,frame)&&frame.optString("edition").equals(last.optString("edition"))){
            library.log.event(device,"sync","samePlace");
            base=last.optLong("rev",base);return null;
        }
        return library.observed(book);
    }
    synchronized boolean mark()throws IOException{
        require(!closed&&frame.has("vol"),"尚无可见页面");
        return library.mark(frame);
    }
    synchronized long revision(){return base;}
}
