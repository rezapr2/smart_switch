import { useEffect, useState } from 'react';
import { findNetworks } from './api.js';

// The Wi-Fi networks in reach of the device.
export function useNetworks() {
  const [networks, setNetworks] = useState([]);
  const [status, setStatus] = useState('searching');
  const [attempt, setAttempt] = useState(0);

  useEffect(() => {
    const controller = new AbortController();
    const { signal } = controller;
    findNetworks({ refresh: attempt > 0, signal }).then(
      (found) => {
        if (signal.aborted) return;
        setNetworks(found);
        setStatus('done');
      },
      () => {
        if (!signal.aborted) setStatus('failed');
      },
    );
    return () => controller.abort();
  }, [attempt]);

  function refresh() {
    setStatus('searching');
    setAttempt(attempt + 1);
  }

  return { networks, searching: status === 'searching', failed: status === 'failed', refresh };
}
