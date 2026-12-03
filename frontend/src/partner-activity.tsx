import {useEffect,useRef,useState} from 'react';
import {exactCatalogPrice} from './catalog-prices';
import type {Locale} from './i18n';

const kinds=['INVOICE','QUOTE','CONTRACT','RECEIPT','EXPENSE'] as const;
type Kind=typeof kinds[number];
type Row={id:string;day:string;label:string;amount:string|null;status:string};
type Page={rows:Row[];hasNext:boolean};
const labels={
 sl:{title:'Povezani zapisi',choose:'Vrsta zapisa',close:'Zapri',open:'Odpri zapis',loading:'Nalagam zapise …',empty:'Za to vrsto še ni povezanih zapisov.',
  error:'Zapisov ni bilo mogoče naložiti.',retry:'Poskusi znova',next:'Naslednja stran',prev:'Prejšnja stran',page:'Stran',summary:'Prikaz iz evidence',
  INVOICE:'Računi',QUOTE:'Ponudbe',CONTRACT:'Ponavljajoče pogodbe',RECEIPT:'Prejeta plačila',EXPENSE:'Prejeti računi',
  states:{BOOKED:'Knjiženo',TEST:'Testni račun',DRAFT:'Osnutek',QUOTE:'Ponudba',CONVERTED:'Pretvorjeno v osnutek',
   ACTIVE:'Aktivna',ENDED:'Zaključena',PAUSED:'Ni aktivna',TEST_RECEIPT:'Testno plačilo',TEST_REVERSED:'Razveljavljeno testno plačilo',
   RECORDED:'Evidentirano',REVERSED:'Razveljavljeno',ARCHIVED:'Arhivirano'}},
 en:{title:'Linked records',choose:'Record type',close:'Close',open:'Open record',loading:'Loading records…',empty:'No linked records of this type yet.',
  error:'Could not load these records.',retry:'Retry',next:'Next page',prev:'Previous page',page:'Page',summary:'Ledger summary',
  INVOICE:'Invoices',QUOTE:'Quotes',CONTRACT:'Recurring contracts',RECEIPT:'Payments received',EXPENSE:'Supplier invoices',
  states:{BOOKED:'Booked',TEST:'Test invoice',DRAFT:'Draft',QUOTE:'Quote',CONVERTED:'Converted to draft',
   ACTIVE:'Active',ENDED:'Ended',PAUSED:'Not active',TEST_RECEIPT:'Test payment',TEST_REVERSED:'Voided test payment',
   RECORDED:'Recorded',REVERSED:'Voided',ARCHIVED:'Archived'}}
};
const routes:Record<Kind,string>={INVOICE:'invoice-drafts',QUOTE:'quotes',CONTRACT:'contracts',RECEIPT:'finance',EXPENSE:'expenses'};

export function PartnerActivity({url,partner,locale,onClose}:{url:string;partner:{id:string;name:string};locale:Locale;onClose:()=>void}){
 const t=labels[locale],header=useRef<HTMLHeadingElement>(null);
 const [kind,setKind]=useState<Kind>('INVOICE'),[page,setPage]=useState(0),[revision,reload]=useState(0);
 const [result,setResult]=useState<{key:string;value:Page}|null>(null),[failed,setFailed]=useState('');
 const key=kind+':'+page+':'+revision;
 useEffect(()=>{header.current?.focus()},[]);
 useEffect(()=>{
  const controller=new AbortController();
  fetch(url+'/'+encodeURIComponent(partner.id)+'/activity?kind='+kind+'&page='+page,{cache:'no-store',signal:controller.signal})
   .then(async r=>{if(!r.ok)throw Error('activity');const value=await r.json();if(!controller.signal.aborted)setResult({key,value})})
   .catch(()=>{if(!controller.signal.aborted)setFailed(key)});
  return()=>controller.abort();
 },[url,partner.id,key,kind,page]);
 const dates=new Intl.DateTimeFormat(locale==='sl'?'sl-SI':'en-GB',{timeZone:'UTC',dateStyle:'medium'});
 const pageResult=result?.key===key?result.value:null;
 return <section id="partner-activity" className="paper-card" aria-labelledby="partner-activity-heading" aria-busy={!pageResult&&failed!==key}>
  <header className="paper-heading"><div><p>{partner.name}</p><h2 id="partner-activity-heading" ref={header} tabIndex={-1}>{t.title}</h2></div>
   <button type="button" className="secondary-button" onClick={onClose}>{t.close}</button></header>
  <div className="catalog-toolbar"><label>{t.choose}<select id="partner-activity-kind" value={kind} onChange={e=>{
   setKind(e.target.value as Kind);setPage(0);reload(x=>x+1);
  }}>{kinds.map(k=><option key={k} value={k}>{t[k]}</option>)}</select></label></div>
  {failed===key?<div><p className="feedback error" role="alert">{t.error}</p><button type="button" onClick={()=>reload(x=>x+1)}>{t.retry}</button></div>
   :!pageResult?<p role="status">{t.loading}</p>:!pageResult.rows.length?<p role="status">{t.empty}</p>
   :<ul className="catalog-list catalog-service-list">{pageResult.rows.map(row=>{
    const stamp=dates.format(new Date(row.day+'T00:00:00Z'));
    const status=t.states[row.status as keyof typeof t.states]??t.summary;
    const label=row.label||status;
    return <li key={row.id} data-partner-record={row.id}>
     <div className="catalog-entry"><strong>{label}</strong>
      <div className="catalog-meta"><time dateTime={row.day}>{stamp}</time><span>{row.amount==null?'–':exactCatalogPrice(row.amount,locale)}</span>
       {row.label&&<span className="pill">{status}</span>}</div></div>
     {kind==='INVOICE'&&row.status==='BOOKED'?<span>{t.summary}</span>:
      <a className="secondary-button" href={'#'+routes[kind]+'/'+row.id} aria-label={t.open+' · '+label+' · '+stamp}>{t.open}</a>}
    </li>;
   })}</ul>}
  {(page>0||pageResult?.hasNext)&&<div className="catalog-tabs">
   <button type="button" disabled={page===0} onClick={()=>{setPage(p=>p-1);reload(x=>x+1)}}>{t.prev}</button>
   <span>{t.page} {page+1}</span><button type="button" disabled={!pageResult?.hasNext} onClick={()=>{setPage(p=>p+1);reload(x=>x+1)}}>{t.next}</button>
  </div>}
 </section>;
}
