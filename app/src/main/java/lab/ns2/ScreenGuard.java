package lab.ns2;

import android.content.*;
import android.app.ActivityManager;
import android.net.*;
import android.os.*;

/** All registration and power operations run on the service main thread. */
final class ScreenGuard {
    static final long LEASE=30*60_000L,RENEW=10*60_000L;
    final LabService owner;
    final PowerManager power;
    PowerManager.WakeLock cpu;
    long renewedAt;
    boolean receiverRegistered;
    ConnectivityManager connectivity;
    ConnectivityManager.NetworkCallback network;
    volatile boolean held,interactive,idle,exempt,restricted,powerSaver;
    // Java-side isHeld() and a platform enabled/disabled signal have different
    // meanings. Older devices may not provide the latter.
    volatile int platformLock=-1;
    private boolean observingLock;
    @android.annotation.TargetApi(33)
    private static final class StateApi {
        static void observe(ScreenGuard guard,boolean enabled){
            guard.cpu.setStateListener(guard.owner.getMainExecutor(),enabled?guard::reported:null);
        }
    }
    void reported(boolean enabled){
        if(owner.stopping||cpu==null||platformLock==(enabled?1:0))return;
        platformLock=enabled?1:0;
        owner.changed("唤醒状态");
    }
    final BroadcastReceiver screen=new BroadcastReceiver(){
        @Override public void onReceive(Context context,Intent intent){
            if(owner.stopping)return;
            inspect();owner.changed("电源状态");
        }
    };
    ScreenGuard(LabService service){owner=service;power=owner.getSystemService(PowerManager.class);}
    void start(){
        inspect();
        IntentFilter changes=new IntentFilter(Intent.ACTION_SCREEN_OFF);
        changes.addAction(Intent.ACTION_SCREEN_ON);
        changes.addAction(PowerManager.ACTION_DEVICE_IDLE_MODE_CHANGED);
        changes.addAction(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED);
        try{
            if(Build.VERSION.SDK_INT>=33)owner.registerReceiver(screen,changes,Context.RECEIVER_NOT_EXPORTED);
            else owner.registerReceiver(screen,changes);
            receiverRegistered=true;
        }catch(RuntimeException ignored){/* Periodic inspection remains active. */}
        try{
            connectivity=owner.getSystemService(ConnectivityManager.class);
            network=new ConnectivityManager.NetworkCallback(){
                @Override public void onAvailable(Network n){owner.changed("网络可用");}
                @Override public void onLost(Network n){owner.changed("网络变化");}
                @Override public void onLinkPropertiesChanged(Network n,LinkProperties properties){owner.changed("网卡变化");}
            };
            connectivity.registerDefaultNetworkCallback(network);
        }catch(RuntimeException ignored){network=null;}
    }
    void inspect(){
        try{
            interactive=power.isInteractive();idle=power.isDeviceIdleMode();
            powerSaver=power.isPowerSaveMode();
            exempt=power.isIgnoringBatteryOptimizations(owner.getPackageName());
        }catch(RuntimeException ignored){exempt=false;}
        if(Build.VERSION.SDK_INT>=28)try{
            ActivityManager apps=owner.getSystemService(ActivityManager.class);
            restricted=apps!=null&&apps.isBackgroundRestricted();
        }catch(RuntimeException ignored){restricted=false;}
    }
    void maintain(long now){
        if(owner.stopping)return;
        try{
            if(cpu==null){
                cpu=power.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK,"PaperFerry:LocalReading");
                cpu.setReferenceCounted(false);
                if(Build.VERSION.SDK_INT>=33)try{
                    StateApi.observe(this,true);observingLock=true;
                }catch(RuntimeException ignored){/* Keep the timed lease even without OEM callbacks. */}
            }
            if(!cpu.isHeld()||now-renewedAt>=RENEW){
                // Renew before expiry even if the current page has been idle.
                // A stalled controller still has a finite safety timeout.
                cpu.acquire(LEASE);renewedAt=now;
            }
            held=cpu.isHeld();
        }catch(RuntimeException denied){held=false;}
    }
    String description(){
        if(!held)return "保障未生效，请检查后台限制";
        if(platformLock==0)return "系统已暂停唤醒锁，请检查省电策略";
        if(idle&&!exempt)return "系统深度休眠，网络可能暂停";
        if(restricted)return "已持锁 · 系统限制后台运行";
        if(powerSaver&&!exempt)return "已持锁 · 系统省电模式已开启";
        return exempt?"已开启 · Android 休眠部分豁免":"已开启 · 受系统省电策略约束";
    }
    void close(){
        if(Build.VERSION.SDK_INT>=33&&observingLock)try{StateApi.observe(this,false);}catch(RuntimeException ignored){}
        observingLock=false;platformLock=-1;
        try{if(cpu!=null&&cpu.isHeld())cpu.release();}catch(RuntimeException ignored){}
        held=false;cpu=null;
        if(network!=null)try{connectivity.unregisterNetworkCallback(network);}catch(RuntimeException ignored){}
        network=null;connectivity=null;
        if(receiverRegistered)try{owner.unregisterReceiver(screen);}catch(RuntimeException ignored){}
        receiverRegistered=false;
    }
}
