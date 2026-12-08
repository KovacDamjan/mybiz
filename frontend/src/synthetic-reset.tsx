import {useEffect,useState} from 'react';
import {csrf} from './auth';
import type {Locale} from './i18n';

const phrase='IZBRIŠI VSE FIKTIVNE PODATKE';
type Status={armed:boolean;used:boolean;supported:boolean;counts:{issued:number;test:number;drafts:number;partners:number;services:number}};
const text={
 sl:{title:'Izbriši vse fiktivne podatke',scope:'Samo za prvo nastavitev, preden začneš pravo poslovanje. Izbriše vse podatke podjetja, tudi že oštevilčene fiktivne račune, plačila, storitve, stranke in kopije v MyBiz. Številčenje se začne od začetka.',
 keep:'Prijava in dvostopenjska zaščita ostaneta. Ni novega arhiva in izbrisa ni mogoče razveljaviti.',
 closed:'Enkratni izbris ni omogočen. Omogoči ga le začasno s parametrom MYBIZ_SYNTHETIC_RESET_TOKEN v Portainerju.',
 used:'Enkratni izbris je že bil opravljen. Odstrani začasni parameter v Portainerju.',
 unsupported:'Ta možnost je na voljo samo, če je nameščeno eno podjetje z enim lastnikom.',
 current:'V trenutnih podatkih',issued:'Oštevilčeni računi',test:'Testni računi',drafts:'Osnutki',partners:'Stranke',services:'Storitve',
 token:'Začasna koda iz Portainerja',type:'Če so vsi zapisi fiktivni, vpiši',submit:'Trajno izbriši fiktivne podatke',working:'Brišem …',loading:'Preverjam možnost izbrisa …',error:'Izbris ni bil potrjen. Osveži stran in preveri začasno kodo; ne ponavljaj, dokler ne vidiš stanja.'},
 en:{title:'Delete all fictional data',scope:'For initial setup only, before real business use. This removes all business data, including numbered fictional invoices, payments, services, customers and MyBiz backups. Numbering starts again.',
 keep:'Your sign-in and two-step verification stay. No new archive is created. This cannot be undone.',
 closed:'One-time deletion is not enabled. Enable it temporarily with MYBIZ_SYNTHETIC_RESET_TOKEN in Portainer.',
 used:'The one-time reset has already run. Remove the temporary setting from Portainer.',
 unsupported:'This option requires an installation with one business and one owner.',
 current:'Current records',issued:'Numbered invoices',test:'Test invoices',drafts:'Drafts',partners:'Customers',services:'Services',
 token:'Temporary code from Portainer',type:'If all records are fictional, type',submit:'Permanently delete fictional data',working:'Deleting…',loading:'Checking reset availability…',error:'Deletion was not confirmed. Refresh and check the temporary code. Do not retry until you see the current state.'}
};
const keys=['issued','test','drafts','partners','services'] as const;
export function SyntheticReset({org,locale}:{org:string;locale:Locale}) {
 const t=text[locale],url='/api/v1/organizations/'+encodeURIComponent(org)+'/administration/synthetic-reset';
 const [status,setStatus]=useState<Status|null>(null),[busy,setBusy]=useState(false),[error,setError]=useState(false);
 const [token,setToken]=useState(''),[confirmation,setConfirmation]=useState('');
 useEffect(()=>{const abort=new AbortController();
  fetch(url,{cache:'no-store',signal:abort.signal}).then(async res=>{if(!res.ok)throw Error();const v=await res.json();if(!abort.signal.aborted)setStatus(v)})
   .catch(()=>{if(!abort.signal.aborted)setError(true)});
  return()=>abort.abort();
 },[url]);
 async function perform(){
  if(!status?.armed||status.used||!status.supported||busy||confirmation!==phrase||!(/^[a-f0-9]{48,128}$/i.test(token)))return;
  setBusy(true);setError(false);
  try{
   const proof=await csrf();
   const r=await fetch(url,{method:'POST',cache:'no-store',headers:{'Content-Type':'application/json',[proof.headerName]:proof.token},body:JSON.stringify({token,confirmation})});
   if(!r.ok)throw Error();
   setToken('');setConfirmation('');
   // Reload user and organization data so no cached values from the wiped workspace remain.
   location.reload();
  }catch{setToken('');setConfirmation('');setError(true);setBusy(false)}
 }
 return <details className="admin-block" id="synthetic-reset"><summary><strong>{t.title}</strong></summary>
  <p>{t.scope}</p><p><strong>{t.keep}</strong></p>
  {error&&<p role="alert" className="feedback error">{t.error}</p>}
  {!status&&!error&&<p role="status">{t.loading}</p>}
  {status&&(status.used?<p role="status">{t.used}</p>:!status.supported?<p>{t.unsupported}</p>:!status.armed?<p>{t.closed}</p>:<>
   <h3>{t.current}</h3>
   <dl className="admin-counts">{keys.map(k=><div key={k}><dt>{t[k]}</dt><dd>{status.counts[k]}</dd></div>)}</dl>
   <form className="admin-confirm" autoComplete="off" onSubmit={e=>{e.preventDefault();void perform()}}>
    <label>{t.token}<input type="password" autoComplete="new-password" value={token} maxLength={128} onChange={e=>setToken(e.target.value)}/></label>
    <label>{t.type}: <strong>{phrase}</strong><input autoComplete="off" value={confirmation} maxLength={64} onChange={e=>setConfirmation(e.target.value)}/></label>
    <button className="admin-danger" type="submit" disabled={busy||confirmation!==phrase||!(/^[a-f0-9]{48,128}$/i.test(token))}>{busy?t.working:t.submit}</button>
   </form>
  </>)}
 </details>;
}
