// Exercise production request and strip code with a virtual clock. No network.
'use strict';
const assert = require('node:assert/strict');
const fs = require('node:fs');
const vm = require('node:vm');
const path = require('node:path');
function segment(file, first, last) {
    const text = fs.readFileSync(path.join(__dirname, '../app/src/main/assets', file+'.js'),'utf8');
    const a=text.indexOf(first), b=text.indexOf(last,a+first.length);
    assert.ok(a>=0 && b>a,first);
    return text.slice(a,b);
}
const S={alive:true,reading:true,online:true,ahead:true,id:'a',epoch:1,readingAnchor:()=>({page:4})};
const R={};
let t=10000, queue=[], sent=[], polls=[];
function delay(cb,ms){const e={at:t+ms,cb};queue.push(e);return e;}
function advance(ms){
    const until=t+ms;
    while(queue.length) {
        queue.sort((a,b)=>a.at-b.at);
        if(queue[0].at>until)break;
        const e=queue.shift();t=e.at;if(!e.off)e.cb();
    }
    t=until;
}
const ctx={S,R,now:()=>t,document:{hidden:false},doc:{hidden:false},setTimeout:delay,
    clearTimeout:e=>{if(e)e.off=true;},extend:Object.assign,
    req:(url,msg,cb)=>{sent.push({t,msg,reply:(status=200)=>cb({status,value:'{}'})});},
    poll:()=>polls.push(t),command:null,ackPending:null,background:false,lostAt:0};
vm.createContext(ctx);
vm.runInContext(segment('shelf','function call(op,','function leaf(')+
    segment('reader','function Ribbon(plan)','// Only a released finger')+
    segment('controls','function schedulePoll()','function poll(){'),ctx);
const line=R.strip=Object.assign(Object.create(ctx.Ribbon.prototype),{
    live:true,continuous:true,plan:{seq:1,images:[]},zoom:.8,area:{w:1200,h:800},top:1,
    previousTop:0,travelDir:1,direction:1,margin:[0,0,0,0],tiles:[{page:4,from:0,to:.5}],
    rate:1,leadPixels:()=>1600,horizon:()=>500,canWarm:()=>true,driving:()=>false,
    tier:()=>{},windowBands:()=>[],trimWarm:()=>0,reportBuffer:()=>{},fills:[],jobs:[],reserve:[],stats:{}
});
R.current=line.plan;
function move(n,dir=1){
    line.demandAt=t;line.direction=dir;line.top+=dir*.05;line.tiles[0].page=n;line.reportMove(true);
}
function share(op){ctx.call(op,{viewport:line.viewport(),page:77,anchor:{page:77}},null,()=>{});}
function last(){return sent[sent.length-1];}
move(4);advance(0);assert.equal(sent.length,1);
const first=last();
for(let p=5;p<=15;p++){advance(50);move(p);}
assert.equal(sent.length,1);
share('display');assert.equal(last().msg.page,77);assert.equal(last().msg.viewport,undefined);
assert.equal(last().msg.anchor.page,77);last().reply();
first.reply();advance(0);
assert.equal(sent.length,3);assert.equal(last().msg.viewport.first,15);
assert.ok(last().msg.viewportOrder>first.msg.viewportOrder);
last().reply();
advance(20);move(16);advance(279);assert.equal(sent.length,3);
advance(1);assert.equal(sent.length,4);assert.equal(last().msg.viewport.first,16);last().reply();
advance(45);move(17);share('poll');assert.equal(last().msg.viewport.first,17);
last().reply();advance(300);assert.equal(sent.length,5);
move(18);share('display');assert.equal(last().msg.viewport.first,18);last().reply();
advance(15);move(17,-1);advance(0);
assert.equal(sent.length,7);assert.equal(last().msg.viewport.dir,-1);last().reply();
advance(10);line.zoom=.9;line.reportMove(false);advance(0);
assert.equal(sent.length,8);assert.equal(last().msg.viewport.edge,1080);last().reply();
line.leadPixels=()=>25;line.warm();advance(0);assert.equal(sent.length,9);last().reply();
for(let i=0;i<7;i++){advance(30);line.warm();}
assert.equal(sent.length,9,'urgent low-water signal only fires once');
advance(40);move(15,-1);advance(0);assert.equal(sent.length,10);
move(14,-1);line.clearHints();last().reply();advance(700);assert.equal(sent.length,10);
console.log('PASS one in flight, newest position, shared poll/display, reversal, zoom, low lead, pause');
function interval(active,command){
    ctx.command=command;
    line.movingSince=t-500;line.lastMove=t;
    const start=t;ctx.schedulePoll();advance(1200);if(active)line.lastMove=t;
    advance(800);return polls.pop()-start;
}
assert.equal(interval(true,null),2000);
assert.equal(interval(false,null),1250);
assert.equal(interval(true,{}),1250);
console.log('PASS idle vs moving polling and command priority');
