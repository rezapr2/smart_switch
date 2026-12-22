import assert from 'node:assert/strict';
import { test } from 'node:test';
import { hasModules } from './api.js';

test('asks for relay modules unless the device says it has none', async () => {
  const realFetch = globalThis.fetch;
  const json = (body) => () => new Response(JSON.stringify(body));
  try {
    for (const [reply, expected] of [
      [json({ relays: '0000', count: 4, modules: false }), false], // the touch panel
      [json({ relays: '00000000', count: 8, modules: true }), true],
      [json({ relays: '00000000', count: 8 }), true], // older firmware
      [() => new Response('401: Access password required', { status: 401 }), true],
      [() => new Response('not json'), true],
      [() => { throw new TypeError('Failed to fetch'); }, true],
    ]) {
      globalThis.fetch = async () => reply();
      assert.equal(await hasModules(), expected);
    }
  } finally {
    globalThis.fetch = realFetch;
  }
});
