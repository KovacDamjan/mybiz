import {useEffect,useState} from 'react';
import {type Locale} from './i18n';
import './annual-issued-invoices.css';

type Issued={id:string;reference:string;buyer:string;issuedOn:string;grossTotal:string;kind?:'ISSUED_INVOICE'|'CREDIT_NOTE'};
type Page={rows:Issued[];hasNext:boolean};
const copy={
 sl:{title:'Izdani računi',description:'Zneski z DDV po datumu izdaje. Za izvirni PDF odpri račun.',number:'Številka',client:'Stranka',date:'Datum izdaje',amount:'Skupaj',empty:'Za to leto še ni izdanih računov.',loading:'Nalagam račune …',error:'Računov ni bilo mogoče naložiti.',retry:'Poskusi znova',previous:'Prejšnja stran',next:'Naslednja stran',page:'Stran'},
 en:{title:'Issued invoices',description:'Amounts include VAT and are grouped by issue date. Open an invoice for the original PDF.',number:'Number',client:'Client',date:'Issue date',amount:'Total',empty:'No invoices were issued in this year.',loading:'Loading invoices…',error:'Could not load the invoices.',retry:'Retry',previous:'Previous page',next:'Next page',page:'Page'}
};
export function AnnualIssuedInvoices({root,year,locale,formatMoney}:{root:string;year:number;locale:Locale;formatMoney:(value:string)=>string}){
 const t=copy[locale];
 const [page,setPage]=useState(0),[revision,retry]=useState(0);
 const [data,setData]=useState<Page|null>(null),[error,setError]=useState(false);
 const date=new Intl.DateTimeFormat(locale==='sl'?'sl-SI':'en-GB',{dateStyle:'medium',timeZone:'UTC'});
 useEffect(()=>{
  const request=new AbortController();
  fetch(root+'/issued?year='+year+'&page='+page,{cache:'no-store',signal:request.signal})
   .then(r=>{if(!r.ok)throw Error(String(r.status));return r.json() as Promise<Page>})
   .then(result=>{if(!request.signal.aborted)setData(result)})
   .catch(()=>{if(!request.signal.aborted)setError(true)});
  return()=>request.abort();
 },[root,year,page,revision]);
 function show(value:number){setData(null);setError(false);setPage(value);if(value===page)retry(n=>n+1)}
 return <section className="paper-card annual-issued" aria-labelledby="annual-issued-heading">
  <header className="paper-heading"><div><h2 id="annual-issued-heading">{t.title}</h2><p>{t.description}</p></div><span className="pill">{year}</span></header>
  {error?<div className="feedback error"><p role="alert">{t.error}</p><button className="secondary-button" type="button" onClick={()=>show(page)}>{t.retry}</button></div>
   :!data?<p className="loading" role="status">{t.loading}</p>
   :!data.rows.length?<p role="status">{t.empty}</p>
   :<table aria-labelledby="annual-issued-heading"><thead><tr>
     <th scope="col">{t.number}</th><th scope="col">{t.client}</th><th scope="col">{t.date}</th><th scope="col">{t.amount}</th>
    </tr></thead><tbody>{data.rows.map(row=><tr key={row.id} data-issued-id={row.id}>
     <th scope="row"><a href={row.kind==='CREDIT_NOTE'?root.replace('/reports/annual','/credit-note-drafts')+'/'+row.id+'/pdf':'#booked-invoice/'+row.id}>{row.reference}</a></th>
     <td>{row.buyer}</td><td><time dateTime={row.issuedOn}>{date.format(new Date(row.issuedOn+'T00:00:00Z'))}</time></td>
     <td>{formatMoney(row.grossTotal)}</td>
    </tr>)}</tbody></table>}
  {data&&(page>0||data.hasNext)&&<div className="catalog-tabs">
   <button className="secondary-button" type="button" disabled={page===0} onClick={()=>show(page-1)}>{t.previous}</button>
   <span>{t.page} {page+1}</span>
   <button className="secondary-button" type="button" disabled={!data.hasNext} onClick={()=>show(page+1)}>{t.next}</button>
  </div>}
 </section>;
}
