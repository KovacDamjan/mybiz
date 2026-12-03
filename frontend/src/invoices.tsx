import {useEffect,useState,type FormEvent} from 'react';
import {type Locale} from './i18n';
import {csrf} from './auth';

type Line={key:string;productId:string|null;description:string;unit:string;quantity:string;price:string;discount:string};
type Draft={id:string;partnerId:string;invoiceDate:string;dueDate:string;notes:string;documentDiscount:string;version:number;lines:Line[]};
type ListRow={id:string;partner_name:string;invoice_date:string;total:string};
type Partner={id:string;name:string;active:boolean;country:string;kind:string;payment_days:number};
type Product={id:string;code:string;name:string;description:string;unit_id:string;price_text:string;discount_text:string;active:boolean};
type Unit={id:string;symbol:string};
type Saved={id:string;partner_id:string;invoice_date:string;due_date:string;notes:string;document_discount:string;version:number;total:string;lines:{product_id:string|null;description:string;unit:string;quantity:string;price:string;discount:string}[]};
const label = {
 sl:{title:'Osnutki računov',loading:'Nalagam osnutke …',new:'Nov osnutek',date:'Datum računa',due:'Rok plačila',partner:'Kupec',choose:'Izberi kupca',catalog:'Dodaj iz šifranta',manual:'Dodaj ročno postavko',description:'Opis',unit:'Enota',quantity:'Količina',price:'Cena na enoto (EUR)',discount:'Popust (%)',grandDiscount:'Popust na račun (%)',notes:'Opombe',save:'Shrani osnutek',preview:'Predogled',total:'Skupaj (EUR)',remove:'Odstrani',up:'Premakni gor',down:'Premakni dol',noRows:'Ni shranjenih osnutkov.',previous:'Prejšnja stran',next:'Naslednja stran',error:'Osnutka ni bilo mogoče naložiti ali shraniti. Preveri podatke in poskusi znova.',conflict:'Shranjevanje ni uspelo. Osnutek je bil morda spremenjen drugje; odpri ga znova, preden ponoviš spremembe.',notice:'Osnutek brez uradne številke. Izdaja, DDV in pošiljanje še niso omogočeni.',saved:'Osnutek je shranjen.',unsaved:'Spremembe niso shranjene. Jih želiš zavreči?'},
 en:{title:'Invoice drafts',loading:'Loading drafts…',new:'New draft',date:'Invoice date',due:'Due date',partner:'Customer',choose:'Select a customer',catalog:'Add from catalog',manual:'Add manual line',description:'Description',unit:'Unit',quantity:'Quantity',price:'Unit price (EUR)',discount:'Discount (%)',grandDiscount:'Invoice discount (%)',notes:'Notes',save:'Save draft',preview:'Preview',total:'Total (EUR)',remove:'Remove',up:'Move up',down:'Move down',noRows:'No saved drafts.',previous:'Previous page',next:'Next page',error:'Could not load or save the draft. Check the details and try again.',conflict:'Could not save. The draft may have changed elsewhere; reopen it before reapplying your edits.',notice:'Draft without an official number. Issuing, VAT and sending are not enabled.',saved:'Draft saved.',unsaved:'There are unsaved changes. Discard them?'}
};
const today=()=>new Intl.DateTimeFormat('sv-SE',{timeZone:'Europe/Ljubljana'}).format(new Date());
const dueDate=(input:string,days:number)=>{const d=new Date(input+'T00:00:00Z');d.setUTCDate(d.getUTCDate()+days);return d.toISOString().slice(0,10)};
const line=():Line=>({key:crypto.randomUUID(),productId:null,description:'',unit:'',quantity:'1',price:'0',discount:'0'});
const blank=():Draft=>({id:crypto.randomUUID(),partnerId:'',invoiceDate:today(),dueDate:today(),notes:'',documentDiscount:'0',version:0,lines:[line()]});
const fromSaved=(x:Saved):Draft=>({id:x.id,partnerId:x.partner_id,invoiceDate:x.invoice_date,dueDate:x.due_date,notes:x.notes,documentDiscount:String(x.document_discount),version:x.version,lines:x.lines.map(l=>({...l,productId:l.product_id,key:crypto.randomUUID(),quantity:String(l.quantity),price:String(l.price),discount:String(l.discount)}))});
function fixed(input:string,scale:number):bigint {
 const [whole,fraction='']=input.split('.');
 if(!/^\d+$/.test(whole)||!/^[0-9]*$/.test(fraction)||fraction.length>scale)throw Error('decimal');
 return BigInt(whole+fraction.padEnd(scale,'0'));
}
const halfUp=(n:bigint,d:bigint)=>(n+d/2n)/d;
function total(d:Draft): string {
 try {
  const discount=(n:string)=>{const pct=fixed(n,2);if(pct>10000n)throw Error('discount');return 10000n-pct};
  const subtotal=d.lines.reduce((a,l)=>a+halfUp(fixed(l.quantity,4)*fixed(l.price,4)*discount(l.discount),10000000000n),0n);
  const cents=halfUp(subtotal*discount(d.documentDiscount),10000n);
  return String(cents/100n)+'.'+String(cents%100n).padStart(2,'0');
 } catch {return '–'}
}
export function Invoices({org,locale,canWrite}:{org:string;locale:Locale;canWrite:boolean}){
 const t=label[locale];const base='/api/v1/organizations/'+org;
 const [rows,setRows]=useState<ListRow[]>([]),[partners,setPartners]=useState<Partner[]>([]),[products,setProducts]=useState<Product[]>([]),[units,setUnits]=useState<Unit[]>([]);
 const [page,setPage]=useState(0),[draft,setDraft]=useState<Draft|null>(null),[busy,setBusy]=useState(false),[loading,setLoading]=useState(true),[preview,setPreview]=useState(false),[dirty,setDirty]=useState(false),[notice,setNotice]=useState<'saved'|'conflict'|'error'|null>(null);
 async function api<T>(url:string,options:RequestInit={}):Promise<T>{
  const r=await fetch(base+url,{cache:'no-store',...options});if(!r.ok)throw Error(String(r.status));return r.json();
 }
 useEffect(()=>{let active=true;
  Promise.all([api<Partner[]>('/partners'),api<Product[]>('/products'),api<Unit[]>('/units')]).then(([a,b,c])=>{if(active){setPartners(a);setProducts(b);setUnits(c)}}).catch(()=>{if(active)setNotice('error')});
  return()=>{active=false};
 },[org]);
 useEffect(()=>{let active=true;setLoading(true);
  api<ListRow[]>('/invoice-drafts?page='+page).then(x=>{if(active)setRows(x)}).catch(()=>{if(active){setRows([]);setNotice('error')}}).finally(()=>{if(active)setLoading(false)});
  return()=>{active=false};
 },[org,page]);
 function change(p:Partial<Draft>){setDraft(d=>d?{...d,...p}:d);setDirty(true);setNotice(null)}
 function replace(d:Draft){setDraft(d);setPreview(false);setDirty(false);setNotice(null)}
 const canReplace=()=>!dirty||window.confirm(t.unsaved);
 async function open(id:string){
  if(!canReplace())return;
  setBusy(true);try{replace(fromSaved(await api<Saved>('/invoice-drafts/'+id)));if(!canWrite)setPreview(true)}catch{setNotice('error')}finally{setBusy(false)}
 }
 async function save(e:FormEvent){
  e.preventDefault();if(!draft||busy)return;
  setBusy(true);setNotice(null);
  try{
   const token=await csrf();
   const payload={...draft,lines:draft.lines.map(({key,...rest})=>rest)};
   const saved=await api<Saved>('/invoice-drafts/'+draft.id,{method:'PUT',headers:{'Content-Type':'application/json',[token.headerName]:token.token},body:JSON.stringify(payload)});
   setDraft(fromSaved(saved));setDirty(false);setNotice('saved');
   if(page===0)setRows(await api<ListRow[]>('/invoice-drafts?page=0'));else setPage(0);
  }catch(e){setNotice(e instanceof Error&&e.message==='409'?'conflict':'error')}finally{setBusy(false)}
 }
 const customers=partners.filter(p=>p.country==='SI'&&p.kind!=='SUPPLIER'&&(p.active||p.id===draft?.partnerId));
 function move(i:number,by:number){if(!draft)return;const next=[...draft.lines];[next[i],next[i+by]]=[next[i+by],next[i]];change({lines:next})}
 const numeric=(text:string,value:string,set:(v:string)=>void,maxDecimals:number,min=0,max?:number)=><label>{text}<input type="number" required min={min} max={max} step={10**-maxDecimals} value={value} onChange={e=>set(e.target.value)}/></label>;
 return <section id="invoice-drafts" aria-label={t.title}>
  <h2>{t.title}</h2><p>{t.notice}</p>{notice&&<p role={notice==='saved'?'status':'alert'}>{t[notice]}</p>}
  {canWrite&&<button type="button" disabled={busy} onClick={()=>{if(canReplace())replace(blank())}}>{t.new}</button>}
  {loading?<p role="status">{t.loading}</p>:rows.length?<ul>{rows.map(r=><li key={r.id}><button type="button" disabled={busy} onClick={()=>void open(r.id)}>{r.partner_name} · {r.invoice_date} · {(locale==='sl'?r.total.replace('.',','):r.total)+' EUR'}</button></li>)}</ul>:<p>{t.noRows}</p>}
  {page>0&&<button type="button" disabled={loading} onClick={()=>setPage(page-1)}>{t.previous}</button>} {rows.length===25&&<button type="button" disabled={loading} onClick={()=>setPage(page+1)}>{t.next}</button>}
  {draft&&canWrite&&<form onSubmit={save} className="invoice-form"><fieldset disabled={busy}>
   <label>{t.partner}<select required value={draft.partnerId} onChange={e=>{const p=customers.find(q=>q.id===e.target.value);change({partnerId:e.target.value,dueDate:p?dueDate(draft.invoiceDate,p.payment_days):draft.dueDate})}}><option value="">{t.choose}</option>{customers.map(p=><option value={p.id} key={p.id}>{p.name}</option>)}</select></label>
   <label>{t.date}<input type="date" required min="1900-01-01" max="9999-12-31" value={draft.invoiceDate} onChange={e=>{const date=e.target.value;if(date&&/^\d{4}-\d{2}-\d{2}$/.test(date))change({invoiceDate:date,dueDate:dueDate(date,customers.find(p=>p.id===draft.partnerId)?.payment_days??0)})}}/></label>
   <label>{t.due}<input type="date" required min={draft.invoiceDate} max="9999-12-31" value={draft.dueDate} onChange={e=>change({dueDate:e.target.value})}/></label>
   {draft.lines.map((l,i)=>{const update=(p:Partial<Line>)=>change({lines:draft.lines.map((x,j)=>j===i?{...x,...p}:x)});return <fieldset key={l.key}><legend>#{i+1}</legend>
    <label>{t.description}<textarea required maxLength={10000} value={l.description} onChange={e=>update({description:e.target.value})}/></label>
    <label>{t.unit}<input required maxLength={20} value={l.unit} onChange={e=>update({unit:e.target.value})}/></label>
    {numeric(t.quantity,l.quantity,quantity=>update({quantity}),4,0.0001,99999999.9999)}
    {numeric(t.price,l.price,price=>update({price}),4,0,999999999999.9999)}
    {numeric(t.discount,l.discount,discount=>update({discount}),2,0,100)}
    <div><button type="button" disabled={i===0} onClick={()=>move(i,-1)}>{t.up}</button> <button type="button" disabled={i===draft.lines.length-1} onClick={()=>move(i,1)}>{t.down}</button> <button type="button" disabled={draft.lines.length===1} onClick={()=>change({lines:draft.lines.filter((_,j)=>j!==i)})}>{t.remove}</button></div>
   </fieldset>})}
   <button type="button" onClick={()=>change({lines:[...draft.lines,line()]})}>{t.manual}</button>
   <label>{t.catalog}<select value="" onChange={e=>{const p=products.find(x=>x.id===e.target.value);if(p)change({lines:[...draft.lines,{...line(),productId:p.id,description:(p.name+(p.description?'\n'+p.description:'')).slice(0,10000),unit:units.find(u=>u.id===p.unit_id)?.symbol??'',price:p.price_text,discount:p.discount_text}]})}}><option value="">+</option>{products.filter(p=>p.active).map(p=><option key={p.id} value={p.id}>{p.code} · {p.name}</option>)}</select></label>
   {numeric(t.grandDiscount,draft.documentDiscount,documentDiscount=>change({documentDiscount}),2,0,100)}
   <label>{t.notes}<textarea maxLength={10000} value={draft.notes} onChange={e=>change({notes:e.target.value})}/></label>
   <button type="button" aria-expanded={preview} onClick={()=>setPreview(!preview)}>{t.preview}</button> <button type="submit">{t.save}</button>
  </fieldset></form>}
  {draft&&preview&&<div className="invoice-preview"><h3>{t.preview}</h3>
   <p>{partners.find(p=>p.id===draft.partnerId)?.name} · {draft.invoiceDate} → {draft.dueDate}</p>
   <ol>{draft.lines.map(l=><li key={l.key}>{l.description} · {l.quantity} {l.unit} × {l.price} EUR ({l.discount} %)</li>)}</ol>
   <p>{t.grandDiscount}: {draft.documentDiscount} %</p><p><strong>{t.total}: {locale==='sl'?total(draft).replace('.',','):total(draft)}</strong></p><p>{draft.notes}</p>
  </div>}
 </section>;
}
