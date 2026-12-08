import {type VatRateCode,vatLabel,vatUi} from './vat-rates';
import {useRef,useState} from 'react';
import {csrf} from './auth';
import type {Locale} from './i18n';

type Row={row:number;code:string;name:string;description:string;unit:string;category:string;price:string;discount:string;active:boolean;vatRateCode?:VatRateCode|null};
type Issue={row:number;code:string};
type Preview={rows:Row[];issues:Issue[];token:string|null};
const labels={
 sl:{toggle:'Uvoz in izvoz CSV',title:'Prenos šifranta storitev',close:'Zapri',export:'Izvozi šifrant',template:'Prenesi predlogo',
  guidance:'CSV naj bo v UTF-8, z vejico med stolpci in piko pri zneskih. Uporabi obstoječe oznake enot in nazive kategorij.',
  file:'Datoteka CSV',preview:'Preveri datoteko',commit:'Uvozi nove storitve',empty:'Ni izbrane datoteke.',
  total:'Veljavni zapisi',problems:'Napake',row:'Zapis',currency:'EUR',unit:'Enota',category:'Kategorija',discount:'Popust',description:'Opis',
  active:'Aktivna',archived:'Arhivirana',previous:'Prejšnja stran',next:'Naslednja stran',created:'Dodanih storitev',
  rule:'Uvoz doda samo nove šifre. Če je v datoteki napaka ali podvojena šifra, se ne uvozi nič.',
  conflict:'Šifrant ali predogled se je spremenil. Znova preveri datoteko.',
  bad:'Zahteva ni uspela. Poskusi znova.',large:'Omejitev je 500 storitev in 512 KiB.',
  issues:{UTF8:'Datoteka ni v UTF-8.',LIMIT:'Preveč zapisov.',COLUMNS:'Napačno število stolpcev.',QUOTING:'Napačni narekovaji ali prelom vrstice.',
    HEADER:'Glava ne ustreza predlogi.',EMPTY:'Datoteka ne vsebuje storitev.',DUPLICATE:'Ponovljena šifra v datoteki.',
    EXISTS:'Šifra že obstaja v šifrantu.',UNIT:'Oznaka enote ne obstaja.',CATEGORY:'Kategorija ne obstaja.',
    DATA:'Preveri obvezna polja, zneske in vrednost true/false.'}},
 en:{toggle:'CSV import and export',title:'Transfer service catalog',close:'Close',export:'Export catalog',template:'Download template',
  guidance:'Use UTF-8 and comma-separated columns, with a decimal point in amounts. Use existing unit symbols and category names.',
  file:'CSV file',preview:'Check file',commit:'Import new services',empty:'No file selected.',
  total:'Valid records',problems:'Issues',row:'Record',currency:'EUR',unit:'Unit',category:'Category',discount:'Discount',description:'Description',
  active:'Active',archived:'Archived',previous:'Previous page',next:'Next page',created:'Services added',
  rule:'Import adds new codes only. If the file contains any error or duplicate code, nothing is imported.',
  conflict:'The catalog or preview changed. Check the file again.',
  bad:'The request failed. Try again.',large:'The limit is 500 services and 512 KiB.',
  issues:{UTF8:'The file is not UTF-8.',LIMIT:'Too many records.',COLUMNS:'Wrong number of columns.',QUOTING:'Invalid quoting or line break.',
    HEADER:'The header does not match the template.',EMPTY:'The file contains no services.',DUPLICATE:'Duplicate code in this file.',
    EXISTS:'This code already exists in the catalog.',UNIT:'Unit symbol does not exist.',CATEGORY:'Category does not exist.',
    DATA:'Check required fields, amounts and true/false values.'}}
};
const size=10;
export function CatalogCsv({base,locale,canWrite,onImported}:{base:string;locale:Locale;canWrite:boolean;onImported:()=>Promise<void>}){
 const t=labels[locale],url=base+'/catalog-csv';
 const [shown,show]=useState(false),[busy,setBusy]=useState(false),[file,setFile]=useState<File|null>(null);
 const [preview,setPreview]=useState<Preview|null>(null),[error,setError]=useState<'large'|'bad'|'conflict'|null>(null);
 const [created,setCreated]=useState<number|null>(null),[page,setPage]=useState(0);
 const input=useRef<HTMLInputElement>(null);
 const format=(amount:string)=>locale==='sl'?amount.replace('.',','):amount;
 async function download(template:boolean){
  if(busy)return;
  setBusy(true);setError(null);
  try{
   const r=await fetch(url+(template?'/template':''),{cache:'no-store'});
   if(!r.ok)throw Error(String(r.status));
   const link=document.createElement('a'),object=URL.createObjectURL(await r.blob());
   link.href=object;link.download=template?'mybiz-catalog-template.csv':'mybiz-catalog.csv';
   document.body.append(link);link.click();link.remove();window.setTimeout(()=>URL.revokeObjectURL(object),30000);
  }catch(e){setError((e as Error).message==='413'?'large':'bad')}finally{setBusy(false)}
 }
 async function upload(commit:boolean){
  if(!file||busy||commit&&!preview?.token)return;
  setBusy(true);setError(null);setCreated(null);
  try{
   const token=await csrf(),headers:Record<string,string>={[token.headerName]:token.token,'Content-Type':'text/csv'};
   if(commit&&preview?.token)headers['X-MyBiz-Catalog-Preview']=preview.token;
   const r=await fetch(url+(commit?'/import':'/preview'),{method:'POST',headers,body:file,cache:'no-store'});
   if(!r.ok)throw Error(String(r.status));
   if(commit){
    const value=await r.json();setCreated(value.created);setFile(null);setPreview(null);
    if(input.current)input.current.value='';
    await onImported();
   }else{setPreview(await r.json());setPage(0)}
  }catch(e){
   const code=(e as Error).message;setError(code==='413'?'large':code==='409'?'conflict':'bad');setPreview(null);
  }finally{setBusy(false)}
 }
 if(!shown)return <button type="button" className="secondary-button" id="catalog-csv-open" onClick={()=>show(true)}>{t.toggle}</button>;
 const count=Math.max(preview?.rows.length??0,preview?.issues.length??0);
 return <section className="paper-card" aria-labelledby="catalog-csv-heading">
  <header className="paper-heading"><h3 id="catalog-csv-heading">{t.title}</h3>
   <button type="button" className="secondary-button" disabled={busy} onClick={()=>{show(false);setFile(null);setPreview(null);setError(null);setCreated(null)}}>{t.close}</button></header>
  <div className="catalog-tabs">
   <button type="button" className="secondary-button" id="catalog-csv-export" disabled={busy} onClick={()=>void download(false)}>{t.export}</button>
   {canWrite&&<button type="button" className="secondary-button" disabled={busy} onClick={()=>void download(true)}>{t.template}</button>}
  </div>
  {canWrite&&<><p>{t.guidance}</p><p>{t.rule}</p>
   <label>{t.file}<input ref={input} id="catalog-csv-file" type="file" accept=".csv,text/csv" disabled={busy} onChange={e=>{
    const f=e.target.files?.[0]??null;
    setPreview(null);setCreated(null);setError(f&&f.size>512*1024?'large':null);setFile(f&&f.size<=512*1024?f:null);
   }}/></label>
   <p style={{overflowWrap:'anywhere'}}>{file?.name??t.empty}</p>
   <div className="catalog-tabs"><button type="button" className="secondary-button" id="catalog-csv-preview" disabled={busy||!file} onClick={()=>void upload(false)}>{t.preview}</button>
    {preview?.token&&<button type="button" className="primary-button" id="catalog-csv-import" disabled={busy} onClick={()=>void upload(true)}>{t.commit} ({preview.rows.length})</button>}</div>
  </>}
  {error&&<p role="alert" className="feedback error">{t[error]}</p>}
  {created!==null&&<p role="status" id="catalog-csv-imported" className="feedback success">{t.created}: {created}</p>}
  {preview&&<div id="catalog-csv-result" aria-live="polite">
   <p>{t.total}: <strong>{preview.rows.length}</strong> · {t.problems}: <strong>{preview.issues.length}</strong></p>
   {preview.issues.length>0&&<ul className="catalog-list">{preview.issues.slice(page*size,(page+1)*size).map(issue=>
     <li key={issue.row}>{t.row} {issue.row}: {t.issues[issue.code as keyof typeof t.issues]??t.bad}</li>)}</ul>}
   {preview.rows.length>0&&<ul className="catalog-list">{preview.rows.slice(page*size,(page+1)*size).map(row=>
    <li key={row.row} style={{overflowWrap:'anywhere'}}><span><strong>{row.code} · {row.name}</strong><br/>
     {format(row.price)} {t.currency}{row.vatRateCode&&<> · {vatUi[locale].rate}: {vatLabel(row.vatRateCode,locale)}</>} · {t.unit}: {row.unit} · {t.discount}: {format(row.discount)}% · {row.active?t.active:t.archived}
     {row.category&&<><br/>{t.category}: {row.category}</>}
     {row.description&&<details><summary>{t.description}</summary><p style={{whiteSpace:'pre-wrap'}}>{row.description}</p></details>}</span></li>)}</ul>}
   {count>size&&<div className="catalog-tabs">
    <button type="button" disabled={busy||page===0} onClick={()=>setPage(page-1)}>{t.previous}</button>
    <button type="button" disabled={busy||(page+1)*size>=count} onClick={()=>setPage(page+1)}>{t.next}</button>
   </div>}
  </div>}
 </section>;
}
