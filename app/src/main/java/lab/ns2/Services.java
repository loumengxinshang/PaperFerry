package lab.ns2;

import android.app.*;
import android.content.*;
import android.net.Uri;
import android.os.*;
import android.provider.Settings;
import android.view.*;
import android.widget.*;
import java.io.*;
import java.net.*;
import java.util.*;
import org.json.*;
import static lab.ns2.Reading.*;
import static lab.ns2.Records.obj;

/** The network panel reports observed activity separately from command readiness. */
final class Services extends Ui {
    final Studio host;
    final MainActivity main;
    final SharedPreferences options;
    TextView summary,details,stages,live,remoteState,caption,receipt,toggle,remoteSelect,health,protection,traffic;
    Switch compactPower;
    ConnectionStrip connection;
    ReaderHub.Command command;
    String target="",addressNote="";
    LinearLayout controls;
    SeekBar seek;
    boolean dragging,restarting;
    final List<View> buttons=new ArrayList<>();
    Services(Studio studio){
        super(studio.main);host=studio;main=studio.main;options=main.prefs;
    }
    void clear(){
        if(connection!=null){connection.unbind();connection=null;}
        theme();summary=details=stages=live=remoteState=caption=receipt=toggle=remoteSelect=health=null;
        protection=traffic=null;compactPower=null;
        seek=null;buttons.clear();dragging=false;
    }
    static LinkedHashMap<String,String> addresses(){
        LinkedHashMap<String,String> out=new LinkedHashMap<>();
        try{
            for(NetworkInterface network:Collections.list(NetworkInterface.getNetworkInterfaces())){
                if(!network.isUp()||network.isLoopback())continue;
                for(InetAddress addr:Collections.list(network.getInetAddresses()))if(addr instanceof Inet4Address&&
                        (addr.isSiteLocalAddress()||addr.isLinkLocalAddress()))out.put(addr.getHostAddress(),network.getName());
            }
        }catch(Exception ignored){}
        return out;
    }
    String automatic(Map<String,String> local){
        String saved=options.getString("proxyIp","");
        if(local.containsKey(saved))return saved;
        String candidate="";
        for(Map.Entry<String,String> pair:local.entrySet()){
            if(pair.getValue().toLowerCase(Locale.ROOT).matches("(ap|softap|swlan|wlan1|wlan2)[0-9_]*")){
                if(!candidate.isEmpty())return "";
                candidate=pair.getKey();
            }
        }
        return saved.isEmpty()?candidate:"";
    }
    void chooseIp(Runnable after){
        Map<String,String> ips=addresses();
        List<String> values=new ArrayList<>(ips.keySet()),labels=new ArrayList<>();
        for(String value:values)labels.add(value+"  ·  "+ips.get(value));
        labels.add("手动输入热点网关");
        choose("核对 NS2 显示的热点网关",labels.toArray(new String[0]),n->{
            if(n==values.size())input("手动指定","手机热点 IPv4",options.getString("proxyIp",""),false,ip->{
                try{
                    Portal.ipv4(ip);
                    if(!ips.containsKey(ip)&&!ip.equals("127.0.0.1")){toast("该地址暂未绑定本机，请先确认热点已开");return;}
                    remember(ip,after);
                }catch(Exception e){toast("请输入有效的本机 IPv4");}
            });
            else remember(values.get(n),after);
        });
    }
    void remember(String ip,Runnable next){options.edit().putString("proxyIp",ip).apply();addressNote="";if(next!=null)next.run();else host.redraw();}
    int targetPath(){return 4;}
    void start(boolean auto){
        if(LabService.server!=null||LabService.active!=null||LabService.state.equals("启动中"))return;
        Map<String,String> local=addresses();String ip=automatic(local);
        if(ip.isEmpty()){
            addressNote="需核对热点网关，自动启动已暂停";
            if(!auto)chooseIp(()->launch(options.getString("proxyIp","")));else toast(addressNote);
            return;
        }
        launch(ip);
    }
    void launch(String ip){
        int web=options.getInt("port",8080),proxy=options.getInt("proxyPort",8888);
        if(web==proxy){toast("请在高级配置区分网页和代理端口");return;}
        addressNote="";
        options.edit().putString("proxyIp",ip).apply();
        main.launch(new Intent(main,LabService.class).setAction(LabService.ENABLE).putExtra("ip",ip)
                .putExtra("proxy",proxy).putExtra("mode",options.getInt("proxyMode",0)).putExtra("target",targetPath()));
        ui.postDelayed(this::tick,350);
    }
    void power(){
        if(restarting||LabService.state.equals("正在停止"))return;
        if(LabService.server==null&&LabService.active==null)start(false);
        else LabService.stopByUser(main);
        tick();
        ui.postDelayed(this::tick,360);
    }
    void restart(){
        if(restarting)return;
        if(LabService.server==null){start(false);return;}
        restarting=true;LabService.stopByUser(main);
        int ticket=LabService.userStops;
        ui.postDelayed(new Runnable(){int left=55;
            public void run(){
                if(!live()||ticket!=LabService.userStops){restarting=false;return;}
                if(LabService.server==null&&LabService.active==null){restarting=false;start(false);}
                else if(--left>0)ui.postDelayed(this,150);
                else{restarting=false;toast("尚未停止，请稍后重试");}
            }},180);
    }
    void compact(){
        LinearLayout card=tile(host.content);LinearLayout row=group(card,true,0);
        boolean small=width()<365;
        padding(card,small?10:15,11);
        icon(row,"service",small?20:23,accent);space(row,small?6:10,0);
        LinearLayout info=group(row,false,0);flex(info);
        summary=line(info,"阅读服务已停止",16,fg);
        live=line(info,"运行 00:00:00",13,muted);live.setPadding(0,dp(5),0,0);
        summary.setTextSize(small?15:16);live.setTextSize(small?12:13);
        float scale=Math.min(1.2f,a.getResources().getConfiguration().fontScale);
        connection=new ConnectionStrip(a);connection.configure(this,this::tick);
        int room=width()-36-(small?20+26+3:30+33+7)-48;
        int lane=Math.max(75,Math.min(small?88:108,room-Math.round(106*scale)));
        row.addView(connection,new LinearLayout.LayoutParams(dp(lane),dp(63*scale)));
        space(row,small?3:7,0);
        compactPower=new Switch(a);compactPower.setShowText(false);
        compactPower.setGravity(Gravity.CENTER);compactPower.setMinWidth(dp(48));
        compactPower.setContentDescription("启动或停止阅读服务");
        android.content.res.ColorStateList colors=new android.content.res.ColorStateList(
            new int[][]{{android.R.attr.state_checked},{}},new int[]{accent,muted});
        compactPower.setThumbTintList(colors);
        compactPower.setTrackTintList(new android.content.res.ColorStateList(
            new int[][]{{android.R.attr.state_checked},{}},new int[]{mix(accent,this.card,.58f),mix(muted,this.card,.6f)}));
        compactPower.setOnClickListener(v->power());
        row.addView(compactPower,new LinearLayout.LayoutParams(dp(48),dp(48)));
        click(card,()->host.tab("service"));tick();
    }
    void panel(){
        host.top("服务");
        LinearLayout top=tile(host.content);
        summary=label(top,"",21,fg,true);live=note(top,"");
        protection=note(top,"");click(protection,this::powerHelp);traffic=note(top,"");
        space(top,0,7);toggle=action(top,"启动阅读服务",true,this::power);
        space(top,0,9);pair(top,"重新启动",this::restart,"遥控 NS2",()->host.go("remote"));
        details=note(top,"");
        stages=note(top,"");
        LinearLayout connection=tile(host.content);
        setting(connection,"连接指南与常见问题","热点与认证",()->host.go("guide"));
        setting(connection,"个人热点","系统设置",this::hotspot);
        setting(connection,"热点网关",options.getString("proxyIp","手动选择"),()->chooseIp(null));
        setting(connection,"运行自检","检查本机监听",this::check);
        health=note(connection,"仅在受信任的个人热点上开启。书架未设密码，同网设备可能看到书库、阅读漫画和更改进度。结束后请停止服务。");
        heading(host.content,"会话与高级设置");
        LinearLayout advanced=tile(host.content);
        caption=note(advanced,"");
        setting(advanced,"网页端口",String.valueOf(options.getInt("port",8080)),()->number("网页端口",options.getInt("port",8080),1024,65535,n->{
            if(n==options.getInt("proxyPort",8888)){toast("网页与代理端口不能相同");return;}
            options.edit().putInt("port",n).apply();toast("下次启动生效");host.redraw();
        }));
        setting(advanced,"认证代理端口",String.valueOf(options.getInt("proxyPort",8888)),()->number("代理端口",options.getInt("proxyPort",8888),1024,65535,n->{
            if(n==options.getInt("port",8080)){toast("网页与代理端口不能相同");return;}
            options.edit().putInt("proxyPort",n).apply();toast("重启服务后生效");host.redraw();
        }));
        String[] modes={"直接重定向","显示进入按钮","延时跳转","脚本跳转","手动点击"};
        setting(advanced,"认证响应方式",modes[options.getInt("proxyMode",0)],()->choose("认证响应方式",modes,n->{
            options.edit().putInt("proxyMode",n).apply();toast("重启代理后生效");host.redraw();
        }));
        setting(advanced,"仅启动网页服务","保留本地书架",()->{
            if(LabService.server!=null||LabService.active!=null){toast("网页服务已在运行");return;}
            chooseIp(()->main.launch(new Intent(main,LabService.class)));
        });
        setting(advanced,"启动认证代理","同时保留网页",()->{
            LabServer web=LabService.server;
            if(web==null){start(false);return;}
            if(web.readerAddress.isEmpty()){toast("请核对网关并重启服务");return;}
            launch(web.readerAddress);
        });
        setting(advanced,"停止认证代理","保留网页",()->{
            if(LabService.server==null){toast("服务尚未启动");return;}
            main.launch(new Intent(main,LabService.class).setAction(LabService.DISABLE));
        });
        setting(advanced,"后台与锁屏","一次性设置指引",this::powerHelp);
        note(advanced,"服务运行时会申请 CPU 局部唤醒锁，耗电会增加。手机可以正常锁屏，阅读结束后请在此停止服务。");
        tick();
    }
    void powerHelp(){
        dialog("锁屏后仍然断连时")
            .setMessage("先保持手机锁屏，在 NS2 翻一页。能正常阅读就无需更改设置。\n\n1　小米系统中打开应用信息，找到「省电策略」或「电池」，为纸渡（PaperFerry）选择「无限制」。\n\n2　若系统经常结束服务，再检查应用的后台自启动权限。若个人热点也消失，核对热点自动关闭选项。\n\n不同系统的菜单名称可能有差异。修改后再试锁屏翻页。")
            .setPositiveButton("应用信息",(d,n)->{
                try{a.startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,Uri.parse("package:"+a.getPackageName())));}
                catch(Exception e){toast("请在设置中搜索纸渡或 PaperFerry");}
            }).setNeutralButton("电池优化",(d,n)->{
                try{a.startActivity(new Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS));}
                catch(Exception e){toast("请在应用信息中查找省电策略");}
            }).show();
    }
    void hotspot(){
        Intent[] attempts={new Intent().setClassName("com.android.settings","com.android.settings.TetherSettings"),
                new Intent("android.settings.TETHER_SETTINGS"),new Intent(Settings.ACTION_WIRELESS_SETTINGS),new Intent(Settings.ACTION_SETTINGS)};
        for(Intent i:attempts)try{a.startActivity(i);return;}catch(Exception ignored){}
        toast("请在系统设置里打开个人热点");
    }
    void guide(){
        host.top("连接指南与常见问题");
        String[] titles={"打开个人热点","启动阅读服务","连接主机","进入书架"};
        String[] steps={"在手机开启个人热点，设置密码。让 NS2 连接，记下连接详情中的网关 IPv4。",
            "在服务页核对热点网关，启动网页服务和受限认证代理。网页默认 8080，代理默认 8888。",
            "记录 NS2 原有网络设置。IP 和 DNS 保持自动，在该热点设置中启用代理。服务器填手机网关，端口填代理端口，关闭代理认证。保存并重连。",
            "若出现登录提示，打开系统认证窗口进入正式书架。没有提示时核对网关、端口以及服务状态。"};
        for(int i=0;i<4;i++){
            LinearLayout row=group(tile(host.content),true,0);
            icon(row,new String[]{"settings","power","service","books"}[i],34,accent);
            space(row,15,0);LinearLayout desc=group(row,false,0);flex(desc);
            label(desc,(i+1)+"   "+titles[i],17,fg,true);note(desc,steps[i]);
        }
        note(host.content,"读完后请停止服务，关闭临时代理并恢复原网络设置。");
        heading(host.content,"常见问题");
        LinearLayout entry=tile(host.content);
        label(entry,"刚打开就提示「无法使用该功能」",16,fg,true);
        note(entry,"1　记下纸渡代理设置。用 NS2 连接能正常上网的 Wi-Fi，确保该网络未使用纸渡代理。");
        note(entry,"2　打开 Nintendo eShop，等商店页面加载后退出。");
        note(entry,"3　确认手机阅读服务已启动。让 NS2 连回手机热点，按「服务」页恢复代理地址和端口，保存并重新连接。");
        note(entry,"有用户通过以上步骤恢复了连接。日常阅读无需打开 eShop。");
        LinearLayout help=tile(host.content);
        label(help,"没有登录提示",16,fg,true);
        note(help,"在「服务」页点「运行自检」。核对代理是否启动、网关是否变化。主机要填代理端口，默认 8888。");
        label(help,"阅读约 20 分钟后窗口关闭",16,fg,true);
        note(help,"保持热点和手机服务开启，重新连接热点并打开登录窗口。未自动续读时，在书架点「继续阅读」。");
        setting(help,"手机锁屏后断连","后台与锁屏",this::powerHelp);
        action(host.content,"返回服务",true,()->host.tab("service"));
    }
    void check(){
        LabServer web=LabService.server;TextView out=health;
        if(web==null){out.setText("服务尚未启动");return;}
        out.setText("正在检查本机网页和代理…");
        store.io.execute(()->{
            String text;
            try{
                try(Socket socket=new Socket()){
                    socket.connect(new InetSocketAddress("127.0.0.1",web.port),1800);socket.setSoTimeout(1800);
                    socket.getOutputStream().write(("GET /api/ping HTTP/1.1\r\nHost: 127.0.0.1:"+web.port+"\r\n\r\n").getBytes(java.nio.charset.StandardCharsets.US_ASCII));
                    String line=new BufferedReader(new InputStreamReader(socket.getInputStream())).readLine();
                    if(line==null||!line.contains(" 200 "))throw new IOException();
                }
                Portal proxy=web.portal;
                text="本机网页有响应 · ";
                if(proxy==null)text+="代理未启动";
                else if(!proxy.listening()||!addresses().containsKey(proxy.address)&&!proxy.address.equals("127.0.0.1"))text+="代理地址待核对";
                else text+="认证代理正在监听。请在主机确认外部访问。";
            }catch(Exception e){text="网页自检失败，请重新启动并核对端口。";}
            String line=text;ui.post(()->out.setText(line));
        });
    }

    static ReaderHub hub(){LabServer web=LabService.server;return web==null?null:web.hub;}
    static String time(long time){
        return time==0?"暂无":android.text.format.DateFormat.format("MM-dd HH:mm:ss",time).toString();
    }
    void tick(){
        if(!live())return;
        LabServer web=LabService.server;
        ReaderHub hub=web==null?null:web.hub;
        List<ReaderHub.Client> clients=hub==null||toggle==null&&remoteState==null?Collections.emptyList():hub.targets();
        if(summary!=null){
            Portal proxy=web==null?null:web.portal;
            LabService service=LabService.active;
            boolean running=web!=null&&web.listening(),on=running||service!=null&&!service.stopping;
            ReaderHub.Link link=running&&hub!=null&&on&&!restarting&&service!=null&&!service.stopping?hub.connection():null;
            String state=running&&hub!=null?hub.presence().state:on?"等待恢复":"阅读服务已停止";
            if(!running&&LabService.state.startsWith("启动失败"))state=toggle==null?"启动失败":LabService.state;
            if(LabService.state.equals("启动中")||LabService.state.equals("正在停止"))state=LabService.state;
            if(service!=null&&!service.gatewayNote.isEmpty())state="热点待核对";
            long uptime=service!=null?SystemClock.elapsedRealtime()-service.since:running?System.currentTimeMillis()-web.started:0;
            if(connection!=null){
                connection.bind(link==null?null:hub,link,proxy!=null&&proxy.listening());
                if(link!=null&&"连接中断".equals(state))state="等待重连";
                if(connection.completing()&&"已连接".equals(state))state="等待连接";
            }
            if(!state.contentEquals(summary.getText()))summary.setText(state);
            live.setText(a.getString(R.string.uptime,ServiceStatus.duration(uptime)));
            if(compactPower!=null){
                compactPower.setEnabled(!restarting&&!state.equals("正在停止"));
                compactPower.setChecked(on);
            }
            if(toggle!=null){
                toggle.setText(on?"停止阅读服务":"一键启动阅读服务");
                toggle.setEnabled(!restarting&&!state.equals("正在停止"));
                String guard=on&&service!=null&&service.guard!=null?service.guard.description():"未开启";
                protection.setText(a.getString(R.string.guard,guard));
                ScreenGuard power=on&&service!=null?service.guard:null;
                protection.setTextColor(power==null?muted:!power.held||power.platformLock==0||power.restricted||power.idle&&!power.exempt?alert:accent);
                long rendered=web==null?-1:web.rendered.ms;
                traffic.setText(a.getString(R.string.traffic,ServiceStatus.total(web==null?0:web.bytes.get()),
                        rendered<0?"—":rendered+" ms"));
                Map<String,String> current=addresses();
                String ip=proxy==null?automatic(current):proxy.address;
                if(service!=null&&!service.gatewayNote.isEmpty())addressNote=service.gatewayNote;
                else if(service!=null)addressNote="";
                String hotspot=ip.isEmpty()?"未知，请核对网关":current.containsKey(ip)?"本机有相应网卡，热点状态待核对":"网关已变化，请重新选择";
                details.setText(a.getString(R.string.network_details,hotspot,running?web.port:options.getInt("port",8080),
                        proxy==null?options.getInt("proxyPort",8888):proxy.port,
                        proxy==null?Portal.Mode.values()[options.getInt("proxyMode",0)]:proxy.config.mode,
                        ip.isEmpty()?"":"\n"+ip+(proxy==null?"":" → "+proxy.config.path),
                        on?"\n"+LabService.state+" · "+LabService.portalState:"",
                        addressNote.isEmpty()?"":"\n"+addressNote));
                stages.setVisibility(running?View.VISIBLE:View.GONE);
                if(running){
                    boolean connected=!clients.isEmpty();
                    boolean reading=false;
                    for(ReaderHub.Client client:clients)if(!client.novel.reading.isEmpty()||client.reader.frame.has("vol")&&
                            (client.scene.equals("read")||client.scene.equals("menu")))reading=true;
                    String stage=reading?"阅读页已连接":connected?"已进入书架":
                        proxy==null||!proxy.listening()?"认证代理未启动":
                        link==null?"等待服务恢复":link.failed==1?"认证响应失败，请核对热点并重新连接":
                        link.failed==2?"书架加载失败，请重新连接":
                        link.done>=3?"已响应书架请求，等待主机连接":
                        link.done==2?"已发送认证响应，等待访问书架":
                        link.done==1?"已收到网络检测，等待发送响应":"等待主机网络检测";
                    String detail=proxy==null?"":a.getString(R.string.connection_counts,
                            proxy.checks.get(),proxy.responses.get(),proxy.landings.get());
                    stages.setText(a.getString(R.string.connection_progress,stage,detail));
                }
                caption.setText(a.getString(R.string.sessions,clients.size(),
                        hub!=null&&!hub.lastReading.isEmpty()?"\n最近阅读 "+hub.lastReading+" · "+time(hub.lastReadTime):"",
                        "",web!=null&&!web.error.isEmpty()?"\n最近异常 "+web.error:"",
                        time(hub==null?0:hub.lastActivity)));
            }
        }
        if(remoteState!=null){
            ReaderHub.Client chosen=null;
            if(hub!=null&&!hub.selected.isEmpty())target=hub.selected;
            else if(clients.size()==1)target=clients.get(0).reader.id;
            for(ReaderHub.Client c:clients)if(target.equals(c.reader.id))chosen=c;
            boolean available=chosen!=null&&chosen.possible("home");
            remoteState.setText(chosen==null?clients.isEmpty()?"没有可用的阅读页，请先在 NS2 进入正式首页。":"请选择目标阅读页":
                    hub.label(chosen)+(available?"  ·  "+chosen.zoom+"%":"\n请先在目标端打开漫画，等待加载或关闭弹层。"));
            remoteSelect.setText(chosen==null?"选择阅读页":"已选 "+chosen.ip+" · "+target.substring(0,5));
            JSONObject point=chosen==null?obj():chosen.reader.frame;
            boolean sending=command!=null&&command.pending();
            for(View b:buttons){
                String action=(String)b.getTag();boolean ok=available&&!sending&&chosen.possible(action);
                if(action.equals("toc"))((TextView)b).setText(chosen!=null&&chosen.panel.equals("directory")?"收起目录":"目录");
                Catalog.Volume v=host.lib.index.volumes.get(point.optString("vol"));
                if(v==null)ok=false;
                else if(action.equals("dual")&&(point.optBoolean("strip")||v.joined))ok=false;
                else if(action.equals("backVol")||action.equals("nextVol"))ok&=v.adjacent(action.equals("backVol")?-1:1)!=null;
                b.setEnabled(ok);b.setAlpha(ok?1:.38f);
            }
            if(!dragging){
                seek.setEnabled(available&&!sending&&chosen.possible("jump"));seek.setMax(Math.max(1,point.optInt("total")-1));seek.setProgress(Math.max(0,point.optInt("page")-1));
            }
            if(command!=null)receipt.setText(command.label());
        }
    }
    void remote(){
        host.top("NS2 遥控器");
        LinearLayout state=tile(host.content);
        remoteSelect=link(state,"选择阅读页",this::pickTarget);
        remoteState=label(state,"",17,fg,true);
        seek=new SeekBar(a);state.addView(seek,new LinearLayout.LayoutParams(F,dp(50)));
        receipt=note(state,"依据目标页回报更新位置，不传输屏幕画面。");
        seek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener(){
            public void onProgressChanged(SeekBar s,int p,boolean user){if(user)receipt.setText(a.getString(R.string.jump_page,p+1));}
            public void onStartTrackingTouch(SeekBar s){dragging=true;}
            public void onStopTrackingTouch(SeekBar s){dragging=false;send("jump",s.getProgress()+1);}
        });
        controls=tile(host.content);
        keys("prev 上一页 next 下一页");
        keys("backVol 上一卷 nextVol 下一卷");
        keys("smaller 缩小 fit 适屏 larger 放大");
        keys("up 向上 down 向下 left 左移 right 右移");
        keys("dual 单双页 toc 目录 mark 书签");
        keys("home 返回书架");
        note(host.content,"方向键仅在画面可移动时启用。条漫支持上下滚动和前后屏。没有相邻卷、原始跨页或条漫不支持的操作会变灰。目标断开后请重新选择。");
        tick();
    }
    void keys(String items){
        String[] fields=items.split(" ");
        LinearLayout row=group(controls,true,8);
        for(int i=0;i<fields.length;i+=2){
            if(i>0)space(row,7,0);
            String action=fields[i];
            TextView button=action(row,fields[i+1],action.equals("next"),()->send(action,0));
            button.setTag(action);buttons.add(button);
        }
    }
    void pickTarget(){
        ReaderHub hub=hub();List<ReaderHub.Client> clients=hub==null?Collections.emptyList():hub.targets();
        if(clients.isEmpty()){toast("没有可接收的目标");return;}
        choose("选择阅读页",targetNames(hub,clients),i->{target=clients.get(i).reader.id;hub.select(target);command=null;tick();});
    }
    static String[] targetNames(ReaderHub hub,List<ReaderHub.Client> clients){
        String[] names=new String[clients.size()];
        for(int i=0;i<names.length;i++){
            ReaderHub.Client c=clients.get(i);names[i]=c.ip+" · "+c.reader.id.substring(0,5)+"\n"+hub.label(c);
        }
        return names;
    }
    void send(String action,int page){
        ReaderHub hub=hub();
        if(hub==null){toast("当前没有可用服务");return;}
        try{
            command=hub.send(target,action,"",page,0);tick();
            ui.postDelayed(new Runnable(){
                public void run(){
                    if(!live()||remoteState==null||command==null)return;
                    tick();if(command.pending())ui.postDelayed(this,320);
                }
            },250);
        }catch(Exception e){toast(PhoneStore.error(e));}
    }
    void push(JSONObject point){push(this,point);}
    static void push(Ui ui,JSONObject point){
        ReaderHub hub=hub();
        List<ReaderHub.Client> clients=hub==null?Collections.emptyList():hub.targets();
        if(clients.isEmpty()){
            String hint="请启动服务，并让 NS2 通过认证入口进入正式书架。推送无法唤醒已经退出的系统浏览器。";
            if(ui instanceof NativeReader){
                ReaderSheet sheet=new ReaderSheet((NativeReader)ui,"暂无可接收的阅读页",true);
                ui.note(sheet.body,hint);sheet.action("重试",true,()->push(ui,point));return;
            }
            ui.dialog("暂无可接收的阅读页").setMessage(hint)
                .setPositiveButton("重试",(d,n)->push(ui,point)).show();return;
        }
        Pick choose=i->{
            try{
                Catalog.Volume v=hub.library.anyVolume(point.optString("vol"));
                int page=v.ordinal(point.optString("image"),point.optInt("page",1));
                ReaderHub.Command cmd=hub.send(clients.get(i).reader.id,"push",v.id,page,point.optDouble("y",0));
                String place=hub.library.title(v.edition.book)+"\n"+v.edition.name+(v.edition.book.novel?" · 继续阅读":" · "+v.caption()+" · 第 "+page+" 页")+"\n\n";
                if(ui instanceof NativeReader){
                    NativeReader host=(NativeReader)ui;
                    ReaderSheet sheet=new ReaderSheet(host,"推送至 NS2",true);
                    TextView message=ui.note(sheet.body,place+cmd.label());
                    TextView retry=sheet.action("重试",true,()->push(ui,point));
                    retry.setVisibility(View.GONE);
                    ui.ui.post(new Runnable(){
                        public void run(){
                            if(!ui.live()||host.sheet!=sheet)return;
                            hub.expire();message.setText(place.concat(cmd.label()));
                            if(cmd.pending())ui.ui.postDelayed(this,350);
                            else if(!cmd.state.equals("shown"))retry.setVisibility(View.VISIBLE);
                        }
                    });return;
                }
                AlertDialog dialog=ui.dialog("推送至 NS2").setMessage(cmd.label()).setNegativeButton("关闭",null)
                        .setPositiveButton("重试",(d,n)->push(ui,point)).show();
                dialog.getButton(AlertDialog.BUTTON_POSITIVE).setEnabled(false);
                ui.ui.post(new Runnable(){
                    public void run(){
                        if(!ui.live()||!dialog.isShowing())return;
                        hub.expire();
                        dialog.setMessage(place+cmd.label());
                        if(cmd.pending())ui.ui.postDelayed(this,350);
                        else dialog.getButton(AlertDialog.BUTTON_POSITIVE).setEnabled(!cmd.state.equals("shown"));
                    }
                });
            }catch(Exception e){ui.toast(PhoneStore.error(e));}
        };
        if(clients.size()==1)choose.choose(0);else ui.choose("推送至哪个阅读页",targetNames(hub,clients),choose);
    }
}
