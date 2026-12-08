// The settings the device accepts. The limits are enforced by handleConfigSave()
// in src/main.cpp: keep the two in step.

export const MAX_MODULES = 8;

export const INITIAL_VALUES = {
  mbl: '', // owner's mobile number
  anm: '', // access point name
  anp: '', // access point password
  wnm: '', // home Wi-Fi name
  wnp: '', // home Wi-Fi password
  cmp: '1', // total relay modules
  acp: '', // access password for the app
  open: false, // do without an access password
};

const bytes = (text) => new TextEncoder().encode(text).length;
const isEnglish = (text) => /^[ -~]+$/.test(text);

const RULES = {
  mbl: ({ mbl }) => /^\+?\d{0,19}$/.test(toEnglishDigits(mbl.trim())) || 'شماره همراه معتبر نیست.',
  anm: ({ anm }) => (isEnglish(anm) && anm.length <= 32) || 'نام سرور داخلی را با حروف انگلیسی وارد کنید.',
  anp: ({ anp }) => isPassword(anp) || 'رمز سرور داخلی باید حداقل ۸ حرف انگلیسی باشد.',
  wnm: ({ wnm, wnp }) => {
    if (wnp && !wnm) return 'نام مودم را وارد کنید.';
    return bytes(wnm) <= 32 || 'نام مودم بیش از حد طولانی است.';
  },
  wnp: ({ wnp }) => bytes(wnp) <= 64 || 'رمز مودم بیش از حد طولانی است.',
  cmp: ({ cmp }) => (Number(cmp) >= 1 && Number(cmp) <= MAX_MODULES) || 'تعداد ماژول‌ها معتبر نیست.',
  acp: ({ acp, open }) => open || isPassword(acp) || 'رمز دسترسی باید حداقل ۸ حرف انگلیسی باشد.',
};

function isPassword(text) {
  return isEnglish(text) && text.length >= 8 && text.length <= 63;
}

export function toEnglishDigits(text) {
  return text
    .replace(/[۰-۹]/g, (digit) => digit.charCodeAt(0) - 0x06f0)
    .replace(/[٠-٩]/g, (digit) => digit.charCodeAt(0) - 0x0660);
}

// Returns an object of error messages, empty if all the named fields are valid.
export function validate(fields, values) {
  const errors = {};
  for (const field of fields) {
    const result = RULES[field](values);
    if (result !== true) errors[field] = result;
  }
  return errors;
}

export function toForm(values) {
  const { open, acp, mbl, ...rest } = values;
  return new URLSearchParams({
    ...rest,
    mbl: toEnglishDigits(mbl.trim()),
    ...(open ? { open: '1' } : { acp }),
  });
}
