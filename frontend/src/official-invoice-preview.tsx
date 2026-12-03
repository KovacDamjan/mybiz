import {useEffect,useRef} from 'react';
import {type Locale} from './i18n';

type Party={name:string;address:string;postalCode:string;city:string;taxNumber:string|null;registrationNumber:string|null};
export type OfficialSnapshot={
 mode:'PREVIEW';seller:Party&{iban:string};buyer:Party;issuedOn:string;dueDate:string;serviceDate:string;
 total:string;documentDiscount:string;notes:string;currency:'EUR';paymentMethod:'BANK_TRANSFER';vatStatus:'SI_SMALL_BUSINESS_EXEMPT';
 lines:{description:string;unit:string;quantity:string;price:string;discount:string;amount:string}[];
};

const labels={
 sl:{title:'Končni predogled računa',notice:'Predogled brez številke. Račun ni izdan in ga še ni mogoče izdati.',seller:'Izdajatelj',buyer:'Kupec',tax:'Davčna številka',registration:'Matična številka',issue:'Datum izdaje',service:'Datum storitve',due:'Rok plačila',payment:'Plačilo',transfer:'Bančno nakazilo',vat:'Status DDV',exempt:'Oprostitev za male davčne zavezance (po tvoji potrditvi)',discount:'Popust na račun',total:'Za plačilo',close:'Nazaj na osnutek',items:'Postavke računa',notes:'Opombe'},
 en:{title:'Final invoice review',notice:'Preview without a number. This invoice has not been issued, and live issuance is unavailable.',seller:'Seller',buyer:'Customer',tax:'Tax number',registration:'Registration number',issue:'Issue date',service:'Service date',due:'Due date',payment:'Payment',transfer:'Bank transfer',vat:'VAT status',exempt:'Small-business exemption (as attested by you)',discount:'Invoice discount',total:'Amount due',close:'Back to draft',items:'Invoice lines',notes:'Notes'},
};

export function OfficialInvoicePreview({data,locale,onClose}:{data:OfficialSnapshot;locale:Locale;onClose:()=>void}){
 const ref=useRef<HTMLDialogElement>(null), heading=useRef<HTMLHeadingElement>(null);
 useEffect(()=>{
  const dialog=ref.current;
  dialog?.showModal();heading.current?.focus();
  return()=>dialog?.close();
 },[]);
 const t=labels[locale], decimal=(value:string)=>locale==='sl'?value.replace('.',','):value;
 const party=(title:string,record:Party)=><div><h4>{title}</h4>
  <address><strong>{record.name}</strong><br/>{record.address}<br/>{record.postalCode} {record.city}</address>
  {record.taxNumber&&<div>{t.tax}: {record.taxNumber}</div>}
  {record.registrationNumber&&<div>{t.registration}: {record.registrationNumber}</div>}
 </div>;
 return <dialog ref={ref} className="official-review" aria-labelledby="official-review-title" onCancel={e=>{e.preventDefault();onClose()}}>
  <header><h3 id="official-review-title" ref={heading} tabIndex={-1}>{t.title}</h3><p role="status">{t.notice}</p></header>
  <div className="official-parties">{party(t.seller,data.seller)}{party(t.buyer,data.buyer)}</div>
  <dl><dt>{t.issue}</dt><dd>{data.issuedOn}</dd><dt>{t.service}</dt><dd>{data.serviceDate}</dd><dt>{t.due}</dt><dd>{data.dueDate}</dd>
   <dt>{t.payment}</dt><dd>{t.transfer} · IBAN {data.seller.iban}</dd><dt>{t.vat}</dt><dd>{t.exempt}</dd></dl>
  <h4>{t.items}</h4>
  <ol>{data.lines.map((l,i)=><li key={i}><strong className="official-review-text">{l.description}</strong><div>{decimal(l.quantity)} {l.unit} × {decimal(l.price)} {data.currency} ({decimal(l.discount)} %) = {decimal(l.amount)} {data.currency}</div></li>)}</ol>
  <dl><dt>{t.discount}</dt><dd>{decimal(data.documentDiscount)} %</dd><dt><strong>{t.total}</strong></dt><dd><strong>{decimal(data.total)} {data.currency}</strong></dd></dl>
  {data.notes&&<><h4>{t.notes}</h4><p className="official-review-text">{data.notes}</p></>}
  <button type="button" onClick={onClose}>{t.close}</button>
 </dialog>;
}
