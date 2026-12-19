package lab.ns2;

import java.io.*;
import java.util.*;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import org.json.*;
import static java.nio.charset.StandardCharsets.UTF_8;

/** Local input mapping and JSON helpers. */
final class Records {
    final File dir;
    Diagnostics log=Diagnostics.OFF;
    volatile String failure="";
    Records(File dir){this.dir=dir;dir.mkdirs();}
    static JSONObject obj(Object... kv){
        JSONObject j=new JSONObject();
        try {for(int i=0;i<kv.length;i+=2) j.put((String)kv[i],kv[i+1]);}
        catch(JSONException e){throw new IllegalArgumentException(e);}
        return j;
    }
    private void replace(String name,byte[] bytes)throws IOException{
        File temp=new File(dir,name+".tmp");
        try(FileOutputStream out=new FileOutputStream(temp)){out.write(bytes);}
        Files.move(temp.toPath(),new File(dir,name).toPath(),StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);
    }
    synchronized JSONObject settings()throws IOException,JSONException{
        File f=new File(dir,"reader.json");
        JSONObject stored=f.exists()?new JSONObject(new String(Files.readAllBytes(f.toPath()),UTF_8)):new JSONObject();
        return stored.has("keys")?validated(stored):stored;
    }
    synchronized void settings(JSONObject data)throws IOException,JSONException{
        replace("reader.json",validated(data).toString().getBytes(UTF_8));
    }
    static JSONObject validated(JSONObject data)throws IOException,JSONException{
        JSONObject map=data.getJSONObject("keys");
        int delay=data.getInt("delay"),interval=data.getInt("interval");
        String device=data.getString("device");
        String[] names="L R ZL ZR Up Right Down Left A B X Y Plus Minus L3 R3 StickLeft StickRight StickUp StickDown Other".split(" ");
        if(!device.matches("[0-9a-f]{1,8}")||delay<300||delay>2000||interval<150||interval>1500||map.length()!=names.length)
            throw new LabServer.Bad(400);
        JSONObject clean=new JSONObject();
        Set<String> used=new HashSet<>();
        for(String name:names){
            JSONObject row=map.getJSONObject(name);
            String pad=row.getString("pad"),key=row.getString("key"),action=row.getString("action");
            if(name.matches("[ABXY]")){
                clean.put(name,obj("pad","","key","","action","none","confirmed",false));continue;
            }
            if(pad.matches("b[0-3]"))pad="";
            if(key.matches("k(65|66|88|89|96|97|99|100)"))key="";
            if(!pad.matches("(|b([0-9]|[1-3][0-9])|a([0-9]|1[01])[+-])")||
                !key.matches("(|k[0-9]{1,3})")||
                !action.matches("none|prev|next|left|right|up|down|in|out|menu|ok|back|fit|dual|retry|bookmark|toc|recent|favorite|settings")||
                (!pad.isEmpty()&&!used.add(pad))||(!key.isEmpty()&&!used.add(key)))throw new LabServer.Bad(400);
            clean.put(name,obj("pad",pad,"key",key,"action",action,"confirmed",row.getBoolean("confirmed")));
        }
        return obj("device",device,"repeat",data.getBoolean("repeat"),"delay",delay,
            "interval",interval,"keys",clean);
    }
    synchronized void resetSettings()throws IOException{replace("reader.json","{}".getBytes(UTF_8));}
}
