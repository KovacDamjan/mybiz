import {useEffect,useState} from 'react';
import {csrf} from './auth';
import type {Locale} from './i18n';
import './administration.css';
import {SyntheticReset} from './synthetic-reset';

type Counts={invoices:number;creditDrafts:number;payments:number;allocations:number;delivery:number;protectedInvoices:number};
type Preview=Counts&{fingerprint:string};
type Backup=Counts&{id:string;createdAt:string;cleanedAt:string|null;restoredAt:string|null};
const cleanupPhrase='POČISTI TESTNE RAČUNE',restorePhrase='OBNOVI TESTNE RAČUNE';
const keys=['invoices','creditDrafts','payments','allocations','delivery'] as const;
const copy={
 sl:{title:'Administracija',intro:'Uredi MyBiz in pospravi testne zapise na enem mestu.',links:'Urejanje',
  company:'Podatki podjetja',partners:'Stranke',catalog:'Šifrant storitev',branding:'Videz dokumentov',security:'Prijava in varnost',invoicesLink:'Računi',
  cleanup:'Čiščenje testnih računov',scope:'Čiščenje odstrani samo testne račune in izključno povezane zapise. Pravi računi, nepovezani osnutki, stranke, storitve in nastavitve ostanejo.',
  invoices:'Testni računi',creditDrafts:'Osnutki dobropisov',payments:'Testna plačila',allocations:'Razporeditve plačil',delivery:'Zapisi o vročitvi',
  protected:'Preskočeni testni računi s povezavami ali nejasnim statusom:',empty:'Ni testnih računov, primernih za čiščenje.',loading:'Nalagam podatke …',
  create:'1. Ustvari varnostno kopijo',download:'2. Prenesi kopijo',confirm:'3. Vpiši potrditveno besedilo',clean:'Počisti testne račune',
  kept:'Kopija ostane tudi v MyBiz za obnovitev. Hraní preneseno datoteko na varnem, saj vsebuje podatke računov.',
  backups:'Varnostne kopije',noBackups:'Še ni ustvarjenih kopij.',choose:'Uporabi kopijo',restore:'Obnovi',downloadFile:'Prenesi',restoreConfirm:'Za obnovitev vpiši',
  prepared:'Pripravljena kopija',used:'Očiščeno',restored:'Obnovljeno',refresh:'Osveži pregled',cancel:'Prekliči',
  cleanDone:'Očiščenih testnih računov:',restoreDone:'Obnovljenih testnih računov:',
  conflict:'Zapisov ni bilo mogoče spremeniti. Podatki so se lahko spremenili po izdelavi kopije. Osveži pregled; za čiščenje po potrebi ustvari novo kopijo.',
  error:'Administracije ni bilo mogoče naložiti ali shraniti. Poskusi znova.'},
 en:{title:'Administration',intro:'Manage MyBiz settings and clean up test records in one place.',links:'Manage',
  company:'Company details',partners:'Customers',catalog:'Service catalogue',branding:'Document appearance',security:'Sign-in and security',invoicesLink:'Invoices',
  cleanup:'Test invoice cleanup',scope:'Cleanup removes only test invoices and records linked exclusively to them. Live invoices, unrelated drafts, customers, services and settings stay.',
  invoices:'Test invoices',creditDrafts:'Credit drafts',payments:'Test payments',allocations:'Payment allocations',delivery:'Delivery records',
  protected:'Test invoices skipped because of links or unclear status:',empty:'No test invoices are eligible for cleanup.',loading:'Loading…',
  create:'1. Create backup',download:'2. Download backup',confirm:'3. Type the confirmation phrase',clean:'Clean up test invoices',
  kept:'MyBiz also keeps this backup for recovery. Store the downloaded file securely; it contains invoice data.',
  backups:'Backups',noBackups:'No backups yet.',choose:'Use backup',restore:'Restore',downloadFile:'Download',restoreConfirm:'To restore, type',
  prepared:'Prepared backup',used:'Cleaned',restored:'Restored',refresh:'Refresh',cancel:'Cancel',
  cleanDone:'Test invoices cleaned:',restoreDone:'Test invoices restored:',
  conflict:'No changes were made. Records may have changed since the backup. Refresh the list and create a fresh backup before cleaning if needed.',
  error:'Administration could not load or save. Try again.'}
};

export function Administration({org,locale}:{org:string;locale:Locale}) {
 const t=copy[locale],base='/api/v1/organizations/'+org+'/administration/test-invoices';
 const [preview,setPreview]=useState<Preview|null>(null),[backups,setBackups]=useState<Backup[]>([]);
 const [selected,setSelected]=useState<Backup|null>(null),[restore,setRestore]=useState<Backup|null>(null);
 const [downloaded,setDownloaded]=useState(false),[phrase,setPhrase]=useState(''),[busy,setBusy]=useState(true);
 const [notice,setNotice]=useState<{error:boolean;text:string}|null>(null);
 const [revision,setRevision]=useState(0);
 async function api<T>(url:string,body?:object):Promise<T>{
  const token=body?await csrf():null;
  const r=await fetch(base+url,{cache:'no-store',...(token?{method:'POST',
   headers:{'Content-Type':'application/json',[token.headerName]:token.token},body:JSON.stringify(body)}:{})});
  if(!r.ok)throw Error(String(r.status));
  return r.json();
 }
 function handle(e:unknown){setNotice({error:true,text:e instanceof Error&&e.message==='409'?t.conflict:t.error});}
 async function refresh(){
  const [p,b]=await Promise.all([api<Preview>('/preview'),api<Backup[]>('/backups')]);
  setPreview(p);setBackups(b);return b;
 }
 useEffect(()=>{
  let active=true;setBusy(true);
  Promise.all([api<Preview>('/preview'),api<Backup[]>('/backups')])
   .then(([p,b])=>{if(active){setPreview(p);setBackups(b);}}).catch(e=>{if(active)handle(e)})
   .finally(()=>{if(active)setBusy(false)});
  return()=>{active=false};
 },[org,revision]);
 function choose(item:Backup){setSelected(item);setRestore(null);setDownloaded(false);setPhrase('');setNotice(null);}
 async function backup(){
  if(!preview?.invoices||busy)return;
  setBusy(true);setNotice(null);
  try{
   const created=await api<{id:string}>('/backups',{fingerprint:preview.fingerprint});
   const list=await refresh();const item=list.find(b=>b.id===created.id);
   if(!item)throw Error('backup');
   choose(item);
  }catch(e){handle(e)}finally{setBusy(false)}
 }
 async function operate(item:Backup,recover:boolean){
  if(busy||phrase!==(recover?restorePhrase:cleanupPhrase)||(!recover&&!downloaded))return;
  setBusy(true);setNotice(null);
  try{
   const r=await api<{invoices:number}>('/backups/'+item.id+(recover?'/restore':'/clean'),{confirmation:phrase});
   setSelected(null);setRestore(null);setDownloaded(false);setPhrase('');
   await refresh();
   setNotice({error:false,text:(recover?t.restoreDone:t.cleanDone)+' '+r.invoices});
  }catch(e){handle(e)}finally{setBusy(false)}
 }
 const countList=(c:Counts)=><dl className="admin-counts">{keys.map(k=><div key={k}><dt>{t[k]}</dt><dd>{c[k]}</dd></div>)}</dl>;
 const file=(id:string)=>base+'/backups/'+id+'/file';
 const stamp=(v:string)=>new Date(v.replace(' ','T')).toLocaleString(locale==='sl'?'sl-SI':'en-GB');
 return <section id="administration" aria-labelledby="admin-title" className="admin-workspace">
  <header><h1 id="admin-title">{t.title}</h1><p>{t.intro}</p></header>
  <div className="admin-block"><h2>{t.links}</h2><nav className="admin-shortcuts" aria-label={t.links}>
   <a href="#company-profile">{t.company}</a><a href="#partners">{t.partners}</a><a href="#catalog">{t.catalog}</a>
   <a href="#invoice-drafts">{t.invoicesLink}</a><a href="#document-branding">{t.branding}</a><a href="#account-security">{t.security}</a>
  </nav></div>
  <div className="admin-block" aria-labelledby="admin-clean">
   <h2 id="admin-clean">{t.cleanup}</h2><p>{t.scope}</p>
   {notice&&<p className={'feedback '+(notice.error?'error':'success')} role={notice.error?'alert':'status'}>{notice.text}</p>}
   {busy&&!preview&&<p role="status">{t.loading}</p>}
   {preview&&<>
    {countList(preview)}
    {!!preview.protectedInvoices&&<p>{t.protected} <strong>{preview.protectedInvoices}</strong></p>}
    {!preview.invoices&&<p>{t.empty}</p>}
    <div className="admin-actions">
     <button type="button" className="secondary-button" disabled={busy} onClick={()=>{setNotice(null);setRevision(n=>n+1)}}>{t.refresh}</button>
     <button type="button" className="primary-button" disabled={busy||!preview.invoices} onClick={()=>void backup()}>{t.create}</button>
    </div>
   </>}
   {selected&&<div className="admin-confirm"><h3>{t.prepared}</h3>{countList(selected)}<p>{t.kept}</p>
    <a className="secondary-button" href={file(selected.id)} download onClick={()=>setDownloaded(true)}>{t.download}</a>
    {downloaded&&<form onSubmit={e=>{e.preventDefault();void operate(selected,false)}}>
     <label>{t.confirm}: <strong>{cleanupPhrase}</strong><input autoComplete="off" value={phrase} onChange={e=>setPhrase(e.target.value)}/></label>
     <button type="submit" className="admin-danger" disabled={busy||phrase!==cleanupPhrase}>{t.clean}</button>
    </form>}
   </div>}
  </div>
  <div className="admin-block" aria-labelledby="admin-backups"><h2 id="admin-backups">{t.backups}</h2>
   {!backups.length&&!busy&&<p>{t.noBackups}</p>}
   {!!backups.length&&<ul className="admin-backups">{backups.map(b=><li key={b.id}>
    <span><strong>{stamp(b.createdAt)}</strong><small>{b.invoices} · {b.restoredAt?t.restored:b.cleanedAt?t.used:t.prepared}</small></span>
    <div className="admin-actions"><a className="secondary-button" href={file(b.id)} download>{t.downloadFile}</a>
    {!b.cleanedAt&&<button type="button" className="secondary-button" disabled={busy} onClick={()=>choose(b)}>{t.choose}</button>}
    {b.cleanedAt&&!b.restoredAt&&<button type="button" className="secondary-button" disabled={busy}
     onClick={()=>{setSelected(null);setDownloaded(false);setRestore(b);setPhrase('');setNotice(null)}}>{t.restore}</button>}</div>
   </li>)}</ul>}
   {restore&&<form className="admin-confirm" onSubmit={e=>{e.preventDefault();void operate(restore,true)}}>
    <label>{t.restoreConfirm}: <strong>{restorePhrase}</strong><input autoComplete="off" value={phrase} onChange={e=>setPhrase(e.target.value)}/></label>
    <div className="admin-actions"><button type="button" className="secondary-button" onClick={()=>{setRestore(null);setPhrase('')}}>{t.cancel}</button>
    <button type="submit" className="primary-button" disabled={busy||phrase!==restorePhrase}>{t.restore}</button></div>
   </form>}
  </div>
  <SyntheticReset org={org} locale={locale}/>
 </section>;
}
