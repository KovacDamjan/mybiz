import {useEffect,useState,type FormEvent} from 'react';
import {csrf} from './auth';
import type {Locale} from './i18n';

type Status='UNCONFIRMED'|'SI_SMALL_BUSINESS_EXEMPT'|'OTHER';
type EvidenceCode='IDENTIFIED'|'LIMITED'|'GROUP'|'NOT_LISTED'|'NOT_FOUND'|'UNKNOWN'|'INVALID_TAX_NUMBER'|'UNAVAILABLE';
type DirectoryCheck={profile:Profile;evidence:{status:EvidenceCode;refreshedAt:string|null};applied:boolean};
type FursStatus='IDENTIFIED'|'LIMITED'|'GROUP';
type Profile={fursStatus:FursStatus|null;revision:number;status:Status;validFrom:string|null;validThrough:string|null;recordedAt:string|null};
const copy={
 sl:{title:'DDV za račune',status:'Status izdajatelja',UNCONFIRMED:'Ni potrjen',SI_SMALL_BUSINESS_EXEMPT:'Oprostitev za male davčne zavezance (Slovenija)',OTHER:'Drug status DDV',from:'Velja od',through:'Velja do vključno',attest:'Potrjujem, da sem preveril uporabo oprostitve za izbrano obdobje.',save:'Shrani status DDV',saved:'Status DDV je shranjen.',loading:'Nalagam status DDV …',error:'Statusa DDV ni bilo mogoče naložiti ali shraniti.',conflict:'Status je bil spremenjen drugje. Znova naloži in preveri podatke.',reload:'Znova naloži',warning:'MyBiz ne ugotavlja, ali ti oprostitev pripada. Vnos statusa ne omogoči prave izdaje računov.',current:'Shranjeni status'},
 en:{title:'Invoice VAT settings',status:'Seller VAT status',UNCONFIRMED:'Unconfirmed',SI_SMALL_BUSINESS_EXEMPT:'Small business exemption (Slovenia)',OTHER:'Other VAT status',from:'Valid from',through:'Valid through (inclusive)',attest:'I have checked that the exemption applies during the selected period.',save:'Save VAT status',saved:'VAT status saved.',loading:'Loading VAT status…',error:'Unable to load or save VAT status.',conflict:'The status changed elsewhere. Reload and verify the details.',reload:'Reload',warning:'MyBiz does not determine your eligibility. Saving this status does not enable live issuance.',current:'Saved status'}
} as const;

const directoryCopy={
 sl:{retry:'Preveri DDV v FURS',checking:'Preverjam status DDV v FURS …',refreshed:'Podatki nazadnje osveženi:',failed:'Preverjanje FURS ni uspelo. Poskusi znova.',keep:'Shranjeni status »Drug status DDV« se ni spremenil.',review:'Shranjene oprostitve nisem spremenil. Pred izdajo preveri, ali vpis FURS vpliva na njeno uporabo.',set:'Status izdajatelja je samodejno nastavljen po FURS.',selected:'Shranjeni status že ustreza vpisu FURS.',source:'Vir: javni seznam FURS',IDENTIFIED:'FURS prikazuje identifikacijo za DDV brez oznake omejenega obsega.',LIMITED:'FURS prikazuje posebno ali omejeno identifikacijo za DDV. Za domače in čezmejne račune lahko veljajo različna pravila.',GROUP:'FURS prikazuje vpis v skupino za DDV. Preveri podrobnosti pred izdajo.',NOT_LISTED:'Poslovni subjekt je najden, ni pa vpisan na pregledanem seznamu DDV. To samo po sebi ne potrjuje oprostitve.',NOT_FOUND:'Davčna številka ni najdena med javnimi poslovnimi zapisi. Status ostane nepotrjen.',UNKNOWN:'Oznake FURS ni mogoče zanesljivo prepoznati. Statusa nisem spreminjal.',INVALID_TAX_NUMBER:'Najprej vnesi davčno številko v podatke podjetja. Za testni PDF ni potrebna.',UNAVAILABLE:'Javni seznam FURS trenutno ni na voljo. Statusa nisem spreminjal.'},
 en:{retry:'Check VAT with FURS',checking:'Checking VAT status with FURS…',refreshed:'Data last refreshed:',failed:'The FURS check failed. Try again.',keep:'The saved “Other VAT status” did not change.',review:'The saved exemption was kept. Before invoicing, check whether the FURS registration affects it.',set:'Issuer status was set automatically from FURS.',selected:'The saved status already matches FURS.',source:'Source: FURS public register',IDENTIFIED:'FURS shows VAT identification without a limited-scope flag.',LIMITED:'FURS shows special or limited VAT identification. Domestic and cross-border invoices may be treated differently.',GROUP:'FURS shows VAT group registration. Review the details before invoicing.',NOT_LISTED:'The business was found but does not appear on the checked VAT list. This does not confirm an exemption.',NOT_FOUND:'The tax number was not found in the public business records. The status remains unconfirmed.',UNKNOWN:'The FURS flag could not be verified. No changes were made.',INVALID_TAX_NUMBER:'Enter a tax number in the company details first. Test PDFs do not need one.',UNAVAILABLE:'The FURS public register is currently unavailable. No changes were made.'}
};
const fursLabels={
 sl:{IDENTIFIED:'Identificiran za DDV (FURS)',LIMITED:'Omejena identifikacija za DDV (FURS)',GROUP:'Identifikacija v skupini za DDV (FURS)'},
 en:{IDENTIFIED:'VAT-identified (FURS)',LIMITED:'Limited VAT identification (FURS)',GROUP:'VAT group identification (FURS)'}
};
export function InvoiceVatSettings({base,locale,canWrite,onSaved,issuerRevision=0}:{base:string;locale:Locale;canWrite:boolean;onSaved:()=>void;issuerRevision?:number}){
 const t=copy[locale],lookupText=directoryCopy[locale];
 const url=base+'/invoice-settings/vat-status';
 const [profile,setProfile]=useState<Profile|null>(null);
 const [status,setStatus]=useState<Status|'FURS'>('UNCONFIRMED');
 const [from,setFrom]=useState(''),[through,setThrough]=useState(''),[attested,setAttested]=useState(false);
 const [busy,setBusy]=useState(false),[loading,setLoading]=useState(true),[reload,setReload]=useState(0);
 const [directory,setDirectory]=useState<DirectoryCheck|null>(null);
 const [directoryFailed,setDirectoryFailed]=useState(false);
 const [notice,setNotice]=useState<'saved'|'conflict'|'error'|null>(null);
 function show(next:Profile){
  setProfile(next);setStatus(next.fursStatus?'FURS':next.status);setFrom(next.validFrom??'');setThrough(next.validThrough??'');setAttested(false);
 }
 useEffect(()=>{
  let active=true;setLoading(true);setNotice(null);
  const controller=new AbortController();
  const options={cache:'no-store' as const,signal:controller.signal};
  setDirectory(null);setDirectoryFailed(false);
  async function load(){
   if(canWrite){
    try{
     const token=await csrf();
     if(!active)return;
     const checked=await fetch(url+'/from-directory',{...options,method:'POST',headers:{[token.headerName]:token.token}});
     if(checked.ok){
      const result:DirectoryCheck=await checked.json();
      if(active){setDirectory(result);show(result.profile);if(result.applied)onSaved()}
      return;
     }
    }catch{if(!active)return}
    if(active)setDirectoryFailed(true);
   }
   const response=await fetch(url,options);
   if(!response.ok)throw Error('load');
   const next:Profile=await response.json();if(active)show(next);
  }
  load().catch(()=>{if(active)setNotice('error')}).finally(()=>{if(active)setLoading(false)});
  return()=>{active=false;controller.abort()};
 },[url,reload,canWrite,issuerRevision]);
 const matched=directory&&(['IDENTIFIED','LIMITED','GROUP'] as EvidenceCode[]).includes(directory.evidence.status);
 const exempt=status==='SI_SMALL_BUSINESS_EXEMPT';
 async function save(e:FormEvent){
  e.preventDefault();if(!profile||busy||!canWrite||status==='FURS')return;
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
  {loading&&<p role="status">{canWrite?lookupText.checking:t.loading}</p>}
  {directoryFailed&&!loading&&<p role="alert">{lookupText.failed}</p>}
  {notice&&<p role={notice==='saved'?'status':'alert'}>{t[notice]}</p>}
  {(notice==='conflict'||notice==='error')&&<button type="button" disabled={busy||loading} onClick={()=>setReload(reload+1)}>{t.reload}</button>}
  {profile&&!loading&&<>
   <p><strong>{t.current}:</strong> {profile.fursStatus?fursLabels[locale][profile.fursStatus]:t[profile.status]}{profile.validFrom&&' ('+profile.validFrom+' → '+profile.validThrough+')'}</p>
   {directory&&<div role="status" data-vat-directory={directory.evidence.status}>
    <p>{lookupText[directory.evidence.status]} {directory.applied?lookupText.set:matched&&(profile.status==='SI_SMALL_BUSINESS_EXEMPT'?lookupText.review:profile.fursStatus?lookupText.selected:profile.status==='OTHER'?lookupText.keep:'')}</p>
    {directory.evidence.refreshedAt&&<p>{lookupText.refreshed} <time dateTime={directory.evidence.refreshedAt}>{new Date(directory.evidence.refreshedAt).toLocaleString(locale==='sl'?'sl-SI':'en-GB')}</time></p>}
    <a href="https://www.fu.gov.si/e_storitve/seznami_davcnih_zavezancev" target="_blank" rel="noopener noreferrer">{lookupText.source}</a>
   </div>}
   {canWrite&&<p><button type="button" className="secondary-button" disabled={busy} onClick={()=>setReload(reload+1)}>{lookupText.retry}</button></p>}
   {canWrite&&<form className="invoice-form" onSubmit={save}><fieldset disabled={busy}>
    <label>{t.status}<select value={status} onChange={e=>{setStatus(e.target.value as Status|'FURS');setAttested(false);setNotice(null)}}>
     {profile.fursStatus&&<option value="FURS">{fursLabels[locale][profile.fursStatus]}</option>}
     <option value="UNCONFIRMED">{t.UNCONFIRMED}</option><option value="SI_SMALL_BUSINESS_EXEMPT">{t.SI_SMALL_BUSINESS_EXEMPT}</option><option value="OTHER">{t.OTHER}</option>
    </select></label>
    {exempt&&<>
     <label>{t.from}<input type="date" min="1900-01-01" max="9999-12-31" required value={from} onChange={e=>{setFrom(e.target.value);setAttested(false)}}/></label>
     <label>{t.through}<input type="date" min={from||'1900-01-01'} max="9999-12-31" required value={through} onChange={e=>{setThrough(e.target.value);setAttested(false)}}/></label>
     <label className="invoice-vat-confirm"><input type="checkbox" required checked={attested} onChange={e=>setAttested(e.target.checked)}/> {t.attest}</label>
    </>}
    <button type="submit" disabled={status==='FURS'}>{t.save}</button>
   </fieldset></form>}
  </>}
 </details>;
}
