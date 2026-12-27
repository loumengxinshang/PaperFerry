/* Shared ES5 input pipeline. The pure edge detector also runs in the offline replay. */
(function(root){
'use strict';
var names='L R ZL ZR Up Right Down Left A B X Y Plus Minus L3 R3 StickLeft StickRight StickUp StickDown Other'.split(' ');
var labels='L R ZL ZR ↑ → ↓ ← A B X Y + − L3 R3 摇杆左 摇杆右 摇杆上 摇杆下 其他'.split(' ');
var actions='none prev next left right up down in out menu ok back fit dual retry bookmark toc recent favorite settings'.split(' ');
var titles='未绑定 上一页 下一页 向左翻 向右翻 向上 向下 放大 缩小 菜单 确认 返回 适应屏幕 单双页 重试 书签 目录 最近阅读 收藏 设置'.split(' ');
function defaults(device){
    var keys={};
    names.forEach(function(n,i){
        var button=[4,5,6,7,12,15,13,14][i],key=[38,39,40,37][i-4];
        keys[n]={pad:button!==undefined?'b'+button:(['a0-','a0+'][i-16]||''),key:key?'k'+key:'',
            action:['prev','next','out','in','up','right','down','left','none','none','none','none','menu','toc'][i]||
                ['left','right','up','down'][i-16]||'none',confirmed:false};
    });
    return {device:device,repeat:false,delay:550,interval:300,keys:keys};
}
function inputs(g,old){
    var v={},i,b,x;
    if(!g)return v;
    for(i=4;i<Math.min(40,g.buttons.length);i++){
        b=g.buttons[i];
        if(b&&(b.pressed||b.value>=.55||b===1))v['b'+i]=true;
    }
    for(i=0;i<Math.min(12,g.axes.length);i++){
        x=g.axes[i];
        var id='a'+i+(x<0?'-':'+');
        if(Math.abs(x)>=(old[id] ? .36 : .68))v[id]=true;
    }
    return v;
}
function engine(cfg,dispatch,observe,map){
    var held={},groups={},trace=observe||function(){};
    function emit(group,kind,t,src){
        var info={time:t,source:src.charAt(0)==='k'?'keyboard':'gamepad',physical:src,logical:group.name,
            action:group.action,decision:kind,merged:[]};
        group.info=info;
        group.used=!!dispatch(info);info.consumed=group.used;
        trace(info);
    }
    function edge(src,down,t,auto){
        if(/^b[0-3]$/.test(src))return false;
        var key=src.charAt(0)==='k',n,i,row,g=held[src];
        if(!down){
            delete held[src];
            if(g){
                // A console may emit an early keyboard keyup for a physical
                // button which is still held. The sampled button wins.
                var padDown=key&&Object.keys(held).some(function(k){return k.charAt(0)!=='k'&&held[k]===g;});
                if(!padDown){g.released=t;g.next=0;}
                trace({time:t,start:g.start,physical:src,logical:g.name,decision:'release',op:g.info.op,padDown:padDown});
            }
            return false;
        }
        if(g&&(auto||!key)) {
            if(key)g.pulse=t;
            return g.used;
        }
        if(auto)return false;
        for(i=0;i<names.length;i++){
            n=names[i];if(/^[ABXY]$/.test(n))continue;row=cfg.keys[n];
            if(row.pad===src||row.key===src)break;
        }
        if(i===names.length){
            if(src==='k13'||src==='k27'){n=src==='k13'?'Enter':'Escape';row={action:n==='Enter'?'ok':'back'};}
            else return false;
        }
        g=groups[n];
        // Only an unseen alias can join a press. A second down of the same source starts a new press.
        if(g&&!g.seen[src]&&((g.released===undefined&&t-g.start<600)||t-g.released<=105)){
            held[src]=g;g.seen[src]=true;g.pulse=t;
            g.info.merged.push({physical:src,ms:t-g.start});
            trace({time:t,start:g.start,physical:src,logical:n,decision:'merged',op:g.info.op});
            return g.used;
        }
        g=groups[n]={start:t,pulse:t,name:n,action:map?map(n,row.action):row.action,seen:{},next:t+(cfg.novelSpeed===undefined?cfg.delay:440),src:src};
        held[src]=g;g.seen[src]=true;
        emit(g,'press',t,src);
        return g.used;
    }
    function tick(t){
        if(!cfg.repeat&&cfg.novelSpeed===undefined)return;
        Object.keys(groups).forEach(function(n){
            var g=groups[n];
            var zoom=/^(in|out)$/.test(g.action)&&!cfg.novelMenu&&(cfg.zoomRepeat||cfg.novelSpeed!==undefined);
            if(!g.next||!g.used||t<g.next||!(zoom||/^(left|right|prev|next)$/.test(g.action)||(cfg.vertical||cfg.novelMenu)&&/^(up|down)$/.test(g.action)))return;
            // A missing keyup must not run forever. Gamepad state is sampled every tick.
            if(g.src.charAt(0)==='k'&&!g.seen[cfg.keys[n].pad]&&t-g.pulse>Math.max(850,cfg.delay+100)){g.next=0;return;}
            var duration=t-g.start;
            g.next=t+(zoom?(cfg.novelRate===undefined?180:[280,180,110][cfg.novelRate]):cfg.novelSpeed!==undefined?(cfg.novelMenu?125:[400,225,115][cfg.novelSpeed]):cfg.vertical&&/^(up|down)$/.test(g.action)?60:cfg.accelerate?
                Math.max(150,cfg.interval*(duration>=3000?.375:duration>=1500?.625:1)):cfg.interval);
            emit(g,'repeat',t,g.src);
        });
    }
    function stop(){Object.keys(groups).forEach(function(n){groups[n].next=0;});}
    function reset(next){held={};groups={};if(next)cfg=next;}
    return {edge:edge,tick:tick,stop:stop,reset:reset,configure:function(next){stop();cfg=next;}};
}
function form(t){
    if(t&&t.type==='range'&&t.closest&&t.closest('#pn'))return false;
    return t&&(/^(INPUT|TEXTAREA|SELECT)$/.test(t.tagName)||t.isContentEditable);
}
function fingerprint(g){
    var s=[navigator.userAgent,navigator.platform,screen.width,screen.height,
        g?g.id:'keyboard',g?g.mapping:'',g?g.buttons.length:0,g?g.axes.length:0].join('|'),h=0;
    for(var i=0;i<s.length;i++)h=(h*31+s.charCodeAt(i))|0;
    return (h>>>0).toString(16);
}
function attach(l,opts){
    var doc=document,active=!doc.hidden,old={},keys={},prior='',device='',index=-1,blocked=true;
    var saved=null,cfg=defaults(''),live=false,dead=false,seenPad=false,initialized=false;
    var control=engine(cfg,function(info){
        return active&&!form(doc.activeElement)&&opts.dispatch(info);
    },opts.trace,opts.map);
    function configure(clear){
        var match=saved&&saved.device===device;
        cfg=match?saved:defaults(device);
        if(opts.adapt)cfg=opts.adapt(JSON.parse(JSON.stringify(cfg)),!!match);
        if(clear)control.reset(cfg);else control.configure(cfg);
        if(opts.config)opts.config(cfg,!!saved&&!match,live);
    }
    function raw(src,down,t){
        if(opts.edge)opts.edge(src,down,t);
        return control.edge(src,down,t,false);
    }
    function key(e){
        if(!active||form(e.target)||e.isComposing)return;
        var t=l.now();
        if(opts.keyboard)opts.keyboard(e,t);
        if(e.type==='keydown'&&(e.metaKey||e.altKey||e.ctrlKey))return;
        var code=({ArrowUp:38,ArrowRight:39,ArrowDown:40,ArrowLeft:37,Enter:13,Escape:27})[e.key]||e.keyCode;
        if(!(code>0&&code<1000)||[65,66,88,89,96,97,99,100].indexOf(code)>=0)return;
        var src='k'+code,down=e.type==='keydown';
        if(down)keys[src]=true;else delete keys[src];
        if(!e.repeat&&opts.edge)opts.edge(src,down,t,e.target);
        if(control.edge(src,down,t,e.repeat)&&down)e.preventDefault();
    }
    var signature='';
    function poll(fallback){
        if(!active||dead)return;
        var g=null,pads=[],t=l.now(),i;
        try{if(navigator.getGamepads)pads=navigator.getGamepads()||[];}catch(ignore){}
        for(i=0;i<pads.length;i++)if(pads[i]&&pads[i].connected!==false){
            if(!g||pads[i].index===index)g=pads[i];
        }
        var shape=g?[g.id,g.mapping,g.buttons.length,g.axes.length].join('|'):'keyboard';
        var id=signature===shape?device:fingerprint(g),idx=g?g.index:-1;signature=shape;
        if(id!==device||idx!==index){
            var change=initialized&&seenPad;
            if(change){blocked=true;keys={};if(opts.reset)opts.reset('controller');}
            seenPad=seenPad||!!g;device=id;index=idx;old={};initialized=true;
            configure(change);
        }
        var v=inputs(g,old);
        if(opts.analog&&g&&opts.axesOnly){
            Object.keys(v).forEach(function(k){if(/^a[0-3][+-]$/.test(k))delete v[k];});
        }
        if(opts.snapshot){
            var values=[];
            for(i=0;i<pads.length&&values.length<4;i++)if(pads[i]){
                var pad=pads[i],a=[],b=[];
                for(var j=0;j<Math.min(40,pad.buttons.length);j++)b.push(j<4?[false,0]:[pad.buttons[j].pressed,pad.buttons[j].value]);
                for(j=0;j<Math.min(12,pad.axes.length);j++)a.push(pad.axes[j]);
                values.push({id:String(pad.id||'').slice(0,160),index:pad.index,mapping:pad.mapping,buttons:b,axes:a});
            }
            var s=JSON.stringify(values);
            if(s!==prior){prior=s;opts.snapshot(values);}
        }
        if(opts.sampled&&!blocked)opts.sampled(t,l.now()-t,!!fallback);
        if(blocked){
            var moving=opts.axesOnly&&g&&Array.prototype.some.call(g.axes,function(a,i){return i<4&&Math.abs(a)>.24;});
            if(!moving&&!Object.keys(v).length)blocked=false;
        }
        else{
            Object.keys(old).forEach(function(k){if(!v[k])raw(k,false,t);});
            Object.keys(v).forEach(function(k){if(!old[k])raw(k,true,t);});
            if(opts.analog&&g&&!form(doc.activeElement))opts.analog(g.axes,cfg,t);
        }
        old=v;
        if(opts.neutral)opts.neutral(!Object.keys(v).length&&!Object.keys(keys).length,t);
        control.tick(t);
        // Held scrolling keys must see this poll's release before moving.
        if(opts.afterPoll&&!blocked)opts.afterPoll(t);
    }
    function focus(on,why){
        active=on&&!doc.hidden;blocked=true;keys={};old={};control.reset();
        if(opts.reset)opts.reset(why);
        if(active)poll();
    }
    l.listen(doc,'keydown',key);l.listen(doc,'keyup',key);
    l.listen(doc,'focusin',function(e){if(form(e.target)){control.stop();keys={};}});
    l.listen(window,'blur',function(){focus(false,'blur');});
    l.listen(window,'focus',function(){focus(true,'focus');});
    l.listen(doc,'visibilitychange',function(){focus(!doc.hidden,doc.hidden?'hidden':'visible');});
    l.listen(window,'gamepaddisconnected',function(){focus(active,'disconnect');});
    poll();
    // Keep legacy experiments and idle navigation at their original cadence.
    // Active reader axes are sampled once per frame, including the neutral edge.
    var movingFrame=false,queuedAt=0,guarded=false;
    function sample(){
        movingFrame=false;poll();
        if(!dead&&active&&opts.tracking&&opts.tracking()){
            movingFrame=true;guarded=opts.guard&&opts.guard();queuedAt=l.now();l.frame(sample);
        }
    }
    // Only one outstanding frame. A delayed frame never carries cached axes
    // or a delta. Keep polling fresh state on the existing timer until it
    // returns. Once it does, the next delta starts at the last actual poll.
    var timer=setInterval(function(){
        if(!movingFrame)sample();
        else if(active&&!dead&&guarded&&l.now()-queuedAt>=25)poll(true);
    },opts.tracking?16:40);
    l.listen(window,'pagehide',function(){dead=true;clearInterval(timer);control.reset();});
    l.req('/api/reader',null,function(r){
        if(dead)return;
        try{var data=JSON.parse(r.value);if(r.status===200){saved=data.keys?data:null;live=true;}}catch(ignore){}
        configure();
    });
    return {stop:control.stop,block:function(){blocked=true;control.reset();},refresh:function(){configure(false);},save:function(value,done){
        var copy=JSON.parse(JSON.stringify(value));
        if(copy.device!==device){done(false);return;}
        l.req('/api/reader',copy,function(r){
            if(r.status===200){saved=copy;live=true;configure();}
            done(r.status===200&&copy.device===device);
        });
    }};
}
root.ReaderInput={names:names,labels:labels,actions:actions,titles:titles,defaults:defaults,engine:engine,inputs:inputs,attach:attach,form:form};
}(typeof window==='undefined'?module.exports:window));
