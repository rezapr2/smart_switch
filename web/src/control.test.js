import assert from 'node:assert/strict';
import { test } from 'node:test';
import { browserTime, formatCountdown, formatDeviceTime, needsClockSync, setRelaysInStatus } from './control.js';
import { DeviceError, getStatus, setClock, setRelay } from './device.js';

test('browserTime gives the browser local clock and time zone', () => {
  const now = new Date(2027, 2, 5, 7, 4, 9);
  const clock = browserTime(now);
  assert.deepEqual(
    { year: clock.year, month: clock.month, day: clock.day, hour: clock.hour, minute: clock.minute, second: clock.second },
    { year: now.getFullYear(), month: now.getMonth() + 1, day: now.getDate(), hour: now.getHours(), minute: now.getMinutes(), second: now.getSeconds() },
  );
  assert.equal(clock.tz, -now.getTimezoneOffset());
  assert.equal(clock.epoch, Date.UTC(clock.year, clock.month - 1, clock.day, clock.hour, clock.minute, clock.second) / 1000);
});

test('needsClockSync follows clock validity and tolerance', () => {
  const clock = { epoch: 1800000000 };
  assert.equal(needsClockSync({ time_valid: false, time: clock.epoch }, clock), true);
  assert.equal(needsClockSync({ time_valid: true, time: clock.epoch }, clock), false);
  assert.equal(needsClockSync({ time_valid: true, time: clock.epoch + 29 }, clock), false);
  assert.equal(needsClockSync({ time_valid: true, time: clock.epoch - 29 }, clock), false);
  assert.equal(needsClockSync({ time_valid: true, time: clock.epoch + 30 }, clock), true);
  assert.equal(needsClockSync({ time_valid: true, time: clock.epoch - 30 }, clock), true);
});

test('updates relay states for an immediate reply', () => {
  const status = { relays: '0000', count: 4, other: true };
  assert.equal(setRelaysInStatus(status, 2, true).relays, '0100');
  assert.equal(setRelaysInStatus(status, 'all', true).relays, '1111');
  assert.equal(setRelaysInStatus({ ...status, relays: '1111' }, 3, false).relays, '1101');
  assert.equal(setRelaysInStatus({ ...status, relays: '1111' }, 'all', false).relays, '0000');
  assert.equal(status.relays, '0000'); // original unchanged
  assert.equal(setRelaysInStatus(status, 1, true).other, true);
});

test('formats countdowns and device times', () => {
  assert.equal(formatCountdown(0), '0:00');
  assert.equal(formatCountdown(60), '1:00');
  assert.equal(formatCountdown(299), '4:59');
  assert.equal(formatCountdown(-5), '0:00');
  assert.equal(formatDeviceTime(Date.UTC(2027, 2, 5, 7, 4, 9) / 1000), '07:04');
});

test('commands send the access key and form parameters', async () => {
  const calls = [];
  const original = globalThis.fetch;
  globalThis.fetch = async (url, options) => {
    calls.push({ url, options });
    return new Response('true', { status: 200 });
  };
  try {
    await setRelay('secret-key-1', 3, true);
    assert.equal(calls[0].url, 'command');
    assert.equal(calls[0].options.method, 'POST');
    assert.equal(calls[0].options.headers['X-Access-Key'], 'secret-key-1');
    assert.equal(calls[0].options.headers['Content-Type'], 'application/x-www-form-urlencoded');
    assert.equal(String(calls[0].options.body), 'action=set_on&value=3');

    await setRelay('', 'all', false);
    assert.equal(String(calls[1].options.body), 'action=set_off&value=all');
    assert.equal('X-Access-Key' in calls[1].options.headers, false);

    await setClock('secret-key-1', { year: 2027, month: 3, day: 5, hour: 7, minute: 4, second: 9, tz: 210 });
    assert.equal(
      String(calls[2].options.body),
      'action=set_datetime&year=2027&month=3&day=5&hour=7&minute=4&second=9&tz=210',
    );
  } finally {
    globalThis.fetch = original;
  }
});

test('commands are sent one at a time and retried on connection failure', async () => {
  const events = [];
  const original = globalThis.fetch;
  globalThis.fetch = async (url, options) => {
    const action = String(options.body);
    events.push(`start ${action}`);
    await new Promise((resolve) => setTimeout(resolve, 10));
    events.push(`end ${action}`);
    if (events.filter((e) => e === 'start action=set_on&value=1').length === 1) {
      throw new TypeError('network down');
    }
    return new Response('true', { status: 200 });
  };
  try {
    await Promise.all([
      setRelay('k', 1, true),
      setRelay('k', 2, true),
    ]);
    assert.deepEqual(events.slice(0, 4), [
      'start action=set_on&value=1',
      'end action=set_on&value=1',
      'start action=set_on&value=1',
      'end action=set_on&value=1',
    ]);
    assert.equal(events.indexOf('start action=set_on&value=2') > events.indexOf('end action=set_on&value=1'), true);
    assert.equal(events.at(-1), 'end action=set_on&value=2');
  } finally {
    globalThis.fetch = original;
  }
});

test('getStatus reads the device clock and relay states', async () => {
  const original = globalThis.fetch;
  try {
    globalThis.fetch = async () => new Response(JSON.stringify({ relays: '101', count: 3, time: 123 }), { status: 200 });
    assert.deepEqual(await getStatus('k'), { relays: '101', count: 3, time: 123 });

    globalThis.fetch = async () => new Response('{"relays":"10"}', { status: 200 });
    assert.equal((await getStatus('k')).count, 2);

    globalThis.fetch = async () => new Response('nope', { status: 401 });
    await assert.rejects(getStatus('k'), (error) => error instanceof DeviceError && error.status === 401);

    globalThis.fetch = async () => new Response('not json', { status: 200 });
    await assert.rejects(getStatus('k'), (error) => error instanceof DeviceError && error.status === 200);

    globalThis.fetch = async () => { throw new TypeError('network down'); };
    await assert.rejects(getStatus('k'), (error) => error instanceof DeviceError && error.status === 0);
  } finally {
    globalThis.fetch = original;
  }
});
