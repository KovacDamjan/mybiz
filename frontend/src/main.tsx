import {useEffect,useState} from 'react';
import {createRoot} from 'react-dom/client';
import {messages,initialLocale,saveLocale,type Locale} from './i18n';
import './style.css';
function App(){
 const [locale,setLocale]=useState<Locale>(initialLocale);
 const [status,setStatus]=useState<'checking'|'ready'|'error'>('checking');
 const t=messages[locale];
 useEffect(()=>{document.documentElement.lang=locale;saveLocale(locale)},[locale]);
 useEffect(()=>{const c=new AbortController(); fetch('/api/v1/status',{signal:c.signal}).then(r=>{if(!r.ok)throw Error();return r.json()}).then(v=>setStatus(v.application==='MyBiz'?'ready':'error')).catch(()=>{if(!c.signal.aborted)setStatus('error')});return()=>c.abort()},[]);
 return <div className="layout"><aside><strong>MyBiz</strong><div style={{marginTop:16}}><label htmlFor="locale">{t.language} </label><select id="locale" value={locale} onChange={e=>setLocale(e.target.value==='en'?'en':'sl')}><option value="sl" lang="sl">Slovenščina</option><option value="en" lang="en">English</option></select></div><nav>{t.nav.map((n,i)=><div key={i} aria-current={i===0?'page':undefined}>{n}{i!==0?' · '+t.pending:''}</div>)}</nav></aside><main><h1>{t.title}</h1><section><p>{t.intro}</p><p role="status">{t[status]}</p></section></main></div>;
}
createRoot(document.getElementById('root')!).render(<App/>);
