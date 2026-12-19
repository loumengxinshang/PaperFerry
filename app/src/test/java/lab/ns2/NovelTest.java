package lab.ns2;

import java.io.*;
import java.nio.charset.Charset;
import java.nio.file.Files;
import java.util.*;
import java.util.zip.*;
import org.json.JSONObject;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import static java.nio.charset.StandardCharsets.UTF_8;
import static lab.ns2.Catalog.*;
import static lab.ns2.Reading.*;
import static lab.ns2.Records.obj;
import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
@Config(sdk=35)
public class NovelTest {
    final File root;
    final Library db;
    final Volume v;
    int opens;
    static final String BODY="第一章 河流\n天空的云朵随着暖风轻轻飘过。\n第二章 大海\n"+String.join("",Collections.nCopies(5000,"一朵云☁🌤"));
    public NovelTest()throws Exception{
        root=Files.createTempDirectory("ferry-book").toFile();
        db=new Library(root,new Engine(){
            public Document open(Volume vol){throw new AssertionError();}
            public byte[] jpeg(Volume vol,Render r){throw new AssertionError();}
            public InputStream text(Volume vol){opens++;return bytes(BODY);}
        });
        db.update(new ImportTest.Files("云.txt","云.epub","图/01.pdf").scan("书库",AUTO,db.index));
        Volume found=null;
        for(Volume vol:db.index.volumes.values())if(vol.entry(1).ext.equals("txt"))found=vol;
        v=Objects.requireNonNull(found);
    }
    static ByteArrayInputStream bytes(String text){return new ByteArrayInputStream(text.getBytes(UTF_8));}
    @Test public void mixedCatalogAndTextMode(){
        assertEquals(3,db.index.books.size());
        assertTrue(v.edition.book.novel);
        assertEquals("TXT",v.edition.name);
        int novels=0;for(Book b:db.index.books.values())if(b.novel)novels++;
        assertEquals(2,novels);
        assertEquals(3,db.view(false).optJSONArray("books").length());
    }
    @Test public void encodingHeadingsAndLongParagraph()throws Exception{
        String s="第一章 这是我的书\n他在这里看书，今天是个好日子。";
        for(String k:Arrays.asList("UTF-8","UTF-16LE","UTF-16BE","GB18030")){
            String src=k.startsWith("UTF-")?"\ufeff"+s:s;
            try(Novel n=Novel.build(root,new ByteArrayInputStream(src.getBytes(k)),false,"自动")){
                assertEquals(k,n.encoding);assertEquals(s,n.block(0).getString("text"));
            }
        }
        String trad="第一章 這是我的書";
        try(Novel n=Novel.build(root,new ByteArrayInputStream(trad.getBytes(Charset.forName("Big5"))),false,"Big5")){
            assertEquals(trad,n.chapters.get(0).name);
        }
        try(Novel n=Novel.build(root,bytes("\r\n"+BODY.replace("\n","\r\n")),false,"自动")){
            assertEquals(2,n.chapters.size());assertTrue(n.parts.size()>3);
            StringBuilder joined=new StringBuilder();
            for(int i=0;i<n.parts.size();i++){
                Novel.Part p=n.parts.get(i);
                assertTrue(p.size<=Novel.BLOCK);assertEquals(i,n.locate(p.chapter,p.start+p.size-1));
                joined.append(n.block(i).getString("text"));
            }
            assertEquals(BODY,joined.toString());
        }
        assertThrows(IllegalArgumentException.class,()->Novel.build(root,bytes(""),false,"自动"));
    }
    static void add(ZipOutputStream z,String path,String content)throws Exception{
        z.putNextEntry(new ZipEntry(path));z.write(content.getBytes(UTF_8));z.closeEntry();
    }
    static InputStream epub(boolean ncx,String chapter)throws Exception{
        ByteArrayOutputStream out=new ByteArrayOutputStream();
        try(ZipOutputStream z=new ZipOutputStream(out)){
            add(z,"META-INF/container.xml","<container><rootfile full-path='O/book.opf'/></container>");
            add(z,"O/book.opf","<package><metadata><title>书名</title><creator>作者</creator></metadata><manifest>"+
                "<item id='a' href='a.xhtml' media-type='application/xhtml+xml'/><item id='b' href='b.xhtml' media-type='application/xhtml+xml'/>"+
                "<item id='cover' href='../i.jpg' properties='cover-image' media-type='image/jpeg'/>"+
                "<item id='nav' href='dir.xml' "+(ncx?"media-type='application/x-dtbncx+xml'":"properties='nav' media-type='application/xhtml+xml'")+
                "/></manifest><spine><itemref idref='b'/><itemref idref='a'/></spine></package>");
            add(z,"O/dir.xml",ncx?"<ncx><navMap><navPoint><navLabel><text>引言</text></navLabel><content src='b.xhtml'/></navPoint></navMap></ncx>":
                "<html><nav><a href='b.xhtml'>引言</a><a href='a.xhtml#end'>结语</a></nav></html>");
            add(z,"O/b.xhtml","<!DOCTYPE html><html><body><p><strong>前言</strong></p><script>bad</script>"+
                "<img src='../i.jpg'/><img src='https://example.invalid/hidden.png'/></body></html>");
            add(z,"O/a.xhtml",chapter);add(z,"i.jpg","picture");
        }
        return new ByteArrayInputStream(out.toByteArray());
    }
    @Test public void epubSpineNavNcxAndInertText()throws Exception{
        for(boolean ncx:new boolean[]{true,false}){
            String body="<html><body><h1>正文</h1><p>一</p><p id='end'>二</p></body></html>";
            try(Novel n=Novel.build(root,epub(ncx,body),true,"自动")){
                assertEquals("书名",n.title);assertEquals("作者",n.author);
                assertEquals(ncx?2:3,n.chapters.size());
                assertEquals("引言",n.chapters.get(0).name);assertEquals("正文",n.chapters.get(1).name);
                assertEquals(1,n.pictures.size());assertArrayEquals(n.image(-1),n.image(0));
                assertEquals(2,n.block(0).getJSONArray("marks").length());
                assertFalse(n.block(0).getString("text").contains("bad"));
                if(!ncx)assertEquals("结语",n.toc(2).getJSONObject(0).getString("name"));
            }
        }
    }
    @Test public void invalidBookIsClosedAndCannotReferOutsideArchive()throws Exception{
        assertEquals("",Novel.resolve("o/p","../../abc"));
        assertEquals("",Novel.resolve("o/p","file:///abc"));
        assertEquals("",Novel.resolve("o/p","//example.invalid"));
        assertEquals("",Novel.resolve("o/p","%2e%2e/%2e%2e/abc"));
        assertThrows(Exception.class,()->Novel.build(root,bytes("invalid"),true,"自动"));
        assertThrows(Exception.class,()->Novel.build(root,epub(false,"<!DOCTYPE html [<!ENTITY e 'x'>]><body>&e;</body>"),true,"自动"));
        assertEquals(0,Objects.requireNonNull(root.list((f,s)->s.startsWith("pfbody-")||s.startsWith("pfbook-"))).length);
    }
    JSONObject open(Fiction.Session s)throws Exception{return s.request(obj("job","open","vol",v.id));}
    JSONObject save(Fiction.Session s,JSONObject init,int block,int offset,long rev)throws Exception{
        return s.request(obj("job","save","token",init.get("token"),"part",block,"offset",offset,"base",rev));
    }
    @Test public void twoDevicesNoEchoStaleWriteAndBackup()throws Exception{
        try(Fiction.Session a=db.novels.new Session("phone");Fiction.Session b=db.novels.new Session("ns")){
            JSONObject phone=open(a),r=save(a,phone,2,13254,0);
            long rev=r.getLong("rev");assertTrue(rev>0);
            JSONObject ns=open(b);assertEquals(1,opens);assertEquals(2,ns.getInt("part"));assertEquals(13254,ns.getInt("offset"));
            assertTrue(save(b,ns,2,13254,rev).getBoolean("unchanged"));
            assertEquals(rev,db.revision(v.edition.book.id));
            JSONObject next=save(a,phone,2,13331,rev);
            assertTrue(save(b,ns,2,13451,rev).getBoolean("conflict"));
            assertEquals(13331,db.last(v.edition.book.id).getInt("offset"));
            assertThrows(IllegalArgumentException.class,()->save(b,ns,0,30000,next.optLong("rev")));
            JSONObject backup=db.backup(false);db.verifyFiles(backup);
            save(a,phone,0,4,next.getLong("rev"));db.restore(backup,false,true);
            assertEquals(13331,open(b).getInt("offset"));
            assertThrows(IllegalArgumentException.class,()->b.request(obj("job","toc","token",ns.optString("token"))));
        }
        assertEquals(0,Objects.requireNonNull(new File(root,"novel-session").list()).length);
    }
    @Test public void deviceTypographyAndDisabledPreload()throws Exception{
        db.aheadMode=0;
        try(Fiction.Session a=db.novels.new Session("phone");Fiction.Session b=db.novels.new Session("ns")){
            JSONObject phone=open(a);assertFalse(phone.getBoolean("prefetch"));open(b);assertEquals(1,opens);
            a.request(obj("job","style","token",phone.getString("token"),"prefs",obj("size",29,"theme",2)));
            assertFalse(open(b).getJSONObject("prefs").has("size"));
            JSONObject backup=db.backup(true);db.novelStyle("phone",obj("size",17));db.restore(backup,true,true);
            assertEquals(29,open(a).getJSONObject("prefs").getInt("size"));
            assertThrows(IllegalArgumentException.class,()->Fiction.style(obj("size",9999)));
        }
    }
}
