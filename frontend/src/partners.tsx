import {useEffect,useRef,useState,type FormEvent} from 'react';
import type {Locale} from './i18n';
import {PartnerActivity} from './partner-activity';
const copy={
 sl:{title:'Poslovni partnerji',linked:'Povezani zapisi',intro:'Poišči partnerja in odpri njegove račune, ponudbe ali plačila.',add:'Nov partner',edit:'Uredi',save:'Shrani',cancel:'Prekliči',search:'Iskanje',error:'Podatkov ni bilo mogoče naložiti ali shraniti.',loading:'Nalaganje',name:'Naziv',address:'Naslov',postal_code:'Poštna številka',city:'Kraj',country:'Država (ISO)',tax_number:'Davčna številka',registration_number:'Matična številka',email:'E-pošta',contact:'Kontakt',notes:'Opombe',kind:'Vrsta',CUSTOMER:'Stranka',SUPPLIER:'Dobavitelj',BOTH:'Oboje',payment_days:'Plačilni rok (dni)',discount:'Popust (%)',active:'Aktiven',archived:'Arhiviran'},
 en:{title:'Business partners',linked:'Linked records',intro:'Find a business partner and open their invoices, quotes or payments.',add:'New partner',edit:'Edit',save:'Save',cancel:'Cancel',search:'Search',error:'Could not load or save data.',loading:'Loading',name:'Name',address:'Address',postal_code:'Postal code',city:'City',country:'Country (ISO)',tax_number:'Tax number',registration_number:'Registration number',email:'Email',contact:'Contact',notes:'Notes',kind:'Type',CUSTOMER:'Customer',SUPPLIER:'Supplier',BOTH:'Both',payment_days:'Payment terms (days)',discount:'Discount (%)',active:'Active',archived:'Archived'}
};
const keys=['name','address','postal_code','city','country','tax_number','registration_number','email','contact','notes','payment_days','discount'] as const;
const autofillFields=['name','registration_number','address','postal_code','city'] as const;
type AutofillFields=Partial<Record<typeof autofillFields[number],string>>;
type Partner={id:string;kind:'CUSTOMER'|'SUPPLIER'|'BOTH';active:boolean; autofill?:AutofillFields}&Record<typeof keys[number],string|number>;
type DirectoryResult={taxNumber:string;name:string;registrationNumber:string;address:string;postalCode:string;city:string};
type LookupState='idle'|'loading'|'found'|'missing'|'unavailable';
function lookupNumber(raw:string|number){
 const n=String(raw).trim().toUpperCase().replace(/[ -]/g,'').replace(/^SI/,'');
 return /^[1-9][0-9]{7}$/.test(n)?n:'';
}
const lookupCopy={
 sl:{loading:'Iščem poslovne podatke …',found:'Prazna polja so dopolnjena iz javnega seznama FURS. Pred shranjevanjem jih preveri.',missing:'V poslovnem seznamu FURS ni zadetka. Podatke lahko vneseš ročno.',unavailable:'Poslovni seznam FURS trenutno ni na voljo. Podatke lahko vneseš ročno.',retry:'Poskusi znova'},
 en:{loading:'Looking up business details…',found:'Empty fields were filled from the FURS public register. Review them before saving.',missing:'No match in the FURS business directory. You can enter the details manually.',unavailable:'The FURS business directory is unavailable. You can enter the details manually.',retry:'Try again'}
};
export function Partners({org,locale,canWrite}:{org:string;locale:Locale;canWrite:boolean}){
 const t=copy[locale],url='/api/v1/organizations/'+encodeURIComponent(org)+'/partners';
 const [rows,setRows]=useState<Partner[]>([]),[draft,setDraft]=useState<Partner|null>(null),[search,setSearch]=useState(''),[busy,setBusy]=useState(false),[error,setError]=useState(false),[loading,setLoading]=useState(true);
 const [activity,setActivity]=useState<Partner|null>(null);
 const [newPartner,setNewPartner]=useState(false),[lookup,setLookup]=useState<LookupState>('idle'),[lookupRetry,setLookupRetry]=useState(0);
 const draftId=draft?.id;
 const tax=newPartner&&draft&&String(draft.country).trim().toUpperCase()==='SI'?lookupNumber(draft.tax_number):'';
 const lc=lookupCopy[locale];
 const activityOpener=useRef<HTMLButtonElement>(null);
 useEffect(()=>{let alive=true;fetch(url,{cache:'no-store'}).then(r=>{if(!r.ok)throw Error();return r.json()}).then(v=>{if(alive)setRows(v)}).catch(()=>{if(alive)setError(true)}).finally(()=>{if(alive)setLoading(false)});return()=>{alive=false}},[url]);
 useEffect(()=>{
  if(!tax||!draftId||!canWrite){setLookup('idle');return}
  const signaler=new AbortController(), {signal}=signaler;
  setLookup('loading');
  const timer=window.setTimeout(async()=>{
   try {
    const csrf=await fetch('/api/v1/auth/csrf',{cache:'no-store',signal});
    if(!csrf.ok) throw Error();
    const token=await csrf.json();
    const reply=await fetch(url+'/lookup',{method:'POST',cache:'no-store',signal,headers:{'Content-Type':'application/json',[token.headerName]:token.token},body:JSON.stringify({taxNumber:tax})});
    if(signal.aborted)return;
    if(reply.status===404){setLookup('missing');return}
    if(!reply.ok)throw Error();
    const result:DirectoryResult=await reply.json();
    if(signal.aborted || result.taxNumber!==tax)return;
    const values:AutofillFields={name:result.name,registration_number:result.registrationNumber,address:result.address,postal_code:result.postalCode,city:result.city};
    setDraft(current=>{
     if(!current||current.id!==draftId||lookupNumber(current.tax_number)!==tax||String(current.country).toUpperCase()!=='SI')return current;
     const applied:AutofillFields={...current.autofill};
     const next={...current,autofill:applied};
     for(const k of autofillFields){const value=values[k];if(value&&!String(current[k]).trim()){next[k]=value;applied[k]=value}}
     return next;
    });
    setLookup('found');
   } catch { if(!signal.aborted)setLookup('unavailable') }
  },400);
  return()=>{window.clearTimeout(timer);signaler.abort()};
 },[tax,draftId,canWrite,url,lookupRetry]);
 function changeField(k:typeof keys[number],value:string){
  setDraft(current=>{
   if(!current)return current;
   const next={...current,[k]:value};
   if((k==='tax_number'&&lookupNumber(current.tax_number)!==lookupNumber(value)) ||
      (k==='country'&&String(current.country).toUpperCase()!==value.toUpperCase())){
    for(const key of autofillFields)if(current.autofill?.[key]===current[key])next[key]='';
    next.autofill=undefined;
   } else if(autofillFields.some(key=>key===k)&&current.autofill){
    next.autofill={...current.autofill}; delete next.autofill[k as keyof AutofillFields];
   }
   return next;
  });
 }
 async function save(e:FormEvent){e.preventDefault();if(!draft||!canWrite||busy)return;setBusy(true);setError(false);
 try{const c=await fetch('/api/v1/auth/csrf',{cache:'no-store'});if(!c.ok)throw Error();const token=await c.json();
 const body={name:draft.name,address:draft.address,postalCode:draft.postal_code,city:draft.city,country:String(draft.country).toUpperCase(),taxNumber:draft.tax_number,registrationNumber:draft.registration_number,email:draft.email,contact:draft.contact,notes:draft.notes,kind:draft.kind,paymentDays:Number(draft.payment_days),discount:String(draft.discount),active:draft.active};
 const r=await fetch(url+'/'+draft.id,{method:'PUT',headers:{'Content-Type':'application/json',[token.headerName]:token.token},body:JSON.stringify(body)});if(!r.ok)throw Error();
 const list=await fetch(url,{cache:'no-store'});if(!list.ok)throw Error();setRows(await list.json());setDraft(null);
 }catch{setError(true)}finally{setBusy(false)}}
 return <section id="partners-workspace" className="sales-workspace"><header className="sales-hero"><div><h1>{t.title}</h1><p>{t.intro}</p></div></header>{error&&<p role="alert">{t.error}</p>}{loading?<p role="status">{t.loading}</p>:<><div className="catalog-tabs"><input aria-label={t.search} placeholder={t.search} value={search} onChange={e=>setSearch(e.target.value)}/>{canWrite&&<button disabled={busy} onClick={()=>{setNewPartner(true);setDraft({id:crypto.randomUUID(),name:'',address:'',postal_code:'',city:'',country:'SI',tax_number:'',registration_number:'',email:'',contact:'',notes:'',kind:'CUSTOMER',payment_days:15,discount:'0',active:true})}}>{t.add}</button>}</div>
 {draft&&canWrite&&<form className="catalog-form" onSubmit={save}>{keys.map(k=><label key={k}>{t[k]}{k==='notes'?<textarea maxLength={10000} value={draft[k]} onChange={e=>changeField(k,e.target.value)}/>:<input name={k} required={['name','country','payment_days','discount'].includes(k)} type={k==='email'?'email':k==='payment_days'||k==='discount'?'number':'text'} min={k==='payment_days'||k==='discount'?0:undefined} max={k==='payment_days'?365:k==='discount'?100:undefined} step={k==='discount'?'.01':undefined} maxLength={k==='country'?2:undefined} value={draft[k]} onChange={e=>changeField(k,e.target.value)}/>}{k==='tax_number'&&tax&&lookup!=='idle'&&<small role="status" data-partner-lookup={lookup}>{lc[lookup]} {(lookup==='unavailable'||lookup==='missing')&&<button type="button" onClick={()=>setLookupRetry(n=>n+1)}>{lc.retry}</button>}</small>}</label>)}<label>{t.kind}<select value={draft.kind} onChange={e=>setDraft({...draft,kind:e.target.value as Partner['kind']})}>{(['CUSTOMER','SUPPLIER','BOTH'] as const).map(k=><option key={k} value={k}>{t[k]}</option>)}</select></label><label><input type="checkbox" checked={draft.active} onChange={e=>setDraft({...draft,active:e.target.checked})}/>{t.active}</label><div className="catalog-tabs"><button disabled={busy}>{t.save}</button><button type="button" disabled={busy} onClick={()=>setDraft(null)}>{t.cancel}</button></div></form>}
 {activity&&<PartnerActivity key={activity.id} url={url} partner={{id:activity.id,name:String(activity.name)}} locale={locale} onClose={()=>{setActivity(null);activityOpener.current?.focus()}}/>}
 <ul className="catalog-list catalog-service-list">{rows.filter(p=>(p.name+' '+p.tax_number+' '+p.city).toLowerCase().includes(search.toLowerCase())).map(p=><li key={p.id} data-partner-id={p.id}><span className="catalog-entry">{p.name} · {t[p.kind]}{!p.active?' · '+t.archived:''}</span>
 <div className="catalog-actions"><button type="button" data-partner-action="activity" disabled={busy} onClick={e=>{activityOpener.current=e.currentTarget;setActivity(p)}}>{t.linked}</button>{canWrite&&<button disabled={busy} onClick={()=>{setNewPartner(false);setDraft({...p})}}>{t.edit}</button>}</div></li>)}</ul></>}</section>
}
