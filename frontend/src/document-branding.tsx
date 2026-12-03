import {useEffect, useRef, useState, type FormEvent} from 'react';
import {csrf} from './auth';
import type {Locale} from './i18n';
import './document-branding.css';

const copy={
 sl:{title:'Videz dokumentov',intro:'Dodaj logotip podjetja na ponudbe in račune.',logo:'Logotip podjetja',
  hint:'PNG ali JPEG, do 1 MB in največ 1024 × 1024 px. PNG lahko ima prosojno ozadje.',
  preserved:'Sprememba velja za na novo shranjene različice ponudb in nove izdaje računov. Že shranjeni dokumenti ohranijo svoj videz.',
  empty:'Trenutno ni logotipa.',file:'Izberi sliko',save:'Shrani logotip',remove:'Odstrani logotip',loading:'Nalagam …',
  error:'Logotipa ni bilo mogoče naložiti ali shraniti. Poskusi znova.',invalid:'Izberi veljavno sliko PNG ali JPEG v dovoljenih merah.',
  saved:'Logotip je shranjen.',removed:'Logotip je odstranjen.',retry:'Poskusi znova'},
 en:{title:'Document appearance',intro:'Add your company logo to quotes and invoices.',logo:'Company logo',
  hint:'PNG or JPEG, up to 1 MB and at most 1024 × 1024 px. PNG can have a transparent background.',
  preserved:'Changes apply to newly saved quote versions and newly issued invoices. Previously saved documents keep their appearance.',
  empty:'No logo is set.',file:'Choose an image',save:'Save logo',remove:'Remove logo',loading:'Loading …',
  error:'Could not load or save the logo. Try again.',invalid:'Choose a valid PNG or JPEG within the size limits.',
  saved:'Logo saved.',removed:'Logo removed.',retry:'Try again'}
};
const limit=1024*1024;
function media(file:File){
 return file.type || (/\.png$/i.test(file.name)?'image/png':/\.jpe?g$/i.test(file.name)?'image/jpeg':'');
}

export function DocumentBranding({org,locale,canWrite}:{org:string;locale:Locale;canWrite:boolean}){
 const t=copy[locale], input=useRef<HTMLInputElement>(null);
 const [logo,setLogo]=useState<string|null>(null),[file,setFile]=useState<File|null>(null);
 const [busy,setBusy]=useState(false),[loading,setLoading]=useState(true),[revision,setRevision]=useState(0);
 const [error,setError]=useState<'invalid'|'error'|null>(null),[result,setResult]=useState<'saved'|'removed'|null>(null);
 const endpoint='/api/v1/organizations/'+org+'/document-logo';

 useEffect(()=>{
  let objectUrl:string|undefined;
  const abort=new AbortController();
  setLoading(true);
  async function load(){
   try{
    const response=await fetch(endpoint,{cache:'no-store',signal:abort.signal});
    if(response.status===404){if(!abort.signal.aborted)setLogo(null);return}
    if(!response.ok)throw Error('logo');
    const blob=await response.blob();
    if(!abort.signal.aborted){objectUrl=URL.createObjectURL(blob);setLogo(objectUrl)}
   }catch{if(!abort.signal.aborted){setLogo(null);setError('error')}}
   finally{if(!abort.signal.aborted)setLoading(false)}
  }
  void load();
  return ()=>{abort.abort();if(objectUrl)URL.revokeObjectURL(objectUrl)};
 },[endpoint,revision]);

 async function change(method:'PUT'|'DELETE',image?:File){
  if(busy||loading||!canWrite)return;
  setError(null);setResult(null);
  if(image&&(image.size>limit||!['image/png','image/jpeg'].includes(media(image)))){setError('invalid');return}
  setBusy(true);
  try{
   const token=await csrf(), headers:Record<string,string>={[token.headerName]:token.token};
   if(image)headers['Content-Type']=media(image);
   const response=await fetch(endpoint,{method,headers,body:image});
   if([400,413,415].includes(response.status)){setError('invalid');return}
   if(!response.ok)throw Error('logo');
   if(input.current)input.current.value='';
   setFile(null);setResult(method==='PUT'?'saved':'removed');setRevision(n=>n+1);
  }catch{setError('error')}finally{setBusy(false)}
 }
 function submit(e:FormEvent){e.preventDefault();if(file)void change('PUT',file)}

 return <section id="document-branding" className="sales-workspace" aria-labelledby="document-branding-title">
  <header className="sales-hero"><div><h1 id="document-branding-title">{t.title}</h1><p>{t.intro}</p></div></header>
  <div className="paper-card document-branding-card">
   <header className="paper-heading"><h2>{t.logo}</h2></header>
   <div className="document-branding-preview" aria-busy={loading}>
    {loading?<span>{t.loading}</span>:logo?<img alt={t.logo} src={logo}/>:<span>{t.empty}</span>}
   </div>
   <p>{t.preserved}</p>
   {canWrite&&<form className="document-fields" onSubmit={submit}>
    <label htmlFor="document-logo-file">{t.file}
     <input id="document-logo-file" type="file" ref={input} accept=".png,.jpg,.jpeg,image/png,image/jpeg"
      aria-describedby="document-logo-hint" disabled={busy||loading} onChange={e=>{
       setFile(e.target.files?.[0]??null);setError(null);setResult(null);
      }}/>
    </label>
    <p id="document-logo-hint">{t.hint}</p>
    <div className="asset-actions">
     <button type="submit" className="primary-button" disabled={!file||busy||loading}>{t.save}</button>
     {logo&&!loading&&<button type="button" className="secondary-button" disabled={busy} onClick={()=>void change('DELETE')}>{t.remove}</button>}
    </div>
   </form>}
   {error&&<div className="feedback error" role="alert">{t[error]}
    {error==='error'&&!logo&&<button type="button" className="secondary-button" onClick={()=>{setError(null);setRevision(n=>n+1)}}>{t.retry}</button>}
   </div>}
   {result&&<p className="feedback" role="status">{t[result]}</p>}
  </div>
 </section>;
}
