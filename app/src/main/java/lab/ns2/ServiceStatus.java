package lab.ns2;

import android.app.*;
import android.content.*;
import android.graphics.Paint;
import android.os.*;
import android.text.TextPaint;
import android.text.TextUtils;
import java.util.Locale;

/** A status snapshot has no authority over the server or reading progress. */
final class ServiceStatus {
    static final int ID=8;
    static final String SHOW="lab.ns2.SHOW_SERVICE";
    final Context context;
    private final NotificationManager manager;
    private final TextPaint text=new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private final float width;
    private final PendingIntent open;
    private long sampleAt,lastBytes;
    volatile String speed="0 KB/s",published="";
    private String priorTitle="",priorVolume="",priorLine="";
    ServiceStatus(Context context,long now){
        this.context=context;sampleAt=now;
        manager=context.getSystemService(NotificationManager.class);
        NotificationChannel channel=new NotificationChannel("server","本地阅读服务",NotificationManager.IMPORTANCE_LOW);
        channel.setSound(null,null);channel.enableVibration(false);channel.setShowBadge(false);
        manager.createNotificationChannel(channel);
        Intent page=new Intent(context,MainActivity.class).setAction(SHOW)
                .addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT|Intent.FLAG_ACTIVITY_SINGLE_TOP);
        open=PendingIntent.getActivity(context,1,page,PendingIntent.FLAG_UPDATE_CURRENT|PendingIntent.FLAG_IMMUTABLE);
        float dpi=context.getResources().getDisplayMetrics().density;
        float font=context.getResources().getConfiguration().fontScale;
        text.setTextSize(15*dpi*Math.max(1,font));
        width=Math.max(128,Math.min(242,context.getResources().getConfiguration().screenWidthDp-154))*dpi;
    }
    static String rate(long delta,long ms){
        if(delta<=0||ms<=0)return "0 KB/s";
        double kb=delta*1000.0/ms/1024;
        return kb>=1024?String.format(Locale.ROOT,"%.1f MB/s",kb/1024):Math.round(kb)+" KB/s";
    }
    static String total(long bytes){
        if(bytes<1024)return bytes+" B";
        if(bytes<1024*1024)return String.format(Locale.ROOT,"%.1f KB",bytes/1024.0);
        return String.format(Locale.ROOT,"%.2f MB",bytes/1048576.0);
    }
    static String duration(long ms){
        long sec=Math.max(0,ms/1000);
        return String.format(Locale.ROOT,"%02d:%02d:%02d",sec/3600,sec/60%60,sec%60);
    }
    private static String clean(String s){return s.replaceAll("[\\p{Cntrl}\\u2028\\u2029]+"," ").trim();}
    String book(ReaderHub.Presence p){
        if(p.title.isEmpty())return "";
        String title=clean(p.title),volume=clean(p.volume);
        if(volume.isEmpty()||volume.equals(title))return shorten(title,width);
        String tail=" · "+shorten(volume,width*.65f);
        return shorten(title,Math.max(width*.2f,width-text.measureText(tail)))+tail;
    }
    private String shorten(String s,float available){
        // Cap code points even if a vendor reports zero advance for an unknown glyph.
        int limit=Math.max(2,Math.min(28,(int)(available/Math.max(1,text.getTextSize())*1.5f)));
        if(s.codePointCount(0,s.length())>limit)s=s.substring(0,s.offsetByCodePoints(0,limit-1))+"…";
        return TextUtils.ellipsize(s,text,available,TextUtils.TruncateAt.END).toString();
    }
    Notification initial(){return build("●  启动中      ↑  0 KB/s","");}
    private Notification.Builder base(String status){
        return new Notification.Builder(context,"server")
                .setSmallIcon(R.drawable.pf_notification).setContentIntent(open)
                .setContentTitle(status).setOngoing(true).setOnlyAlertOnce(true)
                .setShowWhen(false).setCategory(Notification.CATEGORY_SERVICE);
    }
    Notification build(String status,String line){
        Notification.Builder b=base(status).setVisibility(Notification.VISIBILITY_PRIVATE)
                .setPublicVersion(base(status).setVisibility(Notification.VISIBILITY_PUBLIC).build());
        if(!line.isEmpty())b.setContentText(line);
        return b.build();
    }
    // Called from the service controller. No polling or socket requests are made for notifications.
    Notification sample(ReaderHub.Presence p,long bytes,long now){
        long ms=now-sampleAt;
        if(ms<1000)return null;
        speed=rate(bytes-lastBytes,ms);sampleAt=now;lastBytes=bytes;
        if(!p.title.equals(priorTitle)||!p.volume.equals(priorVolume)){
            priorLine=book(p);priorTitle=p.title;priorVolume=p.volume;
        }
        String line=priorLine,status="●  "+p.state+"      ↑  "+speed;
        String next=status+"\n"+line;
        if(next.equals(published))return null;
        published=next;return build(status,line);
    }
    void update(Notification next){if(next!=null)manager.notify(ID,next);}
    void dismiss(){manager.cancel(ID);}
}
