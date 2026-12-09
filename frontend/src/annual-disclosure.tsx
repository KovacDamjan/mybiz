import type {Locale} from './i18n';

type Kind='A'|'B'|'C';
const kinds=['A','B','C'] as const;
type Entry={name:string;taxId:string;kind:Kind|'';amount:string;source:string};
export type Disclosure={choice:'NONE'|'DECLARED';source:string;entries:Entry[]};
const copies={
 sl:{title:'Prihodki od povezanih oseb ali delodajalca',annex:'Priloga 16 · delovni pregled',
  hint:'Vnesi že preverjene računovodske prihodke. Zneski so del prihodkov, ne dodatek k njim. MyBiz ne določa povezanosti.',
  choice:'Ali je imel tvoj s.p. prihodke od tvojega delodajalca ali povezane osebe?',unknown:'Še ni pregledano',none:'Ne',declared:'Da',
  noFields:'Dodatnih podatkov ni treba vnesti. Odgovor preveri pred shranjevanjem kot pregledano.',optionalNote:'Dodaj opombo (neobvezno)',
  add:'Dodaj osebo ali delodajalca',remove:'Odstrani',entry:'Vnos',name:'Naziv osebe ali delodajalca',id:'Slovenska davčna številka',
  kind:'Vrsta povezanosti',pick:'Izberi vrsto',amount:'Prihodki (EUR)',source:'Vir in kratka opomba',noneSource:'Na čem temelji ugotovitev?',
  total:'Skupaj za Prilogo 16',limit:'Najprej odstrani vnose, če želiš spremeniti ugotovitev.',
  nameLimit:'Shema XML v11 sprejme največ 93 znakov. V delovnem pregledu bo ostal celoten naziv.',
  invalid:'Za vsak vnos navedi naziv, osemmestno davčno številko, vrsto povezanosti, pozitiven znesek in vir. Ista davčna številka naj bo navedena samo enkrat.',
  A:'A · Povezana oseba, ki opravlja dejavnost',B:'B · Povezana oseba, ki ne opravlja dejavnosti',C:'C · Delodajalec po pogodbi o zaposlitvi'},
 en:{title:'Revenue from related parties or employers',annex:'Annex 16 · working review',
  hint:'Use reviewed accounting revenue. These amounts are a subset, not an addition. MyBiz does not determine relationships.',
  choice:'Did your business earn revenue from your employer or a related party?',unknown:'Not reviewed yet',none:'No',declared:'Yes',
  noFields:'No additional details are needed. Check your answer before saving as reviewed.',optionalNote:'Add a note (optional)',
  add:'Add a party or employer',remove:'Remove',entry:'Entry',name:'Name of party or employer',id:'Slovenian tax number',
  kind:'Relationship type',pick:'Select a type',amount:'Revenue (EUR)',source:'Source and short note',noneSource:'What supports this finding?',
  total:'Annex 16 total',limit:'Remove the entries first if you need to change the finding.',
  nameLimit:'XML schema v11 allows up to 93 characters. The working review keeps the full name.',
  invalid:'Each entry needs a name, an eight-digit tax number, a relationship type, positive amount and source. Use each tax number only once.',
  A:'A · Related party carrying on a business',B:'B · Related party not carrying on a business',C:'C · Employer under an employment contract'}
};
function cents(value:string){
 const normalized=value.trim().replace(',','.');
 if(!/^\d{1,18}(\.\d{1,2})?$/.test(normalized))return null;
 const [whole,fraction='']=normalized.split('.');
 return BigInt(whole)*100n+BigInt(fraction.padEnd(2,'0'));
}
const wire=(value:bigint)=>String(value/100n)+'.'+String(value%100n).padStart(2,'0');
export function disclosureReady(input:Disclosure|null|undefined){
 if(!input)return false;
 if(input.choice==='NONE')return !!input.source.trim()&&!input.entries.length;
 const ids=new Set<string>();
 return input.entries.length>0&&input.entries.every(row=>{
  const id=row.taxId.trim(),amount=cents(row.amount);
  if(!row.kind||!row.name.trim()||!/^[1-9]\d{7}$/.test(id)||ids.has(id)||!row.source.trim()||amount===null||amount<=0n)return false;
  ids.add(id);return true;
 });
}
export function normalizeDisclosure(input:Disclosure|null|undefined):Disclosure|null{
 if(!input)return null;
 return {...input,entries:input.entries.map(row=>{
  const value=cents(row.amount);
  if(value===null||!row.kind||!row.name.trim()||!row.source.trim()||!/^[1-9]\d{7}$/.test(row.taxId.trim())||value<=0n)
   throw Error('disclosure');
  return {...row,taxId:row.taxId.trim(),amount:wire(value)};
 })};
}

export function AnnualDisclosure({year,locale,value,onChange}:{year:number;locale:Locale;value:Disclosure|null|undefined;onChange:(value:Disclosure|null)=>void}){
 const t=copies[locale],entries=value?.entries??[],ready=disclosureReady(value);
 const change=(i:number,patch:Partial<Entry>)=>{if(value)onChange({...value,entries:entries.map((row,index)=>index===i?{...row,...patch}:row)});};
 const totals={A:0n,B:0n,C:0n};
 if(ready)for(const row of entries)if(row.kind)totals[row.kind]+=cents(row.amount)!;
 const format=(n:bigint)=>(locale==='sl'?wire(n).replace('.',','):wire(n))+' EUR';
 return <section className="tax-cluster" aria-labelledby="annual-disclosure-title">
   <span className="eyebrow">{t.annex}</span><h3 id="annual-disclosure-title" tabIndex={-1}>{t.title}</h3>
   <div className="finance-fields"><label className="expense-wide">{t.choice}<select id="tax-disclosure-choice"
    disabled={entries.length>0} value={value?.choice??''} onChange={e=>{
     const choice=e.target.value;if(!choice)onChange(null);
     else onChange({choice:choice==='NONE'?'NONE':'DECLARED',source:'',entries:[]});
    }}><option value="">{t.unknown}</option><option value="NONE">{t.none}</option>
    <option value="DECLARED">{t.declared}</option></select></label>
    {value?.choice==='NONE'&&<>
     <p className="expense-wide" id="tax-disclosure-no-fields">{t.noFields}</p>
     <details id="tax-disclosure-optional-note" className="expense-wide catalog-option-panel">
      <summary>{t.optionalNote}</summary>
      <label>{t.noneSource}<input id="tax-disclosure-none-source" maxLength={400}
       value={value.source} onChange={e=>onChange({...value,source:e.target.value})}/></label>
     </details>
    </>}</div>
   {value?.choice==='DECLARED'&&<><p>{t.hint}</p>
    {entries.map((row,i)=>{
     // This is a structural warning for the verified v11 period only.
     // Do not truncate or apply a schema limit to the saved working name.
     const overV11NameLimit=year===2026&&Array.from(row.name.trim().normalize('NFC')).length>93;
     const noteId='tax-disclosure-name-limit-'+i;
     return <div className="tax-cluster" key={i} data-disclosure-row>
     <header className="paper-heading"><h4>{t.entry} {i+1}</h4>
      <button className="secondary-button" type="button" aria-label={t.remove+' '+t.entry.toLowerCase()+' '+(i+1)}
       onClick={()=>onChange({...value,entries:entries.filter((_,index)=>index!==i)})}>{t.remove}</button></header>
     <div className="finance-fields">
      <label className="expense-wide">{t.name}<input data-disclosure="name" maxLength={160} value={row.name}
       aria-describedby={overV11NameLimit?noteId:undefined} onChange={e=>change(i,{name:e.target.value})}/></label>
      {overV11NameLimit&&<small id={noteId} className="expense-wide disclosure-name-limit" data-disclosure-name-limit>{t.nameLimit}</small>}
      <label>{t.id}<input data-disclosure="id" inputMode="numeric" maxLength={8} value={row.taxId} onChange={e=>change(i,{taxId:e.target.value})}/></label>
      <label>{t.amount}<input data-disclosure="amount" inputMode="decimal" maxLength={21} value={row.amount} onChange={e=>change(i,{amount:e.target.value})}/></label>
      <label className="expense-wide">{t.kind}<select data-disclosure="kind" value={row.kind} onChange={e=>change(i,{kind:e.target.value as Entry['kind']})}>
       <option value="">{t.pick}</option>
       {kinds.map(k=><option key={k} value={k}>{t[k]}</option>)}</select></label>
      <label className="expense-wide">{t.source}<input data-disclosure="source" maxLength={400} value={row.source} onChange={e=>change(i,{source:e.target.value})}/></label>
     </div></div>})}
    {entries.length>0&&<p>{t.limit}</p>}
    {!ready&&entries.length>0&&<p>{t.invalid}</p>}
    {entries.length<120&&<button id="tax-disclosure-add" type="button" className="secondary-button"
     onClick={()=>onChange({...value,entries:[...entries,{name:'',taxId:'',kind:'',amount:'',source:''}]})}>{t.add}</button>}
   </>}
   {ready&&value?.choice==='DECLARED'&&<div className="finance-fields" aria-live="polite">
    {kinds.map(kind=><div key={kind}>{t[kind]}: <strong data-disclosure-total={kind}>{format(totals[kind])}</strong></div>)}
    <div>{t.total}: <strong id="tax-disclosure-total">{format(totals.A+totals.B+totals.C)}</strong></div>
   </div>}
  </section>;
}
