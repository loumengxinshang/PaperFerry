/* Commit only the group that survived decode, handoff and the next paint opportunity. */
(function(S){
'use strict';
if(!S)return;
var $=S.$,el=S.el,button=S.button,call=S.call,now=S.now,clamp=S.clamp,frame=S.frame;
var paper=$('paper'),surface=$('surface'),panel=$('panel'),shade=$('shade');
var R=S.reader={current:null,issue:null,zoom:1,x:0,y:0,temporary:null,order:0,
    batch:null,queue:null,saving:false,retrySave:null,afterSave:null,conflict:null,strip:null,trigger:null};
var numberTimer,panelTimer,failed,flightTimer,flightStart=0,flightCover;
var vision=S.vision||{reset:function(){},changed:function(){},stop:function(){},hold:function(){},
    clearMap:function(){},schedule:function(){},bounds:function(x,y,w,h){return {x:x,y:y,w:w,h:h};}};
S.vision=vision;
var box=vision.bounds;
var ticket=0,metrics,stepCount=0,acceptRevision,transitionToken=0;
// Loading status has its own owner. It must never dismiss a choice,
 // a saved-position conflict or an explicit retry.
var hint=el('div',$('readerSpace'),'loadHint'),hintOwner,hintTimer,hintLong;
var leaveFailed=button($('readerSpace'),'返回书架',function(){
    if(R.current)exit(true);else{exit(true);S.home();}
},'leaveFailed');
hint.hidden=leaveFailed.hidden=true;
function stopHint(owner){
    if(owner!==hintOwner)return;
    clearTimeout(hintTimer);clearTimeout(hintLong);hint.hidden=true;hintOwner=null;
}
function startHint(owner){
    if(hintOwner==='network'&&owner!=='network')return;
    stopHint(hintOwner);hintOwner=owner;
    hintTimer=setTimeout(function(){
        if(owner!==hintOwner||!S.alive)return;
        hint.textContent=owner==='network'?'连接中断，正在重连':'正在加载…';hint.hidden=false;
    },380);
    hintLong=setTimeout(function(){
        if(owner!==hintOwner||!S.alive)return;
        hint.textContent=owner==='network'?'仍未连接，请检查手机热点和服务':'页面准备较慢，请稍候';
        if(owner==='network')button(hint,'立即重试',function(){if(!S.online)S.resumeLink();});
    },6000);
}
S.linkHint=function(online){
    if(online)stopHint('network');
    else if(hintOwner!=='network')startHint('network');
};
function item(){return R.current&&S.volumes[R.current.vol];}
function prefs(){return R.current?R.current.prefs:S.prefs;}
// Once decoding completes, drop the request closure and its batch references.
function cancelDecoded(){S.release(this);}
function imagePage(v,p,edge,trace,from,to,ok,err,row,left,right,stream){
    var img=new Image(),finished=false;
    if(stream)img.decoding='async';
    row.requestMs=now()-row.start;
    img.onload=function(){
        if(finished)return;
        row.loadMs=now()-row.start;
        function complete(){
            if(finished)return;finished=true;img.onload=img.onerror=null;
            row.decodeMs=now()-row.start;
            img._trace=trace;img.cancel=cancelDecoded;
            // Continuous bands are counted in full by loadBand. Sample the
            // expensive resource lookup and the separate wire event together.
            if(!S.logging||stream&&!stream.sampleRaster()){ok(img);return;}
            var metrics={trace:trace,load:Math.round(row.loadMs-row.requestMs),decode:Math.round(row.decodeMs-row.loadMs),
                width:img.naturalWidth,height:img.naturalHeight};
            // Optional timings only. Do not log resource names or keep a local timeline.
            if(S.logging&&window.performance&&performance.getEntriesByName)try{
                var entries=performance.getEntriesByName(img.src,'resource'),timing=entries[entries.length-1];
                if(timing&&timing.responseStart>0&&timing.responseEnd>=timing.responseStart){
                    metrics.ttfb=Math.round(timing.responseStart-timing.startTime);
                    metrics.receive=Math.round(timing.responseEnd-timing.responseStart);
                    metrics.dispatch=Math.max(0,metrics.load-Math.round(timing.duration));
                }
            }catch(ignore){}
            S.report('raster',metrics);
            ok(img);
        }
        function reject(){if(!finished){finished=true;S.report('decodeError',{trace:trace});err('decode','图像解码失败');}}
        try{
            if(typeof img.decode==='function'){row.decode=true;img.decode().then(complete,reject);}
            else{row.decode=false;if(img.naturalWidth&&img.naturalHeight)complete();else reject();}
        }catch(e){reject();}
    };
    img.onerror=function(){if(!finished){finished=true;S.report('loadError',{trace:trace});err('load','图像加载失败');}};
    img.cancel=function(){finished=true;S.release(img);};
    img.src=S.leaf(v,p,edge,trace,from,to,left,right);return img;
}
function trace(){}
function prepare(request){
    var id='v'+now()+'-'+(++S.seq);
    var op={seq:S.seq,start:now(),trace:id,req:request,images:[],rows:[],diagnostic:false,
        stats:{op:id,target:request.page,vol:request.vol,step:request.step||0,why:request.why||'open',input:R.trigger||{}}};
    if(request.command)op.stats.command=request.command.id;
    R.trigger=null;return op;
}
// These counters live only while a comic is open. Never keep image history.
// Borrow references synchronously across teardown to verify detached requests too.
var counters=null;
function readingImages(){
    var all=[],line=R.strip;
    function add(img){
        if(img&&img.getAttribute('src')&&all.indexOf(img)<0)all.push(img);
    }
    function addTile(t){add(t.img);}
    Array.prototype.forEach.call(surface.querySelectorAll('img'),add);
    Array.prototype.forEach.call($('fine').querySelectorAll('img'),add);
    if(vision.pendingImages)vision.pendingImages(add);
    if(line){line.tiles.forEach(addTile);line.reserve.forEach(addTile);line.jobs.forEach(addTile);line.fills.forEach(addTile);}
    [R.batch,line&&line.loading].forEach(function(job){if(job&&job.images)job.images.forEach(add);});
    return all;
}
function lensPixels(){return $('lens').width*$('lens').height;}
function imageBytes(list){
    return list.reduce(function(n,img){return n+img.naturalWidth*img.naturalHeight*4;},lensPixels()*4);
}
function startCounters(){
    var list=readingImages();
    counters={startCount:list.length+(lensPixels()?1:0),startBytes:imageBytes(list)};
}
function addCounters(out,line){
    if(!line)return;
    line.account(now());
    var stats=line.stats;
    ['t16','t32','hits','misses','waits','pressures','samples','load','decode',
        'longWaits','waitMs','zoomKept','frameCount','frameLate','blanks','filled','fillMs',
        'guardPolls','frameStalls','readyStalls','panStalls','shortFrames','readyShort'].forEach(function(key){
        out[key]=(out[key]||0)+stats[key];
    });
    out.peak=Math.max(out.peak||0,stats.peak);
    out.longest=Math.max(out.longest||0,stats.longest);
    out.framePeak=Math.max(out.framePeak||0,stats.framePeak);
    ['pollPeak','panPeak','readyPeak','shortPeak','inputMs','moveMs','transformMs','bandMs','swapMs','loadPeak','decodePeak'].forEach(function(key){
        out[key]=Math.max(out[key]||0,stats[key]);
    });
    out.fillPeak=Math.max(out.fillPeak||0,stats.fillPeak);
    out.maxJobs=Math.max(out.maxJobs||0,stats.maxJobs);
    if(line.continuous){
        out.quality=line.plan.prefs.quality||0;
        out.speed=S.prefs&&S.prefs.scrollSpeed!==undefined?S.prefs.scrollSpeed:1;
    }
    out.denied=(out.denied||0)+line.denied;
    out.brakes=(out.brakes||0)+line.brakes;
}
S.auditSample=function(){
    if(!counters||!R.current)return;
    var line=R.strip,out=S.extend({seq:R.current.seq},counters);
    if(line){
        out.bytes=line.snapshot().bytes;out.tier=line.budget/262144;
        addCounters(out,line);
    }
    return out;
};
function auditExit(){
    var v=S.logging&&S.auditSample();
    if(!v)return function(){counters=null;};
    var images=readingImages(),line=R.strip;
    v.before=images.length+(lensPixels()?1:0);
    v.beforeBytes=imageBytes(images);
    return function(){
        // Count any image still carrying a source, including a removed DOM node.
        var remaining=readingImages();
        images.forEach(function(img){
            if(img.getAttribute('src')&&remaining.indexOf(img)<0)remaining.push(img);
        });
        v.left=remaining.length+(lensPixels()?1:0);
        v.released=Math.max(0,v.before-v.left);
        v.checked=!(line&&(line.jobs.length||line.reserve.length||line.loading||line.measuring||line.fills.length||line.sizing))&&
            !R.batch&&!(vision.pending&&vision.pending())?1:0;
        counters=null;
        return v;
    };
}
function dispose(node){
    if(!node)return;
    var list=node.querySelectorAll('img');for(var i=0;i<list.length;i++)S.release(list[i]);
    if(node.parentNode)node.parentNode.removeChild(node);
}
function cancel(why){
    var old=R.batch;if(!old)return;
    R.batch=null;S.busy=false;stopHint(old);
    if(old.abort)old.abort();clearTimeout(old.timer);clearTimeout(old.transition);
    old.images.forEach(function(img){if(img.cancel)img.cancel();});trace(old,why||'cancel');
    if(why!=='superseded'){
        stopFlight(false);stepCount=0;
        if(!R.current){S.reading=false;if(old.req.why==='reentry'){S.home();}else{$('shell').hidden=false;S.covers();}}
    }
    if(old.req.settings)old.req.settings(false);
    if(old.req.command&&S.ack)S.ack(old.req.command,'failed','目标变化');
}
function fail(op,why,reason){
    if(R.batch!==op)return;
    var cmd=op.req.command;op.req.command=null;
    cancel(why);stopFlight(false);stepCount=0;
    if(op.req.trial)return;
    if(S.interrupt)S.interrupt('failure');
    if(!R.current){$('shell').hidden=false;S.reading=false;S.covers();}
    if(cmd&&S.ack)S.ack(cmd,'failed','加载失败');
    if(op.req.settings)return;
    failed=op.req;R.issue=reason;leaveFailed.hidden=false;
    S.toast(reason,0,'重试',retry);
}
S.jumpOffline=function(){
    if(!R.batch)return;
    var op=R.batch;failed=op.req;R.issue='连接中断，跳页未完成';
    cancel('disconnect');leaveFailed.hidden=false;
    S.toast(R.issue,0,'重试',retry);
};
function retry(){
    if(R.strip&&R.strip.problem){
        R.strip.problem.retry();return true;
    }
    if(!failed)return false;
    var req=failed;failed=null;open(req);return true;
}
function fly(back){
    if(S.prefs.motion===1)return;
    var shell=$('shell'),layer=$('flight'),source=shell.querySelector('#portrait .cover')||shell.querySelector('.book.focus .cover');
    if(!source||!source.parentNode)return;
    stopFlight(false);
    var bound=source.firstChild.getBoundingClientRect();
    if(!bound.width||!bound.height)return;
    var ratio=Math.min(innerHeight*.92/bound.height,innerWidth*.86/bound.width);
    var src={left:bound.left,top:bound.top,width:bound.width,height:bound.height};
    var dst={left:(innerWidth-bound.width*ratio)/2,top:(innerHeight-bound.height*ratio)/2,width:bound.width*ratio,height:bound.height*ratio};
    var op=++transitionToken;
    flightCover={node:source,parent:source.parentNode};
    layer.hidden=false;layer.style.background=back?'#000':'transparent';
    layer.appendChild(source);
    function set(rect){for(var k in rect)source.style[k]=rect[k]+'px';}
    source.style.transition='none';set(back?dst:src);
    layer.offsetHeight;source.style.transition='';
    frame(function(){
        if(op!==transitionToken)return;
        layer.style.background=back?'transparent':'#000';
        set(back?src:dst);
    });
    flightStart=now();
    if(back)flightTimer=setTimeout(function(){stopFlight(true);},345);
}
function stopFlight(repaint){
    transitionToken++;clearTimeout(flightTimer);
    if(flightCover){
        var c=flightCover.node;c.removeAttribute('style');
        flightCover.parent.insertBefore(c,flightCover.parent.firstChild);flightCover=null;
    }
    $('flight').hidden=true;flightStart=0;if(repaint)S.covers();
}
// Only one direct, still relevant page turn may wait through a link loss.
// Never resume an old remote command, a repeated key, a push or a refresh.
function rememberTurn(req){
    if(!req||req.recovered||req.repeat||req.command||req.refresh||!R.current||S.blocked||
       !/^(turn|volume|quick)$/.test(req.why)||R.waiting)return;
    R.waiting={req:req,point:R.current,until:now()+24000};
}
function resumeTurn(){
    var waiting=R.waiting;R.waiting=null;
    if(!waiting||waiting.point!==R.current||S.modal||R.conflict||S.panel||S.busy||document.hidden||
       waiting.until<now()||!S.volumes[waiting.req.vol])return;
    if(waiting.req.ribbon){
        if(R.strip&&waiting.req.top===R.strip.top&&waiting.req.zoom===R.strip.zoom)
            turn(waiting.req.ribbon,false);
        return;
    }
    waiting.req.base=undefined;waiting.req.recovered=true;open(waiting.req);
}
// An <img> error does not distinguish a bad file from a dead TCP connection.
// Probe once for a direct page turn only. Never resubmit an image on a live
// unchanged server, nor convert a decode error into a network retry.
function imageFailure(op,kind,message){
    if(R.batch!==op||op.probing)return;
    var req=op.req;
    if(kind!=='load'||!R.current||req.command||req.repeat||req.recovered||req.refresh||
       !/^(turn|volume|quick)$/.test(req.why)){fail(op,kind,message);return;}
    op.probing=true;
    op.abort=S.req('/api/ping',null,function(reply){
        if(R.batch!==op||!S.alive)return;
        if(reply.status===0){S.lostLink('image-link');return;}
        var info;try{info=JSON.parse(reply.value);}catch(ignore){}
        if(reply.status===200&&info&&info.session&&info.session!==S.sid){S.invalid();return;}
        fail(op,kind,message);
    },3000);
}
function open(request){
    S.stopGlide();
    if(!request||!S.alive||R.temporary&&!request.refresh)return;
    if(view&&!request.trial)abandonView();
    if(R.strip)R.strip.problem=null;
    if(S.rebinding){rememberTurn(request);return;}
    if(!S.online&&R.current&&!request.command&&/^(turn|volume|quick)$/.test(request.why)){
        rememberTurn(request);
        S.linkHint(false);S.resumeLink();return;
    }
    if(S.blocked){S.toast('请核对原卷，当前画面已保留',0,'返回书架',function(){exit(true);});return;}
    var target=S.volumes[request.vol];
    if(!target||!target.vol.available){
        S.toast('原卷不可用，请在手机重新授权或定位');
        if(request.command)S.ack(request.command,'failed','加载失败');
        return;
    }
    R.waiting=null;if(!request.settings)closePanel();
    if(S.endGestures)S.endGestures();else vision.hold(false);
    vision.stop();
    if(R.strip){R.strip.saveNow();R.strip.pause();}
    cancel('superseded');failed=null;R.issue=null;leaveFailed.hidden=true;$('toast').hidden=true;
    if(!R.current&&!flightCover){fly(false);}
    var op=R.batch=prepare(request);
    S.busy=true;startHint(op);
    if(request.why==='jump'&&R.current&&request.vol===R.current.vol&&!request.command)op.origin=locationOf(R.current);
    if(!R.current&&S.preferences)S.preferences.enterReading(request.why==='reentry');
    if(!R.current)S.covers();
    var area=S.measure(request.values||S.effective(target.book.id));
    var payload={seq:op.seq,trace:op.trace,vol:request.vol,stamp:target.vol.stamp,page:request.page||0,image:request.image||'',
        y:request.y||0,base:request.base===undefined?target.book.rev:request.base,step:request.step||0,wide:area.w>area.h};
    op.timer=setTimeout(function(){fail(op,'timeout','页面准备超时');},24000);
    if(request.trial){
        var draft=request.trial;
        if(request.restore){
            draft.original.prefs=draft.originalPrefs;
            receive(draft.original);return;
        }
        payload.viewDraft=request.values;payload.origin=draft.original.seq;payload.version=draft.version;
    }
    op.abort=call('plan',payload,receive,planFailed,21000);
    function receive(plan){
        if(op!==R.batch)return;
        op.plan=plan;op.stats.planMs=now()-op.start;
        var saved=request.anchor;
        if(saved&&request.why==='reentry'&&plan.prefs&&saved.rotation===plan.prefs.rotation&&
            saved.strip===!!plan.strip&&saved.continuous===!!plan.continuous)op.anchor=saved;
        if(plan.boundary){
            clearTimeout(op.timer);stopHint(op);S.busy=false;R.batch=null;
            boundary(plan.boundary,request.repeat,request.command);return;
        }
        if(stepCount){
            var step=stepCount>0?1:-1;stepCount-=step;
            if(!request.command){open({vol:plan.vol,page:plan.page,step:step,why:'quick'});return;}
        }
        if(plan.strip){
            var strip=op.strip=new Ribbon(plan);
            if(R.strip&&R.current.book===plan.book&&
                    (strip.continuous&&R.strip.continuous||(request.refresh||request.why==='jump'||request.why==='return')&&R.current.vol===plan.vol&&strip.continuous===R.strip.continuous)){
                if(!strip.continuous||!request.refresh||plan.prefs.stripZoom===R.current.prefs.stripZoom){
                    strip.targetZoom=strip.zoom=R.strip.zoom;
                    if(strip.continuous)plan.prefs.stripZoom=Math.round(strip.zoom*100);
                }
                strip.reflow(strip.zoom);
                strip.targetX=-strip.panLimit(strip.zoom);
                strip.target=Math.min(strip.max(),strip.points[plan.page-1]+strip.heights[plan.page-1]*plan.y);
                if(request.refresh&&R.current.vol===plan.vol&&R.strip.continuous===strip.continuous){
                    var anchor=R.strip.page(R.strip.top)-1;
                    strip.target=S.clamp(strip.points[anchor]+(R.strip.top-R.strip.points[anchor])*strip.heights[anchor]/R.strip.heights[anchor],0,strip.max());
                    strip.targetX=S.clamp(R.strip.panX,-Math.abs(strip.targetX),Math.abs(strip.targetX));
                }
            }
            if(op.anchor){
                var savedView=op.anchor,idx=savedView.top-1;
                if(!strip.continuous||Math.round(savedView.zoom*100)===plan.prefs.stripZoom)
                    strip.targetZoom=strip.zoom=clamp(savedView.zoom,strip.continuous?.5:1,4);
                strip.reflow(strip.zoom);
                strip.targetX=strip.panLimit(strip.zoom)*savedView.x;
                strip.top=strip.target=clamp(strip.points[idx]+strip.heights[idx]*clamp(savedView.y,0,1),0,strip.max());
            }
            if(request.trial){
                var snapshot=request.trial,loc=snapshot.line;
                strip.targetZoom=strip.zoom=Math.max(strip.continuous ? .5 : 1,snapshot.zoom);
                if(loc&&loc.auto&&strip.auto)strip.auto=S.extend({},loc.auto);
                strip.reflow(strip.zoom);
                var bound=strip.panLimit(strip.zoom);
                strip.targetX=clamp(loc?loc.x:-bound,-bound,bound);
                strip.top=strip.target=clamp(loc?strip.points[loc.index]+loc.portion*strip.heights[loc.index]:
                    strip.points[plan.page-1],0,strip.max());
            }
            strip.build(op,function(node){finish(op,node);},function(k,msg){imageFailure(op,k,msg);});
        }else{
            var node=el('div',null,'sheet'),ready=0,imgs=[];
            plan.pages.forEach(function(p,i){
                var row={page:p.page,start:op.start};op.rows.push(row);
                var edge=targetPixels(p,plan);
                var img=imagePage(plan.vol,p.page,edge,op.trace,undefined,undefined,function(decoded){
                    if(R.batch!==op){S.release(decoded);return;}
                    decoded._spec=p;imgs[i]=decoded;
                    if(++ready!==plan.pages.length)return;
                    if(plan.prefs.order===0)imgs.reverse();
                    imgs.forEach(function(image){
                        var pane=el('div',node,'pane');
                        pane._crop=crop(image,plan.prefs);pane.appendChild(image);
                    });
                    finish(op,node);
                },function(k,msg){imageFailure(op,k,msg);},row);
                op.images.push(img);
            });
        }
    }
    function planFailed(reason,code,expired){
        if(expired||R.batch!==op)return;
        if(code===0&&!op.req.recovered&&!op.req.command&&!op.req.repeat&&R.current&&/^(turn|volume|quick)$/.test(op.req.why)){
            rememberTurn(op.req);S.lostLink(reason==='连接超时'?'plan-timeout':'plan-link');return;
        }
        fail(op,'plan',reason);
    }
}
function fitMode(p){return p.layout===3?3:p.fit;}
function targetPixels(page,plan){
    var area=S.measure(plan.prefs),h=area.h,w=area.w/plan.pages.length,aspect=page.w/page.h;
    if(fitMode(plan.prefs)===2)w=h*aspect;
    else if(fitMode(plan.prefs)===3)h=w/aspect;
    else{h=Math.min(h,w/aspect);w=h*aspect;}
    return Math.min(Math.max(w,h),Math.max(area.w,area.h)*1.55);
}
function crop(img,p){
    if(p.crop===0)return [0,0,0,0];
    if(p.crop===2)return [p.left,p.top,p.right,p.bottom].map(function(n){return n/100;});
    var canvas=document.createElement('canvas'),side=192;
    canvas.width=canvas.height=side;
    try{
        var ctx=canvas.getContext('2d');ctx.drawImage(img,0,0,side,side);
        var pixels=ctx.getImageData(0,0,side,side).data;
        function blank(i,vertical){
            var dark=0;
            for(var k=0;k<side;k++){
                var off=(vertical?k*side+i:i*side+k)*4;
                if(Math.min(pixels[off],pixels[off+1],pixels[off+2])<236&&++dark>1)return false;
            }
            return true;
        }
        return [0,1,2,3].map(function(n){
            var i=0;while(i<side*.2&&blank(n<2?i:side-1-i,n%2===0))i++;
            return Math.max(0,i-1)/side;
        });
    }catch(ignore){return [0,0,0,0];}
    finally{canvas.width=canvas.height=0;}
}
function transform(anchor,relative){
    if(!R.current||R.strip)return;
    var sheet=surface.firstChild;if(!sheet)return;
    var fit=fitMode(prefs()),ratio=0,gap=prefs().gap*2*(sheet.children.length-1);
    var panes=Array.prototype.slice.call(sheet.children);
    panes.forEach(function(pane){
        var a=pane._crop,img=pane.firstChild;
        pane._ratio=img._spec.w*(1-a[0]-a[2])/(img._spec.h*(1-a[1]-a[3]));
        ratio+=pane._ratio;
    });
    var h=(fit===2?S.h:fit===3?(S.w-gap)/ratio:Math.min(S.h,(S.w-gap)/ratio))*R.zoom;
    var w=h*ratio+gap,mx=Math.max(0,(w-S.w)/2),my=Math.max(0,(h-S.h)/2);
    if(anchor){R.x=-mx;R.y=my;}
    else if(relative){R.x=relative.x*mx;R.y=relative.y*my;}
    R.x=clamp(R.x,-mx,mx);R.y=clamp(R.y,-my,my);R.mx=mx;R.my=my;
    var x=(S.w-w)/2+R.x,y=(S.h-h)/2+R.y;
    R.box=box(x,y,w,h);
    panes.forEach(function(pane){
        var a=pane._crop,width=h*pane._ratio,img=pane.firstChild,iw=width/(1-a[0]-a[2]),ih=h/(1-a[1]-a[3]);
        pane.style.left=Math.round(x)+'px';pane.style.top=Math.round(y)+'px';
        pane.style.width=(Math.round(x+width)-Math.round(x))+'px';pane.style.height=Math.round(h)+'px';
        img.style.width=Math.ceil(iw)+'px';img.style.height=Math.ceil(ih)+'px';
        img.style.left=-Math.round(iw*a[0])+'px';img.style.top=-Math.round(ih*a[1])+'px';
        var src=box(a[0],a[1],1-a[0]-a[2],1-a[1]-a[3]);
        img._piece={img:img,page:img._spec.page,nativeWidth:img._spec.nativeWidth,src:src,original:src,
            dest:box(Math.round(x),Math.round(y),Math.round(x+width)-Math.round(x),Math.round(h))};
        x+=width+gap;
    });
}
function relativePosition(){
    return {x:R.mx>.1?R.x/R.mx:-1,y:R.my>.1?R.y/R.my:1};
}
function finish(op,node){
    if(R.batch!==op)return;
    var wait=Math.max(0,(flightStart?flightStart+330:0)-now());
    op.transition=setTimeout(function(){
        frame(function(){
            if(R.batch!==op||!S.alive)return;
            if(document.hidden||op.req.command&&S.expired(op.req.command)){
                fail(op,'hidden','页面暂不可用');return;
            }
            var old=surface.firstChild,prior=R.current;
            vision.reset();if(S.endGestures)S.endGestures();
            if(R.strip){
                if(counters)addCounters(counters,R.strip);
                R.strip.destroy();
            }
            R.strip=op.strip||null;R.current=op.plan;R.batch=null;clearTimeout(op.timer);stopHint(op);
            if(prior&&prior.book===op.plan.book)R.current.base=prior.base;
            else R.ignored=0;
            if(!matches(R.returnPoint,R.current))R.returnPoint=null;
            R.unsent=!op.req.refresh||!!R.unsent;
            R.current.screen=op.req.refresh&&prior&&prior.vol===op.plan.vol&&prior.page===op.plan.page?prior.screen:op.plan.seq;
            var keep=prior&&prior.book===op.plan.book&&!prior.strip&&!op.plan.strip;
            var refreshed=keep&&op.req.refresh&&prior.vol===op.plan.vol&&prior.page===op.plan.page;
            if(!keep){R.zoom=1;R.x=R.y=0;}
            var rel=refreshed&&prior.prefs.rotation!==op.plan.prefs.rotation?relativePosition():null;
            S.arrange(op.plan.prefs);
            if(old)surface.replaceChild(node,old);else surface.appendChild(node);
            if(R.strip){
                R.strip.update();R.strip.previousTop=R.strip.top;
                if(R.strip.area.w!==S.w||R.strip.area.h!==S.h){
                    var line=R.strip;frame(function(){if(line===R.strip&&line.live)line.resize(S.area);});
                }
            }
            else if(op.anchor){
                R.zoom=op.anchor.zoom;transform(false,op.anchor);
            }else if(op.req.trial){
                var saved=op.req.trial;
                R.zoom=Math.max(1,saved.zoom);R.x=saved.x;R.y=saved.y;
                transform(!!saved.line,op.req.restore?null:saved.rel);
            }else transform(!refreshed||fitMode(prior.prefs)!==fitMode(op.plan.prefs),rel);
            S.paintPaper();
            if(!prior||prior.vol!==R.current.vol)S.lastInput=now();
            S.reading=true;S.busy=false;paper.hidden=false;
            stopFlight(false);$('shell').hidden=true;S.dropCovers();
            dispose(old);if(!prior||!counters)startCounters();number();S.configInput();
            if(op.req.settings)op.req.settings(true);
            if(op.req.trial)return;
            if(S.preferences)S.preferences.display();
            if(!R.strip)vision.schedule();
            if(prior&&prior.vol!==op.plan.vol)S.toast(item().vol.caption,1500);
            op.stats.replaceMs=now()-op.start;op.stats.page=op.plan.page;
            // RAF is an acknowledgement from the reader, never proof of hardware display.
            frame(function(){
                if(!S.alive||S.rebinding||op.plan!==R.current)return;
                op.stats.paintOpportunityMs=now()-op.start;
                commit(op,op.req.refresh,op.req.accept);
                if(R.strip)R.strip.queueWarm(0);
            });
        });
    },wait);
}
function number(){
    var badge=$('folio');clearTimeout(numberTimer);
    if(!R.current)return;
    var p=R.current,mode=p.prefs.folio;
    badge.hidden=mode===2||!!S.panel;badge.style.opacity='.78';
    badge.textContent=(p.pages.length>1?p.pages[0].page+'–'+p.pages[1].page:p.page)+' / '+p.total;
    if(mode===1)numberTimer=setTimeout(function(){badge.style.opacity='0';},1650);
}
// Only committed views are eligible. This is the visible anchor, never the
// requested movement target. The phone validates document, sequence and page.
var anchorSerial=0;
S.readingAnchor=function(){
    var p=R.current,l=R.strip;
    if(!p||l&&l.awaitingPage||R.batch||R.temporary||view||R.conflict||R.issue||S.blocked)return null;
    var xy=relativePosition(),top=p.page;
    if(l){
        top=l.page(l.top);
        xy.y=clamp((l.top-l.points[top-1])/l.heights[top-1],0,1);
        xy.x=l.panLimit(l.zoom)?l.panX/l.panLimit(l.zoom):0;
    }
    return {serial:++anchorSerial,seq:p.seq,page:p.page,top:top,zoom:R.zoom,
        rotation:p.prefs.rotation||0,x:xy.x,y:xy.y};
};
function commit(op,refresh,accept){
    if(!R.current)return;
    if(!refresh)R.unsent=true;
    if(S.rebinding||S.blocked)return;
    var p=R.current;
    var data={seq:p.seq,order:++R.order,page:p.page,y:p.y||0,end:p.end,refresh:!!refresh,trace:op&&op.trace||'position'};
    data.anchor=S.readingAnchor();
    if(R.strip)data.viewport=R.strip.viewport();
    if(accept!==undefined)data.accept=accept;
    if(op&&/^(sync|reentry)$/.test(op.req.why))data.follow=true;
    var task={op:op,data:data,point:p};
    R.retrySave=null;
    if(op&&(op.req.why==='jump'||op.req.why==='return'))R.manualReceipt=task;
    if(R.saving){R.queue=task;return;}
    transmit(task);
}
function transmit(task){
    R.saving=true;
    var start=now(),op=task.op;
    if(op)op.stats.commitStartMs=start-op.start;
    function done(){
        R.saving=false;
        if(R.queue){var next=R.queue;R.queue=null;transmit(next);}
        else if(R.afterSave){var action=R.afterSave;R.afterSave=null;action();}
    }
    // Keep diagnostics out of progress retry/queue payloads.
    var message=task.data,ack=null,attempt=0;
    if(!message.refresh&&S.newReceipt){
        if(!R.receipt||R.receipt.vol!==task.point.vol)R.receipt=S.newReceipt(task.point.vol);
        ack=R.receipt;attempt=ack.start();
    }
    if(op&&S.logging&&R.current===task.point){
        message=S.extend({},task.data);message.audit=S.auditSample();
    }
    call('display',message,function(out){
        if(ack)ack.end(attempt,out,!!R.queue);
        if(op){op.stats.commitMs=now()-start;trace(op,out.conflict?'conflict':out.refresh?'refresh':'saved');}
        var entry=S.volumes[out.frame.vol];
        if(R.current===task.point&&out.frame.seq===R.current.seq)R.current.screen=out.frame.screen;
        if(out.saved&&entry&&out.rev>=(entry.book.rev||0)){

            if(R.current&&R.current.book===out.frame.book)R.current.base=out.rev;
            if(!R.queue&&R.current===task.point)R.unsent=false;
            entry.book.rev=out.rev;entry.book.last=out.position;entry.vol.pos=out.position;
            entry.edition.resume=entry.vol.id;entry.edition.missing=false;entry.book.picked=entry.edition.id;
            jumpReceipt(op,task.point);
        }
        if(R.manualReceipt===task)R.manualReceipt=null;
        if(op&&op.req.command)S.ack(op.req.command,out.conflict?'failed':'shown',out.conflict?'进度冲突':'');
        if(out.conflict){
            // Queued writes are based on the same stale revision. Keep the
            // currently displayed frame for the user's explicit decision.
            if(R.queue&&R.queue.point.book===out.frame.book){
                if(R.queue.op&&R.queue.op.req.command)S.ack(R.queue.op.req.command,'failed','进度冲突');
                R.queue=null;
            }
            conflict(out);
        }
        done();
    },function(reason,code,expired){
        if(ack)ack.end(attempt,null,false);
        if(op){trace(op,'commit-failed',reason);if(op.req.command)S.ack(op.req.command,'failed','连接中断');}
        if(!R.queue&&task.point===R.current){
            if(code===0||code>=500||expired)R.retrySave=task;
            else S.toast(reason,0,'重新连接',S.reconnect);
        }
        done();
    });
}
function retryPosition(){
    if(!R.retrySave||R.saving||R.conflict||!R.current)return;
    var task=R.retrySave;R.retrySave=null;
    if(task.point===R.current)transmit(task);
}
function conflict(out){
    if(view){restoreView('另一端的进度已变化',true);return;}
    if(!out||!R.current||S.busy)return;
    var last=out.last||{},target=S.volumes[last.vol];
    if(last.book&&last.book!==R.current.book)return;
    if(!out.conflict&&(out.rev<=R.current.base||out.rev===R.ignored))return;
    if(R.conflict&&S.modal){
        if(out.rev<=R.conflict.rev)return;
        out.conflict=out.conflict||R.conflict.conflict;
        S.closePopup();R.conflict=null;
    }
    if(S.modal)return;
    R.conflict=out;R.retrySave=null;R.returnPoint=R.manualReceipt=null;
    if(S.panel)closePanel();
    var location=target?(last.device==='phone'?'手机':'另一阅读页')+'已读至 '+target.edition.name+' · '+target.vol.caption+' · 第 '+last.page+' 页':'其他设备已更新此书的阅读记录';
    function ignore(){R.ignored=out.rev;R.conflict=null;R.unsent=false;}
    var choices=[];
    if(target)choices.push(['跳到新进度',function(){
        R.conflict=null;open({vol:last.vol,page:last.page,y:last.y,image:last.image,accept:out.rev,why:'sync'});
    }]);
    choices.push(['忽略',ignore]);
    if(out.conflict)choices.push(['用当前页覆盖',function(){R.conflict=null;commit(null,false,out.rev);}]);
    S.popup(out.conflict?'两端都更改了进度':'发现新的阅读进度',location,choices,ignore);
}
function detach(){
    // Callbacks from the previous session are ignored by Shelf.call.
    clearTimeout(zoomTimer);zoomBusy=false;zoomPending=zoomExit=null;
    if(view&&R.current!==view.original)R.recoverView=view;
    abandonView();
    if(R.strip){if(R.strip.dirty)R.unsent=true;R.strip.pause();}
    if(R.batch){
        rememberTurn(R.batch.req);
        cancel('rebind');
    }
    if(S.panel)closePanel();
    if(S.modal)S.closePopup();
    R.conflict=null;R.saving=false;R.queue=R.retrySave=R.afterSave=null;
    S.working=false;
    if(!R.current)return null;
    var p=R.current;
    return {vol:p.vol,stamp:p.stamp,book:p.book,edition:p.edition,page:p.page,total:p.total,
        strip:p.strip,y:p.y,end:p.end,image:p.image||'',base:p.base,previous:S.id,order:R.order,
        first:p.pages[0].page,pair:p.pages.length,seq:++S.seq};
}
function attached(result){
    var p=R.current;
    if(!p){S.backShell();return;}
    p.seq=result.frame.seq;p.screen=result.frame.screen;
    if(R.recoverView){
        var saved=R.recoverView;R.recoverView=null;
        begin('view','bottom viewSheet');
        view=saved;view.lock=false;shade.classList.add('tryView');
        shade.onclick=function(){restoreView();};
        saved.lock=true;saved.quiet=true;saved.notice='已恢复试排前的视图';trial(saved,true);
        return;
    }
    if(result.conflict){R.waiting=null;conflict(result);return;}
    p.base=result.rev;
    var manual=R.manualReceipt;
    R.manualReceipt=null;
    if(result.received){
        R.unsent=false;
        if(manual&&manual.point===p&&manual.data.page===p.page&&manual.data.order===R.order)jumpReceipt(manual.op,p);
    }
    if(R.unsent)commit(manual&&manual.point===p&&manual.data.order===R.order?manual.op:null,false);
    resumeTurn();
}

function flush(work){if(R.saving||R.queue)R.afterSave=work;else work();}
// Only remember a continuous zoom after the corresponding bands are visible.
// Coalesce pinch samples, then drain the final choice before leaving the book.
var zoomPending=null,zoomBusy=false,zoomTimer=0,zoomExit=null;
S.zoomSaving=function(){return !!(zoomPending||zoomBusy);};
function persistZoom(){
    clearTimeout(zoomTimer);
    if(zoomBusy||S.rebinding)return;
    if(!zoomPending){
        if(zoomExit){var done=zoomExit;zoomExit=null;done();}
        return;
    }
    var job=zoomPending,version=S.view.preferenceVersion,attempt=0,epoch=S.epoch;
    zoomPending=null;zoomBusy=true;
    function send(){
        if(!S.alive||S.epoch!==epoch)return;
        if(version!==S.view.preferenceVersion){failed('',409);return;}
        S.applySetting(job.book,'stripZoom',job.percent,function(){
            zoomBusy=false;persistZoom();
        },failed);
    }
    function failed(reason,status,expired){
        if(expired)return; // The session change calls detach().
        var temporary=!status||status===429||status>=500;
        if(temporary&&attempt<2){
            // Keep the original preference revision, even if the reply was lost.
            setTimeout(send,attempt++===0?250:900);return;
        }
        zoomBusy=false;
        if(temporary&&zoomPending){persistZoom();return;}
        zoomPending=null;
        if(temporary&&zoomExit){
            var leave=zoomExit;zoomExit=null;
            S.popup('连读缩放未保存','手机尚未确认 '+job.percent+'% 的缩放。',[
                ['重试保存',function(){zoomBusy=true;zoomExit=leave;attempt=0;send();}],
                ['仍然退出',leave]
            ]);
            return;
        }
        if(S.online)S.sync(function(){},function(){});
        persistZoom();
        S.toast(temporary?'连读缩放未保存，请检查连接':'连读缩放未保存，请核对手机设置');
    }
    send();
}
function rememberZoom(line){
    if(!line.continuous||line!==R.strip||R.temporary||view)return;
    var book=line.plan.book,n=Math.round(line.zoom*100);
    if(!zoomPending&&!zoomBusy&&n===line.plan.prefs.stripZoom)return;
    line.plan.prefs.stripZoom=n;
    zoomPending={book:book,percent:n};
    clearTimeout(zoomTimer);zoomTimer=setTimeout(persistZoom,175);
}
function exit(toHome,command){
    if(zoomPending||zoomBusy){
        zoomExit=function(){exit(toHome,command);};persistZoom();return;
    }
    S.stopGlide();abandonView();
    cancel('exit');stopFlight(false);closePanel();stepCount=0;failed=null;R.issue=null;leaveFailed.hidden=true;$('toast').hidden=true;
    if(!R.current){S.reading=false;if(S.preferences)S.preferences.leaveReading();$('shell').hidden=false;S.covers();return;}
    if(S.rebinding){R.waiting=null;S.toast('正在核对会话，请稍后退出');return;}
    if(R.strip)R.strip.saveNow();
    flush(function(){
        if(R.retrySave){
            S.popup('进度尚未送达','退出后未提交的位置可能无法恢复。',[['重试保存',retryPosition],['仍然退出',function(){R.retrySave=null;exit(toHome,command);}]]);
            return;
        }
        var reviewed=auditExit();
        vision.reset();
        if(R.strip)R.strip.destroy();R.strip=null;
        if(S.endGestures)S.endGestures();
        S.reading=false;R.current=R.receipt=null;R.ignored=null;R.returnPoint=R.manualReceipt=null;if(S.preferences)S.preferences.leaveReading();R.unsent=false;R.waiting=null;S.blocked=false;
        R.zoom=1;R.x=R.y=R.mx=R.my=0;R.box=null;S.arrange({inset:S.prefs.inset});
        $('shell').hidden=false;
        if(toHome){S.detail=null;S.zone='books';S.index=0;}
        S.backShell();S.covers();
        if(!toHome)fly(true);
        dispose(surface.firstChild);paper.hidden=true;
        call('home',{seq:++S.seq,audit:reviewed()},function(){
            if(command)S.ack(command,'done');
            S.forceView=true;
        },function(msg){S.toast(msg,0,'重新连接',S.reconnect);});
    });
}
function adjacent(dir){
    var here=item(),next=here&&here.edition.volumes[here.index+dir];
    if(!next)return null;
    if(!next.available||next.duplicate||here.vol.duplicate||(dir>0?next.gap:here.vol.gap))return false;
    return next;
}
function boundary(dir,held,cmd,manual){
    stepCount=0;
    if(held){if(S.control)S.control.stop();return;}
    var next=adjacent(dir);
    if(!next){
        S.toast(next===false?'缺卷、重号或来源异常，请打开目录选择':dir<0?'已是第一卷':'已读完');
        if(cmd)S.ack(cmd,'failed','已到边界');return;
    }
    open({vol:next.id,page:manual?0:dir>0?1:-1,command:cmd,why:'volume'});
}
function turn(dir,repeat,cmd){
    if(!R.current||R.temporary)return false;
    if(S.panel){closePanel();return true;}
    if(R.strip&&!R.strip.continuous){
        if(S.rebinding||!S.online){
            if(!repeat&&!cmd)rememberTurn({why:'turn',vol:R.current.vol,ribbon:dir,top:R.strip.top,zoom:R.strip.zoom});
            if(!S.rebinding)S.resumeLink();
            return true;
        }
        if(S.blocked)return true;
        if(!R.strip.shift(dir*.9,cmd))boundary(dir,repeat,cmd);
        return true;
    }
    var base=R.current;
    if(R.batch){
        if(repeat||cmd)return true;
        if(!R.batch.plan){stepCount=clamp(stepCount+dir,-8,8);return true;}
        base=R.batch.plan;
    }
    open({vol:base.vol,page:base.page,step:dir,why:'turn',repeat:repeat,command:cmd});
    return true;
}
function physical(dir,held){
    if(R.strip&&!R.strip.continuous){boundary(dir,held);return true;}
    return turn(prefs().direction===1?-dir:dir,held);
}
function zoom(z,x,y){
    if(!R.current||R.temporary||S.rebinding||S.blocked||S.busy)return;
    var level=clamp(z,R.strip&&R.strip.continuous ? .5 : 1,4);
    if(x===undefined){x=S.w/2;y=S.h/2;}
    if(R.strip){R.strip.scale(level,x,y);return;}
    R.x=(R.x+S.w/2-x)*level/R.zoom+x-S.w/2;
    R.y=(R.y+S.h/2-y)*level/R.zoom+y-S.h/2;
    R.zoom=level;transform();vision.changed(true);
    if($('zoomValue'))$('zoomValue').textContent=Math.round(R.zoom*100)+'%';
}
function zoomStep(dir){
    var current=R.strip?R.strip.targetZoom:R.zoom,levels=[1,1.25,1.5,2,2.5,3,4],i;
    if(R.strip&&R.strip.continuous)levels=[.5,.6,.7,.8,.9].concat(levels);
    if(dir>0){for(i=0;i<levels.length;i++)if(levels[i]>current+.01){zoom(levels[i]);return;}}
    else for(i=levels.length-1;i>=0;i--)if(levels[i]<current-.01){zoom(levels[i]);return;}
}
function pan(dx,dy,live,axisRate){
    if(!R.current||S.busy||S.rebinding||S.blocked)return;
    if(R.temporary){vision.move(R.temporary.x-dx/R.temporary.scale,R.temporary.y-dy/R.temporary.scale);return;}
    if(R.strip){R.strip.pan(dx,dy,live,axisRate);return;}
    var x=R.x,y=R.y;
    R.x=clamp(x+dx,-R.mx,R.mx);R.y=clamp(y+dy,-R.my,R.my);
    if(x!==R.x||y!==R.y){transform();vision.changed(true);}
}
function resetZoom(){
    if(!R.current||R.temporary)return;
    if(R.strip){R.strip.targetX=0;zoom(1,S.w/2,R.strip.continuous?S.h/2:0);return;}
    R.zoom=1;transform(true);vision.changed(true);
}
function redraw(sharp,command,settings){
    if(!R.current)return;
    if(sharp){vision.schedule();return;}
    open({vol:R.current.vol,page:R.current.page,y:R.current.y,image:R.current.image,refresh:true,command:command,why:'layout',settings:settings});
}
function dual(command){
    if(!R.current)return;
    if(R.strip||item().vol.joined){
        S.toast('当前格式单独显示');if(command)S.ack(command,'failed','不可执行');return;
    }
    S.applySetting(R.current.book,'layout',prefs().layout===1?2:1,function(){redraw(false,command);});
}
function mark(cmd){
    if(!R.current||R.temporary)return;
    if(R.strip)R.strip.saveNow();
    flush(function(){
        if(R.retrySave){S.toast('请先恢复连接');if(cmd)S.ack(cmd,'failed','连接中断');return;}
        call('mark',{},function(out){
            S.toast(out.added?'书签已添加':'书签已取消');
            if(cmd)S.ack(cmd,'done');
            S.sync(function(){if(S.panel==='marks')marks();});
        },function(error){S.toast(error);if(cmd)S.ack(cmd,'failed','不可执行');});
    });
}
function resize(){
    S.stopGlide();
    cancelScrub();
    if(!R.current)return;
    if(view){restoreView('视口变化，已取消试看',true);return;}
    vision.reset();if(S.endGestures)S.endGestures();
    var wide=S.w>S.h,rel=relativePosition();S.arrange(prefs());
    if(R.strip){
        var area=R.strip.area;
        if(area.w===S.area.w&&area.h===S.area.h&&area.angle===S.area.angle)return;
        R.strip.saveNow();R.strip.pause();R.strip.resize(S.area);
    }
    else{
        transform(false,rel);vision.schedule();
        if(wide!==(S.w>S.h)&&prefs().layout===0&&!R.batch&&!S.panel)redraw(false);
    }
}

/* Geometry is in image widths. Only intersecting slices are attached. */
function Ribbon(plan){
    this.plan=plan;this.area=S.measure(plan.prefs);this.zoom=1;this.panX=0;this.points=[0];this.tiles=[];
    this.continuous=!!plan.continuous;
    if(this.continuous)this.zoom=clamp((plan.prefs.stripZoom||100)/100,.5,4);
    this.gapPx=0;this.originShift=0;
    this.fills=[];this.blankCount=0;
    this.reserve=[];this.direction=1;this.coolUntil=0;
    this.rate=0;this.demandAt=0;this.latency=100;
    this.stats={hits:0,misses:0,waits:0,longest:0,peak:0,samples:0,load:0,decode:0};
    this.zoomUntil=this.frontUntil=0;this.worstRecent=0;
    this.stats.longWaits=this.stats.waitMs=0;
    this.stats.blanks=this.stats.filled=this.stats.fillMs=this.stats.fillPeak=0;
    this.stats.maxJobs=this.stats.zoomKept=this.stats.frameCount=this.stats.frameLate=this.stats.framePeak=0;
    this.stats.shortFrames=this.stats.readyShort=this.stats.shortPeak=0;
    this.stats.guardPolls=this.stats.frameStalls=this.stats.readyStalls=this.stats.panStalls=0;
    this.stats.pollPeak=this.stats.panPeak=this.stats.readyPeak=this.stats.inputMs=this.stats.moveMs=0;
    this.stats.transformMs=this.stats.bandMs=this.stats.swapMs=this.stats.loadPeak=this.stats.decodePeak=0;
    this.jobs=[];this.budget=(this.continuous?32:16)*262144;
    this.tierAt=now();this.fastSince=this.lastWait=0;
    this.stats.t16=this.stats.t32=this.stats.pressures=0;
    this.denied=this.brakes=this.slowLoad=this.turnUntil=0;
    this.sizeRetry=this.recoverAt=this.serialUntil=0;
    this.margin=this.continuous&&plan.prefs.crop===2?crop(null,plan.prefs):[0,0,0,0];
    // Keep geometry only. Outer margins are estimated from the first visible
    // bands of each page. Never fetch its unseen top or bottom for auto crop.
    this.auto=this.continuous&&plan.prefs.crop===1?{}:null;
    this.heights=[];this.reflow(this.zoom);
    var p=plan.page-1;
    this.top=clamp(this.points[p]+this.heights[p]*plan.y,0,this.max());
    this.target=this.top;this.targetZoom=this.zoom;this.targetX=0;
    this.openedAt=now();this.previousTop=this.top;this.version=0;this.live=true;this.dirty=false;
}
Ribbon.prototype.reflow=function(z){
    var m=this.margin,k=(1-m[1]-m[3])/(1-m[0]-m[2]),n=this.plan.ratios.length;
    var gap=this.continuous?this.plan.prefs.seam*4/(this.area.w*z):0;
    for(var i=0;i<n;i++){
        var sides=this.auto&&this.auto[i+1];
        this.heights[i]=(this.plan.ratios[i]||1.5)*(sides?1/(1-sides[0]-sides[1]):k);
        this.points[i+1]=this.points[i]+this.heights[i]+(i+1<n?gap:0);
    }
};
Ribbon.prototype.resize=function(area){
    var p=this.page(this.top)-1,offset=(this.top-this.points[p])/this.heights[p];
    var limitBefore=this.panLimit(this.zoom),relative=limitBefore?this.panX/limitBefore:0;
    this.area=area;this.reflow(this.zoom);
    var limit=this.panLimit(this.zoom);this.targetX=clamp(relative*limit,-limit,limit);
    this.relayout=true;this.move(this.points[p]+offset*this.heights[p]);
};
Ribbon.prototype.max=function(z){
    return Math.max(0,this.points[this.points.length-1]-this.area.h/(this.area.w*(z||this.zoom)));
};
Ribbon.prototype.page=function(y){
    var lo=0,hi=this.points.length-1;
    while(lo+1<hi){var mid=(lo+hi)>>1;if(this.points[mid]<=y)lo=mid;else hi=mid;}
    return lo+1;
};
// Unmeasured PDF pages have no readable pixels until their real aspect
// ratio is known. Preserve the visible anchor when earlier sizes change.
Ribbon.prototype.measureMissing=function(op,ready,error){
    var l=this,p=l.plan,z=l.targetZoom,span=l.area.h/(l.area.w*z);
    if(!p.continuous||p.images)return false;
    var first=l.page(Math.min(l.top,l.target)),last=l.page(Math.max(l.top,l.target)+span-.0000001);
    // An explicit plan already starts at the requested page. For relative
    // motion resolve the crossed dimensions before selecting any raster.
    var n=first;
    while(n<=last&&p.ratios[n-1]>0)n++;
    if(n>last)return false;
    var generation=l.version;
    function measured(out){
        if(generation!==l.version||!l.live||R.batch!==op&&l.loading!==op)return;
        l.applySizes(out,z);l.build(op,ready,error);
    }
    function failed(msg){if(generation===l.version)error('size',msg);}
    var job=l.measuring;
    if(job&&Math.abs(job.page-n)<=4){
        job.take=measured;job.fail=failed;
        op.abort=function(){if(l.measuring===job){l.measuring=null;job.abort();}};
    }else{
        if(job){l.measuring=null;job.abort();}
        op.abort=call('dimensions',{vol:p.vol,seq:p.seq,stamp:p.stamp,page:n,total:p.total},measured,failed,12000);
    }
    return true;
};
// Keep the displayed viewport only until its replacement decodes.
// The reserve belongs to one live Ribbon. It never owns a visible node,
// a plan ticket, a progress acknowledgement or a persistent URL store.
Ribbon.prototype.canWarm=function(){
    return !this.manualStop&&S.ahead!==false&&this.live&&R.strip===this&&R.current===this.plan&&S.alive&&S.online&&S.reading&&
        !S.busy&&!S.panel&&!S.modal&&!S.rebinding&&!S.blocked&&!document.hidden&&
        !R.batch&&!R.temporary&&!R.conflict&&!R.issue&&!view&&!this.problem&&!this.relayout&&
        this.zoom===this.targetZoom&&now()>=this.coolUntil;
};
Ribbon.prototype.forget=function(job,cancel){
    var i=this.jobs.indexOf(job);
    if(i<0)return false;
    this.jobs.splice(i,1);clearTimeout(job.timer);
    if(cancel)job.img.cancel();
    return true;
};
Ribbon.prototype.cancelWarm=function(){
    while(this.jobs.length)this.forget(this.jobs[0],true);
    // Once an in-flight measurement is claimed by a visible placeholder,
    // clearing optional prefetch must not strand the foreground request.
    var m=this.measuring;
    if(m&&m.take&&this.sizing)return;
    this.measuring=null;
    if(m&&m.abort)m.abort();
};
Ribbon.prototype.clearWarm=function(){
    clearTimeout(this.wake);this.wake=null;
    var freed=this.reserve.length+this.jobs.length;
    if(freed)S.report('purge',{released:freed});
    this.cancelWarm();
    this.reserve.forEach(function(t){S.release(t.img);});
    this.reserve=[];
};
// Keep the temporary buffer bounded. Memory pressure overrides normal capacity.
Ribbon.prototype.account=function(t){
    var key='t'+(this.budget/262144);
    this.stats[key]+=Math.max(0,t-this.tierAt);
    this.tierAt=t;
};
Ribbon.prototype.setBudget=function(mib){
    if(this.budget===mib*262144)return;
    this.account(now());this.budget=mib*262144;
    this.trimWarm(this.windowBands());
    if(S.logging)S.report('tier',{count:mib,bytes:this.snapshot().bytes,denied:this.denied,
        hits:this.stats.hits,misses:this.stats.misses,frames:this.stats.frameCount,
        blocked:this.stats.frameLate,blanks:this.stats.blanks,filled:this.stats.filled,fillMs:this.stats.fillMs});
};
Ribbon.prototype.tier=function(t){
    if(this.continuous&&t>=this.recoverAt)this.setBudget(32);
};
Ribbon.prototype.pressure=function(){
    this.stats.pressures++;
    this.zoomUntil=0;
    if(this.loading)this.pause();
    this.clearWarm();
    this.setBudget(16);this.coolUntil=now()+15000;
    this.recoverAt=now()+60000;this.serialUntil=this.recoverAt;
};
Ribbon.prototype.buffered=function(id){
    var t=S.find(this.tiles,id);
    return t&&!t.img._blank?t:S.find(this.reserve,id);
};
Ribbon.prototype.promote=function(id){
    for(var i=0;i<this.reserve.length;i++)if(this.reserve[i].id===id)this.reserve.splice(i,1);
};
// Rank completed and requested bands together. Never evict the next neighbour
// to make room for a more distant decode, even if the latter finishes first.
Ribbon.prototype.trimWarm=function(order){
    var l=this,keep=[],used=0,count=0;
    order.forEach(function(t){
        var item=S.find(l.reserve,t.id)||S.find(l.jobs,t.id);
        if(!item||count>=8||used+item.pixels>l.budget)return;
        keep.push(item);used+=item.pixels;count++;
    });
    l.reserve=l.reserve.filter(function(t){
        if(keep.indexOf(t)>=0)return true;
        S.release(t.img);return false;
    });
    l.jobs.slice().forEach(function(j){if(keep.indexOf(j)<0)l.forget(j,true);});
    return used;
};
Ribbon.prototype.park=function(t){
    var img=t.img;
    if(img._blank){
        if(img.parentNode)img.parentNode.removeChild(img);
        this.blankCount--;this.cancelFill(t.id);
        if(!this.blankCount&&this.sizing){this.sizing.abort();this.sizing=null;}
        return;
    }
    if(!this.canWarm()||S.find(this.reserve,t.id)||t.page>this.plan.total){
        S.release(img);return;
    }
    var size=img.naturalWidth*img.naturalHeight;
    if(!size||size>this.budget){S.release(img);return;}
    if(img.parentNode)img.parentNode.removeChild(img);
    img._piece=null;
    t.pixels=size;this.reserve.unshift(t);
    var visible=this.visible(this.target,this.targetZoom);
    this.trimWarm(visible.concat(this.windowBands(this.target,visible)));
};
// Milliseconds of lead. Keep a decaying high-water mark for bursts without
// retaining a history of samples on the console.
Ribbon.prototype.driving=function(){
    var t=now();
    return this.continuous&&this.fastSince&&this.demandAt-this.fastSince>=450&&
        t-this.demandAt<550&&t>=this.turnUntil;
};
Ribbon.prototype.horizon=function(){
    if(!this.driving())return clamp(Math.max(this.latency*1.6,this.slowLoad)+110,350,1250);
    // Budget for a recent slow response plus decode and one display turn.
    // The high-water estimate falls more slowly than the short moving mean.
    return clamp(Math.max(this.latency*1.65,this.worstRecent)+150,430,1500);
};
Ribbon.prototype.windowBands=function(top,visible){
    var l=this,z=l.zoom,h=l.area.h/(l.area.w*z);
    if(top===undefined)top=l.top;
    var end=top+h,t=now(),active=t-l.demandAt<550,turn=t<l.turnUntil;
    var hungry=active&&t<l.frontUntil&&l.driving();
    var ahead=h*(active?clamp(2+l.rate*l.horizon()/1000,2,4):2);
    // Keep two recently crossed bands in the moving window. Otherwise
    // the furthest candidate can evict a band just before a reversal.
    var behind=h*(turn?1.65:l.continuous?1.2:1);
    var after=l.visible(end,z,end+(l.direction>0?ahead:behind));
    var before=l.visible(Math.max(0,top-(l.direction>0?behind:ahead)),z,top).reverse();
    var front=l.direction>0?after:before,back=l.direction>0?before:after;
    function missing(t){return !S.find(visible||l.tiles,t.id);}
    front=front.filter(missing);back=back.filter(missing);
    // Keep the adjacent reverse band even when high quality can only fit three.
    var lead=turn?1:active&&l.rate>1&&l.budget>=4*2100000?3:2;
    var protect=turn||active&&l.budget>=32*262144?2:1;
    if(hungry){
        // A stable four-band prefix avoids repeatedly evicting and
        // re-fetching the same tail when response times fluctuate.
        lead=4;
        // Keep one reverse neighbour at very high speed or briefly after
        // a missed handoff. Restore the second once the burst passes.
        protect=l.rate>=2||(l.lastWait&&t-l.lastWait<850)?1:2;
    }
    return front.slice(0,lead).concat(back.slice(0,protect),front.slice(lead),back.slice(protect)).slice(0,8);
};
Ribbon.prototype.queueWarm=function(delay){
    var l=this;
    if(l.blankCount&&!l.fills.length&&!l.sizing&&!l.fillTimer)l.fillVisible();
    if(l.wake||!l.canWarm())return;
    l.wake=setTimeout(function(){l.wake=null;l.warm();},delay===undefined?(now()-l.demandAt<550?0:12):delay);
};
// Match Reading.Render.dimensions and the millionth-coordinate wire format.
// Round outwards. Unknown PDF page geometry must be resolved before dispatch.
Ribbon.prototype.cost=function(tile){
    var p=this.plan.prefs,q=p.quality||0,cap=[2560,1440,3584,p.pixels||2400][q];
    var edge=Math.max(96,Math.min(cap,Math.ceil(clamp(Math.ceil(this.bandEdge(tile)),96,4096)*[1.18,.85,1.65,1][q])));
    if(!this.continuous)return edge*edge;
    var m=this.margin,r=this.plan.ratios[tile.page-1];
    var w=Math.round((1-m[2])*1e6)-Math.round(m[0]*1e6);
    var h=(Math.round(tile.to*1e6)-Math.round(tile.from*1e6))*r;
    if(!(w>0&&h>0))return 2100000;
    return Math.min(2100000,edge*Math.ceil(edge*Math.min(w,h)/Math.max(w,h)));
};
Ribbon.prototype.leadPixels=function(){
    if(this.blankCount)return 0;
    var l=this,top=l.top,h=l.area.h/(l.area.w*l.zoom),ahead=l.direction>0;
    var edge=ahead?top+h:top,limit=edge,epsilon=(l.continuous?l.plan.prefs.seam*4:0)/(l.area.w*l.zoom)+1e-7;
    function extendEdge(t){
        if(ahead&&t.start<=limit+epsilon)limit=Math.max(limit,t.end);
        if(!ahead&&t.end>=limit-epsilon)limit=Math.min(limit,t.start);
    }
    l.tiles.forEach(extendEdge);
    var ready=l.reserve.slice().sort(function(a,b){return (a.start-b.start)*l.direction;});
    ready.forEach(extendEdge);
    return Math.round(Math.abs(limit-edge)*l.area.w*l.zoom);
};
Ribbon.prototype.measureAhead=function(page){
    var l=this,p=l.plan;
    if(l.measuring)return;
    var job=l.measuring={page:page};
    job.abort=call('dimensions',{vol:p.vol,seq:p.seq,stamp:p.stamp,page:page,total:p.total},function(out){
        if(l.measuring!==job)return;
        l.measuring=null;
        if(!l.live||R.strip!==l)return;
        if(job.take){job.take(out);return;}
        if(!l.canWarm()||l.loading)return;
        l.applySizes(out,l.zoom);l.queueWarm(0);
    },function(msg){
        if(l.measuring!==job)return;
        l.measuring=null;
        if(job.fail)job.fail(msg);
        else l.sizeRetry=now()+900;
    },6000);
};
Ribbon.prototype.fetchAhead=function(tile,pixels){
    var l=this,job={id:tile.id,dir:l.direction,pixels:pixels,trace:'warm'+(++ticket),start:now()};
    l.jobs.push(job);
    l.stats.maxJobs=Math.max(l.stats.maxJobs,l.jobs.length);
    job.ok=function(img){
        if(!l.forget(job,false)){S.release(img);return;}
        if(l.canWarm()&&!l.buffered(tile.id)&&S.find(l.windowBands(),tile.id)){
            tile.img=img;l.park(tile);l.reportBuffer();
        }else S.release(img);
        l.queueWarm(0);
    };
    job.fail=function(){
        if(!l.forget(job,true))return;
        l.serialUntil=now()+5000;l.coolUntil=now()+500;
    };
    job.timer=setTimeout(job.fail,6500);
    job.img=l.loadBand(tile,job.trace,{start:job.start},function(img){job.ok(img);},function(k,m){job.fail(k,m);});
};
Ribbon.prototype.warm=function(){
    var l=this,p=l.plan;
    if(!l.canWarm()||l.loading)return;
    var t=l.lastWarmCheck=now(),active=t-l.demandAt<550;
    l.tier(t);
    var lead=l.leadPixels(),horizon=l.horizon(),fast=active&&l.rate>.25;
    var remaining=fast?lead*1000/(l.area.h*l.rate):Infinity;
    // Use the lead already measured by the prefetcher. Trigger once on
    // entering the deficit; hysteresis avoids an urgent request every frame.
    if(l.mergeHints()&&fast){
        var critical=Math.min(500,Math.max(250,horizon*.65));
        if(!l.lowLead&&remaining<=critical){
            l.lowLead=true;l.queueHint(true,false);
        }else if(l.lowLead&&remaining>critical+300)l.lowLead=false;
    }else l.lowLead=false;
    var zooming=t<l.zoomUntil,driving=l.driving();
    // A job must be issued while a slow transfer can still finish. Include
    // another band of slack for scheduling the next transfer in the pair.
    var risk=l.continuous&&t>=l.serialUntil&&(zooming||
        fast&&lead<l.area.h*Math.max(1.5,l.rate*horizon/1000+(driving?1.1:.8)));
    if(risk&&driving&&remaining<horizon+350)l.frontUntil=t+450;
    var bands=l.windowBands(),used=l.trimWarm(bands);
    // Ask for the next batch of PDF dimensions before those pages enter
    // the raster queue. The foreground can adopt this one metadata request.
    if(l.continuous&&!p.images&&!l.sizing&&!l.measuring&&t>=l.sizeRetry&&l.tiles.length&&lead>=l.area.h*.5){
        var edgePage=l.tiles[l.direction>0?l.tiles.length-1:0].page;
        for(var step=1;step<=3;step++){
            var nextPage=edgePage+step*l.direction;
            if(nextPage<1||nextPage>p.total)break;
            if(!(p.ratios[nextPage-1]>0)){l.measureAhead(nextPage);break;}
        }
    }
    var slots=(risk?2:1)-l.fills.length;
    if(slots<=0)return;
    for(var i=0;i<bands.length;i++){
        var tile=bands[i];
        var limit=slots;
        if(S.find(l.reserve,tile.id)||S.find(l.jobs,tile.id))continue;
        if(p.continuous&&!p.images&&!(p.ratios[tile.page-1]>0)){
            if(t>=l.sizeRetry)l.measureAhead(tile.page);
            continue;
        }
        if(l.jobs.length>=limit){
            // A reversal may leave both slots serving the trailing side.
            var stale=null;
            if(i===0)for(var j=bands.length-1;j>i&&!stale;j--)stale=S.find(l.jobs,bands[j].id);
            if(!stale||l.jobs.length>limit)continue;
            used-=stale.pixels;l.forget(stale,true);
        }
        var pixels=l.cost(tile);
        if(pixels>l.budget){l.denied++;continue;}
        for(var k=bands.length-1;k>i&&used+pixels>l.budget;k--){
            var old=S.find(l.reserve,bands[k].id)||S.find(l.jobs,bands[k].id);
            if(!old)continue;
            used-=old.pixels;
            if(!l.forget(old,true)){l.promote(old.id);S.release(old.img);}
        }
        if(used+pixels>l.budget||l.reserve.length+l.jobs.length>=8){l.denied++;break;}
        used+=pixels;
        l.fetchAhead(tile,pixels);
        l.stats.peak=Math.max(l.stats.peak,4*used);
    }
};
Ribbon.prototype.claim=function(tile,op,ok,fail){
    var job=S.find(this.jobs,tile.id);
    if(!job)return false;
    this.forget(job,false);
    job.ok=ok;job.fail=fail;op.reused=true;op.adopted=job.trace;op.lead=op.start-job.start;
    op.images.push(job.img);return true;
};
Ribbon.prototype.snapshot=function(){
    var line=this,up=0,down=0,size=0;
    line.jobs.forEach(function(job){size+=job.pixels;});
    line.reserve.forEach(function(t){
        size+=t.pixels;
        if(t.end<=line.top+1e-7)up++;else down++;
    });
    line.stats.peak=Math.max(line.stats.peak,size*4);
    return {up:up,down:down,bytes:size*4,inflight:line.jobs.length};
};
Ribbon.prototype.reportBuffer=function(){
    if(!S.logging)return;
    if(this.continuous&&this.lastBuffer&&now()-this.lastBuffer<1500)return;
    this.lastBuffer=now();S.report('buffer',this.snapshot());
};
Ribbon.prototype.freeBuffer=function(){
    this.manualStop=true;this.clearWarm();
};
Ribbon.prototype.panLimit=function(z){return Math.max(0,this.area.w*(z-1)/2);};
Ribbon.prototype.bandEdge=function(t){
    return Math.min(this.area.w*this.targetZoom,this.area.w)*Math.max(1,t.end-t.start);
};
Ribbon.prototype.sampleRaster=function(){
    var t=now();
    if(this.lastRaster&&t-this.lastRaster<(S.logging===2?500:1500))return false;
    this.lastRaster=t;return true;
};
Ribbon.prototype.loadBand=function(t,trace,row,ok,fail){
    var m=this.margin;
    var line=this;
    return imagePage(this.plan.vol,t.page,this.bandEdge(t),trace,t.from,t.to,function(img){
        var load=Math.max(0,row.loadMs-row.requestMs),decode=Math.max(0,row.decodeMs-row.loadMs);
        line.stats.samples++;line.stats.load+=load;line.stats.decode+=decode;
        line.peak('loadPeak',load);line.peak('decodePeak',decode);
        line.latency=.7*line.latency+.3*clamp(load+decode,1,2000);
        line.slowLoad=Math.max(line.slowLoad*.87,Math.min(1200,load+decode));
        line.worstRecent=Math.max(line.worstRecent*.94,Math.min(1350,load+decode));
        if(load+decode>1000)line.serialUntil=now()+2500;
        // Yield out of the decode microtask while scrolling. Keep the image
        // in its original job (and budget) until the next task. A reversal
        // can cancel it or claim it for the visible viewport in the meantime.
        if(line.continuous&&now()-line.demandAt<200&&/^(warm|fill)/.test(trace)){
            var cancel=img.cancel;
            var handle=setTimeout(function(){img.cancel=cancel;ok(img);},0);
            img.cancel=function(){clearTimeout(handle);S.release(img);};
        }else ok(img);
    },fail,row,
        this.continuous?m[0]:undefined,this.continuous?1-m[2]:undefined,this.continuous?line:null);
};
Ribbon.prototype.applySizes=function(out,z){
    var p=this.plan,anchor=this.tiles.length?this.tiles[0].page-1:p.page-1,old=this.points[anchor];
    out.sizes.forEach(function(r,i){p.ratios[out.start+i-1]=r;});
    this.reflow(z);
    var shift=this.points[anchor]-old;
    this.tiles.forEach(function(t){t.start+=shift;t.end+=shift;});
    // PDF measurements can move the coordinate origin of adjacent bands.
    this.reserve.forEach(function(t){t.start+=shift;t.end+=shift;});
    // A metadata correction above the viewport moves the coordinate origin,
    // not the image on screen. Exclude it from the touch displacement.
    this.originShift+=shift;
    this.top+=shift;this.target=clamp(this.target+shift,0,this.max(z));
    if(this.baseTop!==undefined)this.baseTop+=shift;
};
Ribbon.prototype.visible=function(top,z,until){
    var tiles=[],end=until===undefined?top+this.area.h/(this.area.w*z):until,m=this.margin,dh=1-m[1]-m[3];
    for(var p=this.page(top);p<this.points.length&&this.points[p-1]<end-1e-8;p++){
        var start=this.points[p-1],ratio=this.heights[p-1];
        // Partition in original page coordinates. Auto crop must not change
        // the meaning of an id when the page is first measured.
        var parts=Math.max(1,Math.ceil((this.auto&&this.plan.ratios[p-1]||ratio)/(this.continuous?.35:1.6)));
        for(var i=Math.max(0,Math.floor((top-start)/ratio*parts));i<parts;i++){
            var a=start+ratio*i/parts,b=start+ratio*(i+1)/parts;
            if(a>=end-1e-8)break;
            if(b<=top+1e-8)continue;
            tiles.push({page:p,from:m[1]+dh*i/parts,to:m[1]+dh*(i+1)/parts,start:a,end:b,id:p+'-'+i});
        }
    }
    return tiles;
};
function sameTiles(a,b){
    return a.length===b.length&&a.every(function(t,i){return t.id===b[i].id;});
}
// A slow decode can span a frame where a trailing piece leaves the
// viewport. Keep the job if its missing pieces are still exactly right.
Ribbon.prototype.sameWork=function(op,wanted){
    var l=this;
    var missing=wanted.filter(function(t){return !l.buffered(t.id);});
    return missing.length===op.missing.length&&missing.every(function(t){return S.find(op.missing,t.id);});
};
Ribbon.prototype.build=function(op,ready,error){
    if(!op.flow&&this.measureMissing(op,ready,error)){op.measured=true;return;}
    var line=this,newTiles=[],v=line.version,top=line.target,z=line.targetZoom,x=line.targetX;
    var tiles=op.tiles=line.visible(top,z),node=line.node||el('div',null,'strip'),width=line.area.w*z;
    var handoff=op.handoff||[],kept=[];
    tiles.forEach(function(tile){
        var old=op.flow?S.find(line.tiles,tile.id)||S.find(line.reserve,tile.id):line.buffered(tile.id);
        if(old)tile.img=old.img;
        else if(op.flow){
            tile.img=el('div',null,'stripBlank');
            tile.img._blank=true;tile.img._since=now();
        }else{
            var decoded=S.find(handoff,tile.id);
            if(decoded){tile.img=decoded.img;kept.push(tile);}
            else newTiles.push(tile);
        }
    });
    handoff.forEach(function(t){if(!S.find(kept,t.id))S.release(t.img);});
    if(newTiles.length&&line.jobs.length){
        var preserveNext=line.continuous&&newTiles.length===1&&line.canWarm()&&S.find(line.jobs,newTiles[0].id);
        line.jobs.slice().forEach(function(job){
            var claimed=S.find(newTiles,job.id);
            if(!claimed){
                // A handoff used to cancel the very next transfer even
                // when it was already on its way in the same direction.
                if(!preserveNext||job.dir!==line.direction)line.forget(job,true);
            }else{newTiles.splice(newTiles.indexOf(claimed),1);newTiles.unshift(claimed);}
        });
    }
    op.handoff=null;
    op.missing=kept.length?kept.concat(newTiles):newTiles;
    var next=0,remaining=newTiles.length;
    if(!tiles.length){error('empty','无法显示该区域');return;}
    function autoCrop(){
        if(!line.auto)return;
        var change=false,added={},anchor=line.page(top)-1,offset=top-line.points[anchor];
        tiles.forEach(function(t){
            if(t.img._blank||line.auto[t.page])return;
            var m=crop(t.img,line.plan.prefs),s=added[t.page]||(added[t.page]=[.12,.12]);
            // A completely white band supplies no information about either side.
            s[0]=Math.min(s[0],m[0]>=.19?0:m[0]);s[1]=Math.min(s[1],m[2]>=.19?0:m[2]);
        });
        Object.keys(added).forEach(function(key){
            var s=line.auto[key]=added[key];
            if(s[0]+s[1]>.001)change=true;
        });
        if(!change)return;
        tiles.forEach(function(t){
            var origin=line.points[t.page-1];
            t.localStart=(t.start-origin)/line.heights[t.page-1];
            t.localEnd=(t.end-origin)/line.heights[t.page-1];
        });
        line.reflow(z);
        var shift=line.points[anchor]+offset-top;
        top+=shift;line.target+=shift;line.originShift+=shift;
        tiles.forEach(function(t){
            var i=t.page-1;t.start=line.points[i]+t.localStart*line.heights[i];t.end=line.points[i]+t.localEnd*line.heights[i];
        });
    }
    function display(){
        if(!line.live||v!==line.version)return;
        if(R.batch!==op&&R.strip!==line)return;
        if(line.loading===op){
            var desired=line.visible(line.target,line.targetZoom);
            if(z===line.targetZoom&&!line.sameWork(op,desired)&&
                op.missing.some(function(t){return S.find(desired,t.id);})){
                // Keep the decoded portion in the foreground operation. A
                // taller or rotated viewport can need several more bands.
                op.handoff=op.missing;op.tiles=null;
                line.build(op,ready,error);return;
            }
            if(z!==line.targetZoom||!line.sameWork(op,desired)){
                line.abort();line.move(line.target,null,op.finger?'finger':false);return;
            }
            if(!sameTiles(tiles,desired)){
                tiles=desired;
                tiles.forEach(function(t){t.img=(line.buffered(t.id)||S.find(op.missing,t.id)).img;});
            }
            top=line.target;x=line.targetX;
        }
        autoCrop();
        // Reconcile only once all intersecting pieces have decoded. No
        // detach/reinsert for retained images, including on direction change.
        var needed=op.flow&&!line.auto?tiles:line.visible(top,z);
        if(needed!==tiles&&!sameTiles(needed,tiles)){
            if(needed.some(function(t){return !S.find(tiles,t.id);})){
                op.images.forEach(function(i){if(i.cancel)i.cancel();});op.images=[];
                line.build(op,ready,error);return;
            }
            tiles=tiles.filter(function(t){
                if(S.find(needed,t.id))return true;
                if(!t.img._blank&&!line.buffered(t.id))S.release(t.img);
                return false;
            });
        }
        tiles.forEach(function(t){
            if(S.find(line.reserve,t.id)){
                line.stats.hits++;
                if(!line.continuous)S.report('hit',{trace:t.img._trace},true);
            }else if(line.tiles.length&&!S.find(line.tiles,t.id)){
                line.stats.misses++;
                if(t.img._blank){line.stats.blanks++;line.blankCount++;}
            }
            line.promote(t.id);
        });
        line.tiles.forEach(function(t){
            var next=S.find(tiles,t.id);
            if(!next||t.img._blank&&t.img!==next.img)line.park(t);
        });
        // Retain a common pixel origin across band boundaries. During a
        // drag only entering nodes need layout. Rebase occasionally to keep
        // compositor coordinates small, and on all geometry changes.
        var stable=op.flow&&!line.auto&&line.node&&z===line.zoom&&!line.relayout;
        var distance=stable?(top-line.baseTop)*width:0;
        var reuse=stable&&Math.abs(distance)<4096;
        line.node=node;
        if(!reuse){
            // A new origin differs by whole pixels, including when reversing.
            // Lay out the bands first, then publish ONE parent transform in
            // this same task. Never run a second writer on the moving strip.
            line.baseTop=stable?line.baseTop+Math.round(distance)/width:top;
            line.baseX=x;line.offsetX=line.offsetY=0;
        }
        tiles.forEach(function(t,index){
            var img=t.img,begin=Math.round((t.start-line.baseTop)*width),bottom=Math.round((t.end-line.baseTop)*width);
            var old=reuse&&S.find(line.tiles,t.id);
            if(old&&old.img===img&&begin===old.begin&&bottom-begin===img._piece.dest.h){
                t.left=old.left;t.begin=begin;return;
            }
            var sides=line.auto&&line.auto[t.page],span=sides?width/(1-sides[0]-sides[1]):width;
            var left=Math.round((line.area.w-width)/2+line.baseX-(sides?sides[0]*span:0));
            // Automatic cropping must not leak pixels into the side margins below 100%.
            img.style.clipPath=sides&&z<1?'inset(0 '+sides[1]*100+'% 0 '+sides[0]*100+'%)':'';
            img.style.top=begin+'px';img.style.left=left+'px';
            img.style.height=bottom-begin+'px';img.style.width=Math.ceil(span)+'px';
            img._piece={img:img,page:t.page,src:box(0,0,1,1),original:box(line.margin[0],t.from,1-line.margin[0]-line.margin[2],t.to-t.from),
                dest:box(left+line.offsetX,begin+line.offsetY,Math.ceil(span),bottom-begin)};
            t.left=left;t.begin=begin;
            if(img.parentNode!==node)node.insertBefore(img,node.children[index]||null);
        });
        line.tiles=tiles;line.zoom=z;
        if(reuse)line.position(top,x);
        else{
            node.style.overflow='visible';
            node.style.transform=line.continuous?'translate3d(0,0,0)':'';
            line.top=top;line.panX=x;line.checkEdges();
        }
        ready(node);
    }
    function fail(why,msg){
        if(!line.live||v!==line.version)return;
        line.version++;op.images.forEach(function(img){if(img.cancel)img.cancel();});error(why,msg);
    }
    function pump(){
        if(next>=newTiles.length||!line.live||v!==line.version)return;
        var tile=newTiles[next++],row={page:tile.page,start:op.start};
        op.rows.push(row);
        function loaded(img){
            if(v!==line.version||!line.live){S.release(img);return;}
            tile.img=img;
            if(!--remaining)frame(display);else pump();
        }
        if(!line.claim(tile,op,loaded,fail))op.images.push(line.loadBand(tile,op.trace,row,loaded,fail));
    }
    if(!remaining)display();else{
        pump();pump();
    }
};
Ribbon.prototype.update=function(moved){
    var p=this.continuous?this.plan.page:this.page(this.top),n=this.plan;
    if(this.continuous){
        var center=this.top+this.area.h/(2*this.area.w*this.zoom),at=this.page(center);
        // Moving the paper is immediate. Do not mark a page read (including
        // the final page) until the band under the reading anchor is visible.
        this.awaitingPage=false;
        if(this.blankCount)for(var i=0;i<this.tiles.length;i++){
            var tile=this.tiles[i];
            if(tile.img._blank&&tile.start<=center&&tile.end>center){this.awaitingPage=true;break;}
        }
        p=!moved||this.awaitingPage||center>=this.points[at-1]+this.heights[at-1]?n.page:at;
    }
    var changed=n.page!==p;
    n.page=p;n.y=this.continuous?0:clamp((this.top-this.points[p-1])/n.ratios[p-1],0,1);
    if(n.images)n.image=n.images[p-1];
    n.end=this.continuous?p===n.total:this.top>=this.max()-.00001;R.zoom=this.zoom;if(changed)number();
};
Ribbon.prototype.abort=function(){
    var op=this.loading;if(!op)return;
    this.loading=null;this.version++;stopHint(op);
    clearTimeout(op.timer);if(op.abort)op.abort();
    op.images.forEach(function(img){if(img.cancel)img.cancel();});
};
// A continuous viewport is covered by decoded bands or paper-tinted boxes.
Ribbon.prototype.visualTop=function(){return this.top;};
Ribbon.prototype.checkEdges=function(){
    var tiles=this.tiles,w=this.area.w*this.zoom,first=tiles[0],last=tiles[tiles.length-1];
    if(!first)return;
    var seam=this.continuous?this.plan.prefs.seam*4:0;
    var a=(first.start-this.top)*w-(first.page>1&&first.from===this.margin[1]?seam:0);
    var b=this.area.h-(last.end-this.top)*w-(last.page<this.plan.total&&Math.abs(last.to+this.margin[3]-1)<1e-8?seam:0);
    if(last.page===this.plan.total&&Math.abs(last.to+this.margin[3]-1)<1e-8)b=0;
    this.gapPx=Math.max(0,Math.round(a),Math.round(b));
    if(this.gapPx&&!this.edgeSince)this.edgeSince=now();
    if(this.edgeSince){
        this.edgePeak=Math.max(this.edgePeak||0,this.gapPx);
        if(!this.gapPx){
            S.report('gap',{ms:now()-this.edgeSince,peak:this.edgePeak});
            this.edgePeak=this.edgeSince=0;
        }
    }
};
Ribbon.prototype.position=function(top,x){
    var started=S.logging?now():0;
    var dx=Math.round(x-this.baseX),dy=Math.round((this.baseTop-top)*this.area.w*this.zoom);
    if(this.offsetX===dx&&this.offsetY===dy){
        this.top=top;this.panX=x;this.checkEdges();return;
    }
    this.offsetX=dx;this.offsetY=dy;
    this.node.style.transform='translate3d('+dx+'px,'+dy+'px,0)';
    for(var i=0;i<this.tiles.length;i++){
        var t=this.tiles[i],dest=t.img._piece.dest;
        dest.x=t.left+dx;dest.y=t.begin+dy;
    }
    this.top=top;this.panX=x;this.checkEdges();
    if(S.logging)this.peak('transformMs',now()-started);
};
// The phone plans compressed bands from geometry, independent of client image lifetime.
Ribbon.prototype.viewport=function(){
    if(!this.tiles.length||S.ahead===false)return null;
    var first=this.tiles[0],last=this.tiles[this.tiles.length-1],m=this.margin;
    var idle=now()-(this.lastMove||this.openedAt)>650;
    return {seq:this.plan.seq,first:first.page,last:last.page,top:first.from,bottom:last.to,
        edge:Math.ceil(this.area.w*Math.min(1,this.zoom)),span:this.area.h/(this.area.w*this.zoom),
        x1:Math.round(m[0]*1e6)/1e6,x2:Math.round((1-m[2])*1e6)/1e6,y1:m[1],y2:1-m[3],
        dir:now()-this.demandAt<450?this.direction:idle?0:(this.travelDir||1),
        turn:now()<this.turnUntil,start:!this.lastMove,fast:!idle&&(this.fast||this.rate>1)};
};
// There is no history of positions. A pending notification is a bit: its
// payload is sampled from the live strip only when a transport is available.
var viewportSerial=0;
Ribbon.prototype.mergeHints=function(){
    return this.continuous;
};
Ribbon.prototype.clearHints=function(){
    clearTimeout(this.notifyTimer);this.notifyTimer=null;
    this.hintQueued=this.hintUrgent=this.hintAnchor=this.lowLead=false;
    this.sentAt=this.hintDue=this.movingSince=0;
    this.sentHint='';this.hintZoom=this.zoom;
};
Ribbon.prototype.queueHint=function(urgent,anchor){
    var l=this;
    if(!l.live||R.strip!==l||!S.alive||!S.online||S.rebinding||S.blocked||document.hidden||
        !S.reading||S.modal||S.panel&&!anchor||S.ahead===false&&!anchor)return;
    l.hintQueued=true;
    if(urgent)l.hintUrgent=true;
    if(anchor)l.hintAnchor=true;
    if(l.hintFlight||l.notifyTimer&&!urgent)return;
    var t=now(),due=l.hintUrgent?t:Math.max(t,(l.sentAt||0)+(l.lowLead?250:300));
    if(l.notifyTimer&&l.hintDue<=due)return;
    clearTimeout(l.notifyTimer);l.hintDue=due;
    l.notifyTimer=setTimeout(function(){
        l.notifyTimer=null;
        if(!l.hintQueued||l.hintFlight||R.strip!==l||!l.live||
            !S.alive||!S.online||S.rebinding||S.blocked||document.hidden||
            !S.reading||S.busy||S.modal||S.panel&&!l.hintAnchor||l.loading)return;
        var force=l.hintAnchor,hint=l.viewport(),immediate=l.hintUrgent;
        l.hintQueued=l.hintUrgent=l.hintAnchor=false;
        if(!hint&&!force)return;
        if(!immediate&&JSON.stringify(hint)===l.sentHint&&now()-l.sentAt<1000)return;
        call('viewport',{viewport:hint,anchor:S.readingAnchor()},
            function(){},function(){},force?2500:3500);
    },due-t);
};
// A poll or a progress commit can take the current hint and retire the
// independent timer. A busy link never delays a commit or a heartbeat.
S.shareViewport=function(op,msg){
    var l=R.strip;
    if(!l||!l.live||l.plan!==R.current||!l.continuous)return;
    if(!msg.viewport||msg.viewport.seq!==l.plan.seq)return;
    if(l.hintFlight){
        delete msg.viewport;
        if(!S.panel)l.hintQueued=true;
        return;
    }
    var hint=l.viewport();
    if(!hint){delete msg.viewport;return;}
    var t=now(),key=JSON.stringify(hint);
    if(op!=='viewport'&&!l.hintUrgent&&key===l.sentHint&&t-l.sentAt<1000){
        delete msg.viewport;return;
    }
    clearTimeout(l.notifyTimer);l.notifyTimer=null;
    l.hintQueued=l.hintUrgent=l.hintAnchor=false;
    l.sentHint=key;l.sentAt=t;l.hintZoom=l.zoom;
    msg.viewport=hint;
    var id=msg.viewportOrder=++viewportSerial;
    l.hintFlight=id;
    return function(ok){
        if(l.hintFlight!==id)return;
        l.hintFlight=0;
        if(!ok)l.sentHint='';
        if(l.hintQueued&&l.mergeHints())l.queueHint(l.hintUrgent,l.hintAnchor);
    };
};
Ribbon.prototype.reportMove=function(moved){
    var time=now(),line=this,turn=false;
    if(moved&&this.top!==this.previousTop){
        var dir=this.top>this.previousTop?1:-1;
        turn=!!this.travelDir&&dir!==this.travelDir;
        if(!this.movingSince||time-this.lastMove>350)this.movingSince=time;
        this.fast=!!this.lastMove&&Math.abs(this.top-this.previousTop)*this.area.w*this.zoom>Math.max(8,time-this.lastMove)*1.25;
        this.travelDir=dir;this.lastMove=time;
    }
    this.previousTop=this.top;
    if(this.mergeHints()){
        var changed=this.hintZoom!==undefined&&this.hintZoom!==this.zoom;
        this.hintZoom=this.zoom;
        this.queueHint(turn||changed,false);
        return;
    }
    // Native long strips retain their cadence.
    if(this.notifyTimer||S.ahead===false)return;
    this.notifyTimer=setTimeout(function(){
        line.notifyTimer=null;
        if(R.strip!==line||!line.live||!S.alive||!S.online||S.busy||S.panel||document.hidden||S.rebinding||line.loading)return;
        var hint=line.viewport();
        if(!hint)return;
        var key=JSON.stringify(hint),t=now();
        if(key===line.sentHint&&t-line.sentAt<450)return;
        line.sentHint=key;line.sentAt=t;
        call('viewport',{viewport:hint,anchor:S.readingAnchor()},function(){},function(){},3500);
    },time-this.demandAt<450?70:135);
};
Ribbon.prototype.shown=function(moved,changed){
    var page=this.plan.page,end=this.plan.end;
    this.update(this.continuous&&moved);this.reportMove(moved);
    if(this.jobs.length<2&&(!this.lastWarmCheck||now()-this.lastWarmCheck>(this.rate>1?36:65)))this.queueWarm();
    if(this.shownZoom!==R.zoom){
        var zoomLabel=$('zoomValue'),zoomText=Math.round(R.zoom*100)+'%';
        if(zoomLabel&&zoomLabel.textContent!==zoomText)zoomLabel.textContent=zoomText;
        this.shownZoom=R.zoom;
    }
    vision.changed(changed);
    if(this.continuous?page!==this.plan.page:moved||end!==this.plan.end||this.command)this.dirty=true;
    if(this.continuous&&this.dirty)this.saveNow();
    else if(this.continuous&&this.command){S.ack(this.command,'done');this.command=null;}
    if(this.dirty){
        var line=this;
        clearTimeout(line.saveTimer);
        if(line.command&&!line.motion&&Math.abs(line.top-line.target)<.00001)line.saveNow();
        else line.saveTimer=setTimeout(function(){line.saveNow();},210);
    }
};
// Manual scrolling stays independent of image completion.
Ribbon.prototype.present=function(moved){
    var l=this,started=S.logging?now():0;
    l.build({flow:true,images:[]},function(){
        if(S.logging)l.peak('bandMs',now()-started);
        l.fillVisible();
        l.shown(moved,true);
    },function(){l.target=l.top;});
};
Ribbon.prototype.cancelFill=function(id){
    var job=S.find(this.fills,id);
    if(!job)return;
    this.fills.splice(this.fills.indexOf(job),1);
    clearTimeout(job.timer);
    if(job.img)job.img.cancel();
};
Ribbon.prototype.cancelFills=function(){
    while(this.fills.length)this.cancelFill(this.fills[0].id);
    if(this.sizing){this.sizing.abort();this.sizing=null;}
    clearTimeout(this.fillTimer);this.fillTimer=null;
};
Ribbon.prototype.fillVisible=function(){
    var l=this,p=l.plan;
    if(!l.blankCount||l.loading||!l.live||R.strip!==l||R.batch||l.relayout||l.targetZoom!==l.zoom||
        !S.reading||!S.online||S.rebinding||S.blocked||S.panel||S.modal||R.temporary||document.hidden)return;
    var wanted=l.tiles.filter(function(t){return t.img._blank;});
    if(l.direction<0)wanted.reverse();
    function retry(marker){
        if(!l.live||R.strip!==l||!l.blankCount)return;
        marker._attempts=(marker._attempts||0)+1;
        marker._retry=now()+Math.min(5000,400*marker._attempts);
        if(marker._attempts>=3){
            marker._retry=Infinity;
            S.toast('部分图片加载失败',0,'重试',function(){
                if(R.strip!==l||!l.live)return;
                l.tiles.forEach(function(t){if(t.img._blank)t.img._retry=t.img._attempts=0;});
                l.fillVisible();
            });
        }
    }
    function request(tile){
        var job={id:tile.id,images:[],start:now()},marker=tile.img;
        l.fills.push(job);
        function failed(){
            if(l.fills.indexOf(job)<0)return;
            l.cancelFill(job.id);retry(marker);l.fillVisible();
        }
        function loaded(img){
            var i=l.fills.indexOf(job);
            if(i<0){S.release(img);return;}
            l.fills.splice(i,1);clearTimeout(job.timer);
            var current=S.find(l.tiles,job.id);
            if(!current||current.img!==marker||!l.live||R.strip!==l){S.release(img);return;}
            var ms=Math.max(0,Math.round(now()-marker._since));
            l.stats.filled++;l.stats.fillMs+=ms;l.stats.fillPeak=Math.max(l.stats.fillPeak,ms);
            if(ms>=34){
                var time=now();
                l.lastWait=time;
            }
            // Geometry follows the most recent transform, never the coordinates
            // or scroll position at the time the request was made.
            var swapStart=S.logging?now():0;
            img.style.cssText=marker.style.cssText;
            img._piece=marker._piece;img._piece.img=img;marker._piece=null;
            l.node.insertBefore(img,marker);l.node.removeChild(marker);
            current.img=img;l.blankCount--;
            if(S.logging)l.peak('swapMs',now()-swapStart);
            if(l.auto&&!l.auto[current.page])l.present(l.awaitingPage);
            else{
                l.fillVisible();
                if(l.awaitingPage)l.shown(true,false);
                else if(!l.blankCount)vision.changed(false);
            }
            l.queueWarm(0);
        }
        job.timer=setTimeout(failed,23000);
        var adopted=l.claim(tile,job,loaded,failed);
        // A visible band takes precedence over speculative transfers.
        while(l.jobs.length+l.fills.length>2)l.forget(l.jobs[l.jobs.length-1],true);
        job.img=adopted?job.images[0]:l.loadBand(tile,'fill'+(++ticket),{start:job.start},loaded,failed);
    }
    function measure(tile){
        var n=tile.page,job=l.sizing={page:n};
        function measured(out){
            if(l.sizing!==job)return;
            l.sizing=null;
            if(!l.live||R.strip!==l)return;
            l.applySizes(out,l.zoom);
            l.present(true);
        }
        function failed(){
            if(l.sizing!==job)return;
            l.sizing=null;retry(tile.img);l.fillVisible();
        }
        var pending=l.measuring;
        if(pending&&Math.abs(pending.page-n)<=4){
            pending.take=measured;pending.fail=failed;
            job.abort=function(){if(l.measuring===pending){l.measuring=null;pending.abort();}};
        }else{
            if(pending){l.measuring=null;pending.abort();}
            job.abort=call('dimensions',{vol:p.vol,seq:p.seq,stamp:p.stamp,page:n,total:p.total},measured,failed,12000);
        }
    }
    if(l.sizing&&!wanted.some(function(t){return t.page===l.sizing.page;})){
        l.sizing.abort();l.sizing=null;
    }
    for(var i=0;i<wanted.length;i++){
        var tile=wanted[i];
        if(S.find(l.fills,tile.id))continue;
        if(tile.img._retry===Infinity)continue;
        if(tile.img._retry>now()){
            if(!l.fillTimer)l.fillTimer=setTimeout(function(){l.fillTimer=null;l.fillVisible();},410);
            continue;
        }
        if(!p.images&&!(p.ratios[tile.page-1]>0)){
            if(!l.sizing)measure(tile);
            continue;
        }
        if(l.fills.length<2)request(tile);
    }
};
Ribbon.prototype.move=function(y,cmd,direct){
    if(!this.live||R.batch||R.strip!==this||S.blocked||S.rebinding)return;
    if(R.temporary){if(cmd)S.ack(cmd,'failed','不可执行');return;}
    if(this.problem&&direct)return;
    if(this.problem){this.problem=null;leaveFailed.hidden=true;$('toast').hidden=true;}
    var line=this,z=line.targetZoom,previous=line.top,oldZoom=line.zoom,oldX=line.panX;
    if(cmd)this.command=cmd;
    line.target=clamp(y,0,line.max(z));
    var sameScale=!line.relayout&&z===line.zoom;
    var finger=direct==='finger'&&sameScale&&!line.motion&&!line.command,tail=0;
    if(sameScale&&Math.abs(line.target-line.top)>1e-8){
        line.direction=line.target>line.top?1:-1;
        line.manualStop=false;
    }
    var flow=sameScale&&line.continuous&&direct&&!line.motion&&!line.command;
    if(sameScale&&line.tiles.length){
        var first=line.tiles[0],last=line.tiles[line.tiles.length-1],span=line.area.h/(line.area.w*z);
        // A page seam is already known background. Include just that seam
        // in safe travel so small axis samples cannot retract a pending
        // request into the gap and request the same leading band again.
        var gap=line.continuous?line.plan.prefs.seam*4/(line.area.w*z):0;
        var leading=first.page>1&&first.from===line.margin[1]?gap:0;
        var trailing=last.page<line.plan.total&&Math.abs(last.to+line.margin[3]-1)<1e-8?gap:0;
        var low=Math.min(first.start-leading,line.top),high=Math.max(last.end+trailing-span,line.top);
        var safe=clamp(line.target,low,high);
        if(Math.abs(safe-line.target)<1e-8)safe=line.target;
        if(flow&&safe!==line.target){
            line.abort();line.present(true);return;
        }
        if(safe===line.target||direct){
            if(safe===line.target)line.abort();
            var moved=Math.abs(safe-line.top)>1e-8;
            if(moved||line.panX!==line.targetX){
                // Remove a leaving band right away. The parent clips the
                // translated strip. The still-visible images never move in DOM.
                if(first.end<=safe+1e-8||last.start>=safe+span-1e-8){
                    line.tiles=line.tiles.filter(function(t){
                        if(t.end>safe+1e-8&&t.start<safe+span-1e-8)return true;
                        line.park(t);return false;
                    });
                }
                line.position(safe,line.targetX);
                line.shown(moved,true);
            }
            if(safe===line.target){
                if(!moved&&cmd)line.shown(false,false);
                return;
            }
        }
    }
    // A fast swipe may span several bands. Present the ready prefix first,
    // then advance one adjacent decode at a time. Keep the remainder as a
    // distance so PDF measurements can move the origin without losing it.
    if(finger&&Math.abs(line.target-line.top)>1e-8){
        var forward=line.target>line.top,edge=line.top;
        var toward=line.visible(line.target,z);
        if(!forward)toward.reverse();
        for(var i=0;i<toward.length;i++){
            var t=toward[i];
            if(S.find(line.tiles,t.id))continue;
            if(!(line.plan.ratios[t.page-1]>0))break;
            var missing=!line.buffered(t.id);
            if(missing&&Math.abs(edge-line.top)>1e-8)break;
            edge=forward?Math.min(line.target,t.end-span):Math.max(line.target,t.start);
            if(missing)break;
        }
        if((edge-line.top)*(line.target-line.top)>0&&Math.abs(edge-line.target)>1e-8){
            tail=line.target-edge;line.target=edge;
        }
    }
    if(line.loading){
        var next=line.visible(line.target,z);
        if(line.loading.z===z&&(!line.loading.tiles||line.sameWork(line.loading,next)||
            direct&&line.loading.missing.length&&line.loading.missing.every(function(t){return S.find(next,t.id);}))){
            line.loading.tail=tail;
            if(finger){line.loading.finger=true;line.loading.reused=true;}
            return;
        }
        line.abort();
    }
    line.cancelFills();
    vision.stop();
    var op=line.loading={images:[],rows:[],start:now(),trace:'scroll'+(++ticket),z:z,finger:finger,tail:tail};
    function failed(kind,msg){
        if(line.loading!==op)return;
        var dest=line.target;
        line.abort();line.target=line.top;line.targetZoom=line.zoom;line.targetX=line.panX;
        line.motion=0;line.relayout=false;line.reflow(line.zoom);
        if(line.command){S.ack(line.command,'failed','加载失败');line.command=null;}
        line.clearWarm();line.problem=op;leaveFailed.hidden=false;
        if(S.control)S.control.stop();
        op.retry=function(){
            if(line!==R.strip||line.problem!==op||line.loading)return;
            line.problem=null;leaveFailed.hidden=true;$('toast').hidden=true;line.move(dest);
        };
        S.toast(msg,0,'重试',op.retry);
    }
    startHint(op);
    op.timer=setTimeout(function(){failed('timeout',line.continuous?'连读区域加载超时':'条漫加载超时');},23000);
    line.build(op,function(){
        clearTimeout(op.timer);stopHint(op);line.loading=null;
        op.stats={replaceMs:now()-op.start};
        if(op.images.length&&op.stats.replaceMs>=34){
            var waitedAt=now();
            line.lastWait=waitedAt;
            line.stats.waits++;line.stats.waitMs+=op.stats.replaceMs;
            if(line.continuous)line.worstRecent=Math.max(line.worstRecent,Math.min(1350,(op.lead||0)+op.stats.replaceMs));
            if(op.stats.replaceMs>=100){
                line.stats.longWaits++;
            }
            line.stats.longest=Math.max(line.stats.longest,op.stats.replaceMs);
        }
        if(oldZoom!==line.zoom&&line.continuous){
            line.zoomUntil=now()+1100;
            if(line.canWarm())line.warm();else line.queueWarm(0);
        }else line.queueWarm(0);
        if(op.images.length||op.stats.replaceMs>16)S.report('wait',{trace:op.adopted||op.trace,ms:Math.round(op.stats.replaceMs),
            inputMs:Math.max(0,now()-(S.lastInput||op.start)),gap:line.gapPx,
            lead:op.lead||0,code:oldZoom!==line.zoom?4:op.measured?3:op.adopted?1:op.images.length?2:5});
        else S.report('frame',{trace:op.trace,ms:Math.round(op.stats.replaceMs),gap:line.gapPx},true);
        var moved=!line.relayout&&oldZoom===line.zoom&&Math.abs(previous-line.top)>.000001;
        line.relayout=false;
        line.shown(moved,moved||oldZoom!==line.zoom||oldX!==line.panX);
        if(oldZoom!==line.zoom)rememberZoom(line);
        if(op.tail&&moved&&!line.loading&&!S.panel&&!S.modal)line.move(line.top+op.tail,null,'finger');
    },failed);
};
Ribbon.prototype.saveNow=function(){
    clearTimeout(this.saveTimer);
    if(!this.dirty||R.strip!==this)return;this.dirty=false;
    var op=this.command&&!this.motion?{start:now(),req:{command:this.command},trace:'strip'+(++ticket),stats:{}}:null;
    if(op)this.command=null;
    commit(op,false);
};
Ribbon.prototype.pause=function(keep){
    this.stopTracking();
    if(zoomPending)persistZoom();
    this.cancelFills();
    if(!keep)this.clearWarm();
    else{clearTimeout(this.wake);this.wake=null;this.cancelWarm();}
    this.clearHints();
    this.motion=0;
    this.abort();
    if(this.command){S.ack(this.command,'failed','操作已取消');this.command=null;}
    clearTimeout(this.saveTimer);
    this.target=this.top;this.targetZoom=this.zoom;this.targetX=this.panX;if(this.continuous)this.reflow(this.zoom);
};
Ribbon.prototype.destroy=function(){this.pause();surface.style.transform='';R.temporary=null;this.live=false;this.tiles=[];};
Ribbon.prototype.shift=function(screens,cmd){
    var line=this,start=line.target,y=clamp(start+screens*S.h/(S.w*line.zoom),0,line.max());
    if(Math.abs(y-start)<.00001)return false;
    if(S.prefs.motion){line.move(y,cmd);return true;}
    var begin=now(),token=line.motion=++ticket;
    if(cmd)line.command=cmd;
    function tick(){
        if(!line.live||token!==line.motion)return;
        var u=Math.min(1,(now()-begin)/220);
        if(u===1)line.motion=0;
        line.move(start+(y-start)*(1-Math.pow(1-u,3)));
        if(u<1)frame(tick);
    }
    tick();return true;
};
Ribbon.prototype.scale=function(z,fx,fy){
    // Zooming out (or magnifying above fill) can keep full-detail neighbours.
    // Never carry an under-sized decoded band into a larger base resolution.
    var reuse=this.continuous&&Math.min(1,z)<=Math.min(1,this.zoom);
    if(this.loading)this.pause(reuse);
    else if(reuse)this.cancelWarm();
    else this.clearWarm();
    this.cancelFills();this.manualStop=false;
    var at=this.target+fy/(S.w*this.targetZoom),mx=this.panLimit(z);
    this.motion=0;
    this.targetX=clamp((this.targetX+S.w/2-fx)*z/this.targetZoom+fx-S.w/2,-mx,mx);
    if(this.continuous){
        var p=this.page(at)-1,dy=at-this.points[p];
        this.reflow(z);at=this.points[p]+dy;
        if(reuse){
            var self=this,m=this.margin,dh=1-m[1]-m[3];
            this.reserve.forEach(function(b){
                var start=self.points[b.page-1],scale=self.heights[b.page-1]/dh;
                b.start=start+scale*(b.from-m[1]);b.end=start+scale*(b.to-m[1]);
            });
            this.stats.zoomKept+=this.reserve.length;
        }
        this.zoomUntil=now()+1100;
    }
    this.targetZoom=z;this.move(at-fy/(S.w*z));
};
// Use one live measurement window, never a history or a retry queue.
// Timer polls, pan calls and animation callbacks can stall independently.
Ribbon.prototype.peak=function(key,value){
    if(value>this.stats[key])this.stats[key]=value;
    var w=this.windowStats;
    if(w&&value>(w[key]||0))w[key]=value;
};
Ribbon.prototype.count=function(key){
    this.stats[key]++;
    var w=this.windowStats;
    if(w)w[key]=(w[key]||0)+1;
};
Ribbon.prototype.sampleInput=function(t,cost,fallback){
    if(this.pollAt)this.peak('pollPeak',t-this.pollAt);
    this.pollAt=t;this.peak('inputMs',cost);
    if(fallback)this.count('guardPolls');
};
Ribbon.prototype.sendMotion=function(t){
    var w=this.windowStats;
    this.windowStats=null;
    if(!w||!S.logging||!w.frames)return;
    w.ms=Math.max(0,t-this.windowAt);w.peak=w.panPeak||0;
    w.leadPx=this.leadPixels();w.denied=this.denied;w.brakes=this.brakes;
    w.hits=this.stats.hits;w.misses=this.stats.misses;w.bytes=this.stats.peak;
    w.inflight=this.jobs.length;w.zoom=Math.round(this.zoom*100);
    S.report('scroll',w);
};
Ribbon.prototype.observeFrame=function(t){
    var delta=t-this.frameAt,w=this.windowStats,ready=this.readyForMotion();
    if(delta>0){
        this.count('frameCount');
        if(w&&delta>=w.framePeak)w.dir=this.direction;
        this.peak('framePeak',delta);
        if(delta>=34)this.count('frameLate');
        if(delta>=50&&delta<95){
            this.count('shortFrames');this.peak('shortPeak',delta);
            if(this.frameReady&&ready)this.count('readyShort');
        }
        if(delta>=95){
            this.count('frameStalls');
            if(this.frameReady&&ready){
                this.count('readyStalls');this.peak('readyPeak',delta);
            }
        }
    }
    this.frameReady=ready;this.frameAt=t;
};
Ribbon.prototype.stopTracking=function(){
    var t=now();
    // Release can be observed by the guard before the delayed frame. In
    // that case measure only the portion spent actively scrolling.
    var delay=t-this.frameAt;
    if(this.sampling&&S.logging&&delay>=50&&t-this.statLast<(delay>=95?95:50))this.observeFrame(t);
    this.sampling=null;
    this.statLast=this.pollAt=0;
    this.sendMotion(t);
};
Ribbon.prototype.trackFrames=function(t,source){
    var line=this;
    if(line.windowStats&&line.windowStats.source!==source)line.stopTracking();
    if(!line.windowStats){
        line.windowAt=t;
        line.windowStats={source:source,frames:0,blocked:0,gap:0,framePeak:0,frameLate:0,
            guardPolls:0,frameStalls:0,readyStalls:0,panStalls:0,shortFrames:0,readyShort:0,shortPeak:0};
    }
    var w=line.windowStats;
    w.frames++;if(line.loading)w.blocked++;
    w.gap=Math.max(w.gap,line.gapPx);
    if(line.statLast){
        var step=t-line.statLast;
        line.peak('panPeak',step);
        if(step>=95)line.count('panStalls');
    }
    line.statLast=t;
    if(line.sampling)return;
    if(source!==1&&!line.pollAt)line.pollAt=t;
    line.frameAt=t;line.frameReady=line.readyForMotion();
    line.sampling=sample;
    function sample(){
        if(line.sampling!==sample)return;
        if(!line.live||R.strip!==line||document.hidden||S.panel||S.modal||!S.logging){
            line.stopTracking();return;
        }
        var time=now(),held=S.motionActive&&S.motionActive();
        // A delayed callback can run BEFORE the input callback. Do not
        // classify it as idle just because the last pan was >95 ms ago.
        if(time-line.statLast>=95&&(!held||source===1&&time-line.frameAt<95)){
            line.stopTracking();return;
        }
        line.observeFrame(time);
        if(line.windowStats&&time-line.windowAt>=1200)line.sendMotion(time);
        frame(sample);
    }
    frame(sample);
};
Ribbon.prototype.readyForMotion=function(){
    return !this.blankCount&&!this.loading&&!this.gapPx&&this.tiles.length>0;
};
Ribbon.prototype.pan=function(dx,dy,continuousInput,axisRate){
    var l=this,t=now();
    if(continuousInput&&dy&&l.targetZoom===l.zoom){
        var dir=dy<0?1:-1,elapsed=t-l.demandAt,reversed=dir!==l.direction;
        // A fast frame can be shorter than the touch filter's 8 ms floor.
        // The axis already has a calibrated speed in screens per second.
        var velocity=axisRate||1000*Math.abs(dy)/(l.area.h*clamp(elapsed,8,48));
        l.rate=clamp(reversed||elapsed>300?velocity:l.rate*.72+velocity*.28,0,8);
        if(l.rate<1.6)l.fastSince=0;
        else if(!l.fastSince||elapsed>300||reversed)l.fastSince=t;
        l.demandAt=t;l.direction=dir;
        if(reversed){l.turnUntil=t+850;l.frontUntil=0;}
        if(reversed||elapsed>300){l.manualStop=false;l.queueWarm(0);}
        if(reversed&&l.loading&&l.loading.z===l.zoom&&!l.relayout&&
            (l.target-l.top)*dir<0){l.abort();l.target=l.top;}
    }
    if(continuousInput&&S.logging)l.trackFrames(t,continuousInput==='finger'?1:continuousInput==='axis'?2:3);
    if(continuousInput==='finger'){
        var width=S.w*l.targetZoom,mxFinger=l.panLimit(l.targetZoom);
        l.targetX=clamp(l.targetX+dx,-mxFinger,mxFinger);
        // Reverse immediately and cap the pending gesture to one viewport.
        var from=l.target+(l.loading&&l.loading.tail||0);
        if((from-l.top)*dy>0)from=l.top;
        var span=l.area.h/width;
        dy=clamp(dy,(from-l.top-span)*width,(from-l.top+span)*width);
        l.move(from-dy/width,null,'finger');
        if(S.logging)l.peak('moveMs',now()-t);
        return;
    }
    var mx=l.panLimit(l.targetZoom);
    // Both controller sources already run on the frame clock.
    var sampled=!!continuousInput;
    // Only native long-strip mode still paces movement against a decode.
    if(!l.continuous&&sampled&&dy&&l.jobs.length&&l.tiles.length&&!l.loading&&l.rate>0){
        var first=l.tiles[0],last=l.tiles[l.tiles.length-1];
        var remaining=(dy<0?last.end-l.top:l.top-first.start)*l.area.w*l.zoom-(dy<0?l.area.h:0);
        if(remaining>Math.abs(dy)&&remaining<l.rate*l.area.h*.12){
            var next=l.windowBands()[0],job=next&&S.find(l.jobs,next.id);
            if(job&&t-job.start+remaining*1000/(l.rate*l.area.h)<l.latency){
                dy*=.9+.1*remaining/(l.rate*l.area.h*.12);l.brakes++;
            }
        }
    }
    l.targetX=clamp((sampled?l.panX:l.targetX)+dx,-mx,mx);
    l.move((sampled?l.top:l.target)-dy/(S.w*l.targetZoom),null,!!continuousInput||l.continuous);
    if(sampled&&S.logging)l.peak('moveMs',now()-t);
};
Ribbon.prototype.brake=function(continuing){
    this.stopTracking();
    if(this.motion||this.command||this.targetZoom!==this.zoom||this.relayout)return;
    // A new touch may reuse an in-flight decode. Reversal cancels stale demand.
    if(continuing&&this.loading&&this.loading.finger)return;
    this.abort();this.target=this.top;this.targetX=this.panX;
    this.rate=0;this.demandAt=0;
    this.saveNow();this.queueWarm(0);vision.schedule();
};
// Only a released finger can start this animation. No queued glide across a missing band.
var glideToken=0,releaseFrame=null,releaseTimer=null;
function clearGlide(){
    if(releaseFrame!==null&&window.cancelAnimationFrame)window.cancelAnimationFrame(releaseFrame);
    clearTimeout(releaseTimer);releaseTimer=releaseFrame=null;
}
S.stopGlide=function(){glideToken++;clearGlide();};
S.glide=function(speed){
    var level=prefs().inertia,token=++glideToken,p=R.current,line=R.strip;
    if(!level||line&&line.loading)return;
    var duration=[0,135,260,420][level],start=now(),last=start;
    var velocity=clamp(speed,-2.2,2.2);
    // Keep a single wake-up. Some web views throttle animation callbacks
    // while input and timers continue. Never carry missed time across a pause.
    function schedule(){
        var pending=true;
        function wake(){
            if(!pending||token!==glideToken)return;
            pending=false;clearGlide();tick();
        }
        if(window.requestAnimationFrame&&window.cancelAnimationFrame){
            releaseFrame=window.requestAnimationFrame(wake);
            releaseTimer=setTimeout(wake,24);
        }else releaseTimer=setTimeout(wake,16);
    }
    function tick(){
        if(token!==glideToken||R.current!==p||S.panel||S.modal||S.busy||S.rebinding||R.temporary||document.hidden)return;
        var time=now(),t=clamp((time-start)/duration,0,1),dt=time-last;
        if(dt>120||line&&line.loading)return;
        // Integrate the release curve between frames, including the final partial frame.
        var previous=clamp((last-start)/duration,0,1);
        var distance=velocity*duration*(Math.pow(1-previous,3)-Math.pow(1-t,3))/3;
        last=time;
        var before=line?line.top:R.y;
        pan(0,distance,'finger');
        if(line&&line.loading)return;
        if(t<1&&((line?line.top:R.y)!==before||dt<=0))schedule();
    }
    schedule();
};

var controls=[],cursor=0,drag=false,barValue=0,barChanged=false;
var cropEdit=null;
function abandonView(){
    if(!view)return;
    view.serial++;
    if(R.batch&&R.batch.req.trial)cancel('superseded');
    R.current=view.original;R.current.prefs=view.originalPrefs;
    if(R.strip)R.strip.dirty=false;
    view=null;shade.classList.remove('tryView');
}
function closePanel(){
    if(S.placeNotice)S.placeNotice();
    var previous=S.panel;
    if(cropEdit)cropEdit.finish();
    clearTimeout(panelTimer);stopDrag();if(unbindBar)unbindBar();barChanged=false;
    S.panel='';panel.hidden=shade.hidden=true;leaveFailed.hidden=!(R.issue||R.strip&&R.strip.problem);S.clear(panel);controls=[];number();S.covers();
    if(previous==='settings')S.preferences.closed();else if(S.preferences)S.preferences.display();
    if(previous==='crop'&&S.afterCrop){var back=S.afterCrop;S.afterCrop=null;setTimeout(back,0);}
    if(previous&&R.current&&!S.rebinding){vision.schedule();if(R.strip)R.strip.queueWarm(0);}
}
function focus(index){
    if(!controls.length)return;
    cursor=clamp(index,0,controls.length-1);
    var b=controls[cursor];S.choose(b,panel);
    if(S.panel==='directory')S.reveal(b,b.parentNode,false);
    else if(panel.classList.contains('drawer'))S.reveal(b,panel,true);
    S.covers();arm();
}
function add(parent,label,run,cls){
    var b=button(parent,label,run,cls);controls.push(b);return b;
}
function arm(){
    clearTimeout(panelTimer);
    if(S.panel!=='tools'||drag||barChanged)return;
    var delay=[5000,3000,8000,0][prefs().toolbar];
    if(delay)panelTimer=setTimeout(closePanel,delay);
}
function begin(kind,cls){
    closePanel();
    if(S.interrupt)S.interrupt('menu');vision.stop();vision.clearMap();
    leaveFailed.hidden=true;S.panel=kind;panel.className=cls;panel.hidden=shade.hidden=false;
    shade.onclick=closePanel;cursor=0;number();if(S.preferences)S.preferences.display();
}
function locationOf(p){
    return {vol:p.vol,stamp:p.stamp,book:p.book,edition:p.edition,page:p.page,image:p.image||'',y:p.y||0};
}
function matches(loc,p){
    return loc&&p&&loc.book===p.book&&loc.edition===p.edition&&loc.vol===p.vol&&loc.stamp===p.stamp;
}
function atLocation(loc,p){
    return matches(loc,p)&&loc.page===p.page&&Math.abs((loc.y||0)-(p.y||0))<.00001;
}
function returnJump(){
    var p=R.current,target=R.returnPoint;
    if(R.temporary||R.conflict||S.modal||R.batch||!matches(target,p)||!item()||target.stamp!==item().vol.stamp)return;
    if(atLocation(target,p)){closePanel();return;}
    open(S.extend({why:'return'},target));
}
function jumpReceipt(op,p){
    if(!op||p!==R.current)return;
    if(op.req.why==='return'){R.returnPoint=null;S.toast('已返回第 '+p.page+' 页');return;}
    var origin=op.origin;
    if(!matches(origin,p)||atLocation(origin,p))return;
    R.returnPoint=origin;
    if(!S.panel&&!S.modal)S.toast('已跳至第 '+p.page+' 页',4200,'返回第 '+origin.page+' 页',returnJump);
}
function stripMode(){return R.strip&&!R.strip.continuous;}
function scrub(value,selecting){
    var bar=$('scrub');if(!bar)return;
    var total=R.current.total,strip=stripMode();
    var t=strip?clamp(value,0,1):total>1?clamp((value-1)/(total-1),0,1):0;
    barValue=strip?t:1+Math.round(t*(total-1));
    var y=strip?t*R.strip.max():0,page=strip?R.strip.page(y):barValue;
    var fraction=strip?Math.round(100*(y-R.strip.points[page-1])/R.strip.heights[page-1]):0;
    var caption=(strip?'图 ':'')+page+' / '+total+(strip?' · '+fraction+'%':'');
    var fine=drag&&drag.fine?'精细调整  ·  ':'';
    var percent=t*100+'%';
    $('track').firstChild.style.width=percent;
    $('thumb').style.left=percent;
    $('barPage').textContent=caption;
    bar.setAttribute('aria-valuenow',strip?Math.round(t*100):page);
    bar.setAttribute('aria-valuetext',caption);
    $('targetPage').hidden=!selecting;
    if(!selecting)return;
    barChanged=true;clearTimeout(panelTimer);
    $('targetPage').textContent=fine+caption;
}
function jumpBar(){
    if(!barChanged){closePanel();return;}
    var p=R.current,req={vol:p.vol,page:barValue,why:'jump'};
    if(stripMode()){
        var l=R.strip,y=l.max()*barValue;
        req.page=l.page(y);req.y=clamp((y-l.points[req.page-1])/l.heights[req.page-1],0,1);
        req.image=p.images[req.page-1];
    }
    if(S.busy||R.saving||R.retrySave||R.unsent||R.conflict||!S.online||S.rebinding||S.blocked){
        S.toast('请等当前页确认后重试');return;
    }
    closePanel();
    if(p.page===req.page&&Math.abs((req.y||0)-p.y)<=.00001){return;}
    open(req);
}
var unbindBar;
function stopDrag(){
    var d=drag;drag=null;
    if(d&&d.type==='pointer'&&d.bar.releasePointerCapture){
        try{if(d.bar.hasPointerCapture(d.id))d.bar.releasePointerCapture(d.id);}catch(ignore){}
    }
}
function cancelScrub(reason){
    if(S.panel==='tools'&&(drag||barChanged)){
        closePanel();
    }
}
function bindBar(bar){
    var hooks=[];
    function hook(node,name,fn){
        node.addEventListener(name,fn,{passive:false,capture:true});
        hooks.push(function(){node.removeEventListener(name,fn,true);});
    }
    unbindBar=function(){hooks.forEach(function(f){f();});unbindBar=null;};
    function consume(e){if(e.cancelable)e.preventDefault();e.stopPropagation();}
    function source(e){return e.type.indexOf('touch')===0?'touch':e.type.indexOf('mouse')===0?'mouse':e.type==='click'?'click':'pointer';}
    function point(e){
        if(e.changedTouches){
            var list=e.changedTouches.length?e.changedTouches:e.touches;
            for(var i=0;i<list.length;i++)if(list[i].identifier===drag.id)return S.point(list[i]);
            return null;
        }
        if(e.pointerId!==undefined&&source(e)==='pointer'&&e.pointerId!==drag.id)return null;
        return S.point(e);
    }
    function track(pt){
        var d=drag,r=d.rail;
        if(!pt||!isFinite(pt.x)||!isFinite(pt.y)||d.area!==S.area)return false;
        var lift=d.y-pt.y,threshold=clamp(S.h*.093,34,78);
        var next=d.fine?lift>threshold*.56:lift>=threshold;
        if(next!==d.fine){
            d.fine=next;d.relative=true;d.x=pt.x;d.start=d.k;
        }
        var k=d.relative?d.start+(pt.x-d.x)/(r.width*(d.fine?4:1)):(pt.x-r.left)/r.width;
        if(pt.x<=r.left||pt.x>=r.right)k=pt.x<=r.left?0:1;
        d.k=clamp(k,0,1);
        scrub(stripMode()?d.k:1+d.k*(R.current.total-1),true);
        return true;
    }
    function down(e){
        if(e.button>0||S.panel!=='tools'||S.modal||!R.current)return;
        consume(e);
        if(drag||e.isPrimary===false||e.touches&&e.touches.length!==1)return;
        var t=e.touches?e.touches[0]:e,pt=S.point(t),r=S.rect($('track'));
        if(!(r.width>0&&R.current.total>0))return;
        var type=source(e);
        drag={bar:bar,type:type,rail:r,area:S.area,id:e.touches?t.identifier:e.pointerId,y:pt.y,x:pt.x,k:0,fine:false};
        if(type==='pointer'&&bar.setPointerCapture)try{bar.setPointerCapture(drag.id);}catch(ignore){}
        focus(0);if(!track(pt))cancelScrub('轨道无效');
    }
    function move(e){
        if(!drag||source(e)!==drag.type)return;
        if(e.touches&&e.touches.length>1){cancelScrub('第二指');return;}
        var pt=point(e);if(!pt)return;
        consume(e);if(!track(pt))cancelScrub('轨道失效');
    }
    function up(e){
        if(!drag||source(e)!==drag.type)return;
        var pt=point(e);
        if(!pt){if(e.changedTouches&&!e.touches.length)cancelScrub('触点中断');return;}
        consume(e);
        if(!track(pt)){cancelScrub('轨道失效');return;}
        stopDrag();jumpBar();
    }
    function outside(e){
        if(!drag)return;
        if(e.touches&&e.touches.length>1||source(e)==='pointer'&&(e.isPrimary===false||drag.type==='pointer'&&e.pointerId!==drag.id)){
            consume(e);cancelScrub('第二指');
        }else if(source(e)!==drag.type){consume(e);}
    }
    function cancelEvent(e){
        if(drag&&drag.type===source(e)&&(e.pointerId===undefined||drag.id===e.pointerId))cancelScrub('事件中断');
    }
    ['pointerdown','touchstart','mousedown'].forEach(function(k){hook(document,k,outside);hook(bar,k,down);});
    ['pointermove','touchmove','mousemove'].forEach(function(k){hook(window,k,move);});
    ['pointerup','touchend','mouseup'].forEach(function(k){hook(window,k,up);});
    hook(window,'touchcancel',cancelEvent);hook(window,'pointercancel',cancelEvent);
    hook(bar,'lostpointercapture',cancelEvent);
    hook(window,'blur',function(){cancelScrub('失焦');});
    hook(window,'resize',cancelScrub);hook(document,'visibilitychange',cancelScrub);
    bar.onclick=function(e){
        consume(e);
        if(drag||S.panel!=='tools'||$('scrub')!==bar)return;
        down(e);up(e);
    };
}
var icons={
    '返回书架':'M4 20V4h4v16zM11 4v16M15 5l4-1 3 15-4 1z',
    '目录':'M4 6h1m4 0h11M4 12h1m4 0h11M4 18h1m4 0h11',
    '书签':'M6 21V4a1 1 0 0 1 1-1h10a1 1 0 0 1 1 1v17l-6-4z',
    '视图':'M3 5h18v14H3zM12 5v14',
    '设置':'M3 7h4m4 0h10M3 17h10m4 0h4M7 7a2 2 0 1 0 4 0a2 2 0 1 0-4 0M13 17a2 2 0 1 0 4 0a2 2 0 1 0-4 0',
    '收起':'M5 9l7 7 7-7','返回上次位置':'M9 5l-6 6 6 6M3 11h12a6 6 0 0 1 6 6v2'
};
function tool(row,name,fn,cls){
    var b=add(row,name,fn,cls),ns='http://www.w3.org/2000/svg';
    var svg=document.createElementNS(ns,'svg'),path=document.createElementNS(ns,'path');
    svg.setAttribute('viewBox','0 0 24 24');svg.setAttribute('aria-hidden','true');
    path.setAttribute('d',icons[name]);svg.appendChild(path);b.insertBefore(svg,b.firstChild);
    return b;
}
function backTools(id){
    closePanel();toolbar();
    var idx=controls.indexOf($(id));if(idx>=0)focus(idx);
}
function toolbar(){
    if(!R.current||view)return;
    if(S.panel==='tools'){closePanel();return;}
    begin('tools','bottom readerTools'+(S.w<780?' compactTools':''));
    if(R.returnPoint&&$('toast').querySelector('button')&&$('toast').textContent.indexOf('已跳至')===0)$('toast').hidden=true;
    var info=el('div',panel,'line'),row=item();if(!row){closePanel();S.toast('卷册已移除');return;}
    el('b',info,'',row.book.title+'   ·   '+row.vol.caption);
    var pageKey=button(info,'',keypad);pageKey.id='barPage';pageKey.title='输入页码';
    var bar=el('div',panel);bar.id='scrub';bar.setAttribute('role','slider');bar.setAttribute('aria-label','卷内跳转');
    bar.setAttribute('aria-valuemin',stripMode()?0:1);bar.setAttribute('aria-valuemax',stripMode()?100:R.current.total);
    var track=el('div',bar);track.id='track';el('i',track);el('span',track).id='thumb';
    controls.push(bar);
    el('strong',panel).id='targetPage';
    scrub(stripMode()?R.strip.top/Math.max(.000001,R.strip.max()):R.current.page,false);
    bindBar(bar);
    var actions=el('div',panel,'operations');
    tool(actions,'返回书架',function(){exit(false);});
    tool(actions,'目录',directory);tool(actions,'书签',marks);
    tool(actions,'视图',openView).id='viewKey';
    var cluster=el('div',actions,'zoomGroup');
    add(cluster,'−',function(){zoomStep(-1);arm();});
    var restore=add(cluster,Math.round(R.zoom*100)+'%',function(){resetZoom();closePanel();});
    restore.id='zoomValue';restore.setAttribute('aria-label','复位缩放');
    add(cluster,'＋',function(){zoomStep(1);arm();});
    tool(actions,'设置',function(){settings(true);});
    var foot=el('div',panel,'toolFoot');
    var labels=S.labels||{};
    var confirm=labels.ok&&labels.ok!=='点按'?labels.ok+' 确认':'松手跳页';
    el('small',foot,'','上移精调  ·  '+confirm+'  ·  '+(labels.back||'返回')+' 取消');
    if(matches(R.returnPoint,R.current)&&!atLocation(R.returnPoint,R.current))
        tool(foot,'返回上次位置',returnJump,'undo');
    tool(foot,'收起',closePanel);controls.push(pageKey);
    focus(1);
}
function keypad(){
    begin('digits','bottom digits');
    var p=R.current,total=p.total,strip=stripMode(),raw='',locked=false;
    var info=el('div',panel,'line');
    el('b',info,'',strip?'跳到第几张':'跳到第几页');
    el('span',info,'','当前 '+p.page+' / '+total);
    var field=el('strong',panel,'digitValue'),grid=el('div',panel,'digitGrid');
    function show(){
        var ok=raw.length>0&&raw.length<=String(total).length&&+raw>0&&+raw<=total;
        field.textContent=(raw||'输入数字')+'　'+(ok?'':'范围 1 – '+total);
        field.classList.toggle('invalid',!!raw&&!ok);
        go.disabled=!ok;
    }
    function input(v){
        if(locked||S.panel!=='digits')return;
        if(v==='清空')raw='';
        else if(v==='删除')raw=raw.slice(0,-1);
        else if(raw.length<=String(total).length)raw=(raw+v).replace(/^0+(?=\d)/,'');
        show();
    }
    '1 2 3 4 5 6 7 8 9 清空 0 删除'.split(' ').forEach(function(n){
        add(grid,n,function(){input(n);});
    });
    var row=el('div',panel,'digitFoot');
    shade.onclick=function(){backTools('barPage');};
    add(row,'取消',shade.onclick);
    var go=add(row,'跳转',function(){
        if(locked||go.disabled||S.panel!=='digits'||p!==R.current)return;
        locked=true;barChanged=true;barValue=+raw;
        if(strip)barValue=clamp(R.strip.points[+raw-1]/Math.max(.000001,R.strip.max()),0,1);
        jumpBar();
        if(S.panel==='digits')locked=false;
    },'primary');
    show();focus(0);
}
var view=null,viewKeys=['layout','rotation','fit','paper'];
var viewOptions={
    layout:['自动','单页','双页','横屏单页','上下连读'],
    rotation:['正常','顺时针 90°','逆时针 90°'],
    fit:['自动','完整显示','适高','适宽'],
    paper:['纯黑','深灰','中灰','浅灰','白色','暖色']
};
S.paperColor=function(i){return ['#000000','#252627','#555555','#d6d6d6','#ffffff','#e8dfca'][i]||'#000000';};
S.paintPaper=function(){
    paper.style.backgroundColor=S.paperColor(prefs().paper);
    paper.style.setProperty('--paper',paper.style.backgroundColor);
    paper.style.setProperty('--bandTint',['#101112','#303132','#606060','#cbcbcb','#f2f2f2','#dcd3be'][prefs().paper]||'#101112');
};
S.swatch=function(b,n){
    var dot=el('i',null,'paperChip');dot.style.backgroundColor=S.paperColor(n);
    dot.setAttribute('aria-hidden','true');b.insertBefore(dot,b.firstChild);
};
function openView(){
    if(S.busy||R.saving||R.unsent||R.retrySave||!S.online||S.blocked){S.toast('请等当前页同步后再试');return;}
    begin('view','bottom viewSheet');shade.classList.add('tryView');
    var p=R.current,l=R.strip,anchor=l?l.page(l.top)-1:0;
    view={original:p,originalPrefs:p.prefs,values:{},custom:S.extend({},item().book.prefs),changes:{},
        version:S.view.preferenceVersion,zoom:R.zoom,rel:relativePosition(),x:R.x,y:R.y,
        line:l?{index:anchor,portion:(l.top-l.points[anchor])/l.heights[anchor],x:l.panX,auto:l.auto}:null,
        pointer:'layout',serial:0,rows:[]};
    viewKeys.forEach(function(k){view.values[k]=p.prefs[k];});
    shade.onclick=function(){restoreView();};
    drawView();
}
// Compute columns from the panel's unrotated content width and the
// actual text metrics. A rotated bounding rect swaps those dimensions.
function arrangeChoices(group,buttons,paper){
    var available=group.clientWidth,min=1;
    if(paper){
        // All six names stay on a single line including at 90 degrees.
        // Only the colour row needs compact type on very narrow screens.
        var em=parseFloat(window.getComputedStyle(group).fontSize)||16;
        var room=available/buttons.length-5;
        group.style.fontSize=Math.min(em,Math.max(9,Math.floor(room/3.85)))+'px';
        return;
    }
    buttons.forEach(function(b){min=Math.max(min,b.offsetWidth+3,b.scrollWidth+3);});
    var cols=Math.max(1,Math.min(buttons.length,Math.floor((available-8)/(min+8))));
    if(cols===4&&buttons.length===5)cols=3;
    buttons.forEach(function(b){
        b.style.flex='1 0 '+Math.max(1,Math.floor((available-2)/cols)-8)+'px';
    });
}
function drawView(){
    var v=view;if(!v||S.panel!=='view')return;
    var pos=panel.scrollTop,strip=v.original.strip&&!v.original.continuous;
    S.clear(panel);controls=[];v.rows=[];
    var em=parseFloat(window.getComputedStyle(panel).fontSize)||16;
    panel.classList.toggle('tight',S.w<520||panel.clientWidth<em*32);
    function choice(row,key,text,fn,cls){
        var b=add(row,text,fn,cls);b.setAttribute('data-choice',key);
        v.rows[v.rows.length-1].push(b);return b;
    }
    var selected;
    viewKeys.forEach(function(k,i){
        if(k==='layout'&&strip||k==='fit'&&(strip||v.values.layout>=3))return;
        var row=el('div',panel,'viewRow');v.rows.push([]);
        var head=el('b',row,'',['排列','旋转','大小','背景'][i]);
        var local=k in v.changes?v.changes[k]!==null:v.custom[k]!==undefined;
        el('small',head,'',local?'本书':'跟随默认');
        var list=viewOptions[k],group=el('div',row,'viewChoices');
        group.setAttribute('data-group',k);
        (k==='fit'?[0,1,3,2]:list.map(function(_,n){return n;})).forEach(function(n){
            if(k==='layout'&&n===2&&(item().vol.joined||v.originalPrefs.spread===1))return;
            var key=k+'-'+n,active=v.values[k]===n;
            var b=choice(group,key,list[n],function(){
                if(v!==view||v.lock||v.needsRestore||v.values[k]===n)return;
                v.pointer=key;v.values[k]=n;
                if(n===v.originalPrefs[k])delete v.changes[k];else v.changes[k]=n;
                if(k==='paper'){
                    R.current.prefs=S.extend(S.extend({},prefs()),{paper:n});
                    S.paintPaper();drawView();
                }else previewView();
            },active?'chosen':'');
            b.setAttribute('aria-pressed',String(active));
            if(k==='paper')S.swatch(b,n);
            if(v.pointer===key||v.pointer===k&&active)selected=b;
        });
        arrangeChoices(group,v.rows[v.rows.length-1],k==='paper');
    });
    var footer=el('div',panel,'viewRow viewButtons');v.rows.push([]);
    el('strong',footer,'',v.lock?'正在提交':v.loading?'正在试看':'本书视图');
    var reset=choice(footer,'default','跟随默认',function(){
        if(v.lock||v.needsRestore)return;
        v.pointer='default';
        viewKeys.forEach(function(k){
            if(strip&&(k==='fit'||k==='layout'))return;
            v.values[k]=S.prefs[k];
            if(v.custom[k]!==undefined)v.changes[k]=null;else delete v.changes[k];
        });previewView();
    });
    if(v.pointer==='default')selected=reset;
    choice(footer,'cancel','取消',function(){restoreView();});
    choice(footer,'save','完成',saveView,'primary').disabled=!!(v.lock||v.loading||v.needsRestore);
    // Controller up/down follows the actual wrapped rows.
    var visual=[];
    v.rows.forEach(function(items){
        var y=-1;
        items.forEach(function(b){
            if(b.offsetTop!==y){visual.push([]);y=b.offsetTop;}
            visual[visual.length-1].push(b);
        });
    });
    v.rows=visual;
    panel.scrollLeft=0;panel.scrollTop=pos;
    focus(Math.max(0,controls.indexOf(selected)));S.reveal(controls[cursor],panel,true);
}
function viewAction(a){
    if(!view||view.lock)return;
    if(/^(prev|back|menu)$/.test(a)){restoreView();return;}
    if(a==='ok'||a==='next'){controls[cursor].click();return;}
    var rows=view.rows,row=0,col=-1;
    while(row<rows.length&&(col=rows[row].indexOf(controls[cursor]))<0)row++;
    if(row===rows.length)return;
    if(a==='up'||a==='down')row=clamp(row+(a==='up'?-1:1),0,rows.length-1);
    else col+=a==='left'||a==='out'?-1:1;
    var b=rows[row][clamp(col,0,rows[row].length-1)];
    focus(controls.indexOf(b));S.reveal(b,panel,true);
}
function trial(v,restore){
    var p=v.original,values=restore?v.originalPrefs:v.values;
    var token=++v.serial;
    if(R.batch)cancel('superseded');
    v.loading=true;drawView();
    open({vol:p.vol,page:p.page,image:p.image,y:p.y,why:'view',refresh:true,trial:v,
        restore:restore,values:S.extend({},values),settings:function(ok){
            if(view!==v||token!==v.serial)return;
            v.loading=false;
            if(!ok){
                if(restore){
                    v.lock=false;v.needsRestore=true;drawView();leaveFailed.hidden=false;
                    S.toast('原视图暂时无法加载，设置未保存',0,'重试',function(){restoreView();});
                }else restoreView('试看失败，设置未保存');
                return;
            }
            if(restore){endView(v.notice);return;}
            R.current.prefs.paper=v.values.paper;S.paintPaper();drawView();
        }});
}
function previewView(){
    var v=view;
    var want=v.values,match=['layout','rotation','fit'].every(function(k){return want[k]===prefs()[k];});
    if(match){
        v.serial++;if(R.batch)cancel('superseded');
        v.loading=false;R.current.prefs=S.extend(S.extend({},prefs()),{paper:want.paper});
        S.paintPaper();drawView();return;
    }
    trial(v,false);
}
function endView(message){
    var v=view;view=null;shade.classList.remove('tryView');
    if(!v)return;
    if(v.quiet)closePanel();else backTools('viewKey');
    if(message)S.toast(message,3300);
}
function restoreView(message,quiet){
    var v=view;if(!v||v.lock)return;
    v.notice=message;v.quiet=quiet;v.serial++;
    if(R.batch)cancel('superseded');
    if(R.current===v.original&&!v.needsRestore){
        R.current.prefs=v.originalPrefs;S.paintPaper();endView(message);return;
    }
    v.lock=true;trial(v,true);
}
function saveView(){
    var v=view;if(!v||v.lock||v.loading||v.needsRestore)return;
    if(!Object.keys(v.changes).length){restoreView();return;}
    var p=v.original,fields={},inherit=[];
    Object.keys(v.changes).forEach(function(k){
        if(v.changes[k]===null)inherit.push(k);else fields[k]=v.changes[k];
    });
    v.lock=true;drawView();
    call('applyView',{vol:p.vol,stamp:p.stamp,origin:p.seq,seq:R.current.seq,version:v.version,
            fields:fields,inherit:inherit},function(data){
        if(view!==v)return;
        S.view.preferenceVersion=data.version;item().book.prefs=data.custom;
        R.current.prefs=data.prefs;S.paintPaper();
        if(p.seq!==R.current.seq)commit(null,true);
        endView('本书视图已保存');
    },function(reason,code){
        if(view!==v)return;
        v.lock=false;
        restoreView(code===409?'设置已变化，本次未保存，请重新核对':'未收到保存确认，请核对设置',true);
        S.sync(function(){if(!view&&R.current&&S.item()){
            var actual=S.effective(R.current.book);
            if(['layout','fit','rotation'].some(function(k){return prefs()[k]!==actual[k];}))redraw(false);
            else{R.current.prefs=actual;S.paintPaper();}
        }});
    });
}
S.interruptView=function(reason){
    if((drag||barChanged)&&/^(hidden|controller|disconnect|dialog|blur)$/.test(reason))cancelScrub('操作中断');
    if(S.panel==='digits'&&/^(hidden|controller|disconnect|dialog|blur)$/.test(reason))closePanel();
    if(view&&/^(blur|hidden|controller|disconnect|dialog)$/.test(reason))restoreView('试看已取消',true);
};
function directory(){
    if(!item())return;
    begin('directory','bottom directory');
    var i=item(),line=el('div',panel,'line');
    el('b',line,'',i.book.title+'  ·  '+i.edition.name);
    button(line,'关闭',closePanel);
    var rail=S.rail(panel,i.edition,i.index,function(n){
        var v=i.edition.volumes[n];closePanel();
        function go(){open({vol:v.id,page:0,why:'directory'});}
        if(v.duplicate||v.gap)S.popup('请核对卷册',(v.duplicate?'卷号重复':'前方缺卷')+'\n'+v.name,[['打开本卷',go],['取消',function(){}]]);
        else go();
    });
    controls=Array.prototype.slice.call(rail.children);focus(i.index);
}
function marks(){
    if(!item())return;
    begin('marks','drawer');
    var i=item(),line=el('div',panel,'line'),marked=false;
    el('h2',line,'','书签');button(line,'关闭',closePanel);
    var matching=i.book.marks.filter(function(m){return m.edition===i.edition.id;});
    matching.forEach(function(m){
        if(m.vol===R.current.vol&&m.page===R.current.page&&Math.abs(m.y-R.current.y)<.0005)marked=true;
    });
    add(panel,marked?'取消当前书签':'添加当前书签',function(){mark();},'primary');
    if(!matching.length)el('p',panel,'','本版本尚无书签');
    matching.forEach(function(m){
        var x=S.volumes[m.vol];
        var cell=add(panel,'',function(){open({vol:m.vol,page:m.page,y:m.y,image:m.image,why:'bookmark'});},'markRow');
        coverPage(cell,m);
        var title=el('div',cell,'',m.missing?'原卷或图片待定位':x?x.vol.caption+'  ·  '+m.page+' 页':'原卷不可用');
        if(m.note)el('small',title,'',m.note);
    });
    panel.onscroll=S.covers;panel.scrollTop=0;focus(0);
}
function coverPage(cell,m){if(S.volumes[m.vol]&&!m.missing)S.cover(cell,m.vol,'第 '+m.page+' 页',m.page);}
// Crop editing only changes the rectangles drawn from this decoded group.
// Dismissing restores both rectangles and the exact zoom/pan snapshot.
function editCrop(manual){
    if(!R.current||R.strip||R.batch)return;
    begin('crop','bottom trimmer');vision.reset();
    var position=R.current,book=position.book,original={zoom:R.zoom,x:R.x,y:R.y};
    var panes=Array.prototype.slice.call(surface.firstChild.children),old=panes.map(function(p){return p._crop;});
    var fields={},edges=['left','top','right','bottom'],names=['左','上','右','下'],buttons=[],writing=false;
    ['crop'].concat(edges).forEach(function(key){fields[key]=position.prefs[key];});
    if(manual)fields.crop=2;
    R.zoom=1;R.x=R.y=0;
    shade.style.background='transparent';surface.style.transformOrigin='50% 0';surface.style.transform='scale(.775)';
    var heading=el('div',panel,'line');
    el('b',heading,'','本书白边预览');el('small',heading,'','左右选择   ·   上下微调   ·   返回取消');
    var row=el('div',panel,'operations');
    function update(){
        buttons.forEach(function(b,n){b.textContent=names[n]+' '+fields[edges[n]]+'%';});
        mode.textContent=['保留','自动','手动'][fields.crop];
        panes.forEach(function(p){p._crop=crop(p.firstChild,fields);});transform();
    }
    function change(i,d){
        if(writing)return;
        if(i===0)fields.crop=(fields.crop+d+3)%3;
        else if(i<=4){
            var key=edges[i-1];fields.crop=2;
            fields[key]=clamp(fields[key]+d,0,25);
        }
        update();
    }
    var mode=add(row,'',function(){change(0,1);});
    edges.forEach(function(key,n){
        buttons.push(add(row,'',function(){focus(n+1);change(n+1,fields[key]===25?-25:1);}));
    });
    add(row,'−',function(){change(cursor>=1&&cursor<=4?cursor:1,-1);});
    add(row,'重置',function(){if(writing)return;fields.crop=0;edges.forEach(function(k){fields[k]=0;});update();});
    add(row,'取消',closePanel);
    add(row,'应用',function(){
        if(writing)return;writing=true;
        var save=cropEdit;
        call('prefs',{book:book,fields:fields,version:S.view.preferenceVersion},function(actual){
            S.view.preferenceVersion=actual.version;delete actual.version;
            var b=S.byId(book);if(b)S.extend(b.prefs,fields);
            if(cropEdit===save)closePanel();
            if(R.current===position){
                position.prefs=actual;
                panes.forEach(function(p){p._crop=crop(p.firstChild,actual);});transform();
                S.toast('已应用本书裁剪');
            }
        },function(msg){writing=false;S.toast(msg);});
    },'primary');
    cropEdit={adjust:change,finish:function(){
        cropEdit=null;shade.style.background='';surface.style.transform=surface.style.transformOrigin='';
        if(R.current===position){
            panes.forEach(function(p,n){p._crop=old[n];});
            R.x=original.x;R.y=original.y;R.zoom=original.zoom;transform();
        }
    }};
    update();focus(0);
}
function settings(read,global){S.preferences.open(read,global);}
S.settingsPanel=function(){begin('settings','preferences');stopFlight(false);S.dropCovers();};
S.editCrop=editCrop;
function panelAction(action){
    if(S.panel==='settings')return S.preferences.key(action);
    if(!S.panel)return false;
    if(S.panel==='view'){viewAction(action);return true;}
    if(S.panel==='digits'){
        if(/^(prev|back|menu)$/.test(action)){backTools('barPage');return true;}
        if(action==='ok'||action==='next')controls[cursor].click();
        else focus(cursor+({left:-1,right:1,up:-3,down:3}[action]||0));
        return true;
    }
    arm();
    if(action==='prev'||action==='back'||action==='menu'){
        if(barChanged){cancelScrub('返回');return true;}
        closePanel();return true;
    }
    if(drag)return true;
    if(action==='ok'||action==='next'){
        if(S.panel==='tools'&&cursor===0)jumpBar();
        else if(controls[cursor])controls[cursor].click();
        return true;
    }
    if(S.panel==='crop'){
        if(action==='up'||action==='down')cropEdit.adjust(cursor,action==='up'?1:-1);
        else focus(cursor+(/left|out/.test(action)?-1:1));
    }else if(S.panel==='tools'){
        if(action==='up')focus(cursor===0&&!barChanged?controls.length-1:0);
        else if(action==='down'){if(!barChanged)focus(cursor===controls.length-1?0:1);}
        else if(cursor===0){
            var step=action==='left'||action==='out'?-1:1;
            if(stripMode()){
                var l=R.strip,n=clamp(l.page(l.max()*barValue)-1+step,0,R.current.total-1);
                scrub(l.points[n]/Math.max(.000001,l.max()),true);
            }else scrub(barValue+step,true);
        }else focus(Math.max(1,cursor+(action==='left'?-1:1)));
    }else if(S.panel==='settings'&&(action==='left'||action==='right')&&controls[cursor].adjust)
        controls[cursor].adjust(action==='left'?-1:1);
    else focus(cursor+(/left|up|out/.test(action)?-1:1)*(/in|out/.test(action)?5:1));
    return true;
}
S.extend(S,{open:open,exit:exit,retry:retry,turn:turn,physical:physical,zoom:zoom,zoomStep:zoomStep,pan:pan,
    hold:vision.hold,resetZoom:resetZoom,redraw:redraw,dual:dual,mark:mark,resize:resize,toolbar:toolbar,closePanel:closePanel,
    directory:directory,marks:marks,settings:settings,panelAction:panelAction,conflict:conflict,retryPosition:retryPosition,
    rememberTurn:rememberTurn,resumeTurn:resumeTurn,boundary:boundary,cancel:cancel,item:item,getPrefs:prefs,number:number,detach:detach,attached:attached});
S.closeReadingWindow=function(){
    var reviewed=auditExit();
    S.stopGlide();stopHint(hintOwner);R.returnPoint=null;cancel('pagehide');stopDrag();if(unbindBar)unbindBar();clearTimeout(panelTimer);clearTimeout(numberTimer);vision.reset();
    stopFlight(false);
    if(R.strip)R.strip.destroy();dispose(surface.firstChild);
    R.strip=R.current=R.queue=R.retrySave=R.manualReceipt=R.waiting=R.conflict=null;
    view=failed=null;controls=[];S.cacheReport(true);
    return reviewed();
};
}(window.Shelf));
