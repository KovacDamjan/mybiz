import {useEffect,useRef,useState,type FormEvent} from 'react';
import {csrf} from './auth';
import type {Locale} from './i18n';

type Kind='SENT'|'ACKNOWLEDGED'|'FAILED'|'CORRECTION';
type Channel='EMAIL'|'HAND'|'POST'|'OTHER';
type Event={revision:number;requestId:string;kind:Kind;channel:Channel|null;happenedOn:string|null;
 evidence:string;correctedRequestId:string|null;recordedAt:string;corrected:boolean};
type Review={revision:number;issuedOn:string;current:Event|null;history:Event[];nextBefore:number|null};
const labels={
 sl:{title:'Evidenca dostave',scope:'Testni zapis. MyBiz ničesar ne pošlje in ne preverja, ali je prejemnik dokument prejel.',
  status:'Zadnji veljavni zaznamek',none:'Ni zaznamka',type:'Dogodek',channel:'Način',day:'Datum dogodka',proof:'Kratek opis podlage',
  reason:'Razlog popravka',confirm:'Potrjujem, da je to ročni zapis dogodka ali popravek.',save:'Shrani zaznamek',correct:'Popravi zadnji zaznamek',
  undo:'Prekliči popravek',corrected:'Popravljeno',history:'Zgodovina',older:'Starejši zapisi',newer:'Novejši zapisi',
  loading:'Nalagam evidenco …',retry:'Poskusi znova',error:'Evidence ni bilo mogoče naložiti ali shraniti.',
  conflict:'Zaznamek ni bil shranjen. Osveži evidenco in preveri vrstni red dogodkov.',invalid:'Preveri datum in opis podlage.',
  saved:'Zaznamek je shranjen.',entry:'Zaznamek',SENT:'Pošiljanje evidentirano',ACKNOWLEDGED:'Prejem evidentiran',FAILED:'Neuspel poskus evidentiran',
  CORRECTION:'Popravek zaznamka',EMAIL:'E-pošta',HAND:'Osebno',POST:'Pošta',OTHER:'Drugo'},
 en:{title:'Delivery record',scope:'Test record. MyBiz neither sends anything nor verifies receipt.',
  status:'Latest active entry',none:'No entry recorded',type:'Event',channel:'Channel',day:'Event date',proof:'Short description of evidence',
  reason:'Reason for correction',confirm:'I confirm this is a manual entry or correction.',save:'Save entry',correct:'Correct latest entry',
  undo:'Cancel correction',corrected:'Corrected',history:'History',older:'Older entries',newer:'Newer entries',
  loading:'Loading delivery record…',retry:'Retry',error:'Could not load or save the delivery record.',
  conflict:'Nothing was saved. Refresh the record and check the order of events.',invalid:'Check the date and evidence.',
  saved:'Entry saved.',entry:'Entry',SENT:'Sending recorded',ACKNOWLEDGED:'Receipt acknowledged in record',FAILED:'Failed attempt recorded',
  CORRECTION:'Entry corrected',EMAIL:'Email',HAND:'In person',POST:'Mail',OTHER:'Other'}
};
const today=()=>new Intl.DateTimeFormat('sv-SE',{timeZone:'Europe/Ljubljana'}).format(new Date());

export function InvoiceDelivery({base,id,locale,canWrite}:{base:string;id:string;locale:Locale;canWrite:boolean}){
 const t=labels[locale],url=base+'/invoice-delivery/TEST/'+encodeURIComponent(id);
 const [loaded,setLoaded]=useState<Review|null>(null),[busy,setBusy]=useState(false),[loading,setLoading]=useState(true);
 const [pages,setPages]=useState<number[]>([]),[refresh,reload]=useState(0),[error,setError]=useState<'conflict'|'invalid'|'error'|null>(null);
 const [saved,setSaved]=useState(false),[kind,setKind]=useState<Kind>('SENT'),[channel,setChannel]=useState<Channel>('EMAIL');
 const [day,setDay]=useState(today),[evidence,setEvidence]=useState(''),[confirmed,setConfirmed]=useState(false);
 const [correctionId,setCorrectionId]=useState<string|null>(null);
 const pending=useRef<{body:string;id:string}|null>(null);
 const before=pages.at(-1);
 useEffect(()=>{
  const controller=new AbortController();setLoading(true);
  fetch(url+(before?'?before='+before:''),{cache:'no-store',signal:controller.signal})
   .then(async r=>{if(!r.ok)throw Error('load');const result:Review=await r.json();if(!controller.signal.aborted){
    setLoaded(result);setError(null);
    if(correctionId&&correctionId!==result.current?.requestId){
     setCorrectionId(null);setKind('SENT');setEvidence('');setConfirmed(false);
    }
   }})
   .catch(()=>{if(!controller.signal.aborted)setError('error')})
   .finally(()=>{if(!controller.signal.aborted)setLoading(false)});
  return()=>controller.abort();
 },[url,before,refresh]);
 const current=loaded?.current??null;
 const options:Kind[]=current?.kind==='ACKNOWLEDGED'?[]:current?.kind==='SENT'?['SENT','ACKNOWLEDGED','FAILED']:['SENT','FAILED'];
 const actual=kind==='CORRECTION'&&current&&correctionId===current.requestId?'CORRECTION':options.includes(kind)?kind:options[0];
 const correction=actual==='CORRECTION';
 const since=current?.happenedOn??loaded?.issuedOn;
 const dateOnly=new Intl.DateTimeFormat(locale==='sl'?'sl-SI':'en-GB',{timeZone:'UTC',dateStyle:'medium'});
 const stamp=new Intl.DateTimeFormat(locale==='sl'?'sl-SI':'en-GB',{timeZone:'Europe/Ljubljana',dateStyle:'short',timeStyle:'short'});
 async function save(e:FormEvent){
  e.preventDefault();if(!loaded||!confirmed||busy||loading||!evidence.trim()||!canWrite||!actual||before)return;
  const body=JSON.stringify({expectedRevision:loaded.revision,attested:confirmed,kind:actual,channel:correction?null:channel,
   happenedOn:correction?null:day,evidence,correctedRequestId:correction?correctionId:null});
  const requestId=pending.current?.body===body?pending.current.id:crypto.randomUUID();
  pending.current={body,id:requestId};setBusy(true);setError(null);setSaved(false);
  try{
   const token=await csrf(),r=await fetch(url+'/events/'+requestId,{method:'PUT',cache:'no-store',
    headers:{[token.headerName]:token.token,'Content-Type':'application/json'},body});
   if(!r.ok)throw Error(String(r.status));
   pending.current=null;setConfirmed(false);setEvidence('');setKind('SENT');setCorrectionId(null);setSaved(true);reload(x=>x+1);
  }catch(e){const status=(e as Error).message;setError(status==='409'?'conflict':status==='400'?'invalid':'error')}
  finally{setBusy(false)}
 }
 return <section id="invoice-delivery" className="paper-card" aria-labelledby="invoice-delivery-title">
  <header className="paper-heading"><div><h2 id="invoice-delivery-title">{t.title}</h2><p>{t.scope}</p></div></header>
  {loading&&<p role="status">{t.loading}</p>}
  {loaded&&!loading&&<p id="invoice-delivery-current">{t.status}: <strong>{current?t[current.kind]:t.none}</strong></p>}
  {error&&<div className="feedback error"><p role="alert">{t[error]}</p><button type="button" className="secondary-button"
   disabled={busy||loading} onClick={()=>{setConfirmed(false);reload(x=>x+1)}}>{t.retry}</button></div>}
  {saved&&<p className="feedback success" role="status">{t.saved}</p>}
  {loaded&&canWrite&&!before&&!loading&&<div className="catalog-tabs">
   {current&&<button type="button" className="secondary-button" id="delivery-correct" disabled={busy}
    onClick={()=>{setKind(correction?'SENT':'CORRECTION');setCorrectionId(correction?null:current.requestId);setEvidence('');setConfirmed(false);setSaved(false)}}>{correction?t.undo:t.correct}</button>}
  </div>}
  {loaded&&canWrite&&!before&&!loading&&actual&&<form id="invoice-delivery-form" onSubmit={save} className="catalog-form">
   <fieldset disabled={busy} className="document-fields">
    {!correction&&<div className="finance-fields">
     <label className="expense-wide">{t.type}<select id="delivery-kind" value={actual}
      onChange={e=>{setKind(e.target.value as Kind);setConfirmed(false)}}>{options.map(x=><option key={x} value={x}>{t[x]}</option>)}</select></label>
     <label>{t.channel}<select id="delivery-channel" value={channel}
      onChange={e=>{setChannel(e.target.value as Channel);setConfirmed(false)}}>{(['EMAIL','HAND','POST','OTHER'] as const).map(x=><option key={x} value={x}>{t[x]}</option>)}</select></label>
     <label>{t.day}<input id="delivery-day" type="date" required min={since} max={today()} value={day}
      onChange={e=>{setDay(e.target.value);setConfirmed(false)}}/></label>
    </div>}
    <label>{correction?t.reason:t.proof}<input id="delivery-evidence" value={evidence} required maxLength={400}
     onChange={e=>{setEvidence(e.target.value);setConfirmed(false)}}/></label>
    <label className="tax-confirm"><input id="delivery-confirm" type="checkbox" checked={confirmed}
     onChange={e=>setConfirmed(e.target.checked)}/>{t.confirm}</label>
    <button className="primary-button" type="submit" disabled={!confirmed||busy||!evidence.trim()}>{t.save}</button>
   </fieldset>
  </form>}
  {loaded&&!loading&&loaded.history.length>0&&<div><h3>{t.history}</h3>
   <ul className="catalog-list catalog-service-list">{loaded.history.map(ev=><li key={ev.requestId} data-delivery-kind={ev.kind}>
    <div className="catalog-entry"><strong>{t[ev.kind]} {ev.corrected?'· '+t.corrected:''}</strong><span>{ev.evidence}</span>
     {ev.correctedRequestId&&<small>{t.entry} {ev.correctedRequestId.slice(0,8)}</small>}</div>
    <span>{ev.channel&&t[ev.channel]+' · '}{ev.happenedOn?dateOnly.format(new Date(ev.happenedOn+'T00:00:00Z')):stamp.format(new Date(ev.recordedAt))}</span>
   </li>)}</ul></div>}
  <div className="catalog-tabs">
   {pages.length>0&&<button type="button" disabled={busy||loading} onClick={()=>setPages(old=>old.slice(0,-1))}>{t.newer}</button>}
   {loaded?.nextBefore&&<button type="button" disabled={busy||loading} onClick={()=>setPages(old=>[...old,loaded.nextBefore!])}>{t.older}</button>}
  </div>
 </section>;
}
