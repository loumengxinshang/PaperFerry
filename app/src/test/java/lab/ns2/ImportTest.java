package lab.ns2;

import android.app.Activity;
import android.content.*;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.net.Uri;
import android.os.Looper;
import android.provider.DocumentsContract;
import android.view.*;
import android.widget.TextView;
import java.util.*;
import java.util.function.BooleanSupplier;
import org.json.JSONObject;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.*;
import org.robolectric.annotation.*;
import org.robolectric.shadows.ShadowContentResolver;
import static lab.ns2.Catalog.*;
import static org.junit.Assert.*;
import static org.robolectric.Shadows.shadowOf;

@RunWith(RobolectricTestRunner.class)
@Config(sdk=35)
@LooperMode(LooperMode.Mode.PAUSED)
public class ImportTest {
    static final String AUTH="lab.ns2.test.documents", ROOT="primary:Download/Shelf";

    // Robolectric swaps the Application per test. Do not reuse a previous
    // test's process singleton with its old grants and already populated shelf.
    @org.junit.Before public void isolateStore(){
        org.robolectric.util.ReflectionHelpers.setStaticField(PhoneStore.class,"shared",null);
    }
    public static class Folder extends ContentProvider {
        @Override public boolean onCreate(){return true;}
        @Override public String getType(Uri u){return null;}
        @Override public Cursor query(Uri u,String[] columns,String where,String[] args,String sort){
            assertEquals(ROOT,DocumentsContract.getDocumentId(u));
            MatrixCursor c=new MatrixCursor(columns);
            if("children".equals(u.getLastPathSegment())){
                c.addRow(new Object[]{ROOT+"/wind.txt","wind.txt","text/plain",100,1});
            }else c.addRow(new Object[]{ROOT,"Shelf",DocumentsContract.Document.MIME_TYPE_DIR,null,null});
            return c;
        }
        @Override public int update(Uri u,ContentValues v,String s,String[] args){throw new AssertionError();}
        @Override public int delete(Uri u,String s,String[] args){throw new AssertionError();}
        @Override public Uri insert(Uri u,ContentValues v){throw new AssertionError();}
    }
    static View find(View v,String label){
        if(label.contentEquals(Objects.toString(v.getContentDescription(),""))||
                v instanceof TextView&&label.contentEquals(((TextView)v).getText()))return v;
        if(v instanceof ViewGroup){
            ViewGroup group=(ViewGroup)v;
            for(int i=0;i<group.getChildCount();i++){
                View match=find(group.getChildAt(i),label);
                if(match!=null)return match;
            }
        }
        return null;
    }
    static void await(BooleanSupplier ready)throws Exception{
        for(int i=0;i<500;i++){
            shadowOf(Looper.getMainLooper()).idle();
            if(ready.getAsBoolean())return;
            Thread.sleep(10);
        }
        fail("No response from the library worker");
    }
    @Test public void plusOpensSystemPickerAndImportsReadOnly()throws Exception{
        Folder tree=Robolectric.buildContentProvider(Folder.class).create(AUTH).get();
        ShadowContentResolver.registerProviderInternal(AUTH,tree);
        try(org.robolectric.android.controller.ActivityController<MainActivity> c=Robolectric.buildActivity(MainActivity.class).setup()){
            MainActivity a=c.get();
            Studio s=a.studio;
            await(()->s.ready);
            Uri uri=DocumentsContract.buildTreeDocumentUri(AUTH,ROOT);
            for(String page:new String[]{"home","library","sources"}){
                s.tab(page);
                View button=find(s.content,"导入文件夹");
                assertNotNull(button);
                assertTrue(button.performClick());
                Intent picker=shadowOf(a).getNextStartedActivityForResult().intent;
                assertEquals(Intent.ACTION_OPEN_DOCUMENT_TREE,picker.getAction());
                assertEquals(Intent.FLAG_GRANT_READ_URI_PERMISSION|Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION,picker.getFlags());
                assertEquals(AUTO,s.importMode);
                a.onActivityResult(31,Activity.RESULT_CANCELED,null);
                assertEquals(page,s.page);
                assertTrue(s.lib.index.sources.isEmpty());
            }
            s.tab("home");
            find(s.content,"导入文件夹").performClick();
            a.onActivityResult(31,Activity.RESULT_OK,new Intent().setData(uri));
            await(()->!s.store.scanning.get()&&!s.loading&&!s.books.isEmpty());
            assertEquals("home",s.page);
            assertEquals(1,s.books.size());
            assertTrue(s.books.get(0).getBoolean("novel"));
            assertEquals(AUTO,s.lib.index.sources.get(0).mode);
            assertTrue(s.store.granted(uri));
        }
    }

    public static class NovelFolder extends Folder {
        static final String ID=ROOT+"/Book.EPUB";
        @Override public Cursor query(Uri uri,String[] columns,String where,String[] args,String sort){
            String doc=DocumentsContract.getDocumentId(uri);
            String[] defaults={"document_id","_display_name","mime_type","_size","last_modified"};
            MatrixCursor c=new MatrixCursor(columns==null?defaults:columns);
            if(ROOT.equals(doc)&&!"children".equals(uri.getLastPathSegment()))
                c.addRow(new Object[]{ROOT,"Shelf",DocumentsContract.Document.MIME_TYPE_DIR,null,null});
            else{
                c.addRow(new Object[]{ID,"Book","application/zip",null,2});
                if(ROOT.equals(doc)){
                    c.addRow(new Object[]{ROOT+"/wind.txt","wind.txt","text/plain",100,1});
                    c.addRow(new Object[]{ROOT+"/42","月亮","application/epub+zip",123,3});
                }
            }
            return c;
        }
    }
    @Test public void headerProbeIsBoundedAndExcludesOrdinaryZip()throws Exception{
        byte[] mime="application/epub+zip".getBytes(java.nio.charset.StandardCharsets.UTF_8);
        java.util.zip.CRC32 crc=new java.util.zip.CRC32();crc.update(mime);
        java.io.ByteArrayOutputStream buf=new java.io.ByteArrayOutputStream();
        try(java.util.zip.ZipOutputStream zip=new java.util.zip.ZipOutputStream(buf)){
            java.util.zip.ZipEntry entry=new java.util.zip.ZipEntry("mimetype");
            entry.setMethod(java.util.zip.ZipEntry.STORED);entry.setSize(mime.length);entry.setCrc(crc.getValue());
            zip.putNextEntry(entry);zip.write(mime);zip.closeEntry();
        }
        java.io.ByteArrayInputStream source=new java.io.ByteArrayInputStream(buf.toByteArray());
        assertTrue(PhoneStore.epubHeader(source));assertEquals(58,buf.size()-source.available());
        byte[] other=buf.toByteArray();other[30]='x';
        assertFalse(PhoneStore.epubHeader(new java.io.ByteArrayInputStream(other)));
        assertFalse(PhoneStore.epubHeader(new java.io.ByteArrayInputStream(Arrays.copyOf(other,3))));
    }
    @Test public void extensionFallbackAndOptInKeepComics()throws Exception{
        assertEquals("Book.epub",sourceName("Book","root:/Book.EPUB","application/octet-stream"));
        assertEquals("Book.EPUB",sourceName("Book．EPUB\u200b","42",null));
        assertEquals("Book.epub",sourceName("Book","42","application/epub+zip; charset=utf-8"));
        assertEquals("Book.pdf",sourceName("Book.pdf","42","application/epub+zip"));
        assertFalse(supported(sourceName("archive.zip","42","application/zip")));
        Files files=new Files("A/01.pdf","B/02.pdf","novels/read.epub","notes.txt");
        Source old=files.scan("目录","comic",new Catalog(Collections.emptyList()));
        Catalog prior=new Catalog(Collections.singletonList(old));
        String mode=PhoneStore.importLayout(prior.sources,"tree","text");
        assertEquals("mixed",mode);
        Source updated=files.scan("目录",mode,prior);
        assertEquals(4,updated.files.size());assertEquals(1,updated.count("epub"));assertEquals(1,updated.count("txt"));
        Catalog after=new Catalog(Collections.singletonList(updated));
        for(Entry original:old.files){
            Entry item=after.docs.get(original.doc);assertEquals(original.vol,item.vol);assertEquals(original.book,item.book);
        }
    }
    private static ViewGroup bookCard(Studio s,String title){
        View v=find(s.content,title);
        assertNotNull(title,v);
        while(!v.isClickable())v=(View)v.getParent();
        return (ViewGroup)v;
    }
    @Test public void workDetailCanRecoverAndUndoStripProgressAfterConfirmation()throws Exception{
        try(org.robolectric.android.controller.ActivityController<MainActivity> c=Robolectric.buildActivity(MainActivity.class).setup()){
            Studio s=c.get().studio;await(()->s.ready);
            Library lib=s.lib;
            Source source=new Files("长街/01.jpg","长街/02.jpg").scan("书库",AUTO,lib.index);
            // PhoneStore supplies opaque document keys, while Files uses raw paths.
            for(Entry e:source.files)e.id=key(e.doc);
            lib.update(source);
            Volume v=lib.index.volumes.values().iterator().next();
            assertEquals(2,v.pages.size());
            String book=v.edition.book.id,writer=key("session");
            for(int page=1;page<=2;page++){
                JSONObject target=Records.obj("book",book,"edition",v.edition.id,"vol",v.id,
                        "page",page,"total",2,"y",.25,"stamp",v.stamp);
                lib.commit(writer,"ns",page,lib.revision(book),target);
            }
            s.reload();await(()->!s.loading&&s.books.size()==1);
            s.focus=book;s.go("detail");
            for(int target:new int[]{1,2}){
                android.app.AlertDialog prior=org.robolectric.shadows.ShadowAlertDialog.getLatestAlertDialog();
                assertTrue(bookCard(s,"阅读位置保险").performClick());
                await(()->org.robolectric.shadows.ShadowAlertDialog.getLatestAlertDialog()!=prior);
                android.app.AlertDialog list=org.robolectric.shadows.ShadowAlertDialog.getLatestAlertDialog();
                JSONObject old=lib.checkpoints(book).get(0);
                assertEquals(target,old.optInt("page"));
                View entry=find(list.getWindow().getDecorView(),s.description(old)+" · 页内 25%");
                assertNotNull(entry);
                assertTrue(((View)entry.getParent()).performClick());
                android.app.AlertDialog confirm=org.robolectric.shadows.ShadowAlertDialog.getLatestAlertDialog();
                assertNotSame(list,confirm);
                assertNotEquals(target,lib.last(book).getInt("page"));
                assertTrue(confirm.getButton(android.app.AlertDialog.BUTTON_POSITIVE).performClick());
                int toasts=org.robolectric.shadows.ShadowToast.shownToastCount();
                await(()->org.robolectric.shadows.ShadowToast.shownToastCount()>toasts&&!s.loading);
                assertEquals("已恢复阅读位置",org.robolectric.shadows.ShadowToast.getTextOfLatestToast());
                assertEquals(target,lib.last(book).getInt("page"));
                assertEquals(.25,lib.last(book).getDouble("y"),.00001);
                assertEquals(v.entry(target).id,lib.last(book).getString("image"));
            }
        }
    }
    @Test public void libraryShowsTheSameRowsForComicsTxtAndEpub()throws Exception{
        try(org.robolectric.android.controller.ActivityController<MainActivity> c=Robolectric.buildActivity(MainActivity.class).setup()){
            Studio s=c.get().studio;await(()->s.ready);
            s.lib.update(new Files("风向.txt","海岛.epub","雪线/01.jpg").scan("书库",AUTO,s.lib.index));
            s.reload();await(()->!s.loading&&s.books.size()==3);
            s.tab("library");
            for(boolean list:new boolean[]{false,true}){
                if(list!=s.list)assertTrue(find(s.content,list?"切换列表":"切换网格").performClick());
                for(JSONObject book:s.books){
                    String title=Studio.title(book);
                    ViewGroup card=bookCard(s,title);
                    ViewGroup info=(ViewGroup)card.getChildAt(card.getChildCount()-1);
                    assertEquals(title,list?2:1,info.getChildCount());
                    assertEquals(title,((TextView)info.getChildAt(0)).getText().toString());
                    if(list)assertEquals("未读",((TextView)info.getChildAt(1)).getText().toString());
                }
            }
            assertTrue(bookCard(s,"海岛").performLongClick());
            assertTrue(s.batch);assertEquals(1,s.selected.size());
        }
    }
    @Test public void phoneFolderOpensBooksAndFilePickerSharesIdentity()throws Exception{
        NovelFolder tree=Robolectric.buildContentProvider(NovelFolder.class).create(AUTH).get();
        ShadowContentResolver.registerProviderInternal(AUTH,tree);
        try(org.robolectric.android.controller.ActivityController<MainActivity> c=Robolectric.buildActivity(MainActivity.class).setup()){
            MainActivity activity=c.get();Studio s=activity.studio;
            await(()->s.ready);s.tab("library");
            assertTrue(find(s.content,"小说").performClick());
            assertTrue(find(s.content,"导入小说文件夹").performClick());
            assertEquals(Intent.ACTION_OPEN_DOCUMENT_TREE,shadowOf(activity).getNextStartedActivityForResult().intent.getAction());
            Uri folder=DocumentsContract.buildTreeDocumentUri(AUTH,ROOT);
            activity.onActivityResult(31,Activity.RESULT_OK,new Intent().setData(folder));
            await(()->!s.store.scanning.get()&&!s.loading&&s.books.size()==3);
            assertEquals(3,s.lib.view(false).getJSONArray("books").length());
            assertTrue(s.store.status,s.store.status.contains("EPUB 2 本"));
            assertNull(find(s.content,"Book · 手机阅读"));
            assertTrue(bookCard(s,"Book").performClick());
            await(()->s.page.equals("detail"));
            assertTrue(find(s.content,"在手机上开始阅读").performClick());
            Intent launch=shadowOf(activity).getNextStartedActivity();
            assertEquals(NovelActivity.class.getName(),launch.getComponent().getClassName());
            String vol=launch.getStringExtra("vol");assertTrue(vol.matches("[0-9a-f]{32}"));
            assertFalse(launch.getBooleanExtra("begin",true));
            Uri treeDocument=DocumentsContract.buildDocumentUriUsingTree(folder,NovelFolder.ID);
            shadowOf(activity.getContentResolver()).registerInputStream(treeDocument,
                    NovelTest.epub(false,"<html><body><p>测试正文</p></body></html>"));
            try(Fiction.Session phone=s.lib.novels.new Session("phone")){
                JSONObject opened=phone.request(Records.obj("job","open","vol",vol));
                assertEquals("EPUB",opened.getString("encoding"));
                JSONObject block=phone.request(Records.obj("job","block","part",1,"token",opened.getString("token")));
                assertTrue(block.getString("text").contains("测试正文"));
                phone.request(Records.obj("job","save","token",opened.getString("token"),"part",1,"offset",2,"base",0));
            }
            try(org.robolectric.android.controller.ActivityController<NovelActivity> reader=
                    Robolectric.buildActivity(NovelActivity.class,launch).setup()){
                assertFalse(reader.get().isFinishing());
                ViewGroup content=reader.get().findViewById(android.R.id.content);
                android.webkit.WebView web=(android.webkit.WebView)content.getChildAt(0);
                assertTrue(web.getSettings().getBlockNetworkLoads());
                assertFalse(web.getSettings().getAllowFileAccess());
                assertFalse(web.getSettings().getDomStorageEnabled());
                int flag=WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON;
                assertTrue((reader.get().getWindow().getAttributes().flags&flag)!=0);
                assertTrue(reader.get().dispatchKeyEvent(new KeyEvent(KeyEvent.ACTION_DOWN,KeyEvent.KEYCODE_VOLUME_DOWN)));
                assertTrue(reader.get().dispatchKeyEvent(new KeyEvent(KeyEvent.ACTION_UP,KeyEvent.KEYCODE_VOLUME_DOWN)));
                reader.pause();
                assertEquals(0,reader.get().getWindow().getAttributes().flags&flag);
                reader.resume();
                assertTrue((reader.get().getWindow().getAttributes().flags&flag)!=0);
            }
            assertTrue(s.back());await(()->s.page.equals("library"));
            s.reload();await(()->!s.loading);
            ViewGroup card=bookCard(s,"Book");
            assertNull(find(card,"EPUB · 续读"));
            assertTrue(card.performClick());
            assertTrue(find(s.content,"在手机上继续阅读").performClick());
            Intent resume=shadowOf(activity).getNextStartedActivity();
            assertEquals(vol,resume.getStringExtra("vol"));
            assertFalse(resume.getBooleanExtra("begin",true));
            assertTrue(s.back());await(()->s.page.equals("library"));
            assertTrue(find(s.content,"打开小说文件").performClick());
            Intent picker=shadowOf(activity).getNextStartedActivityForResult().intent;
            assertEquals(Intent.ACTION_OPEN_DOCUMENT,picker.getAction());assertEquals("*/*",picker.getType());
            assertEquals(0,picker.getFlags()&Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
            Uri file=DocumentsContract.buildDocumentUri(AUTH,NovelFolder.ID);
            activity.onActivityResult(36,Activity.RESULT_OK,new Intent().setData(file));
            await(()->!s.store.scanning.get()&&!s.loading&&s.lib.index.sources.size()==2);
            assertEquals(3,s.lib.index.books.size());
            Intent again=shadowOf(activity).getNextStartedActivity();
            assertEquals(vol,again.getStringExtra("vol"));
            assertEquals(NovelActivity.class.getName(),again.getComponent().getClassName());
            assertTrue(s.store.granted(file));
            s.scan(null,true);
            await(()->!s.store.scanning.get()&&!s.loading);
            assertEquals(3,s.lib.index.books.size());
            assertEquals(2,s.lib.index.sources.size());
            assertTrue(s.store.status,s.store.status.contains("EPUB 2 本"));
            for(Source source:s.lib.index.sources)assertTrue(source.issue,source.issue.isEmpty());
        }
    }

    static final class Files implements Scan.Provider {
        final Map<String,List<Scan.Node>> dirs=new LinkedHashMap<>();
        final Set<String> queries=new HashSet<>();
        int bounds;
        Files(String... paths){
            dirs.put("",new ArrayList<>());
            for(String path:paths){
                String parent="";
                String[] names=path.split("/");
                for(int i=0;i<names.length;i++){
                    String id=parent+"/"+names[i];
                    boolean folder=i<names.length-1;
                    if(!dirs.containsKey(id)){
                        dirs.get(parent).add(new Scan.Node(id,id,names[i],folder,100,1));
                        if(folder)dirs.put(id,new ArrayList<>());
                    }
                    parent=id;
                }
            }
        }
        @Override public List<Scan.Node> children(String dir){
            assertTrue("duplicate listing",queries.add(dir));
            return dirs.get(dir);
        }
        @Override public void bounds(Entry e){bounds++;e.width=600;e.height=900;}
        Source scan(String title,String mode,Catalog prior)throws Exception{
            queries.clear();bounds=0;
            Source s=new Source("tree",title,mode);
            Scan scan=new Scan(s,this,prior,false,(f,d,k)->{});
            return scan.run(new Scan.Node("root","",title,true,0,0));
        }
    }
    static Catalog index(String title,String... names)throws Exception{
        return new Catalog(Collections.singletonList(new Files(names).scan(title,AUTO,new Catalog(Collections.emptyList()))));
    }
    static Book book(Catalog c,String title){
        for(Book b:c.books.values())if(title.equals(b.title))return b;
        throw new AssertionError("Missing "+title);
    }
    @Test public void mixedShelfWithCategoriesAndNestedChapters()throws Exception{
        Catalog c=index("书库","漫画/海岛来信/PDF单页/Vol_01.pdf","漫画/海岛来信/PDF双页/Vol.01.pdf",
                "漫画/海岛来信/日文版/第01卷.pdf","漫画/雪线/第01卷/第001话/10.jpg","漫画/雪线/第01卷/第001话/2.webp",
                "漫画/雪线/第01卷/第002话/01.png","北站/01.pdf","小说/风向.txt","note.TXT","ignore.zip");
        assertEquals(5,c.books.size());
        assertEquals(3,book(c,"海岛来信").versions.size());
        List<Volume> chapters=book(c,"雪线").versions.get(0).volumes;
        assertEquals(2,chapters.size());
        assertEquals("第01卷",chapters.get(0).section);
        assertEquals("2.webp",chapters.get(0).entry(1).name());
        assertTrue(book(c,"风向").novel);
        assertTrue(book(c,"note").novel);
        assertTrue(book(c,"北站").versions.get(0).volumes.get(0).pdf);
    }
    @Test public void directSingleBookAndEditions()throws Exception{
        Catalog c=index("海岛","PDF单页/01.pdf","PDF双页/01.pdf","日文版/01.pdf","星空出版社/01.pdf");
        assertEquals(1,c.books.size());
        assertEquals(4,book(c,"海岛").versions.size());
        c=index("雪线","第01卷/第1话/1.jpg","第01卷/第2话/2.png","第二卷/3.webp");
        assertEquals(1,c.books.size());
        assertEquals(3,book(c,"雪线").versions.get(0).volumes.size());
        c=index("晴天","10.jpg","1.png","2.JPEG");
        assertEquals("2.JPEG",book(c,"晴天").versions.get(0).volumes.get(0).entry(2).name());
    }
    @Test public void loosePdfsAndSeries()throws Exception{
        Catalog c=index("北站","01.pdf","第２卷.PDF","Vol_03.pdf","独立短篇.pdf","另一部.pdf","风向 第1卷.pdf","风向 第2卷.pdf");
        assertEquals(4,c.books.size());
        assertEquals(3,book(c,"北站").versions.get(0).volumes.size());
        assertEquals(2,book(c,"风向").versions.get(0).volumes.size());
        assertNotEquals(book(c,"独立短篇").id,book(c,"另一部").id);
        assertTrue(index("空目录","nothing.cbz","skip.bin").books.isEmpty());
        assertTrue(book(index("书库","夜航.EPUB"),"夜航").novel);
    }
    @Test public void numberedPdfNamesAndUnrelatedTitles()throws Exception{
        Catalog c=index("合集","岛屿01.pdf","岛屿[02].pdf","今日2024.pdf","另一部.pdf","风之谷 第三卷.pdf");
        assertEquals(4,c.books.size());
        assertEquals(2,book(c,"岛屿").versions.get(0).volumes.size());
        assertEquals(1,book(c,"风之谷").versions.get(0).volumes.size());
        assertNotEquals(book(c,"今日2024").id,book(c,"另一部").id);
    }
    @Test public void rescansReuseImageDimensionsAndKeepDistinctIds()throws Exception{
        Files f=new Files("漫画/北站/第1话/1.jpg","国漫/北站/第1话/1.jpg");
        Catalog first=new Catalog(Collections.singletonList(f.scan("合集",AUTO,new Catalog(Collections.emptyList()))));
        assertEquals(2,f.bounds);
        assertEquals(2,first.books.size());
        Catalog restored=Catalog.parse(Catalog.serialize(first.sources));
        Catalog next=new Catalog(Collections.singletonList(f.scan("合集",AUTO,restored)));
        assertEquals(0,f.bounds);
        assertEquals(first.books.keySet(),next.books.keySet());
        assertEquals(first.volumes.keySet(),next.volumes.keySet());
        assertEquals(2,new Catalog(Arrays.asList(first.sources.get(0),next.sources.get(0))).repeats);
    }
    @Test public void sequelIsASeparateBookNotAnotherFormat()throws Exception{
        Catalog c=index("合集","PDF单页[孤岛 单行本1-14卷][出版社]/Vol_01.pdf",
                "PDF双页[孤岛 单行本1-14卷][出版社]/Vol_01.pdf",
                "PDF单页[孤岛：RE 单行本1-16卷][出版社]/Vol_01.pdf",
                "PDF双页[孤岛:re 单行本1-16卷][出版社]/Vol_01.pdf");
        assertEquals(2,c.books.size());
        assertEquals(4,c.volumes.size());
        for(Book b:c.books.values()){
            assertEquals(2,b.versions.size());
            assertFalse(b.versions.get(0).volumes.get(0).joined);
            assertTrue(b.versions.get(1).volumes.get(0).joined);
            for(Edition e:b.versions){
                assertEquals(1,e.volumes.size());
                assertEquals(b.title.equals("孤岛"),!e.volumes.get(0).order.contains("RE")&&!e.volumes.get(0).order.contains("re"));
            }
        }
    }
    @Test public void nestedCollectionsAndFlatVolumes()throws Exception{
        for(Catalog c:Arrays.asList(
                index("书库","合集/孤岛/PDF单页/01.pdf","合集/孤岛/PDF双页/01.pdf",
                        "合集/孤岛：RE/PDF单页/01.pdf","合集/孤岛：RE/PDF双页/01.pdf"),
                index("合集","[孤岛][作者]Vol_01.pdf","双页[孤岛][作者]Vol_01.pdf",
                        "[孤岛：RE][作者]Vol_01.pdf","双页[孤岛：RE][作者]Vol_01.pdf"),
                index("合集","PDF单页/[孤岛][作者]Vol_01.pdf","PDF双页/[孤岛][作者]Vol_01.pdf",
                        "PDF单页/[孤岛：RE][作者]Vol_01.pdf","PDF双页/[孤岛：RE][作者]Vol_01.pdf"))){
            assertEquals(2,c.books.size());
            assertEquals(2,book(c,"孤岛").versions.size());
            assertEquals(2,book(c,"孤岛：RE").versions.size());
        }
    }
    @Test public void splitKeepsVolumeProgressNotesAndCoversAcrossReloads()throws Exception{
        Files tree=new Files("PDF单页/[孤岛][作者]Vol_01.pdf","PDF单页/[孤岛：RE][作者]Vol_01.pdf");
        Source initial=tree.scan("合集",AUTO,new Catalog(Collections.emptyList()));
        // Reconstruct the old index with a single book and a shared edition.
        String original=key("book:root"),shared=key("old single");
        for(Entry e:initial.files){e.book=original;e.version=shared;e.original="合集";}
        java.io.File dir=java.nio.file.Files.createTempDirectory("split-test").toFile();
        Library db=new Library(dir,null);
        db.update(initial);
        assertEquals(1,db.index.books.size());
        int step=0;
        for(Entry e:initial.files){
            int page=e.name().contains("RE")?19:7;
            JSONObject p=Records.obj("book",original,"edition",shared,"vol",e.vol,"page",page,"total",30);
            assertTrue(db.commit(key("writer"),"phone",++step,db.revision(original),p).getBoolean("saved"));
            assertTrue(db.mark(p));
        }
        String mark=db.record(original).getJSONArray("marks").getJSONObject(1).getString("id");
        db.change(original,"note",Records.obj("id",mark,"note","续作书签"));
        db.change(original,"favorite",true);
        db.change(original,"cover",initial.files.get(1).vol);
        db.settings("ns",original,Records.obj("paper",3),false);
        JSONObject oldBackup=db.backup(false);
        db.update(tree.scan("合集",AUTO,db.index));
        String sequel=book(db.index,"孤岛：RE").id;
        assertNotEquals(original,sequel);
        for(int i=0;i<3;i++){
            db=new Library(dir,null);
            db.update(tree.scan("合集",AUTO,db.index));
            assertEquals(2,db.view(true).getJSONArray("books").length());
            assertEquals(2,db.view(false).getJSONArray("books").length());
            assertEquals(7,db.last(original).getInt("page"));
            assertEquals(19,db.last(sequel).getInt("page"));
            assertEquals(1,db.record(original).getJSONObject("positions").length());
            assertEquals(1,db.record(sequel).getJSONObject("positions").length());
            assertEquals(1,db.record(original).getJSONArray("marks").length());
            assertEquals(1,db.record(sequel).getJSONArray("marks").length());
            assertEquals("续作书签",db.record(sequel).getJSONArray("marks").getJSONObject(0).getString("note"));
            assertTrue(db.record(sequel).getBoolean("favorite"));
            assertEquals(3,db.prefs("ns",sequel).getInt("paper"));
            assertFalse(db.record(original).has("cover"));
            assertEquals(initial.files.get(1).vol,db.record(sequel).getString("cover"));
            assertEquals(2,db.restore(db.backup(false),false,false));
            assertEquals(2,db.restore(db.backup(true),true,false));
        }
        assertEquals(2,db.restore(oldBackup,false,true));
        assertEquals(19,db.last(sequel).getInt("page"));
        db.change(sequel,"favorite",false);
        db.change(sequel,"reset",true);
        db.update(tree.scan("合集",AUTO,db.index));
        assertFalse(db.record(sequel).getBoolean("favorite"));
        assertFalse(db.last(sequel).has("vol"));
        assertEquals(7,db.last(original).getInt("page"));
    }
    @Test public void selectedEditionWithoutProgressBelongsToItsWork()throws Exception{
        Files tree=new Files("PDF单页[孤岛]/01.pdf","PDF双页[孤岛：RE]/01.pdf");
        Source merged=tree.scan("合集",AUTO,new Catalog(Collections.emptyList()));
        String root=key("book:root");
        for(Entry e:merged.files){e.book=root;e.original="合集";}
        String chosen=merged.files.get(1).version;
        Library db=new Library(java.nio.file.Files.createTempDirectory("pending-edition").toFile(),null);
        db.update(merged);
        db.change(root,"edition",chosen);
        db.update(tree.scan("合集",AUTO,db.index));
        assertFalse(db.record(root).has("edition"));
        assertEquals(chosen,db.record(book(db.index,"孤岛：RE").id).getString("edition"));
        assertEquals(1,db.restore(db.backup(false),false,false));
    }
    @Test public void existingGrantsKeepTheirGroupingAndFilters()throws Exception{
        Files f=new Files("A/01.pdf","B/02.pdf","notes.txt");
        for(String mode:new String[]{"categories","book","versions","comic","text","mixed"}){
            Source old=f.scan("旧目录",mode,new Catalog(Collections.emptyList()));
            Catalog c=Catalog.parse(Catalog.serialize(Collections.singletonList(old)));
            assertEquals(mode,PhoneStore.importLayout(c.sources,"tree",AUTO));
            assertEquals(AUTO,PhoneStore.importLayout(c.sources,"another",AUTO));
            Source again=f.scan("旧目录",mode,c);
            assertEquals(mode.equals("text")?1:mode.equals("comic")?2:3,again.files.size());
            for(Entry e:again.files){
                Entry before=c.docs.get(e.doc);
                assertEquals(before.book,e.book);
                assertEquals(before.version,e.version);
                assertEquals(before.vol,e.vol);
            }
        }
    }
}
