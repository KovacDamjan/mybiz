import {useEffect,useState,type FormEvent} from 'react';
import {csrf} from './auth';
import {Icon} from './icons';
import {type Locale} from './i18n';

type Cadence='UNKNOWN'|'NONE'|'MONTHLY'|'QUARTERLY';
type Kind='STARTUP'|'FILING'|'POPSV'|'OPSV'|'CONTRIBUTIONS'|'ADVANCE_MONTH'|'ADVANCE_QUARTER';
type Category='INFORMATION'|'CONDITIONAL'|'DUE';
type View='ALL'|'OPEN'|'SOON'|'OVERDUE';
type State='OPEN'|'DONE'|'NOT_APPLICABLE';
type Profile={revision:number;prsStart:string|null;advanceCadence:Cadence};
type Event={task:{key:string;kind:Kind;category:Category;period:string;nominalDate:string;dueDate:string;source:string};localStatus:State;overdue:boolean};
type Calendar={year:number;firstYear:number;lastYear:number;today:string;ruleVersion:string;profile:Profile;events:Event[]};

const word={
 sl:{title:'Koledar obveznosti',eyebrow:'FURS IN PRISPEVKI',intro:'Roki za redni potek popoldanskega s.p., izračunani iz potrjenega datuma vpisa.',
 settings:'Podatki za izračun rokov',edit:'Uredi podatke',date:'Dejanski datum vpisa v PRS',cadence:'Akontacije po podatkih iz eDavkov za leto',
 UNKNOWN:'Še ni potrjeno',NONE:'Brez obrokov',MONTHLY:'Mesečno',QUARTERLY:'Trimesečno',confirm:'Potrjujem dejanski vpis in status popoldanskega s.p.',
 save:'Shrani podatke',cancel:'Prekliči',saved:'Podatki so shranjeni.',noProfile:'Dokler ne vneseš dejanskega datuma vpisa, MyBiz ne prikaže osebnih rokov.',
 cadenceMissing:'Roki za akontacije še niso prikazani. Dodaj ritem obrokov iz eDavkov.',unconfirmed:'Koledar prikazuje običajne roke',
 warning:'Pred plačilom ali oddajo preveri stanje v eDavkih. Nekatere izjeme in poznejše spremembe niso zajete. MyBiz ničesar ne odda in ne plača.',
 year:'Leto roka',month:'Mesec roka',all:'Vsi meseci',view:'Prikaži',allStates:'Vse obveznosti',openOnly:'Samo odprte',soon:'Roki v naslednjih 30 dneh',pastDue:'Zamujeni roki',overdue:'Rok je potekel',noResults:'Za ta izbor ni obveznosti.',
 next:'Naslednji redni rok',source:'Uradni vir',moved:'Prvotni datum',loading:'Nalagam …',retry:'Poskusi znova',error:'Podatkov ni bilo mogoče naložiti ali shraniti.',
 invalid:'Preveri datum in potrditev profila. Vpiši dejanski, ne predvideni datum.',conflict:'Profil je bil spremenjen drugje. Osveži in preveri podatke.',
 OPEN:'Odprto',DONE:'Označeno kot urejeno',NOT_APPLICABLE:'Ni bilo potrebno',done:'Označi kot urejeno',skip:'Ni bilo potrebno',reopen:'Znova odpri',
 INFORMATION:'Informativno',CONDITIONAL:'Samo po potrebi',DUE:'Redni rok',STARTUP:'Davčni podatki ob začetku',FILING:'Letni obračun DDD-DDD',
 POPSV:'Preveri predizpolnjeni POPSV',OPSV:'Oddaj OPSV, če je potreben',CONTRIBUTIONS:'Plačilo pavšalnih prispevkov',
 ADVANCE_MONTH:'Mesečni obrok akontacije',ADVANCE_QUARTER:'Trimesečni obrok akontacije',
 startupHelp:'Priglasitev normiranosti in predvideni obračun, če ju še nisi uredil ob vpisu.',opsvHelp:'Samo če POPSV ni na voljo ali je napačen oziroma nepopoln.',
 openTaxReview:'Odpri letni pregled za',markHint:'Oznaka je le v MyBizu. Ne potrdi oddaje ali plačila pri FURS-u.'},
 en:{title:'Obligations calendar',eyebrow:'FURS AND CONTRIBUTIONS',intro:'Ordinary deadlines for a part-time sole proprietor, based on the confirmed registration date.',
 settings:'Calendar profile',edit:'Edit profile',date:'Effective PRS registration date',cadence:'Advance schedule from eDavki for',
 UNKNOWN:'Not confirmed',NONE:'No instalments',MONTHLY:'Monthly',QUARTERLY:'Quarterly',confirm:'I confirm the effective registration date and part-time status.',
 save:'Save profile',cancel:'Cancel',saved:'Profile saved.',noProfile:'MyBiz will not show personal deadlines until you enter the effective registration date.',
 cadenceMissing:'Advance deadlines are hidden. Add the assessed payment schedule from eDavki.',unconfirmed:'This calendar shows ordinary deadlines',
 warning:'Check eDavki before paying or filing. Some exceptions and later changes are not covered. MyBiz does not submit or pay anything.',
 year:'Due year',month:'Due month',all:'All months',view:'Show',allStates:'All obligations',openOnly:'Open only',soon:'Due in the next 30 days',pastDue:'Overdue deadlines',overdue:'Past due',noResults:'No obligations match this selection.',
 next:'Next regular deadline',source:'Official source',moved:'Original date',loading:'Loading…',retry:'Retry',error:'Could not load or save the records.',
 invalid:'Check the date and profile confirmation. Enter the effective registration date, not a planned date.',
 conflict:'The profile was changed elsewhere. Reload and verify the information.',
 OPEN:'Open',DONE:'Marked complete',NOT_APPLICABLE:'Not needed',done:'Mark complete',skip:'Not needed',reopen:'Reopen',
 INFORMATION:'Informational',CONDITIONAL:'Only if needed',DUE:'Regular deadline',STARTUP:'Tax details at commencement',FILING:'Annual DDD-DDD return',
 POPSV:'Check pre-filled POPSV',OPSV:'File OPSV if needed',CONTRIBUTIONS:'Pay flat-rate contributions',
 ADVANCE_MONTH:'Monthly tax advance instalment',ADVANCE_QUARTER:'Quarterly tax advance instalment',
 startupHelp:'Flat-rate regime declaration and estimated calculation if not already done at registration.',opsvHelp:'Only if POPSV is unavailable, incorrect or incomplete.',
 openTaxReview:'Open annual review for',markHint:'This mark is local to MyBiz. It does not confirm filing or payment with FURS.'}
};
const defaultYear=()=>Math.min(2028,Math.max(2026,Number(new Intl.DateTimeFormat('en',{timeZone:'Europe/Ljubljana',year:'numeric'}).format(new Date()))));
const today=()=>new Intl.DateTimeFormat('sv-SE',{timeZone:'Europe/Ljubljana'}).format(new Date());
function date(value:string,locale:Locale){
 return new Intl.DateTimeFormat(locale==='sl'?'sl-SI':'en-GB',{timeZone:'UTC',dateStyle:'medium'}).format(new Date(value+'T00:00:00Z'));
}

function includesDeadline(row:Event,view:View,today:string,horizon:string){
 if(view==='ALL')return true;
 if(row.localStatus!=='OPEN'||row.task.category==='INFORMATION')return false;
 if(view==='OPEN')return true;
 if(row.task.category!=='DUE')return false;
 return view==='OVERDUE'?row.task.dueDate<today:row.task.dueDate>=today&&row.task.dueDate<=horizon;
}

export function TaxCalendar({org,locale,canWrite,active,onOpenTaxReview}:{
 org:string;locale:Locale;canWrite:boolean;active:boolean;onOpenTaxReview:(year:number)=>void
}){
 const t=word[locale],root='/api/v1/organizations/'+org+'/tax/calendar';
 const [year,setYear]=useState(defaultYear),[month,setMonth]=useState(''),[view,setView]=useState<View>('ALL');
 const [data,setData]=useState<Calendar|null>(null),[reload,refresh]=useState(0),[work,setWork]=useState(false);
 const [loading,setLoading]=useState(false),[error,setError]=useState(false);
 const [editing,setEditing]=useState(false),[start,setStart]=useState(''),[cadence,setCadence]=useState<Cadence>('UNKNOWN'),[confirmed,setConfirmed]=useState(false);
 const [option,setOption]=useState<{key:keyof typeof t;error?:boolean}|null>(null);
 useEffect(()=>{
  if(!active)return;
  const abort=new AbortController();setLoading(true);setError(false);
  fetch(root+'?year='+year,{cache:'no-store',signal:abort.signal})
   .then(r=>{if(!r.ok)throw Error(String(r.status));return r.json() as Promise<Calendar>})
   .then(x=>{if(!abort.signal.aborted)setData(x)})
   .catch(()=>{if(!abort.signal.aborted){setData(null);setError(true)}})
   .finally(()=>{if(!abort.signal.aborted)setLoading(false)});
  return()=>abort.abort();
 },[root,active,year,reload]);
 const visible=data?.year===year?data:null;
 const profile=visible?.profile;
 function edit(){
  setStart(profile?.prsStart??'');setCadence(profile?.advanceCadence??'UNKNOWN');setConfirmed(false);setOption(null);setEditing(true);
 }
 async function put<T>(suffix:string,payload:unknown):Promise<T>{
  const token=await csrf();
  const r=await fetch(root+suffix,{method:'PUT',cache:'no-store',headers:{[token.headerName]:token.token,
   'Content-Type':'application/json'},body:JSON.stringify(payload)});
  if(!r.ok)throw Error(String(r.status));return r.json();
 }
 async function doWrite(execute:()=>Promise<void>){
  if(work)return;setWork(true);setOption(null);
  try{await execute()}catch(e){
   const code=(e as Error).message;
   setOption({key:code==='409'?'conflict':code==='400'?'invalid':'error',error:true});
  }finally{setWork(false)}
 }
 async function save(e:FormEvent){
  e.preventDefault();if(!profile||!confirmed)return;
  await doWrite(async()=>{
   await put('/profile',{expectedRevision:profile.revision,prsStart:start,advanceYear:year,advanceCadence:cadence,confirmedPartTime:confirmed});
   setEditing(false);setOption({key:'saved'});refresh(x=>x+1);
  });
 }
 async function mark(row:Event,state:State){
  if(!visible)return;
  await doWrite(async()=>{
   await put('/'+year+'/tasks/'+row.task.key,{profileRevision:visible.profile.revision,status:state});
   setData(prev=>prev?.year===year?{...prev,events:prev.events.map(item=>item.task.key===row.task.key?
    {...item,localStatus:state,overdue:state==='OPEN'&&item.task.category==='DUE'&&item.task.dueDate<prev.today}:item)}:prev);
  });
 }
 const months=new Intl.DateTimeFormat(locale==='sl'?'sl-SI':'en-GB',{timeZone:'UTC',month:'long'});
 const formatMonth=(n:number)=>months.format(new Date(Date.UTC(2020,n-1,1)));
 const following=visible?.events.find(row=>row.task.category==='DUE'&&row.localStatus==='OPEN'&&row.task.dueDate>=visible.today);
 const horizon=visible?new Date(Date.parse(visible.today+'T00:00:00Z')+30*86_400_000).toISOString().slice(0,10):'';
 const shown=visible?.events.filter(x=>(!month||String(Number(x.task.dueDate.slice(5,7)))===month)&&includesDeadline(x,view,visible.today,horizon))??[];
 const scopedYears=Array.from({length:(visible?.lastYear??2028)-(visible?.firstYear??2026)+1},(_,i)=>(visible?.firstYear??2026)+i);
 return <section id="tax-calendar" className="sales-workspace" aria-labelledby="calendar-heading">
  <header className="sales-hero"><div><span className="eyebrow">{t.eyebrow}</span><h1 id="calendar-heading">{t.title}</h1><p>{t.intro}</p></div></header>
  <aside className="report-notice"><strong>{t.unconfirmed}</strong><p>{t.warning}</p></aside>
  {option&&<p className={'feedback '+(option.error?'error':'success')} role={option.error?'alert':'status'}>{t[option.key]}</p>}
  {visible&&<div className="paper-card calendar-profile">
   <header className="paper-heading"><div><h2>{t.settings}</h2><p>{profile?.prsStart?date(profile.prsStart,locale)+' · '+t[profile.advanceCadence]:t.noProfile}</p></div>
    {canWrite&&!editing&&<button type="button" className="secondary-button" disabled={work} onClick={edit}>{t.edit}</button>}</header>
   {canWrite&&editing&&<form id="calendar-profile-editor" className="document-fields" onSubmit={save}>
    <div className="finance-fields">
     <label>{t.date}<input id="calendar-start" type="date" min="1900-01-01" max={visible.today||today()} required disabled={work}
      value={start} onChange={e=>{setStart(e.target.value);setConfirmed(false)}}/></label>
     <label>{t.cadence} {year}<select id="calendar-cadence" value={cadence} disabled={work} onChange={e=>{setCadence(e.target.value as Cadence);setConfirmed(false)}}>
      {(['UNKNOWN','NONE','MONTHLY','QUARTERLY'] as const).map(x=><option key={x} value={x}>{t[x]}</option>)}</select></label>
    </div>
    <label className="tax-confirm"><input id="calendar-confirm" type="checkbox" checked={confirmed} disabled={work}
     onChange={e=>setConfirmed(e.target.checked)}/>{t.confirm}</label>
    <div className="finance-form-footer"><button type="button" className="secondary-button" disabled={work} onClick={()=>setEditing(false)}>{t.cancel}</button>
     <button className="primary-button" type="submit" disabled={work||!confirmed}>{t.save}</button></div>
   </form>}
  </div>}
  {error?<div className="feedback error"><p role="alert">{t.error}</p><button className="secondary-button" type="button" onClick={()=>refresh(x=>x+1)}>{t.retry}</button></div>
   :loading||!visible?<p className="loading" role="status">{t.loading}</p>:profile?.prsStart&&<>
    {profile.advanceCadence==='UNKNOWN'&&<p className="credit-test-note">{t.cadenceMissing}</p>}
    {following&&<div className="paper-card calendar-next"><div><span className="eyebrow">{t.next}</span><h2>{t[following.task.kind]}</h2></div>
     <strong>{date(following.task.dueDate,locale)}</strong></div>}
    <div className="paper-card calendar-list">
     <div className="calendar-filters">
      <label>{t.year}<select id="calendar-year" value={year} disabled={work||editing} onChange={e=>{setYear(Number(e.target.value));setOption(null)}}>
       {scopedYears.map(y=><option key={y} value={y}>{y}</option>)}</select></label>
      <label>{t.month}<select id="calendar-month" value={month} onChange={e=>setMonth(e.target.value)}>
       <option value="">{t.all}</option>{Array.from({length:12},(_,i)=><option key={i+1} value={i+1}>{formatMonth(i+1)}</option>)}</select></label>
      <label>{t.view}<select id="calendar-view" value={view} onChange={e=>setView(e.target.value as View)}>
       <option value="ALL">{t.allStates}</option><option value="OPEN">{t.openOnly}</option>
       <option value="SOON">{t.soon}</option><option value="OVERDUE">{t.pastDue}</option>
      </select></label>
     </div>
     <p className="calendar-mark-hint">{t.markHint}</p>
     {!shown.length?<p>{t.noResults}</p>:<ul className="calendar-events">{shown.map(row=><li key={row.task.key} data-key={row.task.key}>
      <div className="calendar-date"><strong><time dateTime={row.task.dueDate}>{date(row.task.dueDate,locale)}</time></strong>
       {row.task.nominalDate!==row.task.dueDate&&<small>{t.moved}: {date(row.task.nominalDate,locale)}</small>}</div>
      <div><h3>{t[row.task.kind]}</h3><p className="calendar-event-meta">{row.task.period} · {t[row.task.category]} · <a href={row.task.source} target="_blank" rel="noreferrer">{t.source}</a></p>
       {row.task.kind==='STARTUP'&&<small>{t.startupHelp}</small>}{row.task.kind==='OPSV'&&<small>{t.opsvHelp}</small>}
       {row.task.kind==='FILING'&&/^\d{4}$/.test(row.task.period)&&<div>
        <button className="secondary-button" type="button" data-open-tax-review
         onClick={()=>onOpenTaxReview(Number(row.task.period))}>{t.openTaxReview} {row.task.period}</button>
       </div>}
       {row.overdue&&<p className="finance-overdue">{t.overdue}</p>}{row.localStatus!=='OPEN'&&<p className="pill" data-local-mark>{t[row.localStatus]}</p>}</div>
      {canWrite&&row.task.category!=='INFORMATION'&&<div className="calendar-actions">
       {row.localStatus==='OPEN'?<><button className="secondary-button" type="button" disabled={work} onClick={()=>void mark(row,'DONE')}>{t.done}</button>
        {row.task.category==='CONDITIONAL'&&<button className="secondary-button" type="button" disabled={work} onClick={()=>void mark(row,'NOT_APPLICABLE')}>{t.skip}</button>}</>
        :<button className="secondary-button" type="button" disabled={work} onClick={()=>void mark(row,'OPEN')}>{t.reopen}</button>}
      </div>}
     </li>)}</ul>}
    </div>
   </>}
 </section>;
}
