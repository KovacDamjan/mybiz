import {createContext,useCallback,useContext,useLayoutEffect,useRef,useState,type ReactNode} from 'react';
import {Icon} from './icons';
import type {Locale} from './i18n';
import './confirmation-dialog.css';

type Kind='discard'|'delete'|'archive'|'clear'|'replace'|'convert'|'disable'|'void';
type Confirm=(message:string,kind:Kind)=>Promise<boolean>;
type Request={message:string;kind:Kind;resolve:(answer:boolean)=>void;trigger:HTMLElement|null;href:string};
const Confirmation=createContext<Confirm|null>(null);
const copy={
 sl:{cancel:'Prekliči',discard:['Zavrzi spremembe','Zavrzi spremembe'],delete:['Trajno brisanje','Izbriši'],
  archive:['Arhiviraj strošek','Arhiviraj'],void:['Razveljavi vnos','Razveljavi'],clear:['Počisti cilj','Počisti cilj'],replace:['Zamenjaj znesek','Uporabi izračunani znesek'],
  convert:['Pretvorba cen','Nadaljuj s pretvorbo'],disable:['Izklop dvostopenjske prijave','Izklopi dvostopenjsko prijavo']},
 en:{cancel:'Cancel',discard:['Discard changes','Discard changes'],delete:['Permanent deletion','Delete'],
  archive:['Archive expense','Archive'],void:['Void entry','Void entry'],clear:['Clear target','Clear target'],replace:['Replace amount','Use calculated amount'],
  convert:['Convert prices','Continue with conversion'],disable:['Disable two-step sign-in','Disable two-step sign-in']}
};

export function ConfirmationProvider({locale,children}:{locale:Locale;children:ReactNode}){
 const [request,setRequest]=useState<Request|null>(null);
 const pending=useRef<Request|null>(null),dialog=useRef<HTMLDialogElement>(null),cancel=useRef<HTMLButtonElement>(null);
 const ask=useCallback<Confirm>((message,kind)=>{
  if(pending.current)return Promise.resolve(false);
  return new Promise(resolve=>{
   const trigger=document.activeElement instanceof HTMLElement?document.activeElement:null;
   const next={message,kind,resolve,trigger,href:location.href};
   pending.current=next;
   setRequest(next);
  });
 },[]);
 const finish=useCallback((answer:boolean)=>{
  const prior=pending.current;if(!prior)return;
  pending.current=null;
  dialog.current?.close();setRequest(null);
  const unchanged=prior.href===location.href;
  if(unchanged&&prior.trigger?.isConnected)prior.trigger.focus({preventScroll:true});
  prior.resolve(answer&&unchanged);
 },[]);
 useLayoutEffect(()=>{
  if(!request||!dialog.current)return;
  if(request.href!==location.href){finish(false);return}
  dialog.current.showModal();
  cancel.current?.focus({preventScroll:true});
  function routeChanged(){if(request!.href!==location.href)finish(false)}
  window.addEventListener('hashchange',routeChanged);
  window.addEventListener('popstate',routeChanged);
  return()=>{window.removeEventListener('hashchange',routeChanged);window.removeEventListener('popstate',routeChanged)};
 },[request,finish]);
 useLayoutEffect(()=>()=>{pending.current?.resolve(false);pending.current=null},[]);
 const t=copy[locale];
 return <Confirmation.Provider value={ask}>{children}
  {request&&<dialog id="mybiz-confirmation" ref={dialog} className="mybiz-confirmation"
    aria-labelledby="mybiz-confirmation-title" aria-describedby="mybiz-confirmation-message"
    onCancel={e=>{e.preventDefault();finish(false)}}>
    <div className="confirmation-heading"><span className="confirmation-mark" aria-hidden="true"><Icon name={request.kind==='disable'?'security':request.kind==='delete'?'remove':'brief'} size={18}/></span>
     <h2 id="mybiz-confirmation-title">{t[request.kind][0]}</h2></div>
    <p id="mybiz-confirmation-message">{request.message}</p>
    <div className="confirmation-actions">
     <button ref={cancel} data-confirm-cancel type="button" className="secondary-button" onClick={()=>finish(false)}>{t.cancel}</button>
     <button data-confirm-accept type="button" className={request.kind==='delete'||request.kind==='disable'?'confirmation-danger':'primary-button'}
      onClick={()=>finish(true)}>{t[request.kind][1]}</button>
    </div>
   </dialog>}
 </Confirmation.Provider>;
}

export function useConfirm(){
 const ask=useContext(Confirmation);
 if(!ask)throw new Error('Missing MyBiz confirmation provider');
 return ask;
}
