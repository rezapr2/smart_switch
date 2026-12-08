import { useEffect, useRef } from 'react';

export default function Message({ title, children }) {
  const heading = useRef(null);
  useEffect(() => heading.current.focus(), []);
  return (
    <section>
      <h1 ref={heading} tabIndex={-1}>{title}</h1>
      <p>{children}</p>
    </section>
  );
}
