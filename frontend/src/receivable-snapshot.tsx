import {useEffect,useState} from 'react';
import {type Locale} from './i18n';
import {formatMoney} from './reports';

type Summary={asOf:string;currency:'EUR';outstanding:string;overdue:string};
const copy={
 sl:{title:'Terjatve',open:'Odprte terjatve',overdue:'Od tega zapadlo',finance:'Odpri Finance',asOf:'Stanje na dan',
  intro:'Stanje vseh knjiženih računov, ne le letošnjih. Testni računi niso vključeni.',
  loading:'Nalagam terjatve …',failed:'Stanja terjatev ni bilo mogoče naložiti.',retry:'Poskusi znova'},
 en:{title:'Receivables',open:'Outstanding invoices',overdue:'Of which overdue',finance:'Open Finance',asOf:'As at',
  intro:'Balance of all booked invoices, not just this year. Test invoices are excluded.',
  loading:'Loading receivables…',failed:'Could not load receivables.',retry:'Retry'}
};
const money=/^\d+\.\d{2}$/;

export function ReceivableSnapshot({org,locale}:{org:string;locale:Locale}){
 const t=copy[locale];
 const [request,retry]=useState(0);
 const [state,setState]=useState<{scope:string;value:Summary|null}|null>(null);
 const scope=org+'/'+request;
 useEffect(()=>{
  const controller=new AbortController();
  fetch('/api/v1/organizations/'+org+'/finance/receivables/summary',{cache:'no-store',signal:controller.signal})
   .then(async response=>{
    if(!response.ok)throw Error(String(response.status));
    const data=await response.json() as Summary;
    if(data.currency!=='EUR'||!/^\d{4}-\d{2}-\d{2}$/.test(data.asOf)
      ||typeof data.outstanding!=='string'||typeof data.overdue!=='string'
      ||!money.test(data.outstanding)||!money.test(data.overdue))throw Error('Invalid receivables summary');
    if(!controller.signal.aborted)setState({scope,value:data});
   }).catch(()=>{if(!controller.signal.aborted)setState({scope,value:null})});
  return()=>controller.abort();
 },[org,scope]);
 const result=state?.scope===scope?state:null;
 return <section id="receivable-snapshot" className="paper-card" aria-labelledby="receivable-snapshot-heading">
  <header className="paper-heading"><h2 id="receivable-snapshot-heading">{t.title}</h2>
   <a className="secondary-button" href="#finance">{t.finance}</a></header>
  <p>{t.intro}</p>
  {!result?<p className="loading" role="status">{t.loading}</p>:result.value
   ?<><dl><div><dt>{t.open}</dt><dd data-receivable="outstanding">{formatMoney(result.value.outstanding,locale)}</dd></div>
     <div><dt>{t.overdue}</dt><dd data-receivable="overdue">{formatMoney(result.value.overdue,locale)}</dd></div></dl><p className="receivable-date">{t.asOf} <time dateTime={result.value.asOf}>{result.value.asOf}</time></p></>
   :<div className="feedback error"><p role="alert">{t.failed}</p><button className="secondary-button" type="button" onClick={()=>retry(x=>x+1)}>{t.retry}</button></div>}
 </section>;
}
