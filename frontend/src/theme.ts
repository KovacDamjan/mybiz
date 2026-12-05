export type ThemePreference='system'|'light'|'dark';
const key='mybiz.theme';

export function normalizeTheme(value:string|null):ThemePreference{
 return value==='light'||value==='dark'?value:'system';
}

export function readTheme():ThemePreference{
 try{return normalizeTheme(localStorage.getItem(key))}
 catch{return 'system'}
}

export function applyTheme(preference:ThemePreference,trackSystem=true){
 const media=window.matchMedia('(prefers-color-scheme: dark)');
 const refresh=()=>{
  document.documentElement.dataset.theme=preference==='system'?(media.matches?'dark':'light'):preference;
 };
 refresh();
 if(!trackSystem||preference!=='system')return;
 media.addEventListener('change',refresh);
 return ()=>media.removeEventListener('change',refresh);
}

export function saveTheme(preference:ThemePreference){
 try{
  if(preference==='system')localStorage.removeItem(key);
  else localStorage.setItem(key,preference);
 }catch{/* The session can still use the chosen theme. */}
}
