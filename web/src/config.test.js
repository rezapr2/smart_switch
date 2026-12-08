import assert from 'node:assert/strict';
import { test } from 'node:test';
import { INITIAL_VALUES, toForm, validate } from './config.js';

const VALID = { ...INITIAL_VALUES, anm: 'Home', anp: 'password1', acp: 'secret-key-1' };
const ALL = ['mbl', 'anm', 'anp', 'wnm', 'wnp', 'cmp', 'acp'];
const invalid = (changes) => Object.keys(validate(ALL, { ...VALID, ...changes }));

test('accepts valid settings', () => {
  assert.deepEqual(invalid({}), []);
  assert.deepEqual(invalid({ mbl: '۰۹۱۲۳۴۵۶۷۸۹' }), []);
  assert.deepEqual(invalid({ mbl: '+989123456789' }), []);
  assert.deepEqual(invalid({ wnm: 'مودم خانه', wnp: 'x'.repeat(64) }), []);
  assert.deepEqual(invalid({ anm: 'a'.repeat(32), anp: 'b'.repeat(63), acp: 'c'.repeat(63), cmp: '8' }), []);
  assert.deepEqual(invalid({ acp: '', open: true }), []);
});

test('rejects invalid settings', () => {
  for (const changes of [
    { mbl: 'abc' }, { mbl: '1'.repeat(21) },
    { anm: '' }, { anm: 'خانه' }, { anm: 'a'.repeat(33) },
    { anp: '' }, { anp: '1234567' }, { anp: 'رمزعبور۱۲۳' }, { anp: 'a'.repeat(64) },
    { wnm: 'خ'.repeat(17) }, // 34 bytes
    { wnp: 'x'.repeat(65), wnm: 'Router' },
    { cmp: '0' }, { cmp: '9' }, { cmp: '' },
    { acp: '' }, { acp: 'short' },
  ]) {
    assert.deepEqual(invalid(changes), [Object.keys(changes)[0]], JSON.stringify(changes));
  }
  assert.deepEqual(invalid({ wnp: 'password1' }), ['wnm']);
});

test('builds the form the device expects', () => {
  const form = Object.fromEntries(toForm({ ...VALID, mbl: ' ۰۹۱٢ ' }));
  assert.deepEqual(form, { mbl: '0912', anm: 'Home', anp: 'password1', wnm: '', wnp: '', cmp: '1', acp: 'secret-key-1' });
  const open = Object.fromEntries(toForm({ ...VALID, open: true }));
  assert.equal(open.open, '1');
  assert.equal('acp' in open, false);
});
