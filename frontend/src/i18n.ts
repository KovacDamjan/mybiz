export const messages = {
  sl: { title: 'Nadzorna plošča', intro: 'Razvojna različica – poslovni moduli še niso na voljo.', checking: 'Preverjanje povezave', ready: 'Strežnik je dosegljiv', error: 'Strežnik ni dosegljiv', pending: 'v pripravi', language: 'Jezik', nav: ['Nadzorna plošča','Prodaja','Poslovni partnerji','Storitve in izdelki','Finance','FURS in eDavki','Nastavitve'] },
  en: { title: 'Dashboard', intro: 'Development preview – business modules are not available yet.', checking: 'Checking connection', ready: 'Server is reachable', error: 'Server is unreachable', pending: 'coming soon', language: 'Language', nav: ['Dashboard','Sales','Business partners','Services and products','Finance','FURS and eDavki','Settings'] }
} as const;
export type Locale = keyof typeof messages;
export function initialLocale(): Locale {
  try { return localStorage.getItem('mybiz.locale') === 'en' ? 'en' : 'sl'; }
  catch { return 'sl'; }
}
export function saveLocale(locale: Locale) {
  try { localStorage.setItem('mybiz.locale', locale); } catch { /* storage unavailable */ }
}
