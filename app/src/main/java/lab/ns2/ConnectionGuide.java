package lab.ns2;

import android.content.SharedPreferences;
import android.os.Bundle;
import android.os.SystemClock;
import android.view.Gravity;
import android.view.View;
import android.widget.*;
import java.util.*;

/** A phone-only, non-modal walk-through. Opening or leaving it never toggles the service. */
final class ConnectionGuide extends Ui {
    private static final String SEEN="confirmedShelf", IP="confirmedGateway", PORT="confirmedProxyPort";
    private static final String HOME="guideHomeShown", REMINDER="guideReminderPending";
    private enum Page {
        FIRST, MULTI, MISSING, READY, STARTING, FORM, ROUTE, CHECK, HELP, UNAVAILABLE, WINDOW, DONE, END
    }
    private final Services services;
    private final Studio host;
    private final SharedPreferences prefs;
    private Page page, origin=Page.FIRST;
    private boolean prior,expanded,checking,passed,slow;
    private int port,ticket,displayed=-1,failed=-1;
    private String address="",failure="";
    private long since,round;
    private ArrayList<String> before;
    private Map<String,String> choices=Collections.emptyMap();
    private LinearLayout body,footer;
    private final Runnable pulse=this::tick;
    private ReaderHub observed;
    private Portal shownProxy;
    private boolean paused,returned;
    private final Runnable signal=()->ui.post(pulse);
    private void observe(ReaderHub current){
        if(observed==current)return;
        if(observed!=null&&observed.linkChanged==signal)observed.linkChanged=null;
        observed=current;
        if(current!=null)current.linkChanged=signal;
    }

    ConnectionGuide(Services services){
        super(services.main);this.services=services;host=services.host;prefs=services.options;
    }
    static void confirm(SharedPreferences prefs,String address,int port,boolean home){
        Portal p=running();
        if(p!=null&&address.equals(p.address)&&port==p.port)remember(prefs,address,port,home);
    }
    private static boolean hasSeenHome(SharedPreferences prefs){
        // Older versions stored a single confirmation. Do not re-onboard those users.
        return prefs.getBoolean(HOME,prefs.getBoolean(SEEN,false));
    }
    static synchronized void remember(SharedPreferences prefs,String address,int port,boolean home){
        if(address.isEmpty()||"127.0.0.1".equals(address)||port<=0)return;
        boolean seen=hasSeenHome(prefs);
        SharedPreferences.Editor edit=prefs.edit().putBoolean(SEEN,true).putBoolean(HOME,seen||home)
            .putString(IP,address).putInt(PORT,port);
        if(home&&!seen)edit.putBoolean(REMINDER,true);
        edit.apply();
    }
    boolean known(){return prefs.getBoolean(SEEN,false);}
    boolean hasSeenHome(){return hasSeenHome(prefs);}
    void showReminder(){
        if(paused||!host.ready||!a.hasWindowFocus()||!prefs.getBoolean(REMINDER,false))return;
        host.main.toast("以后可在「服务 → 连接向导」重新查看教程");
        prefs.edit().remove(REMINDER).apply();
    }
    private boolean active(){return live()&&host.ready&&host.page.equals("guide")&&page!=null;}
    private ReaderHub.Client connected(boolean includeHidden){
        Portal p=running();
        return p==null||p.web.hub==null?null:p.web.hub.portalClient(p,includeHidden);
    }
    private boolean online(){return connected(false)!=null;}
    private boolean recent(){return connected(true)!=null;}
    private boolean reconnect(){return prior&&known()&&!recent();}
    private static Portal running(){
        LabServer web=LabService.server;
        Portal p=web==null?null:web.portal;
        if(p==null||!web.listening()||!p.listening()||"127.0.0.1".equals(p.address))return null;
        // During a gateway change the old proxy may still be shutting down.
        return web.readerAddress.isEmpty()||web.readerAddress.equals(p.address)?p:null;
    }
    private boolean bound(){
        Portal p=running();
        return p!=null&&address.equals(p.address)&&port==p.port;
    }
    void leave(){
        if(page==null)return;
        observe(null);ui.removeCallbacks(pulse);
        host.content.setKeepScreenOn(false);
        ++ticket;page=null;shownProxy=null;body=footer=null;before=null;checking=expanded=passed=slow=false;
        address=failure="";displayed=failed=-1;origin=Page.FIRST;
    }
    void save(Bundle b){
        if(page==null)return;
        // Troubleshooting choices, especially the recovery instructions, are never restored.
        Page main=base();
        b.putString("guidePage",main.name());b.putBoolean("guidePrior",prior);
        b.putString("guideAddress",address);b.putInt("guidePort",port);
        b.putStringArrayList("guideBefore",before);
    }
    void restore(Bundle b){
        if(b==null||!b.containsKey("guidePage"))return;
        prior=known()&&b.getBoolean("guidePrior");
        address=b.getString("guideAddress","");port=b.getInt("guidePort");
        before=b.getStringArrayList("guideBefore");
        String saved=b.getString("guidePage");
        page="WAIT".equals(saved)?Page.FORM:Page.valueOf(saved);
        choices=gateways(Services.addresses());
        if(page==Page.STARTING)page=running()==null?Page.READY:Page.FORM;
        if(page==Page.READY&&!choices.containsKey(address))page=Page.MULTI;
        if(page==Page.MULTI&&choices.isEmpty())page=Page.MISSING;
        since=SystemClock.elapsedRealtime();
    }
    void pause(){
        paused=true;observe(null);ui.removeCallbacks(pulse);
    }
    void resume(){
        paused=false;returned=before!=null;
        if(returned&&active())detect();
        else if(active())tick();
    }
    private Page base(){
        switch(page){
            case HELP:case ROUTE:case UNAVAILABLE:case WINDOW:case CHECK:return origin;
            case END:return Page.DONE;
            default:return page;
        }
    }
    boolean back(){
        if(page==null)return false;
        switch(page){
            case UNAVAILABLE:case WINDOW:go(Page.HELP);break;
            case HELP:case ROUTE:case CHECK:go(origin);break;
            case END:go(Page.DONE);break;
            case MISSING:case READY:case MULTI:go(Page.FIRST);break;
            default:return false;
        }
        return true;
    }
    private void go(Page next){
        if(!active())return;
        if(checking&&next!=Page.CHECK){++ticket;checking=false;}
        if(next==Page.HELP||next==Page.ROUTE||next==Page.CHECK)origin=base();
        page=next;since=SystemClock.elapsedRealtime();failed=-1;slow=expanded=false;
        host.draw(false,0);
    }
    private void openForm(){
        Portal p=running();
        if(p==null){detect();return;}
        address=p.address;port=p.port;go(Page.FORM);
    }
    void show(){
        theme();
        shownProxy=running();
        if(page==null){
            prior=known();since=SystemClock.elapsedRealtime();
            page=shownProxy!=null?Page.FORM:Page.FIRST;
            // Reopening the guide while connected should still show the tutorial.
            if(hasSeenHome()&&online()){origin=Page.DONE;page=Page.ROUTE;}
        }
        // Keep the proposed address separate from the address the console must enter.
        if(shownProxy!=null&&(page==Page.FORM||page==Page.DONE)){
            address=shownProxy.address;port=shownProxy.port;
        }
        if(!paused)observe(Services.hub());
        if(before!=null&&returned&&!paused)ui.post(()->{if(active()&&before!=null)detect();});
        if(page==Page.UNAVAILABLE&&!reconnect())page=Page.HELP;
        if(page==Page.DONE&&!recent()){
            prior=known();page=bound()?Page.FORM:Page.FIRST;
        }
        if(page==Page.FORM){
            if(online())page=Page.DONE;
            else if(!bound()){page=Page.CHECK;origin=Page.FIRST;passed=false;failure="服务或热点地址有变化，请重新核对。";}
        }
        header();
        int start=host.content.getChildCount(),previous=displayed;
        displayed=-1;
        switch(page){
            case FIRST:first();break;
            case MULTI:multiple();break;
            case MISSING:missing();break;
            case READY:ready();break;
            case STARTING:starting();break;
            case FORM:form();break;
            case ROUTE:route();break;
            case CHECK:report();break;
            case HELP:help();break;
            case UNAVAILABLE:recovery();break;
            case WINDOW:window();break;
            case DONE:done();break;
            case END:end();break;
        }
        host.content.setKeepScreenOn(page==Page.FORM&&displayed==0);
        if(previous>=0&&previous!=displayed&&(page==Page.FORM||page==Page.DONE)){
            for(int i=start;i<host.content.getChildCount();i++)animate(host.content.getChildAt(i));
        }
    }
    private void header(){
        LinearLayout top=group(host.content,true,13);
        iconButton(top,"close","退出向导，返回首页",()->host.tab("home"));
        if(width()>=360){
            ImageView mark=new ImageView(a);mark.setImageResource(R.drawable.pf_brand);
            top.addView(mark,dp(30),dp(30));space(top,9,0);
        }
        flex(label(top,"连接 Switch 2",width()<360?17:19,fg,true));
        if(page!=Page.HELP)link(top,"遇到问题",()->go(Page.HELP));
        // Viewing diagnostics or a progress page is not a connection event.
        Page main=base();
        int current=0;
        if(main==Page.DONE&&recent())current=2;
        else if(main==Page.FORM||page==Page.ROUTE||
                (page==Page.CHECK||page==Page.WINDOW||page==Page.UNAVAILABLE)&&shownProxy!=null)current=1;
        LinearLayout rail=group(host.content,true,20);
        String[] steps={"手机热点","主机设置","进入书架"};
        for(int i=0;i<3;i++){
            if(i>0)space(rail,6,0);
            LinearLayout item=group(rail,false,0);flex(item);
            View bar=new View(a);bar.setBackground(round(i<=current?accent:mix(muted,bg,.81f),2));
            item.addView(bar,params(F,dp(4),8));
            TextView title=label(item,steps[i],13,i<=current?accent:muted,i==current);
            title.setGravity(Gravity.CENTER);
            if(i==current)title.setContentDescription("当前步骤，"+steps[i]);
        }
        footer=group(host.bar,false,0);
        padding(footer,Math.max(12,(width()-772)/2),3);
        host.bar.setBackgroundColor(bg);host.bar.setElevation(0);
    }
    private void title(String name,String description){
        label(host.content,name,width()<360?21:23,fg,true);
        TextView sub=label(host.content,description,15,muted,false);
        sub.setPadding(0,dp(8),0,dp(17));sub.setLineSpacing(dp(4),1);
        body=tile(host.content);padding(body,15,6);
    }
    private void hint(String text){note(host.content,text).setLineSpacing(dp(4),1);}
    private void primary(String text,Runnable run){action(footer,text,true,run).setMinHeight(dp(49));}
    private void secondary(String text,Runnable run){link(footer,text,run).setMinHeight(dp(44));}
    private void divider(){
        if(body.getChildCount()==0)return;
        View line=new View(a);line.setBackgroundColor(mix(muted,card,.81f));body.addView(line,F,Math.max(1,dp(.7f)));
    }
    private void option(String name,Runnable run){divider();setting(body,name,"",run);}
    private void field(String key,String value,boolean big,boolean highlight){
        divider();
        LinearLayout row=group(body,true,0);padding(row,0,9);row.setMinimumHeight(dp(47));
        TextView k=label(row,key,14,fg,false);
        TextView v=label(row,value,big?27:14,highlight||big?accent:fg,true);
        if(highlight){v.setBackground(round(tint,8));padding(v,8,4);}
        v.setGravity(Gravity.END|Gravity.CENTER_VERTICAL);
        if(!big){flex(k);return;}
        // Do not auto-size inside a wrap-content TextView. Some Android builds
        // measure a short first line and clip the remaining IPv4 octets.
        v.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        v.setTextDirection(View.TEXT_DIRECTION_LTR);v.setMaxLines(1);
        int room=dp(Math.min(width()-36,760)-30);
        int inset=v.getPaddingLeft()+v.getPaddingRight()+dp(3);
        float natural=v.getPaint().measureText(value);
        if(k.getPaint().measureText(key)+dp(16)+natural+inset>room){
            row.setOrientation(LinearLayout.VERTICAL);
            v.setLayoutParams(params(F,W,0));
            if(natural>room-inset)v.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX,
                v.getTextSize()*Math.max(1,room-inset)/natural);
        }else flex(k);
    }
    private void step(int index,String text,int state){
        divider();
        LinearLayout row=group(body,true,0);padding(row,0,12);
        TextView dot=label(row,state==2?"✓":String.valueOf(index),14,state==1?onAccent:state==2?accent:muted,true);
        dot.setGravity(Gravity.CENTER);dot.setBackground(round(state==1?accent:state==2?tint:soft,15));
        dot.setLayoutParams(params(dp(30),dp(30),0));space(row,12,0);
        flex(label(row,text,15,state==1?accent:fg,state==1));
    }

    // VPNs, mobile data, link-local and loopback addresses are not hotspot gateways.
    static Map<String,String> gateways(Map<String,String> all){
        Map<String,String> out=new LinkedHashMap<>();
        for(Map.Entry<String,String> e:all.entrySet()){
            String name=e.getValue().toLowerCase(Locale.ROOT),ip=e.getKey();
            if(name.matches("(tun|tap|ppp|rmnet|ccmni|clat|wg|v4-|ipsec|lo|p2p).*"))continue;
            if(ip.matches("(10|192\\.168|172\\.(1[6-9]|2[0-9]|3[01]))\\..*"))out.put(ip,name);
        }
        return out;
    }
    static String suggest(Map<String,String> local,List<String> priorAddresses){
        List<String> fresh=new ArrayList<>(),hotspots=new ArrayList<>();
        for(Map.Entry<String,String> pair:local.entrySet()){
            String name=pair.getValue();
            if(priorAddresses!=null&&!priorAddresses.contains(pair.getKey()))fresh.add(pair.getKey());
            if(name.matches("(ap|softap|swlan|wlan1|wlan2|br_ap|ap_br)[0-9_]*"))hotspots.add(pair.getKey());
        }
        if(fresh.size()==1&&(hotspots.isEmpty()||hotspots.contains(fresh.get(0))))return fresh.get(0);
        if(fresh.size()>1||hotspots.size()>1)return "";
        if(hotspots.size()==1)return hotspots.get(0);
        // A remembered address can now belong to a different Wi-Fi network.
        return local.size()==1?local.keySet().iterator().next():"";
    }
    private void first(){
        title("先打开手机热点","只在自己的加密热点上开启阅读服务。同一网络的设备也能访问书架。");
        step(1,"打开手机的「个人热点」，设置密码。",1);
        step(2,"返回纸渡，检查新出现的地址。",0);
        step(3,"拿起主机，连上这个热点。",0);
        hint("暂时不用改主机的网络设置。");
        primary("打开热点设置",()->{
            returned=false;before=new ArrayList<>(Services.addresses().keySet());services.hotspot();
        });
        secondary("我的热点已经开了",this::detect);
    }
    private void detect(){
        choices=gateways(Services.addresses());
        String ip=suggest(choices,before);
        before=null;
        if(ip.isEmpty())go(choices.isEmpty()?Page.MISSING:Page.MULTI);
        else select(ip);
    }
    private void select(String ip){
        address=ip;
        Portal p=running();
        port=p!=null&&address.equals(p.address)?p.port:prefs.getInt("proxyPort",8888);
        go(Page.READY);
    }
    private void choose(){
        choices=gateways(Services.addresses());go(choices.isEmpty()?Page.MISSING:Page.MULTI);
    }
    private void multiple(){
        title("先核对一下热点网关","主机连好手机热点后，查看连接详情中的「网关」。点选下面和它相同的一项。");
        for(String ip:choices.keySet())option(ip,()->select(ip));
        option("都对不上",()->go(Page.MISSING));
        hint("看「网关」，别抄主机自己的 IP 地址。");
        primary("重新检查手机地址",this::detect);
        secondary("返回上一步",()->go(Page.FIRST));
    }
    private void missing(){
        title("手机上没找到同一个地址","请先确认主机连的是这台手机的热点。");
        step(1,"检查手机热点是否仍开启。",1);
        step(2,"在主机上重新选择这个热点。",0);
        step(3,"核对网关后重新检测。",0);
        hint("地址对不上时，向导不会启动服务。");
        primary("重新检测",this::detect);
        if(choices.isEmpty())secondary("返回热点设置",()->go(Page.FIRST));
        else secondary("重新选地址",this::choose);
    }
    private boolean differentIp(){return known()&&!address.equals(prefs.getString(IP,address));}
    private boolean differentPort(){return known()&&port!=prefs.getInt(PORT,port);}
    private void ready(){
        boolean ip=differentIp(),changed=differentPort();
        title(ip?"这次的热点地址变了":changed?"这次的代理端口变了":"找到一个可能的热点地址",
            ip||changed?"确认后再启动服务。主机上只需改动发生变化的字段。":"请确认主机连的是这台手机的热点。");
        if(ip)field("上次连接",prefs.getString(IP,""),false,false);
        field(ip?"这次的地址":"推荐地址",address,true,ip);
        if(changed)field("上次端口",String.valueOf(prefs.getInt(PORT,port)),false,false);
        field("代理端口",String.valueOf(port),true,changed);
        hint("请用主机连接详情里的「网关」核对。手机连着其他 Wi-Fi 时，地址也可能来自那个网络。");
        primary(bound()?"查看代理填写值":"启动阅读服务",this::start);
        secondary("核对其他地址",this::choose);
    }
    private void start(){
        if(!gateways(Services.addresses()).containsKey(address)){go(Page.MISSING);return;}
        if(bound()){inspect(true);return;}
        LabServer web=LabService.server;
        int webPort=prefs.getInt("port",8080);
        if(port==webPort||web!=null&&port==web.port||port<1024||port>65535||webPort<1024||webPort>65535){
            failure="端口冲突或超出范围。请到「服务 → 会话与高级设置」选择两个不同的可用端口。";
            passed=false;go(Page.CHECK);return;
        }
        services.launch(address);go(Page.STARTING);
    }
    private void starting(){
        title("正在启动阅读服务","热点保持开启，手机会自动检查本机服务。");
        step(1,"确认热点地址",2);step(2,"启动并检查网页与代理服务",1);
        ui.removeCallbacks(pulse);ui.postDelayed(pulse,300);
        secondary("返回服务",()->host.tab("service"));
    }
    private void inspect(boolean automatic){
        if(checking)return;
        Portal p=running();
        if(!automatic&&p!=null){address=p.address;port=p.port;}
        checking=true;passed=false;failure="";
        int request=++ticket;
        LabServer web=LabService.server;
        String ip=address;
        if(!automatic)go(Page.CHECK);
        Page startPage=page;
        store.reads.execute(()->{
            boolean local=gateways(Services.addresses()).containsKey(ip),ping=Services.ping(web);
            ui.post(()->{
                if(request!=ticket||!active())return;
                checking=false;
                if(page!=startPage)return;
                if(web==null||LabService.server!=web)failure="阅读服务尚未启动或已停止。请重新检查热点并启动服务。";
                else if(!local)failure="手机的热点地址有变化。请重新核对主机上的网关。";
                else if(!ping)failure="本机网页没有响应。请到服务页重启阅读服务，核对端口是否被占用。";
                else if(!bound())failure="网页有响应，代理未就绪。请核对热点并开启代理。";
                else passed=true;
                if(automatic&&passed)openForm();
                else go(Page.CHECK);
            });
        });
    }
    private void pair(){
        if(shownProxy==null)return;
        String ip=shownProxy.address;int actualPort=shownProxy.port;
        field("服务器",ip,true,known()&&!ip.equals(prefs.getString(IP,ip)));
        field("端口",String.valueOf(actualPort),true,known()&&actualPort!=prefs.getInt(PORT,actualPort));
    }
    private void form(){
        ReaderHub.Link l=link();
        displayed=phase(l);round=l==null?0:l.round;failed=l==null?-1:l.failed;
        if(displayed>0){progress();return;}
        title("在主机上填写代理","互联网设置 → 手机热点 → 更改设置");
        field("代理服务器设置","开启",false,true);pair();field("自动验证","关闭",false,true);
        if(differentIp()||differentPort())label(host.content,"只需更新标出的"+(differentIp()?(differentPort()?"服务器和端口":"服务器"):"端口")+"。",14,accent,true);
        hint("保存后，在主机上选择「连接到此网络」。");
        secondary("找不到这个页面",()->go(Page.ROUTE));
    }
    private void route(){
        title("先选中已经连过的热点","在 Switch 2 上打开「设置 → 互联网 → 互联网设置」。");
        step(1,"找到手机热点，先用密码连接一次。",1);
        step(2,"再次点这个热点，选择「更改设置」。",0);
        step(3,"向下找到「代理服务器设置」。",0);
        GuidePicture.add(this,host.content,shownProxy);
        if(shownProxy!=null){body=tile(host.content);pair();}
        if(origin==Page.DONE&&recent()){
            hint("开启代理，填入服务器和端口，关闭自动验证。保存后选「连接到此网络」，出现验证提示时点 OK。");
            primary("完成",()->host.tab("home"));
        }else{
            hint("只修改这个热点的设置。");
            primary(running()!=null?"查看需要填写的值":"检查热点地址",this::openForm);
            secondary("返回上一步",host::back);
        }
    }

    private ReaderHub.Link link(){
        ReaderHub h=Services.hub();
        return h==null?null:h.connection();
    }
    private int phase(ReaderHub.Link l){
        // Direct browser joins also use the hub, but skip the proxy entirely.
        return l==null||shownProxy==null||shownProxy.checks.get()==0||(l.mask&1)==0?0:Math.min(3,l.done);
    }
    void tick(){
        if(!active()||paused)return;
        observe(Services.hub());
        long now=SystemClock.elapsedRealtime();
        if(page==Page.STARTING){
            if(checking)return;
            if(bound()){inspect(true);return;}
            if(now-since>=9000){
                String reason=LabService.state+" "+LabService.portalState;
                failure=reason.contains("占用")?"端口被占用。请到「服务 → 会话与高级设置」更换冲突的端口。":
                    reason.contains("权限")?"手机限制了服务启动，请检查应用权限。":"服务尚未就绪。请核对热点地址和服务页的运行状态。";
                passed=false;go(Page.CHECK);
            }else{ui.removeCallbacks(pulse);ui.postDelayed(pulse,300);}
            return;
        }
        Portal current=running();
        if((page==Page.DONE||page==Page.ROUTE&&origin==Page.DONE)&&!recent()){
            prior=known();
            if(current==null)go(Page.FIRST);
            else openForm();
            return;
        }
        if(current!=shownProxy){
            if(current!=null&&page==Page.FORM){openForm();return;}
            if(page==Page.ROUTE||page==Page.WINDOW||page==Page.DONE){host.redraw();return;}
        }
        if(page!=Page.FORM&&page!=Page.CHECK)return;
        if(online()){go(Page.DONE);return;}
        if(!bound()){
            if(page!=Page.CHECK||passed){
                passed=false;failure="服务或热点地址有变化，请重新核对。";go(Page.CHECK);
            }
            return;
        }
        if(page==Page.CHECK)return;
        ReaderHub.Link l=link();int progress=phase(l);
        if(l==null)return;
        if(progress!=displayed||l.failed!=failed||l.round!=round){
            if(progress==0||l.round!=round)expanded=false;
            since=now;slow=false;host.draw(false,0);
        }else if(progress>0&&!slow&&now-since>=15000){slow=true;host.redraw();}
    }
    private void progress(){
        String[] names={"已收到主机请求","请在主机上点 OK","正在打开书架"};
        String[] tasks={"收到主机请求","手机回复","发送书架页面","主机显示书架"};
        label(host.content,names[displayed-1],width()<360?21:23,fg,true);
        if(expanded){body=tile(host.content);pair();}
        body=tile(host.content);
        for(int i=0;i<tasks.length;i++)step(i+1,tasks[i],i<displayed?2:i==displayed?1:0);
        if(slow||failed>=0){
            String[] advice={"请保持热点开启，在主机上重新连接。",
                "没有看到验证提示？请检查主机连接的热点和代理设置。",
                "请保持主机窗口可见，空白时可关闭窗口再重连。"};
            label(host.content,advice[displayed-1],14,alert,false);
            primary("运行手机自检",()->inspect(false));
        }
        secondary(expanded?"收起代理设置":"查看代理设置",()->{expanded=!expanded;host.redraw();});
    }
    private void report(){
        if(checking){
            title("正在运行手机自检","正在检查本机网页和代理服务。");
            step(1,"等待本机响应",1);secondary("返回上一步",host::back);return;
        }
        if(passed&&bound()){
            title(phase(link())==0?"手机正常，还没收到主机请求":"手机服务正常","请在主机上确认连的是手机热点，再核对下面两项。");
            field("本机网页","有响应",false,true);field("代理服务","运行中",false,true);pair();
            hint("两项都一致？保存后重新点「连接到此网络」。手机自检无法确认主机上的输入。");
            primary("返回主机设置",this::openForm);
        }else{
            title("检查手机服务","本机检查未通过，先解决下面的问题。");
            step(1,failure.isEmpty()?"代理地址待核对，请重新检测。":failure,1);
            option("重新运行自检",()->inspect(false));
            primary("重新检查热点地址",this::detect);
            secondary("返回服务",()->host.tab("service"));
        }
    }
    private void help(){
        title("主机上看到了什么？","选最接近的一项。");
        option("保存后没有出现登录提示",()->inspect(false));
        if(reconnect()){
            option("刚打开就提示「无法使用该功能」",()->{if(reconnect())go(Page.UNAVAILABLE);else openForm();});
            option("读了约 20 分钟，窗口关了",()->go(Page.WINDOW));
        }
        option("主机的网关和手机对不上",this::choose);
        option("找不到代理设置",()->go(Page.ROUTE));
        option("手机锁屏后断连",services::powerHelp);
        option("标记问题并导出双端日志",this::logs);
        hint("已填写的内容会保留。");
        primary("回到刚才的步骤",host::back);
    }
    private void logs(){
        if(!store.log.enabled){
            confirm("当前未开启日志","可在日志导出中开启记录，重现问题后再标记。","前往日志导出",()->host.go("logs"));
            return;
        }
        store.log.phone("phone","markProblem");host.main.chooseExport(40);
    }
    private void recovery(){
        title("主机提示「无法使用该功能」","短时间内多次长时间阅读后，有用户在重新进入时遇到这个提示。可按下面的实测方法尝试恢复。");
        step(1,"记下代理设置。让主机连接能正常上网的 Wi-Fi。若还用原热点，先关闭纸渡代理，必要时把 DNS 改回自动。",0);
        step(2,"在主机上打开 Nintendo eShop，等商店首页加载完成后再退出。",1);
        step(3,"确认手机阅读服务和代理都在运行。主机连回手机热点，恢复代理设置，保存并重连。",0);
        hint("仍然无法进入时，记下错误码和时间。");
        link(host.content,"标记问题并导出双端日志",this::logs);
        primary("查看代理填写值",this::openForm);secondary("返回问题列表",host::back);
    }
    private void window(){
        Portal p=running();
        boolean same=p!=null&&p.address.equals(prefs.getString(IP,""))&&p.port==prefs.getInt(PORT,0);
        title(same?"只需重新连接一次":"先核对手机服务","系统约 20 分钟会关窗。手机热点和阅读服务保持开启。");
        field("手机服务",p==null?"检查服务":"正在运行",false,true);
        if(p!=null){field("代理设置",same?"与上次一致":"有变化",false,true);pair();}
        step(1,"在主机上选择原热点，点「连接到此网络」。",1);
        step(2,"出现登录提示后点 OK。",0);
        hint("能匹配时会回到原页，否则点「继续阅读」。");
        primary("返回主机设置",this::openForm);
        secondary("地址变了",this::choose);
    }
    private void done(){
        TextView check=label(host.content,"✓",32,accent,true);
        check.setGravity(Gravity.CENTER);check.setBackground(round(tint,32));
        LinearLayout.LayoutParams mark=params(dp(64),dp(64),15);
        mark.gravity=Gravity.CENTER_HORIZONTAL;
        check.setLayoutParams(mark);
        TextView success=label(host.content,"已连接到 Switch 2",22,fg,true);
        success.setGravity(Gravity.CENTER);
        primary("完成",()->host.tab("home"));
        secondary("如何结束连接",()->go(Page.END));
    }
    private void end(){
        title("结束本次阅读","确认阅读位置已保存后，再关闭服务。");
        step(1,"关闭手机上的阅读服务。",1);
        step(2,"到主机的热点设置，恢复原来的代理。",0);
        hint("也可以继续保持服务，稍后回来阅读。");
        primary("返回已连接页面",host::back);
        secondary("前往服务页",()->host.tab("service"));
    }
}
