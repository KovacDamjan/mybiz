import {useEffect,useState} from 'react';
import {Icon} from './icons';
import {type Locale} from './i18n';

export type Source={id:string;reference:string;buyer:string;amount:string;issuedOn:string;serviceOn:string|null;serviceStartOn?:string|null;kind?:'ISSUED_INVOICE'|'CREDIT_NOTE'};
export type RevenueItem={kind:'ISSUED_INVOICE'|'CREDIT_NOTE'|'EXTERNAL';invoiceId:string|null;reference:string;amount:string;
 note:string;issuedOn:string|null;serviceOn:string|null;serviceStartOn?:string|null};
const copies={
 sl:{title:'Podlaga za uskladitev prihodkov',intro:'Izberi izdane račune in dobropise, ki jih želiš vključiti, in po potrebi dodaj zunanjo podlago. Datum izdaje ali storitve pomaga poiskati dokument, ne določa davčnega leta.',
 sources:'Poišči izdane račune',find:'Išči po kupcu ali številki',noSources:'Ni izdanih računov za ta izbor.',loading:'Nalagam …',fail:'Računov ni bilo mogoče naložiti.',
 retry:'Poskusi znova',issued:'Izdano',service:'Storitev',servicePeriod:'Obdobje storitve',add:'Vključi v uskladitev',included:'Vključeno',analysis:'Izbrana podlaga',
 external:'Dodaj zunanjo postavko',ref:'Oznaka dokumenta',amount:'Znesek (EUR)',note:'Vir ali pojasnilo',remove:'Odstrani postavko',total:'Seštevek izbrane podlage',
 use:'Prenesi seštevek v vnos prihodkov',help:'Pred označitvijo pregleda se mora seštevek ujemati s potrjenim zneskom. Negativen znesek zunanje postavke uporabi le z ustreznim pojasnilom.',
 empty:'Ni izbranih postavk. Če imaš že usklajen zunanji seštevek, ga lahko vneseš z virom v zgornje polje.',next:'Naprej',prev:'Nazaj',limit:'Največ 120 postavk na pregled.',
 before:'Pred začetkom obdobja',after:'Po koncu obdobja',
 none:'–'},
 en:{title:'Revenue reconciliation evidence',intro:'Choose which booked invoices and credit notes to include and add external evidence if needed. Issue and service dates help find a record; they do not assign it to a tax year.',
 sources:'Find booked invoices',find:'Search by buyer or number',noSources:'No booked invoices match.',loading:'Loading…',fail:'Could not load booked invoices.',
 retry:'Retry',issued:'Issued',service:'Service',servicePeriod:'Service period',add:'Include in reconciliation',included:'Included',analysis:'Selected evidence',
 external:'Add external item',ref:'Document reference',amount:'Amount (EUR)',note:'Source or explanation',remove:'Remove item',total:'Total selected evidence',
 use:'Use total in revenue field',help:'Before marking inputs reviewed, the total must match confirmed revenue. Explain any negative external amount.',
 empty:'No items selected. If you already have a reconciled total from elsewhere, enter it above with its source.',next:'Next',prev:'Previous',limit:'Up to 120 items per review.',
 before:'Before the period starts',after:'After the period ends',
 none:'–'}
};

function cents(value:string):bigint|null{
 const match=/^(-?)([0-9]{1,22})(?:[.,]([0-9]{1,2}))?$/.exec(value.trim());
 if(!match)return null;
 return (match[1]? -1n:1n)*(BigInt(match[2])*100n+BigInt((match[3]??'').padEnd(2,'0')));
}
export function evidenceWireTotal(items:RevenueItem[]):string|null {
 if(!items.length)return null;
 let sum=0n;
 for(const entry of items){const amount=cents(entry.amount);if(amount===null)return null;sum+=amount}
 const sign=sum<0n?'-':'',value=sum<0n?-sum:sum;
 return sign+String(value/100n)+'.'+String(value%100n).padStart(2,'0');
}
function display(value:string,locale:Locale){
 const negative=value.startsWith('-');
 const [whole,fraction='00']=(negative?value.slice(1):value).split('.');
 const sign=negative?'−':'',normalized=BigInt(whole).toLocaleString(locale==='sl'?'sl-SI':'en-GB');
 return locale==='sl'?sign+normalized+','+fraction+' €':sign+'€'+normalized+'.'+fraction;
}

export function itemFromInvoice(source:Source):RevenueItem{
 return {kind:source.kind??'ISSUED_INVOICE',invoiceId:source.id,reference:source.reference,amount:source.amount,
  note:'',issuedOn:source.issuedOn,serviceOn:source.serviceOn,serviceStartOn:source.serviceStartOn};
}

export function RevenueEvidence({root,locale,readonly,items,periodStart,periodEnd,onChange,onUseTotal}:{root:string;locale:Locale;readonly:boolean;
 periodStart:string|null;periodEnd:string|null;
 items:RevenueItem[];onChange:(items:RevenueItem[])=>void;onUseTotal:(total:string)=>void}){
 const t=copies[locale], [expanded,setExpanded]=useState(false),[search,setSearch]=useState(''),[page,setPage]=useState(0);
 const [data,setData]=useState<{rows:Source[];hasNext:boolean}>({rows:[],hasNext:false});
 const [loading,setLoading]=useState(false),[error,setError]=useState(false),[rev,retry]=useState(0);
 const sum=evidenceWireTotal(items);
 const canUse=sum!==null&&cents(sum)!>=0n;
 useEffect(()=>{
  if(!expanded||readonly)return;
  const abort=new AbortController();setError(false);setLoading(true);
  const params=new URLSearchParams({q:search.trim(),page:String(page)});
  const time=window.setTimeout(()=>fetch(root+'/revenue-candidates?'+params,{cache:'no-store',signal:abort.signal})
   .then(r=>{if(!r.ok)throw Error(String(r.status));return r.json()})
   .then(v=>{if(!abort.signal.aborted)setData(v)})
   .catch(()=>{if(!abort.signal.aborted)setError(true)})
   .finally(()=>{if(!abort.signal.aborted)setLoading(false)}),150);
  return()=>{clearTimeout(time);abort.abort()};
 },[root,expanded,readonly,search,page,rev]);
 function invoiceDates(row:Pick<RevenueItem,'issuedOn'|'serviceOn'|'serviceStartOn'>){
  const direction=(date:string|null)=>!date||!periodStart||!periodEnd||periodStart>periodEnd?null:
   date<periodStart?'before':date>periodEnd?'after':null;
  const issued=direction(row.issuedOn), start=direction(row.serviceStartOn??null), end=direction(row.serviceOn);
  const ranged=!!row.serviceStartOn&&!!row.serviceOn&&row.serviceStartOn!==row.serviceOn;
  const serviceLabel=ranged?t.servicePeriod:t.service;
  const serviceDates=ranged?row.serviceStartOn+' – '+row.serviceOn:row.serviceOn;
  return <>
   <small>{t.issued}: {row.issuedOn}{serviceDates?' · '+serviceLabel+': '+serviceDates:''}</small>
   {(issued||start||end)&&<small className="revenue-period-note" data-outside-period>
    {issued&&<span>{t.issued}: {t[issued]}</span>}
    {start&&<span>{serviceLabel}: {t[start]}</span>}
    {end&&end!==start&&<span>{serviceLabel}: {t[end]}</span>}
   </small>}
  </>;
 }
 function patch(i:number,update:Partial<RevenueItem>){onChange(items.map((entry,j)=>i===j?{...entry,...update}:entry))}
 function include(source:Source){
  if(items.length>=120||items.some(x=>x.invoiceId===source.id))return;
  onChange([...items,itemFromInvoice(source)]);
 }
 function external(){
  if(items.length>=120)return;
  onChange([...items,{kind:'EXTERNAL',invoiceId:null,reference:'',amount:'',note:'',issuedOn:null,serviceOn:null}]);
 }
 return <div id="revenue-evidence" className="tax-cluster">
  <h3 id="revenue-evidence-title" tabIndex={-1}>{t.title}</h3><p>{t.intro}</p>
  {!readonly&&<div className="asset-actions">
   <button className="secondary-button" type="button" aria-expanded={expanded} onClick={()=>setExpanded(!expanded)}>{t.sources}</button>
   <button className="secondary-button" type="button" disabled={items.length>=120} onClick={external}><Icon name="plus"/>{t.external}</button>
  </div>}
  {expanded&&!readonly&&<div className="asset-picker">
   <label>{t.find}<input id="revenue-candidate-search" type="search" maxLength={100} value={search}
    onChange={e=>{setSearch(e.target.value);setPage(0)}}/></label>
   {loading?<p role="status">{t.loading}</p>:error?<><p role="alert">{t.fail}</p><button className="secondary-button" type="button" onClick={()=>retry(x=>x+1)}>{t.retry}</button></>
    :data.rows.length?<ul className="finance-history">{data.rows.map(x=>{
     const has=items.some(i=>i.invoiceId===x.id);
     return <li key={x.id}><div><strong>{x.reference} · {x.buyer}</strong>{invoiceDates(x)}</div>
      <div><strong>{display(x.amount,locale)}</strong><button className="secondary-button" type="button" disabled={has||items.length>=120}
       onClick={()=>include(x)}>{has?t.included:t.add}</button></div></li>
    })}</ul>:<p>{t.noSources}</p>}
   {!loading&&!error&&(page>0||data.hasNext)&&<div className="document-pagination">
    {page>0&&<button className="secondary-button" type="button" onClick={()=>setPage(page-1)}>{t.prev}</button>}
    {data.hasNext&&<button className="secondary-button" type="button" onClick={()=>setPage(page+1)}>{t.next}</button>}
   </div>}
  </div>}
  {items.length>=120&&<p>{t.limit}</p>}
  {items.length?<>
   <h3>{t.analysis}</h3>
   <ol className="revenue-items">{items.map((item,i)=><li className="asset-picker" key={item.invoiceId??i} data-evidence={item.kind} data-revenue-document={item.invoiceId??undefined}>
    {item.kind!=='EXTERNAL'?<><strong>{item.reference} · {display(item.amount,locale)}</strong>
     {invoiceDates(item)}</>
     :<div className="finance-fields">
      <label>{t.ref}<input id={'revenue-ref-'+i} value={item.reference} required maxLength={100} onChange={e=>patch(i,{reference:e.target.value})}/></label>
      <label>{t.amount}<input id={'revenue-amount-'+i} value={item.amount} required inputMode="decimal" maxLength={26} onChange={e=>patch(i,{amount:e.target.value})}/></label>
     </div>}
    <label>{t.note}<input id={'revenue-note-'+i} value={item.note} required={item.kind==='EXTERNAL'} maxLength={400} onChange={e=>patch(i,{note:e.target.value})}/></label>
    {!readonly&&<button type="button" className="secondary-button" onClick={()=>onChange(items.filter((_,j)=>j!==i))}>{t.remove}</button>}
   </li>)}</ol>
   <div className="revenue-total"><strong>{t.total}: <span data-evidence-total>{sum===null?t.none:display(sum,locale)}</span></strong>
    {!readonly&&<button className="secondary-button" type="button" disabled={!canUse} onClick={()=>{if(sum!==null)onUseTotal(sum)}}>{t.use}</button>}</div>
   <p>{t.help}</p>
  </>:<p>{t.empty}</p>}
 </div>;
}
