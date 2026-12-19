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
    var prefs,turning=false,saveBusy=false,queued=null,unsent=null,other=null,ignored=-1,closing=false;
    var direction=1,pre={},inflight=null,prefetch=true,renderId=0,panel='',selected=0,last=Date.now(),lastAxis=0;
    var timer,noticeTimer,scrollTimer,sizeTimer,resize,touch=null,suppressTap=0;
    var scroll=false,columns=1,gap=0,stride=0,width=0,page=0,pages=1,anchors=[],pictures=[];
    var root=el('section',d.body);root.id='pn';root.setAttribute('aria-label','小说阅读器');
    var head=el('div',root,'pn-head');
    btn(head,'‹ 书架',exit);
    var meta=el('div',head,'pn-title'),name=el('div',meta,'pn-meta','纸渡 · 小说'),title=el('div',meta,'','正在打开…');
    btn(head,'目录',function(){toc();});btn(head,'排版',options);
    var win=el('div',root,'pn-window'),flow=el('div',win,'pn-page');
    var track=el('div',el('div',root,'pn-track')),foot=el('div',root,'pn-foot');
    var prev=btn(foot,'‹ 上一页',function(){step(-1);});
    var place=el('span',foot,'pn-place','正在读取章节');
    var next=btn(foot,'下一页 ›',function(){step(1);});
    var layer=el('div',root,'pn-panel'),sheet=el('div',layer,'pn-sheet'),note=el('div',root,'pn-note');
    layer.hidden=note.hidden=true;
    if(S){
        S.novel=true;S.dropCovers();S.$('shell').hidden=true;
        root.style.bottom=S.$('shell').style.bottom;root.style.top=S.$('shell').style.top;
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
        pre={};
        if(inflight&&inflight.cancel)inflight.cancel();
        inflight=null;
    }
    function release(){
        if(!active())return;
        epoch++;trim();current=null;
        clearInterval(timer);clearTimeout(sizeTimer);clearTimeout(noticeTimer);clearTimeout(scrollTimer);
        w.removeEventListener('resize',resize);
        d.removeEventListener('visibilitychange',visibility);
        if(root.parentNode)root.parentNode.removeChild(root);
        clear(root);part=info=other=null;anchors=[];pictures=[];callbacks={};
        if(S)S.novel=false;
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
        if(scroll&&part&&scrollTimer)scrollPosition();
        if(saveBusy||queued){closing=true;notify('正在保存位置');return;}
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
    function launch(first,encoding){
        epoch++;trim();turning=true;closePanel();
        clearTimeout(scrollTimer);scrollTimer=null;
        var input={vol:volume,begin:!!first};
        if(S&&S.volumes[volume])input.stamp=S.volumes[volume].vol.stamp;
        if(encoding)input.encoding=encoding;
        call('open',input,function(r){
            trim();part=null;loadingImage=false;token=r.token;info=r;rev=r.rev;other=null;ignored=-1;
            queued=unsent=null;saveBusy=closing=false;prefetch=r.prefetch;
            prefs={size:S?24:20,line:18,spacing:0,margin:5,columns:S?0:1,theme:0,font:0,indent:2,paragraph:7};
            Object.keys(r.prefs).forEach(function(k){prefs[k]=r.prefs[k];});
            name.textContent=r.title+(r.author?' · '+r.author:'');
            shown=false;turning=false;
            go(r.part,r.offset);
            if(r.changed)notify('文件已更新，已定位到原章节开头');
        },function(msg){failure(msg,function(){launch(first,encoding);});});
    }
    function visibleState(){
        return !paused&&!d.hidden&&shown&&!panel&&!turning&&(!S||S.online);
    }
    function heartbeat(){
        if(!active()||!token||!info)return;
        var base=rev;
        call('state',{active:visibleState(),idle:Math.max(0,Date.now()-last)},function(r){
            if(prefetch!==r.prefetch){
                prefetch=r.prefetch;
                if(prefetch)warm();else if(inflight&&inflight.demand)pre={};else trim();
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
            else if(closing)leave();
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
        if(!active()||!visibleState()||!prefetch||!part||inflight||closing)return;
        var order=targets(),bytes=0;
        Object.keys(pre).forEach(function(k){if(order.indexOf(+k)<0)delete pre[k];else bytes+=cost(pre[k]);});
        for(var i=0;i<order.length;i++)if(!pre[order[i]]){
            var index=order[i],job=inflight={index:index};
            job.cancel=call('block',{part:index},function(b){
                if(inflight!==job)return;
                inflight=null;
                if(job.demand){job.demand(b);return;}
                if(!paused&&!d.hidden&&prefetch&&targets().indexOf(index)>=0&&bytes+cost(b)<=524288)pre[index]=b;
                warm();
            },function(){
                if(inflight!==job)return;
                inflight=null;if(job.retry)job.retry();
            });
            break;
        }
    }
    function go(index,where){
        if(!info||turning||closing||index<0||index>=info.parts)return;
        if(part)direction=index>=part.index?1:-1;
        turning=true;clearTimeout(scrollTimer);scrollTimer=null;
        function render(b){
            if(!active())return;
            var old=part;
            if(old&&old.index!==b.index)pre[old.index]=old;
            part=b;delete pre[index];turning=false;
            var order=targets();
            Object.keys(pre).forEach(function(k){if(order.indexOf(+k)<0||!prefetch)delete pre[k];});
            offset=where===-1?b.start+b.text.length-1:clamp(where||0,b.start,b.start+b.text.length-1);
            title.textContent=b.title;shown=false;layout();
            if(where===-1){offset=firstVisible();status();}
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
    function build(){
        clear(flow);anchors=[];pictures=[];
        var text=part.text,marks=part.marks,i=0,m=0,para=null,frag=d.createDocumentFragment();
        function line(){
            para=el('div',frag);
            para.style.marginBottom=prefs.paragraph+'px';
            if((i||!part.start)&&text.charAt(i)!=='\u3000'&&text.charAt(i)!==' ')para.style.textIndent=prefs.indent+'em';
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
                pictures.push(node);
            }else{
                var parent=kind?el(kind===1?'strong':kind===2?'em':'span',para,kind===3?'pn-ch':''):para;
                if(kind===3)para.style.textIndent='0';
                node=d.createTextNode(text.substring(i,end));parent.appendChild(node);
            }
            anchors.push({lo:i,hi:end,node:node});i=end;
        }
        flow.appendChild(frag);
    }
    function glyph(i){
        var l=0,h=anchors.length-1;
        while(l<h){var m=(l+h)>>1;if(anchors[m].hi<=i)l=m+1;else h=m;}
        var a=anchors[l];if(!a)return 0;
        var box,origin=flow.getBoundingClientRect();
        if(a.node.nodeType===3){
            var n=clamp(i,a.lo,a.hi-1)-a.lo,r=d.createRange();
            r.setStart(a.node,n);r.setEnd(a.node,n+1);
            box=r.getClientRects()[0]||a.node.parentNode.getBoundingClientRect();
        }else box=a.node.getBoundingClientRect();
        return scroll?box.top-origin.top:Math.floor((box.left-origin.left+gap/2)/stride);
    }
    function firstVisible(){
        var needle=scroll?win.scrollTop:page,lo=0,hi=part.text.length-1;
        if(needle<=0||!anchors.length)return part.start;
        while(lo<hi){
            var mid=(lo+hi)>>1;
            if(glyph(mid)<needle-.5)lo=mid+1;else hi=mid;
        }
        while(lo<part.text.length-1&&part.text.charAt(lo)==='\n')lo++;
        if(lo&&/[\udc00-\udfff]/.test(part.text.charAt(lo)))lo--;
        return part.start+lo;
    }
    var loadingImage=false,scrollTarget=-1,pendingDisplay=false;
    function illustrations(){
        if(!active()||!pictures.length||paused||d.hidden)return;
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
            if(target._seen&&flow.contains(target)){
                if(r)target.src='data:image/jpeg;base64,'+r.jpeg;
                else target.alt='插图不可用';
            }
            illustrations();
        }
        call('picture',{picture:target._picture},finish,function(){finish(null);});
    }
    function status(){
        var pc=atEnd()?100:Math.min(99,Math.floor((part.absolute+offset-part.start)*100/info.length));
        place.textContent=(part.chapter+1)+' / '+info.chapters+' 章'+(scroll?'':' · '+(page+1)+' / '+pages+' 屏')+' · '+pc+'%';
        track.style.width=pc+'%';
        prev.disabled=!part.index&&(scroll?win.scrollTop<1:!page);
        next.disabled=atEnd();illustrations();
    }
    function position(){
        flow.style.transform=scroll?'none':'translateX('+(-stride*page)+'px)';
        win.scrollLeft=0;
    }
    function layout(){
        if(!part)return;
        if(S){root.style.bottom=S.$('shell').style.bottom;root.style.top=S.$('shell').style.top;}
        renderId++;clearTimeout(scrollTimer);scrollTimer=null;
        root.setAttribute('data-skin',prefs.theme);
        scroll=prefs.columns===3;
        win.style.marginLeft=win.style.marginRight=prefs.margin+'%';
        win.style.overflowY=scroll?'auto':'hidden';
        win.style.touchAction=scroll?'pan-y':'none';
        width=win.clientWidth;gap=Math.round(Math.max(22,width*.05));
        columns=prefs.columns===2||(!prefs.columns&&width>=750)?2:1;
        if(width<8*prefs.size+gap)columns=1;
        win.className='pn-window'+(columns===2?' pn-two':'');
        var s=flow.style;
        s.fontSize=prefs.size+'px';s.lineHeight=prefs.line/10;s.letterSpacing=prefs.spacing+'px';
        s.fontFamily=['system-ui,sans-serif','"Noto Serif CJK SC",serif','monospace'][prefs.font];
        s.height=scroll?'auto':win.clientHeight+'px';s.width=scroll?'100%':width+'px';
        s.columnCount=s.webkitColumnCount=scroll?'auto':String(columns);
        s.columnGap=s.webkitColumnGap=gap+'px';
        stride=width+gap;page=0;position();build();
        pages=scroll?1:Math.max(1,Math.ceil((flow.scrollWidth+gap-1)/stride));
        var point=glyph(offset-part.start);
        if(scroll){win.scrollTop=point;scrollTarget=win.scrollTop;}
        else{win.scrollTop=0;page=clamp(point,0,pages-1);position();}
        status();
    }
    function scrollPosition(){
        clearTimeout(scrollTimer);scrollTimer=null;
        if(!part||!scroll||!shown||turning)return;
        var old=offset;offset=firstVisible();status();if(old!==offset)save();
    }
    win.onscroll=function(){
        if(!scroll||!shown||turning||Math.abs(scrollTarget-win.scrollTop)<.5)return;
        touchNow();scrollTarget=-1;clearTimeout(scrollTimer);
        scrollTimer=setTimeout(scrollPosition,140);
    };
    function step(dir){
        if(!shown||turning||closing||panel)return;
        touchNow();direction=dir;
        if(scroll){
            var y=win.scrollTop;
            win.scrollTop+=dir*Math.max(30,win.clientHeight-prefs.size*prefs.line/10);
            if(Math.abs(y-win.scrollTop)>1){scrollTarget=win.scrollTop;scrollPosition();warm();return;}
        }else if(page+dir>=0&&page+dir<pages){
            page+=dir;position();offset=firstVisible();status();save();warm();return;
        }
        go(part.index+dir,dir<0?-1:0);
    }
    function chapter(dir){
        if(!part||turning)return;
        var n=part.chapter+dir;
        if(n<0||n>=info.chapters){notify(n<0?'已是第一章':'已是最后一章');return;}
        closePanel();
        call('locate',{chapter:n,offset:0},function(r){go(r.part,0);});
    }
    function buttons(){return sheet.querySelectorAll('button:not(:disabled)');}
    function focus(i){
        var list=buttons();if(!list.length)return;
        selected=clamp(i,0,list.length-1);
        for(var n=0;n<list.length;n++)list[n].classList.toggle('pn-focus',n===selected);
        var b=list[selected],p=b.getBoundingClientRect(),r=sheet.getBoundingClientRect();
        if(p.bottom>r.bottom)sheet.scrollTop+=p.bottom-r.bottom+16;
        if(p.top<r.top)sheet.scrollTop-=r.top-p.top+16;
    }
    function closePanel(){
        panel='';layer.hidden=true;clear(sheet);selected=0;
        if(active()&&part)warm();
    }
    function dialog(k,label){
        if(scrollTimer)scrollPosition();
        panel=k;selected=0;clear(sheet);sheet.className='pn-sheet';layer.hidden=false;
        var row=el('div',sheet,'pn-row');
        el('h2',row,'',label);
        if(k!=='error'&&k!=='conflict')btn(row,'关闭',closePanel);
        sheet.scrollTop=0;tick(function(){if(active()&&panel===k)focus(selected);});
    }
    function back(){
        if(panel==='conflict'){ignored=other.rev;other=unsent=null;closePanel();}
        else if(panel&&panel!=='error')closePanel();
        else exit();
    }
    layer.onclick=function(ev){if(ev.target===layer)back();};
    function picture(index){
        dialog('image',index<0?'封面':'插图');sheet.className='pn-big';
        var image=el('img',sheet);image.alt='正在载入';image.onclick=closePanel;
        call('picture',{picture:index},function(r){if(sheet.contains(image))image.src='data:image/jpeg;base64,'+r.jpeg;},
            function(){image.alt='无法读取图片';});
    }
    function toc(n){
        if(!part||!info||turning)return;
        if(typeof n!=='number')n=Math.floor(part.chapter/60)*60;
        dialog('toc','目录 · 共 '+info.chapters+' 章');
        var row=el('div',sheet,'pn-row');
        if(n>0)btn(row,'前 60 章',function(){toc(n-60);});
        if(n+60<info.chapters)btn(row,'后 60 章',function(){toc(n+60);});
        if(info.cover)btn(row,'查看封面',function(){picture(-1);});
        call('toc',{start:n},function(r){
            if(panel!=='toc'||!sheet.contains(row))return;
            var index=buttons().length;
            r.rows.forEach(function(c,i){
                if(c.index===part.chapter)selected=index+i;
                btn(sheet,c.name,function(){closePanel();go(c.first,0);},
                    'pn-chapter'+(c.index===part.chapter?' pn-selected':''));
            });
            focus(selected||index);
        });
    }
    function options(){
        if(!info||!part||turning)return;
        dialog('options','阅读排版');
        var main=el('div',sheet,'pn-row');
        btn(main,'返回书架',exit);
        btn(main,'上一章',function(){chapter(-1);});
        btn(main,'下一章',function(){chapter(1);});
        btn(main,'目录',function(){toc();});
        function set(key,value,b){
            var pos=Array.prototype.indexOf.call(buttons(),b),y=sheet.scrollTop;
            prefs[key]=value;layout();options();sheet.scrollTop=y;focus(pos);
            call('style',{prefs:clone(prefs)},function(){},function(){notify('排版设置暂未保存');});
        }
        function amount(key,label,lo,hi,fmt){
            var row=el('div',sheet,'pn-row pn-item'),n=prefs[key];
            el('span',row,'',label+'　'+(fmt?fmt(n):n));
            var less=btn(row,'−',function(){if(n>lo)set(key,n-1,less);});
            var more=btn(row,'＋',function(){if(n<hi)set(key,n+1,more);});
        }
        function choose(key,labels){
            var row=el('div',sheet,'pn-row pn-item');
            labels.forEach(function(label,i){
                var b=btn(row,label,function(){set(key,i,b);},i===prefs[key]?'pn-selected':'');
            });
        }
        choose('theme',['纸色','白色','护眼','夜间','纯黑']);
        choose('columns',['自动','单栏','双栏','滚动']);
        choose('font',['黑体','宋体','等宽']);
        amount('size','字号',14,48);amount('line','行距',13,26,function(n){return (n/10).toFixed(1);});
        amount('spacing','字距',0,6);amount('paragraph','段距',0,20);
        amount('margin','页边距',0,12,function(n){return n+'%';});amount('indent','首行缩进',0,2);
        if(info.encoding!=='EPUB'){
            el('p',sheet,'','TXT 编码 · '+info.encoding);
            var row=el('div',sheet,'pn-row');
            info.encodings.forEach(function(k){btn(row,k,function(){launch(false,k);},k===info.encoding?'pn-selected':'');});
        }
        el('p',sheet,'',S?'左右或 L / R 翻页，上键打开目录，下键打开排版。菜单内按 R 选择，按 L 返回。':
            '轻触左右两侧或横滑翻页，轻触中间打开排版。');
    }
    win.addEventListener('touchstart',function(e){
        touchNow();touch=e.touches.length===1?e.touches[0]:null;
    },{passive:true});
    win.addEventListener('touchend',function(e){
        if(!touch||!e.changedTouches.length)return;
        var end=e.changedTouches[0],dx=end.clientX-touch.clientX,dy=end.clientY-touch.clientY;
        touch=null;
        if(Math.max(Math.abs(dx),Math.abs(dy))>16)suppressTap=Date.now()+450;
        if(Math.abs(dx)>38&&Math.abs(dx)>Math.abs(dy)*1.3)step(dx<0?1:-1);
        else if(!scroll&&Math.abs(dy)>45)step(dy<0?1:-1);
    },{passive:true});
    win.onclick=function(e){
        if(Date.now()<suppressTap||!shown)return;
        if(e.target._picture!==undefined){picture(e.target._picture);return;}
        var f=(e.clientX-win.getBoundingClientRect().left)/width;
        if(f<.33)step(-1);else if(f>.67)step(1);else options();
    };
    function key(action,held,logical){
        if(paused||d.hidden||/^Stick/.test(logical||''))return true;
        touchNow();
        if(panel){
            if(action==='back'||action==='prev'||action==='out'){if(!held)back();}
            else if(action==='ok'||action==='next'||action==='in'){
                var b=buttons()[selected];if(b&&!held)b.click();
            }else if(action==='up'||action==='left')focus(selected-1);
            else if(action==='down'||action==='right')focus(selected+1);
            return true;
        }
        if(action==='back'&&!held)exit();
        else if(action==='left'||action==='prev')step(-1);
        else if(action==='right'||action==='next')step(1);
        else if(!held){
            if(action==='toc'||action==='up')toc();
            else if(action==='in'||action==='out')chapter(action==='in'?1:-1);
            else if(action==='ok'||action==='menu'||action==='down')options();
        }
        return true;
    }
    state.key=key;
    state.axis=function(x,y,t){
        if(Math.max(Math.abs(x),Math.abs(y))<.58){lastAxis=0;return;}
        if(lastAxis&&t-lastAxis<300)return;
        lastAxis=t;
        if(panel)key((Math.abs(x)>Math.abs(y)?x:y)<0?'up':'down');
        else step((Math.abs(x)>Math.abs(y)?x:y)<0?-1:1);
    };
    state.back=back;
    state.discard=release;
    state.reconnect=function(){
        if(unsent||saveBusy)notify('已重新连接，将恢复手机上已确认的位置');
        launch(false);
    };
    function visibility(){
        if(!active())return;
        if(paused||d.hidden){
            if(scrollTimer)scrollPosition();
            if(!inflight||!inflight.demand)trim();else pre={};
            pictures.forEach(function(img){img.removeAttribute('src');img._seen=false;});
        }else{touchNow();if(pendingDisplay){pendingDisplay=false;save();}warm();illustrations();}
        heartbeat();
    }
    state.pause=function(value){paused=value;visibility();};
    resize=function(){
        clearTimeout(sizeTimer);sizeTimer=setTimeout(function(){
            if(active()&&part&&shown&&!turning)layout();
        },90);
    };
    w.addEventListener('resize',resize);d.addEventListener('visibilitychange',visibility);
    timer=setInterval(function(){if(!paused&&!d.hidden&&!turning)heartbeat();},2400);
    launch(begin);
}
w.PaperNovel={
    open:function(vol,begin,receipt){if(current)current.discard();make(vol,begin,receipt);},
    reply:reply,
    key:function(a,h,l){if(current)return current.key(a,h,l);},
    axis:function(x,y,t){if(current)current.axis(x,y,t);},
    back:function(){if(!current)return false;current.back();return true;},
    discard:function(){if(current)current.discard();},
    reconnect:function(){if(current)current.reconnect();},
    pause:function(){if(current)current.pause(true);},
    resume:function(){if(current)current.pause(false);}
};
})(window,document);
