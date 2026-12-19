package lab.ns2;

import java.io.*;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.*;
import static lab.ns2.Reading.require;

/** Private Android cache only. One atomically committed index per file revision
 * and encoding. Live files cannot be evicted. Source grants are checked on open. */
final class NovelIndex {
    private static final int FORMAT=0x50460201;
    private static final long BUDGET=192L<<20;
    private final File root;
    NovelIndex(File cache){
        root=new File(cache,"novel-index");
        if(root.isDirectory()||root.mkdirs())prune(Collections.emptyList());
    }
    private File path(String id,String suffix){return new File(root,id+suffix);}
    private static int count(DataInputStream in,int max)throws IOException{
        int n=in.readInt();
        if(n<0||n>max)throw new IOException("索引失效");
        return n;
    }
    private void remove(String id){
        for(String s:new String[]{".idx",".bin",".epub",".tmp"})path(id,s).delete();
    }
    private void prune(Collection<Novel> live){
        File[] files=root.listFiles();if(files==null)return;
        Set<String> active=new HashSet<>();
        for(Novel n:live)if(n.cacheId!=null)active.add(n.cacheId);
        List<File> cold=new ArrayList<>();long bytes=0;int entries=0;
        for(File f:files){
            if(!f.isFile()||!f.getName().matches("[a-f0-9]{32}\\.(bin|idx|epub|tmp)"))continue;
            String id=f.getName().substring(0,32);
            if(!path(id,".idx").exists()&&!active.contains(id)){f.delete();continue;}
            bytes+=f.length();
            if(f.getName().endsWith(".idx")){entries++;if(!active.contains(id))cold.add(f);}
        }
        cold.sort(Comparator.comparingLong(File::lastModified));
        for(File f:cold){
            if(bytes<=BUDGET&&entries<=4)break;
            String id=f.getName().substring(0,32);
            bytes-=f.length()+path(id,".bin").length()+path(id,".epub").length();
            entries--;remove(id);
        }
    }
    void release(Novel n,Collection<Novel> live){
        n.close();if(n.cacheId!=null)prune(live);
    }
    Novel read(String id,boolean epub){
        File index=path(id,".idx");
        if(!index.isFile())return null;
        try(DataInputStream in=new DataInputStream(new BufferedInputStream(new FileInputStream(index)))){
            require(in.readInt()==FORMAT&&in.readUTF().equals(id),"索引已失效");
            Novel n=new Novel(path(id,".bin"),id);
            if(epub)n.archive=path(id,".epub");
            require(n.text.isFile()&&n.text.length()==in.readLong(),"正文已失效");
            long archive=in.readLong();
            require(!epub||n.archive.isFile()&&n.archive.length()==archive,"插图已失效");
            n.title=in.readUTF();n.author=in.readUTF();n.encoding=in.readUTF();n.cover=in.readUTF();
            for(int i=count(in,4096);i>0;i--)n.pictures.add(in.readUTF());
            int chapters=count(in,Novel.MAX_CHAPTERS);
            for(int i=0;i<chapters;i++){
                Novel.Chapter c=new Novel.Chapter(in.readUTF(),count(in,Novel.MAX_BLOCKS),n.length);
                c.size=count(in,64000000);n.length+=c.size;n.chapters.add(c);
                require(c.size>0&&n.length<=64000000,"章节已失效");
            }
            long seek=0;int parts=count(in,Novel.MAX_BLOCKS),total=0;
            for(int i=0;i<parts;i++){
                Novel.Part p=new Novel.Part();
                p.chapter=count(in,chapters-1);p.start=count(in,n.length);p.size=count(in,Novel.BLOCK);
                p.bytes=count(in,Novel.BLOCK*3);p.styles=count(in,1024);p.seek=seek;
                Novel.Chapter c=n.chapters.get(p.chapter);
                require(p.start+c.start==total&&p.size>0&&p.start+p.size<=c.size&&
                        (p.start>0||c.first==i),"正文位置已失效");
                total+=p.size;seek+=p.bytes+6L*p.styles;n.parts.add(p);
            }
            require(total>0&&total==n.length&&seek==n.text.length()&&in.readInt()==FORMAT&&in.read()==-1,"索引不完整");
            index.setLastModified(System.currentTimeMillis());return n;
        }catch(IOException|RuntimeException bad){remove(id);return null;}
    }
    void publish(String id,Novel n,Collection<Novel> live){
        if(!root.isDirectory()||n.text.length()+(n.archive==null?0:n.archive.length())>BUDGET)return;
        File tmp=path(id,".tmp");
        try{
            try(DataOutputStream out=new DataOutputStream(new BufferedOutputStream(new FileOutputStream(tmp)))){
                out.writeInt(FORMAT);out.writeUTF(id);
                out.writeLong(n.text.length());out.writeLong(n.archive==null?0:n.archive.length());
                out.writeUTF(n.title);out.writeUTF(n.author);out.writeUTF(n.encoding);out.writeUTF(n.cover);
                out.writeInt(n.pictures.size());for(String s:n.pictures)out.writeUTF(s);
                out.writeInt(n.chapters.size());
                for(Novel.Chapter c:n.chapters){out.writeUTF(c.name);out.writeInt(c.first);out.writeInt(c.size);}
                out.writeInt(n.parts.size());
                for(Novel.Part p:n.parts){
                    out.writeInt(p.chapter);out.writeInt(p.start);out.writeInt(p.size);out.writeInt(p.bytes);out.writeInt(p.styles);
                }
                out.writeInt(FORMAT);
            }
            n.text=Files.move(n.text.toPath(),path(id,".bin").toPath(),StandardCopyOption.REPLACE_EXISTING).toFile();
            if(n.archive!=null)n.archive=Files.move(n.archive.toPath(),path(id,".epub").toPath(),StandardCopyOption.REPLACE_EXISTING).toFile();
            Files.move(tmp.toPath(),path(id,".idx").toPath(),StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);
            n.cacheId=id;prune(live);
        }catch(IOException failure){tmp.delete();/* Fall back to the live session's files. */}
    }
}