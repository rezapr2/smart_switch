import { useState } from 'react';
import Field from './Field.jsx';
import { MAX_MODULES } from './config.js';

// Each step gets `bind(name)`, which connects an input to a setting, along with
// all the current `values`, the `search` for Wi-Fi networks, and whether the
// device has relay `modules` to count.

function Welcome({ bind }) {
  return (
    <>
      <p>تنظیمات اولیه سرور گلد اطلس</p>
      <Field label="شماره همراه (اختیاری)" type="tel" maxLength={20} {...bind('mbl')} />
    </>
  );
}

function AccessPoint({ bind }) {
  return (
    <>
      <p>نام و رمز عبور دلخواه شما برای ساخت شبکه محلی استفاده می‌شود. لطفاً از حروف انگلیسی استفاده کنید.</p>
      <Field label="نام سرور داخلی" maxLength={32} {...bind('anm')} />
      <Field label="رمز سرور داخلی (حداقل ۸ حرف)" maxLength={63} {...bind('anp')} />
    </>
  );
}

// Longer than any network's name.
const OTHER = 'a network that is not in the list';

function Modem({ bind, values, setValue, search }) {
  const { networks, searching, failed, refresh } = search;
  const { wnm } = values;
  const isListed = networks.some(({ name }) => name === wnm);
  const [typing, setTyping] = useState(wnm !== '' && !isListed);
  const isOpen = !typing && networks.some(({ name, open }) => name === wnm && open);

  function choose(name) {
    setTyping(name === OTHER);
    setValue('wnm', name === OTHER ? '' : name);
    if (name === '' || networks.some((network) => network.name === name && network.open)) setValue('wnp', '');
  }

  return (
    <>
      <p>اتصال به مودم برای کنترل دستگاه از طریق شبکه خانگی است. می‌توانید از این مرحله صرف نظر کنید.</p>
      <Field
        as="select"
        label="مودم شما"
        hint="فقط شبکه‌های ۲٫۴ گیگاهرتز نمایش داده می‌شوند."
        {...(typing ? {} : bind('wnm'))}
        value={typing ? OTHER : wnm}
        onChange={(event) => choose(event.target.value)}
      >
        <option value="">بدون مودم</option>
        {!typing && wnm && !isListed && <option value={wnm}>{wnm}</option>}
        {networks.map(({ name, open }) => (
          <option key={name} value={name}>{open ? `${name} (بدون رمز)` : name}</option>
        ))}
        <option value={OTHER}>شبکه دیگر (وارد کردن نام)</option>
      </Field>
      <p className="search" role="status">
        {searching && 'در حال جستجوی شبکه‌ها…'}
        {failed && 'جستجوی شبکه‌ها انجام نشد. دوباره جستجو کنید یا نام مودم را وارد کنید.'}
        {!searching && !failed && networks.length === 0 && 'هیچ شبکه‌ای پیدا نشد.'}
      </p>
      <button type="button" className="back" disabled={searching} onClick={refresh}>جستجوی دوباره</button>
      {typing && <Field label="نام مودم شما" maxLength={32} {...bind('wnm')} />}
      {(typing || (wnm && !isOpen)) && <Field label="رمز مودم شما" maxLength={64} {...bind('wnp')} />}
    </>
  );
}

function Device({ bind, values, setValue, modules }) {
  return (
    <>
      {modules && (
        <Field as="select" label="تعداد کل ماژول‌های رله (هر ماژول ۸ کانال)" {...bind('cmp')}>
          {Array.from({ length: MAX_MODULES }, (_, i) => (
            <option key={i}>{i + 1}</option>
          ))}
        </Field>
      )}
      <Field
        label="رمز دسترسی برنامه (حداقل ۸ حرف)"
        hint="بدون این رمز، هیچ برنامه‌ای نمی‌تواند رله‌ها را کنترل کند."
        maxLength={63}
        disabled={values.open}
        {...bind('acp')}
      />
      <label className="check">
        <input type="checkbox" checked={values.open} onChange={(event) => setValue('open', event.target.checked)} />
        <span>
          برنامه موبایل من از رمز دسترسی پشتیبانی نمی‌کند. (ناامن: هر دستگاه متصل به شبکه می‌تواند رله‌ها را کنترل کند)
        </span>
      </label>
    </>
  );
}

function Confirm({ values, modules }) {
  return (
    <>
      <p>پس از تأیید، دستگاه با تنظیمات زیر راه‌اندازی می‌شود.</p>
      <dl>
        <dt>نام سرور داخلی</dt>
        <dd><bdi className="typed">{values.anm}</bdi></dd>
        <dt>مودم</dt>
        <dd>{values.wnm ? <bdi className="typed">{values.wnm}</bdi> : 'تنظیم نشده'}</dd>
        {modules && (
          <>
            <dt>تعداد ماژول‌های رله</dt>
            <dd>{values.cmp}</dd>
          </>
        )}
        <dt>رمز دسترسی</dt>
        <dd>{values.open ? 'غیرفعال (ناامن)' : 'فعال'}</dd>
      </dl>
    </>
  );
}

export const STEPS = [
  { title: 'خوش آمدید!', fields: ['mbl'], Content: Welcome },
  { title: 'تنظیمات سرور داخلی وای فای', fields: ['anm', 'anp'], Content: AccessPoint },
  { title: 'تنظیمات مودم', fields: ['wnm', 'wnp'], Content: Modem },
  { title: 'سایر تنظیمات دستگاه', fields: ['cmp', 'acp'], Content: Device },
  { title: 'تأیید تنظیمات', fields: [], Content: Confirm },
];
