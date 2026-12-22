import { useEffect, useRef, useState } from 'react';
import { browserTime, formatCountdown, formatDeviceTime, needsClockSync, setRelaysInStatus } from './control.js';
import { DeviceError, getStatus, setClock, setRelay } from './device.js';
import Field from './Field.jsx';

const KEY_STORAGE = 'smartSwitchAccessKey';
const POLL_MS = 3000;
const CLOCK_SYNC_COOLDOWN_MS = 5000;

function readStoredKey() {
  try {
    return sessionStorage.getItem(KEY_STORAGE) || '';
  } catch {
    return '';
  }
}

function storeKey(key) {
  try {
    if (key) sessionStorage.setItem(KEY_STORAGE, key);
    else sessionStorage.removeItem(KEY_STORAGE);
  } catch {
    // Storage may be unavailable, such as in private mode; the key still works for this page.
  }
}

export default function Controller() {
  const [key, setKey] = useState(readStoredKey);
  const [status, setStatus] = useState(null);
  const [online, setOnline] = useState(true);
  const [locked, setLocked] = useState(false);
  const [busy, setBusy] = useState(false);
  const [notice, setNotice] = useState('');
  const [password, setPassword] = useState('');
  const [authError, setAuthError] = useState('');
  const [checking, setChecking] = useState(false);

  const heading = useRef(null);
  const passwordInput = useRef(null);
  const busyRef = useRef(false);
  const versionRef = useRef(0);
  const clockSyncingRef = useRef(false);
  const clockTriedAtRef = useRef(0);

  useEffect(() => {
    if (locked) passwordInput.current?.focus();
    else heading.current?.focus();
  }, [locked]);

  useEffect(() => {
    if (locked) return undefined;
    let stopped = false;
    let timer;

    async function syncClock(next) {
      if (clockSyncingRef.current) return;
      if (Date.now() - clockTriedAtRef.current < CLOCK_SYNC_COOLDOWN_MS) return;
      const clock = browserTime();
      if (!needsClockSync(next, clock)) return;
      clockSyncingRef.current = true;
      clockTriedAtRef.current = Date.now();
      try {
        await setClock(key, clock);
      } catch {
        // Tried again after the cooldown; the status poll reports connection problems.
      } finally {
        clockSyncingRef.current = false;
      }
    }

    async function poll() {
      if (!busyRef.current) {
        const version = versionRef.current;
        try {
          const next = await getStatus(key);
          if (stopped) return;
          if (versionRef.current === version) {
            versionRef.current += 1;
            setStatus(next);
          }
          setOnline(true);
          setLocked(false);
          syncClock(next);
        } catch (error) {
          if (stopped) return;
          if (error instanceof DeviceError && error.status === 401) {
            setLocked(true);
            setStatus(null);
            setOnline(true);
            return;
          }
          setOnline(false);
        }
      }
      if (!stopped) timer = setTimeout(poll, POLL_MS);
    }

    poll();
    return () => {
      stopped = true;
      clearTimeout(timer);
    };
  }, [key, locked]);

  async function unlock(event) {
    event.preventDefault();
    if (checking) return;
    setChecking(true);
    setAuthError('');
    try {
      const next = await getStatus(password);
      storeKey(password);
      versionRef.current += 1;
      setStatus(next);
      setOnline(true);
      setKey(password);
      setPassword('');
      setLocked(false);
    } catch (error) {
      if (error instanceof DeviceError && error.status === 401) {
        setAuthError('رمز دسترسی نادرست است.');
      } else {
        setAuthError('ارتباط با دستگاه برقرار نشد. دوباره تلاش کنید.');
      }
    }
    setChecking(false);
  }

  async function run(action, value, on) {
    if (busyRef.current) return;
    busyRef.current = true;
    setBusy(true);
    setNotice('');
    try {
      await action();
      versionRef.current += 1;
      setStatus((current) => (current ? setRelaysInStatus(current, value, on) : current));
      try {
        const next = await getStatus(key);
        versionRef.current += 1;
        setStatus(next);
      } catch {
        // The command went through; the next poll will fetch the full status.
      }
      setOnline(true);
    } catch (error) {
      if (error instanceof DeviceError && error.status === 401) {
        setLocked(true);
        setStatus(null);
        setOnline(true);
        return;
      }
      if (error instanceof DeviceError && error.status > 0) {
        setNotice('دستگاه دستور را نپذیرفت. دوباره تلاش کنید.');
      } else {
        setOnline(false);
      }
    } finally {
      busyRef.current = false;
      setBusy(false);
    }
  }

  function changePassword() {
    storeKey('');
    setKey('');
    setStatus(null);
    setLocked(true);
    setNotice('');
    setAuthError('');
  }

  if (locked) {
    return (
      <section>
        <form onSubmit={unlock} noValidate>
          <h1 ref={heading} tabIndex={-1}>رمز دسترسی</h1>
          <p>برای کنترل دستگاه، رمز دسترسی آن را وارد کنید.</p>
          <Field
            ref={passwordInput}
            label="رمز دسترسی"
            type="password"
            value={password}
            error={authError}
            autoComplete="current-password"
            dir="ltr"
            onChange={(event) => {
              setPassword(event.target.value);
              setAuthError('');
            }}
          />
          <button disabled={checking}>{checking ? 'در حال بررسی…' : 'ورود'}</button>
        </form>
      </section>
    );
  }

  const count = status ? status.count : 0;
  const relays = Array.from({ length: count }, (_, i) => status.relays[i] === '1');

  return (
    <section>
      <div className="title-row">
        <h1 ref={heading} tabIndex={-1}>کلیدهای هوشمند</h1>
        {key && (
          <button type="button" className="link" onClick={changePassword}>تغییر رمز</button>
        )}
      </div>

      {!status && (
        <p role="status">
          {online ? 'در حال اتصال به دستگاه…' : 'ارتباط با دستگاه برقرار نشد. دوباره تلاش می‌شود…'}
        </p>
      )}

      {status && (
        <>
          {!online && <p className="error" role="alert">ارتباط با دستگاه قطع شد. در حال تلاش دوباره…</p>}
          {notice && <p className="error" role="alert">{notice}</p>}
          {!status.time_valid && (
            <p className="hint">ساعت دستگاه تنظیم نشده است؛ زمان‌بندی‌ها تا تنظیم آن اجرا نمی‌شوند.</p>
          )}
          {status.storage_ok === false && (
            <p className="hint">حافظه دستگاه آماده نیست؛ زمان‌بندی‌ها ذخیره نمی‌شوند.</p>
          )}

          <div className="bulk">
            <button
              type="button"
              disabled={busy}
              onClick={() => run(() => setRelay(key, 'all', true), 'all', true)}
            >
              همه روشن
            </button>
            <button
              type="button"
              className="secondary"
              disabled={busy}
              onClick={() => run(() => setRelay(key, 'all', false), 'all', false)}
            >
              همه خاموش
            </button>
          </div>

          <div className="relays">
            {relays.map((on, index) => (
              <button
                key={index}
                type="button"
                className={`relay${on ? ' on' : ''}`}
                aria-pressed={on}
                disabled={busy}
                onClick={() => run(() => setRelay(key, index + 1, !on), index + 1, !on)}
              >
                <span className="relay-number">کلید {(index + 1).toLocaleString('fa')}</span>
                <span className="relay-state">{on ? 'روشن' : 'خاموش'}</span>
              </button>
            ))}
          </div>

          {status.auto_off > 0 && (
            <p className="hint">کلید ۸ تا {formatCountdown(status.auto_off)} دیگر خودکار خاموش می‌شود.</p>
          )}
          <p className="meta">
            {status.time_valid ? `ساعت دستگاه: ${formatDeviceTime(status.time)}` : 'ساعت دستگاه تنظیم نشده است'}
          </p>
        </>
      )}
    </section>
  );
}
