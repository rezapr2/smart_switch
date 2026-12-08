import { useId } from 'react';

// A labelled input, or whatever control is passed as `as`.
export default function Field({ as: Control = 'input', label, hint, error, ...props }) {
  const id = useId();
  const describedBy = [error && `${id}-error`, hint && `${id}-hint`].filter(Boolean).join(' ');
  return (
    <div className="field">
      <label htmlFor={id}>{label}</label>
      <Control
        id={id}
        className="typed"
        autoCapitalize="off"
        autoComplete="off"
        autoCorrect="off"
        spellCheck={false}
        aria-invalid={error ? true : undefined}
        aria-describedby={describedBy || undefined}
        {...props}
      />
      {error && <p className="error" id={`${id}-error`}>{error}</p>}
      {hint && <p id={`${id}-hint`}>{hint}</p>}
    </div>
  );
}
