import {useEffect,useRef,useState} from 'react';
import type {Locale} from './i18n';

type PriceChange={id:string;price:string;changedAt:string};
type PricePage={rows:PriceChange[];nextBefore:string|null};
const labels={
 sl:{history:'Zgodovina cen',close:'Zapri',loading:'Nalagam zgodovino cen …',error:'Zgodovine ni bilo mogoče naložiti.',
  empty:'Za to storitev ni zabeleženih cen.',older:'Starejše cene',newer:'Novejše cene',retry:'Poskusi znova'},
 en:{history:'Price history',close:'Close',loading:'Loading price history…',error:'Could not load price history.',
  empty:'No prices are recorded for this service.',older:'Older prices',newer:'Newer prices',retry:'Retry'}
};

export function exactCatalogPrice(value:string,locale:Locale){
 const [whole,fraction='']=value.split('.');
 if(!/^\d+$/.test(whole)||!/^\d{0,4}$/.test(fraction))return value;
 const formatted=new Intl.NumberFormat(locale==='sl'?'sl-SI':'en-GB').format(BigInt(whole));
 const decimal=locale==='sl'?',':'.', f=fraction.replace(/0+$/,'').padEnd(2,'0');
 return formatted+decimal+f+' EUR';
}

export function CatalogPrices({base,id,name,locale,onClose}:{base:string;id:string;name:string;locale:Locale;onClose:()=>void}){
 const t=labels[locale],heading=useRef<HTMLHeadingElement>(null);
 const [pages,setPages]=useState<string[]>([]),[result,setResult]=useState<PricePage|null>(null);
 const [error,setError]=useState(false),[reload,retry]=useState(0);
 const before=pages.at(-1);
 useEffect(()=>{heading.current?.focus()},[]);
 useEffect(()=>{
  const controller=new AbortController();
  setResult(null);setError(false);
  fetch(base+'/products/'+encodeURIComponent(id)+'/price-history'+(before?'?before='+encodeURIComponent(before):''),
      {cache:'no-store',signal:controller.signal})
   .then(async r=>{if(!r.ok)throw Error('history');const rows=await r.json();if(!controller.signal.aborted)setResult(rows)})
   .catch(()=>{if(!controller.signal.aborted)setError(true)});
  return()=>controller.abort();
 },[base,id,before,reload]);
 const dateFormat=new Intl.DateTimeFormat(locale==='sl'?'sl-SI':'en-GB',{timeZone:'Europe/Ljubljana',dateStyle:'medium',timeStyle:'short'});
 return <section id="catalog-price-history" className="paper-card" aria-labelledby="catalog-prices-heading">
   <header className="paper-heading"><div><p>{name}</p><h3 id="catalog-prices-heading" ref={heading} tabIndex={-1}>{t.history}</h3></div>
    <button type="button" className="secondary-button" onClick={onClose}>{t.close}</button></header>
   {error?<div><p className="feedback error" role="alert">{t.error}</p><button type="button" onClick={()=>retry(x=>x+1)}>{t.retry}</button></div>
    :!result?<p role="status">{t.loading}</p>:!result.rows.length?<p>{t.empty}</p>
    :<ul className="catalog-prices">{result.rows.map(row=><li key={row.id}><time dateTime={row.changedAt}>{dateFormat.format(new Date(row.changedAt))}</time>
      <strong data-price-history-value>{exactCatalogPrice(row.price,locale)}</strong></li>)}</ul>}
   <div className="catalog-tabs">
    {pages.length>0&&<button type="button" onClick={()=>setPages(old=>old.slice(0,-1))}>{t.newer}</button>}
    {result?.nextBefore&&<button type="button" onClick={()=>setPages(old=>[...old,result.nextBefore!])}>{t.older}</button>}
   </div>
  </section>;
}
