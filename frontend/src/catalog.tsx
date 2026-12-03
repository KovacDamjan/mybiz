import {useEffect,useState,type FormEvent} from 'react';
import type {Locale} from './i18n';
import {CatalogCsv} from './catalog-csv';
type Row={id:string;name:string;active:boolean;symbol?:string;code?:string;description?:string;category_id?:string|null;unit_id?:string;price?:number|string;discount?:number|string;price_text?:string;discount_text?:string};
type Kind='categories'|'units'|'products';
const labels={
 sl:{company:'Podjetje',catalog:'Šifrant storitev',categories:'Kategorije',units:'Merske enote',products:'Storitve',add:'Dodaj',edit:'Uredi',save:'Shrani',cancel:'Prekliči',name:'Naziv',symbol:'Oznaka',code:'Šifra',description:'Opis',category:'Kategorija',unit:'Enota',price:'Cena (EUR)',discount:'Popust (%)',active:'Aktivno',error:'Podatkov ni bilo mogoče naložiti ali shraniti.',loading:'Nalaganje',none:'Brez kategorije',choose:'Izberi',search:'Iskanje',legal_name:'Polni naziv',address:'Naslov',postal_code:'Poštna številka',city:'Kraj',tax_number:'Davčna številka',registration_number:'Matična številka',iban:'IBAN',saved:'Shranjeno'},
 en:{company:'Company',catalog:'Service catalog',categories:'Categories',units:'Units',products:'Services',add:'Add',edit:'Edit',save:'Save',cancel:'Cancel',name:'Name',symbol:'Symbol',code:'Code',description:'Description',category:'Category',unit:'Unit',price:'Price (EUR)',discount:'Discount (%)',active:'Active',error:'Could not load or save data.',loading:'Loading',none:'No category',choose:'Select',search:'Search',legal_name:'Legal name',address:'Address',postal_code:'Postal code',city:'City',tax_number:'Tax number',registration_number:'Registration number',iban:'IBAN',saved:'Saved'}
};
const companyFields=['legal_name','address','postal_code','city','tax_number','registration_number','iban'] as const;
const companyKeys=['legalName','address','postalCode','city','taxNumber','registrationNumber','iban'];
async function request(path:string,body?:unknown){
 let init:RequestInit={cache:'no-store'};
 if(body!==undefined){
  const res=await fetch('/api/v1/auth/csrf',{cache:'no-store'});if(!res.ok)throw Error('csrf');
  const token=await res.json();init={...init,method:'PUT',headers:{'Content-Type':'application/json',[token.headerName]:token.token},body:JSON.stringify(body)};
 }
 const res=await fetch(path,init);if(!res.ok)throw Error('request');
 return body===undefined?await res.json():undefined;
}
export function Catalog({org,locale,canWrite}:{org:string;locale:Locale;canWrite:boolean}){
 const t=labels[locale],base='/api/v1/organizations/'+encodeURIComponent(org);
 const [data,setData]=useState<Record<Kind,Row[]>>({categories:[],units:[],products:[]});
 const [company,setCompany]=useState<Record<string,string>>({});
 const [tab,setTab]=useState<Kind|'company'>('products');
 const [draft,setDraft]=useState<Row|null>(null);
 const [search,setSearch]=useState('');
 const [busy,setBusy]=useState(false);
 const [loading,setLoading]=useState(true);
 const [error,setError]=useState(false);
 const [saved,setSaved]=useState(false);
 async function load(){
  const [c,cat,u,p]=await Promise.all([request(base),request(base+'/categories'),request(base+'/units'),request(base+'/products')]);
  setCompany(c);setData({categories:cat,units:u,products:p});
 }
 useEffect(()=>{let alive=true;setLoading(true);setError(false);
  Promise.all([request(base),request(base+'/categories'),request(base+'/units'),request(base+'/products')]).then(([c,cat,u,p])=>{if(alive){setCompany(c);setData({categories:cat,units:u,products:p})}}).catch(()=>{if(alive)setError(true)}).finally(()=>{if(alive)setLoading(false)});return()=>{alive=false}},[base]);
 async function save(e:FormEvent){e.preventDefault();if(!canWrite||busy)return;setBusy(true);setError(false);setSaved(false);
  try{
   if(tab==='company'){await request(base,Object.fromEntries(companyFields.map((f,i)=>[companyKeys[i],company[f]??''])))}
   else if(draft){const body=tab==='products'?{code:draft.code,name:draft.name,description:draft.description??'',categoryId:draft.category_id||null,unitId:draft.unit_id,price:String(draft.price),discount:String(draft.discount),active:draft.active}:tab==='units'?{name:draft.name,symbol:draft.symbol,active:draft.active}:{name:draft.name,active:draft.active};
    await request(base+'/'+tab+'/'+draft.id,body);setDraft(null)}
   await load();setSaved(true);
  }catch{setError(true)}finally{setBusy(false)}
 }
 const field=(k:keyof Row,v:string|boolean)=>setDraft(d=>d?{...d,[k]:v}:null);
 if(loading)return <p role="status">{t.loading}</p>;
 return <section><h2>{t.catalog}</h2><div className="catalog-tabs">{(['company','products','categories','units'] as const).map(k=><button key={k} type="button" disabled={busy} aria-pressed={tab===k} onClick={()=>{setTab(k);setDraft(null);setSearch('');setSaved(false);setError(false)}}>{t[k]}</button>)}</div>
 {error&&<p role="alert">{t.error}</p>}{saved&&<p role="status">{t.saved}</p>}
 {tab==='company'?<form className="catalog-form" onSubmit={save}>{companyFields.map(k=><label key={k}>{t[k]}<input disabled={!canWrite||busy} required={k==='legal_name'} value={company[k]??''} onChange={e=>setCompany(c=>({...c,[k]:e.target.value}))}/></label>)}{canWrite&&<button disabled={busy}>{t.save}</button>}</form>:<>
 <div className="catalog-tabs"><input aria-label={t.search} placeholder={t.search} value={search} onChange={e=>setSearch(e.target.value)}/>{canWrite&&<button disabled={busy} onClick={()=>{setDraft({id:crypto.randomUUID(),name:'',active:true,code:'',symbol:'',description:'',unit_id:'',category_id:null,price:'0',discount:'0'});setSaved(false)}}>{t.add}</button>}</div>
 {tab==='products'&&<CatalogCsv key={org} base={base} locale={locale} canWrite={canWrite} onImported={load}/>}
 {draft&&<form className="catalog-form" onSubmit={save}>
 <label>{t.name}<input required maxLength={tab==='products'?200:tab==='units'?80:120} value={draft.name} onChange={e=>field('name',e.target.value)}/></label>
 {tab==='units'&&<label>{t.symbol}<input required maxLength={20} value={draft.symbol??''} onChange={e=>field('symbol',e.target.value)}/></label>}
 {tab==='products'&&<><label>{t.code}<input required maxLength={40} value={draft.code??''} onChange={e=>field('code',e.target.value)}/></label><label>{t.description}<textarea maxLength={10000} value={draft.description??''} onChange={e=>field('description',e.target.value)}/></label><label>{t.category}<select value={draft.category_id??''} onChange={e=>field('category_id',e.target.value)}><option value="">{t.none}</option>{data.categories.filter(x=>x.active||x.id===draft.category_id).map(x=><option key={x.id} value={x.id}>{x.name}</option>)}</select></label><label>{t.unit}<select required value={draft.unit_id??''} onChange={e=>field('unit_id',e.target.value)}><option value="">{t.choose}</option>{data.units.filter(x=>x.active||x.id===draft.unit_id).map(x=><option key={x.id} value={x.id}>{x.name} ({x.symbol})</option>)}</select></label><label>{t.price}<input type="number" required min="0" max="999999999999.9999" step="0.0001" value={draft.price??''} onChange={e=>field('price',e.target.value)}/></label><label>{t.discount}<input type="number" required min="0" max="100" step="0.01" value={draft.discount??''} onChange={e=>field('discount',e.target.value)}/></label></>}
 <label><input type="checkbox" checked={draft.active} onChange={e=>field('active',e.target.checked)}/> {t.active}</label><div className="catalog-tabs"><button disabled={busy}>{t.save}</button><button type="button" disabled={busy} onClick={()=>setDraft(null)}>{t.cancel}</button></div></form>}
 <ul className="catalog-list">{data[tab].filter(x=>(x.name+' '+(x.code??'')).toLowerCase().includes(search.toLowerCase())).map(x=><li key={x.id}><span>{x.code?x.code+' · ':''}{x.name}{x.symbol?' ('+x.symbol+')':''}{x.price!==undefined?' · '+new Intl.NumberFormat(locale==='sl'?'sl-SI':'en-GB',{style:'currency',currency:'EUR'}).format(Number(x.price)):''}{!x.active?' · '+t.active+': ✗':''}</span>{canWrite&&<button disabled={busy} onClick={()=>{setDraft({...x,price:x.price_text??x.price,discount:x.discount_text??x.discount});setSaved(false)}}>{t.edit}</button>}</li>)}</ul></>}</section>
}
