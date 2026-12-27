// node scripts/motion_test.cjs — synthetic clock, actual input/controls and ribbon timing.
'use strict';
const assert = require('node:assert/strict');
const fs = require('node:fs');
const vm = require('node:vm');
const path = require('node:path');
const read = name => fs.readFileSync(path.join(__dirname, '../app/src/main/assets', name+'.js'), 'utf8');
const reader = read('reader');
const ribbon = reader.slice(reader.indexOf('function Ribbon(plan)'), reader.indexOf('// Only a released finger'));
const controls = read('controls'), input = read('input');
const noop = () => {};
const near = (a,b) => assert.ok(Math.abs(a-b)<1e-6, a+' != '+b);

function rig(speed, direction, pad, logging=2) {
    let clock=10000, frames=[], timer;
    const logs=[], moves=[], timeouts=new Map(), listeners={};
    const gamepad={id:'virtual',index:0,mapping:'standard',connected:true,axes:[0,0,0,0],buttons:Array(16).fill(0)};
    const node={style:{},addEventListener:noop};
    const R={};
    const S={reader:R, now:()=>clock, frame:fn=>frames.push(fn), req:noop, start:noop, alive:true,
        reading:true, online:true, logging, w:1920, h:972, view:{}, prefs:{scrollSpeed:speed,repeat:2},
        getPrefs:()=>S.prefs, item:noop, footer:noop, extend:Object.assign, $:()=>node,
        listen:(n,k,f)=>(listeners[k]||=[]).push(f), hold:noop, stopGlide:noop,
        actionStart:noop, report:(e,v)=>logs.push({event:e,...v}), measure:()=>({w:S.w,h:S.h}),
        vision:{stop:noop,clearMap:noop,schedule:noop,reset:noop}};
    const ctx={window:{Shelf:S},document:{hidden:false,addEventListener:noop},screen:{width:1920,height:972},
        navigator:{getGamepads:()=>[gamepad],userAgent:'sim',platform:'sim'}, S,R,
        setInterval(fn){timer=fn; return fn;}, clearInterval:noop,
        setTimeout(fn,ms){timeouts.set(fn,clock+ms);return fn;},clearTimeout:fn=>timeouts.delete(fn),
        now:S.now, frame:S.frame, clamp:(v,lo,hi)=>Math.max(lo,Math.min(v,hi)), vision:S.vision, zoomPending:false};
    vm.createContext(ctx);
    for (const src of [input,ribbon,controls]) vm.runInContext(src,ctx);
    const line=R.strip=new ctx.Ribbon({page:9,y:.5,continuous:true,prefs:{stripZoom:80,seam:1},ratios:Array(30).fill(1.4)});
    // No transfer, DOM or edge in this model. Test rendering independently in continuous_test.
    line.tiles=[{}]; line.queueWarm=noop; line.leadPixels=()=>1800;
    line.move=y=>{line.top=line.target=y;};
    S.pan=(dx,dy,src,rate)=>{moves.push({t:clock,dy});line.pan(dx,dy,src,rate);};
    S.attach();
    function tick(withFrame=true,withTimer=true) {
        clock+=16;
        if(withTimer){
            for(const [fn,at] of timeouts)if(clock>=at){timeouts.delete(fn);fn();}
            timer();
        }
        if(withFrame){const pending=frames;frames=[];pending.forEach(fn=>fn());}
        assert.ok(frames.length<=2,'duplicate animation loop');
    }
    function drive(d) {
        if(pad){gamepad.buttons[12]=+(d<0);gamepad.buttons[13]=+(d>0);}
        else gamepad.axes[1]=d;
    }
    function run(n,...args){for(let i=0;i<n;i++)tick(...args);}
    drive(direction);run(32);
    assert.ok(moves.length>7);
    const scale=S.h*[.7,1,1.4][speed]/(pad?880:670);
    return {S,line,moves,drive,scale,tick,run,logs,hide(){
        ctx.document.hidden=true;
        for(const cb of listeners.visibilitychange)cb();
    }};
}

for(const pad of [false,true])for(const d of [-1,1])for(const speed of [0,1,2]){
    const r=rig(speed,d,pad);
    const start=r.moves.length;
    r.run(12,false);r.tick();
    const burst=r.moves.slice(start);
    const peak=Math.max(...burst.map((m,i)=>m.t-r.moves[start+i-1].t));
    assert.equal(peak,32);
    near(burst.reduce((a,m)=>a+m.dy,0),-d*r.scale*208);
    assert.equal(r.line.stats.framePeak,208);
    assert.equal(r.line.stats.readyStalls,1);
    assert.equal(r.line.stats.guardPolls,12);
    assert.equal(r.line.stats.panStalls,0);
    assert.equal(r.line.stats.pollPeak,32);
    r.drive(0);r.run(20);
    assert.equal(r.moves.length,start+burst.length);
    assert.ok(r.logs.some(e=>e.event==='scroll'&&e.readyPeak===208&&e.dir===d));
    console.log('PASS',pad?'button':'axis',d,speed,'max interval',peak,'ms, full distance, release');
}
for(const d of [1,-1]){
    const r=rig(2,d,false);
    r.run(12,false,false);r.tick();
    near(r.moves.at(-1).dy,-d*r.scale*42);
    for(const key of ['framePeak','panPeak','pollPeak','readyPeak'])assert.equal(r.line.stats[key],208);
    assert.equal(r.line.stats.panStalls,1);
    // On resume the overdue interval runs just before the delayed frame.
    assert.equal(r.line.stats.guardPolls,1);
    r.tick();near(r.moves.at(-1).dy,-d*r.scale*16);
    r.drive(0);r.run(60);r.drive(-d);r.run(6);
    assert.equal(r.line.stats.frameStalls,1,'idle counted as motion');
    assert.equal(r.line.stats.panStalls,1);
    r.line.blankCount=1;r.run(3);r.run(12,false);r.tick();
    assert.equal(r.line.stats.frameStalls,2);
    assert.equal(r.line.stats.readyStalls,1);
    console.log('PASS whole-thread stall',d,'208 ms, bounded return, idle excluded, blank separated');
}
for(const logging of [0,2]){
    const r=rig(1,1,false,logging);
    r.run(4,false);r.drive(-1);r.tick(false);
    near(r.moves.at(-1).dy,r.scale*16);
    r.drive(0);const stop=r.moves.length;r.run(5,false);r.run(10);
    assert.equal(r.moves.length,stop,'late callback moved after release');
    if(!logging)assert.equal(r.line.stats.frameCount,0);
    else assert.equal(r.line.stats.readyPeak,96,'release during a pending frame');
    r.drive(1);r.run(5);r.run(4,false);r.hide();
    const end=r.moves.length;r.run(12);
    assert.equal(r.moves.length,end);
    console.log('PASS reverse, release during delay, hide, logging',logging);
}

{
    const r=rig(1,1,false);
    const l=r.line;
    let t=l.frameAt;
    const observe=dt=>l.observeFrame(t+=dt);
    observe(49);
    assert.equal(l.stats.shortFrames,0);
    observe(50);observe(94);
    assert.equal(l.stats.shortFrames,2);
    assert.equal(l.stats.readyShort,2);
    assert.equal(l.stats.shortPeak,94);
    observe(95);
    assert.equal(l.stats.frameStalls,1);
    assert.equal(l.stats.readyStalls,1);
    assert.equal(l.stats.shortFrames,2);
    l.blankCount=1;observe(67);
    l.blankCount=0;observe(66);
    assert.equal(l.stats.shortFrames,4);
    assert.equal(l.stats.readyShort,2);
    assert.equal(l.windowStats.readyShort,2);
    console.log('PASS 49 / 50 / 94 / 95 ms boundaries and readiness on both ends');
}
