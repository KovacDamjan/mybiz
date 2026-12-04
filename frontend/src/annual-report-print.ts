import type {Locale} from './i18n';

type AnnualPrint={
 locale:Locale;title:string;subtitle:string;warning:string;heads:string[];
 rows:string[][];total:string[];printLabel:string;
};

// Only the currently visible, authenticated snapshot is copied to the
// local browser view. No request, HTML interpolation, or external resource.
export function openAnnualPrint(data:AnnualPrint){
 let page:Window|null=null;
 try{
  const opened=window.open('','_blank');
  if(!opened)return false;
  page=opened;
  page.opener=null;
  const d=page.document;
  d.title=data.title;d.documentElement.lang=data.locale;
  const meta=d.createElement('meta');
  meta.name='viewport';meta.content='width=device-width, initial-scale=1';
  const css=d.createElement('style');
  css.textContent=`
   :root{font:15px/1.45 system-ui,sans-serif;color:#14243b;background:#fff}
   body{margin:0 auto;padding:20px;max-width:760px}
   h1{font-size:1.55rem;margin:0}p{margin:.45em 0}
   aside{margin:1em 0;border:1px solid #53667c;padding:.6em}
   table{border-collapse:collapse;width:100%;font-variant-numeric:tabular-nums}
   th,td{border-bottom:1px solid #cad4df;padding:.4em;text-align:right;overflow-wrap:anywhere}
   th:first-child{text-align:left} thead th,tfoot th,tfoot td{font-weight:700}
   tr{break-inside:avoid} button{font:inherit;margin:0 0 1em;padding:.5em .9em}
   @media screen and (max-width:460px){body{padding:10px;font-size:13px}th,td{padding:.32em}}
   @media print{body{padding:0;margin:0;max-width:none}button{display:none}@page{margin:15mm}}
  `;
  d.head.append(meta,css);
  const add=<K extends keyof HTMLElementTagNameMap>(parent:HTMLElement,tag:K,text='')=>{
   const e=d.createElement(tag);e.textContent=text;parent.append(e);return e;
  };
  const button=add(d.body,'button',data.printLabel);
  button.id='annual-print-command';
  button.addEventListener('click',()=>opened.print());
  const article=add(d.body,'article');
  const heading=add(article,'h1',data.title);heading.id='annual-print-heading';
  add(article,'p',data.subtitle);
  add(article,'aside',data.warning);
  const table=add(article,'table');table.setAttribute('aria-labelledby',heading.id);
  const columns=add(add(table,'thead'),'tr');
  for(const name of data.heads)add(columns,'th',name).scope='col';
  const body=add(table,'tbody');
  const row=(parent:HTMLElement,values:string[])=>{
   const tr=add(parent,'tr');
   add(tr,'th',values[0]).scope='row';
   for(const v of values.slice(1))add(tr,'td',v);
  };
  for(const values of data.rows)row(body,values);
  row(add(table,'tfoot'),data.total);
  return true;
 }catch{
  page?.close();
  return false;
 }
}
