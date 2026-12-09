import {useConfirm} from './confirmation-dialog';
import {useEffect,useRef,useState,type FormEvent} from 'react';
import {csrf} from './auth';
import {Icon} from './icons';
import {CreditBatch} from './credit-batch';
import {type Locale} from './i18n';

type Mode='OFFICIAL'|'TEST';
type Invoice={id:string;reference:string;issuedOn:string;buyer:string;total:string};
type SourceLine={position:number;description:string;unit:string;quantity:string;maximum:string};
type Source={mode:Mode;invoice:Invoice;lines:SourceLine[]};
type Draft={id:string;source:Source;reason:string;creditTotal:string;version:number;lines:{position:number;quantity:string;amount:string}[]};
type Row={id:string;reference:string;buyer:string;creditTotal:string;version:number};
type Editor={id:string;source:Source;reason:string;version:number;selected:Record<number,string>};

const labels={
 sl:{title:'Dobropisi',intro:'Pripravi osnutek dobropisa iz zaklenjenih postavk izvirnega računa.',new:'Nov osnutek',real:'Izdani računi',test:'Testni računi',choose:'Izberi izvirni račun',emptyReal:'Izdani računi za dobropis še niso na voljo.',emptyTest:'Najprej izdaj testni račun.',emptyDraft:'V tem načinu še ni osnutkov.',pick:'Izberi račun',saved:'Shranjeni osnutki',source:'Izvirni račun',issued:'Datum izvirnika',buyer:'Kupec',originalTotal:'Znesek izvirnika',full:'Uporabi vse količine',reason:'Razlog za dobropis',reasonHint:'Na primer: del storitve ni bil izveden.',items:'Postavke za dobropis',quantity:'Količina za dobropis',limit:'Največ',sourceQuantity:'Količina na izvirniku',total:'Znesek dobropisa',save:'Shrani osnutek',saving:'Shranjujem …',success:'Osnutek dobropisa je shranjen.',stale:'Osnutek se je spremenil drugje. Odpri ga znova.',error:'Osnutka ni bilo mogoče naložiti ali shraniti.',unsupported:'Ta izvirnik ni podprt.',invalid:'Vnesi razlog in količine v dovoljenem obsegu. Znesek dobropisa mora biti večji od nič.',noEffect:'Osnutek ne spremeni izvirnika ali finančnih evidenc in se ne pošlje.',testNote:'Samo za test. Ni veljaven dokument.',openTest:'Odpri testni izvirnik',openOriginal:'Odpri izvirni račun (nov zavihek)',discard:'Neshranjene spremembe želiš zavreči?',previous:'Prejšnja stran',next:'Naslednja stran',loading:'Nalagam …',draftStatus:'Osnutek'},
 en:{title:'Credit notes',intro:'Prepare a draft credit note from the original invoice’s locked line items.',new:'New credit draft',real:'Booked invoices',test:'Test invoices',choose:'Choose the original invoice',emptyReal:'No booked invoices are available for a credit note yet.',emptyTest:'Issue a test invoice first.',emptyDraft:'There are no drafts in this mode yet.',pick:'Select an invoice',saved:'Saved drafts',source:'Original invoice',issued:'Original issue date',buyer:'Customer',originalTotal:'Original amount',full:'Use all quantities',reason:'Reason for the credit',reasonHint:'For example: part of the service was not delivered.',items:'Lines to credit',quantity:'Quantity to credit',limit:'Maximum',sourceQuantity:'Original quantity',total:'Credit amount',save:'Save credit draft',saving:'Saving…',success:'Credit note draft saved.',stale:'The draft changed elsewhere. Reopen it before editing.',error:'Could not load or save the draft.',unsupported:'This invoice is not supported.',invalid:'Enter a reason and quantities within the allowed range. The credit amount must be positive.',noEffect:'The draft does not change the original or financial records, and it is not sent.',testNote:'For testing only. Not a valid document.',openTest:'Open original test invoice',openOriginal:'Open original invoice (new tab)',discard:'Discard your unsaved changes?',previous:'Previous page',next:'Next page',loading:'Loading…',draftStatus:'Draft'}
};

function units(value:string,scale:number):bigint {
 const [before,after='']=value.split('.');
 if(!/^\d+$/.test(before)||!/^\d*$/.test(after)||after.length>scale||value.split('.').length>2)throw Error('decimal');
 return BigInt(before+after.padEnd(scale,'0'));
}
const compact=(v:string)=>v.includes('.')?v.replace(/0+$/,'').replace(/\.$/,''):v;
function money(cents:bigint|null,locale:Locale){
 if(cents===null)return '–';
 const whole=String(cents/100n).replace(/\B(?=(\d{3})+(?!\d))/g,locale==='sl'?'.':',');
 const fraction=String(cents%100n).padStart(2,'0');
 return locale==='sl'?whole+','+fraction+' €':'€'+whole+'.'+fraction;
}
function lineCredit(line:SourceLine,value:string|undefined){
 if(!value)return 0n;
 const quantity=units(value,4),source=units(line.quantity,4);
 if(quantity>source||source<=0n)throw Error('quantity');
 return (units(line.maximum,2)*quantity+source/2n)/source;
}
function computed(source:Source,selected:Editor['selected']){
 try{return source.lines.reduce((a,line)=>a+lineCredit(line,selected[line.position]),0n)}
 catch{return null}
}
function displayDate(s:string,locale:Locale){
 const dt=new Date(s+'T00:00:00Z');
 return Number.isNaN(dt.getTime())?'–':new Intl.DateTimeFormat(locale==='sl'?'sl-SI':'en-GB',{dateStyle:'medium',timeZone:'UTC'}).format(dt);
}
function creditLabel(l:SourceLine,v:string|undefined,locale:Locale){try{return money(lineCredit(l,v),locale)}catch{return '–'}}

export function Credits({org,locale,canWrite}:{org:string;locale:Locale;canWrite:boolean}){
 const ask=useConfirm();
 const t=labels[locale], root='/api/v1/organizations/'+org+'/credit-note-drafts';
 const handledSource=useRef('');
 const [mode,setMode]=useState<Mode>('OFFICIAL'),[testSources,setTestSources]=useState(false);
 const [sources,setSources]=useState<Invoice[]>([]),[rows,setRows]=useState<Row[]>([]);
 const [sourcePage,setSourcePage]=useState(0),[listPage,setListPage]=useState(0),[loading,setLoading]=useState(true);
 const [editing,setEditing]=useState<Editor|null>(null),[busy,setBusy]=useState(false),[dirty,setDirty]=useState(false);
 const [notice,setNotice]=useState<'success'|'stale'|'error'|'unsupported'|'invalid'|null>(null);
 async function api<T>(url:string,options:RequestInit={}):Promise<T>{
  const response=await fetch(root+url,{cache:'no-store',...options});
  if(!response.ok)throw Error(String(response.status));
  return response.json();
 }
 useEffect(()=>{let active=true;
  api<{testSources:boolean}>('/capabilities').then(x=>{if(active)setTestSources(x.testSources)}).catch(()=>{if(active)setNotice('error')});
  return()=>{active=false};
 },[org]);
 useEffect(()=>{let active=true;setLoading(true);
  Promise.all([api<Invoice[]>('/sources?mode='+mode+'&page='+sourcePage),api<Row[]>('?mode='+mode+'&page='+listPage)])
    .then(([a,b])=>{if(active){setSources(a);setRows(b)}}).catch(()=>{if(active)setNotice('error')}).finally(()=>{if(active)setLoading(false)});
  return()=>{active=false};
 },[org,mode,sourcePage,listPage]);
 async function canReplace(){return !dirty||await ask(t.discard,'discard')}
 async function switchMode(next:Mode){
  if(mode===next||busy||!await canReplace())return;
  setSources([]);setRows([]);setSourcePage(0);setListPage(0);setEditing(null);setMode(next);setDirty(false);setNotice(null);
 }
 function edit(p:Partial<Editor>){setEditing(e=>e?{...e,...p}:e);setDirty(true);setNotice(null)}
 function restore(d:Draft){
  setEditing({id:d.id,source:d.source,reason:d.reason,version:d.version,
   selected:Object.fromEntries(d.lines.map(l=>[l.position,compact(l.quantity)]))});setDirty(false);
 }
 useEffect(()=>{
  if(!canWrite)return;
  function followSource(){
   const match=/^#credits\/([0-9a-f]{8}-(?:[0-9a-f]{4}-){3}[0-9a-f]{12})$/i.exec(location.hash);
   if(!match){handledSource.current='';return;}
   if(busy||handledSource.current===match[1])return;
   handledSource.current=match[1];
   void start(match[1],'OFFICIAL');
  }
  window.addEventListener('hashchange',followSource);followSource();
  return()=>window.removeEventListener('hashchange',followSource);
 },[org,canWrite,busy,dirty,mode]);
 async function start(id:string,sourceMode:Mode=mode){
  if(!id||busy||!canWrite||!await canReplace())return;
  setBusy(true);setNotice(null);
  try{
   const source=await api<Source>('/sources/'+id+'?mode='+sourceMode);
   if(sourceMode!==mode){setMode(sourceMode);setSourcePage(0);setListPage(0);}
   setEditing({id:crypto.randomUUID(),source,reason:'',version:0,selected:{}});setDirty(false);
  }catch(e){setNotice(e instanceof Error&&e.message==='422'?'unsupported':'error')}
  finally{setBusy(false)}
 }
 async function open(id:string){
  if(busy||!await canReplace())return;
  setBusy(true);setNotice(null);
  try{restore(await api<Draft>('/'+id))}
  catch{setNotice('error')}finally{setBusy(false)}
 }
 async function clear(){
  if(!await canReplace())return;
  setEditing(null);setDirty(false);setNotice(null);
 }
 async function save(e:FormEvent){
  e.preventDefault();
  if(!editing||busy||!canWrite)return;
  const amount=computed(editing.source,editing.selected);
  if(!amount||!editing.reason.trim()){setNotice('invalid');return}
  const lines=editing.source.lines.flatMap(line=>{
   const quantity=editing.selected[line.position];return quantity&&units(quantity,4)>0n?[{position:line.position,quantity}]:[];
  });
  setBusy(true);setNotice(null);
  try{
   const token=await csrf();
   const saved=await api<Draft>('/'+editing.id,{method:'PUT',headers:{'Content-Type':'application/json',[token.headerName]:token.token},
    body:JSON.stringify({version:editing.version,mode,sourceId:editing.source.invoice.id,reason:editing.reason,lines})});
   restore(saved);setNotice('success');
   if(listPage===0)setRows(await api<Row[]>('?mode='+mode));else setListPage(0);
  }catch(err){
   const code=err instanceof Error?err.message:'';
   setNotice(code==='409'?'stale':code==='422'?'unsupported':code==='400'?'invalid':'error');
  }finally{setBusy(false)}
 }
 const total=editing?computed(editing.source,editing.selected):null;
 return <section id="credits" className="sales-workspace" aria-labelledby="credits-heading">
  <header className="sales-hero"><div><span className="eyebrow">{locale==='sl'?'PRODAJA':'SALES'}</span><h1 id="credits-heading">{t.title}</h1><p>{t.intro}</p></div>
   {canWrite&&editing&&<button className="primary-button" type="button" onClick={clear} disabled={busy}><Icon name="plus"/>{t.new}</button>}</header>
  {testSources&&<div className="credit-modes"><button className="secondary-button" type="button" aria-pressed={mode==='OFFICIAL'} onClick={()=>switchMode('OFFICIAL')} disabled={busy}>{t.real}</button>
   <button className="secondary-button" type="button" aria-pressed={mode==='TEST'} onClick={()=>switchMode('TEST')} disabled={busy}>{t.test}</button></div>}
  {mode==='TEST'&&<p className="credit-test-note">{t.testNote}</p>}
  {notice&&<p className={notice==='success'?'feedback success':'feedback error'} role={notice==='success'?'status':'alert'}>{t[notice]}</p>}
  {loading?<p className="loading" role="status">{t.loading}</p>:<>
   {!!rows.length&&<div className="saved-documents"><h2>{t.saved}</h2><ul className="document-list">{rows.map(row=><li key={row.id}><button className={editing?.id===row.id?'document-row selected':'document-row'} aria-pressed={editing?.id===row.id} type="button" onClick={()=>void open(row.id)} disabled={busy}>
    <span className="document-icon"><Icon name="credit"/></span><span className="document-identity"><strong>{row.buyer}</strong><small>{row.reference}</small></span><span className="document-value"><strong>{money(units(row.creditTotal,2),locale)}</strong><small>{t.draftStatus}</small></span><Icon name="arrow" size={16}/>
   </button></li>)}</ul>{(listPage>0||rows.length===25)&&<div className="document-pagination">{listPage>0&&<button className="secondary-button" type="button" onClick={()=>setListPage(listPage-1)}>{t.previous}</button>}{rows.length===25&&<button className="secondary-button" type="button" onClick={()=>setListPage(listPage+1)}>{t.next}</button>}</div>}</div>}
   {canWrite&&!editing&&<div className="paper-card credit-source-picker"><h2>{t.choose}</h2>
    {!sources.length?<p>{mode==='TEST'?t.emptyTest:t.emptyReal}</p>:<select aria-label={t.choose} value="" disabled={busy} onChange={e=>void start(e.target.value)}>
     <option value="">{t.pick}</option>{sources.map(s=><option key={s.id} value={s.id}>{s.reference} · {s.buyer} · {displayDate(s.issuedOn,locale)}</option>)}
    </select>}
    {(sourcePage>0||sources.length===25)&&<div className="document-pagination">{sourcePage>0&&<button className="secondary-button" type="button" onClick={()=>setSourcePage(sourcePage-1)}>{t.previous}</button>}{sources.length===25&&<button className="secondary-button" type="button" onClick={()=>setSourcePage(sourcePage+1)}>{t.next}</button>}</div>}
   </div>}
   {!canWrite&&!rows.length&&<p>{t.emptyDraft}</p>}
  </>}
  {editing&&<div className="document-workbench">
   <form id="credit-editor" className="invoice-form" onSubmit={save}><fieldset className="document-fields" disabled={busy||!canWrite}>
    <div className="paper-card credit-original"><header className="paper-heading"><h2>{t.source}</h2><span className="pill">{editing.source.invoice.reference}</span></header>
     <p><strong>{editing.source.invoice.buyer}</strong> · {displayDate(editing.source.invoice.issuedOn,locale)}</p>
     {editing.source.mode==='TEST'
      ?<a href={'#invoice-drafts/'+editing.source.invoice.id}>{t.openTest}</a>
      :<a href={'#booked-invoice/'+editing.source.invoice.id} target="_blank" rel="noopener noreferrer">{t.openOriginal}</a>}
     <label>{t.reason}<textarea required maxLength={1000} rows={2} placeholder={t.reasonHint} value={editing.reason} onChange={e=>edit({reason:e.target.value})}/></label>
    </div>
    <div className="paper-card document-items"><header className="paper-heading"><h2>{t.items}<span className="count-pill">{editing.source.lines.length}</span></h2>
     {canWrite&&<button className="secondary-button" type="button" onClick={()=>edit({selected:Object.fromEntries(editing.source.lines.map(l=>[l.position,compact(l.quantity)]))})}>{t.full}</button>}
    </header>
    <div className="line-list">{editing.source.lines.map(l=><div className="line-card credit-line" key={l.position}>
     <div><strong>{l.description}</strong><p>{t.sourceQuantity}: {compact(l.quantity)} {l.unit} · {t.limit}: {money(units(l.maximum,2),locale)}</p></div>
     <label>{t.quantity}<input type="number" step="0.0001" min="0" max={l.quantity} value={editing.selected[l.position]??''}
      onChange={e=>edit({selected:{...editing.selected,[l.position]:e.target.value}})}/></label>
     <strong className="credit-line-amount">{creditLabel(l,editing.selected[l.position],locale)}</strong>
    </div>)}</div></div>
   </fieldset></form>
   <div className="document-rail"><div className="total-summary" aria-live="polite">
    <span className="eyebrow">{t.total}</span><strong className="summary-money">{money(total,locale)}</strong>
    <dl><div><dt>{t.source}</dt><dd>{editing.source.invoice.reference}</dd></div><div><dt>{t.originalTotal}</dt><dd>{money(units(editing.source.invoice.total,2),locale)}</dd></div></dl>
   </div><div className="document-actions">
    {canWrite&&<button className="primary-button" type="submit" form="credit-editor" disabled={busy}><Icon name="check"/>{busy?t.saving:t.save}</button>}
    <small>{t.noEffect}</small>
   </div></div>
  </div>}
  {editing&&editing.version>0&&!dirty&&<CreditBatch key={editing.id+':'+editing.version}
   root={root} source={editing.source.invoice.id} mode={editing.source.mode} locale={locale} lines={editing.source.lines}
   current={{id:editing.id,version:editing.version,reason:editing.reason,amount:total===null?'0.00':(total/100n).toString()+'.'+(total%100n).toString().padStart(2,'0')}}
   format={value=>money(units(value,2),locale)}/>}
 </section>;
}
