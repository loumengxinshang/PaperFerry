'use strict';
const assert = require('node:assert/strict');
const test = require('node:test');
const fs = require('node:fs');
const path = require('node:path');
const vm = require('node:vm');

// Same offline harness as viewport_test. Load the shipping functions, without a DOM or network.
const source = fs.readFileSync(path.join(__dirname, '../app/src/main/assets/shelf.js'), 'utf8');
function section(start, end) {
    const a = source.indexOf(start), b = source.indexOf(end, a + start.length);
    assert.ok(a >= 0 && b > a, start);
    return source.slice(a, b);
}
function harness() {
    const ctx = {S: {volumes: {}, prefs: {}}, time: 0, chosen: [], warnings: []};
    ctx.now = () => ctx.time;
    ctx.home = () => { ctx.S.list = ctx.books(); };
    ctx.detail = b => ctx.chosen.push(['detail', b.id]);
    ctx.openVolume = (...args) => ctx.chosen.push(args);
    ctx.toast = message => ctx.warnings.push(message);
    vm.runInNewContext([
        section('function unique(path)', 'function req('),
        section('function reconnect()', 'function replaceSession('),
        section('function find(list,id)', '\n'),
        section('function clamp(value,a,b)', '\n'),
        section('var NOVELS=', 'function footer()'),
        section('function Receipt(vol,known)', 'function noticeSpot('),
        section('function resume(ticket)', 'var startup;')
    ].join('\n'), ctx, {filename: 'shelf.js'});
    return ctx;
}

test('reconnection and page requests keep the run ID in one query parameter', () => {
    const c = harness();
    c.time = 500;
    c.serial = 0;
    c.run = '01234567-89a-4';
    assert.equal(c.unique('/leaf?p=2'), '/leaf?p=2&request=01234567-89a-4-500-1');
    c.run = 'part 1&section=2#end';
    const destinations = [];
    c.location = {replace: path => destinations.push(new URL(path, 'http://localhost'))};
    c.reconnect();
    assert.equal(destinations.length, 1);
    const [shelf] = destinations;
    assert.equal(shelf.origin, 'http://localhost');
    assert.equal(shelf.pathname, '/shelf');
    assert.equal(shelf.hash, '');
    assert.deepEqual([...shelf.searchParams], [['request', c.run + '-500-2']]);
    c.S.alive = true;
    c.S.id = 'existing';
    let resumed = false;
    c.S.resumeLink = () => { resumed = true; };
    c.reconnect();
    assert.equal(resumed, true);
    assert.equal(destinations.length, 1);
});

test('L/R only change default shelf actions, selection follows IDs across category reorder', () => {
    const c = harness(), s = c.S;
    assert.equal(c.shelfKey('prev', 'L', 'books'), 'tabs');
    assert.equal(c.shelfKey('next', 'R', 'books'), 'readBook');
    assert.equal(c.shelfKey('next', 'R', 'settings'), 'ok');
    assert.equal(c.shelfKey('bookmark', 'R', 'books'), 'bookmark');
    assert.equal(c.shelfKey('next', 'R', 'tabs'), 'next');
    assert.equal(c.jumpIndex(1, -1, true, 30), 0);
    assert.equal(c.jumpIndex(2, 1, true, 30), 14);
    assert.equal(c.jumpIndex(2, 1, false, 30), 8);
    assert.equal(c.jumpIndex(2, 1, true, 4), 3);
    s.books = [{id:'a'}, {id:'b'}, {id:'c', novel:true}];
    s.tab = 1; s.index = 1; c.home();
    c.changeTab(2, 'books');
    assert.equal(s.list[s.index].id, 'c');
    s.books.reverse();
    c.changeTab(1, 'books');
    assert.equal(s.list[s.index].id, 'b');
    c.changeTab(2, 'books');
    s.books = s.books.filter(b => b.id !== 'b');
    c.changeTab(1, 'books');
    assert.equal(s.list[s.index].id, 'a');
});

test('R opens the selected edition at its own position or asks for details', () => {
    const c = harness(), s = c.S;
    const vol = {id:'new', available:true, pos:{page:5, y:0.25, image:'img'}};
    const book = {id:'b', picked:'e2', editions:[{id:'e1'}, {id:'e2', resume:'new', volumes:[vol]}]};
    s.list = [book]; s.index = 0;
    c.readSelected();
    assert.deepEqual(c.chosen.pop(), ['detail','b']);
    book.last = {edition:'e1', vol:'old', page:13};
    book.editionChosen = true;
    c.readSelected();
    assert.deepEqual(c.chosen.pop(), ['new',5,0.25,'img']);
    vol.available = false;
    c.readSelected();
    assert.deepEqual(c.chosen.pop(), ['detail','b']);
    vol.available = true; book.editions[1].missing = true;
    c.readSelected();
    assert.deepEqual(c.chosen.pop(), ['detail','b']);
});

test('late replies, wrong volumes and timeouts cannot invent a saved page', () => {
    const c = harness(), receipt = new c.Receipt('v', {vol:'v', page:5, rev:3});
    const first = receipt.start(), latest = receipt.start();
    const saved = (vol, rev) => ({saved:true, rev, position:{vol, rev, page:9}});
    receipt.end(first, saved('v', 4), false);
    c.time = 4000;
    assert.equal(receipt.text(false, false, false), '');
    c.time++;
    assert.equal(receipt.text(false, false, false), '手机已保存至第 5 页，正在重试');
    receipt.end(latest, saved('other', 5), false);
    assert.equal(receipt.text(false, true, true), '手机已保存至第 5 页，等待重连');
    receipt.end(receipt.start(), saved('v', 2), false);
    assert.equal(receipt.point.page, 5);
    receipt.end(receipt.start(), saved('v', 6), false);
    assert.equal(receipt.point.page, 9);
    assert.equal(receipt.text(false, false, false), '');
});

test('novel warning requires a confirmed offset and matching source revision', () => {
    const c = harness(), s = c.S;
    s.novel = true; s.online = false;
    const pos = {vol:'v', rev:1, page:3, percent:47, stamp:'old', offset:0};
    s.volumes.v = {vol:{pos, stamp:'new'}};
    s.novelReceipt = s.newReceipt('v');
    s.novelReceipt.start();
    assert.equal(c.pendingText(), '阅读进度尚未确认，等待重连');
    pos.stamp = 'new';
    s.novelReceipt = s.newReceipt('v');
    s.novelReceipt.start();
    assert.equal(c.pendingText(), '手机已保存至第 3 章 · 全书 47%，等待重连');
    s.novelReceipt.end(1, {conflict:true}, false);
    assert.equal(c.pendingText(), '');
});

test('reentry refuses stale writer, revision, source or edition and keeps the confirmed anchor', () => {
    const c = harness(), s = c.S, opened = [];
    const last = {vol:'v', page:5, rev:8, writer:'phone', edition:'e'};
    s.volumes.v = {vol:{stamp:'s', available:true}, edition:{id:'e'}, book:{last, picked:'e', rev:8}};
    s.open = point => opened.push(point);
    const ticket = {vol:'v', rev:8, stamp:'s', writer:'phone', anchor:{page:6}};
    for (const change of [{writer:'old'}, {rev:7}, {stamp:'other'}, {vol:'missing'}]) {
        assert.equal(c.resume({...ticket, ...change}), false);
    }
    s.volumes.v.book.picked = 'new';
    assert.equal(c.resume(ticket), false);
    assert.equal(opened.length, 0);
    s.volumes.v.book.picked = 'e';
    assert.equal(c.resume(ticket), true);
    assert.equal(opened.length, 1);
    assert.equal(opened[0].page, 5);
    assert.equal(opened[0].base, 8);
    assert.equal(opened[0].anchor, ticket.anchor);
});
