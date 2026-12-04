import type {Locale} from './i18n';

type Row=[string,string];
export type TaxPrintSection={title:string;rows:Row[]};

// Use the browser's own print dialog, with no server rendering or external
// resources. Never interpolate reviewed text into HTML, CSS or a URL.
export function openTaxPrint(locale:Locale,title:string,subtitle:string,warning:string,
 sections:TaxPrintSection[],printLabel:string){
 const page=window.open('','_blank');
 if(!page)return false;
 try{
  page.opener=null;
  const d=page.document;
  d.documentElement.lang=locale;d.title=title;
  const viewport=d.createElement('meta');
  viewport.name='viewport';viewport.content='width=device-width, initial-scale=1';
  const css=d.createElement('style');
  css.textContent=`
   :root{font:16px/1.45 system-ui,sans-serif;color:#14243b;background:#fff}
   body{margin:0 auto;padding:24px;max-width:760px}
   h1{font-size:1.55rem;margin:0} h2{font-size:1.12rem;margin:.9em 0 .25em;break-after:avoid}
   p{margin:.35em 0}.notice{font-weight:700;border:1px solid #53667c;padding:.6em}
   dl{padding:0;margin:0} .row{display:grid;grid-template-columns: minmax(0,1fr) minmax(0,1.3fr);
   gap:.75em;border-bottom:1px solid #cad4df;padding:.35em 0;break-inside:avoid}
   dt{font-weight:600} dd{margin:0;white-space:pre-wrap;overflow-wrap:anywhere} button{font:inherit;margin:0 0 1em;padding:.5em .9em}
   @media screen and (max-width:420px){body{padding:16px}.row{grid-template-columns:1fr;gap:.1em}}
   @media print{body{padding:0;margin:0;max-width:none} button{display:none} @page{margin:15mm}}
  `;
  d.head.append(viewport,css);
  const add=(parent:HTMLElement,tag:string,text:string)=>{const e=d.createElement(tag);e.textContent=text;parent.append(e);return e};
  const button=add(d.body,'button',printLabel);
  button.id='tax-print-command';
  button.addEventListener('click',()=>page.print());
  const article=d.createElement('article');
  d.body.append(article);
  add(article,'h1',title);
  add(article,'p',subtitle);
  add(article,'p',warning).className='notice';
  for(const section of sections){
   add(article,'h2',section.title);
   const list=add(article,'dl','');
   for(const [label,value] of section.rows){
    const row=add(list,'div','');row.className='row';
    add(row,'dt',label);add(row,'dd',value);
   }
  }
  return true;
 }catch{
  page.close();
  return false;
 }
}
