import {useEffect,useState,type FormEvent} from 'react';
import {csrf} from './auth';
import type {Locale} from './i18n';

type Status='UNCONFIRMED'|'SI_SMALL_BUSINESS_EXEMPT'|'OTHER';
type Profile={revision:number;status:Status;validFrom:string|null;validThrough:string|null;recordedAt:string|null};
const copy={
 sl:{title:'DDV za račune',status:'Status izdajatelja',UNCONFIRMED:'Ni potrjen',SI_SMALL_BUSINESS_EXEMPT:'Oprostitev za male davčne zavezance (Slovenija)',OTHER:'Drug status DDV',from:'Velja od',through:'Velja do vključno',attest:'Potrjujem, da sem preveril uporabo oprostitve za izbrano obdobje.',save:'Shrani status DDV',saved:'Status DDV je shranjen.',loading:'Nalagam status DDV …',error:'Statusa DDV ni bilo mogoče naložiti ali shraniti.',conflict:'Status je bil spremenjen drugje. Znova naloži in preveri podatke.',reload:'Znova naloži',warning:'MyBiz ne ugotavlja, ali ti oprostitev pripada. Vnos statusa ne omogoči prave izdaje računov.',current:'Shranjeni status'},
 en:{title:'Invoice VAT settings',status:'Seller VAT status',UNCONFIRMED:'Unconfirmed',SI_SMALL_BUSINESS_EXEMPT:'Small business exemption (Slovenia)',OTHER:'Other VAT status',from:'Valid from',through:'Valid through (inclusive)',attest:'I have checked that the exemption applies during the selected period.',save:'Save VAT status',saved:'VAT status saved.',loading:'Loading VAT status…',error:'Unable to load or save VAT status.',conflict:'The status changed elsewhere. Reload and verify the details.',reload:'Reload',warning:'MyBiz does not determine your eligibility. Saving this status does not enable live issuance.',current:'Saved status'}
} as const;

export function InvoiceVatSettings({base,locale,canWrite,onSaved}:{base:string;locale:Locale;canWrite:boolean;onSaved:()=>void}){
 const t=copy[locale];
 const url=base+'/invoice-settings/vat-status';
 const [profile,setProfile]=useState<Profile|null>(null);
 const [status,setStatus]=useState<Status>('UNCONFIRMED');
 const [from,setFrom]=useState(''),[through,setThrough]=useState(''),[attested,setAttested]=useState(false);
 const [busy,setBusy]=useState(false),[loading,setLoading]=useState(true),[reload,setReload]=useState(0);
 const [notice,setNotice]=useState<'saved'|'conflict'|'error'|null>(null);
 function show(next:Profile){
  setProfile(next);setStatus(next.status);setFrom(next.validFrom??'');setThrough(next.validThrough??'');setAttested(false);
 }
 useEffect(()=>{
  let active=true;setLoading(true);setNotice(null);
  fetch(url,{cache:'no-store'}).then(async response=>{
   if(!response.ok)throw Error('load');
   const next:Profile=await response.json();if(active)show(next);
  }).catch(()=>{if(active)setNotice('error')}).finally(()=>{if(active)setLoading(false)});
  return()=>{active=false};
 },[url,reload]);
 const exempt=status==='SI_SMALL_BUSINESS_EXEMPT';
 async function save(e:FormEvent){
  e.preventDefault();if(!profile||busy||!canWrite)return;
  setBusy(true);setNotice(null);
  try{
   const token=await csrf();
   const r=await fetch(url,{method:'PUT',headers:{'Content-Type':'application/json',[token.headerName]:token.token},
    body:JSON.stringify({expectedRevision:profile.revision,status,validFrom:exempt?from:null,
     validThrough:exempt?through:null,attested:exempt&&attested})});
   if(!r.ok)throw Error(String(r.status));
   show(await r.json());setNotice('saved');onSaved();
  }catch(e){setNotice(e instanceof Error&&e.message==='409'?'conflict':'error')}finally{setBusy(false)}
 }
 return <details className="invoice-vat"><summary>{t.title}</summary>
  <p>{t.warning}</p>
  {loading&&<p role="status">{t.loading}</p>}
  {notice&&<p role={notice==='saved'?'status':'alert'}>{t[notice]}</p>}
  {(notice==='conflict'||notice==='error')&&<button type="button" disabled={busy||loading} onClick={()=>setReload(reload+1)}>{t.reload}</button>}
  {profile&&!loading&&<>
   <p><strong>{t.current}:</strong> {t[profile.status]}{profile.validFrom&&' ('+profile.validFrom+' → '+profile.validThrough+')'}</p>
   {canWrite&&<form className="invoice-form" onSubmit={save}><fieldset disabled={busy}>
    <label>{t.status}<select value={status} onChange={e=>{setStatus(e.target.value as Status);setAttested(false);setNotice(null)}}>
     <option value="UNCONFIRMED">{t.UNCONFIRMED}</option><option value="SI_SMALL_BUSINESS_EXEMPT">{t.SI_SMALL_BUSINESS_EXEMPT}</option><option value="OTHER">{t.OTHER}</option>
    </select></label>
    {exempt&&<>
     <label>{t.from}<input type="date" min="1900-01-01" max="9999-12-31" required value={from} onChange={e=>{setFrom(e.target.value);setAttested(false)}}/></label>
     <label>{t.through}<input type="date" min={from||'1900-01-01'} max="9999-12-31" required value={through} onChange={e=>{setThrough(e.target.value);setAttested(false)}}/></label>
     <label className="invoice-vat-confirm"><input type="checkbox" required checked={attested} onChange={e=>setAttested(e.target.checked)}/> {t.attest}</label>
    </>}
    <button type="submit">{t.save}</button>
   </fieldset></form>}
  </>}
 </details>;
}
