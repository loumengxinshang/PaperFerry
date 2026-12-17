package lab.ns2;

import android.content.*;
import java.util.*;

/** Separate from the optional "start when app opens" preference. Never used by
 * a boot receiver, job or alarm. Only Android can initiate a sticky restart. */
final class ServicePlan {
    private static final String STORE="lan_runtime";
    final int port,proxy,mode,target;
    final String ip;
    volatile String network;
    final boolean serveProxy;
    ServicePlan(int port,boolean enabled,String ip,int proxy,int mode,int target,String network){
        this.port=port;this.ip=ip==null?"":ip;this.proxy=proxy;this.mode=mode;this.target=4;
        serveProxy=enabled;this.network=network==null?"":network;
    }
    static ServicePlan request(Context c,Intent intent,ServicePlan current){
        SharedPreferences settings=c.getSharedPreferences("lab",0);
        int port=current==null?settings.getInt("port",8080):current.port;
        if(LabService.ENABLE.equals(intent.getAction())){
            String ip=intent.getStringExtra("ip");
            return new ServicePlan(port,true,ip,intent.getIntExtra("proxy",8888),
                    intent.getIntExtra("mode",0),intent.getIntExtra("target",4),"");
        }
        if(current!=null){
            if(LabService.DISABLE.equals(intent.getAction()))
                return new ServicePlan(port,false,current.ip,current.proxy,current.mode,current.target,current.network);
            return current;
        }
        return new ServicePlan(port,false,settings.getString("proxyIp",""),8888,0,4,"");
    }
    boolean valid(){
        if(port<1024||port>65535||mode<0||mode>=Portal.Mode.values().length||target<0||target>=Portal.PATHS.length)return false;
        if(serveProxy&&(ip.isEmpty()||proxy==port||proxy<1024||proxy>65535))return false;
        if(!ip.isEmpty())try{Portal.ipv4(ip);}catch(Exception bad){return false;}
        return true;
    }
    boolean matches(Map<String,String> local){
        return ip.isEmpty()||ip.equals("127.0.0.1")||local.containsKey(ip)&&(network.isEmpty()||network.equals(local.get(ip)));
    }
    boolean identify(Map<String,String> local){
        if(!network.isEmpty()||!local.containsKey(ip))return false;
        network=local.get(ip);return true;
    }
    void remember(Context c){
        c.getSharedPreferences(STORE,0).edit().putBoolean("active",true)
            .putBoolean("proxyOn",serveProxy).putString("ip",ip).putInt("web",port)
            .putInt("proxy",proxy).putInt("mode",mode).putInt("target",target).putString("network",network).apply();
    }
    static void clear(Context c){c.getSharedPreferences(STORE,0).edit().clear().apply();}
    static ServicePlan restore(Context c){
        SharedPreferences s=c.getSharedPreferences(STORE,0);
        try{
            if(!s.getBoolean("active",false))return null;
            ServicePlan p=new ServicePlan(s.getInt("web",0),s.getBoolean("proxyOn",false),s.getString("ip",""),
                s.getInt("proxy",0),s.getInt("mode",-1),s.getInt("target",-1),s.getString("network",""));
            return p.valid()?p:null;
        }catch(ClassCastException invalid){return null;}
    }
}
