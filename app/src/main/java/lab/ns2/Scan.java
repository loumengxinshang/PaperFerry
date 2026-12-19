package lab.ns2;

import java.io.*;
import java.util.*;
import static lab.ns2.Catalog.*;

/** Only the adapter knows about SAF. A failed directory never replaces a good index. */
final class Scan {
    interface Provider {
        List<Node> children(String dir)throws Exception;
        void bounds(Entry file)throws Exception;
        default boolean hasContent(Entry file)throws IOException{return false;}
    }
    interface Listener {void progress(int files,int folders,int skipped);}
    static final class Node {
        final String id,uri,name;
        final boolean directory;
        final long size,time;
        Node(String id,String uri,String name,boolean directory,long size,long time){
            this.id=id;this.uri=uri;this.name=safe(name);this.directory=directory;
            this.size=size;this.time=time;
        }
    }
    final Source result,previous;
    final Provider provider;
    final boolean full;
    final Listener listener;
    final Catalog prior;
    final Set<String> visited=new HashSet<>();
    final Map<String,Entry> old=new HashMap<>();
    int skipped,changed,invalid,relocated,ambiguous,missing;
    Scan(Source source,Provider provider,Catalog prior,boolean full,Listener listener){
        this.provider=provider;this.full=full;this.prior=prior;this.listener=listener;
        result=new Source(source.tree,source.title,source.mode);
        Source last=null;
        for(Source s:prior.sources)if(s.tree.equals(source.tree)){last=s;break;}
        previous=last;
        if(last!=null)for(Entry e:last.files)old.put(e.doc,e);
    }
    Source run(Node root)throws Exception{
        walk(root,"",new ArrayList<>());
        Work.separate(result);
        reconcile();
        result.scanned=System.currentTimeMillis();
        listener.progress(result.files.size(),visited.size(),skipped);
        return result;
    }
    Source single(Node file)throws Exception{
        if(file.directory||!novelName(file.name))throw new IllegalArgumentException("请选择 TXT 或 EPUB 小说文件");
        accept(file,file.name,Collections.emptyList());
        reconcile();result.scanned=System.currentTimeMillis();
        return result;
    }
    void walk(Node dir,String path,List<String> chain)throws Exception{
        if(!visited.add(dir.id))return;
        if(chain.size()>96)throw new IOException("目录过深，请选择更接近书籍的文件夹");
        chain.add(dir.id);
        List<Node> items=provider.children(dir.uri);
        for(Node n:items){
            if(Thread.currentThread().isInterrupted())throw new InterruptedIOException();
            if(n.directory){walk(n,path+n.name+"/",chain);continue;}
            if(!result.accepts(n.name)){skipped++;continue;}
            accept(n,path+n.name,chain);
            if(result.files.size()%32==0)listener.progress(result.files.size(),visited.size(),skipped);
        }
        chain.remove(chain.size()-1);
    }
    private void accept(Node n,String path,List<String> chain)throws Exception{
        Entry e=new Entry(n.id,n.uri,path,n.size,n.time);
        e.classify(result,chain);
        Entry before=prior.docs.get(n.id);
        boolean same=!full&&before!=null&&e.modified>0&&before.modified==e.modified
                &&before.size==e.size&&e.ext.equals(before.ext)&&before.problem.isEmpty();
        if(same){e.width=before.width;e.height=before.height;}
        else {
            changed++;
            if(n.size==0){
                try{if(!e.text()||!provider.hasContent(e))e.problem="空文件，请检查来源";}
                catch(IOException|SecurityException ex){e.problem="无法读取小说，请检查来源和授权";}
            }
            else if(e.image())try{
                provider.bounds(e);
                if(e.width<=0||e.height<=0)e.problem="图像损坏或格式无法读取";
            }catch(Exception bad){e.problem="无法读取尺寸，请检查图片和授权";}
            if(!e.problem.isEmpty())invalid++;
        }
        result.files.add(e);
    }

    // Keep provider identities first. Size and timestamp are only a relocation
    // hint inside the same grant. Never join two current books by title.
    void reconcile(){
        Map<String,List<Entry>> absent=new HashMap<>(),fresh=new HashMap<>();
        Set<String> present=new HashSet<>(),liveBooks=new HashSet<>(),liveVersions=new HashSet<>(),liveVolumes=new HashSet<>();
        Map<String,Set<String>> b=new HashMap<>(),v=new HashMap<>(),p=new HashMap<>(),ids=new HashMap<>();
        Map<String,Entry> matches=new HashMap<>();
        for(Entry e:result.files){
            present.add(e.doc);liveBooks.add(e.book);liveVersions.add(e.version);liveVolumes.add(e.vol);
            Entry before=prior.docs.get(e.doc);
            if(before!=null){
                if(previous!=null&&!previous.mode.equals(result.mode)
                        &&!(previous.mode.equals("comic")&&result.mode.equals("mixed")))continue;
                matches.put(e.doc,before);
                if(!old.containsKey(e.doc)&&!e.regrouped){
                    e.original=before.original;e.section=before.section;e.versionName=before.versionName;
                }
            }else if(e.size>0&&e.modified>0)fresh.computeIfAbsent(e.fingerprint(),k->new ArrayList<>()).add(e);
        }
        for(Entry e:old.values())if(!present.contains(e.doc)){
            missing++;
            if(e.size>0&&e.modified>0)absent.computeIfAbsent(e.fingerprint(),k->new ArrayList<>()).add(e);
        }
        for(Map.Entry<String,List<Entry>> pair:fresh.entrySet()){
            List<Entry> missing=absent.get(pair.getKey());
            if(missing==null)continue;
            if(missing.size()!=1||pair.getValue().size()!=1){ambiguous++;continue;}
            Entry from=missing.get(0),to=pair.getValue().get(0);
            if(!from.versionName.equals(to.versionName)||!from.book.equals(to.book)&&liveBooks.contains(from.book)
                    ||!from.version.equals(to.version)&&liveVersions.contains(from.version)
                    ||!from.name().equals(to.name())&&!from.folder().equals(to.folder())){
                ambiguous++;continue;
            }
            matches.put(to.doc,from);relocated++;this.missing--;
        }
        for(Entry e:result.files){
            Entry m=matches.get(e.doc);if(m==null)continue;
            b.computeIfAbsent(e.book,k->new HashSet<>()).add(m.book);
            v.computeIfAbsent(e.version,k->new HashSet<>()).add(m.version);
            p.computeIfAbsent(e.vol,k->new HashSet<>()).add(m.vol);
            ids.computeIfAbsent(e.doc,k->new HashSet<>()).add(m.id);
        }
        Map<String,String> bookKeys=unique(b,liveBooks),versionKeys=unique(v,liveVersions),volumeKeys=unique(p,liveVolumes);
        Map<String,String> imageKeys=unique(ids,present);
        for(Entry e:result.files){
            Entry m=matches.get(e.doc);
            if(m!=null)e.added=m.added;
            e.id=imageKeys.getOrDefault(e.doc,e.doc);
            e.book=bookKeys.getOrDefault(e.book,e.book);
            e.version=versionKeys.getOrDefault(e.version,e.version);
            e.vol=volumeKeys.getOrDefault(e.vol,e.vol);
            if(m!=null&&m.vol.equals(e.vol)&&m.doc.equals(e.doc)){
                if(!m.priorBook.isEmpty()){
                    e.priorBook=m.priorBook;e.priorEdition=m.priorEdition;
                }else if(e.regrouped&&(!m.book.equals(e.book)||!m.version.equals(e.version))){
                    e.priorBook=m.book;e.priorEdition=m.version;
                }
            }
        }
    }
    private static Map<String,String> unique(Map<String,Set<String>> changes,Set<String> live){
        Map<String,String> result=new HashMap<>();
        Map<String,Integer> counts=new HashMap<>();
        for(Set<String> set:changes.values())for(String s:set)counts.put(s,counts.getOrDefault(s,0)+1);
        for(Map.Entry<String,Set<String>> row:changes.entrySet())if(row.getValue().size()==1){
            String dest=row.getValue().iterator().next();
            if(counts.get(dest)==1||dest.equals(row.getKey()))result.put(row.getKey(),dest);
        }
        // A renamed book may keep the id derived from its previous path.
        // If that path is reused, the unrelated new book gets a disjoint id.
        Set<String> reserved=new HashSet<>(result.values());
        for(String raw:live)if(!result.containsKey(raw)&&reserved.contains(raw)){
            int i=0;String alternate;
            do{alternate=key("reused:"+raw+":"+(++i));}while(live.contains(alternate)||reserved.contains(alternate));
            result.put(raw,alternate);reserved.add(alternate);
        }
        return result;
    }
}
