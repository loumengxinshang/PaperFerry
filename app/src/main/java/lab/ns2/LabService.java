package lab.ns2;

import android.app.*;
import android.content.*;
import android.content.res.AssetManager;
import android.os.*;
import java.io.*;
import java.util.concurrent.*;
import static lab.ns2.Records.obj;

public final class LabService extends Service {
    static volatile LabServer server;
    static volatile String state="已停止";
    static volatile String portalState="认证代理未启动";
    static final String ENABLE="lab.ns2.PORTAL",DISABLE="lab.ns2.BROWSEDNS";
    static final String STOP="lab.ns2.STOP";
    private static final ExecutorService serial=new ThreadPoolExecutor(0,1,1,TimeUnit.SECONDS,new LinkedBlockingQueue<>());
    volatile boolean stopping;
    private static Records records;
    static synchronized Records records(Context c){
        if(records==null){
            records=new Records(c.getFilesDir());
            android.content.SharedPreferences p=c.getSharedPreferences("lab",0);
            records.log=new Diagnostics(new java.io.File(c.getNoBackupFilesDir(),"diagnostics"),
                    p.getBoolean("logging",true),p.getBoolean("logDetails",false));
        }
        return records;
    }
    static String error(Context context,String phase,int port,Exception failure){
        String reason=failure instanceof java.net.BindException?"端口已占用，请修改端口或关闭冲突服务":
                failure instanceof SecurityException?"请核对前台服务权限和后台限制":"请检查系统限制和服务设置";
        String kind=failure.getClass().getSimpleName();
        String hint=phase+" · "+reason;
        return hint;
    }
    @Override public IBinder onBind(Intent i){return null;}
    static volatile LabService active;
    static volatile int userStops;
    static final long HEALTH=12_000L;
    final Handler main=new Handler(Looper.getMainLooper());
    final String instance=java.util.UUID.randomUUID().toString().substring(0,8);
    volatile ServicePlan wanted;
    volatile LabServer owned;
    volatile long since;
    volatile String gatewayNote="";
    volatile boolean recovering;
    ScreenGuard guard;
    ServiceStatus notification;
    private long nextCheck,attemptAt,webRetryAt,uptimeSince,lastSuspended;
    private int failures;
    private String lastFault="";
    private boolean foreground;
    private final Runnable periodic=()->pulse("");
    private final Runnable networkChange=()->pulse("网络检查");
    private final Runnable listenFailure=()->pulse("监听中断");
    static void stopByUser(Context c){
        userStops++;
        ServicePlan.clear(c);
        LabService current=active;
        if(current!=null)current.shutdown(true);
        c.stopService(new Intent(c,LabService.class));
    }
    @Override public int onStartCommand(Intent intent,int flags,int startId){
        if(stopping)return START_NOT_STICKY;
        if(intent!=null&&STOP.equals(intent.getAction())){
            userStops++;
            shutdown(true);stopSelf();return START_NOT_STICKY;
        }
        ServicePlan before=wanted;
        boolean restore=intent==null;
        if(restore||LabService.DISABLE.equals(intent.getAction())&&before==null)before=ServicePlan.restore(this);
        if((restore||DISABLE.equals(intent.getAction()))&&before==null){
            stopSelfResult(startId);return START_NOT_STICKY;
        }
        ServicePlan plan=restore?before:ServicePlan.request(this,intent,before);
        if(plan==null||!plan.valid()){
            if(wanted!=null)return START_STICKY;
            state="启动失败 · 请核对网关及端口";shutdown(true);stopSelf();return START_NOT_STICKY;
        }
        if(!foreground){
            state="启动中";
            since=SystemClock.elapsedRealtime();
            uptimeSince=SystemClock.uptimeMillis();
            recovering=restore;
            try{
                notification=new ServiceStatus(this,since);
                startForeground(ServiceStatus.ID,notification.initial());
                foreground=true;
            }catch(RuntimeException e){
                state="启动失败 · "+error(this,"前台通知",0,e);shutdown(true);stopSelf();return START_NOT_STICKY;
            }
            active=this;
            guard=new ScreenGuard(this);
            guard.start();
        }
        wanted=plan;plan.remember(this);
        guard.maintain(SystemClock.elapsedRealtime());
        serial.execute(()->{
            if(stopping||wanted!=plan)return;
            webRetryAt=attemptAt=0;failures=0;lastFault="";
            ensure(plan,restore?"系统恢复":"启动或更新");
        });
        schedule(1100);
        return START_STICKY;
    }
    private void schedule(long delay){
        main.removeCallbacks(periodic);
        if(!stopping)main.postDelayed(periodic,delay);
    }
    // Debounce default-network callbacks. A tethering interface may change
    // without a new default route, including when the phone is fully offline.
    void changed(String event){
        if(stopping)return;
        if(event.equals("监听中断")){
            main.removeCallbacks(listenFailure);main.postDelayed(listenFailure,250);
        }else if(event.equals("电源状态")||event.equals("唤醒状态")){
            main.post(()->pulse(event));
        }else{
            main.removeCallbacks(networkChange);main.postDelayed(networkChange,700);
        }
    }
    void pulse(String event){
        if(stopping||wanted==null||guard==null)return;
        long now=SystemClock.elapsedRealtime();
        boolean inspect=now>=nextCheck||!event.isEmpty();
        if(inspect){
            nextCheck=now+HEALTH;
            guard.inspect();guard.maintain(now);
            if(event.isEmpty())inspection.compareAndSet(null,event);else inspection.set(event);
        }
        // Preserve a pending health check when the serial worker is still busy.
        // Backoff deadlines are checked on every sample, even without a route event.
        if(queued.compareAndSet(false,true))serial.execute(()->{
            try{
                if(stopping||wanted==null)return;
                String cause=inspection.getAndSet(null);
                long elapsed=SystemClock.elapsedRealtime();
                boolean retry=attemptAt>0&&elapsed>=attemptAt||webRetryAt>0&&elapsed>=webRetryAt;
                if(cause!=null||retry||owned!=null&&!owned.listening()&&webRetryAt==0)
                    ensure(wanted,cause==null?"":cause);
                LabServer web=owned;
                if(stopping)return;
                ReaderHub.Presence status=web!=null&&web.listening()?web.hub.presence():new ReaderHub.Presence("等待恢复");
                if(web!=null&&cause!=null)web.hub.expire();
                Notification update=notification.sample(status,web==null?0:web.bytes.get(),SystemClock.elapsedRealtime());
                if(update!=null)main.post(()->{
                    if(stopping||active!=this)return;
                    try{notification.update(update);}
                    catch(RuntimeException denied){notification.published="";}
                });
            }finally{
                queued.set(false);
                if(!stopping&&inspection.get()!=null)main.post(periodic);
            }
        });
        schedule(owned==null||!notification.speed.equals("0 KB/s")?1100:1600);
    }
    private final java.util.concurrent.atomic.AtomicBoolean queued=new java.util.concurrent.atomic.AtomicBoolean();
    private final java.util.concurrent.atomic.AtomicReference<String> inspection=new java.util.concurrent.atomic.AtomicReference<>();
    private LabServer startWeb(ServicePlan plan)throws Exception{
        SharedPreferences p=getSharedPreferences("lab",0);
        AssetManager a=getAssets();
        LabServer.Assets assets=new LabServer.Assets(){
            public InputStream open(String name)throws IOException{return a.open(name,AssetManager.ACCESS_STREAMING);}
            public long size(String name)throws IOException{
                try(InputStream in=open(name)){return in.available();}
            }
        };
        LabServer fresh=new LabServer(assets,records(this),obj(),plan.port,plan.ip.equals("127.0.0.1"),PhoneStore.get(this).await());
        fresh.hub.clock=SystemClock::elapsedRealtime;
        fresh.hub.onOpened=(address,port,home)->{
            if(server==fresh&&!stopping)ConnectionGuide.confirm(p,address,port,home);
        };
        fresh.listenerLost=()->changed("监听中断");
        return fresh;
    }
    private void fault(String phase,int port,Exception failure){
        String name=phase+failure.getClass().getSimpleName();
        if(!lastFault.equals(name))error(this,phase,port,failure);
        lastFault=name;
        attemptAt=SystemClock.elapsedRealtime()+Math.min(60_000L,2000L<<Math.min(failures++,5));
    }
    private void giveUp(ServicePlan plan,String message){
        if(stopping||wanted!=plan)return;
        portalState=state="启动失败 · "+message;
        main.post(()->{
            if(stopping||wanted!=plan)return;
            shutdown(true);stopSelf();
        });
    }
    /** Runs only on serial. Never replace a healthy web listener on a route change. */
    void ensure(ServicePlan plan,String reason){
        if(stopping||plan==null||plan!=wanted)return;
        long now=SystemClock.elapsedRealtime();
        java.util.Map<String,String> addresses=Services.addresses();
        check(plan,reason,now,addresses);
    }
    void check(ServicePlan plan,String reason,long now,java.util.Map<String,String> addresses){
        if(stopping||plan!=wanted||plan==null)return;
        boolean valid=plan.matches(addresses);
        String note=valid?"":"网关或网卡已变化，请核对热点地址";
        boolean changed=!note.equals(gatewayNote);
        gatewayNote=note;
        if(changed)webRetryAt=attemptAt=0;
        if(valid&&plan.identify(addresses))main.post(()->{
            if(!stopping&&wanted==plan)plan.remember(this);
        });
        if(owned==null&&!valid){
            portalState="等待原热点恢复";
            if(!recovering||now-since>=120_000)giveUp(plan,note);
            return;
        }
        if(attemptAt>now&&owned==null)return;
        if(owned==null){
            try{
                LabServer fresh=startWeb(plan);
                if(stopping||plan!=wanted){fresh.close();return;}
                owned=fresh;server=fresh;state="服务运行中";recovering=false;
                attemptAt=0;failures=0;lastFault="";
            }catch(Exception failure){
                if(stopping||plan!=wanted)return;
                if(recovering&&now-since<120_000){fault("恢复网页",plan.port,failure);return;}
                giveUp(plan,error(this,"网页监听",plan.port,failure));return;
            }
        }
        LabServer web=owned;
        if(stopping||plan!=wanted)return;
        web.readerAddress=valid?plan.ip:"";
        if(!web.listening()&&valid&&now>=webRetryAt){
            try{web.repair();state="服务运行中";webRetryAt=0;}
            catch(IOException exception){
                if(webRetryAt==0)error(this,"恢复网页",web.port,exception);
                state="等待网页恢复";webRetryAt=now+10_000;
            }
        }
        if(!valid||!plan.serveProxy){
            attemptAt=0;
            if(web.portal!=null)web.stopPortal();
            portalState=!plan.serveProxy?"代理已关闭 · 网页服务保留":"等待原网关，网页服务保留";
            return;
        }
        Portal p=web.portal;
        if(p!=null&&p.listening()&&p.address.equals(plan.ip)&&p.port==plan.proxy){
            Portal.Config cfg=new Portal.Config(plan.mode,plan.target);
            if(cfg.mode!=p.config.mode||!cfg.path.equals(p.config.path))p.configure(cfg);
            portalState="认证代理运行中";
            return;
        }
        if(now<attemptAt||stopping||wanted!=plan)return;
        web.stopPortal();
        try{
            Portal proxy=new Portal(web,records(this),plan.ip,plan.proxy,new Portal.Config(plan.mode,plan.target));
            if(stopping||wanted!=plan){proxy.close();return;}
            web.portal=proxy;portalState="认证代理运行中";
            attemptAt=0;failures=0;lastFault="";

        }catch(Exception failure){
            records(this).log.failure("proxyStartFailed",failure);
            portalState=Portal.diagnosis(failure);
            fault("认证代理",plan.proxy,failure);
        }
    }
    // Android elapsedRealtime includes deep sleep, uptimeMillis excludes it.
    // Cumulative within this service instance only. Not a cause attribution.
    long suspended(long elapsed,long uptime){
        return Math.max(0,(elapsed-since)-(uptime-uptimeSince));
    }
    void shutdown(boolean explicit){
        if(explicit)ServicePlan.clear(this);
        if(stopping)return;
        stopping=true;wanted=null;
        main.removeCallbacksAndMessages(null);
        if(guard!=null)guard.close();
        if(foreground){stopForeground(STOP_FOREGROUND_REMOVE);foreground=false;}
        if(notification!=null)notification.dismiss();
        if(!state.startsWith("启动失败"))state="正在停止";
        serial.execute(()->{
            LabServer old=owned;
            if(old!=null){old.close();}
            owned=null;
            if(server==old)server=null;
            if(active==this){
                active=null;
                if(!state.startsWith("启动失败")){
                    portalState="认证代理未启动";state="已停止";
                }
            }
        });
    }
    @Override public void onDestroy(){
        shutdown(false);
        super.onDestroy();
    }
}
