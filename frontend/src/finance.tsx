import {useConfirm} from './confirmation-dialog';
import {useEffect,useRef,useState,type FormEvent} from 'react';
import {csrf} from './auth';
import {Icon} from './icons';
import {recordFullPayment} from './invoice-payment';
import {type Locale} from './i18n';

type Mode='OFFICIAL'|'TEST';
type Receivable={invoice_id:string;partner_id:string;reference:string;issued_on:string;due_on:string;buyer:string;invoice_total:string;paid_total:string;open_total:string;credited_total:string;overpaid_total:string;payment_status:'UNPAID'|'PARTIAL'|'PAID'|'CREDITED';overdue:boolean};
type Partner={id:string;name:string;kind:string};
type Allocation={invoiceId:string;amount:string};
type Receipt={id:string;source_mode:Mode;partner_id:string;payer_label:string;paid_on:string;amount:string;note:string;
 voided_at:string|null;void_reason:string|null;allocated_total:string;unallocated_total:string;
 allocations?:{invoice_id:string;reference:string;amount:string;request_id:string}[]};
type Editor={id:string;partnerId:string;paidOn:string;amount:string;note:string;allocations:Allocation[];receiptId?:string};

const copy={
 sl:{title:'Finance',intro:'Evidentiraj že prejeta nakazila in spremljaj odprte zneske na računih.',official:'Pravi računi',test:'Testni računi',testNote:'Samo testni podatki. Ne vplivajo na pravo evidenco.',receivables:'Terjatve',receipts:'Prejeta plačila',record:'Zabeleži prejeto plačilo',quick:'Potrdi plačilo',editPayment:'Uredi plačilo',quickHint:'Evidentira odprti znesek z današnjim datumom.',quickConflict:'Stanje računa ali datum se je spremenil. Preveri osvežene podatke.',none:'Ni terjatev za prikaz.',noReceipts:'Ni evidentiranih plačil.',onlyOpen:'Samo odprte terjatve',open:'Odprto',paid:'Plačano',partial:'Delno plačano',unpaid:'Neplačano',overdue:'Zapadlo',due:'Rok plačila',buyer:'Kupec',selectBuyer:'Izberi kupca',paidOn:'Datum prejema',amount:'Prejeti znesek (EUR)',note:'Sklic ali opomba',optional:'Neobvezno',matches:'Razporedi na račune',add:'Dodaj razporeditev',invoice:'Račun',selectInvoice:'Izberi odprt račun',applyAmount:'Razporedi (EUR)',remove:'Odstrani',noneForBuyer:'Za kupca ni primernih odprtih računov.',unallocated:'Nerazporejeno',allocated:'Razporejeno',save:'Shrani prejeto plačilo',saveMatch:'Shrani razporeditev',cancel:'Prekliči',saved:'Plačilo je evidentirano.',matched:'Znesek je razporejen.',error:'Podatkov ni bilo mogoče naložiti ali shraniti.',conflict:'Znesek presega odprto terjatev ali nerazporejeno stanje. Osveži podatke in preveri znesek.',invalid:'Preveri datum, kupca in zneske. Razporeditve ne smejo preseči prejetega zneska.',newMatch:'Razporedi preostanek',void:'Razveljavi vnos',voidReason:'Razlog razveljavitve',voided:'Vnos je razveljavljen.',confirmVoid:'Potrdi razveljavitev vnosa',voidHint:'Razveljavitev vrne odprti znesek na račun. Ne vrača denarja.',localOnly:'Samo evidenca. MyBiz ne izvede nakazila.',next:'Naslednja stran',prev:'Prejšnja stran',discard:'Želiš zavreči neshranjene spremembe?',loading:'Nalagam …',reversed:'Razveljavljeno'},
 en:{title:'Finance',intro:'Record bank transfers you have already received and track outstanding invoices.',official:'Booked invoices',test:'Test invoices',testNote:'Test data only. It does not affect the official records.',receivables:'Receivables',receipts:'Payments received',record:'Record a receipt',quick:'Confirm payment',editPayment:'Edit payment',quickHint:'Records the outstanding amount received today.',quickConflict:'The balance or date changed. Check the refreshed details.',none:'No receivables to show.',noReceipts:'No receipts recorded.',onlyOpen:'Outstanding only',open:'Outstanding',paid:'Paid',partial:'Partially paid',unpaid:'Unpaid',overdue:'Overdue',due:'Due date',buyer:'Customer',selectBuyer:'Select a customer',paidOn:'Date received',amount:'Amount received (EUR)',note:'Reference or note',optional:'Optional',matches:'Allocate to invoices',add:'Add allocation',invoice:'Invoice',selectInvoice:'Select an outstanding invoice',applyAmount:'Allocate (EUR)',remove:'Remove',noneForBuyer:'No eligible outstanding invoices for this customer.',unallocated:'Unallocated',allocated:'Allocated',save:'Save receipt',saveMatch:'Save allocation',cancel:'Cancel',saved:'Receipt recorded.',matched:'Amount allocated.',error:'Could not load or save the records.',conflict:'The amount exceeds the invoice balance or unallocated receipt. Refresh and check the amount.',invalid:'Check the customer, date and amounts. Allocations cannot exceed the amount received.',newMatch:'Allocate remainder',void:'Void entry',voidReason:'Reason for voiding',voided:'Receipt voided.',confirmVoid:'Confirm void',voidHint:'Voiding reopens invoice balances. It does not refund money.',localOnly:'Record only. MyBiz does not send money.',next:'Next page',prev:'Previous page',discard:'Discard your unsaved changes?',loading:'Loading…',reversed:'Voided'}
};

const today=()=>new Intl.DateTimeFormat('sv-SE',{timeZone:'Europe/Ljubljana'}).format(new Date());
function cents(value:string):bigint|null{
 const match=/^(\d+)(?:[.,](\d{0,2}))?$/.exec(value.trim());
 if(!match||match[1].length>22)return null;
 return BigInt(match[1])*100n+BigInt((match[2]??'').padEnd(2,'0'));
}
const wire=(n:bigint)=>String(n/100n)+'.'+String(n%100n).padStart(2,'0');
function money(value:string|bigint|null,locale:Locale){
 const n=typeof value==='string'?cents(value):value;if(n===null)return '–';
 const [whole,fraction]=wire(n).split('.');
 const grouped=whole.replace(/\B(?=(\d{3})+(?!\d))/g,locale==='sl'?'.':',');
 return locale==='sl'?grouped+','+fraction+' €':'€'+grouped+'.'+fraction;
}
function date(value:string,locale:Locale){
 const d=new Date(value+'T00:00:00Z');
 return Number.isNaN(d.getTime())?'–':new Intl.DateTimeFormat(locale==='sl'?'sl-SI':'en-GB',{timeZone:'UTC',dateStyle:'medium'}).format(d);
}

export function Finance({org,locale,canWrite,active}:{org:string;locale:Locale;canWrite:boolean;active:boolean}){
 const ask=useConfirm();
 const t=copy[locale],apiRoot='/api/v1/organizations/'+org;
 const handledHash=useRef('');
 const quickLock=useRef(false),quickPending=useRef<{key:string;id:string}|null>(null);
 const [mode,setMode]=useState<Mode>('OFFICIAL'),[test,setTest]=useState(false),[partners,setPartners]=useState<Partner[]>([]);
 const [invoiceRows,setInvoiceRows]=useState<Receivable[]>([]),[paymentRows,setPaymentRows]=useState<Receipt[]>([]);
 const [invoicePage,setInvoicePage]=useState(0),[paymentPage,setPaymentPage]=useState(0),[openOnly,setOpenOnly]=useState(true),[loading,setLoading]=useState(true);
 const [selected,setSelected]=useState<Receipt|null>(null),[editor,setEditor]=useState<Editor|null>(null),[dirty,setDirty]=useState(false);
 const [choices,setChoices]=useState<Receivable[]>([]),[knownChoices,setKnownChoices]=useState<Receivable[]>([]),[choicePage,setChoicePage]=useState(0),[busy,setBusy]=useState(false);
 const [voidReason,setVoidReason]=useState('');
 const [notice,setNotice]=useState<'saved'|'matched'|'voided'|'error'|'conflict'|'quickConflict'|'invalid'|null>(null);
 async function api<T>(url:string,options:RequestInit={}):Promise<T>{
  const r=await fetch(apiRoot+url,{cache:'no-store',...options});if(!r.ok)throw Error(String(r.status));return r.json();
 }
 function query(){return '?mode='+mode}
 async function fetchLists(){
  return Promise.all([api<Receivable[]>('/finance/receivables'+query()+'&openOnly='+openOnly+'&page='+invoicePage),
   api<Receipt[]>('/finance/receipts'+query()+'&page='+paymentPage)]);
 }
 async function put<T>(url:string,body:unknown){
  const token=await csrf();return api<T>(url,{method:'PUT',headers:{'Content-Type':'application/json',[token.headerName]:token.token},body:JSON.stringify(body)});
 }
 useEffect(()=>{if(!active)return;let live=true;Promise.all([api<{testSources:boolean}>('/finance/capabilities'),api<Partner[]>('/partners')])
  .then(([a,b])=>{if(live){setTest(a.testSources);setPartners(b)}}).catch(()=>{if(live)setNotice('error')});
  return()=>{live=false};
 },[org,active]);
 useEffect(()=>{if(!active)return;let live=true;setLoading(true);
  fetchLists().then(([i,p])=>{if(live){setInvoiceRows(i);setPaymentRows(p)}}).catch(()=>{if(live)setNotice('error')}).finally(()=>{if(live)setLoading(false)});
  return()=>{live=false};
 },[org,mode,invoicePage,paymentPage,openOnly,active]);
 useEffect(()=>{let live=true;
  if(!editor?.partnerId){setChoices([]);return}
  api<Receivable[]>('/finance/receivables'+query()+'&openOnly=true&partnerId='+editor.partnerId+'&page='+choicePage)
   .then(x=>{if(live){setChoices(x);setKnownChoices(previous=>[...previous.filter(a=>!x.some(b=>a.invoice_id===b.invoice_id)),...x])}}).catch(()=>{if(live)setNotice('error')});
  return()=>{live=false};
 },[org,mode,editor?.partnerId,choicePage]);
 async function canLeave(){return !dirty||await ask(t.discard,'discard')}
 async function switchMode(next:Mode){
  if(mode===next||busy||!await canLeave())return;
  setMode(next);setInvoicePage(0);setPaymentPage(0);setInvoiceRows([]);setPaymentRows([]);
  setSelected(null);setEditor(null);setDirty(false);setNotice(null);setVoidReason('');
 }
 function edit(p:Partial<Editor>){setEditor(x=>x?{...x,...p}:x);setDirty(true);setNotice(null)}
 async function start(row?:Receivable){
  if(busy||!await canLeave())return;
  setSelected(null);setChoicePage(0);setChoices(row?[row]:[]);setKnownChoices(row?[row]:[]);setNotice(null);setDirty(false);
  setEditor({id:crypto.randomUUID(),partnerId:row?.partner_id??'',paidOn:today(),amount:row?.open_total??'',note:'',
   allocations:row?[{invoiceId:row.invoice_id,amount:row.open_total}]:[]});
 }
 async function startMatch(){
  if(!selected||busy||!await canLeave())return;
  setChoicePage(0);setChoices([]);setKnownChoices([]);setNotice(null);setDirty(false);
  setEditor({id:crypto.randomUUID(),receiptId:selected.id,partnerId:selected.partner_id,paidOn:selected.paid_on,
   amount:selected.unallocated_total,note:'',allocations:[{invoiceId:'',amount:''}]});
 }
 async function open(id:string,followLink=false){
  if(busy)return;
  const origin=location.hash;
  if(!await canLeave()){
   if(followLink&&location.hash===origin)window.history.replaceState(null,'','#finance');
   return;
  }
  if(!followLink&&location.hash.startsWith('#finance/')){
   window.history.replaceState(null,'','#finance');handledHash.current='';
  }
  setBusy(true);setNotice(null);setVoidReason('');
  try{
   const receipt=await api<Receipt>('/finance/receipts/'+id);
   if(followLink){setMode(receipt.source_mode);setPaymentPage(0);setInvoicePage(0)}
   setSelected(receipt);setEditor(null);setDirty(false);
   if(followLink)requestAnimationFrame(()=>document.getElementById('finance-linked-receipt')?.focus());
  }
  catch{setNotice('error')}finally{setBusy(false)}
 }
 useEffect(()=>{
  if(!active){handledHash.current='';return}
  function follow(){
   const hash=location.hash;
   const match=/^#finance\/([0-9a-f]{8}-(?:[0-9a-f]{4}-){3}[0-9a-f]{12})$/i.exec(hash);
   if(!match){handledHash.current='';return}
   if(busy||handledHash.current===hash)return;
   handledHash.current=hash;void open(match[1],true);
  }
  window.addEventListener('hashchange',follow);follow();
  return()=>window.removeEventListener('hashchange',follow);
 },[org,active,busy,dirty,locale]);
 async function refresh(){
  const [i,p]=await fetchLists();setInvoiceRows(i);setPaymentRows(p);
 }
 async function recordFull(row:Receivable){
  if(busy||quickLock.current||!canWrite||!await canLeave())return;
  const paidOn=today(),key=[mode,row.invoice_id,row.open_total,paidOn].join(':');
  const id=quickPending.current?.key===key?quickPending.current.id:crypto.randomUUID();
  quickPending.current={key,id};quickLock.current=true;setBusy(true);setNotice(null);
  try{
   const result=await recordFullPayment<Receipt>(org,row.invoice_id,id,mode,row.open_total,paidOn);
   quickPending.current=null;setEditor(null);setDirty(false);setSelected(result);setVoidReason('');
   setNotice(result.voided_at?'quickConflict':'saved');
   try{await refresh()}catch{/* The receipt was already recorded. */}
   requestAnimationFrame(()=>document.getElementById('finance-linked-receipt')?.focus());
  }catch(e){
   const code=(e as Error).message;
   if(code==='409'){
    quickPending.current=null;setNotice('quickConflict');
    try{await refresh()}catch{/* Keep the original error visible. */}
   }else setNotice(code==='400'?'invalid':'error');
  }finally{quickLock.current=false;setBusy(false)}
 }
 async function save(e:FormEvent){
  e.preventDefault();if(!editor||busy||!canWrite)return;
  const amount=cents(editor.amount);
  const rows=editor.allocations.map(a=>({invoiceId:a.invoiceId,value:cents(a.amount)}));
  if(!editor.partnerId||!amount||rows.some(a=>!a.invoiceId||!a.value)||
     rows.reduce((sum,row)=>sum+(row.value??0n),0n)>amount){setNotice('invalid');return}
  const allocations=rows.map(a=>({invoiceId:a.invoiceId,amount:wire(a.value!)}));
  setBusy(true);setNotice(null);setVoidReason('');
  try{
   const result=editor.receiptId?await put<Receipt>('/finance/receipts/'+editor.receiptId+'/allocations/'+editor.id,{allocations}):
    await put<Receipt>('/finance/receipts/'+editor.id,{mode,partnerId:editor.partnerId,paidOn:editor.paidOn,currency:'EUR',amount:wire(amount),note:editor.note,allocations});
   setSelected(result);setEditor(null);setDirty(false);setNotice(editor.receiptId?'matched':'saved');
   await refresh();
  }catch(e){const code=e instanceof Error?e.message:'';setNotice(code==='409'?'conflict':code==='400'?'invalid':'error')}
  finally{setBusy(false)}
 }
 async function reverse(e:FormEvent){
  e.preventDefault();if(!selected||busy||!canWrite||!voidReason.trim())return;
  setBusy(true);setNotice(null);
  try{
   setSelected(await put<Receipt>('/finance/receipts/'+selected.id+'/void',{reason:voidReason}));
   setVoidReason('');setNotice('voided');await refresh();
  }catch(e){setNotice(e instanceof Error&&e.message==='409'?'conflict':'error')}
  finally{setBusy(false)}
 }
 const sum=editor?.allocations.reduce((a,l)=>a+(cents(l.amount)??0n),0n)??0n;
 const receiptAmount=editor?cents(editor.amount):null;
 const remaining=receiptAmount!==null&&receiptAmount>=sum?receiptAmount-sum:null;
 const displayChoices=[...choices,...knownChoices.filter(r=>r.partner_id===editor?.partnerId&&editor?.allocations.some(x=>x.invoiceId===r.invoice_id)&&!choices.some(c=>c.invoice_id===r.invoice_id))];
 const state=(r:Receivable)=>r.payment_status==='CREDITED'?(locale==='sl'?'Zaprto z dobropisom':'Closed with credit'):r.payment_status==='PAID'?t.paid:r.payment_status==='PARTIAL'?t.partial:t.unpaid;
 return <section id="finance" className="sales-workspace" aria-labelledby="finance-heading">
  <header className="sales-hero"><div><span className="eyebrow">{locale==='sl'?'PLAČILA IN TERJATVE':'PAYMENTS AND RECEIVABLES'}</span><h1 id="finance-heading">{t.title}</h1><p>{t.intro}</p></div>
   {canWrite&&<button type="button" className="primary-button" disabled={busy} onClick={()=>start()}><Icon name="plus"/>{t.record}</button>}</header>
  {test&&<div className="credit-modes"><button className="secondary-button" type="button" aria-pressed={mode==='OFFICIAL'} onClick={()=>switchMode('OFFICIAL')} disabled={busy}>{t.official}</button>
   <button className="secondary-button" type="button" aria-pressed={mode==='TEST'} onClick={()=>switchMode('TEST')} disabled={busy}>{t.test}</button></div>}
  {mode==='TEST'&&<p className="credit-test-note">{t.testNote}</p>}
  {notice&&<p className={notice==='error'||notice==='invalid'||notice==='conflict'||notice==='quickConflict'?'feedback error':'feedback success'} role={notice==='error'||notice==='invalid'||notice==='conflict'||notice==='quickConflict'?'alert':'status'}>{t[notice]}</p>}
  {editor&&<form className="paper-card finance-form" onSubmit={save} aria-label={editor.receiptId?t.newMatch:t.record}>
   <fieldset className="document-fields" disabled={busy}>
    <header className="paper-heading"><div><h2>{editor.receiptId?t.newMatch:t.record}</h2><p>{t.localOnly}</p></div></header>
    {!editor.receiptId&&<div className="finance-fields">
     <label>{t.buyer}<select required value={editor.partnerId} onChange={e=>{setChoices([]);setKnownChoices([]);setChoicePage(0);edit({partnerId:e.target.value,allocations:[]})}}>
      <option value="">{t.selectBuyer}</option>{partners.filter(p=>p.kind!=='SUPPLIER'||p.id===editor.partnerId).map(p=><option key={p.id} value={p.id}>{p.name}</option>)}
     </select></label>
     <label>{t.paidOn}<input type="date" required min="1900-01-01" max={today()} value={editor.paidOn} onChange={e=>edit({paidOn:e.target.value})}/></label>
     <label>{t.amount}<input inputMode="decimal" required value={editor.amount} onChange={e=>{const amount=e.target.value;
      const allocations=editor.allocations.length===1&&editor.allocations[0].amount===editor.amount?
      [{...editor.allocations[0],amount}]:editor.allocations;edit({amount,allocations})}}/></label>
     <label>{t.note}<input maxLength={500} placeholder={t.optional} value={editor.note} onChange={e=>edit({note:e.target.value})}/></label>
    </div>}
    {editor.partnerId&&<div className="finance-allocations">
     <header className="paper-heading"><h2>{t.matches}</h2>{displayChoices.length>0&&editor.allocations.length<25&&<button className="secondary-button" type="button" onClick={()=>edit({allocations:[...editor.allocations,{invoiceId:'',amount:''}]})}><Icon name="plus"/>{t.add}</button>}</header>
     {!displayChoices.length&&<p>{t.noneForBuyer}</p>}
     {editor.allocations.map((line,i)=><div className="finance-allocation" key={i}>
      <label>{t.invoice}<select required value={line.invoiceId} onChange={e=>edit({allocations:editor.allocations.map((l,j)=>j===i?{...l,invoiceId:e.target.value}:l)})}>
       <option value="">{t.selectInvoice}</option>{displayChoices.filter(r=>r.invoice_id===line.invoiceId||!editor.allocations.some(a=>a.invoiceId===r.invoice_id))
        .map(row=><option key={row.invoice_id} value={row.invoice_id}>{row.reference} · {money(row.open_total,locale)}</option>)}
      </select></label>
      <label>{t.applyAmount}<input inputMode="decimal" required value={line.amount} onChange={e=>edit({allocations:editor.allocations.map((l,j)=>j===i?{...l,amount:e.target.value}:l)})}/></label>
      <button className="icon-button delete" type="button" title={t.remove} aria-label={t.remove}
       onClick={()=>edit({allocations:editor.allocations.filter((_,j)=>i!==j)})}><Icon name="remove"/></button>
     </div>)}
     {(choicePage>0||choices.length===25)&&<div className="document-pagination">{choicePage>0&&<button className="secondary-button" type="button" onClick={()=>setChoicePage(choicePage-1)}>{t.prev}</button>}
      {choices.length===25&&<button className="secondary-button" type="button" onClick={()=>setChoicePage(choicePage+1)}>{t.next}</button>}</div>}
    </div>}
    <div className="finance-form-footer"><strong>{t.unallocated}: {money(remaining,locale)}</strong><button className="secondary-button" type="button" onClick={async()=>{if(await canLeave()){setEditor(null);setDirty(false)}}}>{t.cancel}</button>
     <button className="primary-button" type="submit"><Icon name="check"/>{editor.receiptId?t.saveMatch:t.save}</button></div>
   </fieldset>
  </form>}
  {selected&&!editor&&<div id="finance-linked-receipt" data-receipt-id={selected.id} className="paper-card finance-selected" tabIndex={-1}>
   <header className="paper-heading"><div><h2>{selected.payer_label}</h2><p>{date(selected.paid_on,locale)} · {money(selected.amount,locale)}</p></div>
    {selected.voided_at?<span className="pill">{t.reversed}</span>:canWrite&&cents(selected.unallocated_total)!>0n&&<button className="secondary-button" type="button" onClick={startMatch}>{t.newMatch}</button>}</header>
   <p>{t.allocated}: <strong>{money(selected.allocated_total,locale)}</strong> · {t.unallocated}: <strong>{money(selected.unallocated_total,locale)}</strong></p>
   {!!selected.allocations?.length&&<ul className="finance-history">{selected.allocations.map((l,i)=><li key={l.request_id+'-'+l.invoice_id+'-'+i}><span>{l.reference}</span><strong>{money(l.amount,locale)}</strong></li>)}</ul>}
   {selected.void_reason&&<p>{t.voidReason}: {selected.void_reason}</p>}
   {canWrite&&!selected.voided_at&&<details className="finance-void"><summary>{t.void}</summary>
    <p>{t.voidHint}</p><form onSubmit={reverse}><label>{t.voidReason}<input required maxLength={300} value={voidReason} onChange={e=>setVoidReason(e.target.value)}/></label>
     <button className="secondary-button" type="submit" disabled={busy}>{t.confirmVoid}</button></form></details>}
  </div>}
  {loading?<p className="loading" role="status">{t.loading}</p>:<div className="finance-grid">
   <div className="paper-card finance-panel"><header className="paper-heading"><h2>{t.receivables}</h2>
    <label className="finance-checkbox"><input type="checkbox" checked={openOnly} onChange={e=>{setOpenOnly(e.target.checked);setInvoicePage(0)}}/>{t.onlyOpen}</label></header>
    {!invoiceRows.length?<p>{t.none}</p>:<ul className="finance-history">{invoiceRows.map(row=><li key={row.invoice_id}>
     <div><strong>{row.buyer}</strong><small>{row.reference} · {t.due}: {date(row.due_on,locale)}</small>
      {row.overdue&&<span className="finance-overdue">{t.overdue}</span>}</div>
     <div><strong>{money(row.open_total,locale)}</strong><small>{t.open} · {state(row)}</small>
      {(cents(row.paid_total)??0n)>0n&&<small>{t.paid}: {money(row.paid_total,locale)}</small>}
      {(cents(row.credited_total)??0n)>0n&&<small>{locale==='sl'?'Dobropisi':'Credits'}: {money(row.credited_total,locale)}</small>}
      {(cents(row.overpaid_total)??0n)>0n&&<small>{locale==='sl'?'Preplačilo':'Overpayment'}: {money(row.overpaid_total,locale)}</small>}
      {canWrite&&(cents(row.open_total)??0n)>0n&&<div className="asset-actions">
       <button type="button" className="primary-button" disabled={busy} title={t.quickHint}
        onClick={()=>void recordFull(row)}>{t.quick}</button>
       <button type="button" className="secondary-button" disabled={busy} onClick={()=>start(row)}>{t.editPayment}</button>
      </div>}</div>
    </li>)}</ul>}
    {(invoicePage>0||invoiceRows.length===25)&&<div className="document-pagination">{invoicePage>0&&<button className="secondary-button" type="button" onClick={()=>setInvoicePage(invoicePage-1)}>{t.prev}</button>}{invoiceRows.length===25&&<button className="secondary-button" type="button" onClick={()=>setInvoicePage(invoicePage+1)}>{t.next}</button>}</div>}
   </div>
   <div className="paper-card finance-panel"><header className="paper-heading"><h2>{t.receipts}</h2></header>
    {!paymentRows.length?<p>{t.noReceipts}</p>:<ul className="document-list">{paymentRows.map(row=><li key={row.id}><button className="document-row" type="button" disabled={busy} onClick={()=>void open(row.id)}>
     <span className="document-identity"><strong>{row.payer_label}</strong><small>{date(row.paid_on,locale)}{row.voided_at?' · '+t.reversed:''}</small></span>
     <span className="document-value"><strong>{money(row.amount,locale)}</strong><small>{t.unallocated}: {money(row.unallocated_total,locale)}</small></span><Icon name="arrow" size={16}/>
    </button></li>)}</ul>}
    {(paymentPage>0||paymentRows.length===25)&&<div className="document-pagination">{paymentPage>0&&<button className="secondary-button" type="button" onClick={()=>setPaymentPage(paymentPage-1)}>{t.prev}</button>}{paymentRows.length===25&&<button className="secondary-button" type="button" onClick={()=>setPaymentPage(paymentPage+1)}>{t.next}</button>}</div>}
   </div>
  </div>}
 </section>;
}
