/* In-document preferences. The paper and the shelf retain their DOM and reading session. */
(function(S,D){
'use strict';
var el=S.el,btn=S.button,R=S.reader,panel=S.$('panel'),api=window.ReaderInput;
var sections=['阅读方式','翻页与操作','画质与外观','连接与排查','阅读统计','缓存'];
var names={layout:'页面排列',direction:'哪边是下一页',repeat:'按住连翻',delay:'按住多久开始连翻',interval:'每隔多久翻一页',
    fit:'页面大小',order:'并排时先看哪边',spread:'原书已经拼好了吗',offset:'从哪页开始拼',crop:'裁掉白边',minimap:'位置小地图',
    theme:'NS2 主题',toolbar:'工具栏收起时间',folio:'页码',pixels:'最长边',jpeg:'压缩质量'};
var choices={layout:['自动','单页','双页','横屏单页','上下连读'],direction:['右方向键','左方向键'],order:['右页','左页'],
    fit:['自动','完整显示','适高','适宽'],spread:['自动识别','已经拼好','每张只有一页'],offset:['第 2 页','第 3 页'],
    shoulders:['恢复原键位','ZL / ZR','L / R']};
var info={layout:['横屏时尝试并排，已拼好的跨页图保持完整。','每次看一张原图。','把两张相邻的原图并排显示。','一页铺满宽度。上下短按移动约一屏，按住滚动，到页底停住。','往下滚动就能接着看下一页，往上滚动可以回看。'],
    direction:['按右看下一页，按左看上一页。','按左看下一页，按右看上一页。'],
    fit:['按画面比例调整。','整页都能看到，四周可能留空。','页面过宽时可以左右拖动。','上下拖动看完这一页。'],
    offset:['封面单独看，第 2、3 页放一起。','第 3、4 页放一起。'],
    order:['较早的一页在右边。翻页键不变。','较早的一页在左边。翻页键不变。'],
    mode:'条漫保留原有纵向滚动和图内进度。PDF 按普通漫画处理。',
    seam:'缩放时页缝保持原宽。双页间距和条漫不受影响。',rotation:'阅读工具栏与设置一起旋转，按键方向不变。',
    spread:'已经拼好的跨页图整张显示，不再拼接。',crop:'可保留原图、自动识别或手动调整四边。',
    touch:'两侧各占三成，中间打开工具栏。放大后先平移，松手后再向边缘外滑动翻页。',
    repeat:'按下立即翻一页，按住后按所选节奏继续翻。',delay:'时间越长，越晚开始连续翻页。',interval:'间隔越长，翻得越慢。加速模式使用此起始间隔。',
    quality:'高清需要更多传输时间。自定义可调整最长边和压缩质量。',minimap:'移动或缩放时短暂显示当前视野的位置。',
    inertia:'只影响手指松开后的滑行，不改变按住时的移动距离。',panSpeed:'放大或临时放大后，用任一摇杆平移画面。',scrollSpeed:'横屏单页、连读和条漫的连续移动速度。',fullscreen:'打开会申请网页全屏。系统底栏是否收起需目视确认。',
    inset:'仅当底栏遮挡了画面才增加留白。',windowNotice:'从打开书架网页起按 19 分 40 秒估算，预留约 20 秒。最后 30 秒显示倒计时。',resume:'重新连接后，能识别上次的已保存位置时直接回到原页。主动回书架后不再自动打开。'};
var state,defs={},list=[],cats=[],rows,nav,tip,preview,capture,raw,lastScreen='',owned=false,requested=false;
var attempted=false,manualExit=false,retryGesture=false,readingEpoch=0,activeBefore=ReaderScreen.active();
var resumed=false,tapHint=null,tapStart=null;
function hideTap(){
    if(tapHint&&tapHint.parentNode)tapHint.parentNode.removeChild(tapHint);
    tapHint=null;tapStart=null;
}
function showTap(){
    var host=S.novel?S.$('pn'):S.reading?S.$('readerSpace'):null;
    if(!resumed||!retryGesture||!host||!S.online||S.blocked||S.rebinding||S.modal||S.panel||
        !S.prefs.fullscreen||manualExit||ReaderScreen.active()||D.hidden){hideTap();return;}
    if(tapHint&&tapHint.parentNode===host)return;
    hideTap();
    tapHint=el('div',host,'','点击任意位置全屏');
    tapHint.id='pfResumeTap';tapHint.setAttribute('role','status');
}
function display(){
    showTap();
    D.body.classList.toggle('hidePointer',S.reading&&!S.panel&&!S.modal);
    if(!S.working&&!S.prefs.fullscreen&&owned&&ReaderScreen.active()&&!requested)full(false,false);
}
function leaveReading(){
    readingEpoch++;attempted=manualExit=retryGesture=resumed=false;hideTap();
}
function reconnected(){
    if(!(S.reading||S.novel)||!S.prefs.fullscreen||manualExit||ReaderScreen.active())return;
    resumed=true;
    if(retryGesture||requested){showTap();return;}
    attempted=false;enterReading(true);
}
function enterReading(reentry){
    if(reentry)resumed=true;
    if(!S.prefs.fullscreen||attempted||manualExit||ReaderScreen.active()||requested)return;
    attempted=true;full(false,true,true,true);
}
function stateChanged(){
    if(activeBefore&&!ReaderScreen.active()){
        manualExit=true;retryGesture=false;owned=false;
        S.report('fullscreen',{code:4});
    }
    activeBefore=ReaderScreen.active();
    if(activeBefore)retryGesture=false;
    display();
}
S.listen(D,'fullscreenchange',stateChanged);S.listen(D,'webkitfullscreenchange',stateChanged);
// A single tap anywhere can activate fullscreen after a portal return.
D.addEventListener('touchstart',function(e){
    tapStart=tapHint&&e.touches.length===1?e.touches[0]:null;
},{capture:true,passive:true});
D.addEventListener('touchmove',function(e){
    if(!tapStart)return;
    var p=e.touches[0];
    if(e.touches.length!==1||Math.abs(p.clientX-tapStart.clientX)>12||
        Math.abs(p.clientY-tapStart.clientY)>12)tapStart=null;
},{capture:true,passive:true});
S.listen(D,'touchcancel',function(){tapStart=null;});
S.listen(D,'visibilitychange',showTap);
function gesture(e){
    if(!retryGesture||!e.isTrusted||requested||manualExit||ReaderScreen.active()||
        !(S.reading||S.novel)||!S.prefs.fullscreen||S.panel||S.modal||D.hidden||S.busy)return;
    if(e.type==='keydown'&&(e.repeat||!/^Arrow(Up|Down|Left|Right)$/.test(e.key)))return;
    // Only a prompted tap is reserved. A swipe, arrow or ordinary book
    // opening keeps its original action. Keep the call in the trusted event.
    if(tapHint&&e.type!=='keydown'){
        var touch=e.type==='touchend',p=touch&&e.changedTouches[0];
        var single=touch&&tapStart&&!e.touches.length&&p&&p.identifier===tapStart.identifier&&
            Math.abs(p.clientX-tapStart.clientX)<=12&&Math.abs(p.clientY-tapStart.clientY)<=12;
        if(!touch||single){
            if(e.cancelable)e.preventDefault();
            if(touch&&S.reading&&S.endGestures)S.endGestures();
            if(!touch)e.stopImmediatePropagation();
        }
    }
    retryGesture=false;hideTap();full(false,true,true,true,true);
}
['touchend','click','keydown'].forEach(function(name){D.addEventListener(name,gesture,{capture:true,passive:false});});
function full(plain,on,fromSwitch,automatic,retry){
    if(requested||ReaderScreen.active()===on)return;
    var epoch=readingEpoch;
    requested=true;retryGesture=false;hideTap();
    ReaderScreen.attempt(function(v){
        requested=false;owned=on&&v.after.active&&!!fromSwitch;
        activeBefore=v.after.active;
        lastScreen=v.result+' · '+v.before.inner.join('×')+' → '+v.after.inner.join('×');
        S.report('fullscreen',{code:v.after.active?1:!on?4:v.method==='未提供'?3:2,
            count:retry?2:1,width:v.after.inner[0],height:v.after.inner[1]});
        if(epoch!==readingEpoch){
            if(S.reading||S.novel)enterReading();
            return;
        }
        if(automatic){
            retryGesture=!!(!retry&&on&&!v.after.active&&!manualExit&&v.method!=='未提供'&&S.prefs.fullscreen);
            showTap();
        }else if(!R.issue)S.toast(v.after.active?'网页已全屏，系统底栏请目视确认':on?'未进入全屏 · '+v.result:'已退出网页全屏',2900);
        if(S.panel==='settings'&&!S.working&&!preview&&!capture&&!raw)draw(rows.scrollTop);
    },plain);
}
function title(k){return names[k]||defs[k].name;}
function value(k,v){
    var d=defs[k],opt=choices[k]||d.options;
    if(opt)return opt[v];
    if(k==='delay'||k==='interval')return (v/1000)+' 秒';
    return v+(k==='pixels'?' 像素':k==='jpeg'?'':'%');
}
function mapping(n){
    if(!api)return "手柄模块暂不可用";
    var map=S.shoulders(n),out=[];
    map.forEach(function(act,i){out.push(api.labels[i]+' '+api.titles[api.actions.indexOf(act)]);});
    return out.join('   ·   ');
}
function lens(){
    if(!api)return "中央长按临时放大。";
    var keys=[];
    S.shoulders(S.prefs.shoulders).forEach(function(act,i){if(act==='in'||act==='out')keys.push(api.labels[i]);});
    if(!S.prefs.zoomHold)return '轻按缩放，长按连续调节。上下连读单独记住每本书的比例。';
    return (keys.length?'轻按缩放，按住 '+keys.join(' 或 ')+' 临时放大，松开收起。':'中央长按临时放大。')+'两根摇杆都能平移画面。同书翻页保留倍率，从右上角开始。';
}
function scope(){return state.global||!R.current?'':R.current.book;}
function values(){return S.effective(scope());}
function hint(k,v){
    var h=info[k];
    if(k==='stripZoom')return '100% 铺满宽度。实际缩放按书保存在手机，单本可恢复跟随全局。';
    if(k==='shoulders')return mapping(v)+(!S.prefs.zoomHold?'。漫画调整倍率，小说调整字号。':values().hold===4?'。临时放大已关闭。':'。按住任意缩放键临时放大。');
    if(k==='crop'&&values().layout===4)return '连读时只用当前可见内容估算左右白边。四边精调请选择手动。';
    if(k==='hold')return v===4?'仅保留普通缩放。':lens();
    if(k==='fullscreen')return info[k]+' '+(ReaderScreen.active()?'网页全屏中':(v?'阅读时自动申请':'网页未全屏'));
    return Array.isArray(h)?h[v]:h||'确认后保存，返回可取消选择。';
}
function focused(){
    var section=state.level===0,b=section?cats[state.cat]:list[state.index];
    if(!b)return;
    S.choose(b,panel);
    var container=section?nav:rows;
    var delta=b.offsetTop-container.scrollTop;
    if(!section&&state.cat===5&&!state.stack.length&&state.index===0&&delta+b.offsetHeight<container.clientHeight)container.scrollTop=0;
    else if(delta<3)container.scrollTop=b.offsetTop-5;
    else if(delta+b.offsetHeight>container.clientHeight-3)container.scrollTop=b.offsetTop+b.offsetHeight-container.clientHeight+5;
    tip.textContent=b.help||'向右查看选项，返回回到上一层。';
}
function row(name,label,help,fn,id,checked){
    var n=list.length,b=btn(rows,'',function(){
        if(S.working)return;
        if(state.level===0)state.level=1;
        state.index=n;focused();fn();
    },'option'+(checked?' applied':''));
    b.help=help;if(id)b.dataset.key=id;
    el('span',b,'optName',(checked?'✓  ':'')+name);
    if(label)el('b',b,'optValue',label);
    list.push(b);return b;
}
function enter(name,populate,index){
    state.stack.push({name:name,items:populate,index:state.index,scroll:rows.scrollTop});
    state.level=2;state.index=index||0;draw();
}
function back(){
    if(S.working)return;
    if(preview){preview=false;draw(state.peekScroll);return;}
    capture=raw=null;
    if(state.stack.length){
        var last=state.stack.pop();state.level=state.stack.length?2:1;state.index=last.index;draw(last.scroll);
    }else if(state.level===1){remember();state.level=0;restore();}
    else S.closePanel();
}
function visualChange(old,p){
    return 'layout rotation inset seam order gap offset fit crop left right top bottom mode spread quality pixels jpeg'.split(' ').some(function(key){return old[key]!==p[key];});
}
function apply(k,v,global){
    if(S.working)return;
    var book=global?'':scope(),old=R.current&&R.current.prefs;
    var previous=book?S.byId(book).prefs[k]:S.prefs[k];
    if(k==='fullscreen'){retryGesture=false;manualExit=!v;attempted=!!v;full(false,!!v,true);}
    S.working=true;
    function finish(ok){
        S.working=false;display();
        if(S.panel!=='settings')return;
        if(!ok&&k&&S.online&&!S.rebinding){
            S.working=true;
            S.applySetting(book,k,previous===undefined?null:previous,function(){
                S.working=false;display();back();S.toast('没能应用，已保留原设置',2900);
            },function(){S.working=false;S.toast('当前仍为原图，重新连接后请核对设置',3800);});
        }else if(!ok)S.toast('原图已保留，请重新连接后核对设置',3400);
        else if(state.stack.length)back();else draw();
    }
    S.applySetting(book,k,v,function(){
        display();S.interrupt('menu');
        if(S.control&&/^(shoulders|zoomOrder|zoomHold)$/.test(k))S.control.block();
        if(old&&R.current){
            var p=S.effective(R.current.book);
            if(visualChange(old,p)){
                S.redraw(false,null,finish);return;
            }
            R.current.prefs=p;
            if(k==='stripZoom'&&R.strip&&R.strip.continuous)S.zoom(p.stripZoom/100);
            S.paintPaper();S.number();S.configInput();
        }
        finish(true);
    },function(msg){
        S.working=false;display();S.toast(msg+'，请核对后重试',3300);
        // Reconcile with the winning revision while the same session is open.
        // A failed write must never roll back a newer phone edit.
        var current=R.current,owner=state;
        function refreshMenu(){
            if(S.panel==='settings'&&state===owner){state.stack=[];state.level=1;state.index=0;draw();}
        }
        S.sync(function(){
            if(S.working||S.busy||state!==owner||!current||current!==R.current||!S.item()){refreshMenu();return;}
            var actual=S.effective(current.book);
            if(visualChange(current.prefs,actual)){
                S.working=true;
                S.redraw(false,null,function(ok){
                    S.working=false;refreshMenu();
                    S.toast(ok?'已同步手机上的新设置':'当前画面未变，请重试',2600);
                });
            }else{current.prefs=actual;S.paintPaper();S.configInput();S.number();refreshMenu();}
        },function(){});

    });
}
function option(k){
    var d=defs[k],p=values(),v=p[k],book=scope(),independent=book&&!d.global&&S.byId(book).prefs[k]!==undefined;
    var text=value(k,v);
    if(k==='shoulders'&&!v){
        var acts=S.shoulders(0).join(' ');
        text=acts==='prev next out in'?'L / R':acts==='out in prev next'?'ZL / ZR':'自定义';
    }
    row(title(k), (d.global?'整个 NS2 · ':independent?'本书 · ':book&&!d.global?'跟随 · ':'')+text,hint(k,v),function(){
        var items=[],opt=choices[k]||d.options;
        if(opt)items=k==='shoulders'?[1,2,0]:opt.map(function(a,n){return n;});
        else{
            for(var i=d.min;i<=d.max;i+=d.step)items.push(i);
            if(items.indexOf(d.max)<0)items.push(d.max);
            if(items.indexOf(v)<0){items.push(v);items.sort(function(l,r){return l-r;});}
        }
        enter(title(k),function(){
            items.forEach(function(n){
                var choice=row(value(k,n),k==='shoulders'?mapping(n):n===v?'当前':'',hint(k,n),function(){
                    if(k==='crop'&&n===2&&book&&!R.strip){back();crop(true);}
                    else apply(k,n,d.global);
                },k+'-'+n,n===v);
                if(k==='paper')S.swatch(choice.firstChild,n);
            });
            if(independent)row('跟随默认设置',value(k,S.prefs[k]),'仅恢复这一项。',function(){apply(k,null);},'inherit');
        },items.indexOf(v));
    },k);
}
function crop(manual){
    var keep=state;
    S.afterCrop=function(){if(!S.reading||S.panel)return;state=keep;S.settingsPanel();draw();};
    S.editCrop(manual);
}
function inspectPad(){
    enter('按键检测',function(){
        row('停止检测','返回','按键与轴变化仅在此显示。',back);
        raw=el('pre',rows,'raw','轻按任意键或推动摇杆');
    });
}
function keys(edit){
    var cfg=S.keyConfig();
    if(!cfg||!api){S.toast('等待手柄连接');return;}
    enter(edit?'调整按键':'按键校准',function(){
        api.names.forEach(function(name,i){
            if(/^[ABXY]$/.test(name))return;
            var key=cfg.keys[name];
            row(api.labels[i],edit?api.titles[api.actions.indexOf(key.action)]:(key.confirmed?'已校准':'待确认'),
                edit?'先调整原键位。阅读时，已选的肩键预设优先。':'选择要校准的键。未选择的键保持原样。',function(){
                var next=JSON.parse(JSON.stringify(cfg));
                if(S.mappingTimes)S.extend(next,S.mappingTimes());
                function save(){
                    S.working=true;
                    S.control.save(next,function(ok){
                        S.working=false;if(!ok){S.toast('没能保存，请确认手柄连接');return;}
                        cfg=S.keyConfig();back();
                    });
                }
                if(edit){
                    enter('调整 '+api.labels[i],function(){
                        api.actions.forEach(function(act,n){
                            row(api.titles[n],'','确认后保存此动作。',function(){next.keys[name].action=act;save();},'',key.action===act);
                        });
                    },api.actions.indexOf(key.action));return;
                }
                enter('校准 '+api.labels[i],function(){
                    row('取消 / 跳过','','按下对应按键，松开后点按保存。',back);
                    var accept=row('保存校准','','一个通道只能对应一个按键。',save);
                    accept.disabled=true;
                    capture=function(src,down){
                        if(!down)return;
                        var field=src.charAt(0)==='k'?'key':'pad';
                        if(api.names.some(function(other){return other!==name&&next.keys[other][field]===src;})){
                            S.toast('该通道已被其他按键使用');return;
                        }
                        next.keys[name][field]=src;next.keys[name].confirmed=true;
                        accept.disabled=false;tip.textContent='已收到输入，点按保存或取消。';
                    };
                });
            });
        });
    });
}
function tools(){
    enter('更多排查工具',function(){
        row('按键检测与原始记录','查看','仅显示本次输入。',inspectPad);
        row('全屏记录',ReaderScreen.active()?'网页全屏中':'未全屏',lastScreen||'尚未申请。系统栏需目视确认。',function(){S.toast(lastScreen||info.fullscreen,3500);});
    });
}
function cacheOptions(){
    rows.classList.add("cacheView");
    var scan=S.cacheReport(false);
    var summary=el('div',rows,'cacheSummary');
    var status=el('div',summary,'cacheStatus');
    el('b',status,'','当前资源 · '+(scan.idle?'可清理 '+scan.idle+' 项':'没有闲置资源'));
    el('div',status,'',state.cacheMessage||(R.strip?'正在加载 '+scan.pending+' 项 · 已含在途预算':'书架封面离屏后自动释放'));
    var total=el('div',summary,'cacheTotal');
    el('strong',total,'',String(scan.active));el('span',total,'','项使用中');
    function mb(n){return (n/1048576).toFixed(1);}
    var sizes=el('div',rows,'bufferSizes');
    el('span',sizes,'','图片估算 '+mb(scan.bytes)+' MiB');
    el('span',sizes,'','预读 '+mb(scan.buffer.bytes)+' / '+mb(scan.budget)+' MiB');
    var bar=el('div',rows,'bufferLevel');
    el('div',bar,'').style.width=Math.min(100,scan.buffer.bytes*100/scan.budget)+'%';
    var cards=el('div',rows,'cacheCards'),live=el('div',cards,'cacheCard');
    el('b',live,'','本次阅读');
    var perf=S.auditSample&&S.auditSample();
    if(perf&&R.strip){
        var uses=perf.hits+perf.misses,rate=uses?Math.round(perf.hits*100/uses)+'%':'待滚动';
        el('div',live,'','命中 '+rate+' · 峰值 '+mb(perf.peak)+' MiB');
        el('div',live,'','等待 '+perf.waits+' 次 · 最长 '+perf.longest+' ms');
    }else el('div',live,'cacheSmall','上下连读时统计预读表现');
    var prior=el('div',cards,'cacheCard'),title=el('b',prior,'','上次阅读检查');
    var message=el('div',prior,'','正在读取手机记录…'),detail=el('div',prior,'cacheSmall','');
    function history(data){
        if(!prior.parentNode||!panel.contains(prior))return;
        var last=data&&data.previous,m=last&&last.metrics;
        if(!last||!m){
            message.textContent=!data?'暂时无法读取':!data.enabled?'手机日志已关闭':'暂无上次阅读记录';
            return;
        }
        var status=last.result===1?'clean':last.result===2?'left':'unknown';
        prior.classList.add(status);
        title.textContent='上次阅读 · '+(status==='clean'?'已完成清理':status==='left'?'存在残留':'未能确认');
        message.textContent=(['未收到退出复查','返回书架','离开窗口','连接中断','会话结束'][last.reason]||'未完成复查')+
            (m.peak?' · 峰值 '+mb(m.peak)+' MiB':'');
        detail.textContent=status==='unknown'?'缺少完整的清理结果':'已释放 '+m.released+' 项 · 剩余 '+m.left+' 项';
    }
    S.call('cacheHistory',{},history,function(){history(null);},5000);
    var grid=el('div',rows,'cacheTable');
    function entry(name,used,idle,cls){
        var line=el('div',grid,cls||'cacheLine');
        el('span',line,'',name);el('span',line,'',String(used));el('span',line,'',String(idle));
    }
    entry('资源类型','使用中','可清理','cacheLabels');
    ['page','hd','cover','canvas'].forEach(function(k,i){
        var part=scan.parts[k];
        entry(['当前阅读画面','高清图层','书架封面','放大画布'][i],part.active,part.idle);
        if(!i){
            entry('上方预读',scan.buffer.up,'—');
            entry('下方预读',scan.buffer.down,'—');
        }
    });
    row('检测缓存','重新检测','正在加载 '+scan.pending+' 项，已计入对应资源。仅统计纸渡当前网页。',function(){
        var info=S.cacheReport(false);
        state.cacheMessage='检测完成 · '+(info.idle?'可手动释放闲置资源':'无需清理');
        draw(rows.scrollTop);
    },'cacheCheck');
    if(R.strip)row('释放预读缓冲',scan.buffer.up+scan.buffer.down+scan.buffer.inflight+' 项','保留当前画面，继续滚动后再预读。',function(){
        if(R.strip)R.strip.freeBuffer();
        state.cacheMessage='已释放预读，滚动时自动恢复';draw(rows.scrollTop);
    },'cacheRelease');
    row('手动清理',scan.idle?scan.idle+' 项':'复查','仅释放已闲置的资源，保留当前页、高清图层、进度和手机数据。',function(){
        enter('清理闲置资源？',function(){
            row('取消','','保留当前状态。',back,'cacheCancel');
            row('确认清理','清理后复查','不会清除当前阅读画面、书签、设置或手机数据。',function(){
                var result=S.cacheReport(true),left=S.cacheReport(false).idle;
                state.cacheMessage=(result.errors?'部分清理失败 · ':'')+'已释放 '+result.removed+' 项 · 复查剩余 '+left+' 项';
                back();
            },'cacheConfirm');
        });
    },'cacheClear');
    el('div',rows,'cacheInfo','仅统计纸渡管理的资源。等待从 34 ms 起计，图片按解码像素估算。无法检测或清理主机内部缓存。');
}
function timeOptions(){
    var owner=state,stats=owner.time;
    function elapsed(sec){
        var m=Math.floor(sec/60);
        return m>=60?Math.floor(m/60)+' 小时 '+m%60+' 分':m?m+' 分钟':sec+' 秒';
    }
    function request(){
        if(owner.fetching)return;
        owner.fetching=true;owner.error='';
        function done(result){
            owner.fetching=false;
            if(state!==owner||S.panel!=='settings')return;
            if(result)owner.time=result;else owner.error='暂时无法读取，请检查手机连接';
            if(state.cat===4)draw(rows.scrollTop);
        }
        S.call('time',{},done,function(){done(null);},5000);
    }
    if(!stats&&!owner.error)request();
    row('手机端阅读记录',owner.fetching?'正在同步':'刷新','在手机「设置 → 阅读统计」中按作品、日期和设备修改时间。',request,'timeCheck');
    if(owner.error)el('div',rows,'guide',owner.error);
    if(!stats)return;
    var summary=el('div',rows,'cacheSummary'),left=el('div',summary,'cacheStatus');
    el('b',left,'','今日  '+elapsed(stats.today));
    el('div',left,'','累计 '+elapsed(stats.total)+' · '+stats.days+' 个阅读日');
    var right=el('div',summary,'cacheTotal');
    el('strong',right,'',String(stats.streak));el('span',right,'','连续天数');
    function line(label,value){
        var entry=el('div',rows,'cacheLine');el('span',entry,'',label);el('span',entry,'',elapsed(value));
    }
    if(stats.current!==undefined)line('本书累计',stats.current);
    line('本周',stats.week);line('本月',stats.month);line('手机',stats.phone);line('NS2',stats.ns);
    el('div',rows,'cacheInfo','两端同时阅读的时段只计一次。手动补录的时长另计。');
}
function options(){
    var p=values(),k=state.cat,b=scope(),v=R.current&&S.item().vol;
    var strip=p.mode===2&&(!v||!v.pdf)||p.mode===0&&v&&v.strip;
    function sub(name,id,fn,tip){row(name,'›',tip||name,function(){enter(name,fn);},id);}
    if(k===5){cacheOptions();return;}
    if(k===4){timeOptions();return;}
    if(k===0){
        if(!strip)option('layout');
        option('rotation');
        if(!strip&&p.layout<3)option('fit');
        option('mode');
        if(!strip&&p.layout===4)option('seam');
        if(!strip)sub('双页与白边','pair',function(){
            p=values();if(!v||!v.joined)option('spread');
            if(p.layout!==1&&p.layout<3&&p.spread!==1&&!(v&&v.joined)){
                option('order');option('offset');option('gap');
            }
            option('crop');
            if(values().crop===2)['left','top','right','bottom'].forEach(option);
            if(b&&!R.strip)row('预览与调整白边','›','可试调四边，取消后恢复原图。',function(){crop(false);},'trim');
        },'原书拼版、双页顺序和白边裁剪。');
    }else if(k===1){
        option('direction');option('shoulders');if(p.shoulders)option('zoomOrder');option('touch');option('repeat');
        sub('缩放与临时放大','zoom',function(){option('stripZoom');option('zoomHold');option('hold');option('minimap');},lens());
        sub('速度与按键','controls',function(){
            option('inertia');
            sub('移动速度','speed',function(){option('panSpeed');option('scrollSpeed');},'两根摇杆共用，适用于整个 NS2。');
            if(values().repeat!==2)sub('连翻时间','timing',function(){option('delay');option('interval');});
            row('调整按键','›',mapping(S.prefs.shoulders),function(){keys(true);},'keys');
            row('按键校准','›','只校准需要的键，其余保持原样。',function(){keys(false);},'calibrate');
        },'移动速度、连翻时间、调整按键和校准。');
    }else if(k===2){
        option('quality');
        if(p.quality===3)sub('自定义画质','customQuality',function(){option('pixels');option('jpeg');});
        option('paper');option('folio');option('fullscreen');
        sub('界面外观','appearance',function(){
            option('theme');option('color');option('motion');option('toolbar');option('inset');
        },'主题、封面取色、动效、工具栏和底部避让。');
    }else{
        row('手机连接',S.online?'已连接':'连接中断','查看当前连接状态。',function(){S.toast(S.online?'已连接手机':'正在等待手机');},'connect');
        row('重新连接手机','›','保留阅读现场，重新检查服务。',S.reconnect,'reconnect');
        option('resume');option('windowNotice');
        row('更多排查工具','›','查看全屏状态和按键检测记录。',tools,'diagnostics');
        row(b?'让这本书跟随默认设置':'恢复 NS2 默认设置','›','保留书签、进度、手机偏好和手柄校准。',function(){
            enter('确认恢复',function(){
                row('取消','','保留原有设置。',back,'cancelReset');
                row(b?'恢复这本书的 NS2 设置':'恢复所有书共用的 NS2 默认值','','保留进度、书签、按键校准、其他书的设置和手机偏好。',function(){apply('',0);},'resetNow');
            });
        },'reset');
    }
}
function remember(){
    if(!state.stack.length&&rows)state.focus[state.cat]={index:state.index,scroll:rows.scrollTop};
}
function restore(){
    var prev=state.focus[state.cat]||{};
    state.index=prev.index||0;draw(prev.scroll);
}
function draw(scroll){
    if(!state||S.panel!=='settings')return;
    var narrow=S.w<620||S.h>S.w;
    panel.className='preferences'+(narrow?' compact':'')+(state.level?' inside':'');
    panel.style.fontSize=Math.max(13,Math.min(25,S.h/35,S.w/35))+'px';
    S.clear(panel);panel.hidden=false;S.$('shade').hidden=false;
    var top=el('div',panel,'prefHead'),book=R.current&&S.item();
    btn(top,'‹ 返回',back,'return');
    el('strong',top,'',narrow&&state.level?sections[state.cat]:'NS2 设置');
    if(book)el('span',top,'bookName',book.book.title+' · '+book.vol.caption);
    var swap=btn(top,state.cat===5?'本次会话':state.cat===4?'手机记录':scope()?'只改这本书  ⇄':'NS2 默认设置'+(book?'  ⇄':''),function(){
        if(S.working||!book)return;
        state.global=!state.global;state.stack=[];state.index=0;state.level=1;capture=raw=null;draw();
    },'scope');swap.disabled=!book||state.cat>=4;
    var body=el('div',panel,'prefBody');
    cats=[];list=[];nav=el('div',body,'prefNav');
    sections.forEach(function(name,i){
        var cat=btn(nav,name,function(){
            if(S.working)return;
            remember();state.stack=[];state.cat=i;state.level=1;capture=raw=null;restore();
        },state.cat===i?'current':'');
        cat.help='向右或确认进入「'+name+'」。';cats.push(cat);
    });
    var detail=el('div',body,'prefMain'),entry=state.stack[state.stack.length-1];
    var heading=el('div',detail,'prefTitle');
    el('strong',heading,'',entry?entry.name:sections[state.cat]);
    if(book&&!entry)btn(heading,'查看当前页',peek);
    rows=el('div',detail,'prefRows');
    if(entry)entry.items();else options();
    var startY,slid=false;
    rows.addEventListener('touchstart',function(e){startY=e.touches[0].clientY;slid=false;},{passive:true});
    rows.addEventListener('touchmove',function(e){if(Math.abs(e.touches[0].clientY-startY)>8)slid=true;},{passive:true});
    rows.addEventListener('click',function(e){if(slid&&e.detail){slid=false;e.preventDefault();e.stopPropagation();}},true);
    state.index=S.clamp(state.index,0,Math.max(0,list.length-1));
    tip=el('div',panel,'prefTip');
    var labels=S.labels||{};
    el('div',panel,'prefFoot','↑ ↓ 选择     → 进入     '+(labels.ok||'点按')+' 确认     '+(labels.back||'返回')+' 上一级'+(book&&state.cat<4?'     ← 分类中切换范围':''));
    rows.scrollTop=scroll||0;focused();
}
function peek(){
    if(S.working)return;
    state.peekScroll=rows.scrollTop;preview=true;S.clear(panel);panel.className='peek';S.$('shade').hidden=true;
    btn(panel,'返回设置',back);
}
function key(a){
    if(!state||S.working)return true;
    if(preview){back();return true;}
    if(a==='menu'){S.closePanel();return true;}
    if(a==='left'&&state.level===0&&R.current){panel.querySelector('.scope').click();return true;}
    if(/^(back|prev|left)$/.test(a)){back();return true;}
    if(/^ok|next|right$/.test(a)){
        var b=state.level?list[state.index]:cats[state.cat];if(b)b.click();return true;
    }
    if(a==='in'&&R.current&&!state.stack.length){peek();return true;}
    var d=a==='up'?-1:a==='down'?1:0;
    if(!d)return true;
    if(state.level){state.index=S.clamp(state.index+d,0,list.length-1);focused();}
    else{remember();state.cat=(state.cat+d+sections.length)%sections.length;restore();}
    return true;
}
function open(read,global){
    if(read&&!S.item())return;
    state={global:!read||!!global,level:0,cat:0,index:0,stack:[],focus:{}};
    S.view.settings.forEach(function(d){defs[d.key]=d;});
    S.settingsPanel();draw();display();
}
function closed(){capture=raw=null;preview=false;display();}
function edge(src,down,t){
    if(capture)capture(src,down);
    if(raw)raw.textContent=(src+(down?' 按下':' 松开')+' · '+Math.round(t%100000)+'\n'+raw.textContent).slice(0,440);
}
S.preferences={enterReading:enterReading,leaveReading:leaveReading,reconnected:reconnected,open:open,key:key,closed:closed,display:display,edge:edge,capturing:function(){return !!(capture||raw);},calibrating:function(){return !!capture;}};
S.listen(window,'pagehide',function(){
    hideTap();state=raw=capture=null;list=[];cats=[];
});
S.listen(window,'resize',function(){if(S.panel==='settings'&&!preview&&!capture&&!raw)draw(rows.scrollTop);});
}(window.Shelf,document));
