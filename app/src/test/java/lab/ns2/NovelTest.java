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
    @Test public void pagedGridAndScrollSettingsAreIndependent()throws Exception{
        JSONObject both=Fiction.style(obj("paragraph",19,"top",6,"bottom",9,"rowSpace",0,"pageMargin",3));
        assertEquals(19,both.getInt("paragraph"));assertEquals(6,both.getInt("top"));
        assertEquals(9,both.getInt("bottom"));assertEquals(0,both.getInt("rowSpace"));
        assertEquals(3,both.getInt("pageMargin"));
        assertFalse(Fiction.style(obj("top",8)).has("pageMargin"));
        assertThrows(IllegalArgumentException.class,()->Fiction.style(obj("rowSpace",9)));
        assertThrows(IllegalArgumentException.class,()->Fiction.style(obj("pageMargin",16)));
    }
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
    @Test public void leftShrinksRightEnlargesOnUpgradeAndReset()throws Exception{
        String[] labels=CHOICES.get("zoomOrder");
        assertEquals("左缩小·右放大",labels[db.prefs("ns","").getInt("zoomOrder")]);
        JSONObject old=db.backup(true);
        old.getJSONObject("ns").put("shoulders",1).put("zoomOrder",0).put("stripZoom",80);
        db.restore(old,true,true);
        assertEquals(1,db.prefs("ns","").getInt("zoomOrder"));
        assertEquals(80,db.prefs("ns","").getInt("stripZoom"));
        assertEquals(0,old.getJSONObject("ns").getInt("zoomOrder"));
        db.settings("ns","",obj("zoomOrder",0),false);
        JSONObject reversed=db.backup(true);
        Library reopened=new Library(root,db.engine);
        assertEquals("左放大·右缩小",labels[reopened.prefs("ns","").getInt("zoomOrder")]);
        reopened.settings("ns","",obj(),true);
        assertEquals(1,reopened.prefs("ns","").getInt("zoomOrder"));
        reopened.restore(reversed,true,true);
        assertEquals(0,reopened.prefs("ns","").getInt("zoomOrder"));
        File shelf=new File(root,"shelf.json");
        JSONObject legacy=new JSONObject(new String(Files.readAllBytes(shelf.toPath()),UTF_8));
        legacy.remove("zoomOrderVersion");
        Files.write(shelf.toPath(),legacy.toString().getBytes(UTF_8));
        Library upgraded=new Library(root,db.engine);
        assertEquals(1,upgraded.prefs("ns","").getInt("zoomOrder"));
        assertEquals(80,upgraded.prefs("ns","").getInt("stripZoom"));
    }
    @Test public void continuousZoomAndNewShouldersAreNSOnly()throws Exception{
        String id=v.edition.book.id;
        long rev=db.revision(id);
        assertEquals(1,db.prefs("ns","").getInt("shoulders"));
        assertEquals(100,db.prefs("ns",id).getInt("stripZoom"));
        db.settings("ns","",obj("stripZoom",90,"zoomOrder",1,"shoulders",2),false);
        db.settings("ns",id,obj("stripZoom",55),false);
        assertEquals(55,db.prefs("ns",id).getInt("stripZoom"));
        assertThrows(IllegalArgumentException.class,()->db.settings("phone",id,obj("stripZoom",90),false));
        assertThrows(IllegalArgumentException.class,()->db.settings("ns",id,obj("shoulders",2),false));
        assertThrows(IllegalArgumentException.class,()->db.settings("ns",id,obj("stripZoom",49),false));
        db.inherit("ns",id,"stripZoom");
        assertEquals(90,db.prefs("ns",id).getInt("stripZoom"));
        assertEquals(rev,db.revision(id));
    }
    @Test public void controllerMappingRoundTripKeepsSystemButtonsReserved()throws Exception{
        Records store=new Records(root);
        JSONObject keys=obj();
        for(String name:"L R ZL ZR Up Right Down Left A B X Y Plus Minus L3 R3 StickLeft StickRight StickUp StickDown Other".split(" "))
            keys.put(name,obj("key","","pad","","action","none","confirmed",false));
        keys.put("L",obj("key","","pad","b4","action","in","confirmed",true));
        keys.put("A",obj("key","k65","pad","b0","action","next","confirmed",true));
        keys.put("Other",obj("key","k89","pad","b3","action","next","confirmed",true));
        JSONObject settings=obj("device","cf05","repeat",true,"delay",500,"interval",250,"keys",keys);
        store.settings(settings);
        JSONObject saved=new Records(root).settings().getJSONObject("keys");
        assertEquals("in",saved.getJSONObject("L").getString("action"));
        assertTrue(saved.getJSONObject("L").getBoolean("confirmed"));
        for(String name:new String[]{"A","B","X","Y"}){
            assertEquals("none",saved.getJSONObject(name).getString("action"));
            assertFalse(saved.getJSONObject(name).getBoolean("confirmed"));
        }
        assertEquals("",saved.getJSONObject("Other").getString("key"));
        assertEquals("",saved.getJSONObject("Other").getString("pad"));
        keys.getJSONObject("R").put("pad","b4");
        assertThrows(LabServer.Bad.class,()->store.settings(settings));
        assertEquals("in",store.settings().getJSONObject("keys").getJSONObject("L").getString("action"));
    }
    @Test public void readingControlsPersistIndependentlyWithBoundedRanges()throws Exception{
        JSONObject settings=Fiction.style(obj("hand",2,"turnAxis",2,"textRate",0,"volumeRate",2,
                "volumeReverse",1,"orientation",2,"autoSeconds",75,"quiet",1,"dark",1,"marginRight",12,
                "outerSplit",1,"fastSkip",2,"autoClock",0,"autoRunning",1));
        db.novelStyle("phone",settings);
        JSONObject result=db.novelStyle("phone");
        assertEquals(75,result.getInt("autoSeconds"));
        assertFalse(result.has("autoRunning"));
        assertEquals(1,result.getInt("dark"));
        assertEquals(12,result.getInt("marginRight"));
        assertFalse(db.novelStyle("ns").has("hand"));
        for(String key:new String[]{"hand","orientation","turnAxis","textRate","volumeRate","fastSkip"})
            assertThrows(IllegalArgumentException.class,()->Fiction.style(obj(key,3)));
        assertThrows(IllegalArgumentException.class,()->Fiction.style(obj("autoSeconds",2)));
        assertThrows(IllegalArgumentException.class,()->Fiction.style(obj("autoSeconds",301)));
    }
    @Test public void profileBackupSeparatesDevicesAndRejectsGlobalSettings()throws Exception{
        JSONObject portrait=obj("size",27,"margin",5,"marginRight",7,"outerSplit",1,"motion",1,"columns",1);
        JSONObject landscape=obj("size",34,"columns",2,"leading",165,"pageMargin",4,"motion",2);
        JSONObject style=Fiction.style(obj("portrait",portrait,"landscape",landscape,"rotation",2));
        db.novelStyle("ns",style);
        db.novelStyle("phone",Fiction.style(obj("portrait",obj("size",22))));
        JSONObject backup=db.backup(true);
        db.novelStyle("ns",obj());db.restore(backup,true,true);
        JSONObject saved=db.novelStyle("ns");
        assertEquals(27,saved.getJSONObject("portrait").getInt("size"));
        assertEquals(165,saved.getJSONObject("landscape").getInt("leading"));
        assertEquals(22,db.novelStyle("phone").getJSONObject("portrait").getInt("size"));
        assertFalse(Fiction.style(obj("columns",2)).has("portrait"));
        for(String bad:Arrays.asList("rotation","inset","orientation","night","portrait","volume"))
            assertThrows(IllegalArgumentException.class,()->Fiction.style(obj("portrait",obj(bad,1))));
        assertThrows(IllegalArgumentException.class,()->Fiction.style(obj("landscape",obj("size",100))));
        assertThrows(IllegalArgumentException.class,()->Fiction.style(obj("portrait","bad")));
    }
    @Test public void checkpointRecoversExactOffsetAndCanBeUndoneAfterRestart()throws Exception{
        String id=v.edition.book.id;
        try(Fiction.Session a=db.novels.new Session("phone");Fiction.Session b=db.novels.new Session("ns")){
            JSONObject phone=open(a);
            long first=save(a,phone,2,13254,0).getLong("rev");
            JSONObject ns=open(b);
            assertTrue(save(b,ns,2,13254,first).getBoolean("unchanged"));
            assertTrue(db.checkpoints(id).isEmpty());
            long base=save(b,ns,0,1,first).getLong("rev");
            assertEquals(1,db.checkpoints(id).size());
            assertEquals("phone",db.checkpoints(id).get(0).getString("device"));
            assertFalse(db.backup(false).toString().contains("checkpoints"));
            assertFalse(db.backup(true).toString().contains("checkpoints"));
            db.recoverPosition(id,base,first);
            assertEquals(13254,db.last(id).getInt("offset"));
            assertTrue(save(b,ns,0,3,base).getBoolean("conflict"));
            assertEquals(13254,open(a).getInt("offset"));
            assertThrows(IllegalArgumentException.class,()->db.recoverPosition(id,base,first));
            assertEquals("ns",db.checkpoints(id).get(0).getString("device"));
            assertEquals(base,db.checkpoints(id).get(0).getLong("rev"));
            assertEquals(13254,db.last(id).getInt("offset"));
        }
        Library reopened=new Library(root,db.engine);
        assertEquals(1,reopened.checkpoints(id).size());
        reopened.recoverPosition(id,reopened.revision(id),reopened.checkpoints(id).get(0).getLong("rev"));
        assertEquals(1,reopened.last(id).getInt("offset"));
        assertEquals(13254,reopened.checkpoints(id).get(0).getInt("offset"));
        reopened.change(Collections.singletonList(id),"history",true);
        assertTrue(reopened.checkpoints(id).isEmpty());
        assertEquals(1,reopened.position(reopened.anyVolume(v.id)).getInt("offset"));
    }
    @Test public void scrollingDoesNotDisplaceJumpOriginOrRecordFailedWrites()throws Exception{
        String id=v.edition.book.id;
        try(Fiction.Session a=db.novels.new Session("ns")){
            JSONObject open=open(a);
            save(a,open,2,13254,0);
            long before=save(a,open,2,13314,db.revision(id)).getLong("rev");
            a.request(obj("job","save","token",open.get("token"),"part",2,"offset",13550,"base",before,"jump",true));
            for(int i=1;i<=16;i++)save(a,open,2,13550+i,db.revision(id));
            assertEquals(13565,db.checkpoints(id).get(0).getInt("offset"));
            assertTrue(db.checkpoints(id).stream().anyMatch(p->p.optLong("rev")==before));
            int count=db.checkpoints(id).size();assertTrue(count<=4);
            assertTrue(save(a,open,2,13900,before).getBoolean("conflict"));
            assertEquals(count,db.checkpoints(id).size());
            assertThrows(IllegalArgumentException.class,()->db.recoverPosition(id,db.revision(id),-1));
            assertEquals(13566,db.last(id).getInt("offset"));
        }
    }
    @Test public void novelRotationIsLocalToEachReaderAndSurvivesRestore()throws Exception{
        assertFalse(Fiction.style(obj("orientation",1)).has("rotation"));
        assertEquals(0,Fiction.style(obj("rotation",0)).getInt("rotation"));
        assertThrows(IllegalArgumentException.class,()->Fiction.style(obj("rotation",-1)));
        assertThrows(IllegalArgumentException.class,()->Fiction.style(obj("rotation",3)));
        db.novelStyle("phone",Fiction.style(obj("rotation",1,"orientation",2)));
        db.novelStyle("ns",Fiction.style(obj("rotation",2)));
        JSONObject snapshot=db.backup(true);
        db.novelStyle("phone",Fiction.style(obj("rotation",0)));
        db.restore(snapshot,true,true);
        assertEquals(1,db.novelStyle("phone").getInt("rotation"));
        assertEquals(2,db.novelStyle("phone").getInt("orientation"));
        assertEquals(2,db.novelStyle("ns").getInt("rotation"));
        assertEquals(0,db.prefs("ns","").getInt("rotation"));
        assertEquals(0,db.prefs("phone","").getInt("rotation"));
    }
    @Test public void independentNovelDisplayOptions()throws Exception{
        JSONObject settings=Fiction.style(obj("size",32,"nightFollow",0,"remaining",1,"vertical",0,
                "inkVersion",1,"swipeLight",1,"animation",2,"lite",0));
        db.novelStyle("ns",settings);
        assertEquals(2,db.novelStyle("ns").getInt("animation"));
        assertFalse(db.novelStyle("phone").has("remaining"));
        assertThrows(IllegalArgumentException.class,()->Fiction.style(obj("animation",3)));
        assertThrows(IllegalArgumentException.class,()->Fiction.style(obj("swipeLight",-1)));
    }
    @Test public void removedNovelAndBookmarksRestoreWithoutReopeningIt()throws Exception{
        String id=v.edition.book.id;
        try(Fiction.Session phone=db.novels.new Session("phone")){
            JSONObject init=open(phone);
            save(phone,init,2,13254,0);
            assertTrue(phone.request(obj("job","bookmark","chapter",1,"offset",13254,
                "token",init.get("token"),"add",true)).getBoolean("added"));
        }
        db.change(id,"removed",true);
        JSONObject backup=db.backup(false,true);
        assertFalse(db.backup(false,false).getJSONObject("books").has(id));
        db.verifyFiles(backup);db.restore(backup,false,false);
        db.change(id,"removed",false);
        db.restore(backup,false,true);
        assertFalse(db.enabled(id));
        assertEquals(13254,db.last(id).getInt("offset"));
        assertEquals(1,db.record(id).getJSONArray("novelMarks").length());
    }
    @Test public void novelBookmarksAreIndependentAndPortable()throws Exception{
        try(Fiction.Session phone=db.novels.new Session("phone");Fiction.Session ns=db.novels.new Session("ns")){
            JSONObject init=open(phone),peer=open(ns);
            long rev=save(phone,init,2,13254,0).getLong("rev");
            JSONObject old=db.backup(false);
            JSONObject req=obj("job","bookmark","chapter",1,"offset",13254,"token",init.get("token"),"add",true);
            assertTrue(phone.request(req).getBoolean("added"));
            assertEquals(1,phone.request(req).getJSONArray("marks").length());
            JSONObject pins=ns.request(obj("job","marks","token",peer.get("token")));
            assertEquals(13254,pins.getJSONArray("marks").getJSONObject(0).getInt("offset"));
            assertFalse(pins.getJSONArray("marks").getJSONObject(0).has("excerpt"));
            JSONObject peek=ns.request(obj("job","marks","preview",true,"token",peer.get("token")));
            String excerpt=peek.getJSONArray("marks").getJSONObject(0).getString("excerpt");
            assertTrue(excerpt.length()>0&&excerpt.length()<=64);
            assertFalse(db.backup(false).toString().contains("excerpt"));
            assertEquals(rev,db.revision(v.edition.book.id));
            JSONObject backup=db.backup(false);db.verifyFiles(backup);
            db.restore(old,false,true);
            assertEquals(1,open(ns).getJSONArray("marks").length());
            req.put("add",false);assertFalse(phone.request(req).getBoolean("added"));
            assertEquals(0,open(ns).getJSONArray("marks").length());
            db.restore(backup,false,true);assertEquals(1,open(ns).getJSONArray("marks").length());
            req.put("offset",10000000);
            assertThrows(IllegalArgumentException.class,()->phone.request(req));
            backup.getJSONObject("books").getJSONObject(v.edition.book.id).getJSONArray("novelMarks")
                .getJSONObject(0).put("chapter",999);
            assertThrows(IllegalArgumentException.class,()->db.verifyFiles(backup));
        }
    }
    @Test public void seekPreviewAndFontLockNeverWriteProgress()throws Exception{
        try(Fiction.Session ns=db.novels.new Session("ns")){
            JSONObject meta=open(ns);
            int target=BODY.indexOf("第二章")+13254;
            JSONObject req=obj("job","position","absolute",target,"token",meta.get("token"));
            JSONObject p=ns.request(req);
            assertEquals(1,p.getInt("chapter"));assertEquals(13254,p.getInt("offset"));assertEquals(2,p.getInt("part"));
            assertEquals(0,db.revision(v.edition.book.id));
            assertThrows(IllegalArgumentException.class,()->ns.request(req.put("absolute",BODY.length())));
            JSONObject style=Fiction.style(obj("font",2,"leading",165,"size",12,"theme",5,"header",0,"inset",96,"light",70));
            assertEquals(0,style.getInt("font"));assertEquals(165,style.getInt("leading"));
            assertThrows(IllegalArgumentException.class,()->Fiction.style(obj("inset",200)));
        }
    }
    @Test public void cacheSurvivesCloseAndRejectsDamagedIndex()throws Exception{
        try(Fiction.Session phone=db.novels.new Session("phone")){open(phone);}
        File[] indexes=new File(root,"novel-index").listFiles((f,s)->s.endsWith(".idx"));
        assertNotNull(indexes);assertEquals(1,indexes.length);
        File index=indexes[0],body=new File(index.getPath().replace(".idx",".bin"));
        assertTrue(body.setLastModified(60000));long old=body.lastModified();
        Library fresh=new Library(root,db.engine);
        try(Fiction.Session ns=fresh.novels.new Session("ns")){
            JSONObject meta=open(ns);
            assertEquals(2,meta.getInt("chapters"));
            assertEquals(old,body.lastModified());
            assertTrue(ns.request(obj("job","block","token",meta.get("token"),"part",2)).getBoolean("continued"));
        }
        try(FileOutputStream stream=new FileOutputStream(index)){stream.write(3);}
        try(Fiction.Session ns=fresh.novels.new Session("ns")){
            assertEquals(2,open(ns).getInt("chapters"));
            assertTrue(index.length()>8);assertNotEquals(old,body.lastModified());
        }
        assertEquals(3,opens);
    }
    @Test public void virtualDirectoryExposesVolumeHeadersAndPosition()throws Exception{
        StringBuilder text=new StringBuilder("第一卷 旅途\n");
        for(int i=1;i<=1500;i++){
            if(i==1001)text.append("第二卷 回程\n");
            text.append("第").append(i).append("章 雨\n湖面\n");
        }
        try(Novel n=Novel.build(root,bytes(text.toString()),false,"自动")){
            assertEquals(1502,n.chapters.size());
            assertEquals(2,n.volumes().length());
            assertEquals(1001,n.volumes().getInt(1));
            assertEquals(60,n.toc(1000).length());
            assertEquals("第1500章 雨",n.position(n.length-1).getString("title"));
        }
    }
}
