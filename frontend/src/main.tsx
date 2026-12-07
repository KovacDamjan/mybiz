import {useEffect,useRef,useState,type FormEvent} from 'react';
import {createRoot} from 'react-dom/client';
import {messages,initialLocale,saveLocale,type Locale} from './i18n';
import {identity,authenticate,logout,type Identity} from './auth';
import {Catalog} from './catalog';
import {Partners} from './partners';
import {BookedInvoice,readBookedInvoiceId} from './booked-invoice';
import {Invoices} from './invoices';
import {Credits} from './credits';
import {Finance} from './finance';
import {Expenses} from './expenses';
import {Assets} from './assets';
import {Reports} from './reports';
import {BusinessSnapshot} from './business-snapshot';
import {ReceivableSnapshot} from './receivable-snapshot';
import {TaxReview,type TaxReviewNavigation} from './tax-review';
import {TaxCalendar} from './tax-calendar';
import {AccountSecurity} from './account-security';
import {DocumentBranding} from './document-branding';
import {CompanyProfile} from './company-profile';
import {Brand,Icon} from './icons';
import {applyTheme,normalizeTheme,readTheme,saveTheme,type ThemePreference} from './theme';
import './style.css';

const initialTheme=readTheme();
// Set the correct initial palette before React paints the first screen.
applyTheme(initialTheme,false);
const themeCopy={
 sl:{label:'Barvna tema',system:'Sistem',light:'Svetla',dark:'Temna'},
 en:{label:'Color theme',system:'System',light:'Light',dark:'Dark'}
};

const nav={
 sl:{'booked-invoice':'Knjiženi račun',overview:'Pregled',quotes:'Ponudbe','invoice-drafts':'Računi',credits:'Dobropisi',contracts:'Pogodbe',finance:'Finance',expenses:'Stroški',assets:'Osnovna sredstva',reports:'Letni pregled','tax-review':'Letni obračun','tax-calendar':'Koledar',partners:'Partnerji',catalog:'Storitve',workspace:'DELOVNI PROSTOR',account:'Račun',demo:'Razvojna različica',welcome:'Poslovanje na enem mestu',intro:'Preveri letošnje poslovanje ali nadaljuj z delom.',sales:'Prodaja',directory:'Poslovanje',skip:'Preskoči na vsebino','account-security':'Varnost','document-branding':'Videz dokumentov','company-profile':'Podatki podjetja',secondFactor:'Koda iz aplikacije ali obnovitvena koda',secondHelp:'Vnesi svežo kodo ali eno od obnovitvenih kod.',loginLimited:'Preveč poskusov prijave. Počakaj pol minute in poskusi znova.'},
 en:{'booked-invoice':'Booked invoice',overview:'Overview',quotes:'Quotes','invoice-drafts':'Invoices',credits:'Credit notes',contracts:'Contracts',finance:'Finance',expenses:'Expenses',assets:'Fixed assets',reports:'Annual overview','tax-review':'Annual return','tax-calendar':'Calendar',partners:'Partners',catalog:'Services',workspace:'WORKSPACE',account:'Account',demo:'Development preview',welcome:'Your business at a glance',intro:'Check this year’s activity or pick up where you left off.',sales:'Sales',directory:'Business',skip:'Skip to content','account-security':'Security','document-branding':'Document appearance','company-profile':'Company details',secondFactor:'Authenticator or recovery code',secondHelp:'Enter a fresh code or one of your recovery codes.',loginLimited:'Too many sign-in attempts. Wait half a minute and try again.'}
};
const routes=['overview','quotes','invoice-drafts','credits','contracts','finance','expenses','assets','reports','tax-review','tax-calendar','partners','catalog','company-profile','document-branding','account-security'] as const;
type Route=typeof routes[number]|'booked-invoice';
const primaryRoutes=['invoice-drafts','catalog','tax-review'] as const;
const simple={
 sl:{menu:'Glavni meni',settings:'Nastavitve',extras:'Dodatna orodja',annual:'Letni obračun',tax:'DDD-DDD',report:'Pregled leta',annualHint:'Najprej preveri podatke za izbrano leto. Izvoz za eDavke bo v tem koraku, ko bo uradno preverjen.'},
 en:{menu:'Main menu',settings:'Settings',extras:'Additional tools',annual:'Annual return',tax:'DDD-DDD',report:'Annual overview',annualHint:'Check the figures for the selected year first. The eDavki export will appear here once verified.'}
};
const routeIcon={overview:'overview',quotes:'quote','invoice-drafts':'invoice',credits:'credit',contracts:'contract',finance:'finance',expenses:'expense',assets:'asset',reports:'report','tax-review':'tax','tax-calendar':'calendar',partners:'people',catalog:'catalog','account-security':'security','document-branding':'brief','company-profile':'brief'} as const;
function readRoute():Route{
 const hash=window.location.hash.slice(1).split('/')[0];
 return hash==='booked-invoice'?hash:(routes.find(x=>x===hash)??'invoice-drafts');
}

function App(){
 const [locale,setLocale]=useState<Locale>(initialLocale);
 const [theme,setTheme]=useState<ThemePreference>(initialTheme);
 const [selectedOrg,setSelectedOrg]=useState('');
 const [issuerRevision,notifyIssuerSaved]=useState(0);
 const [user,setUser]=useState<Identity|null>(null);
 const [route,setRoute]=useState<Route>(readRoute);
 const [bookedId,setBookedId]=useState(readBookedInvoiceId);
 const [loading,setLoading]=useState(true),[busy,setBusy]=useState(false),[error,setError]=useState(false);
 const [username,setUsername]=useState(''),[password,setPassword]=useState('');
 const [secondNeeded,setSecondNeeded]=useState(false),[secondFactor,setSecondFactor]=useState(''),[limited,setLimited]=useState(false);
 const secondRef=useRef<HTMLInputElement>(null);
 const taxReviewRef=useRef<TaxReviewNavigation>(null);
 const t=messages[locale],n=nav[locale],simpleText=simple[locale];
 const org=user?.organizations.find(o=>o.id===selectedOrg)??user?.organizations[0];
 useEffect(()=>{document.documentElement.lang=locale;saveLocale(locale)},[locale]);
 useEffect(()=>{saveTheme(theme);return applyTheme(theme)},[theme]);
 useEffect(()=>{
  function sync(){
   if(location.hash==='#main-content')return;
   setRoute(readRoute());
   setBookedId(readBookedInvoiceId());
   window.scrollTo(0,0);
  }
  window.addEventListener('hashchange',sync);return()=>window.removeEventListener('hashchange',sync);
 },[]);
 useEffect(()=>{let active=true;identity().then(v=>{if(active)setUser(v)}).catch(()=>{if(active)setError(true)}).finally(()=>{if(active)setLoading(false)});return()=>{active=false}},[]);
 async function signIn(e:FormEvent){
  e.preventDefault();setBusy(true);setError(false);setLimited(false);
  try{setUser(await authenticate(username,password,secondFactor));setPassword('');setSecondNeeded(false)}
  catch(e){
   if((e as Error).message==='second-factor-required'){setSecondNeeded(true);requestAnimationFrame(()=>secondRef.current?.focus())}
   else if((e as Error).message==='login-limited'){setLimited(true);setPassword('');setSecondNeeded(false)}
   else{setError(true);if(!secondNeeded)setPassword('')}
  }finally{setSecondFactor('');setBusy(false)}
 }
 function reauthenticate(){setUser(null);setPassword('');setSecondNeeded(false);setError(false);setLimited(false)}
 async function signOut(){setBusy(true);setError(false);try{await logout();setUser(null)}catch{setError(true)}finally{setBusy(false)}}
 function openTaxReviewYear(year:number){
  if(taxReviewRef.current?.openYear(year))location.hash='#tax-review';
 }
 const language=<select id="locale" aria-label={t.language} value={locale} onChange={e=>setLocale(e.target.value==='en'?'en':'sl')}><option value="sl">Slovenščina</option><option value="en">English</option></select>;
 const appearance=themeCopy[locale];
 const themePicker=<select className="theme-picker" id="theme" aria-label={appearance.label} title={appearance.label} value={theme}
  onChange={e=>setTheme(normalizeTheme(e.target.value))}>
  <option value="system">{appearance.system}</option><option value="light">{appearance.light}</option><option value="dark">{appearance.dark}</option>
 </select>;
 return <div className={user?'layout':'auth-shell'}>
  <a className="skip-link" href="#main-content">{n.skip}</a>
  {user&&<aside className="sidebar">
   <a className="brand-link" href="#invoice-drafts" aria-label="MyBiz"><Brand/></a>
   <div className="workspace-id"><span className="org-icon"><Icon name="brief" size={17}/></span><div><span className="eyebrow">{n.workspace}</span><strong>{org?.legal_name??'MyBiz'}</strong></div></div>
   {org&&<nav className="primary-nav" aria-label={simpleText.menu}>{primaryRoutes.map(item=><a key={item} href={'#'+item}
    aria-current={route===item||(item==='invoice-drafts'&&route==='booked-invoice')||(item==='tax-review'&&route==='reports')?'page':undefined}><Icon name={routeIcon[item]}/>{n[item]}</a>)}</nav>}
   <div className="sidebar-footer"><span className="environment-tag"><span/>{n.demo}</span><button className="logout" type="button" aria-label={t.logout} disabled={busy} onClick={signOut}><Icon name="exit" size={17}/><span>{t.logout}</span></button></div>
  </aside>}
  <main id="main-content" className={user?'main-shell':'auth-main'} tabIndex={-1}>
   {user?<header className="workspace-top"><div className="breadcrumbs"><span>{route==='quotes'||route==='invoice-drafts'||route==='booked-invoice'||route==='credits'||route==='contracts'?n.sales:n.directory}</span><span aria-hidden="true">/</span><strong>{n[route]}</strong></div><div className="workspace-tools">{themePicker}{language}<details className="workspace-settings" onClick={e=>{if((e.target as HTMLElement).closest('a'))e.currentTarget.open=false}}>
   <summary>{simpleText.settings}</summary>
   <div className="workspace-settings-links">
    {org&&(['company-profile','partners','document-branding'] as const).map(item=><a key={item} href={'#'+item}>{n[item]}</a>)}
    <a href="#account-security">{n['account-security']}</a>
    {org&&user.organizations.length>1&&<label>{t.organizations}<select value={org.id} onChange={e=>setSelectedOrg(e.target.value)}>{user.organizations.map(o=><option key={o.id} value={o.id}>{o.legal_name}</option>)}</select></label>}
    {org&&<details><summary>{simpleText.extras}</summary>{(['overview','quotes','credits','contracts','finance','expenses','assets','tax-calendar'] as const).map(item=><a key={item} href={'#'+item}>{n[item]}</a>)}</details>}
   </div>
   </details></div></header>:<header className="auth-top"><Brand/><div className="workspace-tools">{themePicker}{language}</div></header>}
   {error&&<p className="feedback error" role="alert">{t.authError}</p>}
   {limited&&!user&&<p className="feedback error" role="alert">{n.loginLimited}</p>}
   {loading?<p className="loading" role="status">{t.checking}</p>:user?<div className="workspace-body">
    <div hidden={route!=='overview'}>
     <div className="welcome-panel"><span className="eyebrow">{n.overview}</span><h1>{n.welcome}</h1><p>{n.intro}</p></div>
     {org?<>{route==='overview'&&<><BusinessSnapshot key={'business-'+org.id} org={org.id} locale={locale}/>
      <ReceivableSnapshot key={'receivables-'+org.id} org={org.id} locale={locale}/></>}
      <div className="start-grid">{(['quotes','invoice-drafts','credits','contracts','finance','expenses','assets','reports','tax-review','tax-calendar','partners','catalog'] as const).map(item=><a href={'#'+item} key={item}><span className="start-icon"><Icon name={routeIcon[item]} size={23}/></span><strong>{n[item]}</strong><Icon name="arrow"/></a>)}</div>
      {user.organizations.length>1&&<label className="org-switcher">{t.organizations}<select value={org.id} onChange={e=>setSelectedOrg(e.target.value)}>{user.organizations.map(o=><option key={o.id} value={o.id}>{o.legal_name}</option>)}</select></label>}</>:<p>{t.noOrganizations}</p>}
    </div>
    <div hidden={route!=='account-security'}><AccountSecurity key={user.username} locale={locale}
     active={route==='account-security'} onReauthenticate={reauthenticate}/></div>
    {org&&<div hidden={route!=='company-profile'}><CompanyProfile key={org.id} org={org.id} locale={locale} canWrite={org.role==='OWNER'}
      onSaved={legal_name=>{setUser(previous=>previous?{...previous,organizations:previous.organizations.map(o=>o.id===org.id?{...o,legal_name}:o)}:previous);notifyIssuerSaved(n=>n+1)}}/></div>}
    {org&&route==='document-branding'&&<DocumentBranding key={org.id} org={org.id} locale={locale} canWrite={org.role==='OWNER'}/>}
    {org&&route==='booked-invoice'&&<BookedInvoice key={org.id+'/'+bookedId} org={org.id} id={bookedId} locale={locale}/>}
    {user&&!org&&route==='invoice-drafts'&&<p>{t.noOrganizations}</p>}
    {org&&<>
     {(route==='tax-review'||route==='reports')&&<section className="simple-annual-path" aria-label={simpleText.annual}>
      <nav className="simple-return-tabs" aria-label={simpleText.annual}><a href="#tax-review" aria-current={route==='tax-review'?'page':undefined}>{simpleText.tax}</a><a href="#reports" aria-current={route==='reports'?'page':undefined}>{simpleText.report}</a></nav>
      {route==='tax-review'&&<p>{simpleText.annualHint}</p>}
     </section>}
     <div hidden={route!=='catalog'}><Catalog key={org.id} org={org.id} locale={locale} canWrite={org.role==='OWNER'}/></div>
     <div hidden={route!=='partners'}><Partners key={'partners-'+org.id} org={org.id} locale={locale} canWrite={org.role==='OWNER'}/></div>
     <div hidden={route!=='quotes'}><Invoices key={'quotes-'+org.id} active={route==='quotes'} org={org.id} locale={locale} canWrite={org.role==='OWNER'} quote/></div>
     <div hidden={route!=='finance'}><Finance key={'finance-'+org.id} active={route==='finance'} org={org.id} locale={locale} canWrite={org.role==='OWNER'}/></div>
     <div hidden={route!=='assets'}><Assets key={'assets-'+org.id} org={org.id} locale={locale} canWrite={org.role==='OWNER'} active={route==='assets'}/></div>
     <div hidden={route!=='tax-review'}><TaxReview navigation={taxReviewRef} key={'tax-'+org.id} org={org.id} locale={locale} canWrite={org.role==='OWNER'} active={route==='tax-review'}/></div>
     <div hidden={route!=='tax-calendar'}><TaxCalendar onOpenTaxReview={openTaxReviewYear} key={'calendar-'+org.id} org={org.id} locale={locale} canWrite={org.role==='OWNER'} active={route==='tax-calendar'}/></div>
     <div hidden={route!=='reports'}><Reports key={'reports-'+org.id} org={org.id} locale={locale} active={route==='reports'} canWrite={org.role==='OWNER'}/></div>
     <div hidden={route!=='expenses'}><Expenses key={'expenses-'+org.id} org={org.id} locale={locale} canWrite={org.role==='OWNER'} active={route==='expenses'}/></div>
     <div hidden={route!=='contracts'}><Invoices key={'contracts-'+org.id} active={route==='contracts'} org={org.id} locale={locale} canWrite={org.role==='OWNER'} recurring/></div>
     <div hidden={route!=='credits'}><Credits key={'credits-'+org.id} org={org.id} locale={locale} canWrite={org.role==='OWNER'}/></div>
     <div hidden={route!=='invoice-drafts'}><Invoices key={'invoices-'+org.id} active={route==='invoice-drafts'} issuerRevision={issuerRevision} org={org.id} locale={locale} canWrite={org.role==='OWNER'}/></div>
    </>}
   </div>:<section className="auth-card"><span className="eyebrow">MYBIZ</span><h1>{t.login}</h1><form onSubmit={signIn} className="login-form"><label htmlFor="username">{t.username}</label><input id="username" autoComplete="username" required value={username} onChange={e=>{setUsername(e.target.value);setSecondNeeded(false);setSecondFactor('')}}/><label htmlFor="password">{t.password}</label><input id="password" type="password" autoComplete="current-password" required value={password} onChange={e=>setPassword(e.target.value)}/>{secondNeeded&&<><label htmlFor="second-factor">{n.secondFactor}</label><input id="second-factor" ref={secondRef}
    autoComplete="one-time-code" autoCapitalize="none" spellCheck={false} maxLength={24} required value={secondFactor}
    onChange={e=>setSecondFactor(e.target.value)}/><small>{n.secondHelp}</small></>}
    <button disabled={busy}>{t.login}<Icon name="arrow" size={17}/></button></form></section>}
  </main>
 </div>;
}
createRoot(document.getElementById('root')!).render(<App/>);
