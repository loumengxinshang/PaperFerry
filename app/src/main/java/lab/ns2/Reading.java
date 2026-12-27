package lab.ns2;

import java.io.*;
import java.util.*;
import org.json.*;
import static lab.ns2.Records.obj;
import static lab.ns2.Catalog.*;

/** Format-independent reading rules used by the phone, HTTP and desktop tests. */
final class Reading {
    static JSONObject put(JSONObject target,String key,Object value){
        try{return target.put(key,value);}catch(JSONException e){throw new IllegalArgumentException(key,e);}
    }
    static List<String> keys(JSONObject data){
        List<String> k=new ArrayList<>();for(Iterator<String> it=data.keys();it.hasNext();)k.add(it.next());return k;
    }
    static JSONObject copy(JSONObject data){
        try{return new JSONObject(data.toString());}catch(JSONException e){throw new IllegalArgumentException("数据格式无效",e);}
    }
    static JSONObject object(JSONObject parent,String name){
        JSONObject j=parent.optJSONObject(name);return j==null?obj():j;
    }
    static JSONArray array(JSONObject parent,String name){
        JSONArray a=parent.optJSONArray(name);return a==null?new JSONArray():a;
    }
    static JSONObject ensure(JSONObject parent,String key){
        if(parent.optJSONObject(key)==null)put(parent,key,obj());return object(parent,key);
    }
    static JSONObject merge(JSONObject base,JSONObject fields){
        for(String key:keys(fields))put(base,key,fields.opt(key));return base;
    }
    static int limit(int n,int min,int max){return Math.max(min,Math.min(max,n));}
    static double clamp(double n,double min,double max){return Double.isNaN(n)?min:Math.max(min,Math.min(max,n));}
    static final Map<String,String[]> CHOICES=new LinkedHashMap<>();
    static final Map<String,int[]> RANGES=new LinkedHashMap<>();
    static final Map<String,String> TITLES=new LinkedHashMap<>();
    static final JSONObject DEFAULTS=obj();
    static void choice(String key,String name,String labels){
        TITLES.put(key,name);CHOICES.put(key,labels.split(" "));put(DEFAULTS,key,0);
    }
    static void range(String key,String name,int value,int min,int max,int step){
        TITLES.put(key,name);RANGES.put(key,new int[]{min,max,step});put(DEFAULTS,key,value);
    }
    static {
        choice("layout","页面排列","自动 单页 双页 横屏单页适宽 上下连读");
        choice("seam","上下页间距","无间距 窄缝·4像素 宽缝·8像素");
        put(DEFAULTS,"seam",1);
        choice("pointer","网页光标（旧版）","开启 关闭");
        choice("fullscreen","全屏","关闭 开启");
        put(DEFAULTS,"fullscreen",1);
        choice("panSpeed","摇杆平移速度","慢速 标准 快速");
        choice("inertia","滑动惯性","关闭 轻微 标准 较强");put(DEFAULTS,"inertia",1);
        choice("scrollSpeed","滚动速度","慢速 标准 快速");
        put(DEFAULTS,"panSpeed",1);put(DEFAULTS,"scrollSpeed",1);
        choice("resume","重新进入时继续阅读","开启 关闭");
        choice("windowNotice","窗口时间提醒","关闭 提前1分钟 提前2分钟 提前3分钟");
        put(DEFAULTS,"windowNotice",2);
        choice("shoulders","翻页肩键","沿用原键位 ZL/ZR L/R");
        put(DEFAULTS,"shoulders",1);
        choice("zoomOrder","缩放肩键顺序","左放大·右缩小 左缩小·右放大");
        put(DEFAULTS,"zoomOrder",1); // Keep the saved indices. L decreases, R increases.
        choice("zoomHold","漫画长按缩放键","连续缩放 临时放大");
        range("stripZoom","上下连读默认缩放",100,50,400,10);
        choice("rotation","旋转","正常 顺时针90° 逆时针90°");
        choice("minimap","位置小地图","开启 关闭");
        choice("inset","底部额外避让","自动 24像素 40像素 56像素 72像素 96像素");
        choice("direction","哪边是下一页","右方向键 左方向键");
        choice("order","并排时先看哪边","右页在前 左页在前");
        choice("gap","双页间距","无间距 2像素 4像素");
        choice("offset","从哪页开始拼","第2页 第3页");
        choice("fit","页面大小","智能 完整显示 适应高度 适应宽度");
        choice("paper","阅读背景","纯黑 深灰 中灰 浅灰 白色 暖色");
        choice("folio","页码","常驻 短暂 隐藏");
        choice("crop","裁掉白边","保留 自动 手动");
        for(String key:new String[]{"left","top","right","bottom"})
            range(key,new String[]{"左侧 %","上方 %","右侧 %","下方 %"}[Arrays.asList("left","top","right","bottom").indexOf(key)],0,0,25,1);
        choice("mode","漫画类型","自动 普通漫画 条漫");
        choice("spread","原书已经拼好了吗","自动识别 已经拼好 独立单页");
        choice("quality","画质","均衡 流畅 高清 自定义");
        range("pixels","自定义长边上限",2400,720,4096,120);
        range("jpeg","自定义压缩质量",90,60,98,2);
        // Keep all five v1.4.0 indices. Only an unset value takes the new default.
        choice("hold","长按放大倍率","2倍 1.5倍 2.5倍 3倍 关闭");
        put(DEFAULTS,"hold",1);
        choice("repeat","按住连翻","加速 匀速 关闭");
        range("delay","按住多久开始连翻",500,300,2000,50);
        range("interval","每隔多久翻一页",400,150,1500,50);
        choice("toolbar","工具栏收起","5秒 3秒 8秒 手动");
        choice("touch","触摸翻页","点击与滑动 仅滑动 仅点击 关闭");
        choice("theme","外观","深色 浅色 跟随系统");
        choice("color","封面取色","开启 关闭");
        choice("motion","界面动效","开启 关闭");
        choice("haptic","轻触反馈","开启 关闭");
        choice("volume","音量键翻页","开启 关闭");
        choice("awake","阅读时常亮","开启 关闭");
        range("brightness","独立亮度 % · 0 跟随系统",0,0,100,5);
        choice("immersive","沉浸阅读","开启 关闭");
        choice("diagnostic","阅读性能诊断","关闭 开启");
    }
    static final List<String> PHONE_ONLY=Arrays.asList("haptic","volume","awake","brightness","immersive");
    static final List<String> NS_ONLY=Arrays.asList("zoomOrder","zoomHold","stripZoom","windowNotice","inset","seam","pointer","fullscreen","resume","shoulders","panSpeed","scrollSpeed","inertia");
    static final List<String> GLOBAL_ONLY=Arrays.asList("zoomOrder","zoomHold","windowNotice","theme","haptic","motion","color","diagnostic","inset","pointer","fullscreen","resume","shoulders","panSpeed","scrollSpeed","inertia");
    static JSONObject schema(boolean phone){
        JSONArray rows=new JSONArray();
        for(String k:TITLES.keySet()){
            if(k.equals("pointer")||!phone&&PHONE_ONLY.contains(k)||phone&&NS_ONLY.contains(k))continue;
            JSONObject row=obj("key",k,"name",TITLES.get(k),"global",GLOBAL_ONLY.contains(k));
            if(CHOICES.containsKey(k)){
                String[] options=CHOICES.get(k);
                if(k.equals("paper")&&phone)options=Arrays.copyOf(options,2);
                if(k.equals("layout")&&phone)options=Arrays.copyOf(options,4);
                if(k.equals("theme")&&!phone)options=Arrays.copyOf(options,2);
                put(row,"options",new JSONArray(Arrays.asList(options)));
            }else{
                int[] r=RANGES.get(k);
                put(row,"min",r[0]);put(row,"max",r[1]);put(row,"step",r[2]);
            }
            rows.put(row);
        }
        return obj("settings",rows);
    }
    static void validate(JSONObject fields,boolean phone,boolean book){
        for(String k:keys(fields)){
            require(DEFAULTS.has(k)&&fields.opt(k) instanceof Number&&
                    fields.optDouble(k)==fields.optInt(k)&&(!book||!GLOBAL_ONLY.contains(k))&&
                    (phone?!NS_ONLY.contains(k):!PHONE_ONLY.contains(k)),"不支持的设置");
            int n=fields.optInt(k);
            int[] range=RANGES.get(k);
            if(range!=null)require(n>=range[0]&&n<=range[1],"超出设置范围");
            else require(n>=0&&n<CHOICES.get(k).length&&(!phone||!k.equals("layout")||n<4)&&(!phone||!k.equals("paper")||n<2)&&(phone||!k.equals("theme")||n<2),"无效的设置选项");
        }
    }
    static void require(boolean valid,String error){if(!valid)throw new IllegalArgumentException(error);}
    static int toolbar(JSONObject prefs){return new int[]{5000,3000,8000,0}[prefs.optInt("toolbar")];}
    static int fit(JSONObject prefs){return prefs.optInt("layout")==3?3:prefs.optInt("fit");}
    static boolean continuous(Volume v,JSONObject prefs){
        return prefs.optInt("layout")==4&&(v.pdf||!(prefs.optInt("mode")==2||v.strip&&prefs.optInt("mode")==0));
    }
    static boolean strip(Volume vol,JSONObject prefs){
        return prefs.optInt("layout")==4||!vol.pdf&&(prefs.optInt("mode")==2||vol.strip&&prefs.optInt("mode")==0);
    }
    static boolean dual(Volume vol,JSONObject prefs,boolean landscape){
        if(strip(vol,prefs)||vol.joined||prefs.optInt("spread")==1)return false;
        return prefs.optInt("layout")==2||landscape&&prefs.optInt("layout")==0;
    }

    interface Document extends Closeable {
        int count();
        /** width,height in native units. Reading metadata never renders a neighbour. */
        int[] size(int page)throws Exception;
    }
    interface Engine {
        default InputStream text(Volume v)throws IOException{throw new FileNotFoundException();}
        default byte[] illustration(byte[] data)throws IOException{return data;}
        default File privateCache(File root){return root;}
        Document open(Volume volume)throws Exception;
        byte[] jpeg(Volume volume,Render spec)throws Exception;
    }
    static final class Render {
        final int page,quality,edge,compression;
        final double left,from,right,to;
        final boolean detail;
        Render(int page,int edge,int quality,int customLimit,int jpeg,double from,double to){
            this(page,edge,quality,customLimit,jpeg,0,from,1,to,false);
        }
        private Render(int page,int edge,int quality,int customLimit,int jpeg,
                       double left,double from,double right,double to,boolean detail){
            require(page>=1&&page<=1000000&&edge>0&&quality>=0&&quality<=3
                    &&left>=0&&right<=1&&left<right&&from>=0&&from<to&&to<=1,"渲染位置无效");
            this.left=left;this.right=right;this.detail=detail;
            this.page=page;this.quality=quality;this.from=from;this.to=to;
            int cap=new int[]{2560,1440,3584,limit(customLimit,720,4096)}[quality];
            double factor=new double[]{1.18,.85,1.65,1}[quality];
            this.edge=limit((int)Math.round(edge*factor),96,cap);
            compression=new int[]{90,80,95,limit(jpeg,60,98)}[quality];
        }
        Render(int page,int edge,JSONObject prefs,double from,double to){
            this(page,edge,prefs.optInt("quality"),prefs.optInt("pixels",2400),prefs.optInt("jpeg",90),from,to);
        }
        Render(int page,int edge,JSONObject prefs,double left,double from,double right,double to){
            this(page,edge,prefs.optInt("quality"),prefs.optInt("pixels",2400),prefs.optInt("jpeg",90),
                    left,from,right,to,true);
        }
        int[] dimensions(int w,int h,long maxPixels)throws IOException{
            if(w<1||h<1||maxPixels<1)throw new IOException("图片尺寸不正确");
            if(detail)maxPixels=Math.min(maxPixels,2_100_000L);
            double rw=(right-left)*w,rh=(to-from)*h;
            double scale=Math.min(edge/Math.max(rw,rh),Math.sqrt(maxPixels/(rw*rh)));
            if(!Double.isFinite(scale)||scale*Math.max(w,h)>64_000_000)throw new IOException("区域过小");
            int x=Math.max(1,(int)Math.round(rw*scale)),y=Math.max(1,(int)Math.round(rh*scale));
            if((long)x*y>maxPixels){
                if(x>=y)x=Math.max(1,(int)(maxPixels/y));else y=Math.max(1,(int)(maxPixels/x));
            }
            return new int[]{x,y};
        }
    }
    static final class Pictures implements Document {
        final Volume vol;
        Pictures(Volume v){vol=v;}
        public int count(){return vol.pages.size();}
        public int[] size(int page)throws IOException{
            Entry e=vol.entry(page);
            if(e.width<1||e.height<1)throw new IOException("图片损坏或未授权，请在手机重新扫描");
            return new int[]{e.width,e.height};
        }
        public void close(){}
    }
    static boolean portrait(Document d,int page)throws Exception{
        int[] sz=d.size(page);return sz[0]<sz[1];
    }
    static int[] group(Document doc,int target,boolean pair,int start)throws Exception{
        int count=doc.count();
        require(target>=1&&target<=count,"页码已超出当前卷，请重新定位");
        if(!pair||target<start)return new int[]{target};
        int first=target-(target-start)%2;
        int partner=target==first?first+1:first;
        // A file with no valid scanned dimensions cannot form a spread. A
        // direct jump to its healthy neighbour still has a valid single layout.
        // An already planned spread must still be decoded as a complete group.
        if(doc instanceof Pictures&&partner<=count){
            Entry other=((Pictures)doc).vol.entry(partner);
            if(other.width<=0||other.height<=0)return new int[]{target};
        }
        if(first+1<=count&&portrait(doc,target)&&portrait(doc,partner))
            return new int[]{first,first+1};
        return new int[]{target};
    }
    /**
     * target 0 = manual resume, -1 = last page. step moves between display
     * groups. Preserve target inside a pair so a portrait phone can resume it.
     */
    static JSONObject plan(Engine engine,Volume v,JSONObject saved,int target,double y,int step,
                           JSONObject prefs,boolean landscape)throws Exception{
        require(v!=null&&v.available()&&!v.edition.book.novel,"来源不可用，请在手机重新授权或定位");
        require(step>=-1&&step<=1,"无效的翻页方向");
        boolean scroll=strip(v,prefs),pair=dual(v,prefs,landscape);
        int start=prefs.optInt("offset")+2;
        try(Document doc=engine.open(v)){
            int count=doc.count();
            require(count>0&&count<=1000000,"空卷或页数异常");
            if(target==0){
                target=v.ordinal(saved.optString("image"),saved.optInt("page",1));
                require(target>0,"原图片已移走，请在手机重新定位");
                y=saved.optDouble("y",0);
            }else if(target==-1){target=count;y=scroll?1:0;}
            int[] pages=group(doc,target,pair,start);
            if(step!=0){
                target=step<0?pages[0]-1:pages[pages.length-1]+1;
                if(target<1||target>count)return obj("boundary",step);
                pages=group(doc,target,pair,start);target=pages[0];y=0;
            }
            JSONArray specs=new JSONArray();
            for(int p:pages){
                int[] dim=doc.size(p);
                specs.put(obj("page",p,"w",dim[0],"h",dim[1],"nativeWidth",v.pdf?0:dim[0]));
            }
            if(scroll){
                // Dimensions only. No page bitmaps or speculative HTTP requests.
                JSONArray sizes=new JSONArray();
                if(v.pdf){
                    require(count<=10000,"卷册过长，请使用横屏单页");
                    // Zero denotes unmeasured geometry. Only the target is required
                    // for first paint. Neighbours are resolved by dimensions() on demand.
                    JSONObject current=specs.getJSONObject(0);
                    int w=current.getInt("w"),h=current.getInt("h");
                    require(w>0&&h>0,"无法读取页面尺寸");
                    for(int n=1;n<=count;n++){
                        double ratio=n==target?(double)h/w:0;
                        if(Math.abs(n-target)==1){
                            try{
                                int[] side=doc.size(n);
                                if(side[0]>0&&side[1]>0)ratio=(double)side[1]/side[0];
                            }catch(IOException|RuntimeException ignored){/* validate if actually needed */}
                        }
                        sizes.put(ratio);
                    }
                }else for(Entry e:v.pages)sizes.put(e.width>0&&e.height>0?(double)e.height/e.width:1);
                boolean continuous=continuous(v,prefs);
                return put(put(result(v,target,count,specs,true,continuous?0:clamp(y,0,1),target==count&&y>=1),
                        "ratios",sizes),"continuous",continuous);
            }
            return result(v,target,count,specs,false,0,pages[pages.length-1]==count);
        }
    }
    private static JSONObject result(Volume v,int target,int count,JSONArray specs,boolean scroll,double y,boolean end){
        return obj("book",v.edition.book.id,"edition",v.edition.id,"vol",v.id,"page",target,"total",count,
                "image",v.pdf?"":v.entry(target).id,"pages",specs,"strip",scroll,"y",y,"end",end);
    }
    /** Strip offsets are measured in image widths. Only visible tiles are returned. */
    static final class Ribbon {
        final double[] points;
        Ribbon(JSONArray ratios){
            points=new double[ratios.length()+1];
            for(int i=0;i<ratios.length();i++)points[i+1]=points[i]+ratios.optDouble(i,1);
        }
        double length(){return points[points.length-1];}
        double at(int page,double fraction){return points[page-1]+(points[page]-points[page-1])*clamp(fraction,0,1);}
        int page(double pos){
            int n=Arrays.binarySearch(points,pos);
            return limit(n<0?-n-1:n+1,1,points.length-1);
        }
        double offset(double pos){
            int p=page(pos);return clamp((pos-points[p-1])/(points[p]-points[p-1]),0,1);
        }
        double position(int page,double y,double viewport){return clamp(at(page,y),0,Math.max(0,length()-viewport));}
    }
}
