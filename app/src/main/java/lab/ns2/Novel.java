package lab.ns2;

import java.io.*;
import java.nio.charset.*;
import java.util.*;
import java.util.regex.*;
import java.util.zip.*;
import java.net.URI;
import javax.xml.parsers.SAXParserFactory;
import org.xml.sax.*;
import org.xml.sax.helpers.DefaultHandler;
import org.json.*;
import static lab.ns2.Reading.*;
import static lab.ns2.Records.obj;
import static java.nio.charset.StandardCharsets.*;

/** Bounded phone-side text index. Positions count UTF-16 units, never screen pages.
 * Derived files live only in the phone’s private cache. */
final class Novel implements Closeable {
    static final int BLOCK=12000, MAX_CHAPTERS=50000, MAX_BLOCKS=65536;
    static final String[] ENCODINGS={"自动","UTF-8","GB18030","GBK","GB2312","Big5","UTF-16LE","UTF-16BE"};
    static final Pattern HEADING=Pattern.compile("(?iu)^(?:第\\s*[零〇一二三四五六七八九十百千万兩两廿卅壹贰叁肆伍陆柒捌玖拾佰仟0-9０-９]+\\s*[卷章节回部篇集幕話话節章]|[卷篇]\\s*[零〇一二三四五六七八九十百千0-9０-９]+|chapter\\s+(?:[0-9]+|[ivxlcdm]+)\\b|序章|序言|序幕|前言|楔子|引子|后记|後記|尾声|尾聲|终章|終章|番外|prologue\\b|epilogue\\b).*");
    final List<Chapter> chapters=new ArrayList<>();
    final List<Part> parts=new ArrayList<>();
    final List<String> pictures=new ArrayList<>();
    File text;
    String cacheId;
    File archive;
    String title="",author="",encoding="",cover="";
    int length,refs;
    final StringBuilder buffer=new StringBuilder(BLOCK);
    final List<int[]> marks=new ArrayList<>();
    Chapter chapter;
    private RandomAccessFile output;
    static final class Chapter {
        String name;final int first,start;int size;
        Chapter(String n,int i,int offset){name=n;first=i;start=offset;}
    }
    static final class Part {
        int chapter,start,size,bytes;
        long seek;
        int styles;
    }
    Novel(File restored,String id){text=restored;cacheId=id;}
    private Novel(File dir)throws IOException{
        text=File.createTempFile("pfbody-",".bin",dir);
    }
    static Novel build(File dir,InputStream source,boolean epub,String charset)throws Exception{
        Novel book=new Novel(dir);
        boolean success=false;
        try{
            try(RandomAccessFile writer=new RandomAccessFile(book.text,"rw")){
                book.output=writer;
                if(epub)book.epub(dir,source);else book.txt(source,charset);
                book.flush();
                if(book.chapter!=null&&book.chapter.size==0)book.chapters.remove(book.chapters.size()-1);
                require(!book.parts.isEmpty(),"未找到可读正文，请检查文件格式");
            }
            success=true;return book;
        }finally{book.output=null;if(!success)book.close();}
    }
    public void close(){
        if(cacheId!=null)return;
        text.delete();
        if(archive!=null)archive.delete();
    }
    static String caption(String value){
        String s=value.replaceAll("[\\s\\u3000]+"," ").trim();
        return s.length()>96?s.substring(0,96):s;
    }
    private void start(String label)throws IOException{
        flush();
        if(chapter!=null&&chapter.size==0){chapter.name=caption(label);return;}
        require(chapters.size()<MAX_CHAPTERS,"章节过多，请分册导入");
        chapter=new Chapter(caption(label),parts.size(),length);chapters.add(chapter);
    }
    private void append(String s,int style)throws IOException{
        if(s.isEmpty())return;
        if(chapter==null)start("正文");
        if(buffer.length()>BLOCK*3/4&&s.length()+buffer.length()>BLOCK)flush();
        int at=0;
        while(at<s.length()){
            if(Thread.currentThread().isInterrupted())throw new InterruptedIOException();
            int n=Math.min(BLOCK-buffer.length(),s.length()-at);
            if(n>0&&at+n<s.length()&&Character.isHighSurrogate(s.charAt(at+n-1)))n--;
            if(n<=0){flush();continue;}
            if(style!=0&&marks.size()<1024)marks.add(new int[]{buffer.length(),n,style});
            buffer.append(s,at,at+n);at+=n;
            if(buffer.length()>=BLOCK)flush();
        }
    }
    private void flush()throws IOException{
        if(buffer.length()==0)return;
        require(parts.size()<MAX_BLOCKS&&length+buffer.length()<=64000000,"正文过长，请分册导入");
        byte[] bytes=buffer.toString().getBytes(UTF_8);
        Part p=new Part();p.chapter=chapters.size()-1;p.start=chapter.size;p.size=buffer.length();
        p.seek=output.getFilePointer();p.bytes=bytes.length;
        // Keep rich-text runs with the block on disk, even for heavily styled EPUBs.
        p.styles=marks.size();
        output.write(bytes);
        if(!marks.isEmpty()){
            java.nio.ByteBuffer spans=java.nio.ByteBuffer.allocate(6*p.styles);
            for(int[] mark:marks)for(int n:mark)spans.putShort((short)n);
            output.write(spans.array());
        }
        parts.add(p);length+=p.size;chapter.size+=p.size;
        marks.clear();buffer.setLength(0);
    }
    int locate(int index,int offset){
        require(index>=0&&index<chapters.size(),"章节已变化，请重新打开");
        Chapter c=chapters.get(index);
        int low=c.first,high=index+1<chapters.size()?chapters.get(index+1).first:parts.size();
        while(low+1<high){int mid=(low+high)>>>1;if(parts.get(mid).start<=offset)low=mid;else high=mid;}
        return low;
    }
    JSONObject position(int absolute){
        require(absolute>=0&&absolute<length,"进度超出范围");
        int lo=0,hi=chapters.size();
        while(lo+1<hi){int i=(lo+hi)>>>1;if(chapters.get(i).start<=absolute)lo=i;else hi=i;}
        Chapter c=chapters.get(lo);int offset=absolute-c.start;
        return obj("part",locate(lo,offset),"chapter",lo,"offset",offset,"title",c.name);
    }
    private JSONArray volumes;
    synchronized JSONArray volumes(){
        if(volumes!=null)return volumes;
        JSONArray out=new JSONArray();
        Pattern tag=Pattern.compile("(?iu)^(?:第[ ０-９0-9一二三四五六七八九十百千零〇两]+卷|卷[ ０-９0-9一二三四五六七八九十百千零〇两]+|volume +[0-9ivxlcdm]+).*");
        for(int i=0;i<chapters.size();i++){
            String s=chapters.get(i).name;
            if(tag.matcher(s).matches())out.put(i);
        }
        volumes=out;return out;
    }
    // Only the bookmark drawer requests excerpts. No extra text in backups or logs.
    void excerpts(JSONArray rows)throws IOException{
        try(RandomAccessFile in=new RandomAccessFile(text,"r")){
            int last=-1;
            String body="";
            for(int i=0;i<rows.length();i++){
                JSONObject row=rows.optJSONObject(i);
                int ix=row.optInt("part");
                Part p=parts.get(ix);
                if(ix!=last){
                    in.seek(p.seek);
                    byte[] bytes=new byte[p.bytes];in.readFully(bytes);
                    body=new String(bytes,UTF_8);last=ix;
                }
                int pos=limit(row.optInt("offset")-p.start,0,body.length());
                if(pos>0&&pos<body.length()&&Character.isLowSurrogate(body.charAt(pos)))pos--;
                int end=Math.min(body.length(),pos+64);
                if(end>pos&&Character.isHighSurrogate(body.charAt(end-1)))end--;
                put(row,"excerpt",body.substring(pos,end).replace('\ufffc',' ').replaceAll("\\s+"," ").trim());
            }
        }
    }
    JSONObject block(int i)throws IOException{
        require(i>=0&&i<parts.size(),"章节位置无效");
        Part p=parts.get(i);Chapter c=chapters.get(p.chapter);
        byte[] bytes=new byte[p.bytes];
        JSONArray styles=new JSONArray();
        try(RandomAccessFile in=new RandomAccessFile(text,"r")){
            in.seek(p.seek);in.readFully(bytes);
            if(p.styles>0){
                java.nio.ByteBuffer spans=java.nio.ByteBuffer.allocate(6*p.styles);
                in.readFully(spans.array());
                for(int n=0;n<p.styles;n++)styles.put(new JSONArray().put(spans.getShort()).put(spans.getShort()).put(spans.getShort()));
            }
        }
        return obj("index",i,"chapter",p.chapter,"title",c.name,"start",p.start,"size",c.size,"absolute",c.start+p.start,
                "text",new String(bytes,UTF_8),"marks",styles,"continued",p.start>0&&!previousEndsLine(i));
    }
    private boolean previousEndsLine(int index)throws IOException{
        Part prev=parts.get(index-1);
        try(RandomAccessFile in=new RandomAccessFile(text,"r")){
            in.seek(prev.seek+prev.bytes-1);return in.read()==10;
        }
    }
    JSONArray toc(int start){
        JSONArray out=new JSONArray();require(start>=0&&start<chapters.size(),"目录位置无效");
        for(int n=start;n<Math.min(start+60,chapters.size());n++){
            Chapter c=chapters.get(n);out.put(obj("name",c.name,"first",c.first,"index",n));
        }
        return out;
    }

    static int u(byte b){return b&255;}
    private static int score(String s){
        int n=0;
        for(int i=0;i<s.length();i++){
            char c=s.charAt(i);
            if(c=='\ufffd')n-=15;
            else if("的了是我他她在不有一人大到这這那来來你就说說么麼也为為和上个個去子章第中着看时時年书書".indexOf(c)>=0)n+=4;
            else if(c>=0x4e00&&c<=0x9fff)n++;
            else if(c>=0xe000&&c<=0xf8ff)n-=5;
        }
        return n;
    }
    static String detect(byte[] bytes,int n){
        if(n>=2&&u(bytes[0])==255&&u(bytes[1])==254)return "UTF-16LE";
        if(n>=2&&u(bytes[0])==254&&u(bytes[1])==255)return "UTF-16BE";
        if(n>=3&&u(bytes[0])==239&&u(bytes[1])==187&&u(bytes[2])==191)return "UTF-8";
        int even=0,odd=0;
        for(int i=0;i<n;i++)if(bytes[i]==0){if(i%2==0)even++;else odd++;}
        if(odd>n/5&&even<n/12)return "UTF-16LE";
        if(even>n/5&&odd<n/12)return "UTF-16BE";
        // The probe may end inside the last UTF-8 code point.
        CharsetDecoder utf=UTF_8.newDecoder();
        if(!utf.decode(java.nio.ByteBuffer.wrap(bytes,0,n),java.nio.CharBuffer.allocate(n),false).isError())return "UTF-8";
        String gb=new String(bytes,0,n,Charset.forName("GB18030"));
        if(Charset.isSupported("Big5")&&score(new String(bytes,0,n,Charset.forName("Big5")))>score(gb)+2)return "Big5";
        return "GB18030";
    }
    private void txt(InputStream source,String selected)throws IOException{
        require(Arrays.asList(ENCODINGS).contains(selected),"编码选项无效");
        BufferedInputStream input=new BufferedInputStream(source,65536);input.mark(65537);
        byte[] probe=new byte[65536];int n=0,r;
        while(n<probe.length&&(r=input.read(probe,n,probe.length-n))>0)n+=r;
        input.reset();
        encoding=selected.equals("自动")?detect(probe,n):selected;
        require(Charset.isSupported(encoding),"设备不支持这个编码");
        Reader in=new InputStreamReader(input,encoding);
        char[] chars=new char[8192];StringBuilder line=new StringBuilder();
        boolean continued=false,cr=false,first=true;
        while((r=in.read(chars))!=-1)for(int i=0;i<r;i++){
            char c=chars[i];
            if(first){first=false;if(c=='\ufeff')continue;}
            if(cr&&c=='\n'){cr=false;continue;}
            cr=c=='\r';
            if(cr||c=='\n'){
                txtLine(line.toString(),continued,true);line.setLength(0);continued=false;
            }else{
                if(c==0)c='\ufffd';
                line.append(c);
                if(line.length()>=8192&&!Character.isHighSurrogate(c)){
                    txtLine(line.toString(),continued,false);line.setLength(0);continued=true;
                }
            }
        }
        if(line.length()>0)txtLine(line.toString(),continued,false);
    }
    private void txtLine(String line,boolean continued,boolean newline)throws IOException{
        String shortLine=!continued&&line.length()<=96?caption(line):"";
        boolean heading=!shortLine.isEmpty()&&HEADING.matcher(shortLine).matches();
        if(chapter==null&&line.trim().isEmpty())return;
        if(heading)start(shortLine);
        append(line+(newline?"\n":""),heading?3:0);
    }

    // Resolve only relative archive members. Nothing in the EPUB becomes a URL in the reader.
    static String resolve(String parent,String href){
        if(href==null||href.length()>2048||href.contains("\\")||href.startsWith("/"))return "";
        try{
            URI link=new URI(href.replace(" ","%20"));
            if(link.isAbsolute()||link.getAuthority()!=null||link.getQuery()!=null)return "";
            String path=link.getPath();
            if(path==null||path.startsWith("/")||path.contains("\\")||path.contains(":"))return "";
            if(path.isEmpty())return parent;
            String raw=parent.substring(0,parent.lastIndexOf('/')+1)+path;
            Deque<String> pieces=new ArrayDeque<>();
            for(String s:raw.split("/")){
                if(s.isEmpty()||s.equals("."))continue;
                if(s.equals("..")){if(pieces.isEmpty())return "";pieces.removeLast();}
                else pieces.add(s);
            }
            return String.join("/",pieces);
        }catch(Exception invalid){return "";}
    }
    static byte[] data(ZipFile zip,String name,int limit)throws IOException{
        ZipEntry e=zip.getEntry(name);
        require(e!=null&&!e.isDirectory(),"EPUB 缺少必要文件");
        require(e.getSize()<=limit,"EPUB 分卷或插图过大");
        try(InputStream stream=zip.getInputStream(e);ByteArrayOutputStream out=new ByteArrayOutputStream()){
            copy(stream,out,limit);return out.toByteArray();
        }
    }
    static int copy(InputStream in,OutputStream output,int limit)throws IOException{
        byte[] buf=new byte[16384];int n,sum=0;
        while((n=in.read(buf))!=-1){
            if(Thread.currentThread().isInterrupted())throw new InterruptedIOException();
            require((sum+=n)<=limit,"EPUB 文件过大");output.write(buf,0,n);
        }
        return sum;
    }
    static String attr(Attributes a,String key){
        for(int i=0;i<a.getLength();i++)if(tag(a.getQName(i)).equals(key)||key.equals(a.getLocalName(i)))return a.getValue(i);
        return "";
    }
    static String tag(String q){return q.substring(q.lastIndexOf(':')+1).toLowerCase(Locale.ROOT);}
    private int remainingXml=64<<20;
    void parse(ZipFile zip,String key,DefaultHandler handler)throws Exception{
        byte[] bytes=data(zip,key,Math.min(6<<20,remainingXml));remainingXml-=bytes.length;
        String body=new String(bytes,bytes.length>=2&&((u(bytes[0])==255&&u(bytes[1])==254)||(u(bytes[0])==254&&u(bytes[1])==255))?UTF_16:UTF_8);
        if(body.startsWith("\ufeff"))body=body.substring(1);
        require(!body.contains("<!ENTITY")&&!body.contains("\0"),"EPUB 包含不支持的实体声明");
        body=body.replaceFirst("(?is)<!DOCTYPE\\s+[^>\\[]*>","").replace("&nbsp;","&#160;").replace("&mdash;","&#8212;").replace("&hellip;","&#8230;");
        require(!body.contains("<!DOCTYPE"),"不支持内嵌 DTD 的 EPUB");
        SAXParserFactory f=SAXParserFactory.newInstance();f.setNamespaceAware(true);f.setValidating(false);
        XMLReader parser=f.newSAXParser().getXMLReader();
        parser.setEntityResolver((pub,system)->{throw new SAXException("External entity");});
        parser.setContentHandler(handler);
        parser.setErrorHandler(handler);
        parser.parse(new InputSource(new StringReader(body)));
    }
    static class PackageInfo extends DefaultHandler {
        final Map<String,String> manifest=new HashMap<>(),types=new HashMap<>();
        final List<String> spine=new ArrayList<>();
        String opf="",coverId="",nav="",ncx="",title="",author="",capture="";
        final StringBuilder meta=new StringBuilder();
        @Override public void startElement(String ns,String local,String name,Attributes a){
            String tag=tag(local);
            if(tag.equals("rootfile")&&opf.isEmpty())opf=resolve("",attr(a,"full-path"));
            if(tag.equals("item")){
                String id=attr(a,"id"),type=attr(a,"media-type"),ref=resolve(opf,attr(a,"href"));
                if(id.isEmpty()||ref.isEmpty())return;
                require(manifest.size()<16000,"EPUB 目录过大");
                manifest.put(id,ref);types.put(id,type);
                List<String> flags=Arrays.asList(attr(a,"properties").split("\\s+"));
                if(flags.contains("cover-image"))coverId=id;
                if(flags.contains("nav"))nav=ref;
                if(type.equals("application/x-dtbncx+xml"))ncx=ref;
            }else if(tag.equals("itemref")&&!"no".equals(attr(a,"linear"))){
                require(spine.size()<MAX_CHAPTERS,"EPUB 章节过多");spine.add(attr(a,"idref"));
            }else if(tag.equals("meta")&&attr(a,"name").equals("cover"))coverId=attr(a,"content");
            else if(tag.equals("title")||tag.equals("creator")){capture=tag;meta.setLength(0);}
        }
        @Override public void characters(char[] c,int i,int n){if(!capture.isEmpty()&&meta.length()<512)meta.append(c,i,Math.min(512,n));}
        @Override public void endElement(String ns,String local,String q){
            if(local.equals(capture)){
                if(local.equals("title")&&title.isEmpty())title=caption(meta.toString());
                if(local.equals("creator")&&author.isEmpty())author=caption(meta.toString());
                capture="";
            }
        }
    }
    final class Contents extends DefaultHandler {
        final String source;
        final Map<String,String> labels=new LinkedHashMap<>();
        String href="",label="";boolean taking;
        final StringBuilder words=new StringBuilder();
        Contents(String path){source=path;}
        void add(String url){
            String key=resolve(source,url);int i=url.indexOf('#');
            if(i>=0)key+=url.substring(i);
            if(!key.isEmpty()&&!label.isEmpty()&&labels.size()<MAX_CHAPTERS)labels.putIfAbsent(key,label);
        }
        @Override public void startElement(String ns,String local,String q,Attributes a){
            if(local.equals("a")||local.equals("text")){taking=true;href=attr(a,"href");words.setLength(0);}
            if(local.equals("content"))add(attr(a,"src"));
        }
        @Override public void characters(char[] c,int i,int n){if(taking&&words.length()<128)words.append(c,i,Math.min(n,128));}
        @Override public void endElement(String ns,String local,String q){
            if(local.equals("a")||local.equals("text")){taking=false;label=caption(words.toString());if(!href.isEmpty())add(href);}
        }
    }
    final class Body extends DefaultHandler {
        final String file;
        final Contents toc;
        final ZipFile zip;
        boolean inside,heading;
        int muted,depth,bold,em;
        final StringBuilder header=new StringBuilder();
        Body(ZipFile zip,String path,Contents toc){this.zip=zip;this.file=path;this.toc=toc;}
        void emit(String t,int style)throws SAXException{
            try{append(t,style);}catch(IOException ex){throw new SAXException(ex);}
        }
        void line()throws SAXException{
            if(buffer.length()>0&&buffer.charAt(buffer.length()-1)!='\n')emit("\n",0);
        }
        @Override public void startElement(String ns,String local,String q,Attributes a)throws SAXException{
            String name=tag(local);
            require(++depth<=128,"EPUB 文档层级过深");
            if(muted>0){muted++;return;}
            if(name.equals("body"))inside=true;
            if(!inside)return;
            if(name.matches("script|style|iframe|form|object|audio|video|noscript|template|canvas")||a.getValue("hidden")!=null){muted=1;return;}
            String id=attr(a,"id");
            if(!id.isEmpty()&&toc.labels.containsKey(file+"#"+id)){
                try{start(toc.labels.get(file+"#"+id));}catch(IOException ex){throw new SAXException(ex);}
            }
            if(name.matches("p|div|li|section|blockquote|h[1-6]"))line();
            if(name.matches("h[1-6]")){heading=true;header.setLength(0);}
            if(name.equals("b")||name.equals("strong"))bold++;
            if(name.equals("em")||name.equals("i"))em++;
            if(name.equals("br"))emit("\n",0);
            if(name.equals("img")||name.equals("image")){
                String path=resolve(file,attr(a,name.equals("img")?"src":"href"));
                if(raster(path)&&zip.getEntry(path)!=null&&pictures.size()<4096){
                    line();pictures.add(path);emit("\ufffc",100+pictures.size()-1);line();
                }else if(!attr(a,"alt").isEmpty())emit(attr(a,"alt"),0);
            }
        }
        @Override public void characters(char[] c,int i,int n)throws SAXException{
            if(!inside||muted>0)return;
            String value=new String(c,i,n).replaceAll("[\\r\\t\\n ]+"," ");
            if(heading&&header.length()<160)header.append(value,0,Math.min(value.length(),160));
            if(buffer.length()==0||Character.isWhitespace(buffer.charAt(buffer.length()-1))){
                if(value.startsWith(" "))value=value.substring(1);
            }
            emit(value,heading?3:bold>0?1:em>0?2:0);
        }
        @Override public void endElement(String ns,String local,String q)throws SAXException{
            depth--;
            if(muted>0){muted--;return;}
            String name=tag(local);
            if(name.equals("body"))inside=false;
            if(!inside)return;
            if(name.equals("b")||name.equals("strong"))bold--;
            if(name.equals("em")||name.equals("i"))em--;
            if(name.matches("h[1-6]")){
                heading=false;
                String h=caption(header.toString());
                if(!h.isEmpty()&&chapter.name.startsWith("分节 "))chapter.name=h;
            }
            if(name.matches("p|div|li|section|blockquote|h[1-6]|tr"))line();
        }
    }
    static boolean raster(String path){return path!=null&&path.toLowerCase(Locale.ROOT).matches(".+\\.(png|jpe?g|webp|gif)");}
    byte[] image(int which)throws IOException{
        String path=which==-1?cover:(which>=0&&which<pictures.size()?pictures.get(which):"");
        require(archive!=null&&raster(path),"插图不可用");
        try(ZipFile zip=new ZipFile(archive)){return data(zip,path,8<<20);}
    }
    private void epub(File dir,InputStream source)throws Exception{
        archive=File.createTempFile("pfbook-",".epub",dir);
        try(FileOutputStream file=new FileOutputStream(archive)){copy(source,file,160<<20);}
        try(ZipFile zip=new ZipFile(archive)){
            require(zip.size()<=24000,"EPUB 包含过多文件");
            PackageInfo opf=new PackageInfo();
            parse(zip,"META-INF/container.xml",opf);
            require(!opf.opf.isEmpty(),"EPUB 缺少书籍清单");
            parse(zip,opf.opf,opf);
            title=opf.title;author=opf.author;encoding="EPUB";
            String path=opf.manifest.get(opf.coverId);if(raster(path))cover=path;
            Contents toc=new Contents(opf.nav.isEmpty()?opf.ncx:opf.nav);
            if(!toc.source.isEmpty()&&zip.getEntry(toc.source)!=null)
                try{parse(zip,toc.source,toc);}catch(SAXException badNav){toc.labels.clear();}
            if(toc.labels.isEmpty()&&!opf.ncx.isEmpty()&&!opf.ncx.equals(toc.source)&&zip.getEntry(opf.ncx)!=null){
                toc=new Contents(opf.ncx);
                try{parse(zip,toc.source,toc);}catch(SAXException badNav){toc.labels.clear();}
            }
            for(String id:opf.spine){
                String file=opf.manifest.get(id);
                if(file==null||!opf.types.get(id).matches("application/xhtml\\+xml|text/html"))continue;
                start(toc.labels.getOrDefault(file,"分节 "+(chapters.size()+1)));
                parse(zip,file,new Body(zip,file,toc));
            }
        }catch(ZipException|SAXException invalid){throw new IllegalArgumentException("EPUB 损坏、受保护或正文格式不支持");}
    }
}
