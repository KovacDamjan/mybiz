import {useConfirm} from './confirmation-dialog';
import {useEffect,useRef,useState,type FormEvent} from 'react';
import {csrf} from './auth';
import {Icon} from './icons';
import {type Locale} from './i18n';

type Category={id:string;name:string;active:boolean;version:number};
type Supplier={id:string;name:string;kind:string;active:boolean};
type Attachment={id:string;file_name:string;size:number;media_type:string;sha256:string};
type Entry={id:string;supplier_id:string;supplier_name:string;category_id:string;category_name:string;document_number:string;
 description:string;document_date:string;due_date:string|null;gross_amount:string;note:string;version:number;archived:boolean;attachments?:Attachment[]};
type Draft={id:string;version:number;supplierId:string;categoryId:string;documentNumber:string;description:string;
 documentDate:string;dueDate:string;grossAmount:string;note:string};
const limit=8*1024*1024;
const copy={
 sl:{title:'Stroški',intro:'Prejeti računi, potrdila in priloge na enem mestu.',newExpense:'Nov strošek',edit:'Uredi',active:'Aktivni',archived:'Arhiv',search:'Išči po dobavitelju, številki ali opisu',all:'Vse kategorije',year:'Leto dokumenta',clear:'Počisti filtre',ledger:'Evidenca stroškov',empty:'Ni stroškov za prikaz.',categories:'Kategorije stroškov',category:'Kategorija',addCategory:'Nova kategorija',categoryName:'Ime kategorije',enabled:'Na voljo za nove stroške',inactive:'Neaktivna',noCategories:'Najprej dodaj kategorijo stroškov.',noSuppliers:'Najprej dodaj aktivnega dobavitelja med partnerji.',partners:'Odpri partnerje',supplier:'Dobavitelj',pick:'Izberi',number:'Številka dokumenta',description:'Opis stroška',issued:'Datum dokumenta',due:'Rok plačila',amount:'Bruto znesek (EUR)',note:'Opomba',save:'Shrani',cancel:'Prekliči',saved:'Strošek je shranjen.',categorySaved:'Kategorija je shranjena.',error:'Podatkov ni bilo mogoče naložiti ali shraniti.',conflict:'Zapis je bil spremenjen, ta številka dokumenta za dobavitelja že obstaja ali pa je ime kategorije zasedeno. Preveri podatke.',invalid:'Preveri podatke in znesek. Znesek mora biti pozitiven in imeti največ dve decimalki.',loading:'Nalagam …',next:'Naprej',prev:'Nazaj',archive:'Arhiviraj strošek',archiveAsk:'Arhiviram strošek? Zapis in priloge ostanejo dostopni v arhivu.',archivedNotice:'Strošek je v arhivu.',attachments:'Priloge',attachHint:'PDF, JPG ali PNG · do 8 MiB na datoteko · največ 10 prilog',upload:'Dodaj prilogo',noneAttached:'Ni prilog.',attached:'Priloga je shranjena.',fileError:'Izberi datoteko PDF, JPG ali PNG velikosti do 8 MiB.',attachmentLimit:'Arhiviranemu strošku ni mogoče dodati prilog. Na strošek je dovoljenih največ 10.',local:'Samo evidenca. Vnos ne pomeni plačila ali davčnega knjiženja.',selectExpense:'Izberi strošek za podrobnosti in priloge.',discard:'Želiš zavreči neshranjene spremembe?',archivedLabel:'Arhivirano'},
 en:{title:'Expenses',intro:'Supplier invoices, receipts and attachments in one place.',newExpense:'New expense',edit:'Edit',active:'Active',archived:'Archive',search:'Search supplier, number or description',all:'All categories',year:'Document year',clear:'Clear filters',ledger:'Expense register',empty:'No expenses to show.',categories:'Expense categories',category:'Category',addCategory:'New category',categoryName:'Category name',enabled:'Available for new expenses',inactive:'Inactive',noCategories:'Add an expense category first.',noSuppliers:'Add an active supplier in Partners first.',partners:'Open partners',supplier:'Supplier',pick:'Select',number:'Document number',description:'Expense description',issued:'Document date',due:'Due date',amount:'Gross amount (EUR)',note:'Note',save:'Save',cancel:'Cancel',saved:'Expense saved.',categorySaved:'Category saved.',error:'Could not load or save the records.',conflict:'The record changed, this supplier already has that document number, or that category name is taken. Check the details.',invalid:'Check the details and amount. Enter a positive amount with up to two decimals.',loading:'Loading…',next:'Next',prev:'Previous',archive:'Archive expense',archiveAsk:'Archive this expense? Its record and attachments will stay available in the archive.',archivedNotice:'Expense archived.',attachments:'Attachments',attachHint:'PDF, JPG or PNG · up to 8 MiB per file · at most 10 attachments',upload:'Add attachment',noneAttached:'No attachments.',attached:'Attachment saved.',fileError:'Choose a PDF, JPG or PNG file up to 8 MiB.',attachmentLimit:'Archived expenses cannot receive attachments. Each expense has a limit of 10.',local:'For record keeping only. Saving does not pay or post the expense for tax purposes.',selectExpense:'Select an expense to see its details and attachments.',discard:'Discard your unsaved changes?',archivedLabel:'Archived'}
};

const exportCopy={
 sl:{download:'Prenesi Excel',loading:'Pripravljam Excel …',error:'Excela ni bilo mogoče prenesti. Poskusi znova.',
  limit:'Izvoz podpira največ 2.000 zapisov. Zoži izbor z letom, kategorijo ali iskanjem.',invalid:'Za izvoz vnesi leto med 1900 in 9998.',
  hint:'Izvozi vse shranjene zapise, ki ustrezajo filtrom, brez opomb in prilog.'},
 en:{download:'Download Excel',loading:'Preparing Excel…',error:'Could not download Excel. Try again.',
  limit:'Export supports up to 2,000 records. Narrow the results by year, category or search.',invalid:'Enter a year from 1900 to 9998 to export.',
  hint:'Export all saved records matching the filters, without notes or attachments.'}
};
const xlsxMime='application/vnd.openxmlformats-officedocument.spreadsheetml.sheet';
const validYear=(year:string)=>/^\d{4}$/.test(year)&&Number(year)>=1900&&Number(year)<=9998;
function expenseQuery(archive:boolean,search:string,category:string,year:string){
 const query=new URLSearchParams({archived:String(archive),q:search.trim()});
 if(category)query.set('categoryId',category);
 if(validYear(year))query.set('year',year);
 return query;
}

const today=()=>new Intl.DateTimeFormat('sv-SE',{timeZone:'Europe/Ljubljana'}).format(new Date());
function money(amount:string,locale:Locale){
 const [whole,fraction='00']=amount.split('.');
 const number=BigInt(whole).toLocaleString(locale==='sl'?'sl-SI':'en-GB');
 return locale==='sl'?number+','+fraction+' €':'€'+number+'.'+fraction;
}
function date(value:string,locale:Locale){
 return new Intl.DateTimeFormat(locale==='sl'?'sl-SI':'en-GB',{timeZone:'UTC',dateStyle:'medium'}).format(new Date(value+'T00:00:00Z'));
}

export function Expenses({org,locale,canWrite,active}:{org:string;locale:Locale;canWrite:boolean;active:boolean}){
 const ask=useConfirm();
 const t=copy[locale],root='/api/v1/organizations/'+org+'/expenses';
 const [cats,setCats]=useState<Category[]>([]),[suppliers,setSuppliers]=useState<Supplier[]>([]);
 const [rows,setRows]=useState<Entry[]>([]),[selected,setSelected]=useState<Entry|null>(null);
 const [draft,setDraft]=useState<Draft|null>(null),[categoryForm,setCategoryForm]=useState<Category|null>(null);
 const [archive,setArchive]=useState(false),[search,setSearch]=useState(''),[category,setCategory]=useState(''),[year,setYear]=useState('');
 const [page,setPage]=useState(0),[revision,reload]=useState(0),[loading,setLoading]=useState(false),[busy,setBusy]=useState(false);
 const [dirty,setDirty]=useState(false);
 const [notice,setNotice]=useState<{key:keyof typeof t;error?:boolean}|null>(null);
 const x=exportCopy[locale],invalidYear=!!year&&!validYear(year);
 const [exporting,setExporting]=useState(false),[exportError,setExportError]=useState<'error'|'limit'|null>(null);
 const exportAbort=useRef<AbortController|null>(null);
 const dirtyRef=useRef(false);
 useEffect(()=>{dirtyRef.current=dirty},[dirty]);
 const fileEl=useRef<HTMLInputElement>(null), detailEl=useRef<HTMLDivElement>(null);
 // If a response was lost, reselecting the same file retries the same attachment ID.
 const pending=useRef<{expense:string;key:string;id:string}|null>(null);

 async function get<T>(path:string,signal?:AbortSignal):Promise<T>{
  const r=await fetch(path,{cache:'no-store',signal});if(!r.ok)throw Error(String(r.status));return r.json();
 }
 async function put<T>(path:string,value:unknown,file=false):Promise<T>{
  const token=await csrf();
  const r=await fetch(root+path,{method:'PUT',headers:{[token.headerName]:token.token,
   'Content-Type':file?'application/octet-stream':'application/json'},body:file?value as Blob:JSON.stringify(value)});
  if(!r.ok)throw Error(String(r.status));return r.json();
 }
 useEffect(()=>{
  if(!active)return;
  const abort=new AbortController();
  Promise.all([get<Category[]>(root+'/categories',abort.signal),get<Supplier[]>(root.replace(/expenses$/,'partners'),abort.signal)])
   .then(([c,s])=>{if(!abort.signal.aborted){setCats(c);setSuppliers(s.filter(p=>p.kind!=='CUSTOMER'))}})
   .catch(()=>{if(!abort.signal.aborted)setNotice({key:'error',error:true})});
  return()=>abort.abort();
 },[root,active,revision]);
 useEffect(()=>{
  if(!active)return;
  const abort=new AbortController();
  const query=expenseQuery(archive,search,category,year);
  query.set('page',String(page));
  setLoading(true);
  const timer=window.setTimeout(()=>get<Entry[]>(root+'?'+query,abort.signal)
   .then(value=>{if(!abort.signal.aborted)setRows(value)})
   .catch(()=>{if(!abort.signal.aborted){setRows([]);setNotice({key:'error',error:true})}})
   .finally(()=>{if(!abort.signal.aborted)setLoading(false)}),160);
  return()=>{clearTimeout(timer);abort.abort()};
 },[root,active,archive,search,category,year,page,revision]);

 useEffect(()=>{
  setExporting(false);
  setExportError(null);
  return ()=>{exportAbort.current?.abort();exportAbort.current=null};
 },[root,active,archive,search,category,year,locale]);

 async function downloadExcel(){
  if(invalidYear||exportAbort.current)return;
  const abort=new AbortController();
  exportAbort.current=abort;
  setExporting(true);setExportError(null);
  const query=expenseQuery(archive,search,category,year);
  query.set('locale',locale);
  try{
   const r=await fetch(root+'/xlsx?'+query,{cache:'no-store',signal:abort.signal,headers:{Accept:xlsxMime}});
   if(abort.signal.aborted)return;
   if(r.status===422){setExportError('limit');return}
   if(!r.ok||r.headers.get('Content-Type')?.split(';')[0]!==xlsxMime)throw Error('Export unavailable');
   const file=await r.blob();
   if(abort.signal.aborted)return;
   const url=URL.createObjectURL(file),link=document.createElement('a');
   link.href=url;link.download='mybiz-expenses-'+(archive?'archive':'active')+(year?'-'+year:'')+'-'+locale+'.xlsx';
   document.body.append(link);link.click();link.remove();
   window.setTimeout(()=>URL.revokeObjectURL(url),30_000);
  }catch{
   if(!abort.signal.aborted)setExportError('error');
  }finally{
   if(exportAbort.current===abort){exportAbort.current=null;setExporting(false)}
  }
 }

 useEffect(()=>{
  if(!active)return;
  let abort:AbortController|undefined;
  const followLink=async()=>{
   const match=/^#expenses\/([a-f0-9-]{36})$/i.exec(location.hash);
   if(!match||dirtyRef.current&&!await ask(t.discard,'discard'))return;
   abort?.abort();abort=new AbortController();const signal=abort.signal;
   get<Entry>(root+'/'+match[1],signal).then(entry=>{
    if(signal.aborted)return;
    setSelected(entry);setDraft(null);setDirty(false);setArchive(entry.archived);setPage(0);setNotice(null);
    window.requestAnimationFrame(()=>detailEl.current?.focus());
   }).catch(()=>{if(!signal.aborted)setNotice({key:'error',error:true})});
  };
  followLink();
  window.addEventListener('hashchange',followLink);
  return()=>{abort?.abort();window.removeEventListener('hashchange',followLink)};
 },[active,root,t.discard]);
 async function dismiss(){return !dirty||await ask(t.discard,'discard')}
 async function start(entry?:Entry){
  if(!await dismiss())return;
  setNotice(null);setDirty(false);
  setDraft(entry?{id:entry.id,version:entry.version,supplierId:entry.supplier_id,categoryId:entry.category_id,
   documentNumber:entry.document_number,description:entry.description,documentDate:entry.document_date,
   dueDate:entry.due_date??'',grossAmount:entry.gross_amount,note:entry.note}
   :{id:crypto.randomUUID(),version:0,supplierId:'',categoryId:cats.filter(c=>c.active).length===1?cats.find(c=>c.active)!.id:'',
    documentNumber:'',description:'',documentDate:today(),dueDate:'',grossAmount:'',note:''});
  window.requestAnimationFrame(()=>detailEl.current?.focus());
 }
 function change(patch:Partial<Draft>){if(draft){setDirty(true);setDraft({...draft,...patch})}}
 async function run(action:()=>Promise<void>,isAttachment=false){
  if(busy)return;setBusy(true);setNotice(null);
  try{await action()}catch(error){
   const code=(error as Error).message;
   setNotice({error:true,key:code==='409'?(isAttachment?'attachmentLimit':'conflict'):
    code==='413'||code==='415'?'fileError':code==='400'?'invalid':'error'});
  }finally{setBusy(false)}
 }
 async function open(id:string){
  if(!await dismiss())return;
  await run(async()=>{setSelected(await get<Entry>(root+'/'+id));setDraft(null);setDirty(false);
   window.requestAnimationFrame(()=>detailEl.current?.focus());});
 }
 async function save(e:FormEvent){
  e.preventDefault();if(!draft)return;
  const amount=draft.grossAmount.trim().replace(',','.');
  if(!/^\d{1,22}(\.\d{1,2})?$/.test(amount)||!/[1-9]/.test(amount)){
   setNotice({key:'invalid',error:true});return;
  }
  await run(async()=>{
   const {id,...value}=draft;
   setSelected(await put<Entry>('/'+id,{...value,grossAmount:amount,dueDate:value.dueDate||null,currency:'EUR'}));
   setDraft(null);setDirty(false);setArchive(false);setPage(0);reload(x=>x+1);setNotice({key:'saved'});
  });
 }
 async function saveCategory(e:FormEvent){
  e.preventDefault();if(!categoryForm)return;
  await run(async()=>{
   const {id,...value}=categoryForm;
   const saved=await put<Category>('/categories/'+id,value);
   setCats(current=>[...current.filter(c=>c.id!==id),saved].sort((a,b)=>a.name.localeCompare(b.name,locale)));
   setCategoryForm(null);reload(x=>x+1);setNotice({key:'categorySaved'});
  });
 }
 async function archiveEntry(){
  if(!selected||!await ask(t.archiveAsk,'archive'))return;
  await run(async()=>{
   setSelected(await put<Entry>('/'+selected.id+'/archive',{version:selected.version}));
   setArchive(true);setPage(0);reload(x=>x+1);setNotice({key:'archivedNotice'});
  });
 }
 async function upload(e:FormEvent){
  e.preventDefault();const file=fileEl.current?.files?.[0];
  if(!selected||!file)return;
  if(!file.size||file.size>limit){setNotice({key:'fileError',error:true});return}
  const key=[file.name,file.size,file.lastModified].join('|');
  const id=pending.current?.expense===selected.id&&pending.current.key===key?pending.current.id:crypto.randomUUID();
  pending.current={expense:selected.id,key,id};
  await run(async()=>{
   const saved=await put<Attachment>('/'+selected.id+'/attachments/'+id+'?'+new URLSearchParams({name:file.name}),file,true);
   setSelected({...selected,attachments:[...(selected.attachments??[]).filter(f=>f.id!==id),saved]});
   if(fileEl.current)fileEl.current.value='';pending.current=null;setNotice({key:'attached'});
  },true);
 }
 async function changeArchive(value:boolean){
  if(value===archive||!await dismiss())return;
  setArchive(value);setSelected(null);setDraft(null);setDirty(false);setPage(0);
 }
 const canStart=cats.some(c=>c.active)&&suppliers.some(s=>s.active);
 return <section id="expenses" className="sales-workspace" aria-labelledby="expense-heading">
  <header className="sales-hero"><div><span className="eyebrow">{locale==='sl'?'PREJETI DOKUMENTI':'INCOMING DOCUMENTS'}</span><h1 id="expense-heading">{t.title}</h1><p>{t.intro}</p></div>
   {canWrite&&<button type="button" className="primary-button" disabled={busy||!canStart} onClick={()=>start()}><Icon name="plus"/>{t.newExpense}</button>}</header>
  {notice&&<p className={'feedback '+(notice.error?'error':'success')} role={notice.error?'alert':'status'}>{t[notice.key]}</p>}
  {canWrite&&!canStart&&<p className="credit-test-note">{!cats.some(c=>c.active)?t.noCategories:<>{t.noSuppliers} <a href="#partners">{t.partners}</a></>}</p>}
  <div className="expense-workspace">
   <div ref={detailEl} className="expense-detail" tabIndex={-1}>
    {draft?<form id="expense-editor" className="paper-card" onSubmit={save} aria-label={t.newExpense}>
     <fieldset disabled={busy} className="document-fields">
      <header className="paper-heading"><div><h2>{draft.version?t.edit:t.newExpense}</h2><p>{t.local}</p></div></header>
      <div className="finance-fields">
       <label>{t.supplier}<select id="expense-supplier" value={draft.supplierId} required onChange={e=>change({supplierId:e.target.value})}><option value="">{t.pick}</option>
        {!suppliers.some(s=>s.id===draft.supplierId)&&draft.supplierId&&<option value={draft.supplierId}>{selected?.supplier_name}</option>}
        {suppliers.filter(s=>s.active||s.id===draft.supplierId).map(s=><option key={s.id} value={s.id}>{s.name}{!s.active?' · '+t.inactive:''}</option>)}</select></label>
       <label>{t.category}<select id="expense-category" value={draft.categoryId} required onChange={e=>change({categoryId:e.target.value})}><option value="">{t.pick}</option>
        {cats.filter(c=>c.active||c.id===draft.categoryId).map(c=><option key={c.id} value={c.id}>{c.name}{!c.active?' · '+t.inactive:''}</option>)}</select></label>
       <label>{t.number}<input id="expense-number" maxLength={100} value={draft.documentNumber} onChange={e=>change({documentNumber:e.target.value})}/></label>
       <label>{t.amount}<input id="expense-amount" inputMode="decimal" maxLength={25} required value={draft.grossAmount} onChange={e=>change({grossAmount:e.target.value})}/></label>
       <label>{t.issued}<input type="date" min="1900-01-01" max="9998-12-31" required value={draft.documentDate} onChange={e=>change({documentDate:e.target.value})}/></label>
       <label>{t.due}<input type="date" min={draft.documentDate||'1900-01-01'} max="9998-12-31" value={draft.dueDate} onChange={e=>change({dueDate:e.target.value})}/></label>
       <label className="expense-wide">{t.description}<input id="expense-description" required maxLength={200} value={draft.description} onChange={e=>change({description:e.target.value})}/></label>
       <label className="expense-wide">{t.note}<textarea rows={2} maxLength={1000} value={draft.note} onChange={e=>change({note:e.target.value})}/></label>
      </div>
      <div className="finance-form-footer"><button type="button" className="secondary-button" onClick={async()=>{if(await dismiss()){setDraft(null);setDirty(false)}}}>{t.cancel}</button>
       <button className="primary-button" type="submit"><Icon name="check"/>{t.save}</button></div>
     </fieldset>
    </form>:selected?<div className="paper-card expense-summary">
     <header className="paper-heading"><div><p>{cats.find(c=>c.id===selected.category_id)?.name??selected.category_name}</p><h2>{selected.description}</h2></div>
      {selected.archived?<span className="pill">{t.archivedLabel}</span>:canWrite&&<button type="button" className="secondary-button" disabled={busy} onClick={()=>start(selected)}>{t.edit}</button>}</header>
     <div className="expense-total">{money(selected.gross_amount,locale)}</div>
     <dl><div><dt>{t.supplier}</dt><dd>{selected.supplier_name}</dd></div><div><dt>{t.number}</dt><dd>{selected.document_number||'–'}</dd></div>
      <div><dt>{t.issued}</dt><dd>{date(selected.document_date,locale)}</dd></div><div><dt>{t.due}</dt><dd>{selected.due_date?date(selected.due_date,locale):'–'}</dd></div></dl>
     {selected.note&&<p className="expense-note">{selected.note}</p>}
     <div className="expense-files"><h3>{t.attachments}</h3>
      {!selected.attachments?.length?<p>{t.noneAttached}</p>:<ul className="finance-history">
       {selected.attachments.map(f=><li key={f.id}><a href={root+'/'+selected.id+'/attachments/'+f.id} download={f.file_name}><Icon name="download" size={16}/>{f.file_name}</a>
        <small>{new Intl.NumberFormat(locale==='sl'?'sl-SI':'en-GB',{maximumFractionDigits:1}).format(f.size/1024)} KiB</small></li>)}</ul>}
      {canWrite&&!selected.archived&&(selected.attachments?.length??0)<10&&<form onSubmit={upload} className="expense-upload">
       <label>{t.attachHint}<input id="expense-file" type="file" ref={fileEl} disabled={busy} required accept=".pdf,.jpg,.jpeg,.png,application/pdf,image/jpeg,image/png"/></label>
       <button className="secondary-button" type="submit" disabled={busy}>{t.upload}</button>
      </form>}
     </div>
     {canWrite&&!selected.archived&&<button type="button" className="secondary-button" disabled={busy} onClick={archiveEntry}>{t.archive}</button>}
    </div>:<div className="paper-card expense-placeholder"><Icon name="invoice" size={28}/><p>{t.selectExpense}</p></div>}
   </div>
   <div className="paper-card expense-list">
    <header className="paper-heading"><h2>{t.ledger}</h2></header>
    <div className="credit-modes"><button className="secondary-button" type="button" aria-pressed={!archive} disabled={busy} onClick={()=>changeArchive(false)}>{t.active}</button>
     <button className="secondary-button" type="button" aria-pressed={archive} disabled={busy} onClick={()=>changeArchive(true)}>{t.archived}</button></div>
    <div className="expense-filters">
     <input id="expense-search" type="search" aria-label={t.search} placeholder={t.search} maxLength={100} value={search} onChange={e=>{setSearch(e.target.value);setPage(0)}}/>
     <select aria-label={t.category} value={category} onChange={e=>{setCategory(e.target.value);setPage(0)}}><option value="">{t.all}</option>{cats.map(c=><option key={c.id} value={c.id}>{c.name}</option>)}</select>
     <input aria-label={t.year} placeholder={t.year} type="text" inputMode="numeric" maxLength={4} value={year} onChange={e=>{setYear(e.target.value.replace(/\D/g,''));setPage(0)}}/>
    </div>
    <div className="document-pagination expense-export-actions">
    {(search||category||year)&&<button type="button" className="secondary-button" onClick={()=>{setSearch('');setCategory('');setYear('');setPage(0)}}>{t.clear}</button>}
    <button id="expense-xlsx" type="button" className="secondary-button" disabled={exporting||invalidYear}
     aria-describedby="expense-xlsx-hint" onClick={()=>void downloadExcel()}><Icon name="download"/>{exporting?x.loading:x.download}</button>
    </div>
    <p id="expense-xlsx-hint" className="credit-test-note">{invalidYear?x.invalid:x.hint}</p>
    {exportError&&<p className="feedback error" role="alert">{x[exportError]}</p>}
    {loading?<p className="loading" role="status">{t.loading}</p>:rows.length?<ul className="document-list">
     {rows.map(row=><li key={row.id}><button className={'document-row'+(selected?.id===row.id?' selected':'')} type="button" disabled={busy} onClick={()=>void open(row.id)}>
      <span className="document-identity"><strong>{row.description}</strong><small>{row.supplier_name}{row.document_number?' · '+row.document_number:''}</small><small>{row.category_name}</small></span>
      <span className="document-value"><strong>{money(row.gross_amount,locale)}</strong><small>{date(row.document_date,locale)}</small></span></button></li>)}</ul>:<p>{t.empty}</p>}
    {(page>0||rows.length===25)&&<div className="document-pagination">{page>0&&<button className="secondary-button" type="button" disabled={loading} onClick={()=>setPage(page-1)}>{t.prev}</button>}
     {rows.length===25&&<button className="secondary-button" type="button" disabled={loading} onClick={()=>setPage(page+1)}>{t.next}</button>}</div>}
   </div>
  </div>
  <div className="paper-card expense-categories">
   <header className="paper-heading"><h2>{t.categories}</h2>{canWrite&&<button className="secondary-button" type="button" disabled={busy||!!categoryForm}
    onClick={()=>setCategoryForm({id:crypto.randomUUID(),name:'',version:0,active:true})}><Icon name="plus"/>{t.addCategory}</button>}</header>
   {categoryForm&&<form id="expense-category-editor" onSubmit={saveCategory}>
    <label>{t.categoryName}<input autoFocus required maxLength={100} value={categoryForm.name} disabled={busy}
     onChange={e=>setCategoryForm({...categoryForm,name:e.target.value})}/></label>
    {categoryForm.version>0&&<label className="finance-checkbox"><input type="checkbox" checked={categoryForm.active} disabled={busy}
     onChange={e=>setCategoryForm({...categoryForm,active:e.target.checked})}/>{t.enabled}</label>}
    <div className="finance-form-footer"><button className="secondary-button" type="button" disabled={busy} onClick={()=>setCategoryForm(null)}>{t.cancel}</button>
     <button className="primary-button" type="submit" disabled={busy}>{t.save}</button></div>
   </form>}
   {!!cats.length&&<ul className="finance-history">{cats.map(c=><li key={c.id}><strong>{c.name}{c.active?'':' · '+t.inactive}</strong>
    {canWrite&&<button className="secondary-button" type="button" disabled={busy||!!categoryForm} onClick={()=>setCategoryForm({...c})}>{t.edit}</button>}</li>)}</ul>}
  </div>
 </section>;
}
