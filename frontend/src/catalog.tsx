import {useConfirm} from './confirmation-dialog';
import {useEffect,useRef,useState,type FormEvent} from 'react';
import {csrf} from './auth';
import type {Locale} from './i18n';
import {CatalogCsv} from './catalog-csv';
import {Icon} from './icons';
import './catalog-workspace.css';
import {CatalogPrices,exactCatalogPrice} from './catalog-prices';
import {type VatRateCode,type VatRates,unresolvedVatRates,vatLabel,vatUi} from './vat-rates';

type Row={id:string;name:string;active:boolean;symbol?:string;code?:string;description?:string;category_id?:string|null;unit_id?:string;
 vat_rate_code?:VatRateCode|null;price?:number|string;discount?:number|string;price_text?:string;discount_text?:string};
type Kind='categories'|'units'|'products';
type Tab=Kind|'vat'|'transfer';
type Work={row:Row;mode:'new'|'edit'|'duplicate'};
type Filter='all'|'active'|'archived';
const labels={
 sl:{company:'Podjetje',catalog:'Šifrant storitev',intro:'Uredi storitve, njihove cene in enote na enem mestu.',categories:'Kategorije',
  units:'Merske enote',products:'Storitve',add:'Dodaj',edit:'Uredi',duplicate:'Podvoji',history:'Zgodovina cen',save:'Shrani',cancel:'Prekliči',
  name:'Naziv',symbol:'Oznaka',code:'Šifra',description:'Opis',category:'Kategorija',unit:'Enota',price:'Cena (EUR)',discount:'Popust (%)',
  active:'Aktivno',archived:'Arhiv',all:'Vsi',filter:'Status',error:'Podatkov ni bilo mogoče naložiti ali shraniti.',loading:'Nalagam šifrant …',
  none:'Brez kategorije',choose:'Izberi',search:'Išči po nazivu, šifri ali opisu',legal_name:'Polni naziv',address:'Naslov',postal_code:'Poštna številka',
  city:'Kraj',tax_number:'Davčna številka',registration_number:'Matična številka',iban:'IBAN',saved:'Shranjeno.',
  empty:'Ni zadetkov. Poskusi spremeniti filtre ali dodaj zapis.',creating:'Nov zapis',editing:'Urejanje zapisa',copying:'Nova kopija storitve',
  copyNote:'Izvirnik ostane nespremenjen. Kopijo lahko urediš in shraniš z novo šifro.',codeRequired:'Vnesi novo, enolično šifro.',
  duplicateCode:'Ta šifra že obstaja. Uporabi drugo.',conflict:'Podatki niso bili shranjeni. Preveri šifro in izbrano enoto ali kategorijo.',
  amountError:'Cena ima lahko do štiri decimalke, popust od 0 do 100 pa do dve.',discard:'Zavržeš neshranjene spremembe?',
  retry:'Poskusi znova',reloadError:'Shranjeno, a prikaza ni bilo mogoče osvežiti.',results:'Zadetki'},
 en:{company:'Company',catalog:'Service catalog',intro:'Manage your services, prices and units in one place.',categories:'Categories',units:'Units',
  products:'Services',add:'Add',edit:'Edit',duplicate:'Duplicate',history:'Price history',save:'Save',cancel:'Cancel',name:'Name',symbol:'Symbol',
  code:'Code',description:'Description',category:'Category',unit:'Unit',price:'Price (EUR)',discount:'Discount (%)',active:'Active',archived:'Archived',
  all:'All',filter:'Status',error:'Could not load or save data.',loading:'Loading catalog…',none:'No category',choose:'Select',
  search:'Search by name, code or description',legal_name:'Legal name',address:'Address',postal_code:'Postal code',city:'City',tax_number:'Tax number',
  registration_number:'Registration number',iban:'IBAN',saved:'Saved.',empty:'No results. Try changing the filters or adding a record.',
  creating:'New record',editing:'Edit record',copying:'New copy of service',copyNote:'The original stays unchanged. Edit the copy and save it with a new code.',
  codeRequired:'Enter a new, unique code.',duplicateCode:'This code already exists. Choose another.',
  conflict:'Nothing was saved. Check the code and selected unit or category.',amountError:'Use up to four decimals for price and up to two for discounts from 0 to 100.',
  discard:'Discard unsaved changes?',retry:'Retry',reloadError:'Saved, but the list could not be refreshed.',results:'Results'}
};
const guide={
 sl:{title:'Šifrant',add:'Nova storitev',unit:'Storitev (privzeta enota)',first:'Tu pripraviš storitve in cene, ki jih nato izbereš na računu.',addTitle:'Nova storitev',editTitle:'Uredi storitev',more:'Dodatne nastavitve storitve',import:'Uvoz in izvoz',vat:'Stopnje DDV',
  nav:'Razdelki šifranta',list:'Seznam storitev',moreActions:'Več možnosti',newCategory:'Nova kategorija',newUnit:'Nova enota',
  categoriesHelp:'S kategorijami združiš podobne storitve.',unitsHelp:'Dodaj enote, ki jih uporabljaš na računih, na primer ure ali kose.',
  vatHelp:'Stopnjo lahko določiš pri posamezni storitvi. Podatke izdajatelja urejaš ločeno.',vatNone:'Stopenj DDV ni bilo mogoče prikazati.',
  companyLink:'Odpri podatke podjetja',transferHelp:'Prenesi obstoječi šifrant v CSV ali uvozi nove storitve s predogledom.',
  emptyCatalog:'Še nimaš storitev. Dodaj prvo s klikom na Nova storitev.',back:'Nazaj na seznam'},
 en:{title:'Catalog',add:'New service',unit:'Service (default unit)',first:'Set up services and prices here, then pick them when preparing an invoice.',addTitle:'New service',editTitle:'Edit service',more:'Additional service settings',import:'Import and export',vat:'VAT rates',
  nav:'Catalog sections',list:'Service list',moreActions:'More actions',newCategory:'New category',newUnit:'New unit',
  categoriesHelp:'Use categories to group related services.',unitsHelp:'Add the units you use on invoices, such as hours or items.',
  vatHelp:'Set the rate on individual services. Issuer information is managed separately.',vatNone:'VAT rates could not be displayed.',
  companyLink:'Open company details',transferHelp:'Download your catalog as CSV or preview a CSV before importing new services.',
  emptyCatalog:'No services yet. Choose New service to add your first.',back:'Back to list'}
};
const serviceDefault='__mybiz_service_unit__';
const sections:Tab[]=['products','categories','units','vat','transfer'];
const fold=(s:string)=>s.toLowerCase().normalize('NFD').replace(/\p{M}/gu,'');
const blank=():Row=>({id:crypto.randomUUID(),name:'',active:true,code:'',symbol:'',description:'',unit_id:'',category_id:null,price:'0.00',discount:'0.00'});
async function request(path:string,body?:unknown){
 let init:RequestInit={cache:'no-store'};
 if(body!==undefined){
  const token=await csrf();
  init={...init,method:'PUT',headers:{'Content-Type':'application/json',[token.headerName]:token.token},body:JSON.stringify(body)};
 }
 const res=await fetch(path,init);if(!res.ok)throw Error(String(res.status));
 return body===undefined?await res.json():undefined;
}
const decimals=(raw:string|number|undefined,scale:number)=>{
 const n=String(raw??'').trim().replace(',','.');
 if(!(scale===4?/^\d{1,12}(\.\d{1,4})?$/:/^\d{1,3}(\.\d{1,2})?$/).test(n))throw Error('amount');
 if(scale===2&&Number(n)>100)throw Error('amount');
 return n;
};

export function Catalog({org,locale,canWrite}:{org:string;locale:Locale;canWrite:boolean}){
 const ask=useConfirm();
 const t=labels[locale],g=guide[locale],v=vatUi[locale],base='/api/v1/organizations/'+encodeURIComponent(org);
 const [data,setData]=useState<Record<Kind,Row[]>>({categories:[],units:[],products:[]});
 const [vatRates,setVatRates]=useState<VatRates>(unresolvedVatRates);
 const [tab,setTab]=useState<Tab>('products');
 const [draft,setDraft]=useState<Work|null>(null),[dirty,setDirty]=useState(false);
 const [history,setHistory]=useState<Row|null>(null);
 const [search,setSearch]=useState(''),[filter,setFilter]=useState<Filter>('all');
 const [busy,setBusy]=useState(false),[loading,setLoading]=useState(true),[reload,retry]=useState(0);
 const [error,setError]=useState<'error'|'conflict'|'amountError'|'reloadError'|null>(null);
 const [loadError,setLoadError]=useState(false),[saved,setSaved]=useState(false);
 const opener=useRef<HTMLElement|null>(null);
 const formField=useRef<HTMLInputElement>(null),codeField=useRef<HTMLInputElement>(null);
 const newButton=useRef<HTMLButtonElement>(null);
 async function load(){
  const [cat,u,p]=await Promise.all([request(base+'/categories'),request(base+'/units'),request(base+'/products')]);
  setData({categories:cat,units:u,products:p});
 }
 useEffect(()=>{let alive=true;setLoading(true);setLoadError(false);
  Promise.all([request(base+'/categories'),request(base+'/units'),request(base+'/products')])
   .then(([cat,u,p])=>{if(alive)setData({categories:cat,units:u,products:p})})
   .catch(()=>{if(alive)setLoadError(true)}).finally(()=>{if(alive)setLoading(false)});
  return()=>{alive=false};
 },[base,reload]);
 useEffect(()=>{let alive=true;request(base+'/invoice-settings/vat-rates').then(x=>{if(alive)setVatRates(x)}).catch(()=>{if(alive)setVatRates(unresolvedVatRates)});return()=>{alive=false}},[base,reload]);
 useEffect(()=>{if(draft?.mode==='duplicate')codeField.current?.focus();else if(draft)formField.current?.focus()},[draft?.row.id,draft?.mode]);

 const canLeave=async()=>!dirty||await ask(t.discard,'discard');
 async function open(mode:Work['mode'],element:HTMLElement,source?:Row){
  if(!await canLeave())return;
  opener.current=element;setHistory(null);setDirty(false);setSaved(false);setError(null);
  const row=source?{...source,price:source.price_text??source.price,discount:source.discount_text??source.discount}:blank();
  if(mode==='new'&&tab==='products'){
   const codes=new Set(data.products.map(p=>p.code));
   for(let code=1;;code++){const candidate='ST-'+String(code).padStart(3,'0');if(!codes.has(candidate)){row.code=candidate;break}}
   row.unit_id=serviceDefault;row.price='';
  }
  if(mode==='duplicate'){row.id=crypto.randomUUID();row.code=''}
  setDraft({row,mode});
 }
 function closeDraft(){
  setDraft(null);setDirty(false);setError(null);
  requestAnimationFrame(()=>{if(opener.current?.isConnected)opener.current.focus();else newButton.current?.focus()});
 }
 function closeHistory(){setHistory(null);opener.current?.focus()}
 const row=draft?.row;
 const codeClash=tab==='products'&&!!row?.code?.trim()&&data.products.some(p=>p.id!==row.id&&p.code===row.code?.trim());
 const field=(k:keyof Row,v:string|boolean)=>{setDraft(d=>d?{...d,row:{...d.row,[k]:v}}:null);setDirty(true);setError(null)};
 async function save(e:FormEvent){
  e.preventDefault();if(!canWrite||busy||codeClash||tab==='vat'||tab==='transfer'||!row)return;setBusy(true);setError(null);setSaved(false);
  try{
    const body=tab==='products'?{code:row.code,name:row.name,description:row.description??'',categoryId:row.category_id||null,
     unitId:row.unit_id===serviceDefault?null:row.unit_id,price:decimals(row.price,4),vatRateCode:row.vat_rate_code||null,discount:decimals(row.discount,2),active:row.active}
     :tab==='units'?{name:row.name,symbol:row.symbol,active:row.active}:{name:row.name,active:row.active};
    await request(base+'/'+tab+'/'+row.id+(tab==='products'&&row.unit_id===serviceDefault?'/service':''),body);
    closeDraft();
   setDirty(false);setSaved(true);
   try{await load()}catch{setError('reloadError')}
  }catch(e){const code=(e as Error).message;setError(code==='amount'?'amountError':code==='409'?'conflict':'error')}
  finally{setBusy(false)}
 }
 if(loading)return <p role="status">{t.loading}</p>;
 if(loadError)return <div><p role="alert">{t.error}</p><button onClick={()=>retry(x=>x+1)}>{t.retry}</button></div>;
 const needle=fold(search.trim()),category=(x:Row)=>data.categories.find(c=>c.id===x.category_id)?.name??'',
  unit=(x:Row)=>data.units.find(u=>u.id===x.unit_id)?.symbol??'';
 const list=tab==='products'||tab==='categories'||tab==='units';
 const visible=list?data[tab].filter(x=>(filter==='all'||x.active===(filter==='active'))&&
  fold([x.name,x.code,x.symbol,x.description,category(x),unit(x)].filter(Boolean).join(' ')).includes(needle))
  .sort((a,b)=>a.name.localeCompare(b.name,locale==='sl'?'sl-SI':'en-GB')||(a.code??'').localeCompare(b.code??'')):[];
 function sectionLabel(key:Tab){return key==='vat'?g.vat:key==='transfer'?g.import:t[key]}
 async function selectSection(key:Tab){
  if(key===tab||busy||!await canLeave())return;
  setTab(key);setDraft(null);setHistory(null);setDirty(false);setSearch('');setFilter('all');setSaved(false);setError(null);
 }
 const addLabel=tab==='products'?g.add:tab==='categories'?g.newCategory:g.newUnit;
 return <section id="catalog-workspace" className="sales-workspace catalog-workspace" aria-labelledby="catalog-heading">
  <header className="sales-hero"><div><h1 id="catalog-heading">{g.title}</h1><p>{g.first}</p></div>
   {canWrite&&list&&!draft&&<button ref={newButton} id="catalog-new" type="button" className="primary-button" disabled={busy}
     onClick={e=>open('new',e.currentTarget)}><Icon name="plus"/>{addLabel}</button>}</header>
  <nav className="catalog-sections" aria-label={g.nav}>{sections.map((key,i)=><button type="button" key={key} data-catalog-section={key}
    disabled={busy} aria-pressed={tab===key} onClick={()=>selectSection(key)}>
    <Icon name={(['catalog','brief','asset','tax','download'] as const)[i]} size={17}/>{sectionLabel(key)}
  </button>)}</nav>
  {error&&<p className="feedback error" role="alert">{t[error]}</p>}{saved&&<p className="feedback success" role="status">{t.saved}</p>}
  {tab==='vat'&&<section className="paper-card catalog-section-card" aria-labelledby="catalog-vat-heading">
   <h2 id="catalog-vat-heading">{g.vat}</h2><p>{g.vatHelp}</p>
   {vatRates.rates.length?<ul className="catalog-rate-list">{vatRates.rates.map(r=><li key={r.code}>{vatLabel(r.code,locale)}</li>)}</ul>:<p>{g.vatNone}</p>}
   <a className="secondary-button" href="#company-profile">{g.companyLink}</a>
  </section>}
  {tab==='transfer'&&<section className="paper-card catalog-section-card" aria-labelledby="catalog-transfer-heading">
   <h2 id="catalog-transfer-heading">{g.import}</h2><p>{g.transferHelp}</p>
   <CatalogCsv key={org} base={base} locale={locale} canWrite={canWrite} onImported={load}/>
  </section>}
  {list&&<>
  {draft&&row&&<form id="catalog-editor" className="catalog-form paper-card" onSubmit={save}>
   <header className="paper-heading"><div><h2>{tab==='products'&&draft.mode!=='duplicate'?(draft.mode==='new'?g.addTitle:g.editTitle):draft.mode==='new'?addLabel:t[draft.mode==='duplicate'?'copying':'editing']}</h2>
    {draft.mode==='duplicate'&&<p id="catalog-copy-note">{t.copyNote}</p>}</div></header>
   <label>{t.name}<input ref={formField} id="catalog-name" required maxLength={tab==='products'?200:tab==='units'?80:120}
    value={row.name} onChange={e=>field('name',e.target.value)}/></label>
   {tab==='units'&&<label>{t.symbol}<input required maxLength={20} value={row.symbol??''} onChange={e=>field('symbol',e.target.value)}/></label>}
   {tab==='products'&&<>
    <div className="finance-fields">
     <label>{v.grossPrice}<input id="catalog-price" inputMode="decimal" required maxLength={17} value={row.price??''} onChange={e=>field('price',e.target.value)}/></label>
     <label>{t.unit}<select required value={row.unit_id??''} onChange={e=>field('unit_id',e.target.value)}>
      <option value="">{t.choose}</option><option value={serviceDefault}>{g.unit}</option>{data.units.filter(x=>x.active||x.id===row.unit_id).map(x=><option key={x.id} value={x.id}>{x.name} ({x.symbol})</option>)}</select></label>
    </div>
    <details id="catalog-service-options" className="catalog-option-panel" open={draft.mode==='duplicate'||codeClash||undefined}><summary>{g.more}</summary>
    {vatRates.rates.length>0&&<label>{v.rate}<select id="catalog-vat-rate" value={row.vat_rate_code??''} onChange={e=>field('vat_rate_code',e.target.value)}>
     <option value="">{v.automatic}</option>{vatRates.rates.map(r=><option key={r.code} value={r.code}>{vatLabel(r.code,locale)}</option>)}
    </select></label>}
     <div className="finance-fields">
      <label>{t.code}<input id="catalog-code" ref={codeField} required maxLength={40} value={row.code??''}
       aria-invalid={codeClash||undefined} aria-describedby={codeClash?'catalog-code-error':draft.mode==='duplicate'?'catalog-code-hint':undefined}
       onChange={e=>field('code',e.target.value)}/></label>
      <label>{t.category}<select value={row.category_id??''} onChange={e=>field('category_id',e.target.value)}>
       <option value="">{t.none}</option>{data.categories.filter(x=>x.active||x.id===row.category_id).map(x=><option key={x.id} value={x.id}>{x.name}</option>)}</select></label>
      <label>{t.discount}<input id="catalog-discount" inputMode="decimal" required maxLength={6} value={row.discount??''} onChange={e=>field('discount',e.target.value)}/></label>
     </div>
     <label>{t.description}<textarea maxLength={10000} value={row.description??''} onChange={e=>field('description',e.target.value)}/></label>
     {codeClash?<p id="catalog-code-error" className="feedback error" role="alert">{t.duplicateCode}</p>
      :draft.mode==='duplicate'&&<p id="catalog-code-hint">{t.codeRequired}</p>}
    </details>
   </>}
   <label><input id="catalog-active" type="checkbox" checked={row.active} onChange={e=>field('active',e.target.checked)}/> {t.active}</label>
   <div className="catalog-tabs"><button type="submit" className="primary-button" disabled={busy||codeClash}>{t.save}</button>
    <button type="button" className="secondary-button" disabled={busy} onClick={closeDraft}>{t.cancel}</button></div>
  </form>}
  {history&&<CatalogPrices key={history.id} base={base} id={history.id} name={history.name} locale={locale} onClose={closeHistory}/>}
  <section className="paper-card catalog-section-card" hidden={!!draft} aria-labelledby="catalog-list-title">
   <header className="paper-heading"><div><h2 id="catalog-list-title">{tab==='products'?g.list:sectionLabel(tab)}</h2>
    {tab!=='products'&&<p>{tab==='categories'?g.categoriesHelp:g.unitsHelp}</p>}</div>
    <span className="catalog-count">{t.results}: {visible.length}</span></header>
   <div className="catalog-toolbar">
    <label>{t.search}<input id="catalog-search" type="search" value={search} onChange={e=>setSearch(e.target.value)}/></label>
    <label>{t.filter}<select id="catalog-status-filter" value={filter} onChange={e=>setFilter(e.target.value as Filter)}>
     <option value="all">{t.all}</option><option value="active">{t.active}</option><option value="archived">{t.archived}</option></select></label>
   </div>
   {!visible.length?<p>{tab==='products'&&!data.products.length?g.emptyCatalog:t.empty}</p>
    :<ul className="catalog-list catalog-service-list">{visible.map(x=>
    <li key={x.id} data-product-code={x.code??undefined}>
     <div className="catalog-entry"><strong>{x.name}{x.symbol?' ('+x.symbol+')':''}</strong>
      <div className="catalog-meta">
       {x.price!==undefined&&<span className="catalog-price">{exactCatalogPrice(x.price_text??String(x.price),locale)}{unit(x)?' / '+unit(x):''}</span>}
       {x.code&&<span>{x.code}</span>}{category(x)&&<span>{category(x)}</span>}
       {x.vat_rate_code&&<span>{vatLabel(x.vat_rate_code,locale)}</span>}{!x.active&&<span className="pill">{t.archived}</span>}
      </div>
     </div>
     <div className="catalog-actions">
      {canWrite&&<button type="button" className="secondary-button" disabled={busy} onClick={e=>open('edit',e.currentTarget,x)}>{t.edit}</button>}
      {tab==='products'&&<details className="catalog-row-options"><summary>{g.moreActions}</summary><div>
       {canWrite&&<button type="button" data-catalog-action="duplicate" disabled={busy} onClick={e=>open('duplicate',e.currentTarget,x)}>{t.duplicate}</button>}
       <button type="button" data-catalog-action="history" disabled={busy} onClick={async e=>{
        const trigger=e.currentTarget;if(!await canLeave())return;opener.current=trigger;setDraft(null);setDirty(false);setHistory(x);setError(null)}}>{t.history}</button>
      </div></details>}
     </div>
    </li>)}</ul>}
  </section></>}
 </section>
}
