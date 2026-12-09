import {useConfirm} from './confirmation-dialog';
import {useEffect,useRef,useState,type FormEvent} from 'react';
import {csrf} from './auth';
import {Icon} from './icons';
import {type Locale} from './i18n';

type Status={configured:boolean;enabled:boolean;recoveryRemaining:number;canManage:boolean};
type Enrollment={id:string;secret:string;qrPngBase64?:string};
const copies={
 sl:{heading:'Varnost računa',title:'Dvostopenjska prijava',intro:'Poleg gesla uporabi še kodo iz aplikacije za preverjanje pristnosti.',
 enabled:'Vklopljena',disabled:'Izklopljena',password:'Trenutno geslo',prepare:'Pripravi nastavitev',enroll:'Dodaj račun v aplikacijo',
 scan:'Skeniraj QR kodo v aplikaciji za preverjanje pristnosti.',qrAlt:'QR koda za nastavitev dvostopenjske prijave MyBiz',
 manual:'Vnesi ključ ročno',stepHelp:'V aplikaciji izberi časovno kodo (TOTP) in dodaj ključ. Ime računa naj bo MyBiz.',secret:'Ključ za aplikacijo',
 code:'Šestmestna koda iz aplikacije',enable:'Potrdi in vklopi',cancel:'Prekliči',disable:'Izklopi dvostopenjsko prijavo',
 disableCode:'Koda iz aplikacije ali obnovitvena koda',disableHint:'Po izklopu se za prijavo uporablja samo geslo. Obstoječe obnovitvene kode bodo neveljavne.',
 loading:'Nalagam …',retry:'Poskusi znova',error:'Nastavitve ni bilo mogoče dokončati. Preveri geslo ali uporabi novo kodo.',
 expired:'Nastavitev je potekla ali je bila zamenjana. Začni znova.',unavailable:'Ključ za šifriranje ni nastavljen na strežniku. Nastavitev ni na voljo.',
 codesTitle:'Shrani obnovitvene kode',codesHelp:'Kode se prikažejo samo zdaj. Shrani jih na varno mesto, ločeno od gesla. Vsako lahko uporabiš samo enkrat.',
 revisit:'Po spremembi se moraš znova prijaviti. Prejšnje seje so končane.',continue:'Shranjeno. Na prijavo',remaining:'Neuporabljene obnovitvene kode'},
 en:{heading:'Account security',title:'Two-step sign-in',intro:'Use a code from an authenticator app as well as your password.',
 enabled:'On',disabled:'Off',password:'Current password',prepare:'Start setup',enroll:'Add the account to your app',
 scan:'Scan the QR code in your authenticator app.',qrAlt:'MyBiz two-step sign-in setup QR code',
 manual:'Enter the key manually',stepHelp:'Choose a time-based code (TOTP) in your app and add the key. Name the account MyBiz.',secret:'Authenticator setup key',
 code:'Six-digit authenticator code',enable:'Verify and turn on',cancel:'Cancel',disable:'Turn off two-step sign-in',
 disableCode:'Authenticator code or recovery code',disableHint:'Turning this off leaves password-only sign-in. Existing recovery codes will no longer work.',
 loading:'Loading…',retry:'Retry',error:'Could not finish the change. Check your password or use a fresh code.',
 expired:'The setup expired or was replaced. Start again.',unavailable:'The server encryption key is not configured. Setup is unavailable.',
 codesTitle:'Save your recovery codes',codesHelp:'These codes are shown only now. Keep them somewhere safe, separate from your password. Each code works once.',
 revisit:'After this change you must sign in again. Previous sessions have ended.',continue:'Saved. Go to sign-in',remaining:'Unused recovery codes'}
};
export function AccountSecurity({locale,active,onReauthenticate}:{locale:Locale;active:boolean;onReauthenticate:()=>void}){
 const ask=useConfirm();
 const t=copies[locale];
 const [status,setStatus]=useState<Status|null>(null),[pending,setPending]=useState<Enrollment|null>(null);
 const [codes,setCodes]=useState<string[]>([]),[disabled,setDisabled]=useState(false),[loading,setLoading]=useState(false);
 const [error,setError]=useState<'error'|'expired'|null>(null),[refresh,reload]=useState(0),[busy,setBusy]=useState(false);
 const [password,setPassword]=useState(''),[code,setCode]=useState('');
 const enrollHeading=useRef<HTMLHeadingElement>(null),enrollRequest=useRef<AbortController|null>(null);
 useEffect(()=>{
  if(active)return ()=>{
   enrollRequest.current?.abort();enrollRequest.current=null;
  };
  setPending(null);setPassword('');setCode('');setError(null);
 },[active]);
 useEffect(()=>{
  if(!active||!pending)return;
  enrollHeading.current?.focus();
  const timer=window.setTimeout(()=>{setPending(null);setCode('');setError('expired')},10*60*1000);
  return()=>window.clearTimeout(timer);
 },[active,pending]);
 useEffect(()=>{
  if(!active)return;
  if(codes.length||disabled)return;
  const abort=new AbortController();setLoading(true);
  fetch('/api/v1/auth/mfa',{cache:'no-store',signal:abort.signal})
   .then(r=>{if(!r.ok)throw Error(String(r.status));return r.json() as Promise<Status>})
   .then(x=>{if(!abort.signal.aborted)setStatus(x)})
   .catch(()=>{if(!abort.signal.aborted)setError('error')})
   .finally(()=>{if(!abort.signal.aborted)setLoading(false)});
  return()=>abort.abort();
 },[active,refresh]);
 async function post<T>(endpoint:string,data:unknown,signal?:AbortSignal):Promise<T>{
  const token=await csrf();
  const r=await fetch('/api/v1/auth/mfa/'+endpoint,{method:'POST',cache:'no-store',signal,
   headers:{[token.headerName]:token.token,'Content-Type':'application/json'},body:JSON.stringify(data)});
  if(!r.ok)throw Error(String(r.status));return r.status===204?undefined as T:r.json();
 }
 async function start(e:FormEvent){
  e.preventDefault();if(busy)return;
  const request=new AbortController();enrollRequest.current=request;
  setBusy(true);setError(null);
  try{
   const next=await post<Enrollment>('enroll',{password},request.signal);
   if(!request.signal.aborted){setPending(next);setCode('')}
  }catch{if(!request.signal.aborted)setError('error')}
  finally{if(enrollRequest.current===request)enrollRequest.current=null;setPassword('');setBusy(false)}
 }
 async function enable(e:FormEvent){
  e.preventDefault();if(!pending||busy)return;
  setBusy(true);setError(null);
  try{setCodes((await post<{codes:string[]}>('enable',{id:pending.id,code})).codes);setPending(null)}
  catch(e){const expired=(e as Error).message==='409';if(expired)setPending(null);setError(expired?'expired':'error')}finally{setCode('');setBusy(false)}
 }
 async function disable(e:FormEvent){
  e.preventDefault();if(busy||!await ask(t.disableHint,'disable'))return;
  setBusy(true);setError(null);
  try{await post<void>('disable',{password,code});setDisabled(true)}
  catch{setError('error')}finally{setPassword('');setCode('');setBusy(false)}
 }

 return <section id="account-security" className="sales-workspace" aria-labelledby="account-security-heading">
  <header className="sales-hero"><div><h1 id="account-security-heading">{t.heading}</h1><p>{t.intro}</p></div></header>
  {error&&<div className="feedback error" role="alert">{t[error]}
   {!status&&!pending&&<button type="button" className="secondary-button" onClick={()=>{setError(null);reload(x=>x+1)}}>{t.retry}</button>}
  </div>}
  {codes.length||disabled?<div className="paper-card mfa-card">
   {codes.length>0&&<><h2>{t.codesTitle}</h2><p>{t.codesHelp}</p><ul className="mfa-codes" aria-label={t.codesTitle}>{codes.map(x=><li key={x}><code>{x}</code></li>)}</ul></>}
   <p>{t.revisit}</p><button className="primary-button" type="button" onClick={()=>{setCodes([]);onReauthenticate()}}>{t.continue}</button>
  </div>:loading?<p className="loading" role="status">{t.loading}</p>:status&&<div className="paper-card mfa-card">
   <header className="paper-heading"><h2>{t.title}</h2><span className="pill">{status.enabled?t.enabled:t.disabled}</span></header>
   {status.enabled&&<p>{t.remaining}: <strong>{status.recoveryRemaining}</strong></p>}
   {!status.configured?<p className="credit-test-note">{t.unavailable}</p>:status.canManage&&(
    status.enabled?<form className="document-fields" id="mfa-disable" onSubmit={disable}>
     <label>{t.password}<input type="password" autoComplete="current-password" required value={password} onChange={e=>setPassword(e.target.value)}/></label>
     <label>{t.disableCode}<input autoComplete="one-time-code" spellCheck={false} required value={code} maxLength={24} onChange={e=>setCode(e.target.value)}/></label>
     <button className="secondary-button" type="submit" disabled={busy}>{t.disable}</button>
    </form>:pending?<form className="document-fields" id="mfa-enable" onSubmit={enable}>
     <h3 ref={enrollHeading} tabIndex={-1}>{t.enroll}</h3>
     {pending.qrPngBase64&&<><p>{t.scan}</p><img id="mfa-setup-qr" width={240} height={240}
      src={'data:image/png;base64,'+pending.qrPngBase64} alt={t.qrAlt}/></>}
     <details key={pending.id} open={pending.qrPngBase64?undefined:true}><summary>{t.manual}</summary>
      <p>{t.stepHelp}</p><label>{t.secret}<input id="mfa-secret" value={pending.secret} readOnly onFocus={e=>e.target.select()}/></label>
     </details>
     <label>{t.code}<input id="mfa-confirm-code" inputMode="numeric" autoComplete="one-time-code" pattern="[0-9]{6}" maxLength={6} required value={code}
      onChange={e=>setCode(e.target.value)}/></label>
     <div className="asset-actions"><button className="secondary-button" type="button" disabled={busy} onClick={()=>{setPending(null);setCode('');setError(null)}}>{t.cancel}</button>
      <button className="primary-button" type="submit" disabled={busy}><Icon name="check"/>{t.enable}</button></div>
    </form>:<form className="document-fields" id="mfa-start" onSubmit={start}>
     <label>{t.password}<input id="mfa-enroll-password" type="password" autoComplete="current-password" required value={password} onChange={e=>setPassword(e.target.value)}/></label>
     <button className="primary-button" type="submit" disabled={busy}>{t.prepare}</button>
    </form>)}
  </div>}
 </section>;
}
