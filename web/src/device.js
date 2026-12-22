// Commands for the controller page, over the firmware's HTTP API (README.md).

export class DeviceError extends Error {
  constructor(status, message) {
    super(message);
    this.name = 'DeviceError';
    this.status = status;
  }
}

const REQUEST_TIMEOUT_MS = 5000;
const COMMAND_RETRIES = 2;
const RETRY_DELAY_MS = 250;

// The ESP8266 serves one small request at a time much more reliably than
// several at once, so every request waits for the one before it.
let queue = Promise.resolve();

function enqueue(task) {
  const result = queue.then(task, task);
  queue = result.catch(() => {});
  return result;
}

const delay = (ms) => new Promise((resolve) => setTimeout(resolve, ms));

async function post(key, action, params) {
  const headers = { 'Content-Type': 'application/x-www-form-urlencoded' };
  if (key) headers['X-Access-Key'] = key;
  const abort = typeof AbortController === 'function' ? new AbortController() : null;
  const timer = abort && setTimeout(() => abort.abort(), REQUEST_TIMEOUT_MS);
  let response;
  try {
    response = await fetch('command', {
      method: 'POST',
      headers,
      body: new URLSearchParams({ action, ...params }),
      cache: 'no-store',
      signal: abort?.signal,
    });
  } catch {
    throw new DeviceError(0, 'Unreachable');
  } finally {
    if (timer) clearTimeout(timer);
  }
  if (response.status === 401) throw new DeviceError(401, 'Access password required');
  if (!response.ok) throw new DeviceError(response.status, await response.text());
  return response.text();
}

// Sends a command and returns its reply. status is 0 if the device could not
// be reached at all. Connection failures and busy replies are retried, as
// setting relays is idempotent.
export function command(key, action, params = {}) {
  return enqueue(async () => {
    let lastError;
    for (let attempt = 0; attempt < COMMAND_RETRIES; attempt++) {
      if (attempt) await delay(RETRY_DELAY_MS * attempt);
      try {
        return await post(key, action, params);
      } catch (error) {
        lastError = error;
        if (!(error instanceof DeviceError) || (error.status !== 0 && error.status !== 503)) throw error;
      }
    }
    throw lastError;
  });
}

function expectTrue(reply) {
  if (reply.trim() !== 'true') throw new DeviceError(200, 'Unexpected reply');
}

export async function getStatus(key) {
  const reply = await command(key, 'get_status');
  let status;
  try {
    status = JSON.parse(reply);
  } catch {
    throw new DeviceError(200, 'Unexpected reply');
  }
  if (!status || typeof status.relays !== 'string') throw new DeviceError(200, 'Unexpected reply');
  if (!Number.isInteger(status.count)) status.count = status.relays.length;
  return status;
}

// value is a relay number from 1, or 'all'.
export async function setRelay(key, value, on) {
  expectTrue(await command(key, on ? 'set_on' : 'set_off', { value: String(value) }));
}

export async function setClock(key, clock) {
  expectTrue(await command(key, 'set_datetime', {
    year: String(clock.year),
    month: String(clock.month),
    day: String(clock.day),
    hour: String(clock.hour),
    minute: String(clock.minute),
    second: String(clock.second),
    tz: String(clock.tz),
  }));
}
