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
        assertTrue(index("空目录","nothing.cbz","empty.epub").books.isEmpty());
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
