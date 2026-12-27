package lab.ns2;

import android.content.*;
import android.database.Cursor;
import android.graphics.BitmapFactory;
import android.net.Uri;
import android.os.*;
import android.provider.DocumentsContract;
import android.provider.DocumentsContract.Document;
import java.io.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
import org.json.*;
import static java.nio.charset.StandardCharsets.UTF_8;
import static lab.ns2.Catalog.*;
import static lab.ns2.Reading.*;
import static lab.ns2.Records.obj;

/** Application-owned worker threads. Activity rotation and HTTP stop are independent of local reading. */
final class PhoneStore {
    private static volatile PhoneStore shared;
    static synchronized PhoneStore get(Context context){
        if(shared==null)shared=new PhoneStore(context.getApplicationContext());
        return shared;
    }
    final ContentResolver resolver;
    // Local picker hints only. A remembered URI never grants access to an export.
    private final SharedPreferences folders;
    enum Folder { BOOKS, LOGS, BACKUPS }
    final AndroidEngine renderer;
    final Handler main=new Handler(Looper.getMainLooper());
    final ExecutorService io=Executors.newSingleThreadExecutor();
    final ExecutorService scan=Executors.newSingleThreadExecutor();
    final ThreadPoolExecutor covers=new ThreadPoolExecutor(2,2,4,TimeUnit.SECONDS,new LinkedBlockingQueue<>(40));
    final CoverLoader artwork;
    final Diagnostics log;
    final ExecutorService reads=Executors.newFixedThreadPool(2);
    private final Future<Library> opening;
    volatile Library library;
    volatile String status="正在读取书库";
    volatile int totalFiles,changed;
    final AtomicBoolean checked=new AtomicBoolean(),scanning=new AtomicBoolean();
    PhoneStore(Context app){
        folders=app.getSharedPreferences("pickerFolders",Context.MODE_PRIVATE);
        covers.allowCoreThreadTimeOut(true);
        log=LabService.records(app).log;
        artwork=new CoverLoader(this,new File(app.getCacheDir(),"covers-v1"));
        resolver=app.getContentResolver();renderer=new AndroidEngine(resolver,app.getCacheDir());
        opening=io.submit(()->{
            library=new Library(new File(app.getFilesDir(),"library"),renderer);
            library.log=log;
            reconcileGrants(library);
            library.aheadMode=app.getSharedPreferences("lab",0).getInt("aheadMode",2);
            library.time.pauseMinutes=app.getSharedPreferences("lab",0).getInt("pauseMinutes",5);
            status=library.warning.isEmpty()?"已加载 "+library.index.books.size()+" 本":library.warning;
            return library;
        });
    }
    Library await()throws Exception{return opening.get();}
    interface Work {void run()throws Exception;}
    interface Result {void finish(String error);}
    void submit(Work task,Result done){submit(io,task,done);}
    // Serialize destination checks and creation with import and detachment.
    void submitExport(Work task,Result done){submit(scan,task,done);}
    private void submit(ExecutorService worker,Work task,Result done){
        worker.execute(()->{
            try{task.run();main.post(()->done.finish(""));}
            catch(Exception e){log.failure("phoneTask",e);String msg=error(e);main.post(()->done.finish(msg));}
        });
    }
    static String error(Throwable err){
        if(err instanceof SecurityException)return "读取受限，请重新授权或检查文件是否加密";
        if(err instanceof FileNotFoundException)return "文件不可用，请检查来源后刷新";
        if(err instanceof IllegalArgumentException&&err.getMessage()!=null&&err.getMessage().matches(".*[一-龥].*"))
            return err.getMessage();
        if(err instanceof JSONException)return "格式错误，请检查备份文件";
        if(err instanceof IOException&&err.getMessage()!=null&&err.getMessage().matches(".*[一-龥].*"))return err.getMessage();
        if(err instanceof IOException||err instanceof IllegalArgumentException)
            return "文件损坏、加密或无法直接读取，请检查原文件和授权";
        return "操作失败 · "+err.getClass().getSimpleName();
    }
    private Uri remembered(Folder kind){
        String raw=folders.getString(kind.name(),"");
        if(raw.isEmpty())return null;
        Uri tree=Uri.parse(raw);
        try{rootId(tree);return tree;}
        catch(RuntimeException invalid){return null;}
    }
    private void remember(Folder kind,Uri tree){
        folders.edit().putString(kind.name(),tree.toString()).apply();
    }
    static String location(Uri tree){
        if(!DocumentsContract.isTreeUri(tree))return "原目录不可用";
        String id=DocumentsContract.getTreeDocumentId(tree);
        return id.startsWith("primary:")?"内部存储 / "+id.substring(8):id;
    }
    String lastLogFolder(){
        Uri tree=remembered(Folder.LOGS);
        return tree==null?"":location(tree);
    }
    Intent picker(Folder kind,Uri current){
        boolean export=kind!=Folder.BOOKS;
        int flags=Intent.FLAG_GRANT_READ_URI_PERMISSION|
                (export?Intent.FLAG_GRANT_WRITE_URI_PERMISSION:Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
        Intent intent=new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE).addFlags(flags);
        Uri tree=current==null?remembered(kind):current;
        if(tree!=null&&DocumentsContract.isTreeUri(tree))intent.putExtra(DocumentsContract.EXTRA_INITIAL_URI,
                DocumentsContract.buildDocumentUriUsingTree(tree,DocumentsContract.getTreeDocumentId(tree)));
        return intent;
    }
    static Intent novelPicker(){
        // Some file managers label EPUB as ZIP or generic binary. Validate the
        // chosen file from its document metadata instead of hiding it here.
        return new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                .setType("*/*").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION|Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
    }
    static String rootId(Uri tree){
        require("content".equals(tree.getScheme())&&DocumentsContract.isTreeUri(tree),"请选择本机书籍子目录");
        String id=DocumentsContract.getTreeDocumentId(tree);
        String tail=id.substring(id.lastIndexOf(':')+1).replace('\\','/').replaceAll("/+$","");
        require(!tail.isEmpty()&&!tail.matches("(?i)downloads?|.*/Download[s]?")&&!id.equals("downloads")
                &&!tail.contains("../"),"请在 Download 内选择专用子目录");
        return id;
    }
    static String docKey(Uri tree,String id){return key(tree.getAuthority()+"\n"+id);}
    // A standard EPUB starts with an uncompressed "mimetype" member. Read
    // only the 30-byte ZIP header, eight name bytes and twenty MIME bytes.
    // Never inflate entries or walk arbitrary archives during folder scans.
    static boolean epubHeader(InputStream in)throws IOException{
        if(in==null)return false;
        byte[] head=new byte[58];
        for(int offset=0;offset<head.length;){
            int n=in.read(head,offset,head.length-offset);
            if(n<=0)return false;
            offset+=n;
        }
        return head[0]=='P'&&head[1]=='K'&&head[2]==3&&head[3]==4&&
                (head[6]&1)==0&&head[8]==0&&head[9]==0&&
                head[26]==8&&head[27]==0&&head[28]==0&&head[29]==0&&
                "mimetypeapplication/epub+zip".equals(new String(head,30,28,UTF_8));
    }
    final class Saf implements Scan.Provider {
        final Uri tree;
        final String[] columns={Document.COLUMN_DOCUMENT_ID,Document.COLUMN_DISPLAY_NAME,
                Document.COLUMN_MIME_TYPE,Document.COLUMN_SIZE,Document.COLUMN_LAST_MODIFIED};
        Saf(Uri tree){this.tree=tree;}
        Scan.Node parse(Cursor cursor){return parse(cursor,false);}
        private Scan.Node parse(Cursor c,boolean single){
            int doc=c.getColumnIndex(Document.COLUMN_DOCUMENT_ID),display=c.getColumnIndex(Document.COLUMN_DISPLAY_NAME),
                type=c.getColumnIndex(Document.COLUMN_MIME_TYPE),bytes=c.getColumnIndex(Document.COLUMN_SIZE),
                modified=c.getColumnIndex(Document.COLUMN_LAST_MODIFIED);
            String id=doc<0?null:c.getString(doc);
            if(single&&(id==null||id.isEmpty())){
                try{id=DocumentsContract.getDocumentId(tree);}catch(IllegalArgumentException e){id=tree.toString();}
            }
            require(id!=null&&!id.isEmpty(),"文件来源未返回文档标识");
            String mime=type<0?null:c.getString(type),name=display<0?null:c.getString(display);
            if(single&&mime==null)mime=resolver.getType(tree);
            boolean dir=Document.MIME_TYPE_DIR.equals(mime);
            Uri uri=single?tree:DocumentsContract.buildDocumentUriUsingTree(tree,id);
            if(!dir){
                name=sourceName(name,id,mime);
                String lower=name.toLowerCase(Locale.ROOT);
                if(!supported(name)&&(single||lower.endsWith(".zip")||lower.endsWith(".epub.bin")||
                        lower.indexOf('.')<0&&(mime==null||mime.isEmpty()||mime.contains("zip")||mime.equals("application/octet-stream")))){
                    try(InputStream in=resolver.openInputStream(uri)){
                        if(epubHeader(in))name=name.replaceFirst("(?i)(?:[.]epub)?[.](zip|bin)$","")+".epub";
                    }catch(IOException|SecurityException ignored){/* A non-book must not invalidate the entire tree. */}
                }
            }
            if(name==null||name.isEmpty())name="未命名";
            return new Scan.Node(docKey(tree,id),uri.toString(),name,dir,
                    bytes<0||c.isNull(bytes)?-1:c.getLong(bytes),modified<0||c.isNull(modified)?0:c.getLong(modified));
        }
        Scan.Node document()throws IOException{
            try(Cursor c=resolver.query(tree,null,null,null,null)){
                if(c==null||!c.moveToFirst())throw new FileNotFoundException();
                Scan.Node file=parse(c,true);
                require(!file.directory&&novelName(file.name),"请选择 TXT 或 EPUB 小说文件");
                return file;
            }
        }
        private void complete(Cursor cursor)throws IOException{
            Bundle extras=cursor.getExtras();
            if(extras.getBoolean(DocumentsContract.EXTRA_LOADING))throw new IOException("来源仍在加载，请稍后刷新");
            if(extras.get(DocumentsContract.EXTRA_ERROR)!=null)throw new IOException("来源未能完整返回目录，请稍后刷新");
        }
        Scan.Node root()throws IOException{
            Uri u=DocumentsContract.buildDocumentUriUsingTree(tree,rootId(tree));
            try(Cursor c=resolver.query(u,columns,null,null,null)){
                if(c==null||!c.moveToFirst())throw new FileNotFoundException();
                complete(c);
                Scan.Node n=parse(c);
                require(n.directory&&!n.name.matches("(?i)downloads?"),"仅可选择专用的书籍子目录");return n;
            }
        }
        @Override public List<Scan.Node> children(String uri)throws IOException{
            Uri target=DocumentsContract.buildChildDocumentsUriUsingTree(tree,DocumentsContract.getDocumentId(Uri.parse(uri)));
            ArrayList<Scan.Node> nodes=new ArrayList<>();
            try(Cursor c=resolver.query(target,columns,null,null,null)){
                if(c==null)throw new IOException("来源暂时离线，请稍后刷新");
                while(c.moveToNext())nodes.add(parse(c));
                complete(c);
            }
            return nodes;
        }
        @Override public boolean hasContent(Entry file)throws IOException{
            try(InputStream in=resolver.openInputStream(Uri.parse(file.uri))){return in!=null&&in.read()!=-1;}
        }
        @Override public void bounds(Entry file)throws IOException{
            try(InputStream in=resolver.openInputStream(Uri.parse(file.uri))){
                BitmapFactory.Options o=new BitmapFactory.Options();o.inJustDecodeBounds=true;
                BitmapFactory.decodeStream(in,null,o);
                file.width=o.outWidth;file.height=o.outHeight;
            }
        }
    }
    boolean granted(Uri tree){
        for(UriPermission p:resolver.getPersistedUriPermissions())if(p.getUri().equals(tree)&&p.isReadPermission())return true;
        return false;
    }
    void release(Uri tree){
        if(granted(tree))try{resolver.releasePersistableUriPermission(tree,Intent.FLAG_GRANT_READ_URI_PERMISSION);}
        catch(SecurityException ignored){}
    }
    // Only book imports take persistent tree grants. A process can die between
    // updating the index and releasing a grant. Never infer emptiness from a broken index.
    private void reconcileGrants(Library lib){
        if(lib.requiresIndexRecovery())return;
        Set<String> bound=new HashSet<>();
        for(Source source:lib.index.sources)bound.add(source.tree);
        for(UriPermission grant:new ArrayList<>(resolver.getPersistedUriPermissions())){
            Uri tree=grant.getUri();
            if(grant.isReadPermission()&&!grant.isWritePermission()&&DocumentsContract.isTreeUri(tree)
                    &&!bound.contains(tree.toString()))release(tree);
        }
        Uri previous=remembered(Folder.BOOKS);
        if(previous!=null&&!bound.contains(previous.toString()))folders.edit().remove(Folder.BOOKS.name()).apply();
    }
    private void unbind(Library lib,Uri tree)throws IOException{
        lib.remove(tree.toString());
        release(tree);
        if(tree.equals(remembered(Folder.BOOKS)))folders.edit().remove(Folder.BOOKS.name()).apply();
    }
    void detach(String uri,Result done){
        scan.execute(()->{
            String msg="";
            try{unbind(await(),Uri.parse(uri));status="已解绑，原书和阅读记录已保留";}
            catch(Exception e){msg=error(e);}
            String report=msg;main.post(()->done.finish(report));
        });
    }
    void refresh(Uri add,String mode,boolean full,Result done){
        if(!scanning.compareAndSet(false,true)){done.finish("扫描进行中，请稍后再试");return;}
        status="正在核对授权";totalFiles=changed=0;
        scan.execute(()->{
            String msg="";
            int errors=0,ignored=0,moved=0,unchanged=0,uncertain=0,missing=0;
            Set<String> txt=new HashSet<>(),epub=new HashSet<>();
            boolean comicOnly=false;
            int unbound=0;
            try{
                Library lib=await();
                List<Source> roots=new ArrayList<>(lib.index.sources);
                // Recheck legacy empty entries first. An offline/error response
                // is not a successful scan and must preserve the old binding.
                if(add==null)roots.sort(Comparator.comparing(source->!source.files.isEmpty()));
                Scan.Node selected=null;
                if(add!=null){
                    boolean file=NOVEL_FILE.equals(mode);
                    if(file)require("content".equals(add.getScheme())&&!DocumentsContract.isTreeUri(add),"请选择手机中的小说文件");
                    else rootId(add);
                    String layout=file?NOVEL_FILE:importLayout(roots,add.toString(),mode);
                    Saf provider=new Saf(add);
                    selected=file?provider.document():provider.root();
                    roots.clear();
                    roots.add(new Source(add.toString(),selected.name,layout));
                }
                for(Source src:roots){
                    Uri tree=Uri.parse(src.tree);
                    try{
                        if(add==null&&!granted(tree))throw new SecurityException();
                        Saf provider=new Saf(tree);
                        boolean file=NOVEL_FILE.equals(src.mode);
                        Scan.Node root=selected!=null?selected:file?provider.document():provider.root();
                        Scan job=new Scan(new Source(src.tree,root.name,src.mode),provider,lib.index,full,
                                (files,folders,skipped)->status="正在扫描 · "+(totalFiles+files)+" 个文件 · "+folders+" 个目录");
                        Source result=file?job.single(root):job.run(root);
                        if(!file&&result.files.isEmpty()){
                            if(job.previous!=null){unbind(lib,tree);unbound++;}
                            else release(tree);
                            ignored+=job.skipped;
                            if(add!=null)msg="未找到支持的书籍，"+(job.previous==null?"文件夹未绑定":"已解绑该文件夹");
                            continue;
                        }
                        // Inspect a new selection with its temporary grant first.
                        if(add!=null&&!granted(tree)){
                            resolver.takePersistableUriPermission(tree,Intent.FLAG_GRANT_READ_URI_PERMISSION);
                            if(!granted(tree))throw new SecurityException();
                        }
                        lib.update(result);
                        if(add!=null&&!file)remember(Folder.BOOKS,tree);
                        for(Entry e:result.files)if(e.text())(e.ext.equals("epub")?epub:txt).add(e.doc);
                        comicOnly|=src.mode.equals("comic");
                        totalFiles+=result.files.size();changed+=job.changed;ignored+=job.skipped;moved+=job.relocated;
                        errors+=job.invalid;uncertain+=job.ambiguous;missing+=job.missing;unchanged+=result.files.size()-job.changed;
                    }catch(Exception e){
                        Source old=null;
                        for(Source before:lib.index.sources)if(before.tree.equals(src.tree))old=before;
                        if(old!=null){
                            Source failed=new Source(old.tree,old.title,old.mode);failed.files.addAll(old.files);
                            failed.scanned=old.scanned;failed.issue=error(e);lib.update(failed);
                        }else if(add!=null)release(tree);
                        errors++;msg=error(e);
                    }
                }
                String counts=" · TXT "+txt.size()+" 本 · EPUB "+epub.size()+" 本";
                status=(full?"完整扫描":"检查完成")+counts+" · "+lib.index.books.size()+" 本 · "+totalFiles+" 个支持文件 · "+
                        changed+" 项检查 · "+unchanged+" 项沿用 · "+ignored+" 项忽略"+
                        (moved>0?" · "+moved+" 项重新定位":"")+(uncertain>0?" · "+uncertain+" 项需手动定位":"")+
                        (missing>0?" · "+missing+" 个旧文件未找到，原记录保留":"")+
                        (unbound>0?" · 已解绑 "+unbound+" 个空目录":"")+
                        (errors>0?" · "+errors+" 项异常":"")+(msg.isEmpty()?"":"\n"+msg);
                if(add!=null&&totalFiles==0&&!msg.isEmpty())status=msg;
                if(add!=null&&msg.isEmpty()&&missing==0&&uncertain==0){
                    status="导入完成"+counts+" · 书库共 "+lib.index.books.size()+" 本"+(errors>0?" · "+errors+" 个文件异常":"");
                    if(comicOnly)status="该目录仅扫描漫画。请在书库管理中点「同时导入小说」。";
                }
            }catch(Exception e){log.failure("scanError",e);msg=error(e);status=msg;}
            finally{scanning.set(false);}
            String report=msg;main.post(()->done.finish(report));
        });
    }
    // Picking an existing grant again is a refresh, including old opt-in filters.
    static String importLayout(List<Source> sources,String tree,String requested){
        for(Source source:sources)if(source.tree.equals(tree)){
            // "mixed" adds novels without reclassifying legacy comic volumes.
            if("comic".equals(source.mode)&&("mixed".equals(requested)||"text".equals(requested)))return "mixed";
            return source.mode;
        }
        require(Arrays.asList(AUTO,"mixed","categories","comic","text","book","versions").contains(requested),
                "请重新选择书籍文件夹");
        return requested;
    }
    // Check the destination tree BEFORE creating a document. Only a known,
    // distinct local directory can receive exports. Source grants stay read-only.
    void export(Uri tree,String file,String mime,WriterTask writer)throws Exception{
        Set<Uri> protectedTrees=new HashSet<>();
        Library lib=await();
        require(!lib.requiresIndexRecovery(),"书库索引异常，请先在书库管理中恢复");
        // A picker hint or a stale Android grant is not a bound book source.
        for(Source source:lib.index.sources)if(!NOVEL_FILE.equals(source.mode))protectedTrees.add(Uri.parse(source.tree));
        String dest=destination(tree,protectedTrees);
        require(file.matches("NS2-(config|progress|results|http|portal)-[0-9]+\\.(json|md|csv)")||file.matches("PaperFerry-Logs-[0-9]+\\.zip"),"导出文件名无效");
        Uri parent=DocumentsContract.buildDocumentUriUsingTree(tree,dest);
        Uri out=DocumentsContract.createDocument(resolver,parent,mime,file);
        if(out==null)throw new IOException("无法创建导出文件");
        try(OutputStream stream=resolver.openOutputStream(out,"w")){
            if(stream==null)throw new IOException("无法写入所选导出目录");
            writer.write(stream);
        }
        remember(file.startsWith("PaperFerry-Logs-")?Folder.LOGS:Folder.BACKUPS,tree);
    }
    static String destination(Uri tree,Set<Uri> sources){
        String dest=rootId(tree);
        final String authority="com.android.externalstorage.documents";
        require(authority.equals(tree.getAuthority())&&dest.indexOf(':')>0&&!dest.contains(".."),
                "请在手机内部存储选择独立的导出文件夹");
        String target=dest.toLowerCase(Locale.ROOT).replace('\\','/');
        for(Uri src:sources){
            String root=rootId(src).toLowerCase(Locale.ROOT).replace('\\','/');
            if(!authority.equals(src.getAuthority())){
                require(!target.matches("[^:]+:downloads?(/.*)?"),"请在 Download 外选择独立的导出目录");
                continue;
            }
            require(!target.equals(root)&&!target.startsWith(root+"/"),"所选文件夹是书库来源或其子目录。请重新选择书库以外的文件夹。");
        }
        return dest;
    }
    interface WriterTask{void write(OutputStream stream)throws Exception;}
    JSONObject readBackup(Uri file)throws Exception{
        require("content".equals(file.getScheme()),"请使用系统文件选择器");
        try(InputStream in=resolver.openInputStream(file)){
            if(in==null)throw new IOException();
            ByteArrayOutputStream bytes=new ByteArrayOutputStream();
            byte[] block=new byte[8192];
            for(int n;(n=in.read(block))!=-1;){
                require(bytes.size()+n<=16*1024*1024,"备份超过 16 MB");
                bytes.write(block,0,n);
            }
            String json=new String(bytes.toByteArray(),UTF_8);
            int level=0;boolean quote=false,escape=false;
            for(int i=0;i<json.length();i++){
                char c=json.charAt(i);
                if(escape){escape=false;continue;}
                if(quote&&c=='\\'){escape=true;continue;}
                if(c=='"')quote=!quote;
                if(!quote&&(c=='{'||c=='['))require(++level<=24,"备份结构无效");
                if(!quote&&(c=='}'||c==']'))require(--level>=0,"备份结构无效");
            }
            require(level==0&&!quote,"备份不完整");
            return new JSONObject(json);
        }
    }
}
