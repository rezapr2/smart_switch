import { toForm } from './config.js';

export async function isConfigured() {
  const response = await fetch('config', { cache: 'no-store' });
  if (!response.ok) throw new Error(`HTTP ${response.status}`);
  return (await response.text()).trim() === '1';
}

// Resolves to {} once saved, or to the name of the `field` the device refused.
export async function saveConfig(values) {
  const response = await fetch('configsave', { method: 'POST', body: toForm(values) });
  if (response.ok) return {};
  const text = await response.text();
  if (text.startsWith('invalid:')) return { field: text.slice('invalid:'.length) };
  throw new Error(text);
}
