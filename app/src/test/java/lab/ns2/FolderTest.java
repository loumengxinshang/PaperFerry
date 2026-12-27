package lab.ns2;

import android.app.*;
import android.content.*;
import android.database.*;
import android.net.Uri;
import android.os.*;
import android.provider.DocumentsContract;
import android.view.*;
import android.widget.*;
import java.io.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicReference;
import java.util.zip.ZipFile;
import org.json.JSONObject;
import org.junit.*;
import org.junit.runner.RunWith;
import org.robolectric.*;
import org.robolectric.annotation.*;
import org.robolectric.shadows.*;
import org.robolectric.util.ReflectionHelpers;
import static lab.ns2.Catalog.*;
import static lab.ns2.ImportTest.await;
import static lab.ns2.ImportTest.find;
import static lab.ns2.PhoneStore.Folder.*;
import static org.junit.Assert.*;
import static org.robolectric.Shadows.shadowOf;

@RunWith(RobolectricTestRunner.class)
@Config(sdk=35)
@LooperMode(LooperMode.Mode.PAUSED)
public class FolderTest {
    private static final String AUTH="com.android.externalstorage.documents";
    private static Uri dir(String id){return DocumentsContract.buildTreeDocumentUri(AUTH,"primary:Documents/"+id);}
    private final Uri BOOK=dir("Books"),LOG=dir("Logs"),BACKUP=dir("Backup");
    private static Uri doc(Uri tree){
        return DocumentsContract.buildDocumentUriUsingTree(tree,DocumentsContract.getTreeDocumentId(tree));
    }
    public static class Provider extends ImportTest.Folder {
        boolean book=true,offline;
        String incomplete;
        int writes;
        File output;
        @Override public Cursor query(Uri u,String[] columns,String where,String[] args,String sort){
            String id=DocumentsContract.getDocumentId(u);
            if(offline&&"children".equals(u.getLastPathSegment()))return null;
            MatrixCursor c=new MatrixCursor(columns);
            if(!"children".equals(u.getLastPathSegment())){
                c.addRow(new Object[]{id,id.substring(id.lastIndexOf('/')+1),DocumentsContract.Document.MIME_TYPE_DIR,null,null});
            }else if(incomplete!=null){
                Bundle extras=new Bundle();
                if(incomplete.equals(DocumentsContract.EXTRA_LOADING))extras.putBoolean(incomplete,true);
                else extras.putString(incomplete,"offline");
                c.setExtras(extras);
            }else if(id.equals("primary:Documents/Books")&&book){
                c.addRow(new Object[]{id+"/a.pdf","a.pdf","application/pdf",100,1});
            }else if(id.equals("primary:Documents/Logs")){
                c.addRow(new Object[]{id+"/old.zip","old.zip","application/zip",100,1});
            }
            return c;
        }
        @Override public Bundle call(String method,String arg,Bundle args){
            assertEquals("android:createDocument",method);
            Uri parent=args.getParcelable("uri");
            Bundle result=new Bundle();
            result.putParcelable("uri",DocumentsContract.buildDocumentUriUsingTree(parent,
                    DocumentsContract.getDocumentId(parent)+"/new"+(++writes)));
            return result;
        }
        @Override public ParcelFileDescriptor openFile(Uri u,String mode)throws FileNotFoundException{
            if(mode.equals("r"))throw new FileNotFoundException();
            output=new File(getContext().getCacheDir(),"export-"+writes);
            return ParcelFileDescriptor.open(output,ParcelFileDescriptor.MODE_CREATE|ParcelFileDescriptor.MODE_WRITE_ONLY|
                    ParcelFileDescriptor.MODE_TRUNCATE);
        }
    }
    private Provider provider;
    private Context app;
    @Before public void setUp(){
        ReflectionHelpers.setStaticField(PhoneStore.class,"shared",null);
        app=RuntimeEnvironment.getApplication();
        provider=Robolectric.buildContentProvider(Provider.class).create(AUTH).get();
        ShadowContentResolver.registerProviderInternal(AUTH,provider);
    }
    @After public void tearDown(){
        ReflectionHelpers.setStaticField(PhoneStore.class,"shared",null);
    }
    private static String scan(PhoneStore store,Uri uri)throws Exception{
        AtomicReference<String> message=new AtomicReference<>();
        store.refresh(uri,AUTO,false,message::set);
        await(()->message.get()!=null);
        return message.get();
    }
    private void grant(Uri tree){
        app.getContentResolver().takePersistableUriPermission(tree,Intent.FLAG_GRANT_READ_URI_PERMISSION);
    }
    private static void writeLog(PhoneStore store,Uri target)throws Exception{
        store.export(target,"PaperFerry-Logs-123.zip","application/zip",
                stream->store.log.export(stream,0,0,Records.obj("version",LabServer.VERSION)));
    }
    private static void hint(PhoneStore store,PhoneStore.Folder folder,Uri expected){
        Intent picker=store.picker(folder,null);
        assertEquals(expected==null?null:doc(expected),picker.getParcelableExtra(DocumentsContract.EXTRA_INITIAL_URI));
        if(folder!=BOOKS)assertEquals(0,picker.getFlags()&Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
    }
    @Test public void importingLogFolderDoesNotBlockNextExportOrChangeBookPicker()throws Exception{
        PhoneStore store=PhoneStore.get(app);Library lib=store.await();
        assertEquals("",scan(store,BOOK));
        assertTrue(store.granted(BOOK));hint(store,BOOKS,BOOK);hint(store,LOGS,null);
        writeLog(store,LOG);
        assertTrue(scan(store,LOG).contains("未绑定"));
        assertFalse(store.granted(LOG));assertEquals(1,lib.index.sources.size());
        assertEquals(BOOK.toString(),lib.index.sources.get(0).tree);
        writeLog(store,LOG);
        try(ZipFile zip=new ZipFile(provider.output)){assertNotNull(zip.getEntry("summary.txt"));}
        store.export(BACKUP,"NS2-progress-1.json","application/json",s->s.write(1));
        hint(store,BOOKS,BOOK);hint(store,LOGS,LOG);hint(store,BACKUPS,BACKUP);
        for(Uri protectedUri:new Uri[]{BOOK,dir("Books/Logs"),dir("BOOKS")}){
            try{writeLog(store,protectedUri);fail("write into book source");}
            catch(IllegalArgumentException expected){assertTrue(expected.getMessage().contains("书库"));}
        }
        assertEquals(3,provider.writes);
        try{
            store.export(dir("Other"),"PaperFerry-Logs-2.zip","application/zip",s->{throw new IOException();});
            fail("write failure expected");
        }catch(IOException expected){hint(store,LOGS,LOG);}
        PhoneStore next=new PhoneStore(app);next.await();
        hint(next,BOOKS,BOOK);hint(next,LOGS,LOG);hint(next,BACKUPS,BACKUP);
        assertFalse(next.granted(LOG));assertFalse(next.granted(BACKUP));
    }
    @Test public void exportWarnsOnlyAfterSelectionAndKeepsScopeForRetry()throws Exception{
        try(org.robolectric.android.controller.ActivityController<MainActivity> c=Robolectric.buildActivity(MainActivity.class).setup()){
            MainActivity a=c.get();Studio ui=a.studio;
            await(()->ui.ready&&!ui.loading&&!ui.store.scanning.get());
            assertEquals("",scan(ui.store,BOOK));
            int notices=ShadowToast.shownToastCount();
            a.chooseExport(44);
            assertEquals(notices,ShadowToast.shownToastCount());
            assertEquals(44,shadowOf(a).getNextStartedActivityForResult().requestCode);
            a.onActivityResult(44,Activity.RESULT_CANCELED,null);
            assertEquals(notices,ShadowToast.shownToastCount());
            assertNull(shadowOf(a).getNextStartedActivityForResult());
            for(int request:new int[]{44,32,38}){
                a.chooseExport(request);
                ShadowActivity.IntentForResult initial=shadowOf(a).getNextStartedActivityForResult();
                assertEquals(request,initial.requestCode);
                assertEquals(Intent.ACTION_OPEN_DOCUMENT_TREE,initial.intent.getAction());
                AlertDialog before=ShadowAlertDialog.getLatestAlertDialog();
                a.onActivityResult(request,Activity.RESULT_OK,new Intent().setData(dir("Books/Logs")));
                await(()->ShadowAlertDialog.getLatestAlertDialog()!=before);
                AlertDialog failure=ShadowAlertDialog.getLatestAlertDialog();
                assertEquals("重新选择",failure.getButton(AlertDialog.BUTTON_POSITIVE).getText().toString());
                assertEquals(0,provider.writes);
                hint(ui.store,LOGS,null);hint(ui.store,BACKUPS,null);
                failure.getButton(AlertDialog.BUTTON_POSITIVE).performClick();
                shadowOf(Looper.getMainLooper()).idle();
                ShadowActivity.IntentForResult retry=shadowOf(a).getNextStartedActivityForResult();
                assertEquals(request,retry.requestCode);
                a.onActivityResult(request,Activity.RESULT_CANCELED,null);
                shadowOf(Looper.getMainLooper()).idle();
            }
            a.onActivityResult(40,Activity.RESULT_OK,new Intent().setData(LOG));
            await(()->!ui.store.lastLogFolder().isEmpty());
            assertEquals(1,provider.writes);hint(ui.store,BOOKS,BOOK);hint(ui.store,LOGS,LOG);
        }
    }
    @Test public void startupRechecksLegacyEmptySourceAndReleasesOrphanTree()throws Exception{
        PhoneStore seed=new PhoneStore(app);
        Library old=seed.await();
        grant(LOG);grant(BACKUP);
        Source legacy=new Source(LOG.toString(),"Logs",AUTO);legacy.scanned=1;
        old.update(legacy);
        try(org.robolectric.android.controller.ActivityController<MainActivity> c=Robolectric.buildActivity(MainActivity.class).setup()){
            MainActivity activity=c.get();Studio ui=activity.studio;
            await(()->ui.ready&&!ui.loading&&!ui.store.scanning.get()&&ui.lib.index.sources.isEmpty());
            assertFalse(ui.store.granted(LOG));assertFalse(ui.store.granted(BACKUP));
            ui.go("logs");
            ((View)find(ui.content,"导出双端日志").getParent()).performClick();
            ShadowActivity.IntentForResult result=shadowOf(activity).getNextStartedActivityForResult();
            activity.onActivityResult(result.requestCode,Activity.RESULT_OK,new Intent().setData(LOG));
            await(()->find(ui.content,"上次导出至 内部存储 / Documents/Logs")!=null);
            try(ZipFile zip=new ZipFile(provider.output)){assertNotNull(zip.getEntry("summary.txt"));}
            assertFalse(ui.store.granted(LOG));
        }
    }
    @Test public void anOldEmptySourceCanHaveBooksNowAndARevokedGrantIsNotAnEmptyScan()throws Exception{
        PhoneStore store=PhoneStore.get(app);Library lib=store.await();
        grant(BOOK);
        lib.update(new Source(BOOK.toString(),"Books",AUTO));
        assertEquals("",scan(store,null));
        assertEquals(1,lib.index.books.size());assertTrue(store.granted(BOOK));
        store.release(BOOK);
        assertFalse(scan(store,null).isEmpty());
        assertEquals(1,lib.index.books.size());
        assertFalse(lib.index.sources.get(0).issue.isEmpty());
        assertEquals("",scan(store,BOOK));
        assertTrue(store.granted(BOOK));assertTrue(lib.index.sources.get(0).issue.isEmpty());
    }
    @Test public void preserveBookOnFailedScanAndUnbindOnlyOnConfirmedEmpty()throws Exception{
        PhoneStore store=PhoneStore.get(app);Library lib=store.await();
        assertEquals("",scan(store,BOOK));
        provider.book=false;
        for(String status:new String[]{null,DocumentsContract.EXTRA_LOADING,DocumentsContract.EXTRA_ERROR}){
            provider.offline=status==null;provider.incomplete=status;
            assertFalse(scan(store,null).isEmpty());
            assertTrue(store.granted(BOOK));assertEquals(1,lib.index.books.size());
            assertFalse(lib.index.sources.get(0).issue.isEmpty());
        }
        provider.incomplete=null;
        assertEquals("",scan(store,null));
        assertTrue(lib.index.sources.isEmpty());assertFalse(store.granted(BOOK));
        hint(store,BOOKS,null);writeLog(store,BOOK);
    }
    @Test public void narrowScreenActionsAndConfirmedUnbindKeepProgressAndBookmarks()throws Exception{
        try(org.robolectric.android.controller.ActivityController<MainActivity> c=Robolectric.buildActivity(MainActivity.class).setup()){
            MainActivity a=c.get();Studio ui=a.studio;await(()->ui.ready&&!ui.loading);
            assertEquals("",scan(ui.store,BOOK));
            Library lib=ui.lib;
            Volume v=lib.index.volumes.values().iterator().next();
            String book=v.edition.book.id;
            JSONObject point=Records.obj("book",book,"edition",v.edition.id,"vol",v.id,"page",3,"total",20,"stamp",v.stamp);
            lib.commit(key("test"),"phone",1,lib.revision(book),point);
            assertTrue(lib.mark(point));
            String before=lib.record(book).toString();
            ui.tab("sources");
            assertNotNull(find(ui.content,"已绑定文件夹 · 1"));
            assertNotNull(find(ui.content,"内部存储 / Documents/Books"));
            String[] labels={"导入文件夹","单独导入小说","扫描书库","重新授权或定位","解绑文件夹"};
            for(String label:labels)((TextView)find(ui.content,label)).setTextSize(27);
            ui.content.measure(View.MeasureSpec.makeMeasureSpec(ui.dp(280),View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(0,View.MeasureSpec.UNSPECIFIED));
            ui.content.layout(0,0,ui.content.getMeasuredWidth(),ui.content.getMeasuredHeight());
            int bottom=0;
            for(String label:labels){
                View button=find(ui.content,label);
                if(!button.isClickable())button=(View)button.getParent();
                android.graphics.Rect area=new android.graphics.Rect(0,0,button.getWidth(),button.getHeight());
                ui.content.offsetDescendantRectToMyCoords(button,area);
                assertTrue(label,area.height()>=ui.dp(46)&&area.top>=bottom&&area.right<=ui.content.getWidth());
                bottom=area.bottom;
            }
            View remove=(View)find(ui.content,"解绑文件夹").getParent();
            remove.performClick();
            ShadowAlertDialog.getLatestAlertDialog().getButton(AlertDialog.BUTTON_NEGATIVE).performClick();
            shadowOf(Looper.getMainLooper()).idle();
            assertTrue(ui.store.granted(BOOK));
            remove.performClick();
            ShadowAlertDialog.getLatestAlertDialog().getButton(AlertDialog.BUTTON_POSITIVE).performClick();
            await(()->!ui.loading&&find(ui.content,"已绑定文件夹 · 0")!=null);
            assertFalse(ui.store.granted(BOOK));assertTrue(lib.index.sources.isEmpty());
            assertEquals("",scan(ui.store,BOOK));
            assertEquals(before,lib.record(book).toString());assertEquals(3,lib.last(book).getInt("page"));
        }
    }
}
