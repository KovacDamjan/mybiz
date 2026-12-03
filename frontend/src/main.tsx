import {useEffect,useState,type FormEvent} from 'react';
import {createRoot} from 'react-dom/client';
import {messages,initialLocale,saveLocale,type Locale} from './i18n';
import {identity,authenticate,logout,type Identity} from './auth';
import {Catalog} from './catalog';
import {Partners} from './partners';
import {Invoices} from './invoices';
import './style.css';
function App(){
 const [locale,setLocale]=useState<Locale>(initialLocale);
 const [selectedOrg,setSelectedOrg]=useState('');
 const [user,setUser]=useState<Identity|null>(null);
 const [loading,setLoading]=useState(true);
 const [busy,setBusy]=useState(false);
 const [error,setError]=useState(false);
 const [username,setUsername]=useState('');
 const [password,setPassword]=useState('');
 const t=messages[locale];
 const org=user?.organizations.find(o=>o.id===selectedOrg)??user?.organizations[0];
 useEffect(()=>{document.documentElement.lang=locale;saveLocale(locale)},[locale]);
 useEffect(()=>{let active=true;identity().then(v=>{if(active)setUser(v)}).catch(()=>{if(active)setError(true)}).finally(()=>{if(active)setLoading(false)});return()=>{active=false}},[]);
 async function signIn(e:FormEvent){e.preventDefault();setBusy(true);setError(false);try{setUser(await authenticate(username,password))}catch{setError(true)}finally{setPassword('');setBusy(false)}}
 async function signOut(){setBusy(true);setError(false);try{await logout();setUser(null)}catch{setError(true)}finally{setBusy(false)}}
 return <div className="layout"><aside><strong>MyBiz</strong><div style={{marginTop:16}}><label htmlFor="locale">{t.language} </label><select id="locale" value={locale} onChange={e=>setLocale(e.target.value==='en'?'en':'sl')}><option value="sl">Slovenščina</option><option value="en">English</option></select></div>{user&&<nav>{t.nav.map((n,i)=><div key={i} aria-current={i===0?'page':undefined}>{i===1&&org?<><a href="#invoice-drafts">{n}</a> <a className="sales-subnav" href="#quotes">{locale==='sl'?'Ponudbe':'Quotes'}</a></>:n}{i>3?' · '+t.pending:''}</div>)}</nav>}</aside><main>{error&&<p role="alert">{t.authError}</p>}{loading?<p role="status">{t.checking}</p>:user?<><h1>{t.title}</h1><section><p>{user.username}</p><button disabled={busy} onClick={signOut}>{t.logout}</button><h2>{t.organizations}</h2>{user.organizations.length?<ul>{user.organizations.map(o=><li key={o.id}>{o.legal_name} ({o.role})</li>)}</ul>:<p>{t.noOrganizations}</p>}<p>{t.intro}</p>{org&&<label>{t.organizations} <select value={org.id} onChange={e=>setSelectedOrg(e.target.value)}>{user.organizations.map(o=><option key={o.id} value={o.id}>{o.legal_name}</option>)}</select></label>}</section>{org&&<Catalog key={org.id} org={org.id} locale={locale} canWrite={org.role==='OWNER'}/>} {org&&<Partners key={'partners-'+org.id} org={org.id} locale={locale} canWrite={org.role==='OWNER'}/>}{org&&<Invoices key={'quotes-'+org.id} org={org.id} locale={locale} canWrite={org.role==='OWNER'} quote/>}{org&&<Invoices key={'invoices-'+org.id} org={org.id} locale={locale} canWrite={org.role==='OWNER'}/>}</>:<><h1>{t.login}</h1><section><form onSubmit={signIn} className="login-form"><label htmlFor="username">{t.username}</label><input id="username" autoComplete="username" required value={username} onChange={e=>setUsername(e.target.value)}/><label htmlFor="password">{t.password}</label><input id="password" type="password" autoComplete="current-password" required value={password} onChange={e=>setPassword(e.target.value)}/><button disabled={busy}>{t.login}</button></form></section></>}</main></div>;
}
createRoot(document.getElementById('root')!).render(<App/>);
