import {useEffect,useState} from 'react';
import {csrf} from './auth';
import type {Locale} from './i18n';
import './credit-batch.css';

type Choice={id:string;version:number;reason:string;amount:string};
type Page={rows:Choice[];hasNext:boolean};
type Result={result:'WITHIN_LIMIT'|'OVER_QUANTITY'|'ZERO_AMOUNT';rejectedDraft:string|null;sourcePosition:number|null;
 credits:{id:string;amount:string}[];total:string|null;remaining:string|null};
const labels={
 sl:{title:'Skupni pregled dobropisov',open:'Preveri več osnutkov',close:'Zapri pregled',instructions:'Izberi do 10 shranjenih osnutkov za ta račun. Vrstni red izbire določi porazdelitev centov, ne pa skupnega zneska.',
 pending:'Izračun upošteva samo izbrane osnutke, ne že izdanih dobropisov. Ničesar ne knjiži in ne rezervira.',check:'Izračunaj skupaj',loading:'Nalagam …',fail:'Pregleda ni bilo mogoče pripraviti.',stale:'Eden od osnutkov se je spremenil. Zapri pregled in znova odpri shranjeni osnutek.',
 exceeds:'Izbrane količine presegajo količino na izvirnem računu.',zero:'Eden od osnutkov bi po zaokroževanju znašal 0,00 €.',line:'Postavka',selected:'Vrstni red',total:'Skupaj za dobropis',remaining:'Preostanek po tem izračunu',previous:'Prejšnja stran',next:'Naslednja stran'},
 en:{title:'Combined credit review',open:'Check multiple drafts',close:'Close review',instructions:'Select up to 10 saved drafts for this invoice. Selection order determines how cents are allocated, not the combined total.',
 pending:'This calculation counts only selected drafts, not credits already issued. It does not post or reserve anything.',check:'Calculate combined total',loading:'Loading…',fail:'Could not prepare the review.',stale:'One of the drafts changed. Close the review and reopen the saved draft.',
 exceeds:'The selected quantities exceed the quantities on the original invoice.',zero:'One draft would be worth €0.00 after rounding.',line:'Line',selected:'Selection order',total:'Combined credit amount',remaining:'Remaining in this calculation',previous:'Previous page',next:'Next page'}
};

export function CreditBatch({root,source,mode,current,locale,lines,format}:{root:string;source:string;mode:string;current:Choice;
 locale:Locale;lines:readonly {position:number;description:string}[];format:(s:string)=>string}){
 const t=labels[locale],url=root+'/sources/'+source;
 const [open,setOpen]=useState(false),[page,setPage]=useState(0),[list,setList]=useState<Page|null>(null);
 const [choices,setChoices]=useState<Choice[]>([current]),[busy,setBusy]=useState(false),[result,setResult]=useState<Result|null>(null);
 const [error,setError]=useState<'fail'|'stale'|null>(null);
 useEffect(()=>{
  if(!open)return;
  const controller=new AbortController();
  setList(null);setError(null);
  fetch(url+'/drafts?mode='+mode+'&page='+page,{cache:'no-store',signal:controller.signal})
   .then(r=>{if(!r.ok)throw Error('load');return r.json() as Promise<Page>})
   .then(p=>{if(!controller.signal.aborted)setList(p)})
   .catch(()=>{if(!controller.signal.aborted)setError('fail')});
  return()=>controller.abort();
 },[open,page,url,mode]);
 function toggle(c:Choice){
  setResult(null);setError(null);
  setChoices(v=>v.some(x=>x.id===c.id)?v.filter(x=>x.id!==c.id):v.length<10?[...v,c]:v);
 }
 async function calculate(){
  if(!choices.length||busy)return;
  setBusy(true);setError(null);setResult(null);
  try{
   const token=await csrf();
   const response=await fetch(url+'/batch-preview',{method:'POST',cache:'no-store',
    headers:{[token.headerName]:token.token,'Content-Type':'application/json'},
    body:JSON.stringify({mode,drafts:choices.map(({id,version})=>({id,version}))})});
   if(!response.ok)throw Error(String(response.status));
   setResult(await response.json() as Result);
  }catch(e){setError((e as Error).message==='409'?'stale':'fail')}
  finally{setBusy(false)}
 }
 const blockedLine=result?.sourcePosition==null?undefined:lines.find(line=>line.position===result.sourcePosition);
 return <div id="credit-batch" className="paper-card credit-batch">
  <header className="paper-heading"><h2>{t.title}</h2></header>
  <button type="button" className="secondary-button" disabled={busy} aria-expanded={open} aria-controls="credit-batch-details" onClick={()=>{
   setOpen(!open);setPage(0);setChoices([current]);setResult(null);setError(null);
  }}>{open?t.close:t.open}</button>
  <div id="credit-batch-details" hidden={!open}>
   <p>{t.instructions}</p>
   <fieldset disabled={busy}>
    {list?<><ul className="credit-batch-options">{list.rows.map(c=>{
     const selected=choices.findIndex(x=>x.id===c.id);
     return <li key={c.id}><label><input type="checkbox" checked={selected>=0} disabled={selected<0&&choices.length>=10}
       onChange={()=>toggle(c)}/><span>{c.reason}</span><small>{format(c.amount)}</small></label></li>;
    })}</ul>
     <div className="document-pagination">{page>0&&<button type="button" className="secondary-button" onClick={()=>setPage(page-1)}>{t.previous}</button>}
      {list.hasNext&&<button type="button" className="secondary-button" onClick={()=>setPage(page+1)}>{t.next}</button>}</div>
    </>:!error&&<p role="status">{t.loading}</p>}
    {!!choices.length&&<div className="credit-batch-selected"><strong>{t.selected} ({choices.length}/10)</strong>
     <ol>{choices.map(c=><li key={c.id}><span>{c.reason}</span><button type="button" className="secondary-button"
      aria-label={locale==='sl'?'Odstrani: '+c.reason:'Remove: '+c.reason} onClick={()=>toggle(c)}>×</button></li>)}</ol>
    </div>}
    <button id="credit-batch-calculate" className="primary-button" type="button" disabled={!choices.length||!list} onClick={()=>void calculate()}>{busy?t.loading:t.check}</button>
   </fieldset>
   <p className="credit-test-note">{t.pending}</p>
   {error&&<p className="feedback error" role="alert">{t[error]}</p>}
   {result&&result.result!=='WITHIN_LIMIT'&&<div className="feedback error" role="alert">
    <strong>{result.result==='OVER_QUANTITY'?t.exceeds:t.zero}</strong>
    <p>{choices.find(c=>c.id===result.rejectedDraft)?.reason}</p>
    {result.sourcePosition!==null&&<p data-credit-batch-blocked-line>
     {t.line} {result.sourcePosition+1}{blockedLine&&': '+blockedLine.description}
    </p>}
   </div>}
   {result?.result==='WITHIN_LIMIT'&&<div className="credit-batch-result" role="status">
    <dl>{result.credits.map(c=><div key={c.id}><dt>{choices.find(x=>x.id===c.id)?.reason}</dt><dd>{format(c.amount)}</dd></div>)}
     <div><dt><strong>{t.total}</strong></dt><dd data-credit-batch-total>{format(result.total!)}</dd></div>
     <div><dt>{t.remaining}</dt><dd>{format(result.remaining!)}</dd></div>
    </dl>
   </div>}
  </div>
 </div>;
}
