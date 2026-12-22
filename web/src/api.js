import { toForm } from './config.js';

export async function isConfigured() {
  const response = await fetch('config', { cache: 'no-store' });
  if (!response.ok) throw new Error(`HTTP ${response.status}`);
  return (await response.text()).trim() === '1';
}

// Whether the device's relays come in modules, so that setup asks how many. The
// touch panel has a fixed number. Assumes modules if the device does not say.
export async function hasModules() {
  try {
    const response = await fetch('command?action=get_status', { cache: 'no-store' });
    return !response.ok || (await response.json()).modules !== false;
  } catch {
    return true;
  }
}

const POLL_MS = 1000;
const SEARCH_LIMIT_MS = 20000;

// Resolves to the Wi-Fi networks in reach of the device, strongest first, as
// { name, open }. `refresh` searches again instead of using the latest results.
export async function findNetworks({ refresh, signal }) {
  const deadline = Date.now() + SEARCH_LIMIT_MS;
  while (!signal.aborted && Date.now() < deadline) {
    try {
      const response = await fetch(refresh ? 'networks?refresh=1' : 'networks', { cache: 'no-store', signal });
      if (response.status === 200) {
        const networks = await response.json();
        return networks.filter(({ name }) => !name.includes('\ufffd')); // not in UTF-8: cannot be sent back
      }
      if (response.status === 202) refresh = false;
    } catch {
      // Searching can interrupt the connection to the device for a moment.
    }
    await new Promise((resolve) => setTimeout(resolve, POLL_MS));
  }
  throw new Error('No networks');
}

// Resolves to {} once saved, or to the name of the `field` the device refused.
export async function saveConfig(values) {
  const response = await fetch('configsave', { method: 'POST', body: toForm(values) });
  if (response.ok) return {};
  const text = await response.text();
  if (text.startsWith('invalid:')) return { field: text.slice('invalid:'.length) };
  throw new Error(text);
}
