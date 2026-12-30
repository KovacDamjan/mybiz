import {useEffect,useRef,useState,type FormEvent} from 'react';
import {csrf} from './auth';
import {exactCatalogPrice} from './catalog-prices';
import type {Locale} from './i18n';

type Mode='OFFICIAL'|'TEST';
type Balance={partnerId:string;issuedOn:string;outstanding:string;paid:string;today:string;credited:string;overpayment:string};
type Receipt={id:string;voided_at:string|null};
const copy={
 sl:{title:'Plačilo',confirm:'Potrdi plačilo',edit:'Uredi plačilo',paid:'Plačano',partial:'Delno plačano',unpaid:'Neplačano',
  outstanding:'Še odprto',today:'Potrditev zabeleži preostanek z današnjim datumom. Nakazila ne izvede.',
  date:'Datum prejema',amount:'Prejeti znesek (EUR)',note:'Sklic ali opomba (neobvezno)',save:'Shrani plačilo',cancel:'Prekliči',
  saved:'Plačilo je evidentirano.',receipt:'Odpri vnos plačila',failed:'Evidentiranja ni bilo mogoče potrditi. Poskusi znova.',
  changed:'Stanje računa ali datum se je spremenil. Preveri osvežene podatke.',invalid:'Preveri datum in znesek. Znesek ne sme preseči odprtega stanja.',
  loadFailed:'Stanja plačila ni bilo mogoče naložiti.',retry:'Poskusi znova'},
 en:{title:'Payment',confirm:'Confirm payment',edit:'Edit payment',paid:'Paid',partial:'Partially paid',unpaid:'Unpaid',
  outstanding:'Outstanding',today:'Confirm records the remaining amount today. It does not transfer money.',
  date:'Date received',amount:'Amount received (EUR)',note:'Reference or note (optional)',save:'Save payment',cancel:'Cancel',
  saved:'Payment recorded.',receipt:'Open payment entry',failed:'Could not confirm the payment entry. Try again.',
  changed:'The balance or date changed. Check the refreshed details.',invalid:'Check the date and amount. The amount cannot exceed the balance.',
  loadFailed:'Could not load the payment status.',retry:'Retry'}
};
const positive=(v:string)=>/^[0-9]{1,22}(?:[.,][0-9]{1,2})?$/.test(v)&&/[1-9]/.test(v);
function minor(v:string){
 const [whole,fraction='']=v.replace(',','.').split('.');
 return BigInt(whole)*100n+BigInt(fraction.padEnd(2,'0'));
}
const financeRoot=(org:string)=>'/api/v1/organizations/'+encodeURIComponent(org)+'/finance';
export async function putPayment<T>(org:string,path:string,body:unknown):Promise<T>{
 const token=await csrf();
 const r=await fetch(financeRoot(org)+path,{cache:'no-store',method:'PUT',
  headers:{'Content-Type':'application/json',[token.headerName]:token.token},body:JSON.stringify(body)});
 if(!r.ok)throw Error(String(r.status));
 return r.json();
}
export function recordFullPayment<T>(org:string,invoiceId:string,id:string,mode:Mode,amount:string,paidOn:string){
 return putPayment<T>(org,'/receivables/'+encodeURIComponent(invoiceId)+'/full-receipts/'+id,{mode,amount,paidOn});
}

export function InvoicePayment({org,invoiceId,locale,canWrite}:{org:string;invoiceId:string;locale:Locale;canWrite:boolean}){
 const t=copy[locale];
 const [balance,setBalance]=useState<Balance|null>(null),[readFailed,setReadFailed]=useState(false),[reload,retry]=useState(0);
 const [editor,setEditor]=useState<{paidOn:string;amount:string;note:string}|null>(null);
 const [notice,setNotice]=useState<'saved'|'failed'|'changed'|'invalid'|null>(null);
 const [receipt,setReceipt]=useState<string|null>(null),[busy,setBusy]=useState(false);
 const locked=useRef(false),pending=useRef<{signature:string;id:string}|null>(null);
 const panel=useRef<HTMLElement>(null),editDate=useRef<HTMLInputElement>(null);
 async function load(signal?:AbortSignal){
  const r=await fetch(financeRoot(org)+'/receivables/'+encodeURIComponent(invoiceId),{cache:'no-store',signal});
  if(!r.ok)throw Error(String(r.status));
  return r.json() as Promise<Balance>;
 }
 useEffect(()=>{
  const controller=new AbortController();
  load(controller.signal).then(result=>{if(!controller.signal.aborted){setBalance(result);setReadFailed(false)}})
   .catch(()=>{if(!controller.signal.aborted)setReadFailed(true)});
  return()=>controller.abort();
 },[org,invoiceId,reload]);
 function openEditor(){
  if(!balance||locked.current)return;
  setEditor({paidOn:balance.today,amount:balance.outstanding,note:''});
  setNotice(null);requestAnimationFrame(()=>editDate.current?.focus());
 }
 async function save(e?:FormEvent){
  e?.preventDefault();
  if(!balance||!canWrite||locked.current||!positive(balance.outstanding))return;
  const draft=e?editor:{paidOn:balance.today,amount:balance.outstanding,note:''};
  if(!draft||!positive(draft.amount)||minor(draft.amount)>minor(balance.outstanding)||
      draft.paidOn<balance.issuedOn||draft.paidOn>balance.today){
   setNotice('invalid');return;
  }
  locked.current=true;setBusy(true);setNotice(null);setReceipt(null);
  const amount=draft.amount.replace(',','.');
  const signature=JSON.stringify({full:!e,...draft,amount});
  const id=pending.current?.signature===signature?pending.current.id:crypto.randomUUID();
  pending.current={signature,id};
  try{
   const result=e?await putPayment<Receipt>(org,'/receipts/'+id,{mode:'OFFICIAL',partnerId:balance.partnerId,paidOn:draft.paidOn,
    currency:'EUR',amount,note:draft.note,allocations:[{invoiceId,amount}]})
    :await recordFullPayment<Receipt>(org,invoiceId,id,'OFFICIAL',amount,draft.paidOn);
   pending.current=null;setEditor(null);
   if(!result.voided_at){setReceipt(result.id);setNotice('saved')}else setNotice('changed');
   try{setBalance(await load());setReadFailed(false)}
   catch{setBalance(null);setReadFailed(true)}
   panel.current?.focus();
  }catch(error){
   const code=(error as Error).message;
   if(code==='409'){
    pending.current=null;setNotice('changed');
    try{setBalance(await load());setReadFailed(false)}catch{setReadFailed(true)}
   }else if(code==='400'||code==='404'){pending.current=null;setNotice('invalid')}
   else setNotice('failed');
  }finally{locked.current=false;setBusy(false)}
 }
 return <section ref={panel} tabIndex={-1} className="booked-payment" aria-labelledby="booked-payment-title" aria-busy={busy}>
  <h2 id="booked-payment-title">{t.title}</h2>
  {balance&&!readFailed&&<p data-invoice-payment-status><strong>{!positive(balance.outstanding)?(positive(balance.credited)?(locale==='sl'?'Zaprto z dobropisom':'Closed with credit'):t.paid):positive(balance.paid)?t.partial:t.unpaid}</strong>
   {positive(balance.outstanding)&&<> · {t.outstanding}: {exactCatalogPrice(balance.outstanding,locale)}</>}</p>}
  {balance&&!readFailed&&positive(balance.credited)&&<p>{locale==='sl'?'Dobropisi':'Credits'}: {exactCatalogPrice(balance.credited,locale)}{positive(balance.overpayment)&&<> · {locale==='sl'?'Preplačilo':'Overpayment'}: {exactCatalogPrice(balance.overpayment,locale)}</>}</p>}
  {readFailed&&<p role="alert">{t.loadFailed} <button type="button" className="secondary-button" onClick={()=>retry(x=>x+1)}>{t.retry}</button></p>}
  {canWrite&&balance&&!readFailed&&positive(balance.outstanding)&&(!editor?<div className="booked-payment-actions">
   <button id="invoice-payment-confirm" type="button" className="primary-button" disabled={busy} onClick={()=>void save()} aria-describedby="invoice-payment-hint">{t.confirm}</button>
   <button id="invoice-payment-edit" type="button" className="secondary-button" disabled={busy} onClick={openEditor}>{t.edit}</button>
   <small id="invoice-payment-hint">{t.today}</small>
  </div>:<form className="booked-payment-form" onSubmit={save}>
   <fieldset disabled={busy}><div className="finance-fields">
    <label>{t.date}<input ref={editDate} type="date" required min={balance.issuedOn} max={balance.today} value={editor.paidOn}
     onChange={e=>setEditor({...editor,paidOn:e.target.value})}/></label>
    <label>{t.amount}<input id="invoice-payment-amount" inputMode="decimal" required maxLength={26} value={editor.amount}
     onChange={e=>setEditor({...editor,amount:e.target.value})}/></label>
    <label>{t.note}<input maxLength={500} value={editor.note} onChange={e=>setEditor({...editor,note:e.target.value})}/></label>
   </div><div className="asset-actions">
    <button className="primary-button" type="submit">{t.save}</button>
    <button className="secondary-button" type="button" onClick={()=>{setEditor(null);setNotice(null);requestAnimationFrame(()=>document.getElementById('invoice-payment-edit')?.focus())}}>{t.cancel}</button>
   </div></fieldset>
  </form>)}
  {notice&&<p className={'feedback '+(notice==='saved'?'success':'error')} role={notice==='saved'?'status':'alert'}>{t[notice]}
   {receipt&&<> <a href={'#finance/'+receipt}>{t.receipt}</a></>}</p>}
 </section>;
}
