/* One input policy for navigation, touch, calibrated channels and phone actions. */
(function(S,doc){
'use strict';
if(!S||!S.reader)return;
var R=S.reader,$=S.$,now=S.now,listen=S.listen,call=S.call;
var cfg,legacy,analogAt=0,quickAt=0,presses={},scrollKey=null,drag=null,ignoreMouse=0,background=false;
var pollTimer,seq=0,pollLimited=false,busy=false,command=null,timeout,ackPending=null;
var recoveryTimer,recoveryPoint,recoveryAttempt=0,lostAt=0,lostCause='',recoveryBusy=false;
var deflected=false,centerStick=false,driver=-1,navAxis='';
function zoomPair(){
    return S.prefs.zoomOrder===0?['in','out']:['out','in'];
}
S.zoomPair=zoomPair;
function shoulders(preset){
    var original=['L','R','ZL','ZR'].map(function(n){return cfg?cfg.keys[n].action:'none';});
    if(!preset)return original;
    var turn=['prev','next'],zoom=zoomPair();
    [0,2].forEach(function(i){
        var pair=original.slice(i,i+2),key=pair.join(' ');
        if(/^(prev next|next prev|left right|right left)$/.test(key))turn=pair;
    });
    return preset===1?zoom.concat(turn):turn.concat(zoom);
}
function mapped(name,action){
    var i=['L','R','ZL','ZR'].indexOf(name);
    if(i<0)return action;
    if(S.novel&&cfg&&cfg.novelMenu)return ['prev','next','out','in'][i];
    if(!S.novel&&(!S.reading||S.panel||S.modal))return action;
    return S.prefs.shoulders?shoulders(S.prefs.shoulders)[i]:action;
}
S.shoulders=shoulders;
S.keyConfig=function(){return cfg;};
S.mappingTimes=function(){return legacy||{};};
function adapt(c,matched){
    legacy=matched?{repeat:c.repeat,delay:c.delay,interval:c.interval}:null;
    var fallback={Plus:'menu',Minus:'toc'};
    if(!matched){
        for(var key in fallback)c.keys[key].action=fallback[key];
        c.keys.StickUp.pad='a1-';c.keys.StickDown.pad='a1+';
    }
    Object.keys(c.keys).forEach(function(name){
        var row=c.keys[name];
        if(/^[ABXY]$/.test(name))c.keys[name]={pad:'',key:'',action:'none',confirmed:false};
        else if(/^b[0-3]$/.test(row.pad))row.pad='';
    });
    cfg=c;configInput();return c;
}
function configInput(){
    if(!cfg)return;
    var p=S.getPrefs(),b=S.item(),custom=S.extend(S.extend({},S.view.custom||{}),b?b.book.prefs:{});
    cfg.repeat=legacy&&custom.repeat===undefined?legacy.repeat:p.repeat!==2;
    cfg.delay=legacy&&custom.delay===undefined?legacy.delay:p.delay;
    cfg.interval=legacy&&custom.interval===undefined?legacy.interval:p.interval;
    cfg.accelerate=p.repeat===0;cfg.vertical=!!R.strip;
    cfg.zoomRepeat=!p.zoomHold||p.hold===4;
    if(R.strip&&!R.strip.continuous)cfg.repeat=true;
}
function keyLabels(c){
    var map={},names=window.ReaderInput.names,labels=window.ReaderInput.labels;
    names.forEach(function(name,i){
        var k=c.keys[name];if(!k.pad&&!k.key)return;
        if(k.confirmed||i<8)map[k.action]=labels[i]+(k.confirmed?'':'?');
    });
    var tabs=[map.prev,map.next].filter(Boolean).join(' / ').replace(/\?/g,'');
    S.labels={ok:map.ok||'点按',back:map.back||map.prev||'点按',favorite:map.bookmark||map.favorite||'',
        layout:map.dual||'',tabs:tabs||'↑',shoulderBack:c.keys.L.action==='prev'&&(c.keys.L.pad||c.keys.L.key)?'L':'',
        shoulderOpen:c.keys.R.action==='next'&&(c.keys.R.pad||c.keys.R.key)?'R':'',
        jump:[map.out,map.in].filter(Boolean).join(' / ').replace(/\?/g,'')};
    S.footer();
}
function closeLens(){
    if(R.temporary){
        if(S.control)S.control.stop();
        if(scrollKey){clearTimeout(scrollKey.timer);scrollKey=null;}
        centerStick=deflected;
    }
    S.hold(false);
}
function endGestures(){
    Object.keys(presses).forEach(function(k){clearTimeout(presses[k].timer);});
    presses={};
    if(scrollKey){clearTimeout(scrollKey.timer);scrollKey=null;}
    if(drag){clearTimeout(drag.timer);drag=null;}
    closeLens();
}
function shoulder(e){
    var name=e.logical;
    if(presses[name])return;
    var own=presses[name]={name:name,dir:e.action==='out'?-1:1,at:e.time,used:false};
    if(Object.keys(presses).length>1){
        // Two shoulders form a single temporary gesture. Neither can leak a short press.
        Object.keys(presses).forEach(function(k){presses[k].used=true;});
    }
    own.timer=setTimeout(function(){
        if(presses[name]!==own||!S.reading||S.panel||S.modal||background)return;
        own.used=true;S.hold(true);
    },350);
}
function speed(scrolling){
    var k=S.prefs[scrolling?'scrollSpeed':'panSpeed'];
    return k===0?.7:k===2?1.4:1;
}
function brake(continuing){if(R.strip&&R.strip.brake)R.strip.brake(continuing);}
function continuous(){
    return S.reading&&!S.novel&&R.strip&&R.strip.continuous&&!R.temporary;
}
function heldScroll(){return !!(scrollKey&&scrollKey.long&&scrollKey.driven);}
S.motionActive=function(){
    return S.reading&&!S.panel&&!S.modal&&!background&&!S.rebinding&&
        (deflected&&!centerStick||heldScroll()||drag&&drag.moved&&!drag.pinched&&!drag.swipe);
};
function scrollStart(e){
    if(scrollKey)clearTimeout(scrollKey.timer);
    var key=scrollKey={name:e.logical,at:e.time,direction:e.action==='down'?-1:1,
        pulse:e.time,pad:e.source==='gamepad',long:false};
    function tick(){
        if(scrollKey!==key||S.panel||S.modal||!S.reading||background)return;
        var t=now();
        if(key.driven&&(key.last>=t||S.rebinding||S.busy||R.temporary))return;
        if(!key.pad&&t-key.pulse>1150){scrollKey=null;brake();return;}
        var dy=key.direction*S.h*Math.min(45,Math.max(1,t-key.last))/880;
        var last=R.y;key.last=t;S.pan(0,dy*speed(true),true);
        if(!key.driven&&(R.strip||R.y!==last))S.frame(tick);
    }
    key.timer=setTimeout(function(){
        if(scrollKey!==key)return;
        key.driven=!!continuous()&&!!S.control;key.tick=tick;
        key.long=true;key.last=now()-16;S.report('input',{source:3,dir:-key.direction,ms:Math.round(now()-key.at)});tick();
    },260);
}
function interrupt(reason){
    S.stopGlide();if(S.interruptView)S.interruptView(reason);
    centerStick=deflected;driver=-1;navAxis='';
    if(/^(menu|dialog|hidden|blur|controller)$/.test(reason||''))R.waiting=null;
    if(S.control)S.control.stop();
    endGestures();
    if(S.vision){S.vision.stop();S.vision.clearMap();}
    if(R.batch&&R.batch.req.repeat)S.cancel(reason||'interrupted');
    if(R.strip){
        R.strip.motion=0;
        if(/^(blur|hidden|disconnect|controller|menu|dialog)$/.test(reason)){
            R.strip.saveNow();R.strip.pause(reason==='menu'||reason==='dialog');
        }
    }
    if(R.batch&&(/blur|hidden|controller|disconnect/.test(reason||''))&&!R.batch.req.restore){
        if(reason==='disconnect'&&/^(jump|return)$/.test(R.batch.req.why))S.jumpOffline();
        else S.cancel(reason);
    }
    drag=null;
}
function release(event){
    if(event.decision==='merged'&&S.reading)S.report('merged',{source:3},true);
    if(event.decision==='merged'&&scrollKey&&event.logical===scrollKey.name&&event.physical.charAt(0)!=='k')scrollKey.pad=true;
    if(event.decision!=='release'||event.padDown)return;
    if(S.novel){PaperNovel.releaseKey(event.logical);return;}
    if(R.batch&&R.batch.req.repeat)S.cancel('release');
    var own=presses[event.logical];
    if(own&&own.at===event.start){
        clearTimeout(own.timer);delete presses[event.logical];
        if(Object.keys(presses).length===0){
            closeLens();
            if(!own.used&&event.time-own.at<350&&S.reading&&!S.panel&&!S.modal&&!background)S.zoomStep(own.dir);
        }
    }
    if(scrollKey&&event.logical===scrollKey.name&&scrollKey.at===event.start){
        var short=scrollKey;clearTimeout(short.timer);scrollKey=null;
        if(short.long){brake();S.report('release',{source:3,ms:Math.round(now()-short.at)});}
        if(!short.long&&S.reading&&!S.panel&&!S.modal&&!background)S.pan(0,short.direction*S.h*.85);
    }
}
function dispatch(e){
    // While measuring, only the configured vertical movement may reach the strip.
    if(S.novel)return PaperNovel.key(e.action,e.decision==='repeat',e.logical);
    if(S.panel==='settings'&&S.preferences.capturing()){
        if(e.action==='back'&&!S.preferences.calibrating())S.preferences.key('back');
        return true;
    }
    var name=e.logical,action=e.action,held=e.decision==='repeat',stick=name.indexOf('Stick')===0;
    if(S.rebinding){
        if(!held&&S.reading&&/^(prev|next|left|right)$/.test(action)&&!stick){
            if(action==='prev'||action==='next')S.turn(action==='prev'?-1:1,false);
            else S.physical(action==='left'?-1:1,false);
        }
        return true;
    }
    if(e.decision==='press'&&S.reading){S.lastInput=now();S.stopGlide();if(!stick)S.actionStart(3);}
    if(e.decision==='press'&&S.reading)R.trigger={channel:e.source,slot:name,action:action};
    if(S.modal)return held?true:S.modalAction(action);
    if(S.panel)return held&&S.panel!=='directory'?true:S.panelAction(action);
    if(S.busy&&!S.reading){
        if(action==='back'||action==='prev')S.exit(false);
        return true;
    }
    if(!S.reading){
        if(held)return true;
        if(R.issue&&(action==='ok'||action==='next'))return S.retry();
        if(action==='toc')action='recent';
        return S.navigate(action,name);
    }
    if((R.issue||R.strip&&R.strip.problem)&&(action==='ok'||action==='retry'))return S.retry();
    if(stick&&e.physical.charAt(0)==='a'&&/left|right|up|down/.test(action))return true;
    if(held&&R.batch)return true;
    if(!held&&(action==='out'||action==='in')&&/^(L|R|ZL|ZR)$/.test(name)&&S.getPrefs().zoomHold===1&&S.getPrefs().hold!==4){
        shoulder(e);return true;
    }
    if(R.temporary&&/^(left|right|up|down)$/.test(action)){
        var step=Math.min(S.w,S.h)*.064;
        S.pan(action==='left'?step:action==='right'?-step:0,action==='up'?step:action==='down'?-step:0);return true;
    }
    if(R.temporary&&!/^(menu|back|settings|toc)$/.test(action))return true;
    if(held&&S.getPrefs().repeat===2&&!/^(up|down)$/.test(action))return true;
    if(action==='left'||action==='right')return S.physical(action==='left'?-1:1,held);
    if(action==='prev'||action==='next')return S.turn(action==='prev'?-1:1,held);
    if(action==='up'||action==='down'){
        if(R.strip?R.strip.continuous:S.getPrefs().layout===3){
            if(!held){
                if(e.logical==='keyboard')S.pan(0,(action==='down'?-1:1)*S.h*.85);
                else scrollStart(e);
            }
        }else if(R.strip||R.zoom>1||R.my>1)S.pan(0,(action==='down'?-1:1)*S.h*(R.strip?.079:.17));
        else if(!held)S.toolbar();
        return true;
    }
    if(held)return true;
    if(action==='out'||action==='in'){
        if(!held||!R.strip||!R.strip.loading)S.zoomStep(action==='in'?1:-1);
    }
    else if(action==='ok'||action==='menu')S.toolbar();
    else if(action==='back')S.exit(false);
    else if(action==='retry')S.retry();
    else if(action==='bookmark'||action==='favorite')S.mark();
    else if(action==='dual')S.dual();
    else if(action==='settings')S.settings(true);
    else if(action==='toc'||action==='recent')S.directory();
    else if(action==='fit')S.resetZoom();
    else return false;
    return true;
}
function analog(axes,c,t){
    var elapsed=Math.min(42,Math.max(0,t-analogAt));analogAt=t;
    function axis(n){var v=axes[n]||0;return Math.abs(v)<.24?0:v;}
    function active(n){return !!(axis(n)||axis(n+1));}
    if(S.novel){
        PaperNovel.axis(axis(0)||axis(2),axis(1)||axis(3),t);
        return;
    }
    var was=deflected;
    if(driver<0||!active(driver))driver=active(0)?0:active(2)?2:-1;
    deflected=driver>=0;
    if(was!==deflected&&S.reading){if(deflected)S.actionStart(2);else S.report('release',{source:2});}
    if(!deflected){if(was&&!scrollKey&&!drag)brake();centerStick=false;navAxis='';return;}
    if(S.panel==='settings'&&S.preferences.capturing()){
        var channel=Math.abs(axis(driver))>Math.abs(axis(driver+1))?driver:driver+1;
        if(Math.abs(axis(channel))>.68)S.preferences.edge('a'+channel+(axis(channel)>0?'+':'-'),true,t);
        return;
    }
    if(centerStick||S.busy||S.rebinding||background)return;
    var x=0,y=0;
    ['StickLeft','StickRight','StickUp','StickDown'].forEach(function(name,i){
        var row=c.keys[name],match=/^a(\d+)([+-])$/.exec(row.pad);
        var n=match?+match[1]%2:Math.floor(i/2),sign=match?match[2]==='-'?-1:1:i%2?1:-1;
        var value=axis(driver+n)*sign;
        if(value<=0)return;
        if(row.action==='left')x+=value;if(row.action==='right')x-=value;
        if(row.action==='up')y+=value;if(row.action==='down')y-=value;
    });
    if(S.reading&&!S.panel&&!S.modal){if(!elapsed)return;
        if(x||y)S.lastInput=now();S.stopGlide();
        var factor=speed(!R.temporary&&(R.strip||S.getPrefs().layout===3));
        S.pan(x*elapsed*S.w/960*factor,y*elapsed*S.h/670*factor,'axis',Math.abs(y)*factor*1000/670);return;}
    if(Math.max(Math.abs(x),Math.abs(y))<.58){navAxis='';return;}
    var dir=Math.abs(x)>Math.abs(y)?x>0?'left':'right':y>0?'up':'down';
    if(navAxis===dir&&t<quickAt)return;
    quickAt=t+(navAxis===dir?170:380);navAxis=dir;
    dispatch({logical:'Analog',physical:'axis',source:'gamepad',decision:'press',action:dir,time:t});
}
function tap(x){
    if(S.panel){S.closePanel();return;}
    if(!S.reading)return;
    var f=x/S.w,mode=S.getPrefs().touch;
    if(f>=.3&&f<=.7||mode===1||mode===3)S.toolbar();
    else S.physical(f<.3?-1:1,false);
}
function distance(touches){
    var x=touches[0].clientX-touches[1].clientX,y=touches[0].clientY-touches[1].clientY;
    return Math.max(1,Math.sqrt(x*x+y*y));
}
function classify(g,p){
    if(g.moved)return;
    var dx=p.x-g.x,dy=p.y-g.y;
    var vertical=(R.strip||R.my>0||g.lens)&&Math.abs(dy)>Math.abs(dx)*1.15;
    if(Math.max(Math.abs(dx),Math.abs(dy))<(vertical?3:8))return;
    g.moved=true;clearTimeout(g.timer);
    var room=dx>0?g.origin<g.limit-1:g.origin>-g.limit+1;
    if(!g.lens&&(!R.strip||R.strip.continuous)&&!room&&Math.abs(dx)>Math.abs(dy)*1.25)
        g.swipe=dx>0?1:-1;
}
function finger(g,t,time,end){
    classify(g,t);
    if(!g.moved||g.swipe)return;
    // lastX/Y are the last APPLIED point, including the starting dead zone.
    var dx=t.x-g.lastX,dy=t.y-g.lastY;
    if(!dx&&!dy)return;
    var dt=time-g.t;
    if(dy){
        var reverse=g.vy*dy<0;
        if(reverse)g.reversed=true;
        var velocity=dy/Math.max(8,dt);
        g.vy=reverse||dt>88?velocity:g.vy*.32+velocity*.68;
        g.t=time;
        if(!end)g.moves++;
    }
    g.lastX=t.x;g.lastY=t.y;
    S.pan(dx,dy,'finger');
}
function identified(points,id){
    for(var i=0;points&&i<points.length;i++)if(points[i].identifier===id)return S.point(points[i]);
    return null;
}
function touch(e){
    if(!S.reading||S.modal||S.panel||S.rebinding)return;
    var time=now();
    if(e.cancelable)e.preventDefault();ignoreMouse=time+650;
    if(e.type==='touchcancel'){endGestures();brake();return;}
    var touches=e.touches,t=touches.length?S.point(touches[0]):null;
    if(e.type==='touchstart'){
        S.stopGlide();if(R.strip){R.strip.motion=0;brake(touches.length===1);}
        if(touches.length===1){
            if(drag)clearTimeout(drag.timer);
            S.actionStart(1);
            var one=drag={id:touches[0].identifier,moves:0,x:t.x,y:t.y,lastX:t.x,lastY:t.y,t:time,start:time,vy:0,
                origin:R.strip?R.strip.panX:R.x,limit:R.strip?R.strip.panLimit(R.strip.zoom):R.mx};
            if(R.temporary){one.lens=true;}
            else if(t.x>=S.w*.4&&t.x<=S.w*.6&&S.getPrefs().hold!==4){
                one.timer=setTimeout(function(){
                    if(drag===one&&!one.moved&&!one.pinched&&!S.busy&&!S.modal&&!S.panel){
                        S.hold(true,one.lastX,one.lastY,true);one.lens=!!R.temporary;
                    }
                },350);
            }
        }
        if(touches.length===2&&drag){
            clearTimeout(drag.timer);closeLens();drag.lens=false;drag.pinched=true;drag.span=distance(touches);
        }
        return;
    }
    if(!drag)return;
    if(e.type==='touchmove'){
        if(touches.length>=2){
            clearTimeout(drag.timer);
            var span=distance(touches),second=S.point(touches[1]);
            if(drag.span)S.zoom((R.strip?R.strip.targetZoom:R.zoom)*span/drag.span,(t.x+second.x)/2,(t.y+second.y)/2);
            drag.pinched=true;drag.span=span;
        }else if(!drag.pinched&&t){
            if(touches[0].identifier!==drag.id)return;
            if(drag.lens&&R.temporary){
                S.pan(t.x-drag.lastX,t.y-drag.lastY);drag.lastX=t.x;drag.lastY=t.y;
            }else finger(drag,t,time,false);
        }
        return;
    }
    if(touches.length||e.type!=='touchend')return;
    var g=drag;drag=null;clearTimeout(g.timer);if(g.pinched)return;
    if(g.lens){if(!Object.keys(presses).length)closeLens();return;}
    var p=identified(e.changedTouches,g.id);
    if(!p){brake();return;}
    var deltaX=p.x-g.x,deltaY=p.y-g.y,mode=S.getPrefs().touch;
    S.report('release',{source:1,dir:Math.sign(-deltaY)},true);
    var pause=time-g.t;
    finger(g,p,time,true);
    if(R.strip&&R.strip.continuous)R.strip.stopTracking();
    if(!g.moved&&Math.abs(deltaX)<13&&Math.abs(deltaY)<13)tap(g.x);
    else if(!g.swipe&&(R.strip||R.my>0)){
        if(!g.reversed&&g.moves>=2&&pause<80&&Math.abs(g.vy)>.075)S.glide(g.vy);
        // Keep a pending final, visible target. A new gesture or reversal may supersede it.
    }
    else if(g.swipe*deltaX>40&&Math.abs(deltaX)>Math.abs(deltaY)*1.25&&mode!==2&&mode!==3)
        S.physical(deltaX<0?1:-1,false);
}
function attach(){
    if(window.ReaderInput){
        S.control=window.ReaderInput.attach(S,{dispatch:dispatch,
            edge:function(src,down,t){if(S.panel==='settings')S.preferences.edge(src,down,t);},reset:interrupt,trace:release,adapt:adapt,analog:analog,
            tracking:function(){return (S.novel&&PaperNovel.moving())||(deflected||heldScroll())&&S.reading&&!S.panel&&!S.modal;},
            guard:continuous,
            sampled:function(t,cost,fallback){
                if(S.logging&&continuous()&&(deflected||heldScroll())&&S.motionActive())R.strip.sampleInput(t,cost,fallback);
            },
            afterPoll:function(){if(heldScroll()&&continuous())scrollKey.tick();},
            map:mapped,axesOnly:true,
            keyboard:function(e,t){if(scrollKey&&e.repeat)scrollKey.pulse=t;},
            config:function(c,mismatch){
                cfg=c;keyLabels(c);
                if(mismatch)S.toast('手柄与上次不同，暂用候选按键。请在设置中重新校准。',3300);
            }});
    }else{
        listen(doc,'keydown',function(e){
            if(e.target&&/INPUT|TEXTAREA|SELECT/.test(e.target.tagName)||e.repeat)return;
            var action=({37:'left',38:'up',39:'right',40:'down',13:'ok',27:'back'})[e.keyCode];
            if(action&&dispatch({logical:'keyboard',decision:'press',physical:'k',action:action}))e.preventDefault();
        });
    }
    ['touchstart','touchmove','touchend','touchcancel'].forEach(function(k){
        $('paper').addEventListener(k,touch,{passive:false});
    });
    listen($('paper'),'click',function(e){if(now()>ignoreMouse&&e.detail>0&&!S.modal)tap(S.point(e).x);});
    listen($('paper'),'wheel',function(e){
        if(!S.reading||S.panel||S.modal)return;
        S.stopGlide();if(R.temporary)S.pan(-e.deltaX,-e.deltaY);
        else if(R.strip)R.strip.pan(0,-e.deltaY);
        else if(e.ctrlKey)S.zoomStep(e.deltaY<0?1:-1);
        else if(R.my||R.temporary)S.pan(-e.deltaX,-e.deltaY);
    });
    listen(window,'blur',function(){background=true;interrupt('blur');});
    listen(window,'focus',function(){background=false;S.vision.schedule();if(R.strip)R.strip.queueWarm();pollSoon();});
    listen(window,'memorypressure',function(){
        if(R.strip){R.strip.pressure();R.strip.saveNow();S.report('pressure');}
        if(!R.temporary)S.vision.reset();
    });
    listen(window,'online',resumeLink);
    listen(window,'offline',function(){if(S.online)lostLink('offline');});
    listen(window,'pagehide',function(){endGestures();clearTimeout(pollTimer);clearTimeout(recoveryTimer);clearTimeout(timeout);});
    listen(doc,'visibilitychange',function(){
        background=doc.hidden;S.report(background?'hidden':'visible');
        if(background){interrupt('hidden');S.vision.reset();}
        else{S.vision.schedule();if(R.strip)R.strip.queueWarm();}
        pollSoon();
    });
}
function expired(cmd){return !cmd||cmd!==command||now()>=cmd.until||doc.hidden||!S.online;}
S.lastInput=now();
['touchstart','touchmove','pointerdown','keydown','wheel'].forEach(function(event){
    doc.addEventListener(event,function(){S.lastInput=now();},true);
});
function status(){
    if(S.novel)return {scene:'novel',busy:true,dialog:false,panel:'',pan:0,zoom:100};
    var pan=0,mx=R.mx||0,my=R.my||0,x=R.x||0,y=R.y||0;
    if(R.strip){
        mx=R.strip.panLimit(R.strip.zoom);x=R.strip.panX;
        if(R.strip.top>.00001)pan|=1;
        if(R.strip.max()-R.strip.top>.00001)pan|=2;
    }else{
        if(y<my-.5)pan|=1;
        if(y>-my+.5)pan|=2;
    }
    if(x<mx-.5)pan|=4;
    if(x>-mx+.5)pan|=8;
    return {scene:S.reading?(S.panel?'menu':'read'):S.scene,panel:S.panel,zoom:Math.round(R.zoom*100),
        viewport:R.strip&&!S.panel?R.strip.viewport():null,
        anchor:S.reading&&!S.panel?S.readingAnchor():null,
        inactive:Math.max(0,now()-S.lastInput),pan:pan,busy:S.busy||!!R.saving||!!R.temporary||S.rebinding,dialog:!!S.modal};
}
function ack(cmd,result,reason){
    if(!cmd||cmd!==command)return;
    var terminal=!/^(running|confirm)$/.test(result);
    if(terminal){clearTimeout(timeout);command=null;}
    var payload=S.extend(status(),{cmd:cmd.id,result:result,reason:reason||'',seq:R.current?R.current.seq:0,busy:S.busy});
    if(terminal)ackPending=payload;
    call('ack',payload,function(){if(ackPending===payload)ackPending=null;pollSoon();},
        function(){if(!terminal)dropCommand();});
}
function dropCommand(){
    if(!command)return;
    var old=command;command=null;clearTimeout(timeout);
    if(S.modal&&S.modal.cmd===old.id)S.closePopup();
    if(R.batch&&R.batch.req.command===old)S.cancel('remote-expired');
    if(R.strip)R.strip.command=null;
}
function remote(cmd){
    if(command)return;
    command=cmd;cmd.until=now()+Math.max(10,cmd.ttl-80);
    timeout=setTimeout(function(){if(command===cmd)dropCommand();},cmd.ttl);
    if(expired(cmd)||R.temporary||S.modal||S.busy||background||cmd.screen!==(R.current?R.current.screen:0)){
        ack(cmd,'failed','目标变化');return;
    }
    if(cmd.action==='push'){
        var dest=S.volumes[cmd.vol];
        if(!dest||!dest.vol.available){ack(cmd,'failed','加载失败');return;}
        if(R.current&&cmd.vol===R.current.vol&&cmd.page===R.current.page&&Math.abs((cmd.y||0)-R.current.y)<.0005){
            ack(cmd,'shown');return;
        }
        function run(){
            if(expired(cmd)){dropCommand();return;}
            ack(cmd,'running');
            if(dest.book.novel){
                PaperNovel.open(cmd.vol,false,function(ok){ack(cmd,ok?'shown':'failed',ok?'':'加载失败');});
                return;
            }
            S.open({vol:cmd.vol,page:cmd.page,y:cmd.y,why:'push',command:cmd});
        }
        if(S.reading||S.panel||S.scene==='detail'){
            ack(cmd,'confirm');
            S.popup('手机请求打开',dest.book.title+'\n'+dest.edition.name+(dest.book.novel?' · 继续阅读':' · '+dest.vol.caption+' · 第 '+cmd.page+' 页'),
                [['打开',run],['留在当前页',function(){ack(cmd,'declined');}]],
                function(timed){ack(cmd,timed?'timeout':'declined');},Math.max(100,cmd.ttl-450));
            S.modal.cmd=cmd.id;
        }else run();
        return;
    }
    if(!S.reading||S.panel&&cmd.action!=='home'&&!(S.panel==='directory'&&cmd.action==='toc')){
        ack(cmd,'failed','不可执行');return;
    }
    S.lastInput=now();ack(cmd,'running');
    switch(cmd.action){
        case 'home':S.exit(true,cmd);return;
        case 'prev':case 'next':S.turn(cmd.action==='prev'?-1:1,false,cmd);return;
        case 'backVol':case 'nextVol':S.boundary(cmd.action==='backVol'?-1:1,false,cmd,true);return;
        case 'jump':S.open({vol:R.current.vol,page:cmd.page,command:cmd,why:'remote'});return;
        case 'dual':S.dual(cmd);return;
        case 'mark':S.mark(cmd);return;
        case 'toc':if(S.panel==='directory')S.closePanel();else S.directory();break;
        case 'smaller':S.zoomStep(-1);break;
        case 'larger':S.zoomStep(1);break;
        case 'fit':S.resetZoom();break;
        case 'up':case 'down':S.pan(0,(cmd.action==='up'?1:-1)*S.h*.23);break;
        case 'left':case 'right':S.pan((cmd.action==='left'?1:-1)*S.w*.23,0);break;
        default:ack(cmd,'failed','不可执行');return;
    }
    S.frame(function(){ack(cmd,'done');});
}
function noteLink(){}
function offline(cause){
    if(!lostAt){lostAt=now();lostCause=cause||'transport';}
    if(R.batch)S.rememberTurn(R.batch.req);
    S.connection(false);dropCommand();ackPending=null;
    if(S.preferences)S.preferences.display();
    interrupt('disconnect');
}
function lostLink(cause){
    if(!S.alive||S.rebinding)return;
    if(!doc.hidden)S.linkHint(false);
    offline(cause);pollSoon();
}
function invalid(){
    if(!S.alive||S.rebinding)return;
    clearTimeout(pollTimer);busy=false;
    S.rebinding=true;S.epoch++;
    recoveryPoint=S.detach();
    offline('session-expired');recoveryAttempt=0;
    if(!doc.hidden)S.linkHint(false);
    rebuild();
}
function rebuild(){
    if(!S.alive||!S.rebinding||recoveryBusy)return;
    clearTimeout(recoveryTimer);recoveryBusy=true;
    function later(){
        recoveryBusy=false;
        if(!S.alive||!S.rebinding)return;
        var delay=Math.min(12000,900*Math.pow(2,Math.min(4,recoveryAttempt++)));
        recoveryTimer=setTimeout(rebuild,doc.hidden?12000:delay);
        if(!doc.hidden)S.linkHint(false);
    }
    function ready(result){
        recoveryBusy=false;S.rebinding=false;S.blocked=false;S.connection(true);
        noteLink('恢复会话');lostAt=0;recoveryPoint=null;
        S.linkHint(true);
        if(S.novel)PaperNovel.reconnect();else{S.attached(result);S.vision.schedule();}
        if(S.preferences)S.preferences.reconnected();
        pollSoon();
    }
    function failed(reason,code,expired){
        // Retry transport errors. Repeated file/permission failures must leave
        // a way out to the shelf instead of trapping a live page in a loop.
        if(expired||code!==409&&(code!==500||recoveryAttempt<2)){later();return;}
        // A moved/changed book cannot be silently reopened. Keep the old pixels.
        recoveryBusy=false;S.rebinding=false;S.blocked=true;R.waiting=null;
        S.connection(true);S.linkHint(true);lostAt=0;recoveryPoint=null;
        S.toast(reason,0,'返回书架',function(){S.exit(true);});pollSoon();
    }
    S.req('/api/ping',null,function(r){
        if(!S.alive)return;
        var data;try{data=JSON.parse(r.value);}catch(ignore){}
        if(r.status!==200||!S.replaceSession(data)){later();return;}
        call('join',{run:+S.run.slice(S.run.lastIndexOf('-')+1)},function(value){
            S.id=value.id;
            S.sync(function(){
                if(!recoveryPoint||!R.current){ready(null);return;}
                call('recover',recoveryPoint,ready,failed,21000);
            },later);
        },later,5000);
    },4200);
}
function resumeLink(){
    if(!S.alive)return;
    if(S.rebinding){rebuild();return;}
    if(S.blocked){invalid();return;}
    pollSoon();
}
function pollSoon(){clearTimeout(pollTimer);pollTimer=setTimeout(poll,60);}
// Defer only steady, hands-free heartbeats. Recheck after the normal
// interval so a stopped gesture, command or reconnect is handled promptly.
function schedulePoll(){
    pollTimer=setTimeout(function(){
        var l=R.strip,t=now();
        if(l&&l.continuous&&S.reading&&!S.panel&&!S.modal&&
            !command&&!ackPending&&!lostAt&&!background&&!doc.hidden&&!S.busy&&!S.rebinding&&
            S.online&&!R.conflict&&!R.retrySave&&!S.closingSoon&&l.movingSince&&
            t-l.movingSince>=450&&t-l.lastMove<300){
            pollTimer=setTimeout(poll,750);
        }else poll();
    },1250);
}
function poll(){
    if(!S.alive||busy||!S.id||S.rebinding)return;
    clearTimeout(pollTimer);busy=true;
    var pollSeq=++seq,started=now(),resync=!!lostAt;
    var state=status();
    call('poll',S.extend(state,{poll:pollSeq,visible:!doc.hidden&&!background&&!S.blocked,resync:resync,
        audit:S.logging&&S.reading&&S.auditSample?S.auditSample():undefined}),function(data){
        busy=false;pollLimited=false;S.connection(true);
        S.logMode(data.logging);
        var previous=S.ahead;S.ahead=data.ahead!==false;
        if(R.strip){
            if(!S.ahead)R.strip.clearWarm();
            else if(previous===false||lostAt)R.strip.queueWarm();
        }
        if(lostAt){
            S.linkHint(true);resync=true;noteLink('轮询恢复');lostAt=0;S.vision.schedule();
            if(S.preferences)S.preferences.reconnected();
        }
        if(ackPending){
            var ackReq=ackPending;
            call('ack',ackReq,function(){if(ackPending===ackReq)ackPending=null;},function(){});
        }
        if(S.novel){
            if(!S.rebinding&&data.preferenceVersion!==S.view.preferenceVersion&&!S.working){
                S.sync(function(){if(S.novel)S.configInput();},function(){});
            }
            pollTimer=setTimeout(poll,doc.hidden?6500:1250);return;
        }
        if(data.conflict&&(!S.modal||R.conflict)&&!R.saving){R.waiting=null;S.conflict(data.conflict);}
        else if(!data.conflict){
            S.retryPosition();
            if(resync&&R.waiting)S.resumeTurn();
        }
        if(data.command&&!data.stale&&!resync){
            function deliver(){
                data.command.ttl-=Math.max(0,now()-started);
                if(data.command.ttl>80&&!S.rebinding&&S.online)remote(data.command);
            }
            if(!S.volumes[data.command.vol]&&data.command.action==='push')S.sync(deliver);
            else deliver();
        }
        if(!data.command&&!command&&!S.working&&S.reading&&!S.busy&&!S.blocked&&!S.panel&&!S.modal&&
                !S.zoomSaving()&&data.preferenceVersion!==S.view.preferenceVersion){
            var current=R.current,old=current.prefs;
            S.sync(function(){
                if(!S.reading||S.zoomSaving()||R.current!==current||S.busy||S.modal||S.panel||!S.item())return;
                var actual=S.effective(current.book);
                var appearance=['stripZoom','layout','rotation','inset','seam','order','gap','offset','fit','crop','left','top','right','bottom','mode','spread','quality','pixels','jpeg'];
                if(appearance.some(function(key){return old[key]!==actual[key];}))S.redraw(false);
                else{current.prefs=actual;S.paintPaper();S.configInput();S.number();}
            },function(){});
        }
        if(!data.command&&!S.reading&&!S.busy&&!S.panel&&!S.modal&&(S.forceView||data.generation!==S.view.generation)){
            S.forceView=false;
            S.sync(function(){
                if(!S.reading&&!S.busy&&!S.panel&&!S.modal)S.backShell();
            },function(){});
        }
        if(doc.hidden||command)pollTimer=setTimeout(poll,doc.hidden?6500:680);
        else schedulePoll();
    },function(msg,code){
        busy=false;
        if(code===409){invalid();return;}
        // A single rate-limited heartbeat is not a broken connection. Leave
        // the last confirmed state (including any manual image retry) intact.
        // Repeated failures and real transport errors still enter recovery.
        if(code===429&&!pollLimited&&S.online&&!lostAt){
            pollLimited=true;pollTimer=setTimeout(poll,doc.hidden?6500:1250);return;
        }
        if(!doc.hidden)S.linkHint(false);
        offline(msg==='连接超时'?'poll-timeout':code?'poll-http':'poll-link');
        pollTimer=setTimeout(poll,doc.hidden?9000:now()-lostAt>30000?5500:1800);
    },3900);
}
S.extend(S,{attach:attach,endGestures:endGestures,configInput:configInput,interrupt:interrupt,poll:poll,ack:ack,expired:expired,
    invalid:invalid,lostLink:lostLink,resumeLink:resumeLink});
S.start();
}(window.Shelf,document));
