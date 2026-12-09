import {useConfirm} from './confirmation-dialog';
import {useEffect,useRef,useState,type FormEvent} from 'react';
import {csrf} from './auth';
import {Icon} from './icons';
import {type Locale} from './i18n';

type Kind='ORIGINAL'|'CORRECTION';
type Slot='RETURN_COPY'|'RECEIPT';
type Attachment={slot:Slot;file_name:string;format:'XML'|'PDF';sha256:string;size:number};
type Filing={id:string;kind:Kind;edp_reference:string;filed_on:string;review_revision:number|null;prior_id:string|null;
 prior_reference:string|null;note:string;invalid_reason:string|null;invalidated_at:string|null;files?:Attachment[]};
type Page={rows:Filing[];hasNext:boolean};
type Draft={id:string;kind:Kind;edpReference:string;filedOn:string;reviewRevision:number|null;priorId:string|null;priorRef:string;note:string};
const limit=8*1024*1024;
const copy={
 sl:{title:'Arhiv oddanih obračunov',intro:'Za obračune, ki si jih že oddal v eDavkih. MyBiz ničesar ne odda in ne preverja statusa pri FURS-u.',
 new:'Dodaj oddani obračun',newCorrection:'Dodaj popravek tega obračuna',register:'Oddani obračuni',ref:'Številka dokumenta EDP',search:'Išči po številki EDP',
 filed:'Datum oddaje',kind:'Vrsta dokumenta',ORIGINAL:'Prvotni obračun',CORRECTION:'Popravek',prior:'Povezan prejšnji obračun',
 review:'Povezava z delovnim pregledom',revision:'Različica',link:'Poveži z odprto različico pregleda',note:'Opomba',save:'Shrani zapis',cancel:'Prekliči',
 open:'Izberi obračun za podrobnosti in datoteke.',empty:'Za to leto ni zadetkov.',loading:'Nalagam …',retry:'Poskusi znova',next:'Naprej',prev:'Nazaj',
 files:'Datoteke iz eDavkov',RETURN_COPY:'Kopija oddanega obračuna',RECEIPT:'Digitalna povratnica',formatReturn:'PDF ali XML · do 8 MiB',
 formatReceipt:'Izvirna datoteka XML · do 8 MiB',download:'Prenesi',upload:'Shrani datoteko',notStored:'Še ni shranjeno',
 receiptHelp:'Povratnico shraniš v eDavkih pri vloženem dokumentu. MyBiz ohrani izvirne datoteke, ne preverja pa podpisa.',
 invalid:'Napačen zapis',invalidate:'Označi zapis kot napačen',invalidReason:'Razlog',invalidateSave:'Potrdi oznako',
 invalidateHelp:'To označi le lokalni zapis. Datoteke ostanejo, oddaje v eDavkih ne razveljavi.',
 saved:'Zapis o oddaji je shranjen.',attached:'Datoteka je shranjena.',invalidated:'Zapis je označen kot napačen.',
 error:'Podatkov ni bilo mogoče naložiti ali shraniti.',conflict:'Ta številka EDP že obstaja, datoteka je že shranjena ali pa je zapis označen kot napačen.',
 bad:'Preveri številko EDP, datum oddaje in izbrane povezave.',fileError:'Izberi datoteko ustrezne vrste in velikosti do 8 MiB.',discard:'Želiš zavreči neshranjene spremembe?'},
 en:{title:'Filed returns archive',intro:'For returns you already filed in eDavki. MyBiz does not submit anything or check filing status with FURS.',
 new:'Record a filed return',newCorrection:'Record a correction to this return',register:'Filed returns',ref:'EDP document number',search:'Search by EDP number',
 filed:'Filing date',kind:'Document type',ORIGINAL:'Original return',CORRECTION:'Correction',prior:'Linked prior filing',
 review:'Working review link',revision:'Revision',link:'Link to open review revision',note:'Note',save:'Save record',cancel:'Cancel',
 open:'Select a filing for details and files.',empty:'No returns match for this year.',loading:'Loading…',retry:'Retry',next:'Next',prev:'Previous',
 files:'Files from eDavki',RETURN_COPY:'Filed return copy',RECEIPT:'Digital receipt',formatReturn:'PDF or XML · up to 8 MiB',
 formatReceipt:'Original XML file · up to 8 MiB',download:'Download',upload:'Save file',notStored:'Not stored yet',
 receiptHelp:'Save the receipt from the filed document in eDavki. MyBiz keeps the original files without checking their signatures.',
 invalid:'Mistaken record',invalidate:'Flag as mistaken',invalidReason:'Reason',invalidateSave:'Confirm flag',
 invalidateHelp:'This only flags the local record. Files stay available and the eDavki filing is not changed.',
 saved:'Filing record saved.',attached:'File stored.',invalidated:'Record flagged as mistaken.',
 error:'Could not load or save the records.',conflict:'This EDP number already exists, the file is already stored, or the record is flagged as mistaken.',
 bad:'Check the EDP number, filing date and linked records.',fileError:'Choose a supported file type up to 8 MiB.',discard:'Discard your unsaved changes?'}
};
const today=()=>new Intl.DateTimeFormat('sv-SE',{timeZone:'Europe/Ljubljana'}).format(new Date());
function date(value:string,locale:Locale){
 return new Intl.DateTimeFormat(locale==='sl'?'sl-SI':'en-GB',{timeZone:'UTC',dateStyle:'medium'}).format(new Date(value+'T00:00:00Z'));
}

export function FilingArchive({org,year,revision,locale,canWrite,active,onDirtyChange}:{org:string;year:number;revision:number;locale:Locale;canWrite:boolean;active:boolean;onDirtyChange:(dirty:boolean)=>void}){
 const ask=useConfirm();
 const t=copy[locale],root='/api/v1/organizations/'+org+'/tax/filing-archive/'+year;
 const [result,setResult]=useState<Page>({rows:[],hasNext:false}),[page,setPage]=useState(0),[q,setQ]=useState(''),[refresh,reload]=useState(0);
 const [selected,setSelected]=useState<Filing|null>(null),[draft,setDraft]=useState<Draft|null>(null),[dirty,setDirty]=useState(false);
 const [busy,setBusy]=useState(false),[loading,setLoading]=useState(false),[failed,setFailed]=useState(false);
 const [reason,setReason]=useState('');
 const [notice,setNotice]=useState<{key:keyof typeof t;error?:boolean}|null>(null);
 const detail=useRef<HTMLDivElement>(null);
 useEffect(()=>{onDirtyChange(dirty);return()=>onDirtyChange(false)},[dirty,onDirtyChange]);

 async function get<T>(path:string,signal?:AbortSignal):Promise<T>{
  const r=await fetch(root+path,{cache:'no-store',signal});if(!r.ok)throw Error(String(r.status));return r.json();
 }
 async function put<T>(path:string,body:unknown,file=false):Promise<T>{
  const token=await csrf();
  const r=await fetch(root+path,{method:'PUT',cache:'no-store',headers:{[token.headerName]:token.token,
   'Content-Type':file?'application/octet-stream':'application/json'},body:file?body as File:JSON.stringify(body)});
  if(!r.ok)throw Error(String(r.status));return r.json();
 }
 useEffect(()=>{
  if(!active)return;
  const abort=new AbortController();setFailed(false);setLoading(true);
  const params=new URLSearchParams({q:q.trim(),page:String(page)});
  const timer=window.setTimeout(()=>get<Page>('?'+params,abort.signal)
   .then(x=>{if(!abort.signal.aborted)setResult(x)})
   .catch(()=>{if(!abort.signal.aborted)setFailed(true)})
   .finally(()=>{if(!abort.signal.aborted)setLoading(false)}),140);
  return()=>{clearTimeout(timer);abort.abort()};
 },[root,active,q,page,refresh]);
 function focus(){requestAnimationFrame(()=>detail.current?.focus())}
 async function leave(){return !dirty||await ask(t.discard,'discard')}
 async function start(prior?:Filing){
  if(!await leave())return;
  setNotice(null);setDirty(false);
  setDraft({id:crypto.randomUUID(),kind:prior?'CORRECTION':'ORIGINAL',edpReference:'',filedOn:today(),
   reviewRevision:null,priorId:prior?.id??null,priorRef:prior?.edp_reference??'',note:''});focus();
 }
 function patch(values:Partial<Draft>){if(draft){setDraft({...draft,...values});setDirty(true)}}
 async function run(action:()=>Promise<void>){
  if(busy)return;setBusy(true);setNotice(null);
  try{await action()}catch(error){
   const code=(error as Error).message;
   setNotice({error:true,key:code==='409'?'conflict':code==='400'?'bad':code==='413'||code==='415'?'fileError':'error'});
  }finally{setBusy(false)}
 }
 async function open(id:string){
  if(!await leave())return;
  await run(async()=>{setSelected(await get<Filing>('/'+id));setDraft(null);setDirty(false);setReason('');focus()});
 }
 async function save(e:FormEvent){
  e.preventDefault();if(!draft)return;
  await run(async()=>{
   const {id,priorRef:_,...value}=draft;
   setSelected(await put<Filing>('/'+id,value));setDraft(null);setDirty(false);setReason('');setQ('');setPage(0);
   reload(x=>x+1);setNotice({key:'saved'});focus();
  });
 }
 async function chooseFile(e:FormEvent<HTMLFormElement>,slot:Slot){
  e.preventDefault();if(!selected)return;
  const field=e.currentTarget.elements.namedItem('upload') as HTMLInputElement|null;
  const file=field?.files?.[0];
  if(!file?.size||file.size>limit){setNotice({key:'fileError',error:true});return}
  await run(async()=>{
   setSelected(await put<Filing>('/'+selected.id+'/files/'+slot+'?'+new URLSearchParams({name:file.name}),file,true));
   setNotice({key:'attached'});
  });
 }
 async function flag(e:FormEvent){
  e.preventDefault();if(!selected)return;
  await run(async()=>{setSelected(await put<Filing>('/'+selected.id+'/invalidate',{reason}));setReason('');
   reload(x=>x+1);setNotice({key:'invalidated'});focus()});
 }

 return <div id="tax-filing-archive" className="filing-archive" tabIndex={-1}>
  <header className="paper-heading filing-heading"><div><h2>{t.title} · {year}</h2><p>{t.intro}</p></div>
   {canWrite&&<button type="button" className="primary-button" disabled={busy} onClick={()=>start()}><Icon name="plus"/>{t.new}</button>}</header>
  {notice&&<p className={'feedback '+(notice.error?'error':'success')} role={notice.error?'alert':'status'}>{t[notice.key]}</p>}
  <div className="expense-workspace">
   <div ref={detail} className="expense-detail" tabIndex={-1}>
    {draft?<form id="filing-editor" className="paper-card" onSubmit={save} aria-label={t.new}>
     <fieldset disabled={busy} className="document-fields">
      <header className="paper-heading"><div><h2>{draft.priorId?t.newCorrection:t.new}</h2>{draft.priorRef&&<p>{t.prior}: {draft.priorRef}</p>}</div></header>
      <div className="finance-fields">
       <label>{t.ref}<input id="filing-ref" maxLength={65} placeholder="EDP-…" required value={draft.edpReference}
        onChange={e=>patch({edpReference:e.target.value})}/></label>
       <label>{t.filed}<input id="filing-date" type="date" min={year+'-01-01'} max={today()} required value={draft.filedOn}
        onChange={e=>patch({filedOn:e.target.value})}/></label>
       <label className="expense-wide">{t.kind}<select id="filing-kind" value={draft.kind} disabled={!!draft.priorId}
        onChange={e=>patch({kind:e.target.value as Kind})}><option value="ORIGINAL">{t.ORIGINAL}</option><option value="CORRECTION">{t.CORRECTION}</option></select></label>
       <label className="expense-wide">{t.note}<textarea rows={2} maxLength={400} value={draft.note} onChange={e=>patch({note:e.target.value})}/></label>
      </div>
      {(revision>0||draft.reviewRevision)&&<label className="tax-confirm"><input id="filing-link-review" type="checkbox" checked={draft.reviewRevision!==null}
       onChange={e=>patch({reviewRevision:e.target.checked?revision:null})}/>{t.link} ({t.revision} {draft.reviewRevision??revision})</label>}
      <div className="finance-form-footer"><button type="button" className="secondary-button" onClick={async()=>{if(await leave()){setDraft(null);setDirty(false);focus()}}}>{t.cancel}</button>
       <button className="primary-button" type="submit"><Icon name="check"/>{t.save}</button></div>
     </fieldset>
    </form>:selected?<div className="paper-card expense-summary filing-summary">
     <header className="paper-heading"><div><p>{t[selected.kind]} · {date(selected.filed_on,locale)}</p><h2>{selected.edp_reference}</h2></div>
      {selected.invalid_reason&&<span className="pill">{t.invalid}</span>}</header>
     {selected.prior_reference&&<p>{t.prior}: <strong>{selected.prior_reference}</strong></p>}
     {selected.review_revision&&<p>{t.review}: <strong>{t.revision} {selected.review_revision}</strong></p>}
     {selected.note&&<p className="expense-note">{selected.note}</p>}
     {selected.invalid_reason&&<p className="expense-note">{t.invalidReason}: {selected.invalid_reason}</p>}
     <div className="expense-files"><h3>{t.files}</h3><p className="filing-hint">{t.receiptHelp}</p>
      {(['RETURN_COPY','RECEIPT'] as const).map(slot=>{
       const file=selected.files?.find(f=>f.slot===slot);
       return <div className="filing-file" key={selected.id+'-'+slot}><strong>{t[slot]}</strong>
        {file?<a className="secondary-button" href={root+'/'+selected.id+'/files/'+slot} download={file.file_name}>
         <Icon name="download" size={16}/>{file.file_name}</a>
         :canWrite&&!selected.invalid_reason?<form className="expense-upload" onSubmit={e=>void chooseFile(e,slot)}>
          <label>{slot==='RECEIPT'?t.formatReceipt:t.formatReturn}<input id={'filing-file-'+slot} name="upload" type="file" required disabled={busy}
           accept={slot==='RECEIPT'?'.xml,application/xml,text/xml':'.pdf,.xml,application/pdf,application/xml,text/xml'}/></label>
          <button type="submit" className="secondary-button" disabled={busy}>{t.upload}</button>
         </form>:<p>{t.notStored}</p>}
       </div>
      })}
     </div>
     {canWrite&&!selected.invalid_reason&&<>
      <button type="button" className="secondary-button" disabled={busy} onClick={()=>start(selected)}>{t.newCorrection}</button>
      <details className="finance-void"><summary>{t.invalidate}</summary><p>{t.invalidateHelp}</p>
       <form onSubmit={flag}><label>{t.invalidReason}<input id="filing-reason" maxLength={400} required value={reason} onChange={e=>setReason(e.target.value)}/></label>
        <button type="submit" className="secondary-button" disabled={busy}>{t.invalidateSave}</button></form></details>
     </>}
    </div>:<div className="paper-card expense-placeholder"><Icon name="tax" size={28}/><p>{t.open}</p></div>}
   </div>
   <div className="paper-card expense-list">
    <header className="paper-heading"><h2>{t.register}</h2></header>
    <div className="expense-filters"><input id="filing-search" type="search" aria-label={t.search} placeholder={t.search} maxLength={65} value={q}
     onChange={e=>{setQ(e.target.value);setPage(0)}}/></div>
    {loading?<p className="loading" role="status">{t.loading}</p>:failed?<><p role="alert">{t.error}</p><button className="secondary-button" type="button"
     onClick={()=>reload(x=>x+1)}>{t.retry}</button></>:result.rows.length?<ul className="document-list">
      {result.rows.map(row=><li key={row.id}><button className={'document-row'+(selected?.id===row.id?' selected':'')} type="button" disabled={busy} onClick={()=>void open(row.id)}>
       <span className="document-identity"><strong>{row.edp_reference}</strong><small>{date(row.filed_on,locale)}</small></span>
       <span className="document-value"><strong>{t[row.kind]}</strong>{row.invalid_reason&&<small>{t.invalid}</small>}</span>
      </button></li>)}</ul>:<p>{t.empty}</p>}
    {!loading&&!failed&&(page>0||result.hasNext)&&<div className="document-pagination">{page>0&&<button type="button" className="secondary-button" onClick={()=>setPage(page-1)}>{t.prev}</button>}
     {result.hasNext&&<button type="button" className="secondary-button" onClick={()=>setPage(page+1)}>{t.next}</button>}</div>}
   </div>
  </div>
 </div>;
}
