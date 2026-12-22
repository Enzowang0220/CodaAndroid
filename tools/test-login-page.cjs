// SPDX-License-Identifier: AGPL-3.0-or-later
// Run with node --test tools/test-login-page.cjs. Mirror the Android WebMessage channel without a network.
'use strict';
const test = require('node:test');
const assert = require('node:assert/strict');
const vm = require('node:vm');
const fs = require('node:fs');
const path = require('node:path');
const script = fs.readFileSync(path.resolve(__dirname, '../app/src/main/assets/coda-page.js'), 'utf8');

function documentFixture() {
  const sent = [];
  const cancelled = [];
  const channel = {postMessage: message => {
    const request = JSON.parse(message);
    if (request.type === 'cancelRequest') cancelled.push(request.id);
    else sent.push(request);
  }};
  class XHR extends EventTarget {}
  const page = {
    codaAndroid: channel, document: {currentScript: {dataset: {fetch: 'true'}}},
    location: {href: 'https://example.org/login'}, XMLHttpRequest: XHR, URL, Event, Request, Response,
    setTimeout, clearTimeout, DOMException,
  };
  page.window = page;
  vm.runInNewContext(script, page);
  assert.equal(sent.shift().type, 'ready');
  const reply = (request, body) => channel.onmessage({data: JSON.stringify({
    id: request.id, data: {status: 200, url: request.data.url, headers: {'x-check': 'ok'}, body}
  })});
  const xhr = new XHR();
  const events = [];
  for (const event of ['load', 'error', 'timeout', 'abort', 'loadend'])
    xhr.addEventListener(event, () => events.push(event));
  return {xhr, events, sent, cancelled, reply};
}

test('a verification timeout cannot overwrite a later response on the same XHR', {timeout: 2000}, async () => {
  const {xhr, events, sent, cancelled, reply} = documentFixture();
  xhr.open('POST', '/verify');
  xhr.timeout = 5;
  const ended = new Promise(resolve => xhr.addEventListener('loadend', resolve, {once: true}));
  xhr.send('test');
  const expired = sent.shift();
  await ended;
  assert.deepEqual(cancelled, [expired.id]);
  assert.deepEqual(events, ['timeout', 'loadend']);
  assert.equal(xhr.status, 0);
  assert.equal(xhr.readyState, 4);
  assert.equal(xhr.response, null);
  xhr.timeout = 0;
  xhr.open('GET', '/retry');
  xhr.send();
  assert.throws(() => xhr.send(), {name: 'InvalidStateError'});
  reply(expired, 'old');
  reply(sent.shift(), 'new');
  await new Promise(resolve => setImmediate(resolve));
  assert.equal(xhr.responseText, 'new');
  assert.equal(xhr.getResponseHeader('X-Check'), 'ok');
  assert.deepEqual(events, ['timeout', 'loadend', 'load', 'loadend']);
  xhr.open('GET', '/another');
  assert.equal(xhr.responseText, '');
  assert.equal(xhr.getAllResponseHeaders(), '');
  assert.equal(xhr.status, 0);
  assert.deepEqual(cancelled, [expired.id]);
});

test('abort and reopen recycle all bridge slots and isolate late replies', async () => {
  const {xhr, events, sent, cancelled, reply} = documentFixture();
  for (let i = 0; i < 16; i++) {
    xhr.open('GET', '/pending');
    xhr.send();
    if (i % 2 === 0) {
      xhr.abort();
      assert.equal(xhr.readyState, 0);
    }
  }
  xhr.open('POST', '/latest');
  xhr.responseType = 'json';
  xhr.setRequestHeader('X-Example', '1');
  xhr.send('{}');
  assert.equal(sent.length, 17);
  const latest = sent.pop();
  assert.deepEqual(cancelled, sent.map(request => request.id));
  assert.equal(latest.data.headers['X-Example'], '1');
  for (const request of sent) reply(request, 'stale');
  reply(latest, '{"ok":true}');
  await new Promise(resolve => setImmediate(resolve));
  assert.equal(xhr.response.ok, true);
  assert.ok(!cancelled.includes(latest.id));
  assert.equal(events.filter(e => e === 'abort').length, 8);
  assert.equal(events.filter(e => e === 'load').length, 1);
  assert.equal(events.filter(e => e === 'loadend').length, 9);
});
