const test = require('node:test');
const assert = require('node:assert/strict');
const Module = require('node:module');

const calls = [];
const native = new Proxy({}, {
  get(_target, method) {
    return (...args) => { calls.push([method, ...args]); return Promise.resolve(null); };
  },
});
let platform = 'android';
const originalLoad = Module._load;
Module._load = function (request, parent, isMain) {
  if (request === 'react-native') return { NativeModules: { KoruSync: native }, Platform: { get OS() { return platform; } } };
  return originalLoad.call(this, request, parent, isMain);
};
const { KoruSync } = require('../index');
Module._load = originalLoad;

test('passes account and endpoint to Android and scopes subsequent reads', async () => {
  calls.length = 0;
  const cache = new KoruSync('user-1');
  await cache.open({ baseUrl: 'https://example.com', bearerToken: 'token' });
  await cache.all('notes');
  assert.deepEqual(calls, [
    ['open', 'user-1', 'https://example.com', 'token'],
    ['all', 'user-1', 'notes'],
  ]);
});

test('rejects non-Android usage', () => {
  platform = 'ios';
  assert.throws(() => new KoruSync('user-1').all('notes'), /Android only/);
  platform = 'android';
});
