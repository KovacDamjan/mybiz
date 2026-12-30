import {useConfirm} from './confirmation-dialog';
import {useEffect,useRef,useState,type FormEvent} from 'react';
import {Icon} from './icons';
import {openAnnualPrint} from './annual-report-print';
import {type Locale} from './i18n';
import {AnnualInvoiceTarget,targetDiscardMessage,type TargetGuard} from './annual-invoice-target';
import {AnnualIssuedInvoices} from './annual-issued-invoices';

type Amounts={invoiced:string;received:string;recordedExpenses:string};
export type Annual={year:number;currency:'EUR';totals:Amounts;months:{month:number;amounts:Amounts}[]};
export const annualAmountTypes=['invoiced','received','recordedExpenses'] as const;
export const annualReportCopy={
 sl:{eyebrow:'POSLOVNI PREGLED',title:'Letni pregled',intro:'Izdani računi, prejeti denar in evidentirani stroški. Vsak znesek je prikazan po svojem datumu.',
 year:'Poslovno leto',yearError:'Vnesi štirimestno leto med 1900 in 9998.',show:'Prikaži',prev:'Prejšnje leto',next:'Naslednje leto',download:'Prenesi CSV',xlsx:'Prenesi Excel',printOpen:'Odpri izpis',printCommand:'Natisni / shrani PDF',printError:'Izpisa ni bilo mogoče odpreti. Preveri, ali brskalnik dovoli pojavna okna.',monthly:'Po mesecih',month:'Mesec',total:'Skupaj',
 loading:'Nalagam …',retry:'Poskusi znova',error:'Letnega pregleda ni bilo mogoče naložiti.',empty:'Za to leto še ni evidentiranih podatkov.',
 noticeTitle:'To ni davčni obračun',notice:'Pregled ne določa davčno priznanih prihodkov in ni obrazec DDD-DDD (DohDej). Evidentirani strošek ne pomeni, da je bil plačan.',
 invoiced:'Izdani računi',received:'Prejeta plačila',recordedExpenses:'Evidentirani stroški',
 invoicedDetail:'Bruto zneski po datumu izdaje, zmanjšani za izdane dobropise.',
 receivedDetail:'Po datumu prejema, tudi še nerazporejena plačila. Brez razveljavljenih vnosov.',
 recordedExpensesDetail:'Po datumu prejetega dokumenta. Brez arhiviranih vnosov.'},
 en:{eyebrow:'BUSINESS REPORT',title:'Annual overview',intro:'Booked invoices, money received and recorded expenses, each shown by its own date.',
 year:'Reporting year',yearError:'Enter a four-digit year between 1900 and 9998.',show:'Show',prev:'Previous year',next:'Next year',download:'Download CSV',xlsx:'Download Excel',printOpen:'Open print view',printCommand:'Print / save PDF',printError:'Could not open the print view. Check whether your browser allows pop-ups.',monthly:'By month',month:'Month',total:'Total',
 loading:'Loading…',retry:'Retry',error:'Could not load the annual overview.',empty:'Nothing has been recorded for this year.',
 noticeTitle:'Not a tax return',notice:'This overview does not determine taxable revenue and is not a DDD-DDD (DohDej) return. A recorded expense is not an outgoing payment.',
 invoiced:'Booked invoices',received:'Payments received',recordedExpenses:'Recorded expenses',
 invoicedDetail:'Gross amounts by issue date, less issued credit notes.',
 receivedDetail:'By receipt date, including unallocated receipts. Voided entries are excluded.',
 recordedExpensesDetail:'By supplier document date. Archived entries are excluded.'}
};

export const currYear=()=>Number(new Intl.DateTimeFormat('en',{timeZone:'Europe/Ljubljana',year:'numeric'}).format(new Date()));
function reportYearFromRoute(){
 const raw=/^#reports\/(\d{4})$/.exec(location.hash)?.[1];
 const value=raw?Number(raw):0;
 return value>=1900&&value<=9998?value:null;
}
function cents(value:string){
 const negative=value.startsWith('-');
 const [whole,fraction='00']=(negative?value.slice(1):value).split('.');
 return (negative?-1n:1n)*(BigInt(whole)*100n+BigInt(fraction));
}
export function formatMoney(value:string,locale:Locale){
 const negative=value.startsWith('-');
 const [whole,fraction='00']=(negative?value.slice(1):value).split('.');
 const normalized=BigInt(whole).toLocaleString(locale==='sl'?'sl-SI':'en-GB');
 return (negative?'−':'')+(locale==='sl'?normalized+','+fraction+' €':'€'+normalized+'.'+fraction);
}

export function Reports({org,locale,active,canWrite}:{org:string;locale:Locale;active:boolean;canWrite:boolean}){
 const ask=useConfirm();
 const t=annualReportCopy[locale],root='/api/v1/organizations/'+org+'/reports/annual';
 const [year,setYear]=useState(()=>reportYearFromRoute()??currYear()),[invalidYear,setInvalidYear]=useState(false);
 const yearField=useRef<HTMLInputElement>(null);
 const [targetGuard,setTargetGuard]=useState<TargetGuard>({dirty:false,busy:false});
 const [report,setReport]=useState<{scope:string;value:Annual}|null>(null),[error,setError]=useState(false),[loading,setLoading]=useState(false);
 const [revision,retry]=useState(0),[printError,setPrintError]=useState(false);
 useEffect(()=>{
  if(!active)return;
  const abort=new AbortController();
  setLoading(true);setError(false);setPrintError(false);
  fetch(root+'?year='+year,{cache:'no-store',signal:abort.signal})
   .then(r=>{if(!r.ok)throw Error(String(r.status));return r.json() as Promise<Annual>})
   .then(x=>{if(!abort.signal.aborted)setReport({scope:root,value:x})})
   .catch(()=>{if(!abort.signal.aborted){setReport(null);setError(true)}})
   .finally(()=>{if(!abort.signal.aborted)setLoading(false)});
  return()=>abort.abort();
 },[root,active,year,revision]);
 async function show(value:number,fromRoute=false){
  if(!Number.isInteger(value)||value<1900||value>9998)return;
  const origin=location.hash;
  if(targetGuard.busy||(value!==year&&targetGuard.dirty&&!await ask(targetDiscardMessage(locale),'discard'))){
   if(fromRoute&&location.hash===origin)history.replaceState(null,'','#reports/'+year);
   if(yearField.current)yearField.current.value=String(year);
   setInvalidYear(false);return;
  }
  if(value!==year)setTargetGuard({dirty:false,busy:false});
  if(yearField.current)yearField.current.value=String(value);
  if(reportYearFromRoute()!==value)history.replaceState(null,'','#reports/'+value);
  setInvalidYear(false);setYear(value);if(value===year)retry(x=>x+1);
 }
 useEffect(()=>{
  if(!active)return;
  function sync(){
   const value=reportYearFromRoute();
   if(value!==null&&value!==year)show(value,true);
  }
  sync();
  window.addEventListener('hashchange',sync);
  return()=>window.removeEventListener('hashchange',sync);
 },[active,year,targetGuard,locale]);
 function choose(e:FormEvent<HTMLFormElement>){
  e.preventDefault();
  // Read the submitted field directly: mobile input and Enter do not wait for a React change render.
  const raw=new FormData(e.currentTarget).get('year');
  const value=typeof raw==='string'&&/^[0-9]{4}$/.test(raw)?Number(raw):0;
  if(value<1900||value>9998){setInvalidYear(true);yearField.current?.focus();return}
  show(value);
 }
 const visible=active&&report?.scope===root&&report.value.year===year&&!loading?report.value:null;
 const finest=visible?.months.flatMap(m=>annualAmountTypes.map(k=>cents(m.amounts[k]))).reduce((a,b)=>a>b?a:b,1n)??1n;
 const monthFormat=new Intl.DateTimeFormat(locale==='sl'?'sl-SI':'en-GB',{month:'short',timeZone:'UTC'});
 function openPrint(snapshot:Annual){
  const values=(amounts:Amounts)=>annualAmountTypes.map(key=>formatMoney(amounts[key],locale));
  setPrintError(!openAnnualPrint({
   locale,title:t.title+' · '+snapshot.year,subtitle:t.intro,
   warning:t.noticeTitle+'. '+t.notice,heads:[t.month,...annualAmountTypes.map(key=>t[key])],
   rows:snapshot.months.map(m=>[monthFormat.format(new Date(Date.UTC(2020,m.month-1,1))),...values(m.amounts)]),
   total:[t.total,...values(snapshot.totals)],printLabel:t.printCommand
  }));
 }
 return <section id="reports" className="sales-workspace" aria-labelledby="annual-heading">
  <header className="sales-hero"><div><span className="eyebrow">{t.eyebrow}</span><h1 id="annual-heading">{t.title}</h1><p>{t.intro}</p></div></header>
  <div className="report-controls">
   <form onSubmit={choose}><label htmlFor="report-year">{t.year}</label>
    <div><button className="secondary-button icon-button" type="button" aria-label={t.prev} title={t.prev} disabled={targetGuard.busy||year<=1900} onClick={()=>show(year-1)}>‹</button>
     <input id="report-year" name="year" type="text" inputMode="numeric" autoComplete="off" ref={yearField}
      defaultValue={String(year)} onInput={()=>setInvalidYear(false)} aria-invalid={invalidYear}
      aria-describedby={invalidYear?'report-year-error':undefined}/>
     <button className="secondary-button icon-button" type="button" aria-label={t.next} title={t.next} disabled={targetGuard.busy||year>=9998} onClick={()=>show(year+1)}>›</button>
     <button className="primary-button" type="submit" disabled={targetGuard.busy}>{t.show}</button></div>
    {invalidYear&&<p id="report-year-error" className="feedback error" role="alert">{t.yearError}</p>}
   </form>
   {visible&&<div className="catalog-actions">
    <a className="secondary-button" href={root+'/csv?year='+year+'&locale='+locale} download><Icon name="download"/>{t.download}</a>
    <a className="secondary-button" href={root+'/xlsx?year='+year+'&locale='+locale} download><Icon name="download"/>{t.xlsx}</a>
    <button id="annual-print-open" className="secondary-button" type="button" onClick={()=>openPrint(visible)}>{t.printOpen}</button>
   </div>}
  </div>
  {printError&&visible&&<p className="feedback error" role="alert">{t.printError}</p>}
  <aside className="report-notice"><strong>{t.noticeTitle}</strong><p>{t.notice}</p></aside>
  {loading||(!report&&!error)?<p className="loading" role="status">{t.loading}</p>:error?<div className="feedback error">
   <p role="alert">{t.error}</p><button className="secondary-button" type="button" onClick={()=>retry(x=>x+1)}>{t.retry}</button>
  </div>:visible&&<>
   <div className="report-metrics">{annualAmountTypes.map((k,i)=><div className={'paper-card report-metric report-value-'+i} key={k}>
    <h2>{t[k]}</h2><strong data-total={k}>{formatMoney(visible.totals[k],locale)}</strong><p>{t[`${k}Detail`]}</p>
   </div>)}</div>
   {annualAmountTypes.every(k=>cents(visible.totals[k])===0n)&&<p className="report-empty" role="status">{t.empty}</p>}
   <AnnualIssuedInvoices key={root+':'+year+':'+revision} root={root} year={year} locale={locale} formatMoney={value=>formatMoney(value,locale)}/>
   <div className="paper-card report-months">
    <header className="paper-heading"><h2 id="report-monthly">{t.monthly}</h2><span className="pill">{visible.year} · {visible.currency}</span></header>
    <table aria-labelledby="report-monthly">
     <thead><tr><th scope="col">{t.month}</th>{annualAmountTypes.map(k=><th scope="col" key={k}>{t[k]}</th>)}</tr></thead>
     <tbody>{visible.months.map(m=><tr key={m.month} data-month={m.month}>
      <th scope="row">{monthFormat.format(new Date(Date.UTC(2020,m.month-1,1)))}</th>
      {annualAmountTypes.map((k,i)=><td key={k} className={'report-value-'+i}><span>{formatMoney(m.amounts[k],locale)}</span>
       <div aria-hidden="true" className="report-meter"><i style={{width:String(Math.max(0,Number(cents(m.amounts[k])*100n/finest)))+'%'}}/></div></td>)}
     </tr>)}</tbody>
     <tfoot><tr><th scope="row">{t.total}</th>{annualAmountTypes.map(k=><td key={k}>{formatMoney(visible.totals[k],locale)}</td>)}</tr></tfoot>
    </table>
   </div>
  </>}
  <AnnualInvoiceTarget key={org+':'+year} endpoint={root+'/targets/'+year} year={year} active={active} canWrite={canWrite}
   locale={locale} invoiced={visible?.totals.invoiced??null} formatMoney={value=>formatMoney(value,locale)} onGuard={setTargetGuard}/>
 </section>;
}
