import { useEffect, useRef, useState } from 'react';
import { hasModules, saveConfig } from './api.js';
import { INITIAL_VALUES, validate } from './config.js';
import { STEPS } from './steps.jsx';
import { useNetworks } from './useNetworks.js';

export default function Wizard({ onSaved }) {
  const [values, setValues] = useState(INITIAL_VALUES);
  const [errors, setErrors] = useState({});
  const [step, setStep] = useState(0);
  const [saving, setSaving] = useState(false);
  const [failed, setFailed] = useState(false);
  const search = useNetworks(); // from the start, to have them by the time they are needed
  const [modules, setModules] = useState(true);

  useEffect(() => {
    let stopped = false;
    hasModules().then((found) => stopped || setModules(found));
    return () => {
      stopped = true;
    };
  }, []);

  const form = useRef(null);
  const heading = useRef(null);
  const shownStep = useRef(0);
  const fieldToFocus = useRef(null);

  const { title, fields, Content } = STEPS[step];
  const isLast = step === STEPS.length - 1;

  // Moving to another step takes the focus along, for keyboards and screen readers.
  useEffect(() => {
    if (shownStep.current === step) return;
    shownStep.current = step;
    const field = fieldToFocus.current && form.current.elements[fieldToFocus.current];
    fieldToFocus.current = null;
    (field || heading.current).focus();
  }, [step]);

  function setValue(name, value) {
    setValues((current) => ({ ...current, [name]: value }));
    setErrors({});
  }

  function bind(name) {
    return {
      name,
      value: values[name],
      error: errors[name],
      onChange: (event) => setValue(name, event.target.value),
    };
  }

  function goTo(index) {
    setErrors({});
    setFailed(false);
    setStep(index);
  }

  async function save() {
    setSaving(true);
    setFailed(false);
    try {
      const { field } = await saveConfig(values);
      if (!field) {
        onSaved(values.anm);
        return;
      }
      const index = STEPS.findIndex((s) => s.fields.includes(field));
      if (index < 0) throw new Error(field);
      fieldToFocus.current = field;
      goTo(index);
      setErrors({ [field]: 'دستگاه این مقدار را نپذیرفت.' });
    } catch {
      setFailed(true);
    }
    setSaving(false);
  }

  function handleSubmit(event) {
    event.preventDefault();
    if (saving) return;
    const found = validate(fields, values);
    setErrors(found);
    const [firstInvalid] = Object.keys(found);
    if (firstInvalid) form.current.elements[firstInvalid].focus();
    else if (isLast) save();
    else goTo(step + 1);
  }

  return (
    <form ref={form} onSubmit={handleSubmit} noValidate autoComplete="off">
      <ol className="progress" aria-hidden="true">
        {STEPS.map((s, i) => (
          <li key={s.title} className={i <= step ? 'reached' : undefined} />
        ))}
      </ol>
      <p className="position">{`مرحله ${(step + 1).toLocaleString('fa')} از ${STEPS.length.toLocaleString('fa')}`}</p>
      <h1 ref={heading} tabIndex={-1}>{title}</h1>

      <Content bind={bind} values={values} setValue={setValue} search={search} modules={modules} />

      {failed && <p className="error" role="alert">ذخیره تنظیمات انجام نشد. اتصال به دستگاه را بررسی و دوباره تلاش کنید.</p>}
      <button disabled={saving}>{saving ? 'در حال ذخیره…' : isLast ? 'تأیید' : 'ادامه'}</button>
      {step > 0 && (
        <button type="button" className="back" disabled={saving} onClick={() => goTo(step - 1)}>برگشت</button>
      )}
    </form>
  );
}
