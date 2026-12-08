import { useEffect, useState } from 'react';
import { isConfigured } from './api.js';
import Message from './Message.jsx';
import Wizard from './Wizard.jsx';

const RETRY_MS = 2000;

export default function App() {
  const [view, setView] = useState('loading');
  const [networkName, setNetworkName] = useState('');

  useEffect(() => {
    let stopped = false;
    let timer;
    async function check() {
      try {
        const configured = await isConfigured();
        if (!stopped) setView(configured ? 'configured' : 'wizard');
      } catch {
        if (!stopped) timer = setTimeout(check, RETRY_MS);
      }
    }
    check();
    return () => {
      stopped = true;
      clearTimeout(timer);
    };
  }, []);

  function handleSaved(name) {
    setNetworkName(name);
    setView('saved');
  }

  return (
    <main>
      {view === 'loading' && <p role="status">در حال اتصال به دستگاه…</p>}
      {view === 'wizard' && <Wizard onSaved={handleSaved} />}
      {view === 'configured' && (
        <Message title="دستگاه تنظیم شده است">برای کنترل دستگاه از برنامه موبایل استفاده کنید.</Message>
      )}
      {view === 'saved' && (
        <Message title="تنظیمات ذخیره شد">
          دستگاه در حال راه‌اندازی مجدد است. سپس به وای فای «<bdi className="typed">{networkName}</bdi>» متصل شوید.
        </Message>
      )}
    </main>
  );
}
