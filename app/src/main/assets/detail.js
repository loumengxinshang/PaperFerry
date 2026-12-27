/* Visible detail and temporary controls. They own no page-turn or progress tickets. */
(function(S){
'use strict';
if(!S)return;
var $=S.$,clamp=S.clamp,map=$('map'),lens=$('lens'),fine=$('fine');
var serial=0,job=null,delay,fade,hide,paint=0;
function bounds(x,y,w,h){return {x:x,y:y,w:w,h:h};}
function place(element,b){
    var style=element.style;
    style.left=b.x+'px';style.top=b.y+'px';style.width=b.w+'px';style.height=b.h+'px';
}
function pageBounds(){
    var r=S.reader;
    if(!r.strip)return r.box;
    var t=r.strip,w=S.w*t.zoom;
    return bounds((S.w-w)/2+t.panX,-t.visualTop()*w,w,t.points[t.points.length-1]*w);
}
function clearMap(){
    clearTimeout(fade);clearTimeout(hide);map.hidden=true;map.style.opacity='0';
}
var mapTick=0;
function showMap(){
    // Keep the image transform at input speed. The overview changes by
    // fractions of a pixel and does not need a layout update every frame.
    var time=Date.now();
    if(!map.hidden&&time-mapTick<65)return;
    if(!S.reading||S.panel||S.getPrefs().minimap){
        if(!map.hidden)clearMap();
        return;
    }
    mapTick=time;
    var p=pageBounds();
    if(!p){clearMap();return;}
    var scale=Math.min(S.w*.15/p.w,S.h*.22/p.h,155/p.w,162/p.h);
    var w=Math.max(14,Math.round(p.w*scale)),h=Math.max(12,Math.round(p.h*scale));
    if(map.style.width!==w+'px')map.style.width=w+'px';
    if(map.style.height!==h+'px')map.style.height=h+'px';
    var width=Math.min(w,Math.max(3,w*S.w/p.w)),height=Math.min(h,Math.max(3,h*S.h/p.h));
    // Keep sub-pixel geometry on the overview, but only move its marker.
    var marker=map.firstChild.style;
    if(marker.width!==width+'px')marker.width=width+'px';
    if(marker.height!==height+'px')marker.height=height+'px';
    marker.transform='translate('+clamp(-p.x/p.w*w,0,w-width)+'px,'+clamp(-p.y/p.h*h,0,h-height)+'px)';
    clearTimeout(fade);clearTimeout(hide);
    map.hidden=false;map.style.opacity='1';
    fade=setTimeout(function(){
        map.style.opacity='0';hide=setTimeout(clearMap,S.prefs.motion?0:200);
    },1000);
}
function sourcePieces(){
    var sheet=$('surface').firstChild;
    if(!sheet)return [];
    var list=[];
    for(var i=0;i<sheet.children.length;i++){
        var block=sheet.children[i],img=S.reader.strip?block:block.firstChild;
        if(img&&!img._blank&&img._piece)list.push(img._piece);
    }
    return list;
}
function clearLayer(){
    while(fine.firstChild)S.release(fine.firstChild);
}
function stop(){
    serial++;clearTimeout(delay);delay=null;
    if(!job)return;
    clearTimeout(job.timer);
    job.rows.forEach(function(row){if(row.next)S.release(row.next);});
    job=null;
}
function drawLens(extra){
    var t=S.reader.temporary;
    if(!t)return;
    var ctx=lens.getContext('2d');
    if(!ctx)return;
    ctx.setTransform(t.pixel,0,0,t.pixel,0,0);
    ctx.fillStyle=S.paperColor(S.getPrefs().paper);ctx.fillRect(0,0,t.w,t.h);
    ctx.save();
    ctx.scale(t.scale,t.scale);ctx.translate(-t.view.x,-t.view.y);
    var line=S.reader.strip;
    if(line&&line.zoom<1){
        var bounds=pageBounds();ctx.beginPath();ctx.rect(bounds.x,0,bounds.w,S.h);ctx.clip();
    }
    sourcePieces().forEach(function(k){
        var a=k.src,b=k.dest,i=k.img;
        ctx.drawImage(i,a.x*i.naturalWidth,a.y*i.naturalHeight,a.w*i.naturalWidth,a.h*i.naturalHeight,b.x,b.y,b.w,b.h);
    });
    function layer(img,b){ctx.drawImage(img,b.x,b.y,b.w,b.h);}
    for(var n=0;n<fine.children.length;n++)layer(fine.children[n],fine.children[n]._dest);
    if(extra)extra.forEach(function(k){layer(k.next,k.dest);});
    ctx.restore();
}
function area(k,view,magnification){
    var a=k.dest,src=k.src,b=k.original;
    var left=Math.max(a.x,view.x,0),top=Math.max(a.y,view.y,0);
    var right=Math.min(a.x+a.w,view.x+view.w,S.w),bottom=Math.min(a.y+a.h,view.y+view.h,S.h);
    var width=right-left,height=bottom-top;
    if(width<2||height<2)return null;
    var dest=bounds(left,top,width,height);
    var x=b.x+(left-a.x)*b.w/a.w,y=b.y+(top-a.y)*b.h/a.h;
    var u=x+width*b.w/a.w,v=y+height*b.h/a.h;
    var prefs=S.getPrefs(),cap=[2560,1440,3584,prefs.pixels][prefs.quality];
    var factor=[1.18,.85,1.65,1][prefs.quality];
    var edge=Math.min(4096,Math.ceil(Math.max(width,height)*magnification));
    var density=Math.min(2100000/(width*height),1000000);
    var desired=Math.min(cap,edge*factor)/Math.max(width,height);
    var current=Math.min(k.img.naturalWidth*src.w/a.w,k.img.naturalHeight*src.h/a.h);
    if(Math.min(desired,Math.sqrt(density))<current*1.12)return null;
    if(k.nativeWidth&&current>=k.nativeWidth*b.w/a.w*.97)return null;
    if(u-x<.000001||v-y<.000001)return null;
    return {dest:dest,page:k.page,edge:edge,left:clamp(x,0,1),right:clamp(u,0,1),from:clamp(y,0,1),to:clamp(v,0,1)};
}
function request(){
    var r=S.reader,t=r.temporary,p=r.current;
    if(!p||!t&&fine.firstChild||!S.alive||!S.reading||S.busy||S.rebinding||S.blocked||!S.online||S.panel||S.modal||document.hidden||
       r.strip&&(r.strip.loading||r.strip.blankCount||r.strip.motion||r.strip.targetZoom!==r.strip.zoom))return;
    var viewport=t?t.view:bounds(0,0,S.w,S.h),scale=t?t.scale*t.pixel:1;
    if(r.strip&&r.strip.zoom<1){
        var limit=pageBounds(),x=Math.max(viewport.x,limit.x);
        viewport=bounds(x,viewport.y,Math.max(0,Math.min(viewport.x+viewport.w,limit.x+limit.w)-x),viewport.h);
    }
    var rows=sourcePieces().map(function(k){return area(k,viewport,scale);}).filter(function(k){return !!k;});
    if(!rows.length||rows.length>8)return;
    // Bound the combined destination as well as each individual leaf.
    var estimate=0,factor=[1.18,.85,1.65,1][p.prefs.quality];
    rows.forEach(function(row){estimate+=row.dest.w*row.dest.h*scale*scale*factor*factor;});
    if(estimate>3300000)rows.forEach(function(row){row.edge*=Math.sqrt(3300000/estimate);});
    var ticket=++serial,next=0,left=rows.length;
    var work=job={rows:rows,timer:setTimeout(failed,18000)};
    function live(){return ticket===serial&&job===work&&S.alive&&r.current===p&&t===r.temporary;}
    function failed(){if(live())stop();}
    function finish(){
        if(!live())return;
        if(S.panel||S.modal||S.busy||document.hidden){stop();return;}
        clearTimeout(work.timer);job=null;
        if(t){
            drawLens(rows);
            rows.forEach(function(row){S.release(row.next);});
        }else{
            var node=document.createElement('div');node.id='fine';node.setAttribute('aria-hidden','true');
            rows.forEach(function(row){
                place(row.next,row.dest);row.next._dest=row.dest;node.appendChild(row.next);
            });
            fine.parentNode.replaceChild(node,fine);clearLayer();fine=node;
        }
    }
    function load(){
        if(next>=rows.length||!live())return;
        var row=rows[next++],img=row.next=new Image();
        function done(){
            if(!live())return;
            if(!img.naturalWidth||!img.naturalHeight){failed();return;}
            if(!--left)S.frame(finish);else load();
        }
        img.onerror=failed;
        img.onload=function(){
            img.onload=img.onerror=null;
            try{if(typeof img.decode==='function')img.decode().then(done,failed);else done();}
            catch(error){failed();}
        };
        img.src=S.leaf(p.vol,row.page,row.edge,(t?'lens':'hd')+ticket,row.from,row.to,row.left,row.right);
    }
    load();load();
}
var due=0;
function afterMotion(){
    var left=due-Date.now();
    if(left>0){delay=setTimeout(afterMotion,left);return;}
    delay=null;
    if(!S.panel&&!S.modal&&S.reading)request();
}
function postpone(){
    // A long drag only moves the deadline. Do not rebuild a timer every frame.
    if(job||S.panel||S.modal||!S.reading)stop();
    if(S.panel||S.modal||!S.reading)return;
    due=Date.now()+350;
    if(delay==null)delay=setTimeout(afterMotion,350);
}
function changed(show){
    clearLayer();
    if(show)showMap();
    postpone();
}
function shift(x,y){
    var t=S.reader.temporary;if(!t)return;
    var sw=t.w/t.scale,sh=t.h/t.scale;
    var left=clamp(x-sw/2,0,S.w-sw),top=clamp(y-sh/2,0,S.h-sh);
    if(t.view&&left===t.view.x&&top===t.view.y)return;
    t.view=bounds(left,top,sw,sh);
    t.x=left+sw/2;t.y=top+sh/2;
    place(lens,bounds(0,0,S.w,S.h));lens.hidden=false;
    drawLens();postpone();
}
function hold(on,x,y,touch){
    var r=S.reader;
    if(!r)return;
    if(!on){
        if(!r.temporary)return;
        stop();r.temporary=null;lens.hidden=true;lens.width=lens.height=0;
        if(r.strip&&r.strip.blankCount)r.strip.fillVisible();
        if(!fine.firstChild)postpone();
        return;
    }
    if(!r.current||r.temporary||S.panel||S.modal||S.busy||S.getPrefs().hold===4)return;
    clearMap();
    if(r.strip){r.strip.saveNow();r.strip.pause();}
    var w=S.w,h=S.h;
    var pixel=Math.min(1.6,window.devicePixelRatio||1,Math.sqrt(2100000/(w*h)));
    lens.width=Math.ceil(w*pixel);lens.height=Math.ceil(h*pixel);
    var scale=[2,1.5,2.5,3][S.getPrefs().hold]||1.5;
    r.temporary={scale:scale,touch:!!touch,w:w,h:h,pixel:pixel};
    shift(x===undefined?S.w/2:x,y===undefined?S.h/2:y);
}
function reset(){
    hold(false);stop();clearLayer();clearMap();
}
S.vision={move:shift,hold:hold,changed:changed,reset:reset,stop:stop,map:showMap,clearMap:clearMap,
    pendingImages:function(add){if(job)job.rows.forEach(function(r){add(r.next);});},
    schedule:postpone,pending:function(){return !!job;},bounds:bounds};
S.listen(window,'pagehide',reset);
}(window.Shelf));
