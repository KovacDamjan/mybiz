import React, {useEffect,useState} from 'react';
import {createRoot} from 'react-dom/client';
import './style.css';
const sl={title:'Nadzorna plošča',intro:'Razvojna različica – poslovni moduli še niso na voljo.',checking:'Preverjanje povezave',ready:'Strežnik je dosegljiv',error:'Strežnik ni dosegljiv',nav:['Nadzorna plošča','Prodaja','Poslovni partnerji','Storitve in izdelki','Finance','FURS in eDavki','Nastavitve']};
function App(){
 const [status,setStatus]=useState(sl.checking);
 useEffect(()=>{const c=new AbortController(); fetch('/api/v1/status',{signal:c.signal}).then(r=>{if(!r.ok)throw Error();return r.json()}).then(v=>setStatus(v.application==='MyBiz'?sl.ready:sl.error)).catch(()=>{if(!c.signal.aborted)setStatus(sl.error)});return()=>c.abort()},[]);
 return <div className="layout"><aside><strong>MyBiz</strong><nav>{sl.nav.map((n,i)=><div key={n} aria-current={i===0?'page':undefined}>{n}{i!==0?' · v pripravi':''}</div>)}</nav></aside><main><h1>{sl.title}</h1><section><p>{sl.intro}</p><p role="status">{status}</p></section></main></div>;
}
createRoot(document.getElementById('root')!).render(<App/>);
