import {useEffect,useRef,useState,type FormEvent} from 'react';
import {type Locale} from './i18n';

type Party={name:string;address:string;postalCode:string;city:string;taxNumber:string|null;registrationNumber:string|null};
export type OfficialSnapshot={
 mode:'PREVIEW';reviewFingerprint:string;seller:Party&{iban:string};buyer:Party;issuedOn:string;dueDate:string;serviceDate:string;serviceStartDate?:string;
 total:string;documentDiscount:string;notes:string;currency:'EUR';paymentMethod:'BANK_TRANSFER';vatStatus:'SI_SMALL_BUSINESS_EXEMPT'|'SI_STANDARD_SERVICE_NET'|'SI_DOMESTIC_SERVICE_GROSS';pricesIncludeVat?:boolean;vatBreakdown?:{code:string;rate:string|null;net:string;vat:string;gross:string}[];netTotal?:string;vatAmount?:string;vatRate?:string;sellerVatNumber?:string;
 lines:{description:string;unit:string;quantity:string;price:string;discount:string;amount:string;vatRateCode?:string}[];
};

const labels={
 sl:{title:'Končni predogled računa',notice:'Predogled brez številke. Račun ni izdan.',seller:'Izdajatelj',buyer:'Kupec',tax:'Davčna številka',registration:'Matična številka',issue:'Datum izdaje',service:'Datum storitve',period:'Obdobje storitve',due:'Rok plačila',payment:'Plačilo',transfer:'Bančno nakazilo',vat:'Status DDV',exempt:'Oprostitev za male davčne zavezance (po tvoji potrditvi)',discount:'Popust na račun',total:'Za plačilo',close:'Nazaj na osnutek',items:'Postavke računa',notes:'Opombe',rehearsal:'Preizkus potrditve',rehearsalHint:'S tem samo preizkusiš potrditev. Račun ne dobi številke in ostane osnutek.',acknowledge:'Pregledal sem podatke na računu.',confirm:'Preizkusi potrditev',pdf:'Prenesi vzorčni PDF',downloading:'Pripravljam vzorčni PDF …',pdfError:'Vzorčnega PDF-ja ni bilo mogoče pripraviti.',checking:'Preverjam podatke …',confirmed:'Potrditev je uspela. Račun ni bil izdan.',stale:'Podatki so se spremenili. Osveži predogled in jih ponovno preveri.',refresh:'Osveži predogled',refreshing:'Osvežujem predogled …',refreshed:'Prikazani so osveženi podatki. Pred potrditvijo jih ponovno preglej.',reloadError:'Osvežitev ni uspela. Poskusi znova.',unavailable:'Predogleda ni več mogoče osvežiti. Vrni se na seznam in znova odpri shranjeni osnutek.',error:'Potrditev ni uspela. Poskusi znova.'},
 en:{title:'Final invoice review',notice:'Preview without a number. This invoice has not been issued.',seller:'Seller',buyer:'Customer',tax:'Tax number',registration:'Registration number',issue:'Issue date',service:'Service date',period:'Service period',due:'Due date',payment:'Payment',transfer:'Bank transfer',vat:'VAT status',exempt:'Small-business exemption (as attested by you)',discount:'Invoice discount',total:'Amount due',close:'Back to draft',items:'Invoice lines',notes:'Notes',rehearsal:'Confirmation rehearsal',rehearsalHint:'This only tests the confirmation step. The invoice stays a draft and gets no number.',acknowledge:'I have reviewed the invoice details.',confirm:'Test confirmation',pdf:'Download sample PDF',downloading:'Preparing sample PDF…',pdfError:'Could not prepare the sample PDF.',checking:'Checking details…',confirmed:'Confirmation passed. No invoice was issued.',stale:'The details have changed. Refresh the review and check them again.',refresh:'Refresh review',refreshing:'Refreshing review…',refreshed:'The details are refreshed. Review them again before confirming.',reloadError:'Could not refresh the review. Try again.',unavailable:'This review can no longer be refreshed. Return to the draft list and reopen the saved draft.',error:'Confirmation failed. Try again.'},
};

export function OfficialInvoicePreview({data:initial,locale,onClose,onRehearse,onRefresh,onSamplePdf,onIssue,pdfHref}:{data:OfficialSnapshot;locale:Locale;onClose:()=>void;
 onRehearse?:(fingerprint:string)=>Promise<void>;onSamplePdf?:(fingerprint:string)=>Promise<void>;onRefresh:()=>Promise<OfficialSnapshot>;onIssue?:(fingerprint:string,recipientRoute:'PRIVATE_BUSINESS_CONFIRMED',paymentMethod:'BANK_TRANSFER')=>Promise<string>;pdfHref?:string}){
 const ref=useRef<HTMLDialogElement>(null), heading=useRef<HTMLHeadingElement>(null),message=useRef<HTMLParagraphElement>(null);
 const [data,setData]=useState(initial),[ack,setAck]=useState(false),[issuedNumber,setIssuedNumber]=useState('');
 const [phase,setPhase]=useState<'idle'|'checking'|'confirmed'|'stale'|'error'|'refreshing'|'refreshed'|'reloadError'|'unavailable'|'downloading'|'pdfError'>('idle');
 const mayConfirm=phase==='idle'||phase==='refreshed'||phase==='error'||phase==='pdfError';
 const working=useRef(false);
 async function rehearse(event:FormEvent){
  event.preventDefault();
  if((!onRehearse&&!onIssue)||!ack||working.current||!mayConfirm)return;
  working.current=true;setPhase('checking');
  try{if(onIssue)setIssuedNumber(await onIssue(data.reviewFingerprint,'PRIVATE_BUSINESS_CONFIRMED','BANK_TRANSFER'));else await onRehearse?.(data.reviewFingerprint);setPhase('confirmed')}
  catch(e){setAck(false);setPhase(e instanceof Error&&['409','404'].includes(e.message)?'stale':'error')}
  finally{working.current=false}
 }
 async function samplePdf(){
  if(!onSamplePdf||working.current||!mayConfirm)return;
  working.current=true;setPhase('downloading');
  try{await onSamplePdf(data.reviewFingerprint);setPhase('idle')}
  catch(e){setAck(false);setPhase(e instanceof Error&&['409','404'].includes(e.message)?'stale':'pdfError')}
  finally{working.current=false}
 }
 async function refresh(){
  if(working.current||!['stale','reloadError'].includes(phase))return;
  working.current=true;setAck(false);setPhase('refreshing');
  try{
   setData(await onRefresh());setPhase('refreshed');
   heading.current?.focus();
  }catch(e){setPhase(e instanceof Error&&['409','404'].includes(e.message)?'unavailable':'reloadError')}
  finally{working.current=false}
 }
 useEffect(()=>{
  const dialog=ref.current;
  dialog?.showModal();heading.current?.focus();
  return()=>dialog?.close();
 },[]);
 const isAlert=['error','stale','reloadError','unavailable','pdfError'].includes(phase);
 useEffect(()=>{if(isAlert)message.current?.focus()},[phase,isAlert]);
 const t=labels[locale], decimal=(value:string)=>locale==='sl'?value.replace('.',','):value;
 const party=(title:string,record:Party)=><div><h4>{title}</h4>
  <address><strong>{record.name}</strong><br/>{record.address}<br/>{record.postalCode} {record.city}</address>
  {record.taxNumber&&<div>{t.tax}: {record.taxNumber}</div>}
  {record.registrationNumber&&<div>{t.registration}: {record.registrationNumber}</div>}
 </div>;
 return <dialog ref={ref} className="official-review" aria-labelledby="official-review-title" onCancel={e=>{e.preventDefault();onClose()}}>
  <header><h3 id="official-review-title" ref={heading} tabIndex={-1}>{t.title}</h3><p role="status">{onIssue?(locale==='sl'?'S potrditvijo izdaš račun, dodeliš mu zaporedno številko in ga zakleneš. MyBiz ga ne pošlje sam.':'Confirmation issues and locks the invoice and assigns its sequential number. MyBiz does not send it automatically.'):t.notice}</p></header>
  <p id="official-review-delivery-limit">{locale==='sl'
   ?'Predogled ne preverja statusa kupca. Proračunskemu uporabniku moraš poslati e-račun, ki ga MyBiz še ne izdaja.'
   :'This review does not verify the customer’s status. Budget users require a structured e-invoice, which MyBiz does not yet issue.'}</p>
  <div className="official-parties">{party(t.seller,data.seller)}{party(t.buyer,data.buyer)}</div>
  <dl><dt>{t.issue}</dt><dd>{data.issuedOn}</dd><dt>{data.serviceStartDate?t.period:t.service}</dt><dd>{data.serviceStartDate&&data.serviceStartDate+' – '}{data.serviceDate}</dd><dt>{t.due}</dt><dd>{data.dueDate}</dd>
   <dt>{t.payment}</dt><dd>{t.transfer} · IBAN {data.seller.iban}</dd><dt>{t.vat}</dt><dd>{data.vatStatus!=='SI_SMALL_BUSINESS_EXEMPT'?((locale==='sl'?'ID za DDV izdajatelja: ':'Seller VAT ID: ')+data.sellerVatNumber):t.exempt}</dd></dl>
  <h4>{t.items}</h4>
  {data.pricesIncludeVat&&<p>{locale==='sl'?'Cene vključujejo morebitni DDV.':'Prices include any applicable VAT.'}</p>}
  <ol>{data.lines.map((l,i)=><li key={i}><strong className="official-review-text">{l.description}</strong><div>{decimal(l.quantity)} {l.unit} × {decimal(l.price)} {data.currency} ({decimal(l.discount)} %) = {decimal(l.amount)} {data.currency}</div></li>)}</ol>
  <dl><dt>{t.discount}</dt><dd>{decimal(data.documentDiscount)} %</dd>
   {data.vatStatus==='SI_STANDARD_SERVICE_NET'&&data.netTotal&&data.vatAmount&&data.vatRate&&<>
    <dt>{locale==='sl'?'Davčna osnova':'Taxable amount'}</dt><dd>{decimal(data.netTotal)} {data.currency}</dd>
    <dt>{locale==='sl'?'DDV':'VAT'} {decimal(data.vatRate)} %</dt><dd>{decimal(data.vatAmount)} {data.currency}</dd>
   </>}
   <dt><strong>{t.total}</strong></dt><dd><strong>{decimal(data.total)} {data.currency}</strong></dd></dl>
  {!!data.vatBreakdown?.length&&<div>
   <h4>{locale==='sl'?'Razčlenitev DDV':'VAT breakdown'}</h4>
   <dl>{data.vatBreakdown.map(row=><div key={row.code}>
    <dt>{row.rate===null?(locale==='sl'?'Oproščeno':'Exempt'):(locale==='sl'?'DDV':'VAT')+' '+decimal(row.rate)+' %'}</dt>
    <dd>{locale==='sl'?'Osnova':'Net'}: {decimal(row.net)} EUR · {locale==='sl'?'DDV':'VAT'}: {decimal(row.vat)} EUR · {locale==='sl'?'Skupaj':'Gross'}: {decimal(row.gross)} EUR</dd>
   </div>)}</dl>
  </div>}
  {data.notes&&<><h4>{t.notes}</h4><p className="official-review-text">{data.notes}</p></>}
  {(onRehearse||onIssue)&&<form className="official-rehearsal" onSubmit={rehearse} aria-labelledby="official-rehearsal-title">
   <h4 id="official-rehearsal-title">{onIssue?(locale==='sl'?'Izdaja računa':'Invoice issuance'):t.rehearsal}</h4>
   {onIssue?<><p id="official-issue-scope">{locale==='sl'
    ?'MyBiz ne preverja statusa prejemnika e-računov samodejno. Preveri kupca na uradnem seznamu in potrdi samo podprti primer.'
    :'MyBiz does not automatically verify e-invoice recipient status. Check the official list and confirm only the supported case.'} {' '}
    <a href="https://storitve.ujp.gov.si/dostop/seznam-prejemnikov-eracunov/" target="_blank" rel="noopener noreferrer">{locale==='sl'?'Uradni seznam UJP':'Official UJP recipient list'}</a></p>
    <label><input id="official-issue-confirm-route" type="checkbox" checked={ack} disabled={!mayConfirm} onChange={e=>setAck(e.target.checked)}/> {locale==='sl'
      ?'Pregledal sem račun in potrdil, da je kupec poslovni subjekt zunaj obvezne poti strukturiranih e-računov ter da je plačilo z neposrednim nakazilom na TRR.'
      :'I reviewed the invoice and confirmed that the customer is a business outside the mandatory structured e-invoice route and payment is by direct bank transfer.'}</label></>:<>
    <p>{t.rehearsalHint}</p>
    <label><input type="checkbox" checked={ack} disabled={!mayConfirm} onChange={e=>setAck(e.target.checked)}/> {t.acknowledge}</label>
   </>}
   <button type="submit" aria-describedby={onIssue?'official-issue-scope':undefined} disabled={!ack||!mayConfirm}>{onIssue?(locale==='sl'?'Izdaj račun':'Issue invoice'):t.confirm}</button>
   {onSamplePdf&&<button type="button" className="secondary-button" disabled={!mayConfirm} onClick={()=>void samplePdf()}>{t.pdf}</button>}
   {phase!=='idle'&&<p ref={message} tabIndex={isAlert?-1:undefined} role={isAlert?'alert':'status'}>{phase==='confirmed'&&onIssue?(locale==='sl'?'Račun je izdan: ':'Invoice issued: ')+issuedNumber:t[phase]}</p>}
   {issuedNumber&&pdfHref&&<a href={pdfHref} download>{locale==='sl'?'Prenesi PDF':'Download PDF'}</a>}
   {(phase==='stale'||phase==='reloadError')&&<button type="button" className="secondary-button" onClick={()=>void refresh()}>{t.refresh}</button>}
  </form>}
  <button type="button" onClick={onClose}>{issuedNumber?(locale==='sl'?'Zapri':'Close'):t.close}</button>
 </dialog>;
}
