import {useConfirm} from './confirmation-dialog';
import {useEffect,useRef,useState,type FormEvent} from 'react';
import {csrf} from './auth';
import {type Locale} from './i18n';

type Target={year:number;revision:number;amount:string|null};
export type TargetGuard={dirty:boolean;busy:boolean};
const copy={
 sl:{title:'Letni cilj izdanih računov',note:'Interni cilj za znesek izdanih računov. Ni napoved plačil ali davčni izračun.',
  amount:'Ciljni znesek (EUR)',none:'Cilj še ni nastavljen.',saved:'Shranjeni cilj',booked:'Izdano po letnem pregledu',
  balance:'Do cilja manjka',reached:'Cilj dosežen',exceeded:'Nad ciljem',save:'Shrani cilj',clear:'Odstrani cilj',
  discard:'Zavrzi spremembe cilja?',cancel:'Razveljavi vnos',loading:'Nalagam cilj …',reload:'Naloži shranjeni cilj',
  invalid:'Vnesi nenegativen znesek z največ dvema decimalkama.',error:'Cilja ni bilo mogoče naložiti ali shraniti.',
  conflict:'Cilj je bil medtem spremenjen. Naloži shranjeni cilj, preden spremeniš znesek.',done:'Cilj shranjen.',removed:'Cilj odstranjen.',
  confirmClear:'Odstranim shranjeni cilj za to leto?'},
 en:{title:'Annual invoicing target',note:'An internal target for booked invoices. It does not forecast payments or calculate tax.',
  amount:'Target amount (EUR)',none:'No target set.',saved:'Saved target',booked:'Booked in the annual overview',
  balance:'Remaining to target',reached:'Target reached',exceeded:'Above target',save:'Save target',clear:'Remove target',
  discard:'Discard target changes?',cancel:'Reset input',loading:'Loading target…',reload:'Load saved target',
  invalid:'Enter a non-negative amount with up to two decimals.',error:'Could not load or save the target.',
  conflict:'The target changed elsewhere. Load the saved target before changing the amount.',done:'Target saved.',removed:'Target removed.',
  confirmClear:'Remove the saved target for this year?'}
};
export function targetDiscardMessage(locale:Locale){return copy[locale].discard}

function asCents(amount:string){
 const negative=amount.startsWith('-');
 const [whole,fraction='00']=(negative?amount.slice(1):amount).split('.');
 return (negative?-1n:1n)*(BigInt(whole)*100n+BigInt(fraction));
}
function formatCents(amount:bigint){
 return (amount/100n).toString()+'.'+(amount%100n).toString().padStart(2,'0');
}

export function AnnualInvoiceTarget({endpoint,year,active,canWrite,locale,invoiced,formatMoney,onGuard}:{
 endpoint:string;year:number;active:boolean;canWrite:boolean;locale:Locale;invoiced:string|null;
 formatMoney:(value:string)=>string;onGuard:(state:TargetGuard)=>void
}){
 const ask=useConfirm();
 const t=copy[locale];
 const [loaded,setLoaded]=useState<Target|null>(null),[draft,setDraft]=useState('');
 const [loading,setLoading]=useState(false),[reload,retry]=useState(0),[busy,setBusy]=useState(false);
 const [message,setMessage]=useState<'invalid'|'error'|'conflict'|'done'|'removed'|null>(null);
 const field=useRef<HTMLInputElement>(null);
 const dirty=draft!==(loaded?.amount??'');
 useEffect(()=>{
  if(!active||dirty||busy)return;
  const abort=new AbortController();
  setLoading(true);
  fetch(endpoint,{cache:'no-store',signal:abort.signal})
   .then(r=>{if(!r.ok)throw Error();return r.json() as Promise<Target>})
   .then(value=>{if(!abort.signal.aborted){
    if(value.year!==year)throw Error();
    setLoaded(value);setDraft(value.amount??'');setMessage(null);
   }})
   .catch(()=>{if(!abort.signal.aborted){setLoaded(null);setMessage('error')}})
   .finally(()=>{if(!abort.signal.aborted)setLoading(false)});
  return()=>abort.abort();
 },[endpoint,active,reload,year]);
 useEffect(()=>onGuard({dirty,busy}),[onGuard,dirty,busy]);
 function reset(){
  setDraft(loaded?.amount??'');setMessage(null);
 }
 async function refresh(){
  if(dirty&&!await ask(targetDiscardMessage(locale),'discard'))return;
  reset();retry(x=>x+1);
 }
 async function save(value:string|null){
  if(!canWrite||!loaded||loading||busy||message==='conflict')return;
  setBusy(true);setMessage(null);
  try{
   const token=await csrf();
   const r=await fetch(endpoint,{method:'PUT',cache:'no-store',headers:{
    [token.headerName]:token.token,'Content-Type':'application/json'},
    body:JSON.stringify({expectedRevision:loaded.revision,amount:value})});
   if(!r.ok)throw Error(String(r.status));
   const written:Target=await r.json();
   if(written.year!==year)throw Error();
   setLoaded(written);setDraft(written.amount??'');setMessage(value===null?'removed':'done');
  }catch(e){setMessage((e as Error).message==='409'?'conflict':'error')}
  finally{setBusy(false)}
 }
 function submit(e:FormEvent){
  e.preventDefault();
  const amount=draft.trim().replace(',','.');
  if(!/^[0-9]{1,12}(\.[0-9]{1,2})?$/.test(amount)){
   setMessage('invalid');field.current?.focus();return;
  }
  void save(amount);
 }
 const goal=loaded?.amount??null;
 const diff=goal!==null&&invoiced!==null?asCents(goal)-asCents(invoiced):null;
 return <section id="annual-invoice-target" className="paper-card" aria-labelledby="annual-target-heading">
  <header className="paper-heading"><div><p>{year}</p><h2 id="annual-target-heading">{t.title}</h2></div></header>
  <p>{t.note}</p>
  {loading?<p role="status">{t.loading}</p>:loaded&&<>
   {goal===null?<p>{t.none}</p>:<dl className="annual-target-summary">
    <div><dt>{t.saved}</dt><dd data-plan-target>{formatMoney(goal)}</dd></div>
    {invoiced!==null&&<div><dt>{t.booked}</dt><dd data-plan-booked>{formatMoney(invoiced)}</dd></div>}
    {diff!==null&&(diff===0n?<div><dt>{t.reached}</dt><dd data-plan-remainder>{formatMoney('0.00')}</dd></div>:
     <div><dt>{diff>0n?t.balance:t.exceeded}</dt><dd data-plan-remainder>{formatMoney(formatCents(diff>0n?diff:-diff))}</dd></div>)}
   </dl>}
   {canWrite&&<form onSubmit={submit} className="document-fields">
    <div className="finance-fields"><label>{t.amount}<input id="annual-target-amount" ref={field}
     value={draft} inputMode="decimal" maxLength={16} disabled={busy}
     aria-invalid={message==='invalid'} aria-describedby={message==='invalid'?'annual-target-message':undefined}
     onChange={e=>{setDraft(e.target.value);if(message!=='conflict')setMessage(null)}}/></label></div>
    <div className="finance-form-footer">
     <button className="primary-button" type="submit" disabled={!dirty||busy||message==='conflict'}>{t.save}</button>
     {dirty&&message!=='conflict'&&<button className="secondary-button" type="button" disabled={busy} onClick={reset}>{t.cancel}</button>}
     {goal!==null&&!dirty&&<button className="secondary-button" type="button" disabled={busy||message==='conflict'}
      onClick={async()=>{if(await ask(t.confirmClear,'clear'))void save(null)}}>{t.clear}</button>}
    </div>
   </form>}
  </>}
  {message&&<p id="annual-target-message" className={'feedback '+(['done','removed'].includes(message)?'success':'error')}
   role={['done','removed'].includes(message)?'status':'alert'}>{t[message]}</p>}
  {(!loaded&&message==='error'||message==='conflict')&&<button className="secondary-button" type="button" onClick={refresh}>{t.reload}</button>}
 </section>;
}
