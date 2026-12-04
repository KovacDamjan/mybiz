import {useEffect,useState} from 'react';
import {type Locale} from './i18n';
import {annualAmountTypes,annualReportCopy,currYear,formatMoney,type Annual} from './reports';

const copy={
 sl:{title:'Letošnje poslovanje',note:'To niso davčni prihodki ali stanje terjatev.',retry:'Poskusi znova'},
 en:{title:'This year’s activity',note:'This is neither taxable revenue nor your outstanding balance.',retry:'Retry'}
};

export function BusinessSnapshot({org,locale}:{org:string;locale:Locale}){
 const year=currYear(),t=copy[locale],annual=annualReportCopy[locale];
 const [request,retry]=useState(0);
 const [snapshot,setSnapshot]=useState<{scope:string;totals:Annual['totals']}|null>(null);
 const [failed,setFailed]=useState('');
 const scope=org+'/'+year+'/'+request;
 useEffect(()=>{
  const controller=new AbortController();
  fetch('/api/v1/organizations/'+org+'/reports/annual?year='+year,{cache:'no-store',signal:controller.signal})
   .then(async response=>{
    if(!response.ok)throw Error(String(response.status));
    const data=await response.json() as Annual;
    if(data.year!==year||data.currency!=='EUR'||!annualAmountTypes.every(key=>/^\d+\.\d{2}$/.test(data.totals?.[key])))throw Error('Invalid annual overview');
    if(!controller.signal.aborted)setSnapshot({scope,totals:data.totals});
   })
   .catch(()=>{if(!controller.signal.aborted)setFailed(scope)});
  return()=>controller.abort();
 },[org,year,scope]);
 const totals=snapshot?.scope===scope?snapshot.totals:null;
 return <section id="business-snapshot" aria-labelledby="business-snapshot-heading" data-year={year}>
  <header className="paper-heading"><h2 id="business-snapshot-heading">{t.title}</h2><span className="pill">{year} · EUR</span></header>
  {totals?<><div className="report-metrics">{annualAmountTypes.map((key,index)=><article key={key} className={'paper-card report-metric report-value-'+index}>
   <h3>{annual[key]}</h3><strong data-snapshot-total={key}>{formatMoney(totals[key],locale)}</strong><p>{annual[`${key}Detail`]}</p>
  </article>)}</div><p>{t.note}</p></>:failed===scope?<div className="feedback error">
   <p role="alert">{annual.error}</p><button className="secondary-button" type="button" onClick={()=>retry(x=>x+1)}>{t.retry}</button>
  </div>:<p className="loading" role="status">{annual.loading}</p>}
 </section>;
}
