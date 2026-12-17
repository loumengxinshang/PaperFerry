/* Only standard document APIs. The embedding system's UI is not part of the DOM. */
(function(w,d){
'use strict';
var root=d.documentElement;
function active(){return !!(d.fullscreenElement||d.webkitFullscreenElement||d.webkitCurrentFullScreenElement||d.webkitIsFullScreen);}
function inspect(){
    var vv=w.visualViewport;
    return {entry:/[?&]entry=/.test(location.search)?'认证入口编号':'未带入口编号',
        path:location.pathname,standard:!!root.requestFullscreen,webkit:!!root.webkitRequestFullscreen,
        oldWebkit:!!root.webkitRequestFullScreen,enabled:d.fullscreenEnabled,webkitEnabled:d.webkitFullscreenEnabled,
        active:active(),inner:[w.innerWidth,w.innerHeight],layout:[root.clientWidth,root.clientHeight],
        visual:vv?[vv.width,vv.height,vv.offsetLeft,vv.offsetTop,vv.scale]:null,
        screen:[screen.width,screen.height,screen.availWidth,screen.availHeight],dpr:w.devicePixelRatio||1};
}
function attempt(report,plain){
    var old=inspect(),exit=old.active,target=exit?d:root;
    var keys=exit?['exitFullscreen','webkitExitFullscreen','webkitCancelFullScreen']:
        ['requestFullscreen','webkitRequestFullscreen','webkitRequestFullScreen'];
    var called='',hint=false,settled=false,done=false,event='',timer,finishTimer;
    var hooks=['fullscreenchange','webkitfullscreenchange','fullscreenerror','webkitfullscreenerror'];
    function finish(result){
        if(done)return;
        done=true;clearTimeout(timer);clearTimeout(finishTimer);
        hooks.forEach(function(k){d.removeEventListener(k,changed,false);});
        report({before:old,after:inspect(),method:called||'未提供',event:event,result:result,
            navigationUI:hint?'hide':'未指定',systemBar:'需目视确认',systemCursor:'需目视确认'});
    }
    function settle(outcome){
        if(settled||done)return;
        settled=true;
        finishTimer=setTimeout(function(){finish(outcome);},360);
    }
    function changed(e){
        event=e.type;
        settle(/error/i.test(event)?'浏览器拒绝':'收到状态变化');
    }
    hooks.forEach(function(k){d.addEventListener(k,changed,false);});
    timer=setTimeout(function(){finish('等待调用结果超时');},2500);
    for(var i=0;i<keys.length;i++){
        if(typeof target[keys[i]]==='function'){called=keys[i];break;}
    }
    if(!called){finish('接口不可用');return;}
    try{
        // Must stay in the original click handler to preserve transient activation.
        var result;
        if(!plain&&called==='requestFullscreen'){
            try{hint=true;result=target[called]({navigationUI:'hide'});}
            catch(optionsUnsupported){
                if(optionsUnsupported.name!=='TypeError')throw optionsUnsupported;
                hint=false;result=target[called]();
            }
        }else result=target[called]();
        if(result&&result.then)result.then(function(){settle('调用完成');},function(error){settle('调用被拒绝 · '+(error.name||'Error'));});
        else finishTimer=setTimeout(function(){if(!settled)finish('无 Promise，按状态检查');},750);
    }catch(error){finish('调用失败 · '+(error.name||'Error'));}
}
w.ReaderScreen={active:active,inspect:inspect,attempt:attempt};
}(window,document));
