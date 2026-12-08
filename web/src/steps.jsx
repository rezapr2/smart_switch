import Field from './Field.jsx';
import { MAX_MODULES } from './config.js';

// Each step gets `bind(name)`, which connects an input to a setting, along with
// all the current `values`.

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

function Modem({ bind }) {
  return (
    <>
      <p>اتصال به مودم برای کنترل دستگاه از طریق شبکه خانگی است. می‌توانید از این مرحله صرف نظر کنید.</p>
      <Field label="نام مودم شما" maxLength={32} {...bind('wnm')} />
      <Field label="رمز مودم شما" maxLength={64} {...bind('wnp')} />
    </>
  );
}

function Device({ bind, values, setValue }) {
  return (
    <>
      <Field as="select" label="تعداد کل ماژول‌های رله (هر ماژول ۸ کانال)" {...bind('cmp')}>
        {Array.from({ length: MAX_MODULES }, (_, i) => (
          <option key={i}>{i + 1}</option>
        ))}
      </Field>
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

function Confirm({ values }) {
  return (
    <>
      <p>پس از تأیید، دستگاه با تنظیمات زیر راه‌اندازی می‌شود.</p>
      <dl>
        <dt>نام سرور داخلی</dt>
        <dd><bdi className="typed">{values.anm}</bdi></dd>
        <dt>مودم</dt>
        <dd>{values.wnm ? <bdi className="typed">{values.wnm}</bdi> : 'تنظیم نشده'}</dd>
        <dt>تعداد ماژول‌های رله</dt>
        <dd>{values.cmp}</dd>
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
