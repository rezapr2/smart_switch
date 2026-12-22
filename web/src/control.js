// Helpers for the controller page. The device clock is local wall-clock time,
// reported as a Unix time as if it were UTC (see DeviceTime in the Android app).

export const CLOCK_TOLERANCE_SECONDS = 30;

// The browser's local time in the same form the device expects.
export function browserTime(date = new Date()) {
  const year = date.getFullYear();
  const month = date.getMonth() + 1;
  const day = date.getDate();
  const hour = date.getHours();
  const minute = date.getMinutes();
  const second = date.getSeconds();
  return {
    year,
    month,
    day,
    hour,
    minute,
    second,
    tz: -date.getTimezoneOffset(), // minutes east of UTC
    epoch: Math.floor(Date.UTC(year, month - 1, day, hour, minute, second) / 1000),
  };
}

export function needsClockSync(status, clock, toleranceSeconds = CLOCK_TOLERANCE_SECONDS) {
  return !status.time_valid || Math.abs(status.time - clock.epoch) >= toleranceSeconds;
}

// The status with a relay (from 1) or 'all' switched, for an immediate reply
// before the next status poll.
export function setRelaysInStatus(status, value, on) {
  const bits = status.relays.split('');
  const bit = on ? '1' : '0';
  if (value === 'all') {
    for (let i = 0; i < status.count; i++) bits[i] = bit;
  } else {
    bits[Number(value) - 1] = bit;
  }
  return { ...status, relays: bits.join('') };
}

// Seconds as m:ss.
export function formatCountdown(seconds) {
  const total = Math.max(0, Math.floor(seconds));
  const rest = String(total % 60).padStart(2, '0');
  return `${Math.floor(total / 60)}:${rest}`;
}

// The device keeps local wall-clock time as if it were UTC.
export function formatDeviceTime(epoch) {
  const date = new Date(epoch * 1000);
  const pad = (number) => String(number).padStart(2, '0');
  return `${pad(date.getUTCHours())}:${pad(date.getUTCMinutes())}`;
}
