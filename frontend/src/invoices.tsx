import {useEffect,useRef,useState,type FormEvent} from 'react';
import {type Locale} from './i18n';
import {csrf} from './auth';
import {Icon} from './icons';
import {OfficialInvoicePreview,type OfficialSnapshot} from './official-invoice-preview';
import {InvoiceVatSettings} from './invoice-vat';

type Line={key:string;productId:string|null;description:string;unit:string;quantity:string;price:string;discount:string};
type TestIssuance={test_number?:string;issued_on?:string};
type Draft={id:string;testIssuance?:TestIssuance;convertedDraftId?:string|null;savedBuyerName?:string|null;partnerId:string;invoiceDate:string;dueDate:string;serviceDate:string;notes:string;documentDiscount:string;version:number;lines:Line[]};
type Snapshot={buyer:{name:string};seller:{name:string};number:string;issuedOn:string;draftDate:string;
 dueDate:string;serviceDate?:string|null;notes:string;documentDiscount:string;total:string;
 lines:{description:string;unit:string;quantity:string;price:string;discount:string}[]};
type ListRow={id:string;partner_name:string;invoice_date:string;total:string;test_number?:string;converted_draft_id?:string|null};
type Partner={id:string;name:string;active:boolean;country:string;kind:string;payment_days:number};
type Product={id:string;code:string;name:string;description:string;unit_id:string;price_text:string;discount_text:string;active:boolean};
type Unit={id:string;symbol:string};
type Saved={id:string;test_issuance?:TestIssuance;converted_draft_id?:string|null;buyer_name?:string|null;partner_id:string;invoice_date:string;due_date:string;service_date?:string|null;notes:string;document_discount:string;version:number;total:string;lines:{product_id:string|null;description:string;unit:string;quantity:string;price:string;discount:string}[]};
const label = {
 sl:{title:'Osnutki računov',loading:'Nalagam osnutke …',new:'Nov osnutek',date:'Datum računa',due:'Rok plačila',partner:'Kupec',choose:'Izberi kupca',catalog:'Dodaj iz šifranta',manual:'Dodaj ročno postavko',description:'Opis',unit:'Enota',quantity:'Količina',price:'Cena na enoto (EUR)',discount:'Popust (%)',grandDiscount:'Popust na račun (%)',notes:'Opombe',save:'Shrani osnutek',preview:'Predogled',total:'Skupaj (EUR)',remove:'Odstrani',up:'Premakni gor',down:'Premakni dol',noRows:'Ni shranjenih osnutkov.',previous:'Prejšnja stran',next:'Naslednja stran',error:'Osnutka ni bilo mogoče naložiti ali shraniti. Preveri podatke in poskusi znova.',conflict:'Shranjevanje ni uspelo. Osnutek je bil morda spremenjen drugje; odpri ga znova, preden ponoviš spremembe.',notice:'Osnutek brez uradne številke. Produkcijska izdaja, DDV in pošiljanje še niso omogočeni.',saved:'Osnutek je shranjen.',unsaved:'Spremembe niso shranjene. Jih želiš zavreči?',issue:'Izdaj testni račun',issued:'Testni dokument, ni veljaven račun',issueConfirm:'Testna izdaja dodeli testno številko in zaklene osnutek. Želiš nadaljevati?',issuer:'Izdajatelj',downloadPdf:'Prenesi testni PDF',serviceDate:'Datum opravljene storitve',check:'Preveri podatke za izdajo',checkReady:'Podatki osnutka so popolni za preverjani primer.',checkIssues:'Pred izdajo preveri naslednje podatke:',checkGate:'Prava izdaja še ni omogočena.',checkVat:'Status DDV izdajatelja ni potrjen.',checkVatOther:'Ta status DDV še ni podprt.',checkVatDates:'Datum izdaje in datum storitve morata biti v obdobju potrditve.'},
 en:{title:'Invoice drafts',loading:'Loading drafts…',new:'New draft',date:'Invoice date',due:'Due date',partner:'Customer',choose:'Select a customer',catalog:'Add from catalog',manual:'Add manual line',description:'Description',unit:'Unit',quantity:'Quantity',price:'Unit price (EUR)',discount:'Discount (%)',grandDiscount:'Invoice discount (%)',notes:'Notes',save:'Save draft',preview:'Preview',total:'Total (EUR)',remove:'Remove',up:'Move up',down:'Move down',noRows:'No saved drafts.',previous:'Previous page',next:'Next page',error:'Could not load or save the draft. Check the details and try again.',conflict:'Could not save. The draft may have changed elsewhere; reopen it before reapplying your edits.',notice:'Draft without an official number. Production issuance, VAT and sending are not enabled.',saved:'Draft saved.',unsaved:'There are unsaved changes. Discard them?',issue:'Issue a test invoice',issued:'Test document, not a valid invoice',issueConfirm:'Test issuance assigns a test number and locks the draft. Continue?',issuer:'Seller',downloadPdf:'Download test PDF',serviceDate:'Service date',check:'Check invoice readiness',checkReady:'Draft data is complete for the supported case.',checkIssues:'Check these details before issuing:',checkGate:'Live issuance is not enabled.',checkVat:'The seller’s VAT status has not been confirmed.',checkVatOther:'This VAT status is not supported yet.',checkVatDates:'The issue and service dates must be within the attested period.'}
};
const quoteLabels={
 sl:{title:'Ponudbe',loading:'Nalagam ponudbe …',new:'Nova ponudba',date:'Datum ponudbe',due:'Velja do',save:'Shrani ponudbo',saved:'Ponudba je shranjena.',noRows:'Ni shranjenih ponudb.',notice:'Ponudbo lahko pretvoriš v osnutek računa. Nič se ne izda ali pošlje samodejno.',error:'Ponudbe ni bilo mogoče naložiti ali shraniti.',conflict:'Ponudba je bila spremenjena ali pretvorjena. Odpri jo znova.',convert:'Ustvari osnutek računa',converted:'Osnutek računa je ustvarjen.',convertedBadge:'Pretvorjeno',openDraft:'Odpri osnutek računa',grandDiscount:'Popust na ponudbo (%)',pdfPreview:'Predogled PDF-ja',pdfDownload:'Prenesi PDF',notConvertible:'Preveri, ali ponudba velja danes, ima pozitiven znesek in je kupec še aktiven.'},
 en:{title:'Quotes',loading:'Loading quotes…',new:'New quote',date:'Quote date',due:'Valid through',save:'Save quote',saved:'Quote saved.',noRows:'No saved quotes.',notice:'A quote can become an invoice draft. Nothing is issued or sent automatically.',error:'Could not load or save the quote.',conflict:'The quote changed or was converted. Reopen it and try again.',convert:'Create invoice draft',converted:'Invoice draft created.',convertedBadge:'Converted',openDraft:'Open invoice draft',grandDiscount:'Quote discount (%)',pdfPreview:'Preview PDF',pdfDownload:'Download PDF',notConvertible:'Check that the quote is valid today, has a positive total and the customer is still active.'}
};
const readinessLabels:Record<Locale,Record<string,string>>={
 sl:{SELLER_ADDRESS:'Dopolni naziv in poslovni naslov izdajatelja.',SELLER_TAX_NUMBER:'Vnesi 8-mestno davčno številko izdajatelja brez predpone SI.',SELLER_IBAN:'Vnesi veljaven slovenski IBAN izdajatelja.',BUYER_DOMESTIC_ACTIVE:'Izberi aktivnega kupca iz Slovenije.',BUYER_ADDRESS:'Dopolni naziv in naslov kupca.',ISSUE_DATE_NOT_TODAY:'Datum izdaje nastavi na današnji dan.',SERVICE_DATE:'Vnesi datum opravljene storitve.',DUE_DATE:'Rok plačila ne sme biti pred datumom izdaje.',LINES:'Dodaj vsaj eno postavko.',POSITIVE_TOTAL:'Račun mora imeti pozitiven skupni znesek.',TEST_ISSUED:'Ta osnutek je že izdan kot testni račun.'},
 en:{SELLER_ADDRESS:'Complete the seller name and business address.',SELLER_TAX_NUMBER:'Enter the seller’s 8-digit tax number without the SI prefix.',SELLER_IBAN:'Enter a valid Slovenian IBAN for the seller.',BUYER_DOMESTIC_ACTIVE:'Select an active customer in Slovenia.',BUYER_ADDRESS:'Complete the customer name and address.',ISSUE_DATE_NOT_TODAY:'Set the issue date to today.',SERVICE_DATE:'Enter the date the service was performed.',DUE_DATE:'The due date cannot precede the issue date.',LINES:'Add at least one line.',POSITIVE_TOTAL:'The invoice must have a positive total.',TEST_ISSUED:'This draft has already been issued as a test invoice.'}
};
type Readiness={dataComplete:boolean;liveIssuanceEnabled:boolean;errors:string[];activationBlocks:string[]};
const today=()=>new Intl.DateTimeFormat('sv-SE',{timeZone:'Europe/Ljubljana'}).format(new Date());
const dueDate=(input:string,days:number)=>{const d=new Date(input+'T00:00:00Z');d.setUTCDate(d.getUTCDate()+days);return d.toISOString().slice(0,10)};
const line=():Line=>({key:crypto.randomUUID(),productId:null,description:'',unit:'',quantity:'1',price:'0',discount:'0'});
const blank=():Draft=>({id:crypto.randomUUID(),partnerId:'',invoiceDate:today(),dueDate:today(),serviceDate:'',notes:'',documentDiscount:'0',version:0,lines:[line()]});
const tidy=(raw:string)=>String(raw).includes('.')?String(raw).replace(/0+$/,'').replace(/\.$/,''):String(raw);
const fromSaved=(x:Saved):Draft=>({id:x.id,testIssuance:x.test_issuance,convertedDraftId:x.converted_draft_id,savedBuyerName:x.buyer_name,partnerId:x.partner_id,invoiceDate:x.invoice_date,dueDate:x.due_date,serviceDate:x.service_date??'',notes:x.notes,documentDiscount:tidy(x.document_discount),version:x.version,lines:x.lines.map(l=>({...l,productId:l.product_id,key:crypto.randomUUID(),quantity:tidy(l.quantity),price:tidy(l.price),discount:tidy(l.discount)}))});
function fixed(input:string,scale:number):bigint {
 const [whole,fraction='']=input.split('.');
 if(!/^\d+$/.test(whole)||!/^[0-9]*$/.test(fraction)||fraction.length>scale)throw Error('decimal');
 return BigInt(whole+fraction.padEnd(scale,'0'));
}
const halfUp=(n:bigint,d:bigint)=>(n+d/2n)/d;
const discountFactor=(n:string)=>{const pct=fixed(n,2);if(pct>10000n)throw Error('discount');return 10000n-pct};
const lineCents=(l:Line)=>halfUp(fixed(l.quantity,4)*fixed(l.price,4)*discountFactor(l.discount),10000000000n);
const centsText=(c:bigint)=>String(c/100n)+'.'+String(c%100n).padStart(2,'0');
const lineAmount=(l:Line)=>{try{return centsText(lineCents(l))}catch{return '–'}};
const money=(value:string,locale:Locale)=>{
 if(!/^\d+\.\d{2}$/.test(value))return '–';
 const [whole,fraction]=value.split('.');
 const groups=whole.replace(/\B(?=(\d{3})+(?!\d))/g,locale==='sl'?'.':',');
 return locale==='sl'?groups+','+fraction+' €':'€'+groups+'.'+fraction;
};
const shortDate=(value:string,locale:Locale)=>{
 if(!/^\d{4}-\d{2}-\d{2}$/.test(value))return '–';
 const date=new Date(value+'T00:00:00Z');
 return Number.isNaN(date.getTime())?'–':new Intl.DateTimeFormat(locale==='sl'?'sl-SI':'en-GB',{day:'numeric',month:'short',year:'numeric',timeZone:'UTC'}).format(date);
};
const designLabels={
 sl:{sales:'PRODAJA',documents:'Shranjeni dokumenti',details:'Podatki dokumenta',quoteDetails:'Podatki ponudbe',items:'Postavke',summary:'Znesek ponudbe',manualTag:'Ročno',catalogTag:'Iz šifranta',working:'Shranjujem …',unsaved:'Neshranjeno',stored:'Shranjeno',empty:'Izberi shranjeni dokument ali ustvari novega.',quoteEmpty:'Tvoja prva ponudba se začne tukaj.',quoteEmptyHint:'Dodaj kupca, postavke in datum veljavnosti.',lineHint:'Ročne postavke ali storitve in izdelki iz šifranta.',draftHint:'Uredi kupca, datum in veljavnost.',selectCatalog:'Izberi iz šifranta',footerHint:'Brez samodejne izdaje ali pošiljanja.',itemCount:'Postavke',detailsHint:'Uredi podatke za ta dokument.'},
 en:{sales:'SALES',documents:'Saved documents',details:'Document details',quoteDetails:'Quote details',items:'Line items',summary:'Quote total',manualTag:'Manual',catalogTag:'From catalog',working:'Saving…',unsaved:'Unsaved',stored:'Saved',empty:'Choose a saved document or create one.',quoteEmpty:'Your first quote starts here.',quoteEmptyHint:'Add a customer, lines and an expiration date.',lineHint:'Add manual lines or services and products from the catalog.',draftHint:'Set the customer, date and expiration.',selectCatalog:'Select from catalog',footerHint:'Nothing is issued or sent automatically.',itemCount:'Line items',detailsHint:'Edit the details for this document.'}
};
function total(d:Draft): string {
 try {
  const subtotal=d.lines.reduce((a,l)=>a+lineCents(l),0n);
  return centsText(halfUp(subtotal*discountFactor(d.documentDiscount),10000n));
 } catch {return '–'}
}
export function Invoices({org,locale,canWrite,quote=false}:{org:string;locale:Locale;canWrite:boolean;quote?:boolean}){
 const qt=quoteLabels[locale], t=quote?{...label[locale],...qt}:label[locale];
 const base='/api/v1/organizations/'+org, sectionId=quote?'quotes':'invoice-drafts', path='/'+sectionId;
 const handledHash=useRef('');
 const [rows,setRows]=useState<ListRow[]>([]),[partners,setPartners]=useState<Partner[]>([]),[products,setProducts]=useState<Product[]>([]),[units,setUnits]=useState<Unit[]>([]);
 const officialTrigger=useRef<HTMLButtonElement>(null);
 const [official,setOfficial]=useState<OfficialSnapshot|null>(null);
 const [readiness,setReadiness]=useState<Readiness|null>(null);
 const [canIssue,setCanIssue]=useState(false),[snapshot,setSnapshot]=useState<Snapshot|null>(null);
 const [page,setPage]=useState(0),[draft,setDraft]=useState<Draft|null>(null),[busy,setBusy]=useState(false),[loading,setLoading]=useState(true),[preview,setPreview]=useState(false),[dirty,setDirty]=useState(false),[notice,setNotice]=useState<'saved'|'conflict'|'error'|'notConvertible'|null>(null);
 async function api<T>(url:string,options:RequestInit={}):Promise<T>{
  const r=await fetch(base+url,{cache:'no-store',...options});if(!r.ok)throw Error(String(r.status));return r.json();
 }
 useEffect(()=>{let active=true;
  Promise.all([api<Partner[]>('/partners'),api<Product[]>('/products'),api<Unit[]>('/units'),quote?Promise.resolve({testIssuance:false}):api<{testIssuance:boolean}>('/invoice-drafts/capabilities')]).then(([a,b,c,d])=>{if(active){setPartners(a);setProducts(b);setUnits(c);setCanIssue(d.testIssuance)}}).catch(()=>{if(active)setNotice('error')});
  return()=>{active=false};
 },[org,quote]);
 useEffect(()=>{let active=true;setLoading(true);
  api<ListRow[]>(path+'?page='+page).then(x=>{if(active)setRows(x)}).catch(()=>{if(active){setRows([]);setNotice('error')}}).finally(()=>{if(active)setLoading(false)});
  return()=>{active=false};
 },[org,page,path]);
 function change(p:Partial<Draft>){setDraft(d=>d?{...d,...p}:d);setDirty(true);setReadiness(null);setOfficial(null);setNotice(null)}
 function replace(d:Draft){setDraft(d);setSnapshot(null);setReadiness(null);setOfficial(null);setPreview(false);setDirty(false);setNotice(null)}
 const canReplace=()=>!dirty||window.confirm(t.unsaved);
 function clearInvoiceLink(){
  if(!quote&&location.hash.startsWith('#invoice-drafts/')){
   handledHash.current='';history.replaceState(null,'','#invoice-drafts');
  }
 }
 async function open(id:string,followLink=false){
  if(!canReplace()){
   if(followLink)history.replaceState(null,'','#invoice-drafts');
   return;
  }
  if(!followLink)clearInvoiceLink();
  setBusy(true);try{
   const next=fromSaved(await api<Saved>(path+'/'+id));
   replace(next);
   if(next.testIssuance?.test_number)setSnapshot(await api<Snapshot>('/invoice-drafts/'+id+'/test-issuance'));
   if(!canWrite||next.testIssuance?.test_number||next.convertedDraftId)setPreview(true);
   if(followLink){
    if(page===0)setRows(await api<ListRow[]>(path+'?page=0'));else setPage(0);
    requestAnimationFrame(()=>document.getElementById(sectionId)?.scrollIntoView());
   }
  }catch{setNotice('error')}finally{setBusy(false)}
 }
 useEffect(()=>{
  if(quote)return;
  function follow(){
   const hash=location.hash;
   const match=/^#invoice-drafts\/([0-9a-f]{8}-(?:[0-9a-f]{4}-){3}[0-9a-f]{12})$/i.exec(hash);
   if(!match){handledHash.current='';return}
   if(busy||handledHash.current===hash)return;
   handledHash.current=hash;
   void open(match[1],true);
  }
  window.addEventListener('hashchange',follow);follow();
  return()=>window.removeEventListener('hashchange',follow);
 },[org,quote,busy,dirty,page]);
 async function save(e:FormEvent){
  e.preventDefault();if(!draft||busy)return;
  setBusy(true);setNotice(null);
  try{
   const token=await csrf();
   const payload={...draft,serviceDate:draft.serviceDate||null,lines:draft.lines.map(({key,...rest})=>rest)};
   const saved=await api<Saved>(path+'/'+draft.id,{method:'PUT',headers:{'Content-Type':'application/json',[token.headerName]:token.token},body:JSON.stringify(payload)});
   setDraft(fromSaved(saved));setDirty(false);setNotice('saved');
   if(page===0)setRows(await api<ListRow[]>(path+'?page=0'));else setPage(0);
  }catch(e){setNotice(e instanceof Error&&e.message==='409'?'conflict':'error')}finally{setBusy(false)}
 }
 async function convertQuote(){
  if(!quote||!draft||!draft.version||dirty||busy||draft.convertedDraftId)return;
  setBusy(true);setNotice(null);
  try{
   const token=await csrf();
   const result=await api<{draft_id:string}>(path+'/'+draft.id+'/convert',{method:'POST',
    headers:{'Content-Type':'application/json',[token.headerName]:token.token},body:JSON.stringify({version:draft.version})});
   setDraft({...draft,convertedDraftId:result.draft_id});setPreview(true);
   setRows(previous=>previous.map(row=>row.id===draft.id?{...row,converted_draft_id:result.draft_id}:row));
  }catch(e){setNotice(e instanceof Error&&e.message==='409'?'conflict':e instanceof Error&&e.message==='422'?'notConvertible':'error')}
  finally{setBusy(false)}
 }
 async function checkReadiness(){
  if(!draft||!draft.version||busy||dirty)return;
  setBusy(true);setNotice(null);setReadiness(null);
  try{setReadiness(await api<Readiness>('/invoice-drafts/'+draft.id+'/issue-readiness'))}
  catch{setNotice('error')}finally{setBusy(false)}
 }
 async function openOfficialPreview(){
  if(!draft||!draft.version||busy||dirty)return;
  setBusy(true);setNotice(null);setReadiness(null);
  try{
   setOfficial(await api<OfficialSnapshot>('/invoice-drafts/'+draft.id+'/official-preview?version='+draft.version));
  }catch(e){
   if(e instanceof Error&&e.message==='409'){
    try{const state=await api<Readiness>('/invoice-drafts/'+draft.id+'/issue-readiness');setReadiness(state);
     if(state.dataComplete&&state.activationBlocks.every(code=>!code.startsWith('VAT_STATUS_')))setNotice('conflict');
    }catch{setNotice('error')}
   }else setNotice('error');
  }finally{setBusy(false)}
 }
 async function rehearseReview(fingerprint:string){
  if(!draft||!canIssue)throw Error('404');
  const token=await csrf();
  const result=await api<{mode:string;confirmed:boolean;issued:boolean}>('/invoice-drafts/'+draft.id+'/official-preview/rehearsal',{
   method:'POST',headers:{'Content-Type':'application/json',[token.headerName]:token.token},
   body:JSON.stringify({version:draft.version,reviewFingerprint:fingerprint,acknowledged:true})
  });
  if(result.mode!=='REHEARSAL'||!result.confirmed||result.issued!==false)throw Error('invalid response');
 }
 async function issueTest(){
  if(!draft||!canIssue||busy||dirty||!window.confirm(t.issueConfirm))return;
  setBusy(true);setNotice(null);
  try{
   const token=await csrf();
   const result=await api<TestIssuance>('/invoice-drafts/'+draft.id+'/issue-test',{method:'POST',
    headers:{'Content-Type':'application/json',[token.headerName]:token.token},body:JSON.stringify({version:draft.version})});
   setDraft({...draft,testIssuance:result});setReadiness(null);setPreview(true);
   setRows(previous=>previous.map(row=>row.id===draft.id?{...row,test_number:result.test_number}:row));
   setSnapshot(await api<Snapshot>('/invoice-drafts/'+draft.id+'/test-issuance'));
  }catch(e){setNotice(e instanceof Error&&e.message==='409'?'conflict':'error')}finally{setBusy(false)}
 }
 const customers=partners.filter(p=>p.country==='SI'&&p.kind!=='SUPPLIER'&&(p.active||p.id===draft?.partnerId));
 function move(i:number,by:number){if(!draft)return;const next=[...draft.lines];[next[i],next[i+by]]=[next[i+by],next[i]];change({lines:next})}
 const numeric=(text:string,value:string,set:(v:string)=>void,maxDecimals:number,min=0,max?:number)=><label>{text}<input type="number" required min={min} max={max} step={10**-maxDecimals} value={value} onChange={e=>set(e.target.value)}/></label>;
 const quotePdf=quote&&draft&&draft.version>0&&!dirty?base+path+'/'+draft.id+'/pdf?version='+draft.version+'&locale='+locale:null;
 const ui=designLabels[locale], formId=sectionId+'-editor';
 const editable=!!(draft&&canWrite&&!draft.testIssuance?.test_number&&!draft.convertedDraftId);
 const buyer=draft&&(snapshot?.buyer.name??(quote&&!dirty?draft.savedBuyerName:null)??partners.find(p=>p.id===draft.partnerId)?.name);
 const startNew=()=>{if(canReplace()){
  clearInvoiceLink();const initial=blank();replace(quote?{...initial,dueDate:dueDate(initial.invoiceDate,30)}:initial);
 }};
 const newButton=canWrite&&<button className="primary-button" type="button" disabled={busy} onClick={startNew}><Icon name="plus"/>{t.new}</button>;
 return <section id={sectionId} className="sales-workspace" aria-labelledby={sectionId+'-heading'}>
  <header className="sales-hero">
   <div><span className="eyebrow">{ui.sales}</span><h1 id={sectionId+'-heading'}>{t.title}</h1>
   <p>{quote?(locale==='sl'?'Pripravi ponudbo, izvozi PDF in po potrebi ustvari osnutek računa.':'Prepare a quote, export a PDF and create an invoice draft when needed.'):t.notice}</p></div>
   {newButton}
  </header>
  {!quote&&<div className="vat-card"><InvoiceVatSettings base={base} locale={locale} canWrite={canWrite} onSaved={()=>{setReadiness(null);setOfficial(null)}}/></div>}
  {notice&&<p className={notice==='saved'?'feedback success':'feedback error'} role={notice==='saved'?'status':'alert'}>{notice==='notConvertible'?qt.notConvertible:t[notice]}</p>}
  {loading?<p className="loading" role="status">{t.loading}</p>:rows.length>0&&<div className="saved-documents">
   <h2>{ui.documents}</h2><ul className="document-list">{rows.map(r=><li key={r.id}>
    <button className={draft?.id===r.id?'document-row selected':'document-row'} aria-pressed={draft?.id===r.id} data-document-id={r.id} type="button" disabled={busy} onClick={()=>void open(r.id)}>
     <span className="document-icon"><Icon name={quote?'quote':'invoice'} size={19}/></span>
     <span className="document-identity"><strong>{r.partner_name}</strong><small>{r.test_number&&r.test_number+' · '}<time dateTime={r.invoice_date}>{shortDate(r.invoice_date,locale)}</time></small></span>
     <span className="document-value"><strong>{money(r.total,locale)}</strong><small>{r.converted_draft_id?qt.convertedBadge:r.test_number?t.issued:ui.stored}</small></span>
     <Icon name="arrow" size={16}/>
    </button>
   </li>)}</ul>
   {(page>0||rows.length===25)&&<div className="document-pagination">{page>0&&<button className="secondary-button" type="button" disabled={loading} onClick={()=>setPage(page-1)}>{t.previous}</button>} {rows.length===25&&<button className="secondary-button" type="button" disabled={loading} onClick={()=>setPage(page+1)}>{t.next}</button>}</div>}
  </div>}
  {!draft&&!loading&&<div className="document-empty">
   <span className="empty-icon"><Icon name={quote?'quote':'invoice'} size={28}/></span>
   <div><h2>{quote&&!rows.length?ui.quoteEmpty:ui.empty}</h2>{quote&&!rows.length&&<p>{ui.quoteEmptyHint}</p>}</div>
  </div>}
  {draft&&<div className="document-workbench">
   <div className="document-editor">
    {editable&&<form id={formId} onSubmit={save} className="invoice-form"><fieldset disabled={busy} className="document-fields">
     <div className="paper-card"><header className="paper-heading"><div><h2>{quote?ui.quoteDetails:ui.details}</h2><p>{quote?ui.draftHint:ui.detailsHint}</p></div><span className="pill">{draft.version===0||dirty?ui.unsaved:ui.stored}</span></header>
      <div className="document-details">
       <label>{t.partner}<select required value={draft.partnerId} onChange={e=>{const p=customers.find(q=>q.id===e.target.value);change({partnerId:e.target.value,dueDate:!quote&&p?dueDate(draft.invoiceDate,p.payment_days):draft.dueDate})}}><option value="">{t.choose}</option>{customers.map(p=><option value={p.id} key={p.id}>{p.name}</option>)}</select></label>
       <label>{t.date}<span className="date-control"><span aria-hidden="true">{shortDate(draft.invoiceDate,locale)}</span><input lang={locale==='sl'?'sl-SI':'en-GB'} type="date" required min="1900-01-01" max="9999-12-31" value={draft.invoiceDate} onChange={e=>{const date=e.target.value;if(date&&/^\d{4}-\d{2}-\d{2}$/.test(date))change({invoiceDate:date,dueDate:quote?(draft.dueDate>=date?draft.dueDate:dueDate(date,30)):dueDate(date,customers.find(p=>p.id===draft.partnerId)?.payment_days??0)})}}/></span></label>
       <label>{t.due}<span className="date-control"><span aria-hidden="true">{shortDate(draft.dueDate,locale)}</span><input lang={locale==='sl'?'sl-SI':'en-GB'} type="date" required min={draft.invoiceDate} max="9999-12-31" value={draft.dueDate} onChange={e=>change({dueDate:e.target.value})}/></span></label>
       {!quote&&<label>{t.serviceDate}<span className="date-control"><span aria-hidden="true">{shortDate(draft.serviceDate,locale)}</span><input lang={locale==='sl'?'sl-SI':'en-GB'} type="date" min="1900-01-01" max={draft.invoiceDate} value={draft.serviceDate} onChange={e=>change({serviceDate:e.target.value})}/></span></label>}
      </div>
     </div>
     <div className="paper-card document-items"><header className="paper-heading"><div><h2>{ui.items}<span className="count-pill">{draft.lines.length}</span></h2><p>{ui.lineHint}</p></div></header>
      <div className="line-list">{draft.lines.map((l,i)=>{const update=(p:Partial<Line>)=>change({lines:draft.lines.map((x,j)=>j===i?{...x,...p}:x)});return <fieldset key={l.key} className="line-card">
       <legend className="sr-only">{ui.items} {i+1}</legend>
       <div className="line-meta"><span className="line-number">{String(i+1).padStart(2,'0')}</span><span className="line-source">{l.productId?ui.catalogTag:ui.manualTag}</span><strong>{money(lineAmount(l),locale)}</strong>
        <div className="line-actions">
         <button className="icon-button" type="button" aria-label={t.up} title={t.up} disabled={i===0} onClick={()=>move(i,-1)}><Icon name="up" size={17}/></button>
         <button className="icon-button" type="button" aria-label={t.down} title={t.down} disabled={i===draft.lines.length-1} onClick={()=>move(i,1)}><Icon name="down" size={17}/></button>
         <button className="icon-button delete" type="button" aria-label={t.remove} title={t.remove} disabled={draft.lines.length===1} onClick={()=>change({lines:draft.lines.filter((_,j)=>j!==i)})}><Icon name="remove" size={16}/></button>
        </div>
       </div>
       <label className="line-description"><span>{t.description}</span><textarea rows={2} required maxLength={10000} value={l.description} onChange={e=>update({description:e.target.value})}/></label>
       <div className="line-grid">
        {numeric(t.quantity,l.quantity,quantity=>update({quantity}),4,0.0001,99999999.9999)}
        <label>{t.unit}<input required maxLength={20} value={l.unit} onChange={e=>update({unit:e.target.value})}/></label>
        {numeric(t.price,l.price,price=>update({price}),4,0,999999999999.9999)}
        {numeric(t.discount,l.discount,discount=>update({discount}),2,0,100)}
       </div>
      </fieldset>})}</div>
      <div className="line-add">
       <button className="secondary-button" type="button" onClick={()=>change({lines:[...draft.lines,line()]})}><Icon name="plus" size={17}/>{t.manual}</button>
       <label><span className="sr-only">{t.catalog}</span><select value="" onChange={e=>{const p=products.find(x=>x.id===e.target.value);if(p)change({lines:[...draft.lines,{...line(),productId:p.id,description:(p.name+(p.description?'\n'+p.description:'')).slice(0,10000),unit:units.find(u=>u.id===p.unit_id)?.symbol??'',price:tidy(p.price_text),discount:tidy(p.discount_text)}]})}}><option value="">{ui.selectCatalog}</option>{products.filter(p=>p.active).map(p=><option key={p.id} value={p.id}>{p.code} · {p.name}</option>)}</select></label>
      </div>
     </div>
     <div className="paper-card document-notes"><header className="paper-heading"><h2>{t.notes}</h2></header>
      {numeric(t.grandDiscount,draft.documentDiscount,documentDiscount=>change({documentDiscount}),2,0,100)}
      <label>{t.notes}<textarea rows={3} maxLength={10000} value={draft.notes} onChange={e=>change({notes:e.target.value})}/></label>
     </div>
    </fieldset></form>}
    {draft.testIssuance?.test_number&&<div className="paper-card issued-status"><p><strong>{t.issued}</strong></p><p>{draft.testIssuance.test_number} · {shortDate(draft.testIssuance.issued_on??'',locale)}</p></div>}
    {draft.convertedDraftId&&<div className="paper-card issued-status" role="status"><Icon name="check"/><p>{qt.converted} <a href={'#invoice-drafts/'+draft.convertedDraftId}>{qt.openDraft}</a></p></div>}
    {preview&&<div className="paper-card invoice-preview"><header className="paper-heading"><h2>{t.preview}</h2><Icon name="preview"/></header>
     {snapshot&&<p>{t.issuer}: <strong>{snapshot.seller.name}</strong></p>}
     <div className="preview-meta"><strong>{buyer??t.choose}</strong><span>{shortDate(snapshot?.draftDate??draft.invoiceDate,locale)} → {shortDate(snapshot?.dueDate??draft.dueDate,locale)}</span></div>
     {(snapshot?snapshot.serviceDate:draft.serviceDate)&&<p>{t.serviceDate}: {shortDate((snapshot?snapshot.serviceDate:draft.serviceDate)??'',locale)}</p>}
     <ol className="preview-lines">{(snapshot?.lines??draft.lines).map((l,i)=><li key={i}><strong>{l.description}</strong><span>{tidy(l.quantity)} {l.unit} × {tidy(l.price)} EUR · {tidy(l.discount)} %</span></li>)}</ol>
     <div className="preview-total"><span>{t.grandDiscount}: {tidy(snapshot?.documentDiscount??draft.documentDiscount)} %</span><strong>{money(snapshot?.total??total(draft),locale)}</strong></div>
     {(snapshot?.notes??draft.notes)&&<p className="preview-note">{snapshot?.notes??draft.notes}</p>}
    </div>}
   </div>
   <div className="document-rail">
    <div className="total-summary" aria-live="polite">
     <span className="eyebrow">{quote?ui.summary:t.total}</span>
     <strong className="summary-money">{money(snapshot?.total??total(draft),locale)}</strong>
     <dl><div><dt>{t.partner}</dt><dd>{buyer??'–'}</dd></div><div><dt>{t.due}</dt><dd>{shortDate(snapshot?.dueDate??draft.dueDate,locale)}</dd></div><div><dt>{ui.itemCount}</dt><dd>{(snapshot?.lines??draft.lines).length}</dd></div></dl>
    </div>
    <div className="document-actions">
     {editable&&<button className="primary-button" type="submit" form={formId} disabled={busy}><Icon name="check"/>{busy?ui.working:t.save}</button>}
     <button className="secondary-button" type="button" aria-expanded={preview} onClick={()=>setPreview(!preview)}><Icon name="preview"/>{t.preview}</button>
     {quotePdf&&<div className="quote-pdf-actions">
      <a href={quotePdf} target="_blank" rel="noopener"><Icon name="preview" size={17}/>{qt.pdfPreview}</a>
      <a href={quotePdf+'&download=true'} download><Icon name="download" size={17}/>{qt.pdfDownload}</a>
     </div>}
     {quote&&editable&&draft.version>0&&!dirty&&<button className="secondary-button convert-action" type="button" disabled={busy} onClick={()=>void convertQuote()}><Icon name="arrow"/>{qt.convert}</button>}
     {!quote&&editable&&draft.version>0&&!dirty&&<>
      <button className="secondary-button" type="button" disabled={busy} onClick={()=>void checkReadiness()}>{t.check}</button>
      <button className="secondary-button" ref={officialTrigger} type="button" aria-haspopup="dialog" disabled={busy} onClick={()=>void openOfficialPreview()}>{locale==='sl'?'Končni predogled':'Final review'}</button>
      {canIssue&&<button className="secondary-button" type="button" disabled={busy} onClick={()=>void issueTest()}>{t.issue}</button>}
     </>}
     {snapshot&&<a className="secondary-button" download href={base+'/invoice-drafts/'+draft.id+'/test-issuance/pdf?locale='+locale}><Icon name="download"/>{t.downloadPdf}</a>}
     <small>{ui.footerHint}</small>
    </div>
   </div>
  </div>}
  {readiness&&<div className="paper-card feedback" role="status">
   <p><strong>{readiness.dataComplete?t.checkReady:t.checkIssues}</strong></p>
   {readiness.errors.length>0&&<ul>{readiness.errors.map(code=><li key={code}>{readinessLabels[locale][code]??code}</li>)}</ul>}
   {!readiness.liveIssuanceEnabled&&<p>{t.checkGate} {readiness.activationBlocks.includes('VAT_STATUS_UNVERIFIED')&&t.checkVat}{readiness.activationBlocks.includes('VAT_STATUS_UNSUPPORTED')&&t.checkVatOther}{readiness.activationBlocks.includes('VAT_STATUS_OUTSIDE_PERIOD')&&t.checkVatDates}</p>}
  </div>}
  {official&&<OfficialInvoicePreview data={official} locale={locale} onRehearse={canIssue?rehearseReview:undefined} onClose={()=>{setOfficial(null);requestAnimationFrame(()=>officialTrigger.current?.focus())}}/>}
 </section>;
}
