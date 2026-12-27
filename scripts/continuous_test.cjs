// node scripts/continuous_test.cjs — deterministic scheduler test, no browser or network.
'use strict';
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const vm = require('node:vm');
const code = fs.readFileSync(path.join(__dirname, '../app/src/main/assets/reader.js'), 'utf8');
const ribbon = code.slice(code.indexOf('function Ribbon(plan)'), code.indexOf('// Only a released finger'));
const noop = () => {};
const find = (list, id) => list.find(t => t.id === id);
const clamp = (v, a, b) => Math.max(a, Math.min(b, v));

function exercise(quality, zoom) {
    let now = 10000, serial = 0, gaps = 0, concurrent = 0, events = [], measures = 0;
    const waits = [];
    let delayOverride = 0, failNext = false;
    function schedule(cb, ms = 0) {
        const event = {at: now + ms, cb};
        events.push(event);
        return event;
    }
    function cancel(event) { if (event) event.off = true; }
    function advance(ms) {
        const end = now + ms;
        while (events.length) {
            events.sort((a, b) => a.at - b.at);
            if (events[0].at > end) break;
            const event = events.shift();
            now = event.at;
            if (!event.off) event.cb();
        }
        now = end;
    }
    function el() {
        return {style: {}, children: [],
            removeChild(img) {
                const i = this.children.indexOf(img);
                assert.ok(i >= 0);
                this.children.splice(i, 1);
                img.parentNode = null;
            },
            insertBefore(img, ref) {
                assert.ok(!img.released);
                if (img.parentNode) img.parentNode.removeChild(img);
                this.children.splice(ref ? this.children.indexOf(ref) : this.children.length, 0, img);
                img.parentNode = this;
            }};
    }
    const S = {alive: true, reading: true, online: true, w: 1920, h: 972, find,
        measure: () => ({w: 1920, h: 972}), readingAnchor: noop,
        release(img) { if (img.parentNode) img.parentNode.removeChild(img); img.released = true; },
        report(type, e) { if (type === 'gap') gaps++; if (type === 'wait') waits.push(e.ms); }};
    const R = {};
    const ratios = Array(120).fill(1.417);
    function imagePage(vol, page, edge, trace, from, to, ok, fail, row) {
        const ms = delayOverride || [90, 55, 375, 110, 480, 125, 160, 190][serial++ % 8];
        const width = Math.min([2560, 1440, 3584][quality], Math.round(Math.ceil(edge)*[1.18,.85,1.65][quality]));
        const height = width * (to-from) * ratios[page-1];
        const scale = Math.min(1, Math.sqrt(2100000/(width*height)));
        const img = {style: {}, naturalWidth: Math.round(width*scale), naturalHeight: Math.round(height*scale),
            cancel() { cancel(event); S.release(img); }};
        img.naturalWidth = Math.min(img.naturalWidth, Math.floor(2100000/img.naturalHeight));
        const event = schedule(() => {
            if (failNext) { failNext = false; fail('load','test'); return; }
            row.decodeMs = ms;
            row.loadMs = ms-12;
            row.requestMs = 0;
            ok(img);
        }, ms);
        return img;
    }
    const ctx = {now: () => now, setTimeout: schedule, clearTimeout: cancel, frame: cb => schedule(cb, 16),
        S, R, imagePage, el, clamp, document: {hidden: false}, view: false, ticket: 0, box: () => ({}),
        surface: {style: {}}, zoomPending: null, rememberZoom: noop, $: noop, number: noop, startHint: noop, stopHint: noop,
        commit: noop, vision: {stop: noop, changed: noop, schedule: noop},
        call(kind, data, cb) {
            if (kind !== 'dimensions') return noop;
            measures++;
            const event = schedule(() => cb({start: data.page, sizes: [1.417]}), 60);
            return () => cancel(event);
        }};
    vm.runInNewContext(ribbon, ctx);
    const plan = R.current = {page: 18, ratios, continuous: true, prefs: {stripZoom: zoom, quality, seam: 1}, total: ratios.length, y: .2};
    const line = R.strip = new ctx.Ribbon(plan);
    assert.equal(line.budget * 4, 32 << 20);
    S.logging=2;
    line.build({images: [], trace: 'first', rows: [], start: now}, () => line.queueWarm(0), assert.fail);
    advance(3000);
    assert.ok(line.reserve.length);
    if (quality === 0 && zoom === 90) assert.ok(line.reserve.length >= 4);
    function check() {
        const snap = line.snapshot(), items = [...line.jobs, ...line.reserve];
        assert.ok(snap.bytes <= line.budget*4 && snap.bytes <= 32*1048576);
        assert.ok(snap.inflight <= 2 && items.length <= 8);
        assert.equal(new Set(items.map(item => item.id)).size, items.length);
        assert.equal(line.gapPx, 0);
        assert.ok(!line.problem);
        assert.equal(line.node.children.length,line.tiles.length);
        assert.equal(line.blankCount,line.tiles.filter(t => t.img._blank).length);
        assert.ok(line.fills.length<=2 && line.fills.length+line.jobs.length<=2);
        for (const b of line.tiles) {
            assert.ok(!b.img.released && b.img.parentNode===line.node);
            assert.ok(!items.some(t=>t.id===b.id));
        }
        concurrent = Math.max(concurrent, snap.inflight);
        assert.ok([16,32].includes(line.budget / 262144));
    }
    // Watch the exact boundary that used to collide with animation restart.
    // No browser animation API may be needed for either direction.
    let rebases=0;
    line.node.animate=()=>assert.fail('unexpected animation on the strip');
    for (let i = 0; i < 1800; i++) {
        advance(16);
        const touch = i >= 900;
        const dy = touch ? (i%65<42 ? -49 : 34) : (i%240<195 ? -32 : 29);
        const target = clamp(line.top-dy/(line.area.w*line.zoom),0,line.max());
        const before=line.baseTop;
        line.pan(0, dy, touch ? 'finger' : 'axis');
        if(before!==line.baseTop){
            const delta=(line.baseTop-before)*line.area.w*line.zoom;
            assert.ok(Math.abs(delta)>=4096&&Math.abs(Math.round(delta)-delta)<1e-6);
            assert.equal(line.offsetY,0);
            rebases++;
        }
        assert.ok(Math.abs(line.top-target)<1e-7,'axis and touch never wait for a band');
        check();
    }
    assert.ok(rebases>0);
    assert.ok(line.stats.hits > 10 && concurrent === 2);
    advance(1000);
    line.pause();
    line.plan.ratios[50] = 0;
    line.measureAhead(51);
    line.measureAhead(51);
    advance(100);
    assert.equal(measures, 1);
    assert.equal(line.plan.ratios[50], 1.417);
    line.pressure();
    assert.equal(line.snapshot().bytes, 0);
    assert.equal(line.budget*4, 16 << 20);
    advance(1000);
    assert.equal(line.snapshot().bytes, 0);
    advance(61000);
    line.warm();
    assert.equal(line.budget*4, 32 << 20);
    assert.equal(line.stats.pressures,1);
    assert.equal(line.stats.maxJobs,2);
    line.account(now);
    assert.ok(line.stats.t16>0&&line.stats.t32>0);
    line.rate=2.1;line.fastSince=now-600;line.demandAt=now;
    line.serialUntil=0;line.manualStop=false;line.clearWarm();line.warm();
    assert.equal(line.jobs.length,2);
    advance(3500);
    assert.ok(line.snapshot().bytes<=32<<20);
    assert.equal(line.budget*4,32 << 20);
    assert.ok(line.reserve.length);
    const smaller = line.zoom-.1;
    line.scale(smaller,960,486);
    advance(1800);
    assert.ok(line.stats.zoomKept>0 && !line.problem);
    assert.equal(line.zoom,smaller);
    assert.equal(line.gapPx,0);
    line.scale(zoom/100,960,486);
    advance(1800);
    assert.equal(line.zoom,zoom/100);
    assert.equal(line.gapPx,0);
    assert.ok(line.snapshot().bytes<=32 << 20);
    // Force misses, reverse while requests are pending and then stop.
    // A blank centre must not advance the saved page before it is readable.
    S.ahead=false;
    line.clearWarm();
    delayOverride=510;
    const page=line.plan.page, original=line.top;
    const destination=line.points[page+1]+.1;
    const dy=(original-destination)*line.area.w*line.zoom;
    line.pan(0,dy,'axis',2);
    assert.ok(line.blankCount && line.awaitingPage && !line.loading);
    assert.equal(line.plan.page,page);
    assert.ok(Math.abs(line.top-destination)<1e-7);
    check();
    line.pan(0,160,'finger');
    line.pan(0,-160,'finger');
    advance(4000);
    assert.equal(line.blankCount,0);
    assert.equal(line.fills.length,0);
    assert.ok(line.stats.filled && !line.awaitingPage && line.plan.page>page);
    assert.ok(Math.abs(line.top-destination)<1e-7);
    assert.equal(line.brakes,0);
    check();
    // A PDF with no cached dimensions should move first, then replace
    // its estimate and recover even if the first foreground request fails.
    const unknown=line.plan.page+2;
    line.plan.ratios[unknown-1]=0;
    line.reflow(line.zoom);
    failNext=true;delayOverride=100;
    line.measureAhead(unknown);
    line.pan(0,(line.top-line.points[unknown-1]-.01)*line.area.w*line.zoom,'axis',2);
    assert.ok(line.sizing && line.blankCount);
    line.pressure(); // still need the claimed dimension request
    advance(4800);
    assert.equal(line.blankCount,0);
    assert.equal(line.plan.ratios[unknown-1],1.417);
    assert.equal(line.plan.page,unknown);
    check();
    line.pan(0,-line.area.h,'finger');
    assert.ok(line.fills.length>0);
    line.destroy();
    advance(10000);
    assert.equal(line.fills.length,0);
    assert.ok(!line.sizing);
    assert.equal(line.snapshot().bytes, 0);
    assert.equal(gaps, 0);
    console.log('PASS scheduler', {quality, zoom, concurrent, peakJobs: line.stats.maxJobs,
        zoomKept: line.stats.zoomKept, hits: line.stats.hits, waits: waits.length});
}
exercise(0, 90);
exercise(0, 70);
exercise(1, 80);
exercise(2, 100);
exercise(2, 90);
