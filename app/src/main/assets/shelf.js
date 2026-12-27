/* Console shell. ES5 + XHR, one server-owned session per document. */
(function (window, document) {
'use strict';
var body=document.body,sid=body.getAttribute('data-session'),run=body.getAttribute('data-run'),serial=0;
var S=window.Shelf={sid:sid,run:run,books:[],volumes:{},view:{},prefs:{},id:'',scene:'home',
    zone:'books',tab:1,index:0,grid:null,detail:null,seq:0,alive:true,online:false,modal:null,
    panel:'',list:[],focus:0,busy:false,reading:false,working:false,forceView:false,keys:null,
    epoch:0,rebinding:false};
function $(id){return document.getElementById(id);}
function now(){return Date.now();}
function clamp(value,a,b){return Math.max(a,Math.min(b,value));}
function extend(dst,src){for(var k in src)if(Object.prototype.hasOwnProperty.call(src,k))dst[k]=src[k];return dst;}
function el(name,parent,cls,text){
    var node=document.createElement(name);
    if(cls)node.className=cls;if(text!==undefined)node.textContent=text;
    if(parent)parent.appendChild(node);return node;
}
function button(parent,label,fn,cls){
    var b=el('button',parent,cls,label);
    b.onclick=function(e){if(e)e.stopPropagation();if(!b.disabled)fn(b);};return b;
}
function find(list,id){for(var i=0;list&&i<list.length;i++)if(list[i].id===id)return list[i];return null;}
function listen(node,name,fn){node.addEventListener(name,fn,false);}
function frame(fn){return (window.requestAnimationFrame||function(f){setTimeout(f,17);})(fn);}
// Coordinates in the reading UI are logical CSS pixels. A hardware key always
// keeps its original action. Only physical touch/pointer positions are inverted.
function measure(p){
    var vv=window.visualViewport,safe=getComputedStyle($('safe'));
    var x=parseFloat(safe.paddingLeft)||0,y=parseFloat(safe.paddingTop)||0;
    var w=Math.min(innerWidth,vv&&vv.width||innerWidth),h=Math.min(innerHeight,vv&&vv.height||innerHeight);
    var bottom=Math.max(parseFloat(safe.paddingBottom)||0,[0,24,40,56,72,96][p&&p.inset||0]||0);
    w=Math.max(1,Math.floor(w-x-(parseFloat(safe.paddingRight)||0)));
    h=Math.max(1,Math.floor(h-y-bottom));
    var a=p&&p.rotation||0;
    return {w:a?h:w,h:a?w:h,width:w,height:h,angle:a,x:x+(vv?vv.offsetLeft||0:0),y:y+(vv?vv.offsetTop||0:0)};
}
function arrange(p){
    if(S.placeNotice)S.placeNotice();
    var area=S.area=measure(p),space=$('readerSpace'),a=area.angle;
    S.w=area.w;S.h=area.h;
    space.style.width=S.w+'px';space.style.height=S.h+'px';
    space.style.left=area.x+'px';space.style.top=area.y+'px';
    space.style.transform=a===1?'translateX('+area.width+'px) rotate(90deg)':
        a===2?'translateY('+area.height+'px) rotate(-90deg)':'none';
    space.classList.toggle('tall',S.h>S.w);
    space.style.setProperty('--unit',Math.max(3.2,Math.min(S.w,S.h)/100)+'px');
    space.style.setProperty('--rw',S.w/100+'px');space.style.setProperty('--rh',S.h/100+'px');
    var shelf=measure({inset:S.prefs.inset});
    $('shell').style.bottom=Math.max(0,innerHeight-shelf.y-shelf.height)+'px';
    $('shell').style.top=shelf.y+'px';
    $('shell').style.left=shelf.x+'px';$('shell').style.right=Math.max(0,innerWidth-shelf.x-shelf.width)+'px';
}
function point(p){
    var area=S.area,x=p.clientX-area.x,y=p.clientY-area.y;
    return area.angle===1?{x:y,y:area.width-x}:area.angle===2?{x:area.height-y,y:x}:{x:x,y:y};
}
function logicalRect(node){
    var r=node.getBoundingClientRect();
    if(!$('readerSpace').contains(node))return r;
    var a=point({clientX:r.left,clientY:r.top}),b=point({clientX:r.right,clientY:r.bottom});
    return {left:Math.min(a.x,b.x),right:Math.max(a.x,b.x),top:Math.min(a.y,b.y),bottom:Math.max(a.y,b.y),
        width:Math.abs(b.x-a.x),height:Math.abs(b.y-a.y)};
}
arrange();
function unique(path){
    var request=encodeURIComponent(run)+'-'+now()+'-'+(++serial);
    return path+(path.indexOf('?')<0?'?':'&')+'request='+request;
}
function req(path,data,cb,limit){
    var xhr=new XMLHttpRequest(),done=false;
    function end(code,error){
        if(done)return;done=true;clearTimeout(timer);
        var value='';
        try{value=xhr.responseText||'';}catch(ignore){}
        cb({status:code,error:error||'',value:value});
    }
    function cancel(){if(!done){done=true;clearTimeout(timer);xhr.abort();}}
    var timer=setTimeout(function(){end(0,'连接超时');xhr.abort();},limit||10500);
    try{
        xhr.open(data===null?'GET':'POST',unique(path),true);
        xhr.setRequestHeader('X-Lab',sid);
        xhr.setRequestHeader('Cache-Control','no-cache, no-store');
        if(data!==null)xhr.setRequestHeader('Content-Type','application/json');
        xhr.onload=function(){end(xhr.status);};xhr.onerror=function(){end(0,'手机连接中断');};
        xhr.send(data===null?null:JSON.stringify(data));
    }catch(e){end(0,'无法连接手机');}
    return cancel;
}
// Fire and forget. No history, resend timers or offline queue on the console.
var reporting=0,action=0;
if(window.performance&&performance.addEventListener&&performance.clearResourceTimings){
    performance.addEventListener('resourcetimingbufferfull',function(){performance.clearResourceTimings();});
}
S.actionStart=function(source){
    if(!S.logging)return;
    action++;S.report('input',{source:source},true);
};
S.report=function(event,values,verbose){
    if(!S.logging||verbose&&S.logging<2||!S.alive||!S.id||!S.online||S.rebinding||reporting>=2)return;
    var data=extend({op:'diagnostic',id:S.id,event:event,action:action,clock:window.performance&&performance.now?Math.round(performance.now()):0},values||{});
    reporting++;
    req('/api/shelf?do=diagnostic',data,function(){reporting--;},1800);
};
S.logMode=function(mode){
    if(mode&&!S.logging){
        S.logging=mode;
        var ua=navigator.userAgent;
        S.report('ready',{width:S.w,height:S.h,browser:+((/NintendoBrowser\/[\d.]*\.(\d+)/.exec(ua)||[])[1]||0),
            webkit:+((/AppleWebKit\/(\d+)/.exec(ua)||[])[1]||0)});
    }
    S.logging=mode||0;
};
listen(window,'error',function(e){S.report('scriptError',{line:e.lineno||0,column:e.colno||0});});
listen(window,'unhandledrejection',function(){S.report('promiseError');});
function call(op,data,ok,fail,limit){
    var epoch=S.epoch;
    var msg=extend({id:S.id,op:op},data||{}),trace=msg.trace?'&op='+msg.trace:'';
    var complete=S.shareViewport&&(op==='poll'||op==='display'||op==='viewport')&&S.shareViewport(op,msg);
    return req('/api/shelf?do='+op+trace,msg,function(r){
        if(complete)complete(r.status===200);
        if(!S.alive||epoch!==S.epoch)return;
        var value;try{value=JSON.parse(r.value);}catch(ignore){}
        if(r.status===200&&value){if(ok)ok(value);}
        else{
            var reason=value&&value.error||r.error||(r.status===409?'服务已更改，请重新连接':'请求未完成');
            var expired=r.status===409&&(!value||value.expired);
            if(fail)fail(reason,r.status,expired);else if(!expired)toast(reason);
            if(expired&&S.invalid&&!S.rebinding&&S.id&&epoch===S.epoch)S.invalid();
        }
    },limit);
}
function leaf(v,p,edge,op,from,to,left,right){
    return unique('/leaf?sid='+sid+'&v='+v+'&p='+p+'&edge='+clamp(Math.ceil(edge),96,4096)
        +(S.volumes[v]?'&stamp='+S.volumes[v].vol.stamp:'')
        +(op?'&op='+op:'')+(from!==undefined?'&from='+Math.round(from*1000000)+'&to='+Math.round(to*1000000):'')
        +(left!==undefined?'&left='+Math.round(left*1000000)+'&right='+Math.round(right*1000000):''));
}
function release(img){
    if(!img)return;img.onload=img.onerror=null;img._piece=null;img._trace=null;
    // A decoded image used only by drawImage() has never had a DOM owner.
    // Chrome can retain its empty wrapper after removing src off-document.
    // Attach hidden for synchronous teardown only, without another paint.
    if(!img.parentNode&&img.getAttribute('src')){
        img.style.display='none';body.appendChild(img);
    }
    img.cancel=null;img.removeAttribute('src');if(img.parentNode)img.parentNode.removeChild(img);
}
function clear(node){
    if(!node)return;
    var list=node.querySelectorAll('.cover');
    for(var i=0;i<list.length;i++)unload(list[i]);
    while(node.firstChild)node.removeChild(node.firstChild);
}
function selected(node){return node&&node.classList.contains('focus');}
function choose(node,scope){
    var old=(scope||document).querySelectorAll('.focus');
    for(var i=0;i<old.length;i++){old[i].classList.remove('focus');old[i].removeAttribute('aria-current');}
    if(node){node.classList.add('focus');node.setAttribute('aria-current','true');}
}
function reveal(node,container,vertical){
    if(!node||!container)return;
    var r=logicalRect(node),c=logicalRect(container),delta;
    if(vertical){
        var top=r.top-(node.classList.contains('book')?innerHeight*.074:12);
        delta=top<c.top?top-c.top-5:r.bottom+12>c.bottom?r.bottom+12-c.bottom:0;
    }else{
        var margin=($('readerSpace').contains(node)?S.w:innerWidth)*.014;
        delta=r.left-margin<c.left?r.left-margin-c.left:r.right+margin>c.right?r.right+margin-c.right:0;
    }
    if(delta){
        var pos=(vertical?container.scrollTop:container.scrollLeft)+delta;
        if(!S.prefs.motion&&container.scrollTo){
            try{container.scrollTo(vertical?{top:pos,behavior:'smooth'}:{left:pos,behavior:'smooth'});return;}catch(ignore){}
        }
        if(vertical)container.scrollTop=pos;else container.scrollLeft=pos;
    }
}
var toastTimer;
function toast(text,ms,title,work){
    var t=$('toast');clearTimeout(toastTimer);clear(t);t.hidden=false;t.textContent=text;
    if(work)button(t,title,work);
    if(ms!==0)toastTimer=setTimeout(function(){t.hidden=true;},ms||1650);
}
function reconnect(){
    if(S.alive&&S.resumeLink&&(S.id||S.rebinding)){S.resumeLink();return;}
    location.replace(unique('/shelf'));
}
function replaceSession(info){
    if(!info||info.version!==body.getAttribute('data-build')||!info.session||
       !info.id||info.id.indexOf(info.session+'-')!==0)return false;
    sid=S.sid=info.session;run=S.run=info.id;S.id='';S.epoch++;
    body.setAttribute('data-session',sid);body.setAttribute('data-run',run);
    return true;
}
function popup(title,text,buttons,onCancel,timeout){
    if(S.modal)closePopup();
    if(S.interrupt)S.interrupt('dialog');
    var p=$('prompt'),choices=p.querySelector('.choices');clear(choices);p.hidden=false;
    p.querySelector('h2').textContent=title;p.querySelector('p').textContent=text;
    var state=S.modal={index:0,buttons:[],cancel:onCancel||function(){}};if(S.preferences)S.preferences.display();
    buttons.forEach(function(pair){
        state.buttons.push(button(choices,pair[0],function(){closePopup();pair[1]();}));
    });
    choose(state.buttons[0],choices);
    if(timeout)state.timer=setTimeout(function(){if(S.modal===state){closePopup();state.cancel(true);}},timeout);
}
function closePopup(){
    if(!S.modal)return;clearTimeout(S.modal.timer);S.modal=null;$('prompt').hidden=true;if(S.preferences)S.preferences.display();
    clear($('prompt').querySelector('.choices'));
}
function modalAction(action){
    var m=S.modal;if(!m)return false;
    if(action==='ok'||action==='next')m.buttons[m.index].click();
    else if(action==='back'||action==='prev'){closePopup();m.cancel(false);}
    else{
        m.index=clamp(m.index+(/left|up/.test(action)?-1:1),0,m.buttons.length-1);
        choose(m.buttons[m.index],$('prompt'));
    }
    return true;
}
// The browser owns the timeout. Keep one estimate per document across books
// and reconnects, even while reminders are disabled.
// A receipt describes only a position confirmed by the phone. Neither a
// rendered frame, nor an anchor/viewport response advances this record.
function Receipt(vol,known){
    this.vol=vol;this.point=null;this.rev=-1;this.serial=0;
    this.pending=false;this.failed=false;
    if(known&&known.rev)this.accept({saved:true,position:known,rev:known.rev},false);
}
Receipt.prototype.start=function(){
    this.pending=true;this.at=now();return ++this.serial;
};
Receipt.prototype.accept=function(out,more){
    var p=out&&out.position;
    if(!out||!out.saved||!p||p.vol!==this.vol||!(p.page>0)||!(out.rev>=this.rev)||p.rev!==out.rev)return false;
    this.rev=out.rev;this.point=p;
    if(!more)this.failed=this.pending=false;
    return true;
};
Receipt.prototype.end=function(serial,r,more){
    if(!serial||serial!==this.serial)return;
    if(r&&r.conflict){this.failed=this.pending=false;return;}
    if(!this.accept(r,more)){this.failed=true;this.pending=false;}else if(more)this.at=now();
};
Receipt.prototype.text=function(novel,offline,unsent){
    if(!this.failed&&!(offline&&unsent)&&!(this.pending&&(offline||now()-this.at>4000)))return '';
    var p=this.point,where='';
    if(p&&(!novel||typeof p.offset==='number')){
        where=novel?'第 '+p.page+' 章 · 全书 '+p.percent+'%':'第 '+p.page+' 页';
    }
    return (where?'手机已保存至'+where:'阅读进度尚未确认')+(offline?'，等待重连':'，正在重试');
};
S.newReceipt=function(vol){
    var item=S.volumes[vol],pos=item&&item.vol.pos;
    return new Receipt(vol,pos&&(!pos.stamp||pos.stamp===item.vol.stamp)?pos:null);
};
function pendingText(){
    var r=S.reader,p=r&&r.current,ack=S.novel?S.novelReceipt:S.reading&&p&&!r.conflict&&r.receipt;
    var offline=!S.online||S.rebinding;
    if(!S.novel&&S.reading&&p&&!r.conflict&&offline&&r.unsent&&(!ack||ack.vol!==p.vol))ack=S.newReceipt(p.vol);
    if(!ack||!S.novel&&ack.vol!==p.vol)return '';
    return ack.text(S.novel,offline,!S.novel&&r.unsent);
}
// Place in the host's reading coordinates. Rotation never changes the
// reading area or its pagination. Rectangles exclude all live controls.
function noticeSpot(w,h,bw,bh,blocks,center){
    var gap=Math.max(4,Math.round(Math.min(w,h)*.012)),mid=(w-bw)/2;
    function free(x,y){
        if(x<0||x+bw>w||y<0||y+bh>h)return false;
        for(var i=0;i<blocks.length;i++){
            var b=blocks[i];
            if(x<b.right+gap&&x+bw>b.left-gap&&y<b.bottom+gap&&y+bh>b.top-gap)return false;
        }
        return true;
    }
    var xs=center?[mid,w-bw-gap,gap]:[w-bw-gap,mid,gap],ys=[gap];
    blocks.forEach(function(b){if(b.bottom>0&&b.bottom<h)ys.push(Math.ceil(b.bottom)+gap);});
    ys.sort(function(a,b){return a-b;});ys.push(h-bh-gap);
    for(var y=0;y<ys.length;y++)for(var x=0;x<xs.length;x++){
        if(free(xs[x],ys[y]))return {x:xs[x],y:ys[y]};
    }
    return null;
}
function localBox(rect,host,rot){
    var l=rect.left-host.left,t=rect.top-host.top,r=rect.right-host.left,b=rect.bottom-host.top;
    if(rot===1)return {left:t,right:b,top:host.width-r,bottom:host.width-l};
    if(rot===2)return {left:host.height-b,right:host.height-t,top:l,bottom:r};
    return {left:l,right:r,top:t,bottom:b};
}
function placeNotice(){
    if(!notice||notice.hidden)return;
    var home=!S.novel&&!S.reading&&!S.panel;
    var host=(S.novel?$('pn'):S.reading||S.panel?$('readerSpace'):null)||body;
    if(notice.parentNode!==host)host.appendChild(notice);
    var root=host===body?{top:0,left:0,width:innerWidth,height:innerHeight}:host.getBoundingClientRect();
    var tr=host.style.transform||'',rot=tr.indexOf('rotate(90deg)')>=0?1:tr.indexOf('rotate(-90deg)')>=0?2:0;
    var w=rot?root.height:root.width,h=rot?root.width:root.height;
    var scope=host===body?document:host,blocks=[];
    var selectors=S.novel?'.pn-head,.pn-foot,.pn-sheet,.pn-running,.pn-folio':
        home?'#top button,#top .ferry,#clock,#keys':'#panel button,#panel input,#panel [role=slider],#scrub,#leaveFailed,#folio';
    var nodes=scope.querySelectorAll(selectors);
    for(var i=0;i<nodes.length;i++){
        var rect=nodes[i].getBoundingClientRect();
        if(rect.width&&rect.height)blocks.push(localBox(rect,root,rot));
    }
    notice.style.left='0px';
    notice.style.maxWidth=Math.max(1,w-18)+'px';
    var bw=notice.offsetWidth,bh=notice.offsetHeight;
    var spot=null;
    if(home){
        var top=$('top').getBoundingClientRect(),nav=$('categories').lastElementChild;
        var left=nav?nav.getBoundingClientRect().right:0,right=$('phone').getBoundingClientRect().left;
        if(right-left>=bw+22&&top.height>=bh+6)spot={x:(right+left-bw)/2,y:top.top+(top.height-bh)/2};
        else blocks.push(localBox(top,root,rot));
    }
    if(!spot)spot=noticeSpot(w,h,bw,bh,blocks,!!(home||S.panel||S.novel&&$('pn').querySelector('.pn-bars:not([hidden])')));
    notice.style.visibility=spot?'visible':'hidden';
    if(spot){notice.style.left=spot.x+'px';notice.style.top=spot.y+'px';}
}
var noticeFrame=false;
S.placeNotice=function(){
    if(!notice||notice.hidden||noticeFrame)return;
    noticeFrame=true;frame(function(){noticeFrame=false;placeNotice();});
};
var openedAt=now(),warned=false,noticeUntil=0,notice=null,lastCheck=0,clockTick;
function checkpoint(){
    if(!S.online||!S.alive||S.rebinding||S.blocked||document.hidden)return;
    if(S.novel){PaperNovel.checkpoint();return;}
    if(!S.reading||S.busy||!S.reader||S.reader.conflict||S.reader.issue)return;
    var line=S.reader.strip;
    if(line)line.saveNow();
    if(S.reader.retrySave&&!S.reader.saving)S.retryPosition();
    var anchor=S.readingAnchor&&S.readingAnchor();
    if(anchor&&line&&line.mergeHints()){line.queueHint(true,true);return;}
    if(anchor)call('viewport',{viewport:line?line.viewport():null,anchor:anchor},function(){},function(){},2500);
}
function clock(){
    var d=new Date(),t=now(),lead=S.prefs.windowNotice||0;
    var elapsed=window.performance&&performance.now?performance.now():t-openedAt;
    // The applet may have started before this document. Keep saving until
    // the original twenty-minute boundary even with the earlier warning.
    var margin=20000,remaining=1200000-margin-elapsed,final=remaining<=30000;
    if(remaining<=60000&&remaining>=-margin&&t-lastCheck>=(final?4000:8000)&&S.alive&&!document.hidden&&S.online){
        lastCheck=t;checkpoint();
    }
    S.closingSoon=final&&S.alive&&!document.hidden;
    var ready=lead&&S.alive&&!document.hidden;
    if(ready&&!final&&!warned&&remaining<=lead*60000&&!S.modal&&!S.panel&&!S.busy){
        warned=true;noticeUntil=t+4000;
    }
    var warning=final&&S.alive&&!document.hidden?pendingText():'';
    if(ready&&(final||t<noticeUntil)||warning){
        if(!notice){
            notice=el('div',body);notice.id='pfWindow';
            notice.setAttribute('role','timer');notice.setAttribute('aria-live','off');
        }
        notice.hidden=false;notice.classList.toggle('ending',final);
        notice.classList.toggle('urgent',remaining<=10000);
        notice.classList.toggle('saveWarning',!!warning);
        var label=remaining<=0?'窗口即将关闭':final?'约 00:'+('0'+Math.ceil(remaining/1000)).slice(-2):
            '窗口剩余约 '+Math.ceil(remaining/60000)+' 分钟';
        if(warning)label=(lead?label+'　·　':'')+warning;
        if(notice.textContent!==label)notice.textContent=label;
        placeNotice();
    }else if(notice){
        notice.hidden=true;
        if(notice.parentNode!==body)body.appendChild(notice);
    }
    var text=('0'+d.getHours()).slice(-2)+':'+('0'+d.getMinutes()).slice(-2);
    if($('clock').textContent!==text)$('clock').textContent=text;
}
var paintTimer,color='';
function palette(img){
    if(!img||!img.naturalWidth||S.prefs.color===1)return;
    try{
        var canvas=document.createElement('canvas');canvas.width=canvas.height=6;
        var ctx=canvas.getContext('2d');ctx.drawImage(img,0,0,6,6);
        var pixels=ctx.getImageData(0,0,6,6).data,r=0,g=0,b=0;
        for(var i=0;i<pixels.length;i+=4){r+=pixels[i];g+=pixels[i+1];b+=pixels[i+2];}
        canvas.width=canvas.height=0;
        var v=[r,g,b].map(function(k){return Math.round(k/36*.76+26);}).join(',');
        if(v===color)return;color=v;
        var next=$('ambientNext'),base=$('ambient');
        clearTimeout(paintTimer);
        next.style.background='radial-gradient(ellipse at 28% 35%,rgba('+color+',.39),transparent 76%)';
        next.style.opacity='1';
        paintTimer=setTimeout(function(){base.style.background=next.style.background;next.style.opacity='0';},360);
    }catch(ignore){}
}
var drawing=0,scheduled=false;
function cover(parent,vol,title,page){
    var c=el('div',parent,'cover'),a=el('div',c,'art');
    el('span',a,'',title||'');c._vol=vol;c._page=page||1;
    a.style.background='hsl('+(parseInt((vol||'1234').slice(0,4),16)%360)+',21%,32%)';
    return c;
}
function visible(c){
    if(!S.alive||document.hidden||!document.body.contains(c)||c.offsetWidth===0||c.offsetHeight===0)return false;
    if((S.reading||S.busy||S.panel==='settings')&&$('shell').contains(c))return false;
    var r=c.getBoundingClientRect(),a=c.parentNode;
    if(r.right<=0||r.bottom<=0||r.left>=innerWidth||r.top>=innerHeight)return false;
    while(a&&a!==body){
        if(a.hidden)return false;
        if(a.id==='shelf'||a.id==='panel'||a.classList.contains('rail')||a.classList.contains('drawer')){
            var cr=a.getBoundingClientRect();
            if(r.left>=cr.right||r.right<=cr.left||r.top>=cr.bottom||r.bottom<=cr.top)return false;
        }
        a=a.parentNode;
    }
    return true;
}
function unload(c){
    if(!c._img)return;
    if(c._loading){drawing--;c._loading=false;}
    release(c._img);c._img=null;
    c.firstChild.classList.remove('ready');c.firstChild.style.width=c.firstChild.style.height='';
}
function size(c){
    var img=c._img;if(!img||!img.naturalWidth)return;
    var w=c.clientWidth,h=c.clientHeight;
    var scale=Math.min(w/img.naturalWidth,h/img.naturalHeight);
    c.firstChild.style.width=Math.round(scale*img.naturalWidth)+'px';c.firstChild.style.height=Math.round(scale*img.naturalHeight)+'px';
}
function load(c){
    if(S.volumes[c._vol]&&S.volumes[c._vol].book.novel)return;
    if(S.panel==='settings'||!c._vol||c._loading||c._img||c._bad||drawing>=2)return;
    var img=c._img=new Image();c._loading=true;drawing++;
    function done(success){
        if(c._img!==img)return;
        c._loading=false;drawing--;img.onload=img.onerror=null;
        if(!success||!visible(c)){c._bad=!success;unload(c);covers();return;}
        c.firstChild.appendChild(img);size(c);
        frame(function(){if(c._img===img)c.firstChild.classList.add('ready');});
        if(selected(c.parentNode)||c.parentNode.id==='portrait')palette(img);
        covers();
    }
    img.onload=function(){done(true);};img.onerror=function(){done(false);};
    img.src=leaf(c._vol,c._page,Math.max(c.offsetHeight,c.offsetWidth),'cover');
}
function paint(){
    scheduled=false;
    var list=document.querySelectorAll('#shell .cover,#panel .cover'),priority=[],rest=[];
    for(var i=0;i<list.length;i++){
        var c=list[i];
        if(!visible(c))unload(c);
        else if(c._img)size(c);
        else if(selected(c.parentNode)||c.parentNode.id==='portrait')priority.push(c);
        else rest.push(c);
    }
    priority.concat(rest).forEach(load);
}
// Release both in-flight and decoded covers now, before a later load can bind.
S.dropCovers=function(){
    var list=document.querySelectorAll('#shell .cover,#flight .cover');
    for(var i=0;i<list.length;i++)unload(list[i]);
};
S.cacheReport=function(clean){
    var report={active:0,idle:0,removed:0,errors:0,parts:{}};
    function group(key){return report.parts[key]={active:0,idle:0};}
    function count(part,used,drop){
        var field=used?'active':'idle';
        part[field]++;report[field]++;
        if(clean&&!used)try{drop();report.removed++;}catch(e){report.errors++;}
    }
    var page=group('page'),hd=group('hd'),cover=group('cover'),canvas=group('canvas');
    var reader=S.reader,displayed=S.reading&&!!reader.current;
    var images=$('surface').querySelectorAll('img');
    Array.prototype.forEach.call(images,function(img){
        count(page,displayed,function(){release(img);});
    });
    var fine=$('fine'),lens=$('lens');
    Array.prototype.slice.call(fine.children).forEach(function(img){
        count(hd,displayed,function(){release(img);});
    });
    var covers=document.querySelectorAll('#shell .cover,#flight .cover,#panel .cover');
    Array.prototype.forEach.call(covers,function(c){
        if(c._img)count(cover,visible(c),function(){unload(c);});
    });
    if(lens.width&&lens.height)count(canvas,!!reader.temporary&&!lens.hidden,function(){lens.width=lens.height=0;});
    var line=reader.strip,b=report.buffer=line?line.snapshot():{up:0,down:0,inflight:0,bytes:0};
    report.budget=line?line.budget*4:32*1024*1024;
    report.pending=b.inflight;
    report.bytes=b.bytes;
    var live=[];
    function bytes(img){return (img.naturalWidth||0)*(img.naturalHeight||0)*4;}
    function image(img){
        if(!img||live.indexOf(img)!==-1||!img.getAttribute('src'))return;
        live.push(img);report.bytes+=bytes(img);
        if(!img.complete)report.pending++;
    }
    Array.prototype.forEach.call(images,image);
    Array.prototype.forEach.call(fine.children,image);
    Array.prototype.forEach.call(covers,function(c){image(c._img);});
    [reader.batch,line&&line.loading].forEach(function(task){
        if(task&&task.images)task.images.forEach(image);
    });
    if(lens.width&&lens.height&&!lens.hidden)report.bytes+=lens.width*lens.height*4;
    report.active+=b.up+b.down+b.inflight;
    return report;
};
function covers(){
    if(!S.novel&&!scheduled){scheduled=true;frame(paint);}
}
listen(document,'visibilitychange',function(){if(document.hidden)paint();else covers();});
function connection(ok){
    S.online=ok;$('phone').classList.toggle('off',!ok);
    $('phone').setAttribute('aria-label',ok?'手机有响应':'与手机的连接中断');
}
function updateView(v){
    S.view=v;S.books=v.books;S.prefs=v.prefs;S.volumes={};
    if(!S.reading)arrange({inset:S.prefs.inset});
    S.books.forEach(function(b){
        b.editions.forEach(function(ed){
            ed.volumes.forEach(function(vol,i){S.volumes[vol.id]={book:b,edition:ed,vol:vol,index:i};});
        });
    });
    body.classList.toggle('light',S.prefs.theme===1);body.classList.toggle('still',S.prefs.motion===1);
    if(S.prefs.color){$('ambient').style.background=$('ambientNext').style.background='none';color='';}
    if(S.configInput)S.configInput();if(S.preferences)S.preferences.display();
}
var viewSeq=0;
function sync(done,fail){
    var v=++viewSeq;
    call('view',{},function(data){
        if(v!==viewSeq)return;
        updateView(data);if(done)done();
    },fail);
}
var NOVELS=2,FAVORITES=3,tabs=['继续阅读','漫画','小说','收藏'];
function books(){
    var list=S.books.slice();
    if(S.tab===0)list=list.filter(function(b){return b.last&&b.last.vol;}).sort(function(a,b){return b.last.rev-a.last.rev;});
    if(S.tab===1||S.tab===NOVELS)list=list.filter(function(b){return !!b.novel===(S.tab===NOVELS);});
    if(S.tab===FAVORITES)list=list.filter(function(b){return b.favorite;});
    return list;
}
function byId(id){return find(S.books,id);}
var tabMemory=[];
function changeTab(next,zone){
    var old=S.list[S.index];if(old)tabMemory[S.tab]=old.id;
    S.tab=next;S.zone=zone;
    var choices=books(),last=find(choices,tabMemory[next]);
    S.index=last?choices.indexOf(last):0;
    home();
}
function shelfKey(action,key,zone){
    if(zone==='books'){
        if(key==='L'&&action==='prev')return 'tabs';
        if(key==='R'&&action==='next')return 'readBook';
    }
    if(zone==='settings'&&key==='R'&&action==='next')return 'ok';
    if(zone==='settings'&&key==='L'&&action==='prev')return 'tabs';
    return action;
}
function jumpIndex(index,delta,multi,count){
    return clamp(index+delta*(multi?12:6),0,Math.max(0,count-1));
}
function directTarget(b){
    var last=b.last||{},ed=find(b.editions,b.picked||last.edition);
    if(!ed||ed.missing||(!last.vol&&!b.editionChosen&&b.editions.length>1))return null;
    var id=last.edition===ed.id&&last.vol||ed.resume;
    var vol=id?find(ed.volumes,id):ed.volumes[0];
    if(!vol||!vol.available)return null;
    var point=last.vol===vol.id?last:vol.pos||{};
    if(point.missingImage)return null;
    return {id:vol.id,page:point.page||0,y:point.y||0,image:point.image||''};
}
function readSelected(){
    var b=S.list[S.index];if(!b){activate();return;}
    var target=directTarget(b);
    if(!target){detail(b);return;}
    openVolume(target.id,target.page,target.y,target.image);
}
function footer(){
    S.placeNotice();
    var keys=$('keys');clear(keys);
    function hint(name,title,fn){
        var k=button(keys,'',fn);
        if(name)el('kbd',k,'',name);el('span',k,'',title);
    }
    var d=S.scene==='detail',f=S.list[S.index],row=d&&S.detail?byId(S.detail.book):f;
    var labels=S.labels||{},ok=labels.ok||'确认',back=labels.back||'返回';
    if(!d&&S.zone==='tabs'){
        hint(labels.tabs||'← →','切换分类',function(){category(1);});
        hint('↓','进入书架',activate);return;
    }
    if(!d&&S.zone==='settings'){
        hint(labels.shoulderBack||'←','分类栏',function(){navigate('tabs');});
        hint(labels.shoulderOpen||ok,'设置',activate);return;
    }
    if(d)hint('← →','选卷',function(){S.detailZone='rail';focusDetail();});
    else{
        if(innerWidth>innerHeight*1.42)el('span',keys,'bookNavHint','方向键 / 摇杆 选书');
        hint(labels.shoulderBack||'↑','分类栏',function(){navigate('tabs');});
        if(S.list.length>1&&labels.jump)hint(labels.jump,'快跳',function(){navigate('in');});
    }
    if(row)hint(labels.favorite,row.favorite?'取消收藏':'收藏',favorite);
    if(!d&&S.list.length>1&&S.tab!==0)hint(labels.layout,S.multi?'单行':'网格',layout);
    if(d)hint(labels.shoulderBack||back,'书架',backAction);
    if(row){
        var target=!d&&directTarget(row);
        if(!d&&labels.shoulderOpen)hint(labels.shoulderOpen,target?(target.page?'续读':'阅读'):'详情',readSelected);
        else hint(d&&labels.shoulderOpen||ok,d?'打开':S.tab===0?'继续阅读':'详情',activate);
    }else hint(labels.shoulderOpen||ok,'查看书库',activate);
}
function head(){
    var nav=$('categories');clear(nav);
    tabs.forEach(function(label,i){
        var item=button(nav,label,function(){changeTab(i,'books');});
        if(i===S.tab)item.classList.add('active');
    });
    $('phone').onclick=function(){if(!S.online)reconnect();else toast('手机有响应');};
    $('settings').onclick=function(){S.settings(false);};
    $('top').hidden=false;
}
function category(delta){
    if(S.scene==='detail'){backAction();return;}
    changeTab((S.tab+delta+tabs.length)%tabs.length,S.zone==='tabs'?'tabs':'books');
}
function layout(){
    if(S.tab===0)return;
    S.grid=!S.multi;home();
}
function favorite(){
    var row=S.scene==='detail'?byId(S.detail.book):S.list[S.index];
    if(!row)return;
    call('favorite',{book:row.id,value:!row.favorite},function(){
        row.favorite=!row.favorite;
        toast(row.favorite?'已收藏':'已取消收藏');
        if(S.scene==='detail'&&$('heart'))$('heart').textContent=row.favorite?'取消收藏':'收藏';
        if(S.scene==='home'&&S.tab===FAVORITES)home();else footer();
    });
}
function home(keep){
    S.scene='home';S.reading=false;S.detail=null;
    arrange({inset:S.prefs.inset});
    $('shell').hidden=false;$('paper').hidden=true;head();
    var stage=$('stage'),old=$('shelf'),left=keep&&old?old.scrollLeft:0,top=keep&&old?old.scrollTop:0;clear(stage);
    S.list=books();S.index=clamp(S.index,0,Math.max(0,S.list.length-1));
    S.multi=S.tab!==0&&(S.grid===null?S.list.length>=7:S.grid);
    if(!S.list.length){
        var empty=el('div',stage,'empty appear');
        empty.innerHTML='<svg viewBox="0 0 24 24"><path d="M2 5q6-2 10 1 4-3 10-1v15q-6-2-10 1-4-3-10-1zM12 6v15M5 9l4 .5M5 12l4 .5"/></svg>';
        el('h2',empty,'',S.tab===0?'还没有阅读记录':S.tab===FAVORITES?'暂无收藏':S.tab===NOVELS?'还没有小说':'书架还是空的');
        el('p',empty,'',S.tab===NOVELS?'手机「书库 → 小说」可导入 TXT、EPUB。已授权的目录请在「书库管理」检查扫描结果。':S.tab===1?'在手机的「书库管理」中导入文件夹':S.tab===FAVORITES?'选择作品后，可以在这里收藏':'选一本漫画，下一次从这里继续');
        button(empty,S.tab===1||S.tab===NOVELS?'刷新书架':'浏览书库',function(){
            if(S.tab!==NOVELS)S.tab=S.books.length&&S.books.every(function(b){return b.novel;})?NOVELS:1;
            sync(home);
        });
    }else{
        var shelf=el('div',stage,'appear '+(S.multi?'multi':S.list.length<=6?'center count'+S.list.length:'crowded'));
        shelf.id='shelf';
        S.list.forEach(function(b,i){
            var item=button(shelf,'',function(){S.index=i;S.zone='books';focusHome();activate();},'book');
            item.setAttribute('aria-label',b.title);item.dataset.book=b.id;
            cover(item,S.tab===0?b.last.vol:b.cover,b.title);
            if(b.novel)el('small',item.querySelector('.art'),'novelFormat',b.editions[0].name);
            el('span',el('div',item,'bookTitle'),'',b.title);
        });
        shelf.scrollLeft=left;shelf.scrollTop=top;listen(shelf,'scroll',covers);
    }
    focusHome();footer();covers();
}
function focusHome(){
    var shelf=$('shelf'),item;
    if(S.zone==='tabs')item=$('categories').children[S.tab];
    else if(S.zone==='settings')item=$('settings');
    else item=shelf?shelf.children[S.index]:$('stage').querySelector('button');
    choose(item,$('shell'));
    if(shelf&&item&&item.classList.contains('book')){
        reveal(item,shelf,S.multi);
        var t=item.querySelector('.bookTitle');
        t.classList.toggle('long',t.scrollWidth>t.clientWidth+1);
        var rect=t.getBoundingClientRect();t.style.marginLeft=(rect.left<10?10-rect.left:rect.right>innerWidth-10?innerWidth-10-rect.right:0)+'px';
        palette(item.querySelector('img'));
    }
    footer();covers();
}

function rail(parent,edition,selectedIndex,callback){
    var strip=el('div',parent,'rail');
    edition.volumes.forEach(function(v,i){
        var cell=button(strip,'',function(){callback(i);},'vol');
        cell.setAttribute('aria-label',v.caption+' '+v.name);
        cover(cell,v.id,v.caption);el('span',cell,'cap',v.label);
    });
    listen(strip,'scroll',covers);
    if(strip.children[selectedIndex]){
        var item=strip.children[selectedIndex];
        strip.scrollLeft=item.offsetLeft-(strip.offsetWidth-item.offsetWidth)/2;
    }
    return strip;
}
function chooseEdition(){
    var b=byId(S.detail.book);
    var choices=b.editions.map(function(ed){
        return [ed.name+' · '+ed.volumes.length+' 卷',function(){
            call('edition',{book:b.id,value:ed.id},function(){
                b.picked=ed.id;b.editionChosen=true;detail(b,ed.id);
            });
        }];
    });
    popup('选择版本','各版本单独保存阅读进度。',choices);
}
function detail(b,edition,selectedVolume,zone){
    if(!b){home();return;}
    if(S.scene==='home'){
        var sc=$('shelf');S.backTo={left:sc?sc.scrollLeft:0,top:sc?sc.scrollTop:0,book:b.id};
    }
    var ed=find(b.editions,edition||b.picked),missing=!ed;
    if(!ed)ed=b.editions[0];
    var v=find(ed.volumes,selectedVolume||ed.resume)||ed.volumes[0];
    S.detail={book:b.id,ed:ed.id,vol:v.id,index:ed.volumes.indexOf(v),lost:missing,relocate:!!ed.missing};
    S.scene='detail';S.detailZone=zone||'read';head();
    var stage=$('stage');clear(stage);
    var d=el('div',stage,'appear');d.id='detail';
    var feature=el('div',d);feature.id='feature';el('div',feature).id='portrait';
    var info=el('div',feature);info.id='info';
    button(info,ed.name+'   ▾',chooseEdition,'edition').id='versions';
    el('h1',info,'',b.title);el('p',info).id='summary';
    var a=el('div',info,'actions');
    button(a,'在此阅读',function(){
        if(S.detail.relocate){S.detailZone='rail';focusDetail();toast('请确认要打开的卷册，或在手机重新定位');return;}
        openVolume(S.detail.vol);
    },'primary').id='read';
    button(a,'从头开始',function(){
        if(S.detail.lost){chooseEdition();return;}
        openVolume(ed.volumes[0].id,1);
    }).id='begin';
    button(a,b.favorite?'取消收藏':'收藏',favorite).id='heart';
    rail(d,ed,S.detail.index,function(i){setVolume(i);openVolume(S.detail.vol);});
    setVolume(S.detail.index,true);footer();
    if(missing)chooseEdition();
}
function setVolume(i,init){
    var state=S.detail,ed=find(byId(state.book).editions,state.ed),vol=ed.volumes[clamp(i,0,ed.volumes.length-1)];
    state.index=ed.volumes.indexOf(vol);state.vol=vol.id;
    if(!init){S.detailZone='rail';state.relocate=false;}
    var portrait=$('portrait');clear(portrait);cover(portrait,vol.id,vol.caption);
    var p=vol.pos,summary=vol.caption+' / 共 '+ed.volumes.length+' 卷   ·   '+(p.page?'第 '+p.page+' / '+p.total+' 页':'尚未阅读');
    if(byId(state.book).novel)summary=ed.name+' · '+(p.page?'第 '+p.page+' / '+p.total+' 章 · '+p.percent+'%':'尚未阅读');
    if(vol.duplicate||vol.gap)summary+=(vol.duplicate?' · 重号 ':' · 前方缺卷 ')+vol.name;
    $('summary').textContent=state.lost?'原版本不可用，请手动选择':state.relocate?'原卷或图片不可用，请手动选卷或在手机重新定位':vol.issue||summary;
    $('read').textContent=state.relocate?'选择卷册':p.page?'继续阅读':'开始阅读';
    focusDetail();covers();
}
function focusDetail(){
    var rail=$('detail').querySelector('.rail'),vol=rail.children[S.detail.index];
    choose(S.detailZone==='rail'?vol:$(S.detailZone),$('shell'));
    reveal(vol,rail,false);covers();
}
function activate(){
    if(S.scene==='detail'){
        if(S.detailZone==='rail')openVolume(S.detail.vol);else $(S.detailZone).click();
    }else if(S.zone==='settings')S.settings(false);
    else if(S.zone==='tabs'){S.zone='books';focusHome();}
    else if(!S.list.length)$('stage').querySelector('button').click();
    else if(S.tab===0){
        var p=S.list[S.index].last;
        openVolume(p.vol,p.page,p.y,p.image);
    }else detail(S.list[S.index]);
}
function openVolume(id,page,y,image){
    var item=S.volumes[id];
    if(!item||!item.vol.available){
        toast('原卷不可用，请在手机重新授权或定位');return;
    }
    if(S.detail&&S.detail.lost){chooseEdition();return;}
    if(item.book.novel){PaperNovel.open(id,page===1&&arguments.length===2);return;}
    function go(){S.open({vol:id,page:page||0,y:y||0,image:image||'',base:item.book.rev});}
    if((item.vol.duplicate||item.vol.gap)&&S.tab!==0)
        popup('请核对卷册',(item.vol.duplicate?'发现重号 · ':'前方缺卷 · ')+item.vol.name,[['打开本卷',go],['取消',function(){}]]);
    else go();
}
function backAction(){
    if(S.reading||S.busy){S.exit();return;}
    if(S.scene==='detail'){
        var old=S.backTo;home();
        if(old&&$('shelf')){$('shelf').scrollLeft=old.left;$('shelf').scrollTop=old.top;}
    }else if(S.zone!=='books'){S.zone='books';focusHome();}
    else{S.zone='tabs';focusHome();}
}
function navigate(action,logical){
    if(S.scene==='home')action=shelfKey(action,logical,S.zone);
    if(action==='readBook'){readSelected();return true;}
    if(action==='tabs'){S.zone='tabs';focusHome();return true;}
    var left=action==='left',right=action==='right',up=action==='up',down=action==='down',fast=action==='in'||action==='out';
    var delta=left||action==='out'?-1:1;
    if(action==='back'){backAction();return true;}
    if(action==='ok'){activate();return true;}
    if(action==='menu'||action==='settings'){S.settings(false);return true;}
    if(action==='favorite'||action==='bookmark'){favorite();return true;}
    if(action==='recent'){changeTab(0,'books');return true;}
    if(action==='dual'){layout();return true;}
    if(S.scene==='detail'){
        var ids=['read','begin','heart'],n=ids.indexOf(S.detailZone);
        if(action==='prev')backAction();
        else if(action==='next')activate();
        else if(up)S.detailZone=S.detailZone==='rail'?'read':'versions';
        else if(down)S.detailZone=S.detailZone==='versions'?'read':'rail';
        else if(left||right||fast){
            if(S.detailZone==='rail'||fast)setVolume(S.detail.index+delta*(fast?7:1));
            else if(S.detailZone==='versions')chooseEdition();
            else S.detailZone=ids[clamp(n+delta,0,2)];
        }else return false;
        if(S.scene==='detail')focusDetail();return true;
    }
    if(action==='prev'||action==='next'){category(action==='prev'?-1:1);return true;}
    if(S.zone==='settings'){
        if(left){changeTab(tabs.length-1,'tabs');}
        else if(down){S.zone='books';focusHome();}
        else if(up)S.settings(false);
        return true;
    }
    if(S.zone==='tabs'){
        if(left||right){
            if(right&&S.tab===tabs.length-1)S.zone='settings';
            else changeTab(clamp(S.tab+delta,0,tabs.length-1),'tabs');
        }else if(down)S.zone='books';
        focusHome();return true;
    }
    if(up&&(!S.multi||S.index<6))S.zone='tabs';
    else if(down&&(!S.multi||S.index+6>=S.list.length)){
        if(S.multi&&Math.floor(S.index/6)<Math.floor((S.list.length-1)/6))S.index=S.list.length-1;
        else if(!S.labels||!S.labels.shoulderOpen){
            var b=S.list[S.index];
            if(b)popup(b.title,'选择操作',[[S.tab===0?'继续阅读':'作品详情',activate],[b.favorite?'取消收藏':'收藏',favorite],['设置',function(){S.settings(false);}]]);
            else activate();
            return true;
        }
    }else if(fast)S.index=jumpIndex(S.index,delta,S.multi,S.list.length);
    else if(left||right||up||down)S.index=clamp(S.index+(up?-6:down?6:delta),0,Math.max(0,S.list.length-1));
    else return false;
    focusHome();return true;
}
function backShell(){
    var detailState=S.detail,zone=S.detailZone;
    if(detailState)detail(byId(detailState.book),detailState.ed,detailState.vol,zone);
    else{
        var b=S.list[S.index];
        if(b){var next=find(books(),b.id);if(next)S.index=books().indexOf(next);}
        home(true);
    }
}
function applySetting(book,key,value,done,failed){
    var fields={};if(key&&value!==null)fields[key]=value;
    call('prefs',{book:book,fields:fields,reset:!key,version:S.view.preferenceVersion,inherit:key&&value===null?key:undefined},function(next){
        S.view.preferenceVersion=next.version;delete next.version;
        if(book){var b=byId(book);if(b){if(!key)b.prefs={};else if(value===null)delete b.prefs[key];else b.prefs[key]=value;}}
        else{
            S.prefs=next;S.view.prefs=next;if(!key)S.view.custom={};else S.view.custom[key]=value;
            if(!S.reading)arrange({inset:next.inset});
            body.classList.toggle('light',next.theme===1);body.classList.toggle('still',next.motion===1);
            if(next.color){$('ambient').style.background=$('ambientNext').style.background='none';color='';}
        }
        if(S.configInput)S.configInput();if(done)done(next);
    },failed);
}
function effective(book){return extend(extend({},S.prefs),book&&byId(book)?byId(book).prefs:{});}
// Never persist identity or content in the browser. Only the phone can match
// a fresh portal landing to a confirmed display from the same service.
function resume(ticket){
    if(!ticket||S.prefs.resume)return false;
    var e=S.volumes[ticket.vol],p=e&&e.book.last;
    if(!e||!p||p.writer!==ticket.writer||ticket.rev!==p.rev||p.rev!==e.book.rev||
        ticket.stamp!==e.vol.stamp||p.vol!==ticket.vol||p.edition!==e.edition.id||e.book.picked!==p.edition||
        p.missing||e.edition.missing||!e.vol.available){
        toast('上次的书或进度有变化，请选择继续阅读',3200);return false;
    }
    if(e.book.novel)PaperNovel.open(p.vol,false,null,true);
    else S.open({vol:p.vol,page:p.page,image:p.image,y:p.y,base:p.rev,anchor:ticket.anchor,why:'reentry'});
    return true;
}
var startup;
function start(){
    clock();clearInterval(clockTick);clockTick=setInterval(clock,1000);
    function fail(msg){
        $('start').hidden=false;$('start').querySelector('b').textContent=msg;
        clearTimeout(startup);startup=setTimeout(function(){
            if(!S.alive)return;
            req('/api/ping',null,function(res){
                if(!S.alive)return;
                var info;try{info=JSON.parse(res.value);}catch(ignore){}
                if(!info||!replaceSession(info)){fail('请核对手机服务，版本变更后请重新进入');return;}
                join();
            },4000);
        },3500);
    }
    function join(){
    call('join',{run:+run.slice(run.lastIndexOf('-')+1),
        shape:[navigator.platform||'-',screen.width,screen.height,window.devicePixelRatio||1,navigator.language||'-'].join('|')},function(data){
        S.id=data.id;
        sync(function(){
            var showNovels=location.hash==='#novels';
            S.tab=showNovels?NOVELS:S.books.some(function(b){return b.last.vol;})?0:
                S.books.length&&S.books.every(function(b){return b.novel;})?NOVELS:1;
            $('start').hidden=true;connection(true);S.ahead=data.ahead!==false;S.logMode(data.logging);
            if(showNovels||!resume(data.resume))home();
            S.attach();S.poll();
        },fail);
    },fail);
    }
    join();
}
extend(S,{$:$,el:el,button:button,find:find,byId:byId,now:now,clamp:clamp,extend:extend,clear:clear,
    measure:measure,arrange:arrange,point:point,rect:logicalRect,
    unique:unique,url:unique,req:req,call:call,leaf:leaf,release:release,listen:listen,frame:frame,choose:choose,reveal:reveal,
    toast:toast,popup:popup,closePopup:closePopup,modalAction:modalAction,cover:cover,covers:covers,
    connection:connection,replaceSession:replaceSession,sync:sync,home:home,focusHome:focusHome,detailPage:detail,backShell:backShell,rail:rail,
    navigate:navigate,applySetting:applySetting,effective:effective,reconnect:reconnect,footer:footer,start:start});
function resized(){
    if(S.reading&&S.resize)S.resize();else arrange({inset:S.prefs.inset});
    covers();
}
listen(window,'resize',resized);
if(window.visualViewport){listen(window.visualViewport,'resize',resized);listen(window.visualViewport,'scroll',resized);}
listen(document,'fullscreenchange',resized);listen(document,'webkitfullscreenchange',resized);
listen(window,'pageshow',function(e){
    if(e.persisted){clearInterval(clockTick);clockTick=setInterval(clock,1000);reconnect();}
});
listen(window,'pagehide',function(){
    clearInterval(clockTick);if(notice)notice.hidden=true;
    if(S.novel)PaperNovel.discard();
    var anchor=S.readingAnchor&&S.readingAnchor(),audit;
    if(S.closeReadingWindow)try{audit=S.closeReadingWindow();}catch(ignore){}
    S.report('exit');S.alive=false;clearTimeout(startup);paint();
    if(S.id){
        try{
            var x=new XMLHttpRequest();x.open('POST',unique('/api/shelf?do=leave'),true);
            x.setRequestHeader('X-Lab',sid);x.setRequestHeader('Content-Type','application/json');
            x.send(JSON.stringify({op:'leave',id:S.id,anchor:anchor,audit:audit}));
        }catch(ignore){}
    }
    // A restored document must reconnect to the phone before showing any library data.
    $('shell').hidden=$('paper').hidden=$('panel').hidden=$('prompt').hidden=true;
    clear($('stage'));clear($('panel'));clear($('flight'));
    S.scene='home';S.list=[];S.books=[];S.view={};S.volumes={};S.prefs={};
    S.detail=S.modal=null;S.sid=S.id=sid='';body.removeAttribute('data-session');
});
}(window,document));
