import {useConfirm} from './confirmation-dialog';
import {useEffect,useRef,useState,type FormEvent} from 'react';
import {csrf} from './auth';
import {Icon} from './icons';
import {type Locale} from './i18n';

type Status='ACTIVE'|'DISPOSED'|'VOIDED';
type Kind='ACQUISITION'|'INCREASE'|'DISPOSAL'|'VOID';
type Movement={sequence:number;movement_id:string;kind:Kind;occurred_on:string;document_reference:string;amount:string|null;
 expense_id:string|null;expense_supplier:string|null;note:string};
type Asset={id:string;register_number:string;description:string;acquired_on:string;latest_on:string;total_cost:string;
 status:Status;version:number;movements?:Movement[]};
type Page={rows:Asset[];hasNext:boolean};
type Expense={id:string;document_number:string;supplier_name:string;description:string;document_date:string;archived:boolean};
type Form={id:string;kind:Kind;description:string;occurredOn:string;documentReference:string;amount:string;expenseId:string;note:string};

const messages={
 sl:{title:'Osnovna sredstva',eyebrow:'POSLOVANJE',intro:'Evidenca nabav, povečanj nabavne vrednosti in izločitev.',newAsset:'Novo sredstvo',
 list:'Register sredstev',search:'Išči po nazivu, številki ali listini',filter:'Stanje',all:'Vsa stanja',empty:'Ni sredstev za prikaz.',
 loading:'Nalagam …',prev:'Nazaj',next:'Naprej',open:'Izberi sredstvo za podrobnosti in zgodovino.',description:'Opis sredstva',date:'Datum dogodka',
 reference:'Številka ali oznaka listine',amount:'Nabavna vrednost (EUR)',increaseAmount:'Povečanje vrednosti (EUR)',note:'Opomba',reason:'Razlog razveljavitve',
 files:'Povezava s prejetim računom je neobvezna. Vrednost vpišeš sam.',expenseSearch:'Poišči prejeti račun',expense:'Prejeti račun',noLink:'Brez povezave',
 expensesError:'Prejetih računov ni bilo mogoče naložiti. Še vedno lahko vneseš oznako listine.',archived:'arhiviran',viewExpense:'Odpri prejeti račun',
 movements:'Zgodovina sredstva',acquired:'Pridobljeno',cost:'Skupna nabavna vrednost',save:'Shrani',cancel:'Prekliči',saved:'Zapis je shranjen.',
 error:'Podatkov ni bilo mogoče naložiti ali shraniti.',conflict:'Zapis je bil medtem spremenjen ali dogodka ni več mogoče dodati. Znova odpri sredstvo.',
 invalid:'Preveri polja, datum in znesek. Znesek mora biti pozitiven in imeti največ dve decimalki.',
 retry:'Poskusi znova',discard:'Želiš zavreči neshranjene spremembe?',inactive:'Razveljavljen zapis ostane v zgodovini in ne predstavlja veljavnega sredstva.',
 noTax:'Evidenca ne obračunava amortizacije in ne spreminja davčne osnove.',
 ACTIVE:'Aktivno',DISPOSED:'Izločeno',VOIDED:'Razveljavljeno',ACQUISITION:'Pridobitev',INCREASE:'Dodaj povečanje vrednosti',DISPOSAL:'Evidentiraj izločitev',
 VOID:'Razveljavi napačen zapis',increased:'Povečanje vrednosti',disposed:'Izločitev ali odtujitev',voided:'Razveljavitev'},
 en:{title:'Fixed assets',eyebrow:'BUSINESS',intro:'Track asset acquisitions, cost increases and disposals.',newAsset:'New asset',
 list:'Asset register',search:'Search by description, number or document',filter:'Status',all:'All statuses',empty:'No assets to show.',
 loading:'Loading…',prev:'Previous',next:'Next',open:'Select an asset to see its details and history.',description:'Asset description',date:'Movement date',
 reference:'Document number or reference',amount:'Acquisition cost (EUR)',increaseAmount:'Increase in cost (EUR)',note:'Note',reason:'Reason for voiding',
 files:'Linking a supplier invoice is optional. Enter the asset value separately.',expenseSearch:'Find a supplier invoice',expense:'Supplier invoice',noLink:'No link',
 expensesError:'Could not load supplier invoices. You can still add a document reference.',archived:'archived',viewExpense:'Open supplier invoice',
 movements:'Asset history',acquired:'Acquired',cost:'Total acquisition cost',save:'Save',cancel:'Cancel',saved:'Record saved.',
 error:'Could not load or save the records.',conflict:'The asset changed or no longer accepts this movement. Reopen the asset.',
 invalid:'Check the fields, date and amount. Enter a positive amount with up to two decimals.',
 retry:'Retry',discard:'Discard your unsaved changes?',inactive:'A voided record stays in history but is no longer a valid asset.',
 noTax:'The register does not calculate depreciation or change the tax base.',
 ACTIVE:'Active',DISPOSED:'Disposed',VOIDED:'Voided',ACQUISITION:'Acquisition',INCREASE:'Record cost increase',DISPOSAL:'Record disposal',
 VOID:'Void mistaken record',increased:'Cost increase',disposed:'Disposal',voided:'Void'}
};
const today=()=>new Intl.DateTimeFormat('sv-SE',{timeZone:'Europe/Ljubljana'}).format(new Date());
function money(value:string,locale:Locale){
 const [whole,cents='00']=value.split('.');
 const formatted=BigInt(whole).toLocaleString(locale==='sl'?'sl-SI':'en-GB');
 return locale==='sl'?formatted+','+cents+' €':'€'+formatted+'.'+cents;
}
function date(value:string,locale:Locale){
 return new Intl.DateTimeFormat(locale==='sl'?'sl-SI':'en-GB',{timeZone:'UTC',dateStyle:'medium'}).format(new Date(value+'T00:00:00Z'));
}

export function Assets({org,locale,canWrite,active}:{org:string;locale:Locale;canWrite:boolean;active:boolean}){
 const ask=useConfirm();
 const t=messages[locale],root='/api/v1/organizations/'+org+'/assets';
 const [page,setPage]=useState(0),[result,setResult]=useState<Page>({rows:[],hasNext:false});
 const [q,setQ]=useState(''),[status,setStatus]=useState<Status|''>(''),[rev,refresh]=useState(0);
 const [selected,setSelected]=useState<Asset|null>(null),[form,setForm]=useState<Form|null>(null),[dirty,setDirty]=useState(false);
 const [busy,setBusy]=useState(false),[loading,setLoading]=useState(false),[listFailed,setListFailed]=useState(false);
 const [notice,setNotice]=useState<{key:keyof typeof t;error?:boolean}|null>(null);
 const [expenseQuery,setExpenseQuery]=useState(''),[expenses,setExpenses]=useState<Expense[]>([]);
 const [picked,setPicked]=useState<Expense|null>(null),[expenseFailed,setExpenseFailed]=useState(false);
 const detail=useRef<HTMLDivElement>(null);
 const reportFocus=()=>requestAnimationFrame(()=>detail.current?.focus());
 const occurrenceMoney=form?.kind==='ACQUISITION'||form?.kind==='INCREASE';

 async function read<T>(path:string,signal?:AbortSignal):Promise<T>{
  const response=await fetch(root+path,{cache:'no-store',signal});
  if(!response.ok)throw Error(String(response.status));return response.json();
 }
 async function write<T>(path:string,payload:unknown):Promise<T>{
  const token=await csrf();
  const response=await fetch(root+path,{method:'PUT',cache:'no-store',headers:{[token.headerName]:token.token,
   'Content-Type':'application/json'},body:JSON.stringify(payload)});
  if(!response.ok)throw Error(String(response.status));return response.json();
 }
 useEffect(()=>{
  if(!active)return;
  const abort=new AbortController();
  const params=new URLSearchParams({q:q.trim(),page:String(page)});
  if(status)params.set('status',status);
  setLoading(true);setListFailed(false);
  const timer=window.setTimeout(()=>read<Page>('?'+params,abort.signal)
   .then(x=>{if(!abort.signal.aborted)setResult(x)})
   .catch(()=>{if(!abort.signal.aborted)setListFailed(true)})
   .finally(()=>{if(!abort.signal.aborted)setLoading(false)}),160);
  return()=>{clearTimeout(timer);abort.abort()};
 },[active,root,q,page,status,rev]);
 useEffect(()=>{
  if(!active||!occurrenceMoney)return;
  const abort=new AbortController();
  setExpenseFailed(false);
  const params=new URLSearchParams({q:expenseQuery.trim()});
  const timer=window.setTimeout(()=>read<Expense[]>('/expense-options?'+params,abort.signal)
   .then(x=>{if(!abort.signal.aborted)setExpenses(x)})
   .catch(()=>{if(!abort.signal.aborted)setExpenseFailed(true)}),150);
  return()=>{clearTimeout(timer);abort.abort()};
 },[active,root,expenseQuery,occurrenceMoney]);
 async function canDiscard(){return !dirty||await ask(t.discard,'discard')}
 async function start(kind:Kind){
  if(!await canDiscard())return;
  setPicked(null);setExpenses([]);setExpenseQuery('');setDirty(false);setNotice(null);
  setForm({id:crypto.randomUUID(),kind,description:'',occurredOn:today(),documentReference:'',amount:'',expenseId:'',note:''});reportFocus();
 }
 function patch(values:Partial<Form>){if(form){setForm({...form,...values});setDirty(true)}}
 async function open(id:string){
  if(busy||!await canDiscard())return;
  setBusy(true);setNotice(null);
  try{setSelected(await read<Asset>('/'+id));setForm(null);setDirty(false);reportFocus()}
  catch{setNotice({key:'error',error:true})}finally{setBusy(false)}
 }
 async function save(e:FormEvent){
  e.preventDefault();if(!form||busy)return;
  const amount=occurrenceMoney?form.amount.trim().replace(',','.'):null;
  if(amount!==null&&(!/^\d{1,22}(\.\d{1,2})?$/.test(amount)||!/[1-9]/.test(amount))){
   setNotice({key:'invalid',error:true});return;
  }
  if(form.kind==='VOID'&&!await ask(t.inactive,'void'))return;
  setBusy(true);setNotice(null);
  try{
   const {id,kind,description,occurredOn,documentReference,expenseId,note}=form;
   const body={occurredOn,documentReference,amount,expenseId:expenseId||null,note};
   if(kind==='ACQUISITION'){
    setSelected(await write<Asset>('/'+id,{...body,description}));setStatus('');setQ('');setPage(0);
   }else if(selected){
    setSelected(await write<Asset>('/'+selected.id+'/movements/'+id,{...body,kind,version:selected.version}));
   }
   setNotice({key:'saved'});setForm(null);setDirty(false);refresh(x=>x+1);reportFocus();
  }catch(error){
   const code=(error as Error).message;
   setNotice({key:code==='409'?'conflict':code==='400'?'invalid':'error',error:true});
  }finally{setBusy(false)}
 }
 const choices=picked&&!expenses.some(e=>e.id===picked.id)?[picked,...expenses]:expenses;
 const eventTitle=(kind:Kind)=>kind==='ACQUISITION'?t.ACQUISITION:kind==='INCREASE'?t.increased:kind==='DISPOSAL'?t.disposed:t.voided;
 return <section id="assets" className="sales-workspace" aria-labelledby="asset-heading">
  <header className="sales-hero"><div><span className="eyebrow">{t.eyebrow}</span><h1 id="asset-heading">{t.title}</h1><p>{t.intro}</p></div>
   {canWrite&&<button type="button" className="primary-button" disabled={busy} onClick={()=>start('ACQUISITION')}><Icon name="plus"/>{t.newAsset}</button>}</header>
  {notice&&<p className={'feedback '+(notice.error?'error':'success')} role={notice.error?'alert':'status'}>{t[notice.key]}</p>}
  <div className="expense-workspace asset-workspace">
   <div ref={detail} className="expense-detail" tabIndex={-1}>
    {form?<form id="asset-editor" className="paper-card" onSubmit={save} aria-label={eventTitle(form.kind)}>
     <fieldset disabled={busy} className="document-fields">
      <header className="paper-heading"><div><h2>{form.kind==='ACQUISITION'?t.newAsset:eventTitle(form.kind)}</h2>
       <p>{form.kind==='VOID'?t.inactive:t.noTax}</p></div></header>
      <div className="finance-fields">
       {form.kind==='ACQUISITION'&&<label className="expense-wide">{t.description}<input id="asset-description" maxLength={200} required
        value={form.description} onChange={e=>patch({description:e.target.value})}/></label>}
       <label>{t.date}<input id="asset-date" type="date" min={form.kind==='ACQUISITION'?'1900-01-01':selected?.latest_on}
        max={today()} required value={form.occurredOn} onChange={e=>patch({occurredOn:e.target.value})}/></label>
       {occurrenceMoney&&<label>{form.kind==='ACQUISITION'?t.amount:t.increaseAmount}<input id="asset-amount" inputMode="decimal" maxLength={25}
        required value={form.amount} onChange={e=>patch({amount:e.target.value})}/></label>}
       {occurrenceMoney&&<div className="expense-wide asset-picker">
        <p>{t.files}</p>
        <label>{t.expenseSearch}<input type="search" maxLength={100} value={expenseQuery} onChange={e=>setExpenseQuery(e.target.value)}/></label>
        <label>{t.expense}<select id="asset-expense" value={form.expenseId} onChange={e=>{
         const entry=choices.find(x=>x.id===e.target.value)??null;setPicked(entry);
         patch({expenseId:entry?.id??'',...(!form.documentReference&&entry?.document_number?{documentReference:entry.document_number}:{})});
        }}><option value="">{t.noLink}</option>{choices.map(x=><option key={x.id} value={x.id}>
         {x.document_number||x.description} · {x.supplier_name} · {date(x.document_date,locale)}{x.archived?' · '+t.archived:''}</option>)}</select></label>
        {expenseFailed&&<p role="status">{t.expensesError}</p>}
       </div>}
       {form.kind!=='VOID'&&<label className="expense-wide">{t.reference}<input id="asset-reference" maxLength={160} required
        value={form.documentReference} onChange={e=>patch({documentReference:e.target.value})}/></label>}
       <label className="expense-wide">{form.kind==='VOID'?t.reason:t.note}<input id="asset-note" maxLength={500}
        required={form.kind==='VOID'} value={form.note} onChange={e=>patch({note:e.target.value})}/></label>
      </div>
      <div className="finance-form-footer"><button type="button" className="secondary-button" onClick={async()=>{if(await canDiscard()){setForm(null);setDirty(false);reportFocus()}}}>{t.cancel}</button>
       <button className="primary-button" type="submit"><Icon name="check"/>{t.save}</button></div>
     </fieldset>
    </form>:selected?<div className="paper-card expense-summary">
     <header className="paper-heading"><div><p>#{selected.register_number} · {t.acquired} {date(selected.acquired_on,locale)}</p><h2>{selected.description}</h2></div>
      <span className="pill">{t[selected.status]}</span></header>
     <p className="expense-total-label">{t.cost}</p><div className="expense-total">{money(selected.total_cost,locale)}</div>
     {selected.status==='VOIDED'&&<p className="expense-note">{t.inactive}</p>}
     <div className="expense-files"><h3>{t.movements}</h3>
      <ol className="asset-movements">{selected.movements?.map(m=><li key={m.movement_id}>
       <div><strong>{eventTitle(m.kind)}</strong><small>{date(m.occurred_on,locale)}{m.document_reference?' · '+m.document_reference:''}</small>
        {!!m.note&&<small>{m.note}</small>}
        {m.expense_id&&<a href={'#expenses/'+m.expense_id}>{t.viewExpense}{m.expense_supplier?' · '+m.expense_supplier:''}</a>}</div>
       {m.amount&&<strong>{money(m.amount,locale)}</strong>}
      </li>)}</ol>
     </div>
     {canWrite&&selected.status!=='VOIDED'&&<div className="asset-actions">
      {selected.status==='ACTIVE'&&<><button type="button" className="secondary-button" disabled={busy} onClick={()=>start('INCREASE')}><Icon name="plus"/>{t.INCREASE}</button>
       <button type="button" className="secondary-button" disabled={busy} onClick={()=>start('DISPOSAL')}>{t.DISPOSAL}</button></>}
      <button type="button" className="secondary-button" disabled={busy} onClick={()=>start('VOID')}>{t.VOID}</button>
     </div>}
    </div>:<div className="paper-card expense-placeholder"><Icon name="brief" size={28}/><p>{t.open}</p></div>}
   </div>
   <div className="paper-card expense-list">
    <header className="paper-heading"><h2>{t.list}</h2></header>
    <div className="expense-filters">
     <input type="search" id="asset-search" aria-label={t.search} placeholder={t.search} maxLength={100} value={q} onChange={e=>{setQ(e.target.value);setPage(0)}}/>
     <select id="asset-status" aria-label={t.filter} value={status} onChange={e=>{setStatus(e.target.value as Status|'');setPage(0)}}>
      <option value="">{t.all}</option>{(['ACTIVE','DISPOSED','VOIDED'] as const).map(s=><option key={s} value={s}>{t[s]}</option>)}</select>
    </div>
    {loading?<p className="loading" role="status">{t.loading}</p>:listFailed?<><p role="alert">{t.error}</p>
     <button type="button" className="secondary-button" onClick={()=>refresh(x=>x+1)}>{t.retry}</button></>:result.rows.length?<ul className="document-list">
      {result.rows.map(row=><li key={row.id}><button className={'document-row'+(selected?.id===row.id?' selected':'')} type="button" disabled={busy}
       onClick={()=>void open(row.id)}><span className="document-identity"><strong>{row.description}</strong><small>#{row.register_number} · {date(row.acquired_on,locale)}</small></span>
       <span className="document-value"><strong>{money(row.total_cost,locale)}</strong><small>{t[row.status]}</small></span></button></li>)}
     </ul>:<p>{t.empty}</p>}
    {!loading&&!listFailed&&(page>0||result.hasNext)&&<div className="document-pagination">
     {page>0&&<button className="secondary-button" type="button" onClick={()=>setPage(page-1)}>{t.prev}</button>}
     {result.hasNext&&<button className="secondary-button" type="button" onClick={()=>setPage(page+1)}>{t.next}</button>}
    </div>}
   </div>
  </div>
 </section>;
}
