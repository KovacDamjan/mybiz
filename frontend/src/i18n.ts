export const messages = {
  sl: { login: 'Prijava', logout: 'Odjava', username: 'Uporabniško ime', password: 'Geslo', authError: 'Prijava ali odjava ni uspela. Poskusi znova.', organizations: 'Podjetja', noOrganizations: 'Ni dostopnih podjetij.', title: 'Nadzorna plošča', intro: 'Razvojna različica – poslovni moduli še niso na voljo.', checking: 'Preverjanje povezave', ready: 'Strežnik je dosegljiv', error: 'Strežnik ni dosegljiv', pending: 'v pripravi', language: 'Jezik', nav: ['Nadzorna plošča','Prodaja','Poslovni partnerji','Storitve in izdelki','Finance','FURS in eDavki','Nastavitve'] },
  en: { login: 'Sign in', logout: 'Sign out', username: 'Username', password: 'Password', authError: 'Sign-in or sign-out failed. Try again.', organizations: 'Organizations', noOrganizations: 'No accessible organizations.', title: 'Dashboard', intro: 'Development preview – business modules are not available yet.', checking: 'Checking connection', ready: 'Server is reachable', error: 'Server is unreachable', pending: 'coming soon', language: 'Language', nav: ['Dashboard','Sales','Business partners','Services and products','Finance','FURS and eDavki','Settings'] }
} as const;
export type Locale = keyof typeof messages;
export function initialLocale(): Locale {
  try { return localStorage.getItem('mybiz.locale') === 'en' ? 'en' : 'sl'; }
  catch { return 'sl'; }
}
export function saveLocale(locale: Locale) {
  try { localStorage.setItem('mybiz.locale', locale); } catch { /* storage unavailable */ }
}
