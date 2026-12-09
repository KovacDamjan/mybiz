import {useConfirm} from './confirmation-dialog';
import {useEffect,useRef,useState,type FormEvent} from 'react';
import {csrf} from './auth';
import type {Locale} from './i18n';
import './company-profile.css';

const limits={legalName:255,address:255,postalCode:20,city:100,taxNumber:30,registrationNumber:30,iban:34};
type Field=keyof typeof limits;
type Profile=Record<Field,string>;
const cols={legalName:'legal_name',address:'address',postalCode:'postal_code',city:'city',
 taxNumber:'tax_number',registrationNumber:'registration_number',iban:'iban'} as const;
const t9={
 sl:{title:'Podatki podjetja',intro:'Uredi podatke izdajatelja, ki jih MyBiz uporabi na novih dokumentih.',
  fields:{legalName:'Uradno ime',address:'Ulica in hišna številka',postalCode:'Poštna številka',city:'Kraj',
   taxNumber:'Davčna številka',registrationNumber:'Matična številka',iban:'Poslovni IBAN'},
  identity:'Identiteta izdajatelja',payment:'Podatki za nakazilo',save:'Shrani podatke',saving:'Shranjujem …',loading:'Nalagam …',
  stable:'Sprememba ne prepiše podatkov na že shranjenih ponudbah ali izdanih računih.',
  limited:'Dokler ne vneseš naslova, davčne številke in veljavnega IBAN-a, podatki za izdajo računa niso popolni.',
  done:'Podatki podjetja so shranjeni.',error:'Podatkov ni bilo mogoče naložiti ali shraniti.',
  conflict:'Podatki so se spremenili drugje. Pred ponovnim urejanjem jih znova naloži.',
  reload:'Znova naloži podatke',reloadConfirm:'Zavržeš neshranjene spremembe?',
  postError:'Vnesi štirimestno slovensko poštno številko.',taxError:'Vnesi osem številk brez predpone SI.',
  ibanError:'Vnesi veljaven slovenski IBAN.',ibanHint:'Presledke lahko vneseš; pri shranjevanju se odstranijo.'},
 en:{title:'Company details',intro:'Edit the seller details that MyBiz uses on new documents.',
  fields:{legalName:'Legal name',address:'Street address',postalCode:'Postal code',city:'City',
   taxNumber:'Tax number',registrationNumber:'Registration number',iban:'Business IBAN'},
  identity:'Seller identity',payment:'Bank transfer details',save:'Save details',saving:'Saving…',loading:'Loading…',
  stable:'Changes do not overwrite details on saved quotes or issued invoices.',
  limited:'The address, tax number and valid IBAN are required to complete the invoice seller details.',
  done:'Company details saved.',error:'Could not load or save company details.',
  conflict:'The details changed elsewhere. Reload them before editing again.',
  reload:'Reload details',reloadConfirm:'Discard your unsaved changes?',
  postError:'Enter a four-digit Slovenian postal code.',taxError:'Enter eight digits without the SI prefix.',
  ibanError:'Enter a valid Slovenian IBAN.',ibanHint:'Spaces are allowed and will be removed on save.'}
};

function normalize(raw:string){return raw.replace(/\s+/g,'').toUpperCase()}
function validIban(raw:string){
 const s=normalize(raw);
 if(!/^SI\d{17}$/.test(s))return false;
 let mod=0;
 for(const n of s.slice(4)+'2818'+s.slice(2,4))mod=(mod*10+Number(n))%97;
 return mod===1;
}
const fields=Object.keys(limits) as Field[];
function readProfile(data:Record<string,string|null>):Profile{
 return Object.fromEntries(fields.map(k=>[k,data[cols[k]]??''])) as Profile;
}
export function CompanyProfile({org,locale,canWrite,onSaved}:{org:string;locale:Locale;canWrite:boolean;
 onSaved:(name:string)=>void}){
 const ask=useConfirm();
 const t=t9[locale],url='/api/v1/organizations/'+org;
 const [profile,setProfile]=useState<Profile|null>(null),[etag,setEtag]=useState<string|null>(null);
 const [revision,setRevision]=useState(0),[saving,setSaving]=useState(false),[loading,setLoading]=useState(true);
 const [message,setMessage]=useState<'done'|'error'|'conflict'|null>(null),[dirty,setDirty]=useState(false);
 const mounted=useRef(true);
 useEffect(()=>{mounted.current=true;return()=>{mounted.current=false}},[]);
 async function get(signal?:AbortSignal){
  const res=await fetch(url,{cache:'no-store',signal});
  if(!res.ok)throw Error('load');
  const revision=res.headers.get('ETag');
  if(!revision||!/^"[0-9a-f]{64}"$/.test(revision))throw Error('revision');
  return {profile:readProfile(await res.json()),revision};
 }
 useEffect(()=>{
  const controller=new AbortController();
  setLoading(true);
  get(controller.signal).then(result=>{
   if(!controller.signal.aborted){setProfile(result.profile);setEtag(result.revision);setDirty(false)}
  }).catch(()=>{if(!controller.signal.aborted)setMessage('error')})
   .finally(()=>{if(!controller.signal.aborted)setLoading(false)});
  return()=>controller.abort();
 },[url,revision]);
 async function reload(){
  if(dirty&&!await ask(t.reloadConfirm,'discard'))return;
  setMessage(null);setRevision(n=>n+1);
 }
 const errors=profile?{
  postalCode:profile.postalCode.trim()&&!/^[1-9]\d{3}$/.test(profile.postalCode.trim())?t.postError:'',
  taxNumber:profile.taxNumber.trim()&&!/^[1-9]\d{7}$/.test(profile.taxNumber.trim())?t.taxError:'',
  iban:profile.iban.trim()&&!validIban(profile.iban)?t.ibanError:''
 }:{postalCode:'',taxNumber:'',iban:''};
 async function save(e:FormEvent){
  e.preventDefault();
  if(!profile||!etag||!canWrite||saving||loading||!dirty||!profile.legalName.trim()||Object.values(errors).some(Boolean))return;
  setSaving(true);setMessage(null);
  try{
   const token=await csrf();
   const res=await fetch(url,{method:'PUT',headers:{[token.headerName]:token.token,'Content-Type':'application/json','If-Match':etag},
    body:JSON.stringify({...profile,iban:normalize(profile.iban)})});
   if(res.status===412){if(mounted.current)setMessage('conflict');return}
   if(!res.ok)throw Error('save');
   const fresh=await get();
   if(mounted.current){setProfile(fresh.profile);setEtag(fresh.revision);setDirty(false);setMessage('done');onSaved(fresh.profile.legalName)}
  }catch{if(mounted.current)setMessage('error')}finally{if(mounted.current)setSaving(false)}
 }
 function field(k:Field){
  const error=k==='taxNumber'||k==='postalCode'||k==='iban'?errors[k]:'';
  return <label key={k} className={['legalName','address','iban'].includes(k)?'company-profile-wide':undefined}>{t.fields[k]}
   <input id={'company-'+k} maxLength={limits[k]} required={k==='legalName'} value={profile?.[k]??''}
    inputMode={k==='taxNumber'||k==='postalCode'?'numeric':'text'} spellCheck={k==='iban'?false:undefined}
    autoComplete={k==='legalName'?'organization':k==='address'?'street-address':k==='postalCode'?'postal-code':k==='city'?'address-level2':'off'}
    aria-invalid={Boolean(error)||undefined} aria-describedby={error?'company-error-'+k:k==='iban'?'company-iban-hint':undefined}
    onChange={e=>{setProfile(prev=>prev?{...prev,[k]:e.target.value}:prev);setMessage(prev=>prev==='conflict'?prev:null);setDirty(true)}}/>
   {error&&<small className="company-profile-error" id={'company-error-'+k}>{error}</small>}
   {k==='iban'&&<small id="company-iban-hint">{t.ibanHint}</small>}
  </label>;
 }
 return <section id="company-profile" className="sales-workspace" aria-labelledby="company-profile-title">
  <header className="sales-hero"><div><h1 id="company-profile-title">{t.title}</h1><p>{t.intro}</p></div></header>
  {loading?<p className="loading" role="status">{t.loading}</p>:profile&&<>
   <form onSubmit={save} className="company-profile-form">
    <fieldset className="paper-card" disabled={!canWrite||saving}>
     <legend className="sr-only">{t.identity}</legend>
     <header className="paper-heading"><h2>{t.identity}</h2></header>
     <div className="company-profile-grid">{(['legalName','address','postalCode','city','taxNumber','registrationNumber'] as const).map(field)}</div>
    </fieldset>
    <fieldset className="paper-card" disabled={!canWrite||saving}>
     <legend className="sr-only">{t.payment}</legend>
     <header className="paper-heading"><h2>{t.payment}</h2></header>
     <div className="company-profile-grid">{field('iban')}</div>
    </fieldset>
    <p>{t.stable}</p>
    {(!profile.address.trim()||!profile.city.trim()||!profile.postalCode.trim()||!profile.taxNumber.trim()||!validIban(profile.iban))
     &&<p className="credit-test-note">{t.limited}</p>}
    {canWrite&&<button type="submit" className="primary-button" disabled={!dirty||!profile.legalName.trim()||saving||message==='conflict'||Object.values(errors).some(Boolean)}>{saving?t.saving:t.save}</button>}
   </form>
  </>}
  {message&&<div className={message==='done'?'feedback success':'feedback error'} role={message==='done'?'status':'alert'}>
   <p>{t[message]}</p>{(message==='error'||message==='conflict')&&<button type="button" className="secondary-button" onClick={reload}>{t.reload}</button>}
  </div>}
 </section>;
}
