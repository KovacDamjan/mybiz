import {useEffect,useRef,useState} from 'react';
import {exactCatalogPrice} from './catalog-prices';
import type {Locale} from './i18n';
import './booked-invoice.css';
import {InvoicePayment} from './invoice-payment';
import {type VatRateCode,vatLabel,vatUi} from './vat-rates';

type Party={name:string;address:string;postalCode:string;city:string;taxNumber:string};
type Line={description:string;unit:string;quantity:string;price:string;discount:string;amount:string;vatRateCode?:VatRateCode};
type Detail={reference:string;issuedOn:string;serviceOn:string;serviceStartOn?:string;dueOn:string;seller:Party;buyer:Party;lines:Line[];
 subtotal:string;documentDiscount:string;total:string;note:string;netTotal?:string;vatRate?:string;vatAmount?:string;sellerVatNumber?:string;pricesIncludeVat?:boolean;vatBreakdown?:{code:VatRateCode;rate:string|null;net:string;vat:string;gross:string}[];originalPdf?:boolean};
const labels={
 sl:{title:'Knjiženi račun',badge:'Samo za branje',intro:'Podatki so povzeti iz zaklenjenega zapisa. Ta prikaz ni izvirnik računa.',
  loading:'Nalagam račun …',missing:'Račun ni na voljo.',error:'Računa ni bilo mogoče naložiti.',retry:'Poskusi znova',
  partners:'Nazaj na partnerje',invoices:'Odpri račune',issued:'Datum izdaje',service:'Datum storitve',period:'Obdobje storitve',due:'Rok plačila',
  seller:'Izdajatelj',buyer:'Kupec',tax:'Davčna številka',lines:'Postavke',qty:'Količina',price:'Cena na enoto',
  discount:'Popust',amount:'Znesek',subtotal:'Vmesni seštevek',docDiscount:'Popust na račun',total:'Skupaj',note:'Opomba'},
 en:{title:'Booked invoice',badge:'Read only',intro:'This view uses the locked record. It is not the original invoice.',
  loading:'Loading invoice…',missing:'Invoice unavailable.',error:'Could not load this invoice.',retry:'Retry',
  partners:'Back to partners',invoices:'Open invoices',issued:'Issue date',service:'Service date',period:'Service period',due:'Due date',
  seller:'Seller',buyer:'Buyer',tax:'Tax number',lines:'Line items',qty:'Quantity',price:'Unit price',
  discount:'Discount',amount:'Amount',subtotal:'Subtotal',docDiscount:'Invoice discount',total:'Total',note:'Note'}
};

export function readBookedInvoiceId(){
 const parts=location.hash.slice(1).split('/');
 return parts[0]==='booked-invoice'&&parts.length===2&&/^[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12}$/i.test(parts[1])
  ?parts[1]:'';
}
export function BookedInvoice({org,id,locale,canWrite}:{org:string;id:string;locale:Locale;canWrite:boolean}){
 const t=labels[locale],heading=useRef<HTMLHeadingElement>(null);
 const [data,setData]=useState<Detail|null>(null),[error,setError]=useState(0),[revision,reload]=useState(0);
 useEffect(()=>{heading.current?.focus()},[]);
 useEffect(()=>{
  if(!id)return;
  const controller=new AbortController();
  fetch('/api/v1/organizations/'+encodeURIComponent(org)+'/booked-invoices/'+encodeURIComponent(id),
    {cache:'no-store',signal:controller.signal,headers:{Accept:'application/json'}})
    .then(async r=>{if(!r.ok){if(!controller.signal.aborted)setError(r.status);return}
      const value=await r.json();if(!controller.signal.aborted)setData(value)})
    .catch(()=>{if(!controller.signal.aborted)setError(500)});
  return()=>controller.abort();
 },[org,id,revision]);
 const dates=new Intl.DateTimeFormat(locale==='sl'?'sl-SI':'en-GB',{timeZone:'UTC',dateStyle:'medium'});
 const date=(v:string)=><time dateTime={v}>{dates.format(new Date(v+'T00:00:00Z'))}</time>;
 const money=(v:string)=>exactCatalogPrice(v,locale);
 const decimal=(v:string)=>{
  const raw=v.includes('.')?v.replace(/0+$/,'').replace(/\.$/,''):v;
  return locale==='sl'?raw.replace('.',','):raw;
 };
 const party=(name:string,p:Party)=><div className="booked-party"><h2>{name}</h2><strong>{p.name}</strong>
  <div>{p.address}</div><div>{p.postalCode} {p.city}</div>{p.taxNumber&&<div>{t.tax}: {p.taxNumber}</div>}</div>;
 return <section className="paper-card booked-invoice" aria-labelledby="booked-invoice-title"
   aria-busy={!!id&&!data&&!error}>
  <header className="paper-heading">
   <div><p>{t.badge}</p><h1 ref={heading} tabIndex={-1} id="booked-invoice-title">{t.title}{data?' '+data.reference:''}</h1></div>
   <a className="secondary-button" href="#partners">{t.partners}</a>
  </header>
  <p>{data?.originalPdf?(locale==='sl'?'Račun je izdan in zaklenjen.':'This invoice has been issued and locked.'):t.intro}</p>
  {data?.originalPdf&&<a className="secondary-button" href={'#reports/'+data.issuedOn.slice(0,4)}>{locale==='sl'?'Odpri letni pregled':'Open annual overview'}</a>}
  {data?.originalPdf&&<a className="secondary-button" download href={'/api/v1/organizations/'+encodeURIComponent(org)+'/booked-invoices/'+encodeURIComponent(id)+'/pdf'}>{locale==='sl'?'Prenesi izvirni PDF':'Download original PDF'}</a>}
  {!id||[401,403,404,409].includes(error)?<p role="status">{t.missing}</p>
   :error?<div><p className="feedback error" role="alert">{t.error}</p>
     <button type="button" onClick={()=>{setError(0);reload(v=>v+1)}}>{t.retry}</button></div>
   :!data?<p role="status">{t.loading}</p>:<>
    <dl className="booked-dates">
     <div><dt>{t.issued}</dt><dd>{date(data.issuedOn)}</dd></div>
     <div><dt>{data.serviceStartOn?t.period:t.service}</dt><dd>{data.serviceStartOn&&<>{date(data.serviceStartOn)} {' – '}</>}{date(data.serviceOn)}</dd></div>
     <div><dt>{t.due}</dt><dd>{date(data.dueOn)}</dd></div>
    </dl>
    {data.originalPdf&&<InvoicePayment org={org} invoiceId={id} locale={locale} canWrite={canWrite}/>}
    <div className="booked-parties">{party(t.seller,data.seller)}{party(t.buyer,data.buyer)}</div>
    <h2>{t.lines}</h2>
    <ol className="booked-lines">{data.lines.map((line,i)=><li key={i}>
     <h3>{line.description}</h3>
     <dl><div><dt>{t.qty}</dt><dd>{decimal(line.quantity)} {line.unit}</dd></div>
      <div><dt>{data.pricesIncludeVat?vatUi[locale].grossUnit:t.price}</dt><dd>{money(line.price)}</dd></div>
      <div><dt>{t.discount}</dt><dd>{decimal(line.discount)} %</dd></div>
      {line.vatRateCode&&<div><dt>{vatUi[locale].rate}</dt><dd>{vatLabel(line.vatRateCode,locale)}</dd></div>}
      <div><dt>{t.amount}</dt><dd>{money(line.amount)}</dd></div></dl>
    </li>)}</ol>
    <dl className="booked-totals">
     <div><dt>{t.subtotal}</dt><dd>{money(data.subtotal)}</dd></div>
     <div><dt>{t.docDiscount}</dt><dd>{decimal(data.documentDiscount)} %</dd></div>
     {data.pricesIncludeVat&&data.vatBreakdown?.filter(row=>row.rate!==null).map(row=><div key={row.code}>
      <dt>{locale==='sl'?'DDV':'VAT'} {vatLabel(row.code,locale)} · {locale==='sl'?'osnova':'base'} {money(row.net)}</dt><dd>{money(row.vat)}</dd>
     </div>)}
     {!data.pricesIncludeVat&&data.netTotal&&data.vatRate&&data.vatAmount&&<>
      <div><dt>{locale==='sl'?'Davčna osnova':'Taxable amount'}</dt><dd>{money(data.netTotal)}</dd></div>
      <div><dt>{locale==='sl'?'DDV':'VAT'} {decimal(data.vatRate)} %</dt><dd>{money(data.vatAmount)}</dd></div>
     </>}
     <div><dt>{t.total}</dt><dd>{money(data.total)}</dd></div>
    </dl>
    {data.note&&<><h2>{t.note}</h2><p className="booked-note">{data.note}</p></>}
   </>}
  <a href="#invoice-drafts">{t.invoices}</a>
 </section>;
}
