package lab.ns2;

import java.io.*;
import java.security.MessageDigest;
import java.text.Collator;
import java.text.Normalizer;
import java.util.*;
import java.util.regex.*;
import org.json.*;
import static java.nio.charset.StandardCharsets.UTF_8;
import static lab.ns2.Records.obj;

/**
 * Platform-neutral metadata index. The provider enumerates only selected roots.
 * The UI and wire protocol use opaque identities, never display names as keys.
 */
final class Catalog {
    static final String AUTO="auto", NOVEL_FILE="novel-file";
    private static final Pattern EXT = Pattern.compile("(?i)\\.(pdf|jpe?g|png|webp|txt|epub)$");
    private static final Pattern END = Pattern.compile(
        "(?i)(?:vol(?:ume)?[. _-]*|第\\s*|(?:^|[^0-9]))([0-9]{1,7})\\s*(?:卷|巻|话|話|章|集|回|册)?\\s*[\\]】）)]?\\s*$");
    private static final Pattern EDITION = Pattern.compile(
        "(?iu)^(?:PDF(?:单页|單頁|双页|雙頁|格式|版)?|单页(?:版)?|双页(?:版)?|單頁(?:版)?|雙頁(?:版)?|跨页(?:版)?|"+
        "[中日英韩韓法德俄西]文(?:版)?|繁体(?:版)?|简体(?:版)?|简中|繁中|汉化(?:版)?|原版|彩色版|黑白版|高清版|"+
        "图片(?:版|格式)?|JPG|JPEG|PNG|WebP|single|double|spread|english|japanese|chinese|raw)(?=[\\[【(（\\s_.-]|$)");
    private static final Pattern PART = Pattern.compile("([0-9]+)|([^0-9]+)");
    private static final ThreadLocal<Collator> CHINESE = ThreadLocal.withInitial(()->Collator.getInstance(Locale.CHINA));
    static String key(String value) {
        try {
            byte[] bytes=MessageDigest.getInstance("SHA-256").digest(value.getBytes(UTF_8));
            StringBuilder b=new StringBuilder(32);
            for(int i=0;i<16;i++) b.append(Integer.toHexString(256+(bytes[i]&255)),1,3);
            return b.toString();
        } catch(Exception e){throw new AssertionError(e);}
    }
    static boolean supported(String name){return EXT.matcher(name).find();}
    static boolean novelName(String name){
        String k=name.toLowerCase(Locale.ROOT);
        return k.endsWith(".txt")||k.endsWith(".epub");
    }
    // Providers sometimes hide the extension in DISPLAY_NAME. Use the leaf of
    // a provider's document ID or the declared book type, never the parent path.
    static String sourceName(String display,String id,String mime){
        String name=display==null?"":display.replaceFirst("[\\s\\p{Z}\\u200B\\uFEFF]+$","");
        String leaf=id.substring(Math.max(id.lastIndexOf('/'),id.lastIndexOf(':'))+1);
        if(name.isEmpty())name=novelName(leaf)?leaf:"未命名";
        name=name.replaceFirst("(?i)．(epub|txt)$",".$1");
        if(supported(name))return name;
        String type=mime==null?"":mime.split(";",2)[0].trim().toLowerCase(Locale.ROOT);
        if(novelName(leaf))return name+(leaf.toLowerCase(Locale.ROOT).endsWith(".epub")?".epub":".txt");
        if(type.equals("application/epub+zip")||type.equals("application/epub")||type.equals("application/x-epub"))return name+".epub";
        if(type.equals("text/plain")&&name.indexOf('.')<0)return name+".txt";
        return name;
    }
    static String stem(String file){return EXT.matcher(file).replaceFirst("");}
    static String clean(String name){
        String value=name.trim().replaceFirst("^(?:【(?:黑白|彩色|漫画|高清|全彩|完结|日漫)】\\s*)+","");
        Matcher tag=Pattern.compile("^[\\[【]([^\\]】]+)[\\]】](?:\\[[^\\]]+\\]|【[^】]+】|\\s)*$").matcher(value);
        if(tag.matches())value=tag.group(1);
        value=value.replaceFirst("\\s*(?:单行本|單行本|全)?\\s*[0-9０-９]+\\s*[-—~～至]\\s*[0-9０-９]+\\s*[卷巻话話冊册](?:完|全)?\\s*$","")
                .replaceFirst("\\s*(?:单行本|單行本|全集)\\s*$","").trim();
        return value.isEmpty()?name:value;
    }
    static int number(String file) {
        String s=Normalizer.normalize(stem(file),Normalizer.Form.NFKC);
        if(s.matches(".*\\d\\s*[-~至—]\\s*\\d+\\s*[卷巻册话話]?\\s*[\\]】)]?\\s*$"))return -1;
        Matcher m=END.matcher(s);
        return m.find()?Integer.parseInt(m.group(1)):-1;
    }
    static int natural(String a,String b){
        Matcher x=PART.matcher(Normalizer.normalize(a,Normalizer.Form.NFKC).toLowerCase(Locale.ROOT));
        Matcher y=PART.matcher(Normalizer.normalize(b,Normalizer.Form.NFKC).toLowerCase(Locale.ROOT));
        while(true){
            boolean u=x.find(),v=y.find();
            if(!u||!v)return u==v?a.compareTo(b):u?1:-1;
            int c;
            if(x.group(1)!=null&&y.group(1)!=null){
                String l=x.group().replaceFirst("^0+(?!$)",""),r=y.group().replaceFirst("^0+(?!$)","");
                c=Integer.compare(l.length(),r.length());
                if(c==0)c=l.compareTo(r);
            }else c=CHINESE.get().compare(x.group(),y.group());
            if(c!=0)return c;
        }
    }
    static String safe(String name){return name.replace('/','／').replace('\\','＼').replace('\0',' ');}
    static String edition(String folder){
        Matcher m=EDITION.matcher(folder.trim());
        if(!m.find())return "";
        return m.group().trim();
    }
    static int priority(String name){
        if(name.matches("(?i).*(?:单页|單頁|single).*"))return 0;
        if(name.matches("(?i)PDF.*")&&!joined(name))return 1;
        if(joined(name))return 3;
        return name.matches(".*(?:日文|英文|原版).*")?4:2;
    }
    static boolean joined(String s){return s.matches("(?iu).*(?:双页|雙頁|跨页|跨頁|spread|double).*");}

    // Resolve each branch independently. A shelf may contain loose PDFs,
    // category folders and books at the same time. No extra provider queries.
    static final class Auto {
        private static final Pattern CATEGORY=Pattern.compile(
                "(?iu)^(?:漫画|漫畫|小说|小說|书库|书架|图书|绘本|条漫|日漫|国漫|韩漫|美漫|轻小说|comics?|manga|novels?|books?)$");
        private static final Pattern VERSION=Pattern.compile(
                "^(?:简体中文|繁体中文|繁體中文|日语版|英语版|中文版|全彩版|单行本版|.+出版社|.+汉化组)$");
        private static final String DIGITS="[0-9一二三四五六七八九十百千零〇两]+";
        private static final String UNIT="[卷巻话話章集回册冊部篇季]";
        private static final Pattern SEQUENCE=Pattern.compile(
                "(?iu)(?:第\\s*"+DIGITS+"\\s*"+UNIT+"?|(?:^"+DIGITS+"|[0-9]+)\\s*"+UNIT+
                "|(?<![a-z])(?:vol(?:ume)?|ch(?:apter)?|part|卷|话|章)[. _-]*[0-9]+)\\s*$");
        private static final Pattern NUMERIC=Pattern.compile("^[0-9]{1,7}$");
        private static final Pattern SUFFIX=Pattern.compile(
                "(?:[ ._-]+[0-9]{1,4}|(?<![0-9])0[0-9]{1,3}|[\\[【(][0-9]{1,4}[\\]】)])$");
        private static final Pattern TRAILING=Pattern.compile("[ ._\\-\\[【(]+$");
        static String version(String folder){
            String label=edition(folder);
            return label.isEmpty()&&VERSION.matcher(folder.trim()).matches()?folder.trim():label;
        }
        // null denotes a standalone title, "" a volume of its parent.
        static String series(String name,String parent){
            String value=Normalizer.normalize(name,Normalizer.Form.NFKC).trim();
            if(NUMERIC.matcher(value).matches())return "";
            Matcher part=SEQUENCE.matcher(value);
            if(!part.find()){
                part=SUFFIX.matcher(value);
                if(!part.find())return null;
            }
            String prefix=TRAILING.matcher(value.substring(0,part.start())).replaceFirst("");
            return prefix.equalsIgnoreCase(clean(parent))?"":prefix;
        }
    }

    // A format directory can carry a complete title after its format label.
    // Preserve sequel suffixes, including punctuation, when comparing titles.
    static final class Work {
        static final Pattern TAG=Pattern.compile("^[\\[【]([^\\]】]+)[\\]】]");
        static final Pattern SPACE=Pattern.compile("\\s+");
        final String title,identity,format;
        Work(String title,String format){
            this.title=clean(title);this.format=format;identity=identity(this.title);
        }
        static String identity(String value){
            return SPACE.matcher(Normalizer.normalize(value,Normalizer.Form.NFKC).trim())
                    .replaceAll(" ").toLowerCase(Locale.ROOT);
        }
        static String tagged(String name,String label){
            Matcher tag=TAG.matcher(name.trim().substring(label.length()).trim());
            if(!tag.find())return "";
            String value=clean(tag.group(1));
            return value.isEmpty()||!Auto.version(value).isEmpty()?"":value;
        }
        static Work identify(Entry e){
            String[] path=e.path.split("/");
            String format="",parent="";
            for(int i=path.length-2;i>=0;i--){
                String label=Auto.version(path[i]);
                if(label.isEmpty())continue;
                format=label;
                String title=tagged(path[i],label);
                if(!title.isEmpty())return new Work(title,label);
                // A title folder between a collection and its editions.
                if(i>0&&!Auto.CATEGORY.matcher(path[i-1]).matches()&&
                        Auto.version(path[i-1]).isEmpty()&&Auto.series(path[i-1],"")==null)
                    parent=path[i-1];
                break;
            }
            String file=stem(e.name());
            String title=e.pdf()?tagged(file,edition(file)):"";
            if(title.isEmpty())title=parent;
            if(title.isEmpty()){
                if(!e.pdf()||number(e.name())<0)return null;
                title=Auto.series(file,"");
                if(title==null||title.isEmpty()||!Auto.version(title).isEmpty())return null;
            }
            return new Work(title,format.isEmpty()?e.versionName:format);
        }
        static void separate(Source source){
            // Compare only within a provisional book. Unrelated grants and
            // identically named books in separate directories remain distinct.
            Map<String,List<Entry>> groups=new HashMap<>();
            for(Entry e:source.files)if(!e.text())
                groups.computeIfAbsent(e.book,k->new ArrayList<>()).add(e);
            for(List<Entry> group:groups.values()){
                if(group.size()<2)continue;
                Map<String,Work> volumes=new HashMap<>();
                SortedSet<String> names=new TreeSet<>();
                for(Entry e:group){
                    if(volumes.containsKey(e.vol))continue;
                    Work w=identify(e);
                    volumes.put(e.vol,w);
                    if(w!=null)names.add(w.identity);
                }
                if(names.size()<2)continue;
                // Keep the original id on a matching title or, for a container,
                // the first title in stable order regardless of file traversal.
                String primary=identity(clean(group.get(0).original));
                if(!names.contains(primary))primary=names.first();
                for(Entry e:group){
                    Work w=volumes.get(e.vol);
                    if(w==null)continue;
                    if(!primary.equals(w.identity))e.book=key("work:"+e.book+":"+w.identity);
                    e.original=w.title;
                    e.versionName=w.format;
                    e.version=key(e.book+":default:"+w.format);
                    e.regrouped=true;
                    if(e.pdf())e.section="";
                }
            }
        }
    }

    static final class Source {
        final String tree,title,mode;
        final ArrayList<Entry> files=new ArrayList<>();
        String issue="";
        long scanned;
        Source(String tree,String title,String mode){this.tree=tree;this.title=title;this.mode=mode;}
        Source(JSONObject data)throws JSONException{
            this(data.getString("tree"),data.getString("title"),data.getString("mode"));
            issue=data.optString("issue");scanned=data.optLong("scanned");
            JSONArray list=data.getJSONArray("files");
            for(int i=0;i<list.length();i++)files.add(new Entry(list.getJSONObject(i)));
        }
        JSONObject json(){
            JSONArray a=new JSONArray();
            for(Entry e:files)a.put(e.json());
            return obj("tree",tree,"title",title,"mode",mode,"scanned",scanned,"issue",issue,"files",a);
        }
        int count(String format){
            int n=0;for(Entry e:files)if(format.equals(e.ext))n++;
            return n;
        }
        String novelCounts(){return "TXT "+count("txt")+" 本 · EPUB "+count("epub")+" 本";}
        boolean accepts(String name){
            boolean novel=novelName(name);
            return supported(name)&&!(novel&&mode.equals("comic")||!novel&&(mode.equals("text")||mode.equals(NOVEL_FILE)));
        }
    }

    // doc is a hash of provider authority and document id. A tree URI can change
    // when an overlapping grant is removed, without changing doc.
    static final class Entry {
        final String doc,uri,path,ext;
        final long size,modified;
        int width,height;
        String id,book,version,vol,versionName,original,problem="",section="";
        // Store a verified previous owner only on volumes affected by a split.
        // This lets a reopened index resolve an older shelf or progress backup.
        String priorBook="",priorEdition="";
        boolean regrouped;
        long added;
        Entry(String doc,String uri,String relative,long size,long modified){
            this.doc=doc;this.uri=uri;this.path=relative;this.size=size;this.modified=modified;
            ext=relative.substring(relative.lastIndexOf('.')+1).toLowerCase(Locale.ROOT);
            id=doc;added=System.currentTimeMillis();
        }
        Entry(JSONObject j)throws JSONException{
            this(j.getString("doc"),j.getString("uri"),j.getString("path"),j.getLong("size"),j.getLong("time"));
            width=j.optInt("w");height=j.optInt("h");id=j.getString("id");book=j.getString("book");
            version=j.getString("version");vol=j.getString("vol");versionName=j.getString("label");
            original=j.getString("original");added=j.optLong("added");problem=j.optString("error");
            section=j.optString("section");
            priorBook=j.optString("priorBook");priorEdition=j.optString("priorEdition");
        }
        JSONObject json(){
            JSONObject out=obj("doc",doc,"uri",uri,"path",path,"size",size,"time",modified,
                    "w",width,"h",height,"id",id,"added",added,"book",book,"version",version,"vol",vol,
                    "label",versionName,"original",original,"error",problem,"section",section);
            if(!priorBook.isEmpty())Reading.put(Reading.put(out,"priorBook",priorBook),"priorEdition",priorEdition);
            return out;
        }
        boolean pdf(){return ext.equals("pdf");}
        boolean text(){return ext.equals("txt")||ext.equals("epub");}
        boolean image(){return !pdf()&&!text();}
        String name(){return path.substring(path.lastIndexOf('/')+1);}
        String folder(){int i=path.lastIndexOf('/');return i<0?"":path.substring(0,i);}
        String volumeName(){
            if(!image())return name();
            String parent=folder();
            return parent.isEmpty()?original:parent.substring(parent.lastIndexOf('/')+1);
        }
        void classify(Source source,List<String> dirs){
            String[] parts=path.split("/");
            int end=parts.length-1;
            if(text()){
                original=name();book=key(ext+":"+doc);version=book;vol=doc;versionName=ext.toUpperCase(Locale.ROOT);return;
            }
            boolean auto=AUTO.equals(source.mode);
            int at;
            String basis;
            if(auto){
                at=0;
                while(at<end&&Auto.CATEGORY.matcher(parts[at].trim()).matches())at++;
                String parent=at==0?source.title:parts[at-1];
                boolean directPdf=at==end&&pdf();
                if(at<end){
                    // A volume or edition immediately under the grant belongs to that book.
                    String child=parts[at];
                    if(Auto.version(child).isEmpty()&&!"".equals(Auto.series(child,parent)))at++;
                }
                original=at==0?source.title:parts[at-1];
                basis=dirs.get(at);
                if(directPdf){
                    String series=Auto.series(stem(name()),parent);
                    String tagged=Work.tagged(stem(name()),edition(stem(name())));
                    if(series!=null&&!tagged.isEmpty()){series=tagged;regrouped=true;}
                    if(series==null){original=stem(name());basis=doc;}
                    else if(!series.isEmpty()){original=series;basis+=":series:"+(regrouped?Work.identity(series):series);}
                }
            }else{
                // Keep the six legacy layouts and their book/edition identities intact.
                int first=source.mode.equals("categories")&&end>=2?1:0;
                at=source.mode.equals("book")||end<=first?0:first+1;
                boolean loose=end==0&&pdf()&&!source.mode.equals("book");
                original=loose?stem(name()):at==0?source.title:parts[at-1];
                basis=loose?doc:dirs.get(at);
            }
            book=key("book:"+basis);
            String label=at<end?(auto?Auto.version(parts[at]):edition(parts[at])):"";
            boolean explicit=at<end&&(source.mode.equals("versions")||!label.isEmpty());
            if(explicit){
                if(label.isEmpty())label=parts[at];
                version=key(book+":"+dirs.get(at+1));
            }else{
                Matcher prefix=EDITION.matcher(stem(name()));
                label=pdf()&&prefix.find()?prefix.group().trim():pdf()?"PDF":"图片";
                version=key(book+":default:"+label);
            }
            versionName=label;
            int start=explicit?at+1:at,stop=image()?end-1:end;
            if(stop>start)section=String.join(" / ",Arrays.copyOfRange(parts,start,stop));
            vol=pdf()?doc:key("pictures:"+dirs.get(end));
        }
        String fingerprint(){return ext+":"+size+":"+modified;}
    }
    static final class Book {
        final String id,original,title;
        final boolean novel;
        final List<Edition> versions=new ArrayList<>();
        long added;
        Book(Entry e){id=e.book;novel=e.text();original=e.original;title=novel?stem(original):clean(original);added=e.added;}
        Edition find(String id){for(Edition v:versions)if(v.id.equals(id))return v;return null;}
    }
    static final class Edition {
        final String id,name;
        final Book book;
        final List<Volume> volumes=new ArrayList<>();
        Edition(Book book,Entry e){id=e.version;name=e.versionName;this.book=book;}
        Volume find(String id){for(Volume v:volumes)if(v.id.equals(id))return v;return null;}
    }
    static final class Volume {
        final String id,name,order,section;
        final int number;
        final Edition edition;
        final Source source;
        final boolean pdf,joined;
        final List<Entry> pages=new ArrayList<>();
        boolean duplicate,gap,strip;
        String stamp;
        int index;
        long bytes;
        String issue="";
        Volume(Edition ed,Entry e,Source source){
            edition=ed;this.source=source;id=e.vol;pdf=e.pdf();name=e.volumeName();section=e.section;
            number=e.image()&&name.equals(e.original)?-1:number(name);
            order=pdf?e.path:e.folder();joined=joined(ed.name)||joined(name);
        }
        String label(){return number>=0?String.format(Locale.ROOT,"%02d",number):stem(name);}
        String caption(){
            String unit=name.matches(".*[话話].*")?" 话":name.contains("章")?" 章":" 卷";
            return (section.isEmpty()?"":section+" · ")+(number>=0?"第 "+label()+unit:label());
        }
        boolean available(){return source.issue.isEmpty();}
        Entry entry(int page){return pages.get(pdf?0:page-1);}
        int ordinal(String image,int fallback){
            if(pdf||edition.book.novel||image.isEmpty())return fallback;
            for(int i=0;i<pages.size();i++)if(pages.get(i).id.equals(image))return i+1;
            return -1;
        }
        Volume adjacent(int direction){
            int i=index+direction;
            if(i<0||i>=edition.volumes.size())return null;
            Volume other=edition.volumes.get(i);
            if(duplicate||other.duplicate||(direction>0?other.gap:gap)||!other.available())return null;
            return other;
        }
    }
    final Map<String,Book> books=new LinkedHashMap<>();
    final Map<String,Volume> volumes=new HashMap<>();
    final Map<String,List<Volume>> reassigned=new LinkedHashMap<>();
    final Map<String,Entry> docs=new HashMap<>();
    final List<Source> sources;
    int repeats;
    Catalog(List<Source> inputs){
        sources=Collections.unmodifiableList(new ArrayList<>(inputs));
        List<Source> ordered=new ArrayList<>(inputs);
        ordered.sort(Comparator.comparing(s->!s.issue.isEmpty()));
        for(Source source:ordered)for(Entry e:source.files){
            if(docs.putIfAbsent(e.doc,e)!=null){repeats++;continue;}
            Book book=books.computeIfAbsent(e.book,k->new Book(e));
            book.added=Math.min(book.added,e.added);
            Edition ed=book.find(e.version);
            if(ed==null){ed=new Edition(book,e);book.versions.add(ed);}
            Volume vol=volumes.get(e.vol);
            if(vol==null){
                vol=new Volume(ed,e,source);volumes.put(vol.id,vol);ed.volumes.add(vol);
                if(!e.priorBook.isEmpty())reassigned.computeIfAbsent(e.priorBook,k->new ArrayList<>()).add(vol);
            }
            if(!e.problem.isEmpty())vol.issue=e.problem;
            vol.pages.add(e);vol.bytes+=Math.max(0,e.size);
        }
        for(Book book:books.values()){
            book.versions.sort((a,b)->{
                int c=Integer.compare(priority(a.name),priority(b.name));return c==0?natural(a.name,b.name):c;
            });
            for(Edition ed:book.versions){
                int tallImages=0,knownImages=0;
                for(Volume chapter:ed.volumes)for(Entry e:chapter.pages)if(e.image()&&e.width>0&&e.height>0){
                    knownImages++;if((double)e.height/e.width>=2.2)tallImages++;
                }
                boolean sequence=tallImages>=2&&tallImages*5>=knownImages*3;
                ed.volumes.sort((a,b)->{
                    if(!a.section.equals(b.section))return natural(a.section,b.section);
                    if(a.number>=0&&b.number>=0&&a.number!=b.number)return Integer.compare(a.number,b.number);
                    if((a.number<0)!=(b.number<0))return a.number>=0?-1:1;
                    return natural(a.order,b.order);
                });
                Volume prev=null;
                for(int i=0;i<ed.volumes.size();i++){
                    Volume v=ed.volumes.get(i);v.index=i;
                    if(prev!=null&&prev.section.equals(v.section)&&prev.number>=0&&v.number>=0){
                        if(v.number==prev.number)prev.duplicate=v.duplicate=true;
                        else if(v.number-prev.number>1)v.gap=true;
                    }else if(prev!=null&&!prev.section.equals(v.section)&&number(prev.section)>=0&&number(v.section)>number(prev.section)+1){
                        v.gap=true;
                    }
                    v.pages.sort((a,b)->natural(a.name(),b.name()));
                    // A stable id survives moves. A separate inventory stamp
                    // invalidates a render in flight when page contents change.
                    StringBuilder inventory=new StringBuilder(v.id).append(ed.id);
                    int tall=0,known=0;
                    for(Entry e:v.pages){
                        inventory.append('|').append(e.id).append(':').append(e.size).append(':').append(e.modified)
                                .append(':').append(e.width).append(':').append(e.height);
                        if(e.width>0&&e.height>0){
                            known++;if((double)e.height/e.width>=2.2)tall++;
                        }
                    }
                    v.stamp=key(inventory.toString());
                    v.strip=tall>=2&&tall*5>=known*3||sequence&&known==1&&tall==1;
                    prev=v;
                }
            }
        }
    }

    static JSONArray serialize(List<Source> sources){
        JSONArray list=new JSONArray();
        for(Source s:sources)list.put(s.json());
        return list;
    }
    // Build 29 indexed two virtual sources. Ignore only their exact IDs,
    // including when reading an old backup. Real books can have the same title.
    private static final String OLD_TEXT="paperferry:evening-v1",OLD_PICTURES="paperferry:boat-v1";
    private static final String OLD_TEXT_VOL=key(OLD_TEXT+"/1"),OLD_PICTURE_VOL=key("pictures:"+key(OLD_PICTURES));
    static boolean retiredVolume(String id){return OLD_TEXT_VOL.equals(id)||OLD_PICTURE_VOL.equals(id);}
    static Catalog parse(JSONArray a)throws JSONException{
        List<Source> list=new ArrayList<>();
        for(int i=0;i<a.length();i++){
            JSONObject row=a.getJSONObject(i);
            String tree=row.getString("tree");
            if(!OLD_TEXT.equals(tree)&&!OLD_PICTURES.equals(tree))list.add(new Source(row));
        }
        return new Catalog(list);
    }
}
