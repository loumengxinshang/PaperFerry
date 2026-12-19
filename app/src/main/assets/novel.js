/* PaperFerry · one offline typesetter for Android and the console shelf.
 * Only text nodes and an allowlist of marks. No book-supplied HTML or scripts.
 * The phone owns revisions, settings, source files and the table of contents. */
(function(w,d){
'use strict';
var S=w.Shelf,native=w.FerryPhone,current=null,callbacks={},cid=0;
function el(tag,parent,cls,text){
    var e=d.createElement(tag);
    if(cls)e.className=cls;
    if(text!==undefined)e.textContent=text;
    if(parent)parent.appendChild(e);
    return e;
}
function btn(parent,text,action,cls){
    var b=el('button',parent,cls,text);b.type='button';b.onclick=function(){if(!b.disabled)action();};return b;
}
function clear(e){while(e.firstChild)e.removeChild(e.firstChild);}
function clamp(n,lo,hi){return Math.max(lo,Math.min(hi,n));}
function clone(a){var r={};Object.keys(a).forEach(function(k){r[k]=a[k];});return r;}
function tick(fn){return w.requestAnimationFrame?w.requestAnimationFrame(fn):setTimeout(fn,16);}
function request(job,data,ok,fail){
    data.job=job;
    if(S)return S.call('novel',data,ok,fail,job==='open'?60000:18000);
    var n=++cid;callbacks[n]=function(r){if(r.error)fail(r.error);else ok(r);};
    native.request(n,JSON.stringify(data));
}
function reply(n,json){
    var cb=callbacks[n];delete callbacks[n];
    if(cb)cb(JSON.parse(json));
}
function make(volume,begin,receipt){
    var state=current={vol:volume},epoch=0,token='',info,part,rev=0,offset=0,shown=false,paused=false;
    var prefs,styleFailed=false,turning=false,saveBusy=false,queued=null,unsent=null,other=null,ignored=-1,closing=false;
    var direction=1,pre={},inflight=null,prefetch=true,renderId=0,panel='',selected=0,last=Date.now(),lastAxis=0;
    var timer,noticeTimer,scrollTimer,sizeTimer,resize,touch=null,suppressTap=0;
    var scroll=false,columns=1,gap=0,stride=0,width=0,page=0,pages=1,pictures=[];
    var ns=!!S,root=el('section',d.body);root.id='pn';root.className=ns?'pn-console':'pn-mobile';
    root.setAttribute('aria-label','小说阅读器');
    var paper=el('div',root,'pn-paper'),title=el('div',paper,'pn-running','正在打开…');
    var win=el('div',paper,'pn-window'),flow=el('div',win,'pn-page'),folio=el('div',paper,'pn-folio');
    var time=el('span',folio),place=el('span',folio),battery=el('span',folio);
    var shade=el('div',root,'pn-dim'),bars=el('div',root,'pn-bars');
    var head=el('div',bars,'pn-head'),foot=el('div',bars,'pn-foot');
    var layer=el('div',root,'pn-panel'),sheet=el('div',layer,'pn-sheet'),note=el('div',root,'pn-note');
    var loading=btn(root,'返回书架',exit,'pn-loading');
    layer.hidden=note.hidden=bars.hidden=true;
    var keyConfig=S&&S.keyConfig&&S.keyConfig(),padPlus,padMinus;
    var historyPoint=null,styleTimer=0,styleBusy=false,styleDirty=false,layoutFrame=false;
    var fullPending=false,pressedAt=0,dragging=false,nav=null,axisAt=0;
    var directory=null,collapsed={},descending=false,route=0,markBusy=false,menuMemory={},jumpTimer=0;
    var path={
        quick:'M3 6h4m4 0h10M3 12h10m4 0h4M3 18h3m4 0h11M7 4h4v4H7zM13 10h4v4h-4zM6 16h4v4H6z',
        back:'M14.5 4 6.5 12l8 8',close:'M5 5l14 14M19 5 5 19',more:'M5 12h.1M12 12h.1M19 12h.1',
        mark:'M6 4q0-1 1-1h10q1 0 1 1v17l-6-4-6 4Z',
        send:'M8 17H4a2 2 0 0 1-2-2V5a2 2 0 0 1 2-2h16a2 2 0 0 1 2 2v10a2 2 0 0 1-2 2h-4M12 21V9m-4 4 4-4 4 4',
        toc:'M3 5h1m4 0h13M3 12h1m4 0h13M3 19h1m4 0h13',
        bookmarks:'M4 5h11v16l-5.5-4L4 21ZM9 2h10v14',
        light:'M17 12a5 5 0 1 1-10 0 5 5 0 1 1 10 0ZM12 1v2m0 18v2M1 12h2m18 0h2M4 4l1.5 1.5m13 13L20 20M4 20l1.5-1.5m13-13L20 4',
        type:'M2 19 8 4l6 15M4.4 14h7.2M16 11q6-3 6 2v6m0-5q-7-1-6 3.5.8 3.4 6-.5',
        full:'M3 9V3h6M15 3h6v6M3 15v6h6m6 0h6v-6',left:'M14 6l-6 6 6 6',right:'M9 6l6 6-6 6',
        check:'M4 12l5 5L20 6',up:'M5 15l7-7 7 7',down:'M5 9l7 7 7-7'
    };
    function icon(p,k){
        var svg=d.createElementNS('http://www.w3.org/2000/svg','svg'),line=d.createElementNS(svg.namespaceURI,'path');
        svg.setAttribute('viewBox','0 0 24 24');svg.setAttribute('aria-hidden','true');
        svg.setAttribute('stroke-width',k==='more'?'3.6':'1.7');line.setAttribute('d',path[k]);
        svg.appendChild(line);p.appendChild(svg);
    }
    function tool(parent,k,label,fn,caption){
        var b=btn(parent,undefined,fn,'pn-tool');b.setAttribute('aria-label',label);b.title=label;
        icon(b,k);if(caption)el('span',b,'',label);return b;
    }
    tool(head,'back','返回书架',exit);
    var name=el('div',head,'pn-name');
    if(ns)tool(head,'quick','快捷设置',function(){options('quick');});
    var flag=tool(head,'mark','添加书签',toggleMark);
    if(ns)tool(head,'full','网页全屏',toggleFull);
    else if(native.push)tool(head,'send','推送至 NS2',push);
    tool(head,'more','更多设置',function(){options('more');});
    var short=el('div',foot,'pn-short'),trail=btn(short,'返回原位置',undo,'pn-undo');
    var counter=el('span',short),prev=btn(short,'上一章',function(){chapter(-1);});
    var chapterCount=el('span',counter),previewName=el('span',counter,'pn-preview'),ratio=el('span',counter);
    var quick=el('input',short,'pn-slider'),next=btn(short,'下一章',function(){chapter(1);});
    quick.type='range';quick.setAttribute('aria-label','全书进度');
    var rowTools=el('div',foot,'pn-tools');
    tool(rowTools,'toc','目录',toc,true);
    tool(rowTools,'bookmarks','书签',bookmarks,true);
    tool(rowTools,'light',ns?'背景':'亮度',function(){options('light');},true);
    tool(rowTools,'type',ns?'排版':'字体',function(){options('type');},true);
    if(ns){
        if(keyConfig){
            var mapping=keyConfig.keys;
            padPlus=mapping.Plus.pad;padMinus=mapping.Minus.pad;
            function available(pad){return !Object.keys(mapping).some(function(k){return mapping[k].pad===pad;});}
            if(!padPlus&&available('b9'))mapping.Plus.pad='b9';
            if(!padMinus&&available('b8'))mapping.Minus.pad='b8';
        }
        S.novel=true;S.dropCovers();S.$('shell').hidden=true;
        // Preserve transient user activation from the book click.
        if(S.prefs.fullscreen!==0)requestFull(true,true);
    }
    function defaults(){
        return {size:32,line:16,leading:155,spacing:0,margin:ns?4:5,columns:2,theme:0,
            font:0,indent:2,paragraph:6,top:3,bottom:3,gap:5,heading:125,align:0,divider:0,motion:2,
            left:0,zone:32,pinch:0,immersive:1,awake:1,volume:1,header:1,footer:1,day:0,night:3,
            light:ns?100:75,dark:ns?90:32,follow:1,speed:1,inset:0,ahead:1,reverse:0,ink:1,nightInk:1,inkVersion:1,
            swipeLight:0,vertical:1,remaining:1,nightFollow:0,animation:1,lite:0};
    }
    function nativeOptions(){
        if(!prefs)return;
        var dark=isNight(),light=dark?prefs.dark:prefs.light;
        if(native&&native.displayOptions)native.displayOptions(!!prefs.immersive,!!prefs.awake,!!prefs.volume,(dark?prefs.nightFollow:prefs.follow)?0:light,!!panel);
        shade.style.opacity=ns?(100-light)*.0075:0;
        if(ns){
            root.classList.toggle('pn-quiet',!panel);
            if(keyConfig){keyConfig.novelSpeed=prefs.speed;keyConfig.novelMenu=!!panel;}
        }
    }
    function clock(){
        var dt=new Date(),value=native&&native.battery?native.battery():-1;
        time.textContent=('0'+dt.getHours()).slice(-2)+':'+('0'+dt.getMinutes()).slice(-2);
        battery.hidden=value<0||value>100;
        if(!battery.hidden){battery.textContent=value+'%';battery.style.setProperty('--level',value+'%');}
    }
    function isNight(){return prefs.theme===3||prefs.theme===4;}
    function requestFull(on,automatic){
        if(!ns||!w.ReaderScreen||fullPending||w.ReaderScreen.active()===on)return;
        fullPending=true;
        w.ReaderScreen.attempt(function(v){
            fullPending=false;
            if(!active())return;
            var onScreen=v.after.active;
            if(!automatic)notify(onScreen?'已进入网页全屏':on?'浏览器未允许全屏，已使用最大可用区域':'已退出网页全屏');
            if(resize)resize();
        });
    }
    function toggleFull(){
        if(!ns)return;
        var now=w.ReaderScreen&&w.ReaderScreen.active();
        requestFull(!now,false);
    }
    function push(){
        if(!native||!native.push)return;
        if(unsent||other||saveBusy||queued){notify('请等待进度确认后再推送');return;}
        native.push();
    }
    function flushStyle(){
        clearTimeout(styleTimer);styleTimer=0;
        if(!styleDirty||styleBusy||!info)return;
        styleFailed=styleDirty=false;styleBusy=true;
        call('style',{prefs:clone(prefs)},function(){
            styleBusy=false;
            if(styleDirty)flushStyle();else if(closing)exit();
        },function(){
            styleBusy=false;styleFailed=true;notify('排版尚未保存，将在连接恢复后重试');
            if(closing)exit();
        });
    }
    function changed(key){
        prefs.line=Math.round(prefs.leading/10);
        styleDirty=true;clearTimeout(styleTimer);styleTimer=setTimeout(flushStyle,240);
        appearance();
        if(key&&/^(light|dark|follow|speed|motion|reverse|zone|left|volume|awake|pinch|ahead|immersive|animation|lite|swipeLight|vertical)$/.test(key))return;
        if(!layoutFrame){
            layoutFrame=true;tick(function(){layoutFrame=false;if(active()&&part&&shown&&!turning)layout();});
        }
    }
    function appearance(){
        if(!prefs)return;
        root.setAttribute('data-skin',prefs.theme);
        root.setAttribute('data-ink',isNight()?prefs.nightInk:prefs.ink);
        title.hidden=!prefs.header;folio.hidden=!prefs.footer;
        nativeOptions();
    }
    function active(){return current===state;}
    function notify(msg,delay){
        if(!active())return;
        note.textContent=msg;note.hidden=false;clearTimeout(noticeTimer);
        noticeTimer=setTimeout(function(){note.hidden=true;},delay||2400);
    }
    function call(job,data,good,bad){
        var version=epoch;data.token=token;
        return request(job,data,function(r){if(active()&&version===epoch)good(r);},
            function(msg){if(active()&&version===epoch)(bad||notify)(msg);});
    }
    function touchNow(){last=Date.now();if(S)S.lastInput=last;}
    root.addEventListener('click',touchNow,true);
    function finishReceipt(success){if(receipt){var done=receipt;receipt=null;done(success);}}
    function trim(){
        dropStage();pre={};
        if(inflight&&inflight.cancel)inflight.cancel();
        inflight=null;want=0;
        if(scroll&&flow&&flow.parentNode&&active())surround();
    }
    function release(){
        if(!active())return;
        epoch++;finishTurn();trim();current=null;
        clearInterval(timer);clearTimeout(sizeTimer);clearTimeout(noticeTimer);clearTimeout(scrollTimer);
        w.removeEventListener('resize',resize);
        d.removeEventListener('visibilitychange',visibility);
        if(root.parentNode)root.parentNode.removeChild(root);
        clear(root);part=info=other=null;pictures=[];callbacks={};
        clearTimeout(styleTimer);clearTimeout(jumpTimer);clearTimeout(watchDog);
        d.removeEventListener('fullscreenchange',resize);
        d.removeEventListener('webkitfullscreenchange',resize);
        if(w.visualViewport)w.visualViewport.removeEventListener('resize',resize);
        if(S){
            S.novel=false;
            if(S.control)S.control.stop();
            if(keyConfig){
                delete keyConfig.novelSpeed;delete keyConfig.novelMenu;
                keyConfig.keys.Plus.pad=padPlus;keyConfig.keys.Minus.pad=padMinus;
                S.configInput();
            }
        }
    }
    function leave(){
        if(!active())return;
        finishReceipt(false);
        if(token)request('close',{token:token},function(){},function(){});
        release();
        if(S){
            S.$('shell').hidden=false;S.home();
            S.sync(function(){if(!S.reading&&!S.novel)S.home(true);},function(){S.toast('请重新连接手机');});
        }else native.exit();
    }
    function exit(){
        flushScroll();
        if(styleDirty||styleBusy){closing=true;flushStyle();return;}
        if(saveBusy||queued){closing=true;notify('正在保存位置');return;}
        if(styleFailed){
            dialog('exit','排版尚未保存');
            btn(sheet,'重试保存',function(){closePanel();closing=styleDirty=true;flushStyle();});
            btn(sheet,'放弃本次排版',function(){styleFailed=false;closePanel();exit();});return;
        }
        if(unsent){
            dialog('exit','进度尚未送达');
            el('p',sheet,'','可重试保存，或者保留手机上最后一次已确认的位置。');
            btn(sheet,'重试保存',function(){closePanel();closing=true;send(unsent);});
            btn(sheet,'仍然退出',leave);return;
        }
        leave();
    }
    function failure(message,retry){
        turning=false;finishReceipt(false);
        dialog('error','暂时无法阅读');
        el('p',sheet,'',message||'请检查手机或文件来源');
        btn(sheet,'重试',function(){closePanel();retry();});btn(sheet,'返回书架',exit);
    }
    function launch(first,encoding,recovery){
        finishTurn();epoch++;trim();turning=true;closePanel();
        styleFailed=styleBusy=styleDirty=markBusy=false;historyPoint=null;pendingDisplay=false;collapsed={};
        clearTimeout(scrollTimer);scrollTimer=null;
        var input={vol:volume,begin:!!first};
        if(S&&S.volumes[volume])input.stamp=S.volumes[volume].vol.stamp;
        if(encoding)input.encoding=encoding;
        call('open',input,function(r){
            trim();part=null;loadingImage=false;token=r.token;info=r;rev=r.rev;other=null;ignored=-1;
            queued=unsent=null;saveBusy=closing=false;prefetch=r.prefetch;
            prefs=defaults();r.marks=r.marks||[];
            Object.keys(r.prefs).forEach(function(k){prefs[k]=r.prefs[k];});
            if(r.prefs.line&&!r.prefs.leading)prefs.leading=r.prefs.line*10;
            if(!r.prefs.inkVersion){
                if(r.prefs.ink===2)prefs.ink=1;
                if(r.prefs.nightInk===2)prefs.nightInk=1;
                if(r.prefs.follow!==undefined)prefs.nightFollow=r.prefs.follow;
            }
            prefs.font=0;prefs[isNight()?'night':'day']=prefs.theme;
            name.textContent=r.title;loading.hidden=true;
            seekSlider(quick);clock();appearance();
            shown=false;turning=false;
            if(recovery&&recovery.style){
                prefs=recovery.style;styleDirty=true;appearance();flushStyle();
            }
            // Only resume the unacknowledged viewport against its own revision.
            // A different writer or edition must win over a stale reconnect.
            if(recovery&&recovery.position&&!r.changed&&recovery.rev===rev&&
                    r.encoding===recovery.encoding&&recovery.stamp===r.stamp){
                go(recovery.position.part,recovery.position.offset);
            }else{
                go(r.part,r.offset);
                if(r.changed)notify('文件已更新，已定位到原章节开头');
                else if(recovery&&recovery.position)notify('进度已发生变化，已恢复手机上确认的位置');
            }
        },function(msg){failure(msg,function(){launch(first,encoding,recovery);});});
    }
    function visibleState(){
        return !paused&&!d.hidden&&shown&&!panel&&!turning&&(!S||S.online);
    }
    function heartbeat(){
        if(!active()||!token||!info)return;
        clock();var base=rev;
        call('state',{active:visibleState(),idle:Math.max(0,Date.now()-last)},function(r){
            if(styleFailed&&!styleBusy&&!closing&&panel!=='exit'){
                styleDirty=true;flushStyle();
            }
            if(unsent&&!saveBusy&&!other&&visibleState()&&base===rev&&r.rev===rev)send(unsent);
            if(prefetch!==r.prefetch){
                prefetch=r.prefetch;
                if(prefetch)warm();else if(inflight&&inflight.demand){dropStage();pre={};}else trim();
            }
            if(base!==rev||r.rev<=rev||r.rev===ignored||saveBusy||r.mine||!r.last||!r.last.vol)return;
            other=r;if(!panel&&visibleState())conflict();
        },function(){if(!paused&&!d.hidden)notify('连接中断，位置待同步');});
    }
    function conflict(){
        if(!other)return;
        var r=other,p=r.last;
        dialog('conflict','另一端更新了进度');
        el('p',sheet,'','第 '+p.page+' 章 · '+p.percent+'%');
        btn(sheet,'跟随进度',function(){
            other=unsent=null;rev=r.rev;closePanel();
            if(info.encoding!==p.encoding){launch(false);return;}
            call('locate',{chapter:p.page-1,offset:p.offset},function(loc){go(loc.part,p.offset);});
        });
        btn(sheet,'保留当前画面',function(){ignored=r.rev;other=unsent=null;closePanel();});
        btn(sheet,'用当前进度覆盖',function(){other=unsent=null;rev=r.rev;closePanel();save();});
    }
    function send(point){
        if(!active()||!point||!info)return;
        if(saveBusy){queued=point;return;}
        saveBusy=true;unsent=null;point.base=rev;
        call('save',point,function(r){
            saveBusy=false;
            if(r.conflict){
                finishReceipt(false);queued=null;closing=false;other=r;
                if(!r.last||!r.last.vol){notify('位置已经重置，请重新打开');return;}
                conflict();return;
            }
            rev=r.rev;finishReceipt(true);
            if(S&&S.volumes[volume]){
                var e=S.volumes[volume];e.book.rev=rev;e.book.last=r.position;e.vol.pos=r.position;
            }
            if(queued){var q=queued;queued=null;send(q);}
            else if(closing)exit();
        },function(msg){
            finishReceipt(false);saveBusy=false;unsent=queued||point;queued=null;
            if(closing){closing=false;exit();}else notify(msg+' · 进度待同步');
        });
    }
    function atEnd(){
        return part.index===info.parts-1&&(scroll?win.scrollTop+win.clientHeight>=win.scrollHeight-2:page===pages-1);
    }
    function save(){
        if(shown&&part&&info&&!turning&&!other)send({part:part.index,offset:offset,end:atEnd()});
    }
    // Three adjacent blocks, 12,000 UTF-16 units each. One background request.
    function targets(){
        if(!part||!info)return [];
        var i=part.index;
        return [i+direction,i+2*direction,i-direction].filter(function(k){return k>=0&&k<info.parts;});
    }
    function cost(b){return b.text.length*2+b.marks.length*48+256;}
    function warm(){
        if(!active()||!visibleState()||!part||closing)return;
        planPages();
        if(inflight)return;
        var order=targets(),bytes=0,demand=want;want=0;
        if(!prefetch||!prefs.ahead){
            if(!demand||!scroll)return;
            order=[(demand>0?win.lastChild:win.firstChild)._book.index+demand].filter(function(k){return order.indexOf(k)>=0;});
        }else if(scroll)order.sort(function(a,b){return Math.abs(a-part.index)-Math.abs(b-part.index);});
        var keep=targets();
        Object.keys(pre).forEach(function(k){if(keep.indexOf(+k)<0)delete pre[k];else bytes+=cost(pre[k]);});
        for(var i=0;i<order.length;i++)if(!pre[order[i]]){
            var index=order[i],job=inflight={index:index};
            job.cancel=call('block',{part:index},function(b){
                if(inflight!==job)return;
                inflight=null;
                if(job.demand){job.demand(b);return;}
                if(!paused&&!d.hidden&&(demand||prefetch&&prefs.ahead)&&targets().indexOf(index)>=0&&bytes+cost(b)<=524288){
                    pre[index]=b;if(scroll)surround();
                }
                warm();
            },function(){
                if(inflight!==job)return;
                inflight=null;if(job.retry)job.retry();
            });
            break;
        }
    }
    function go(index,where,gesture){
        if(!info||turning||closing||index<0||index>=info.parts)return;
        if(part)direction=index>=part.index?1:-1;
        scrollFrame=dirtyPosition=false;want=0;
        turning=true;clearTimeout(scrollTimer);scrollTimer=null;
        function render(b){
            if(!active())return;
            var old=part,ready=stage&&stage._book===b&&
                (where===-1||!where||where===b.start)&&canStage();
            if(old&&old!==b)snapshot(true);
            else finishTurn();
            if(old&&old.index!==b.index)pre[old.index]=old;
            part=b;delete pre[index];turning=false;
            var order=targets();
            Object.keys(pre).forEach(function(k){if(order.indexOf(+k)<0||!prefetch||!prefs.ahead)delete pre[k];});
            offset=where===-1?b.start+b.text.length-1:clamp(where||0,b.start,b.start+b.text.length-1);
            shown=false;
            if(ready){
                // The block is already laid out at the current viewport size.
                var node=stage;stage=null;dropStage();renderId++;
                if(flow.parentNode===win)win.removeChild(flow);
                node.classList.remove('pn-staged');node.removeAttribute('aria-hidden');
                useFrame(node);pages=node._pages;page=where===-1?pages-1:0;
                var fit=node._edgePage===page?node._edge:spread(page,node);
                position(fit);collectImages();
                if(where===-1)offset=fit.offset;
                status();
            }else{
                layout();
                if(where===-1){offset=firstVisible();status();}
            }
            if(old&&!scroll)animate(direction,gesture);
            var id=renderId;
            tick(function(){
                if(!active()||id!==renderId)return;
                shown=true;
                if(!d.hidden&&!paused)save();else pendingDisplay=true;
                heartbeat();warm();
            });
        }
        function fetch(){
            call('block',{part:index},render,function(msg){failure(msg,function(){go(index,where);});});
        }
        if(pre[index])render(pre[index]);
        else if(inflight&&inflight.index===index){inflight.demand=render;inflight.retry=fetch;}
        else fetch();
    }
    // Text nodes are the source of truth. A DOM Range resolves real glyph
    // positions after line wrapping, including on devices with fallback fonts.
    function build(flow,part){
        var anchors=flow._anchors=[];
        var text=part.text,marks=part.marks,i=0,m=0,para=null,frag=d.createDocumentFragment();
        function line(){
            para=el('div',frag);
            if((!i&&part.continued)||/\s/.test(text.charAt(i)))para.className='pn-flat';
        }
        while(i<text.length){
            if(!para)line();
            if(text.charAt(i)==='\n'){i++;para=null;continue;}
            while(m<marks.length&&marks[m][0]+marks[m][1]<=i)m++;
            var mark=marks[m],kind=mark&&i>=mark[0]?mark[2]:0;
            var end=mark?(kind?mark[0]+mark[1]:mark[0]):text.length;
            var nl=text.indexOf('\n',i);if(nl>=0)end=Math.min(end,nl);
            var node;
            if(kind>=100){
                node=el('img',para,'pn-figure');node.alt='插图';node._picture=kind-100;
                para.className='pn-flat pn-art';
            }else{
                var parent=kind?el(kind===1?'strong':kind===2?'em':'span',para,kind===3?'pn-ch':''):para;
                if(kind===3)para.className='pn-flat pn-heading';
                node=d.createTextNode(text.substring(i,end));parent.appendChild(node);
            }
            anchors.push({lo:i,hi:end,node:node});i=end;
        }
        if(para&&part.start+text.length<part.size&&text.charAt(text.length-1)!=='\n')para.style.marginBottom='0';
        flow.appendChild(frag);
    }
    function glyph(i,node){
        node=node||flow;
        var points=node._anchors,l=0,h=points.length-1;
        while(l<h){var m=(l+h)>>1;if(points[m].hi<=i)l=m+1;else h=m;}
        var a=points[l];if(!a)return 0;
        var box,origin=node.getBoundingClientRect();
        if(a.node.nodeType===3){
            var n=clamp(i,a.lo,a.hi-1)-a.lo,r=d.createRange();
            r.setStart(a.node,n);r.setEnd(a.node,n+1);
            box=r.getClientRects()[0]||a.node.parentNode.getBoundingClientRect();
        }else box=a.node.getBoundingClientRect();
        return scroll?box.top-origin.top:Math.floor((box.left-origin.left+gap/2)/stride);
    }
    function firstVisible(at,node){
        node=node||flow;
        var b=node._book,needle=scroll?win.scrollTop-flow.offsetTop:(at===undefined?page:at);
        var lo=0,hi=b.text.length-1;
        if(needle<=0||!node._anchors.length)return b.start;
        while(lo<hi){
            var mid=(lo+hi)>>1;
            if(glyph(mid,node)<needle-.5)lo=mid+1;else hi=mid;
        }
        while(lo<b.text.length-1&&b.text.charAt(lo)==='\n')lo++;
        if(lo&&/[\udc00-\udfff]/.test(b.text.charAt(lo)))lo--;
        return b.start+lo;
    }
    var loadingImage=false,scrollTarget=-1,pendingDisplay=false;
    function illustrations(){
        if(!active()||!pictures.length||paused||d.hidden||slide)return;
        var view=win.getBoundingClientRect(),target=null;
        pictures.forEach(function(img){
            var box=img.getBoundingClientRect();
            if(box.bottom<=view.top||box.top>=view.bottom||box.right<=view.left||box.left>=view.right){
                if(img.hasAttribute('src'))img.removeAttribute('src');
                img._seen=false;
            }else if(!img._seen&&!target)target=img;
        });
        if(!target||loadingImage)return;
        target._seen=loadingImage=true;
        function finish(r){
            loadingImage=false;
            if(target._seen&&win.contains(target)){
                if(r)target.src='data:image/jpeg;base64,'+r.jpeg;
                else target.alt='插图不可用';
            }
            illustrations();
        }
        call('picture',{picture:target._picture},finish,function(){finish(null);});
    }
    var lastTop=0,scrollFrame=false,want=0,saveAt=0,watchDog=0,pendingY=-1;
    function absolute(){return part.absolute+offset-part.start;}
    function percent(){return atEnd()?100:Math.min(99.9,Math.floor(absolute()*1000/info.length)/10);}
    function status(){
        var pc=percent();
        title.textContent=part.title;
        var left='';
        if(prefs.remaining&&prefs.footer){
            // A page here means one screen (a spread in double-column mode).
            var tail=Math.max(0,part.size-part.start-part.text.length),count,approx=!!tail;
            if(scroll){
                var h=Math.max(1,flow.offsetHeight),end=flow.offsetTop+h-win.scrollTop-win.clientHeight;
                count=Math.max(0,Math.ceil((end+tail*h/Math.max(1,part.text.length)-1)/Math.max(1,win.clientHeight)));
            }else count=pages-page-1+Math.ceil(tail*pages/Math.max(1,part.text.length));
            left=(count?'本章'+(approx?'约':'')+'剩 '+count+(scroll?' 屏':' 页'):'本章末页')+'　';
        }
        place.textContent=left+pc+'%';
        title.style.visibility=offset===0&&part.text.indexOf(part.title)===0?'hidden':'';
        if(!dragging){
            chapterCount.textContent=(part.chapter+1)+' / '+info.chapters+' 章';
            previewName.textContent='';ratio.textContent=pc+'%';
            sliderValue(quick,absolute(),Math.max(1,info.length-1));
        }
        prev.disabled=part.chapter===0;next.disabled=part.chapter===info.chapters-1;
        trail.hidden=!historyPoint;showFlag();illustrations();
    }
    // Multicolumn layout leaves the last partial line (or widow) unused.
    // Measure the visible text, not the full-height paragraph fragments.
    // Both columns share one shift so their first lines remain aligned.
    function spread(at,node){
        var b=node._book,first=firstVisible(at,node);
        var end=at+1<node._pages?firstVisible(at+1,node)-b.start:b.text.length;
        var start=first-b.start,list=node._anchors,lo=0,hi=list.length;
        while(lo<hi){var mid=(lo+hi)>>1;if(list[mid].hi<=start)lo=mid+1;else hi=mid;}
        var base=node.getBoundingClientRect(),height=node.clientHeight;
        var top=height,bottom=0,range=d.createRange(),left=base.left+at*stride;
        for(var i=lo;i<list.length&&list[i].lo<end;i++){
            var a=list[i],boxes;
            if(a.node.nodeType===3){
                range.setStart(a.node,Math.max(0,start-a.lo));
                range.setEnd(a.node,Math.min(a.hi,end)-a.lo);
                boxes=range.getClientRects();
            }else boxes=a.node.getClientRects();
            for(var j=0;j<boxes.length;j++){
                var box=boxes[j];
                if(!box.width||box.right<=left||box.left>=left+width)continue;
                top=Math.min(top,box.top-base.top);
                bottom=Math.max(bottom,box.bottom-base.top);
            }
        }
        // Leave a short closing page or illustration anchored to the top.
        var rest=height-bottom,limit=Math.min(height*.25,prefs.size*prefs.leading/100*3);
        var shift=rest>=0&&rest<=limit&&top>=0&&top<=limit?Math.round((rest-top)/2):0;
        return {offset:first,y:shift};
    }
    function placePage(node,at,fit){
        node.style.transform='translateX('+(-stride*at)+'px) translateY('+fit.y+'px)';
    }
    function position(fit){
        if(scroll)flow.style.transform='none';
        else placePage(flow,page,fit||spread(page,flow));
        win.scrollLeft=0;
    }
    function frameFor(b){
        var node=el('div',null,'pn-page');node._book=b;
        build(node,b);return node;
    }
    function useFrame(node){
        flow=node;part=node._book;
    }
    function collectImages(){
        pictures=Array.prototype.slice.call(win.querySelectorAll('.pn-figure'));
    }
    function layout(){
        if(!part)return;
        dropStage();
        scrollFrame=false;
        if(shown)finishTurn();
        renderId++;clearTimeout(scrollTimer);scrollTimer=null;
        if(ns){
            var safe=S.measure({inset:S.prefs.inset});
            root.style.left=safe.x+'px';root.style.top=safe.y+'px';
            root.style.width=safe.width+'px';
            root.style.height=Math.max(80,Math.min(safe.height,innerHeight-safe.y-prefs.inset))+'px';
        }
        appearance();
        scroll=prefs.columns===3;
        win.style.left=win.style.right=prefs.margin+'%';
        // Equal page furniture, even if just the header or footer is enabled.
        // Keep an explicitly larger user margin on either side.
        var height=paper.clientHeight,band=prefs.header||prefs.footer?(ns?38:34):0;
        win.style.top=Math.max(band,Math.round(height*prefs.top/100))+'px';
        win.style.bottom=Math.max(band,Math.round(height*prefs.bottom/100))+'px';
        title.style.left=folio.style.left=folio.style.right=prefs.margin+'%';
        win.style.overflowY=scroll?'auto':'hidden';win.style.touchAction=scroll?'pan-y':'none';
        width=win.clientWidth;gap=Math.round(Math.max(12,width*prefs.gap/100));
        columns=prefs.columns===2||(!prefs.columns&&width>=660&&width>win.clientHeight)?2:1;
        // A two-column spread needs nine full-width characters on each side.
        if(width<18*(prefs.size+prefs.spacing)+gap)columns=1;
        win.className='pn-window'+(columns===2?' pn-two':'')+(columns===2&&prefs.divider?' pn-rule':'')+(scroll?' pn-continuous':'');
        var s=win.style;
        s.fontSize=prefs.size+'px';s.lineHeight=prefs.leading/100;s.letterSpacing=prefs.spacing+'px';
        s.textAlign=prefs.align?'left':'justify';
        s.setProperty('--indent',prefs.indent+'em');s.setProperty('--para',prefs.paragraph+'px');
        s.setProperty('--heading',prefs.heading+'%');s.setProperty('--image',Math.max(36,Math.floor(win.clientHeight*.58))+'px');
        if(!flow||flow._book!==part){
            var node=frameFor(part);clear(win);win.appendChild(node);useFrame(node);
        }else{
            while(win.firstChild!==flow)win.removeChild(win.firstChild);
            while(win.lastChild!==flow)win.removeChild(win.lastChild);
        }
        s=flow.style;
        s.height=scroll?'auto':win.clientHeight+'px';s.width=scroll?'100%':width+'px';
        s.columnCount=s.webkitColumnCount=scroll?'auto':String(columns);
        s.columnGap=s.webkitColumnGap=gap+'px';
        stride=width+gap;page=0;s.transform='none';win.scrollLeft=0;
        pages=flow._pages=scroll?1:Math.max(1,Math.ceil((flow.scrollWidth+gap-1)/stride));
        var point=glyph(offset-part.start);
        if(scroll){
            pendingY=-1;surround();pendingY=Math.max(0,point-2);
            restoreY();
        }else{win.scrollTop=0;page=clamp(point,0,pages-1);position();}
        collectImages();status();planPages();
    }
    // The next columns in this block already exist. Resolve their text
    // anchors between turns and lay out only ONE nearby block at an edge.
    // That node borrows the same object as pre[], never a fourth block.
    var stage=null,starts={},prepTimer=0,leaf=null;
    function dropStage(){
        discardDrag();clearTimeout(prepTimer);prepTimer=0;starts={};
        if(leaf&&leaf!==outgoing&&leaf.parentNode)leaf.parentNode.removeChild(leaf);
        leaf=null;
        if(stage&&stage.parentNode)stage.parentNode.removeChild(stage);
        stage=null;
    }
    function canStage(){
        return !scroll&&prefs.motion!==0&&prefetch&&prefs.ahead&&!paused&&!d.hidden;
    }
    function planPages(){
        if(!part||tracking||!canStage()||!visibleState()||prepTimer||closing)return;
        prepTimer=setTimeout(function(){
            prepTimer=0;
            if(!active()||tracking||!part||!canStage()||!visibleState()||closing)return;
            var keep={},edge=0;
            [direction,direction*2,-direction].forEach(function(delta){
                var target=page+delta;
                if(target>=0&&target<pages){
                    keep[target]=starts[target]||spread(target,flow);
                }else if(!edge){
                    var side=delta<0?-1:1,neighbor=part.index+side;
                    if(neighbor>=0&&neighbor<info.parts)edge=side;
                }
            });
            starts=keep;
            if(prefs.motion===2&&!prefs.lite&&pages>1&&!pictures.length&&!leaf){
                // Reuse one text layer for all turns of this block. It has no
                // separate book, anchors, image requests or off-device state.
                leaf=copyWindow(false,true);
                leaf.classList.add('pn-parked');
            }
            var b=edge&&pre[part.index+edge];
            if(stage&&stage._book!==b){win.removeChild(stage);stage=null;}
            if(!b||stage)return;
            stage=frameFor(b);stage.classList.add('pn-staged');
            stage.setAttribute('aria-hidden','true');
            stage.style.cssText=flow.style.cssText;stage.style.transform='none';
            win.appendChild(stage);
            stage._pages=Math.max(1,Math.ceil((stage.scrollWidth+gap-1)/stride));
            stage._edgePage=edge<0?stage._pages-1:0;
            stage._edge=spread(stage._edgePage,stage);
            placePage(stage,stage._edgePage,stage._edge);
        },40);
    }
    // Anchoring the current block lets the browser scroll across both ends
    // while we add and drop neighbours outside the viewport.
    function restoreY(){
        win.scrollTop=flow.offsetTop+pendingY;
        lastTop=scrollTarget=win.scrollTop;
        if(win.scrollTop>=flow.offsetTop+pendingY-1||part.index===info.parts-1)pendingY=-1;
    }
    function surround(){
        if(!scroll||!part||!flow||!active()||!flow.parentNode)return;
        var before=flow.offsetTop,y=win.scrollTop,order=targets(),changed=false;
        function remove(node){node.parentNode.removeChild(node);changed=true;}
        if(!Object.keys(pre).length)order=[];
        while(win.firstChild!==flow&&order.indexOf(win.firstChild._book.index)<0)remove(win.firstChild);
        while(win.lastChild!==flow&&order.indexOf(win.lastChild._book.index)<0)remove(win.lastChild);
        var k=win.firstChild._book.index-1;
        while(pre[k]&&order.indexOf(k)>=0){
            win.insertBefore(frameFor(pre[k]),win.firstChild);k--;changed=true;
        }
        k=win.lastChild._book.index+1;
        while(pre[k]&&order.indexOf(k)>=0){
            win.appendChild(frameFor(pre[k]));k++;changed=true;
        }
        if(changed){
            var delta=flow.offsetTop-before;
            if(pendingY>=0)restoreY();
            else if(delta||win.scrollTop!==y){win.scrollTop=y+delta;lastTop=scrollTarget=win.scrollTop;}
            collectImages();illustrations();
        }
    }
    function scrollPosition(){
        clearTimeout(scrollTimer);scrollTimer=null;
        if(!active()||!part||!scroll||!shown||turning)return;
        pendingY=-1;
        var old=part,top=win.scrollTop,oldOffset=offset,node=win.firstChild;
        while(node.nextSibling&&node.nextSibling.offsetTop<=top+2)node=node.nextSibling;
        if(top>1&&top+win.clientHeight>=win.scrollHeight-1&&win.lastChild._book.index===info.parts-1)node=win.lastChild;
        if(node!==flow){
            pre[old.index]=old;useFrame(node);delete pre[part.index];
        }
        offset=firstVisible();
        var retained=targets();
        Object.keys(pre).forEach(function(k){if(retained.indexOf(+k)<0)delete pre[k];});
        surround();status();
        if(old!==part||offset!==oldOffset){
            dirtyPosition=true;
            if(Date.now()-saveAt>480)commitScroll();
        }
        warm();
    }
    var dirtyPosition=false;
    function commitScroll(){
        if(!dirtyPosition)return;
        dirtyPosition=false;saveAt=Date.now();save();
    }
    function flushScroll(){
        if(scroll&&shown&&part&&!turning){
            if(scrollFrame||scrollTimer)scrollPosition();
            scrollFrame=false;commitScroll();
        }
    }
    function approach(dir){
        if(!scroll||!shown||!part||panel||turning)return;
        direction=dir;
        var edge=dir>0?win.scrollHeight-win.clientHeight-win.scrollTop:win.scrollTop;
        if(edge<Math.max(120,win.clientHeight*.75)){
            var index=(dir>0?win.lastChild:win.firstChild)._book.index+dir;
            if(index>=0&&index<info.parts&&Math.abs(index-part.index)<=2&&!pre[index]){
                want=dir;warm();
            }
        }
    }
    win.onscroll=function(){
        if(!scroll||!shown||turning||Math.abs(scrollTarget-win.scrollTop)<.5)return;
        touchNow();direction=win.scrollTop>=lastTop?1:-1;lastTop=win.scrollTop;
        scrollTarget=-1;
        if(!scrollFrame){
            scrollFrame=true;tick(function(){
                if(!scrollFrame||!active())return;
                scrollFrame=false;scrollPosition();approach(direction);
                scrollTimer=setTimeout(commitScroll,180);
            });
        }
    };
    var outgoing=null,slide=null;
    function finishTurn(){
        clearTimeout(watchDog);
        if(slide){slide.onfinish=null;slide.cancel();slide=null;}
        win.classList.remove('pn-lift');
        if(win._anim){win._anim.onfinish=null;win._anim.cancel();win._anim=null;}
        if(outgoing){
            outgoing.classList.remove('pn-outgoing','pn-lift');
            if(outgoing===leaf)outgoing.classList.add('pn-parked');
            else if(outgoing.parentNode)outgoing.parentNode.removeChild(outgoing);
            outgoing=null;
        }
    }
    function copyWindow(replace,park){
        var copy=win.cloneNode(false);
        copy.classList.remove('pn-lift');
        copy.setAttribute('aria-hidden','true');
        copy.appendChild(replace?flow:flow.cloneNode(true));
        paper.insertBefore(copy,park?folio:win);
        return copy;
    }
    function snapshot(replace){
        finishTurn();
        if(scroll||prefs.lite||!prefs.motion||!win.animate||!shown||!flow||!flow.parentNode)return;
        outgoing=(!replace&&leaf)||copyWindow(replace);
        if(outgoing===leaf){
            outgoing.firstChild.style.transform=flow.style.transform;
            outgoing.classList.remove('pn-parked');
        }
        outgoing.classList.add('pn-outgoing');
    }
    var repeated=false;
    function slideTime(){
        var length=[215,155,100][prefs.animation];
        return repeated?Math.min(length,[150,115,82][prefs.speed]):length;
    }
    function shiftPage(dir,gesture){
        var from=flow.style.transform;
        if(prefs.motion===2)snapshot(false);else finishTurn();
        page+=dir;
        var fit=starts[page]||spread(page,flow);
        offset=fit.offset;position(fit);
        if(!prefs.lite&&prefs.motion===1&&flow.animate){
            // Slide the existing columns together inside the clipped window.
            // No cloned chapter or per-frame JS layout on the key press.
            slide=flow.animate([{transform:from},{transform:flow.style.transform}],
                {duration:slideTime(),easing:'cubic-bezier(.22,.64,.26,1)'});
            function complete(){finishTurn();illustrations();}
            slide.onfinish=complete;
            watchDog=setTimeout(complete,230);
        }else animate(dir,gesture);
        status();save();warm();
    }
    function animate(dir,gesture){
        if(!outgoing||scroll)return;
        var fraction=gesture?dragStart:0;dragStart=0;
        var x=dir*width,options={duration:Math.max(60,Math.round(slideTime()*(1-fraction))),fill:'forwards',easing:'cubic-bezier(.22,.64,.26,1)'};
        function move(node,a,b){
            return node.animate([{transform:'translateX('+a+'px)'},{transform:'translateX('+b+'px)'}],options);
        }
        if(prefs.motion===1){
            move(outgoing,0,-x);
            win._anim=move(win,x,0);
        }else if((gesture||dir)>0){
            // Right to left: lift the old sheet, revealing a stationary page.
            outgoing.classList.add('pn-lift');
            win._anim=move(outgoing,-width*fraction,-width);
        }else{
            // Left to right: put the incoming sheet back on top.
            win.classList.add('pn-lift');
            win._anim=move(win,-width*(1-fraction),0);
        }
        win._anim.onfinish=finishTurn;
        watchDog=setTimeout(finishTurn,230);
    }
    function step(dir,gesture,held){
        if(!shown||turning||closing||panel)return;
        discardDrag();
        touchNow();direction=dir;repeated=!!held;
        if(scroll){
            var y=win.scrollTop;
            win.scrollTop+=dir*Math.max(30,win.clientHeight-prefs.size*prefs.leading/100);
            if(Math.abs(y-win.scrollTop)>1){
                lastTop=scrollTarget=win.scrollTop;scrollPosition();commitScroll();approach(dir);return;
            }
            approach(dir);
        }else if(page+dir>=0&&page+dir<pages){
            shiftPage(dir,gesture);return;
        }
        if(scroll){
            var edge=(dir>0?win.lastChild:win.firstChild)._book;
            if(dir>0&&edge.index===info.parts-1||dir<0&&edge.index===0)return;
            go(edge.index+dir,dir<0?-1:0);
        }else go(part.index+dir,dir<0?-1:0,gesture);
    }
    function jump(index,where){
        if(!part||turning)return;
        flushScroll();
        historyPoint={part:part.index,offset:offset};
        closePanel();go(index,where);
    }
    function undo(){
        if(!historyPoint)return;
        var dest=historyPoint;historyPoint=null;closePanel();go(dest.part,dest.offset);
    }
    function chapter(dir){
        if(!part||turning)return;
        var n=part.chapter+dir,seq=++route;
        if(n<0||n>=info.chapters){notify(n<0?'已是第一章':'已是最后一章');return;}
        call('locate',{chapter:n,offset:0},function(r){if(seq===route)jump(r.part,0);});
    }
    // Holding either chapter button scrubs chapter numbers. Only release
    // performs a jump, avoiding a chain of requests and progress saves.
    function chapterHold(button,dir){
        var timer=0,aim=-1,pressed=false;
        function release(commit){
            clearTimeout(timer);timer=0;
            if(!pressed)return;
            pressed=false;
            if(aim<0||panel!=='bar')return;
            var delta=aim-part.chapter;aim=-1;
            if(commit&&delta)chapter(delta);else status();
        }
        function advance(){
            if(panel!=='bar'||!active()||paused||d.hidden){release(false);return;}
            aim=clamp((aim<0?part.chapter:aim)+dir,0,info.chapters-1);
            chapterCount.textContent=(aim+1)+' / '+info.chapters+' 章';
            previewName.textContent='松开跳转';ratio.textContent='';
            timer=setTimeout(advance,185);
        }
        button.addEventListener('touchstart',function(){
            if(ns||button.disabled)return;
            pressed=true;aim=-1;timer=setTimeout(advance,430);
        },{passive:true});
        button.addEventListener('touchend',function(e){
            if(aim>=0)e.preventDefault();release(true);
        },{passive:false});
        button.addEventListener('touchcancel',function(){release(false);});
    }
    chapterHold(prev,-1);chapterHold(next,1);
    function buttons(){
        var nodes=(panel==='bar'?bars:sheet).querySelectorAll('button:not(:disabled):not([hidden]),[data-control]');
        return Array.prototype.filter.call(nodes,function(n){return n.tagName!=='BUTTON'||!n.closest('[data-control]');});
    }
    function focus(i,move){
        var list=buttons();if(!list.length)return;
        selected=clamp(i,0,list.length-1);
        for(var n=0;n<list.length;n++)list[n].classList.toggle('pn-focus',ns&&n===selected);
        var b=list[selected];
        if(!directory)menuMemory[panel]=selected;
        if(move!==false&&ns&&panel!=='bar'&&b){
            var p=b.getBoundingClientRect(),r=sheet.getBoundingClientRect();
            if(p.bottom>r.bottom-8)sheet.scrollTop+=p.bottom-r.bottom+16;
            else if(p.top<r.top+8)sheet.scrollTop-=r.top-p.top+16;
        }
    }
    function closePanel(){
        route++;clearTimeout(jumpTimer);jumpTimer=0;directory=null;dragging=false;nav=null;
        panel='';bars.hidden=layer.hidden=true;clear(sheet);selected=0;nativeOptions();
        if(active()&&part){status();warm();}
    }
    function bar(){
        if(!shown||turning||!info)return;
        discardDrag();
        flushScroll();closePanel();panel='bar';bars.hidden=false;nativeOptions();
        focus(menuMemory.bar===undefined?Array.prototype.indexOf.call(buttons(),rowTools.firstChild):menuMemory.bar);
        call('marks',{},function(r){info.marks=r.marks;showFlag();});
    }
    function dialog(k,label){
        flushScroll();route++;clearTimeout(jumpTimer);jumpTimer=0;directory=null;dragging=false;nav=null;
        panel=k;bars.hidden=true;selected=menuMemory[k]||0;clear(sheet);
        sheet.className='pn-sheet pn-'+k;layer.hidden=false;layer.setAttribute('data-mode',k);nativeOptions();
        var row=el('div',sheet,'pn-caption');
        el('h2',row,'',label);
        if(k!=='error'&&k!=='conflict')tool(row,'close','关闭',closePanel);
        sheet.scrollTop=0;
        tick(function(){if(active()&&panel===k&&!directory)focus(selected);});
    }
    function back(){
        if(panel==='conflict'){ignored=other.rev;other=unsent=null;closePanel();}
        else if(panel==='shoulders')options('controls');
        else if(panel==='fine')options('type');
        else if(panel==='encoding')options('more');
        else if(panel==='image')closePanel();
        else if(panel&&panel!=='error')closePanel();
        else exit();
    }
    layer.onclick=function(ev){if(ev.target===layer)closePanelUnlessLocked();};
    function closePanelUnlessLocked(){
        if(panel!=='conflict'&&panel!=='error')closePanel();
    }
    bars.onclick=function(e){if(e.target===bars)closePanel();};
    function picture(index){
        dialog('image',index<0?'封面':'插图');
        var image=el('img',sheet);image.alt='正在载入';image.onclick=closePanel;
        call('picture',{picture:index},function(r){if(sheet.contains(image))image.src='data:image/jpeg;base64,'+r.jpeg;},
            function(){image.alt='无法读取图片';});
    }
    function marked(){
        if(!info||!part)return null;
        for(var i=0;i<info.marks.length;i++){
            var m=info.marks[i];
            if(m.part===part.index&&m.offset===offset)return m;
        }
        return null;
    }
    function showFlag(){
        var has=!!marked();
        flag.classList.toggle('pn-marked',has);
        flag.title=has?'取消书签':'添加书签';flag.setAttribute('aria-label',flag.title);
    }
    function changeMark(m,add,done){
        if(markBusy||!shown)return;
        markBusy=true;
        call('bookmark',{chapter:m.chapter,offset:m.offset,add:add},function(r){
            markBusy=false;info.marks=r.marks;showFlag();notify(add?'已添加书签':'已移除书签');
            if(done)done();
        },function(msg){markBusy=false;notify(msg);});
    }
    function toggleMark(){
        if(!part||!shown||turning)return;
        flushScroll();changeMark({chapter:part.chapter,offset:offset},!marked());
    }
    function bookmarks(){
        dialog('marks','我的书签');
        var top=el('div',sheet,'pn-row');
        btn(top,'查看目录',toc);
        var action=btn(top,marked()?'取消当前位置书签':'为当前位置添加书签',function(){
            changeMark({chapter:part.chapter,offset:offset},!marked(),reload);
        },'pn-action');
        var list=el('div',sheet,'pn-marklist');
        function draw(){
            if(!sheet.contains(list))return;
            clear(list);action.textContent=marked()?'取消当前位置书签':'为当前位置添加书签';
            if(!info.marks.length)el('p',list,'pn-empty','点阅读工具栏右上角的书签，记住这一段。');
            info.marks.forEach(function(m){
                var line=el('div',list,'pn-row pn-line');
                var b=btn(line,undefined,function(){jump(m.part,m.offset);},'pn-goto');
                el('b',b,'',m.title);
                if(m.excerpt)el('span',b,'pn-excerpt',m.excerpt);
                el('small',b,'',m.percent+'%　·　'+new Date(m.time).toLocaleDateString());
                tool(line,'close','删除书签',function(){changeMark(m,false,reload);});
            });
            focus(selected||2);
        }
        var revision=0;
        function reload(){
            var serial=++revision;
            draw();call('marks',{preview:true},function(r){
                if(markBusy||!sheet.contains(list)||serial!==revision)return;
                var buttons=list.querySelectorAll('.pn-goto');
                r.marks.forEach(function(m,i){
                    var mark=info.marks[i];
                    if(!mark||mark.chapter!==m.chapter||mark.offset!==m.offset)return;
                    var b=buttons[i];
                    if(b&&m.excerpt&&!b.querySelector('.pn-excerpt')){
                        var excerpt=el('span',null,'pn-excerpt',m.excerpt);
                        b.insertBefore(excerpt,b.lastChild);
                    }
                });
            });
        }
        reload();
    }
    function toc(){
        if(!part||!shown)return;
        dialog('toc','目录 · '+info.chapters+' 章');
        var bookRow=el('div',sheet,'pn-bookrow');
        if(info.cover){
            var coverButton=btn(bookRow,undefined,function(){picture(-1);},'pn-cover');
            coverButton.setAttribute('aria-label','封面');
            var cover=el('img',coverButton);cover.alt='封面';
            call('picture',{picture:-1},function(r){if(sheet.contains(cover))cover.src='data:image/jpeg;base64,'+r.jpeg;},
                function(){coverButton.hidden=true;});
        }
        var heading=el('div',bookRow,'pn-bookname');el('strong',heading,'',info.title);
        el('small',heading,'',(info.author?info.author+'　·　':'')+info.encoding);
        var controls=el('div',sheet,'pn-row pn-toc-tools');
        btn(controls,'书签',bookmarks);
        btn(controls,descending?'正序':'倒序',function(){descending=!descending;toc();});
        btn(controls,'定位当前',function(){collapsed={};toc();},'pn-action');
        var viewport=el('div',sheet,'pn-list'),spacer=el('div',viewport,'pn-spacer');
        var scrub=el('input',sheet,'pn-slider pn-scrub');scrub.type='range';scrub.min=0;scrub.step=1;
        scrub.setAttribute('aria-label','快速定位章节');
        scrub.oninput=function(){move(+scrub.value);};
        var state=directory={ids:[],rows:{},pages:{},wanted:{},cursor:-1,top:false};
        var currentChapter=part.chapter,height=ns?Math.max(60,Math.ceil(paper.clientHeight*.091)):51,groupMap={},group=-1;
        (info.groups||[]).forEach(function(i){groupMap[i]=true;});
        for(var i=0;i<info.chapters;i++){
            if(groupMap[i])group=i;
            if(i===group||!collapsed[group])state.ids.push(i);
        }
        if(descending)state.ids.reverse();
        var initial=state.ids.indexOf(currentChapter);
        if(initial<0)initial=0;
        state.cursor=initial;scrub.hidden=state.ids.length<24;spacer.style.height=(state.ids.length*height)+'px';
        function load(n){
            if(state.pages[n])return;
            state.pages[n]=true;
            call('toc',{start:n*60},function(r){
                if(directory!==state)return;
                if(!state.wanted[n]){delete state.pages[n];return;}
                r.rows.forEach(function(row){state.rows[row.index]=row;});
                paint();
            },function(msg){
                if(directory!==state)return;
                notify(msg);delete state.pages[n];
            });
        }
        function toggle(id){
            collapsed[id]=!collapsed[id];
            var y=viewport.scrollTop;toc();
            if(directory&&directory.locate)directory.locate(id,y);
        }
        function paint(){
            if(directory!==state)return;
            var first=Math.max(0,Math.floor(viewport.scrollTop/height)-4);
            var end=Math.min(state.ids.length,first+Math.ceil(viewport.clientHeight/height)+9);
            var needs=state.wanted={};clear(spacer);
            if(!scrub.hidden)sliderValue(scrub,state.cursor,state.ids.length-1);
            for(var i=first;i<end;i++)needs[Math.floor(state.ids[i]/60)]=true;
            Object.keys(state.pages).forEach(function(k){
                if(!needs[k]){delete state.pages[k];for(var p=k*60;p<k*60+60;p++)delete state.rows[p];}
            });
            Object.keys(needs).forEach(function(k){load(+k);});
            for(i=first;i<end;i++)item(i);
        }
        function item(i){
            var id=state.ids[i],r=state.rows[id],line=el('div',spacer,'pn-toc-line');
            line.style.top=(i*height)+'px';line.style.height=height+'px';
            if(groupMap[id])tool(line,collapsed[id]?'right':'down',collapsed[id]?'展开分卷':'收起分卷',function(){toggle(id);});
            var b=btn(line,r?r.name:'…',function(){if(r)jump(r.first,0);else paint();},'pn-chapter');
            b.classList.toggle('pn-active',id===currentChapter);
            b.classList.toggle('pn-focus',ns&&!state.top&&i===state.cursor);
            if(id===currentChapter)b.setAttribute('aria-current','true');
        }
        function move(i){
            state.top=false;state.cursor=clamp(i,0,state.ids.length-1);
            var y=state.cursor*height;
            if(y<viewport.scrollTop)viewport.scrollTop=y;
            if(y+height>viewport.scrollTop+viewport.clientHeight)viewport.scrollTop=y+height-viewport.clientHeight;
            paint();
        }
        state.repaint=paint;
        state.locate=function(id,y){
            state.cursor=Math.max(0,state.ids.indexOf(id));viewport.scrollTop=y;move(state.cursor);
        };
        var streak=0,lastMove=0,lastKey='';
        state.key=function(a,held){
            var t=Date.now();streak=held&&a===lastKey&&t-lastMove<500?streak+1:0;
            lastMove=t;lastKey=a;
            var jumpBy=streak>15?10:streak>5?3:1;
            var i=state.cursor,id=state.ids[i],r=state.rows[id];
            if(a==='back'||a==='prev'){if(!held)closePanel();return;}
            if(a==='in'||a==='out'){move(i+(a==='in'?1:-1)*Math.max(1,Math.floor(viewport.clientHeight/height)));return;}
            if(state.top){
                if(a==='down'){buttons()[selected].classList.remove('pn-focus');move(i);}
                else if(a==='left'||a==='right')focus(clamp(selected+(a==='left'?-1:1),0,controls.children.length+(info.cover?1:0)),false);
                else if(!held&&(a==='ok'||a==='next'))buttons()[selected].click();
                return;
            }
            if(a==='up'&&i===0||a==='menu'){state.top=true;paint();focus(1,false);}
            else if(a==='up'||a==='down')move(i+(a==='up'?-jumpBy:jumpBy));
            else if((a==='left'||a==='right')&&groupMap[id])toggle(id);
            else if(a==='left'||a==='right')move(i+(a==='left'?-10:10)*jumpBy);
            else if(!held&&(a==='ok'||a==='next')&&r)jump(r.first,0);
        };
        viewport.onscroll=function(){
            if(Math.abs(state.cursor*height-viewport.scrollTop)>viewport.clientHeight+height)
                state.cursor=clamp(Math.floor(viewport.scrollTop/height),0,state.ids.length-1);
            paint();
        };
        viewport.scrollTop=Math.max(0,initial*height-viewport.clientHeight*.38);paint();
    }
    function sliderValue(input,value,max){
        input.max=max;input.value=clamp(value,0,max);
        input.style.setProperty('--fraction',((value-input.min)*100/(max-input.min||1))+'%');
    }
    function seekSlider(input){
        input.min=0;input.step=1;
        sliderValue(input,part?absolute():0,Math.max(1,info.length-1));
        // Keep the range independent of label length. Coalesce drag samples,
        // including a continuous drag without a pause between input events.
        var pending=false;
        function sample(){
            jumpTimer=0;
            if(!dragging||pending||panel!=='bar')return;
            var x=+input.value,n=route;
            pending=true;
            function received(r){
                pending=false;
                if(!dragging||panel!=='bar')return;
                if(n===route&&r){
                    chapterCount.textContent=(r.chapter+1)+' / '+info.chapters+' 章';
                    previewName.textContent=r.title;
                }
                if(n!==route||x!==+input.value)queueSample();
            }
            call('position',{absolute:Math.min(info.length-1,x)},received,function(){received(null);});
        }
        function queueSample(){
            if(!pending&&!jumpTimer)jumpTimer=setTimeout(sample,70);
        }
        function preview(){
            if(panel!=='bar')return;
            if(!dragging){dragging=true;route++;}
            var x=+input.value;
            sliderValue(input,x,+input.max);
            ratio.textContent=(x*100/+input.max).toFixed(1)+'%';
            queueSample();
        }
        function cancel(){
            clearTimeout(jumpTimer);jumpTimer=0;dragging=false;route++;status();
        }
        function commit(){
            if(panel!=='bar'||!dragging)return;
            // A new drag must supersede a slow response from this release.
            dragging=false;clearTimeout(jumpTimer);jumpTimer=0;var n=++route;
            call('position',{absolute:Math.min(info.length-1,+input.value)},function(r){
                if(route===n)jump(r.part,r.offset);
            },function(msg){if(route===n){cancel();notify(msg);}});
        }
        input.oninput=preview;input.onchange=commit;
        input.ontouchcancel=input.onpointercancel=cancel;
        input.setAttribute('data-control','seek');
        input._adjust=function(dir){
            input.value=clamp(+input.value+dir*Math.max(1,Math.floor(info.length/200)),0,+input.max);preview();
        };
        input._confirm=commit;
    }
    var categories=['type','light','layout','controls','display','more'];
    var labels={quick:'快捷设置',type:'字体排版',light:ns?'阅读背景':'亮度与背景',layout:'页面布局',controls:'翻页操作',display:'屏幕显示',more:'更多设置',fine:'精细排版',encoding:'TXT 编码'};
    function keyHint(){
        var map=S.shoulders(S.prefs.shoulders),labels=['L','R','ZL','ZR'],text=[];
        map.forEach(function(action,i){
            var caption={out:'减小',in:'放大',prev:'上页',next:'下页',left:'向左',right:'向右'}[action];
            if(caption)text.push(labels[i]+caption);
        });
        return text.join(' · ')||'沿用原键位';
    }
    var keySaving=false;
    function saveShoulders(preset,order){
        if(keySaving)return;
        keySaving=true;
        var fields={shoulders:preset,zoomOrder:order};
        S.call('prefs',{book:'',fields:fields,version:S.view.preferenceVersion},function(next){
            keySaving=false;
            S.view.preferenceVersion=next.version;delete next.version;
            S.view.prefs=S.prefs=next;S.extend(S.view.custom,fields);S.configInput();
            if(S.control)S.control.stop();
            if(!active())return;
            if(panel==='shoulders')shoulderMenu();
            notify('已应用 · '+keyHint());
        },function(msg){keySaving=false;if(active())notify(msg);});
    }
    function shoulderMenu(){
        dialog('shoulders','全局翻页肩键');
        el('p',sheet,'',keyHint()+'。漫画和小说共用。');
        [1,2,0].forEach(function(i){
            btn(sheet,['沿用自定义按键','ZL / ZR 翻页','L / R 翻页'][i],function(){saveShoulders(i,S.prefs.zoomOrder);},
                'pn-option pn-line'+(S.prefs.shoulders===i?' pn-active':''));
        });
        if(S.prefs.shoulders)btn(sheet,'交换放大与缩小',function(){
            saveShoulders(S.prefs.shoulders,1-S.prefs.zoomOrder);
        },'pn-option pn-line');
        selected=1;
    }
    function options(k){
        if(!part||!shown||turning)return;
        dialog(k,labels[k]);
        var renderers=[];
        function refresh(){
            renderers.forEach(function(fn){fn();});
        }
        function set(key,value){
            if(key==='quiet'){prefs.header=prefs.footer=value?0:1;}
            else if(key==='follow')prefs[isNight()?'nightFollow':'follow']=value;
            else if(key==='preset'){
                var v=[[150,3,4],[155,6,ns?4:5],[195,10,8]][value];
                prefs.leading=v[0];prefs.paragraph=v[1];prefs.margin=v[2];
            }else if(key==='theme'){
                prefs.theme=value;prefs[isNight()?'night':'day']=value;
            }else if(key==='nightMode')prefs.theme=isNight()?prefs.day:prefs.night;
            else if(key==='brightness'){
                prefs[isNight()?'dark':'light']=value;prefs[isNight()?'nightFollow':'follow']=0;
            }else if(key==='ink')prefs[isNight()?'nightInk':'ink']=value;
            else prefs[key]=value;
            if(key==='motion'||key==='lite'){finishTurn();dropStage();}
            if(key==='ahead'){
                if(!value&&(!inflight||!inflight.demand))trim();
                else warm();
            }
            refresh();changed(key==='brightness'?'light':key);
        }
        function value(key){
            if(key==='quiet')return !prefs.header&&!prefs.footer?1:0;
            if(key==='follow')return prefs[isNight()?'nightFollow':'follow'];
            if(key==='brightness')return prefs[isNight()?'dark':'light'];
            if(key==='ink')return prefs[isNight()?'nightInk':'ink'];
            if(key==='nightMode')return isNight()?1:0;
            if(key==='preset'){
                var n=[150,155,195].indexOf(prefs.leading);
                return prefs.paragraph===[3,6,10][n]&&prefs.margin===[4,ns?4:5,8][n]?n:-1;
            }
            return prefs[key];
        }
        function adjust(row,key,lo,hi,step){
            row.setAttribute('data-control',key);
            row._adjust=function(dir){set(key,clamp(value(key)+dir*(step||1),lo,hi));};
        }
        function range(key,label,lo,hi,step,format){
            var row=el('div',sheet,'pn-range pn-line'),b=el('div',row,'pn-caption');
            el('span',b,'',label);var number=el('strong',b);
            var lane=el('div',row,'pn-lane');
            adjust(row,key,lo,hi,step);
            btn(lane,'−',function(){row._adjust(-1);}).setAttribute('tabindex','-1');
            var input=el('input',lane,'pn-slider');input.type='range';input.min=lo;input.step=step||1;
            input.setAttribute('aria-label',label);input.oninput=function(){set(key,+input.value);};
            btn(lane,'＋',function(){row._adjust(1);}).setAttribute('tabindex','-1');
            renderers.push(function(){
                var n=value(key);number.textContent=format?format(n):n;
                sliderValue(input,n,hi);
            });
        }
        function choice(key,label,choices){
            var row=el('div',sheet,'pn-choice pn-line'),list=[];
            adjust(row,key,0,choices.length-1);
            if(label)el('span',row,'',label);
            var segment=el('div',row,'pn-segment');
            choices.forEach(function(name,index){
                var b=btn(segment,name,function(){set(key,index);});
                if(key==='theme'){b.setAttribute('data-skin',index);b.setAttribute('aria-label',name);b.title=name;}
                list.push(b);
            });
            renderers.push(function(){
                list.forEach(function(b,i){b.classList.toggle('pn-selected',value(key)===i);b.setAttribute('aria-pressed',value(key)===i?'true':'false');});
            });
        }
        function toggle(key,label){
            var b=btn(sheet,undefined,function(){set(key,1-value(key));},'pn-option pn-line');
            el('span',b,'',label);el('i',b,'pn-switch');b.setAttribute('role','switch');
            b._adjust=function(dir){set(key,dir>0?1:0);};
            renderers.push(function(){b.setAttribute('aria-checked',String(!!value(key)));});
        }
        function link(label,fn,caption){
            var b=btn(sheet,undefined,fn,'pn-option pn-line');
            b.setAttribute('aria-label',label);el('span',b,'',label);if(caption)el('small',b,'',caption);icon(b,'right');return b;
        }
        function pct(n){return n+'%';}
        function fine(){
            range('leading','行距',120,260,5,function(n){return (n/100).toFixed(2);});
            range('spacing','字距',0,6,1);
            range('paragraph','段间距',0,24,1);
            range('margin','左右边距',0,15,1,pct);
            range('top','上边距',0,15,1,pct);
            range('bottom','下边距',0,15,1,pct);
            range('indent','首行缩进',0,2,1,function(n){return n+' 字';});
            range('heading','标题字号',100,175,5,pct);
            choice('align','对齐',['两端对齐','左对齐']);
        }
        if(k!=='fine'&&k!=='encoding'&&k!=='quick'){
            var navBar=el('div',sheet,'pn-cats');
            categories.forEach(function(cat){
                var b=btn(navBar,cat==='light'?(ns?'背景':'亮度'):labels[cat].slice(0,2),function(){options(cat);},cat===k?'pn-selected':'');
                b.setAttribute('aria-label',labels[cat]);
            });
            nav=function(dir){options(categories[(categories.indexOf(k)+dir+categories.length)%categories.length]);};
        }
        if(k==='quick'){
            range('size','字号',12,48,1);
            range('brightness','页面亮度',5,100,1,pct);
            choice('theme','',['纸张','纯白','浅绿','深灰','纯黑','浅灰']);
            choice('motion','翻页',['无动画','平移','覆盖']);
            toggle('quiet','隐藏页眉和页脚');
            link('更多设置',function(){options('more');});
        }else if(k==='type'){
            range('size','字号',12,48,1);
            var font=btn(sheet,undefined,function(){},'pn-option pn-line');font.disabled=true;
            el('span',font,'','字体');el('small',font,'','系统默认');
            choice('preset','排版',['紧凑','标准','舒适']);
            choice('columns','阅读',['自动','单栏','双栏','滚动']);
            link('精细排版',function(){options('fine');},'行距、缩进、边距');
        }else if(k==='fine')fine();
        else if(k==='light'){
            range('brightness',ns?'页面亮度':'亮度',5,100,1,pct);
            if(!ns)toggle('follow','跟随系统亮度');
            choice('theme','',['纸张','纯白','浅绿','深灰','纯黑','浅灰']);
            toggle('nightMode','夜间模式');
            choice('ink','文字',['柔和','标准','加深']);
            if(ns)el('p',sheet,'','仅调节阅读页面的明暗。');
        }else if(k==='layout'){
            choice('columns','页面',['自动','单栏','双栏','滚动']);
            range('gap','双栏间距',2,12,1,pct);toggle('divider','双栏分隔线');
            link('精细排版',function(){options('fine');});
            el('p',sheet,'','双栏空间不足时暂用单栏。横屏或调小字号可显示两栏。');
        }else if(k==='controls'){
            choice('motion','翻页',['无动画','平移','覆盖']);
            toggle('reverse','左右翻页反向');toggle('left','点左侧也翻下一页');
            range('zone','两侧点击区域',20,44,1,pct);
            choice('animation','动画速度',['慢速','标准','快速']);
            if(ns){
                choice('speed','连翻速度',['慢速','标准','快速']);
                toggle('lite','低性能模式');
                el('p',sheet,'','开启后暂停翻页动画，保留文字预读。');
                link('全局翻页肩键',function(){shoulderMenu();},keyHint());
            }
            else{
                toggle('pinch','双指调节字号');toggle('volume','音量键翻页');
                toggle('vertical','上下滑动翻页');toggle('swipeLight','左侧滑动调亮度');
                el('p',sheet,'','翻页模式下沿屏幕左侧上下滑动调亮度，滚动阅读保留原有手势。');
            }
        }else if(k==='display'){
            if(ns){
                link(w.ReaderScreen&&w.ReaderScreen.active()?'退出网页全屏':'进入网页全屏',function(){toggleFull();closePanel();});
                range('inset','底部安全区域',0,96,4,function(n){return n+' px';});
            }else{toggle('immersive','沉浸式全屏');toggle('awake','阅读时屏幕常亮');}
            toggle('quiet','隐藏页眉和页脚');
            toggle('remaining','显示本章剩余页数');
            toggle('header','显示章节名');toggle('footer',ns?'显示时间和进度':'显示时间、电量和进度');
        }else if(k==='encoding'){
            info.encodings.forEach(function(enc){
                btn(sheet,enc,function(){launch(false,enc);},'pn-option pn-line'+(enc===info.encoding?' pn-selected':''));
            });
        }else{
            toggle('ahead','小说预读');
            if(!prefetch)el('p',sheet,'','手机的全局预读已关闭。滚动到边缘时按需读取。');
            if(info.encoding!=='EPUB')link('TXT 编码',function(){options('encoding');},info.encoding);
            if(!ns&&native.push)link('推送至 NS2',push);
            link('应用新版推荐设置',function(){
                var initial=defaults();
                'size theme day ink nightInk inkVersion'.split(' ').forEach(function(field){prefs[field]=initial[field];});
                changed();if(ns)saveShoulders(1,0);else notify('已应用推荐字号、纸色和文字浓度');
            },ns?'含全局肩键':'保留其他设置');
            link('恢复本端默认排版',function(){
                var initial=defaults();
                'size leading spacing paragraph margin indent align heading top bottom columns divider gap theme day motion ink nightInk'.split(' ').forEach(function(field){prefs[field]=initial[field];});
                changed();notify('已恢复默认排版');
            });
            link('返回书架',exit);
            el('p',sheet,'',ns?keyHint()+'。上键目录，下键工具栏。菜单内左右调整，R 确认，L 返回，ZL / ZR 切换分类。':'轻触中间打开工具栏。轻触两侧或横滑翻页。');
        }
        refresh();
        if(menuMemory[k]===undefined)selected=k==='fine'||k==='encoding'||k==='quick'?1:7;
    }
    // Keep the reading cursor untouched while the finger is down. Preview
    // from the current typeset columns or an already received neighbour.
    var pinching=null,swipeDir=0,tracking=null,dragStart=0,touchAt=0,lightStart=0,gestureMode='';
    function discardDrag(){
        var g=tracking;if(!g)return;
        tracking=null;
        if(g.anim){g.anim.onfinish=null;g.anim.cancel();}
        g.mover.style.transform='';g.mover.classList.remove('pn-lift');
        if(g.preview===leaf){
            leaf.classList.remove('pn-outgoing');leaf.classList.add('pn-parked');
        }else if(g.preview.parentNode)g.preview.parentNode.removeChild(g.preview);
    }
    function springBack(){
        var g=tracking;
        if(!g||!g.mover.animate){discardDrag();return;}
        g.anim=g.mover.animate([{transform:g.mover.style.transform},
            {transform:'translateX('+(g.forward?0:-width)+'px)'}],{duration:130,easing:'ease-out',fill:'forwards'});
        g.anim.onfinish=function(){if(tracking===g)discardDrag();};
    }
    function trackPage(dx){
        var forward=dx<0,dir=(forward?1:-1)*(prefs.reverse?-1:1);
        if(tracking&&tracking.forward!==forward)discardDrag();
        if(!tracking){
            finishTurn();
            var at=page+dir,node,fit,preview;
            if(at>=0&&at<pages){
                fit=starts[at]||spread(at,flow);
                preview=leaf||copyWindow(false);
                node=preview.firstChild;
            }else{
                var b=pre[part.index+dir];
                if(!b)return;
                // Only use data the preloader has already admitted.
                preview=win.cloneNode(false);preview.setAttribute('aria-hidden','true');
                paper.insertBefore(preview,win);
                node=frameFor(b);node.style.cssText=flow.style.cssText;
                node.style.transform='none';preview.appendChild(node);
                node._pages=Math.max(1,Math.ceil((node.scrollWidth+gap-1)/stride));
                at=dir<0?node._pages-1:0;
                fit=spread(at,node);
            }
            placePage(node,at,fit);
            preview.classList.remove('pn-parked');preview.classList.add('pn-outgoing');
            var mover=forward?win:preview;mover.classList.add('pn-lift');
            tracking={forward:forward,preview:preview,mover:mover};
        }
        tracking.fraction=Math.min(1,Math.abs(dx)/width);
        var left=width*(forward?-tracking.fraction:tracking.fraction-1);
        tracking.mover.style.transform='translateX('+left+'px)';
    }
    function pinchDistance(e){
        var a=e.touches[0],b=e.touches[1];return Math.sqrt(Math.pow(a.clientX-b.clientX,2)+Math.pow(a.clientY-b.clientY,2));
    }
    win.addEventListener('touchstart',function(e){
        discardDrag();dragStart=0;touchAt=Date.now();gestureMode='';
        lightStart=prefs?(isNight()?prefs.dark:prefs.light):75;
        touchNow();pendingY=-1;touch=e.touches.length===1?e.touches[0]:null;swipeDir=0;
        if(e.touches.length===2&&prefs&&prefs.pinch){
            pinching={size:prefs.size,at:pinchDistance(e)||1};flushScroll();e.preventDefault();
        }
    },{passive:false});
    win.addEventListener('touchmove',function(e){
        if(pinching&&e.touches.length===2){
            e.preventDefault();var size=clamp(Math.round(pinching.size*pinchDistance(e)/pinching.at),12,48);
            if(size!==prefs.size){prefs.size=size;changed('size');notify('字号 '+size,650);}
        }else if(!ns&&touch&&shown&&!turning&&!panel&&!scroll&&e.touches.length===1){
            var dx=e.touches[0].clientX-touch.clientX,dy=e.touches[0].clientY-touch.clientY;
            if(!gestureMode&&Math.max(Math.abs(dx),Math.abs(dy))>=9){
                if(Math.abs(dx)>Math.abs(dy)*1.25)gestureMode='page';
                else if(prefs.swipeLight&&touch.clientX<win.getBoundingClientRect().left+width*.23)gestureMode='light';
                else gestureMode='vertical';
            }
            if(gestureMode==='light'){
                e.preventDefault();var level=clamp(Math.round(lightStart-dy*110/Math.max(1,win.clientHeight)),5,100);
                prefs[isNight()?'dark':'light']=level;prefs[isNight()?'nightFollow':'follow']=0;
                changed('light');notify('亮度  '+level+'%',600);
            }else if(gestureMode==='page'&&prefs.motion===2&&!prefs.lite){
                e.preventDefault();trackPage(dx);
            }
        }else if(touch&&scroll&&e.touches.length){
            swipeDir=e.touches[0].clientY<touch.clientY?1:-1;
            approach(swipeDir);
        }
    },{passive:false});
    win.addEventListener('touchcancel',function(){touch=pinching=null;discardDrag();suppressTap=Date.now()+400;});
    win.addEventListener('touchend',function(e){
        if(pinching){pinching=touch=null;suppressTap=Date.now()+450;return;}
        if(!touch||!e.changedTouches.length||!shown)return;
        var end=e.changedTouches[0],dx=end.clientX-touch.clientX,dy=end.clientY-touch.clientY;
        touch=null;
        if(Math.max(Math.abs(dx),Math.abs(dy))>12)suppressTap=Date.now()+450;
        if(gestureMode==='light'){suppressTap=Date.now()+450;return;}
        if(tracking){
            suppressTap=Date.now()+450;
            var distance=Math.abs(dx),fast=distance>25&&distance/Math.max(1,Date.now()-touchAt)>.45;
            if(tracking.forward!==(dx<0)||(!fast&&distance<width*.27)){springBack();return;}
            dragStart=tracking.fraction;discardDrag();
            step((dx<0?1:-1)*(prefs.reverse?-1:1),dx<0?1:-1);dragStart=0;return;
        }
        if(Math.abs(dx)>38&&Math.abs(dx)>Math.abs(dy)*1.3)step((dx<0?1:-1)*(prefs.reverse?-1:1),dx<0?1:-1);
        else if(!scroll&&prefs.vertical&&gestureMode!=='page'&&Math.abs(dy)>45)step(dy<0?1:-1);
    },{passive:true});
    win.addEventListener('wheel',function(e){if(scroll)approach(e.deltaY>0?1:-1);},{passive:true});
    paper.onclick=function(e){
        if(Date.now()<suppressTap||!shown||panel||turning)return;
        if(e.target._picture!==undefined){picture(e.target._picture);return;}
        var f=(e.clientX-win.getBoundingClientRect().left)/width;
        if(f<prefs.zone/100)step(prefs.left||prefs.reverse?1:-1);
        else if(f>1-prefs.zone/100)step(prefs.reverse?-1:1);
        else bar();
    };
    function key(action,held,logical){
        if(paused||d.hidden||/^Stick/.test(logical||'')||/^[ABXY]$/.test(logical||''))return true;
        touchNow();
        if(logical==='Plus')action='menu';
        if(logical==='Minus')action='bookmark';
        if(panel){
            if(directory){directory.key(action,held);return true;}
            var list=buttons(),b=list[selected],dir=action==='left'||action==='up'?-1:1;
            if(action==='back'||action==='prev'||action==='menu'){if(!held)back();}
            else if(action==='in'||action==='out'){
                if(nav&&!held)nav(action==='in'?1:-1);
                else if(panel==='bar'&&!held)chapter(action==='in'?1:-1);
            }else if(action==='ok'||action==='next'){
                if(!held&&b){if(b._confirm)b._confirm();else if(b._adjust&&b.tagName!=='BUTTON')closePanel();else b.click();}
            }else if(action==='left'||action==='right'){
                if(b&&b._adjust)b._adjust(dir);
                else focus(selected+dir);
            }else if(action==='up'||action==='down'){
                if(panel==='bar'){
                    var base=Array.prototype.indexOf.call(list,rowTools.firstChild);
                    if(action==='up')focus(selected>=base?Array.prototype.indexOf.call(list,quick):0);
                    else focus(selected<base?base:selected);
                }else focus(selected+dir);
            }
            return true;
        }
        if(action==='back'&&!held)exit();
        else if(!shown||turning)return true;
        else if(action==='left'||action==='prev'||action==='right'||action==='next'){
            if(held&&last-pressedAt<[355,190,95][prefs.speed])return true;
            pressedAt=last;
            step((action==='left'||action==='prev'?-1:1)*(prefs.reverse&&/left|right/.test(action)?-1:1),0,held);
        }else if(ns&&(action==='in'||action==='out')){
            flushScroll();finishTurn();
            prefs.size=clamp(prefs.size+(action==='in'?2:-2),12,48);
            changed('size');notify('字号  '+prefs.size,750);
        }else if(!held){
            if(action==='toc'||action==='up')toc();
            else if(action==='bookmark')toggleMark();
            else if(action==='menu')options('more');
            else if(action==='ok'||action==='down')bar();
        }
        return true;
    }
    state.key=key;
    state.moving=function(){return !!axisAt;};
    state.axis=function(x,y,t){
        if(paused||d.hidden||Math.max(Math.abs(x),Math.abs(y))<.29){
            axisAt=lastAxis=0;return;
        }
        var elapsed=axisAt?clamp(t-axisAt,1,45):16;axisAt=t;
        if(!shown||turning||!prefs)return;
        if(scroll&&Math.abs(y)>=Math.abs(x)&&!panel){
            touchNow();var dir=y<0?-1:1;
            direction=dir;win.scrollTop+=dir*Math.max(1,Math.pow(Math.abs(y),1.7)*[.42,.85,1.5][prefs.speed]*elapsed);
            approach(dir);return;
        }
        if(Math.max(Math.abs(x),Math.abs(y))<.58||lastAxis&&t-lastAxis<(panel?185:[480,320,210][prefs.speed]))return;
        lastAxis=t;
        key(Math.abs(x)>Math.abs(y)?(x<0?'left':'right'):(y<0?'up':'down'),false,'axis');
    };
    state.back=back;
    state.discard=release;
    state.reconnect=function(){
        var recovery=info?{rev:rev,stamp:info.stamp,encoding:info.encoding,
            style:(styleDirty||styleBusy||styleFailed)?clone(prefs):null}:null;
        if(recovery&&shown&&part&&!turning&&!other&&(unsent||saveBusy||queued||dirtyPosition)){
            recovery.position={part:part.index,offset:offset};
        }
        launch(false,null,recovery);
    };
    function visibility(){
        if(!active())return;
        if(paused||d.hidden){
            touch=pinching=null;discardDrag();finishTurn();axisAt=0;
            flushScroll();if(styleDirty)flushStyle();
            if(!inflight||!inflight.demand)trim();else{dropStage();pre={};}
            if(scroll&&part)surround();
            pictures.forEach(function(img){img.removeAttribute('src');img._seen=false;});
        }else{touchNow();if(pendingDisplay){pendingDisplay=false;save();}warm();illustrations();}
        heartbeat();
    }
    state.pause=function(value){paused=value;visibility();};
    resize=function(){
        clearTimeout(sizeTimer);sizeTimer=setTimeout(function(){
            if(active()&&part&&shown&&!turning){layout();if(directory)directory.repaint();}
        },90);
    };
    w.addEventListener('resize',resize);d.addEventListener('visibilitychange',visibility);
    d.addEventListener('fullscreenchange',resize);
    d.addEventListener('webkitfullscreenchange',resize);
    if(w.visualViewport)w.visualViewport.addEventListener('resize',resize);
    timer=setInterval(function(){if(!paused&&!d.hidden&&!turning)heartbeat();},2400);
    launch(begin);
}
w.PaperNovel={
    open:function(vol,begin,receipt){if(current)current.discard();make(vol,begin,receipt);},
    reply:reply,
    key:function(a,h,l){if(current)return current.key(a,h,l);},
    moving:function(){return !!(current&&current.moving());},
    axis:function(x,y,t){if(current)current.axis(x,y,t);},
    back:function(){if(!current)return false;current.back();return true;},
    discard:function(){if(current)current.discard();},
    reconnect:function(){if(current)current.reconnect();},
    pause:function(){if(current)current.pause(true);},
    resume:function(){if(current)current.pause(false);}
};
})(window,document);
