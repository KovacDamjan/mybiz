import {useConfirm} from './confirmation-dialog';
import {useEffect,useRef,useState,type FormEvent} from 'react';
import {type Locale} from './i18n';
import {csrf} from './auth';
import {Icon} from './icons';
import {OfficialInvoicePreview,type OfficialSnapshot} from './official-invoice-preview';
import {InvoiceVatSettings} from './invoice-vat';
import {InvoiceDelivery} from './invoice-delivery';
import {type VatRateCode,type VatRates,unresolvedVatRates,vatLabel,vatUi} from './vat-rates';

type Line={key:string;productId:string|null;description:string;unit:string;quantity:string;price:string;discount:string;vatRateCode?:VatRateCode|null};
type TestIssuance={test_number?:string;issued_on?:string};
type RecurringRun={periodOn:string;draftId:string|null;templateVersion:number};
type RunResult={outcome:'GENERATED'|'PAUSED'|'NOT_DUE'|'ENDED'|'CUSTOMER_INELIGIBLE'|'NO_OWNER';created:RecurringRun[];nextDueOn:string|null;remainingDue:boolean};
type ServicePreset='day'|'week'|'weekToDate'|'month'|'monthToDate'|'previousMonth'|'custom';
type Draft={id:string;pricesIncludeVat?:boolean;domesticStandardVat?:boolean;officialIssued?:boolean;title?:string;active?:boolean;intervalMonths?:number;nextDueOn?:string|null;runs?:RecurringRun[];testIssuance?:TestIssuance;convertedDraftId?:string|null;savedBuyerName?:string|null;partnerId:string;invoiceDate:string;dueDate:string;serviceDate:string;serviceStartDate:string;servicePreset:ServicePreset;notes:string;documentDiscount:string;version:number;lines:Line[]};
type Snapshot={buyer:{name:string};seller:{name:string};number:string;issuedOn:string;draftDate:string;
 dueDate:string;serviceDate?:string|null;serviceStartDate?:string|null;notes:string;documentDiscount:string;total:string;
 lines:{description:string;unit:string;quantity:string;price:string;discount:string}[]};
type ListRow={id:string;has_runs?:boolean;official_reference?:string|null;version:number;title?:string;active?:boolean;interval_months?:number;next_due_on?:string|null;due_date?:string|null;partner_name:string;invoice_date:string;total:string;test_number?:string;converted_draft_id?:string|null};
type Partner={id:string;name:string;active:boolean;country:string;kind:string;payment_days:number};
type Product={id:string;code:string;name:string;description:string;unit_id:string;vat_rate_code?:VatRateCode|null;price_text:string;discount_text:string;active:boolean};
type Unit={id:string;symbol:string};
type Saved={id:string;prices_include_vat?:boolean;domestic_standard_vat?:boolean;official_issued?:boolean;title?:string;active?:boolean;interval_months?:number;next_due_on?:string|null;runs?:RecurringRun[];test_issuance?:TestIssuance;converted_draft_id?:string|null;buyer_name?:string|null;partner_id:string;invoice_date:string;due_date:string|null;service_date?:string|null;service_start_date?:string|null;notes:string;document_discount:string;version:number;total:string;lines:{product_id:string|null;vat_rate_code?:VatRateCode|null;description:string;unit:string;quantity:string;price:string;discount:string}[]};
const label = {
 sl:{title:'Osnutki računov',loading:'Nalagam osnutke …',new:'Nov osnutek',date:'Datum računa',due:'Rok plačila',partner:'Kupec',choose:'Izberi kupca',catalog:'Dodaj iz šifranta',manual:'Dodaj ročno postavko',description:'Opis',unit:'Enota',quantity:'Količina',price:'Cena na enoto (EUR)',discount:'Popust (%)',grandDiscount:'Popust na račun (%)',notes:'Opombe',save:'Shrani osnutek',preview:'Predogled',total:'Skupaj (EUR)',remove:'Odstrani',up:'Premakni gor',down:'Premakni dol',noRows:'Ni shranjenih osnutkov.',previous:'Prejšnja stran',next:'Naslednja stran',error:'Osnutka ni bilo mogoče naložiti ali shraniti. Preveri podatke in poskusi znova.',conflict:'Shranjevanje ni uspelo. Osnutek je bil morda spremenjen drugje; odpri ga znova, preden ponoviš spremembe.',notice:'Osnutek brez uradne številke. Produkcijska izdaja, DDV in pošiljanje še niso omogočeni.',saved:'Osnutek je shranjen.',unsaved:'Spremembe niso shranjene. Jih želiš zavreči?',issue:'Izdaj testni račun',issued:'Testni dokument, ni veljaven račun',issueConfirm:'Testna izdaja dodeli testno številko in zaklene osnutek. Želiš nadaljevati?',issuer:'Izdajatelj',downloadPdf:'Prenesi testni PDF',serviceDate:'Datum opravljene storitve',check:'Preveri podatke za izdajo',checkReady:'Podatki osnutka so popolni za preverjani primer.',checkIssues:'Pred izdajo preveri naslednje podatke:',checkGate:'Prava izdaja še ni omogočena.',checkVat:'Status DDV izdajatelja ni potrjen.',checkVatOther:'Za ta status DDV MyBiz še ne more izdati računa. V nastavitvah preveri shranjeni status; ne spreminjaj ga samo zato, da opozorilo izgine.',checkVatDates:'Datum izdaje in datum storitve morata biti v obdobju potrditve.'},
 en:{title:'Invoice drafts',loading:'Loading drafts…',new:'New draft',date:'Invoice date',due:'Due date',partner:'Customer',choose:'Select a customer',catalog:'Add from catalog',manual:'Add manual line',description:'Description',unit:'Unit',quantity:'Quantity',price:'Unit price (EUR)',discount:'Discount (%)',grandDiscount:'Invoice discount (%)',notes:'Notes',save:'Save draft',preview:'Preview',total:'Total (EUR)',remove:'Remove',up:'Move up',down:'Move down',noRows:'No saved drafts.',previous:'Previous page',next:'Next page',error:'Could not load or save the draft. Check the details and try again.',conflict:'Could not save. The draft may have changed elsewhere; reopen it before reapplying your edits.',notice:'Draft without an official number. Production issuance, VAT and sending are not enabled.',saved:'Draft saved.',unsaved:'There are unsaved changes. Discard them?',issue:'Issue a test invoice',issued:'Test document, not a valid invoice',issueConfirm:'Test issuance assigns a test number and locks the draft. Continue?',issuer:'Seller',downloadPdf:'Download test PDF',serviceDate:'Service date',check:'Check invoice readiness',checkReady:'Draft data is complete for the supported case.',checkIssues:'Check these details before issuing:',checkGate:'Live issuance is not enabled.',checkVat:'The seller’s VAT status has not been confirmed.',checkVatOther:'MyBiz cannot issue an invoice for this VAT status yet. Check the saved status in settings; do not change it just to clear this warning.',checkVatDates:'The issue and service dates must be within the attested period.'}
};
const quoteLabels={
 sl:{title:'Ponudbe',loading:'Nalagam ponudbe …',new:'Nova ponudba',date:'Datum ponudbe',due:'Velja do',save:'Shrani ponudbo',saved:'Ponudba je shranjena.',noRows:'Ni shranjenih ponudb.',notice:'Ponudbo lahko pretvoriš v osnutek računa. Nič se ne izda ali pošlje samodejno.',error:'Ponudbe ni bilo mogoče naložiti ali shraniti.',conflict:'Ponudba je bila spremenjena ali pretvorjena. Odpri jo znova.',convert:'Ustvari osnutek računa',converted:'Osnutek računa je ustvarjen.',convertedBadge:'Pretvorjeno',openDraft:'Odpri osnutek računa',grandDiscount:'Popust na ponudbo (%)',pdfPreview:'Predogled PDF-ja',pdfDownload:'Prenesi PDF',notConvertible:'Preveri, ali ponudba velja danes, ima pozitiven znesek in je kupec še aktiven.'},
 en:{title:'Quotes',loading:'Loading quotes…',new:'New quote',date:'Quote date',due:'Valid through',save:'Save quote',saved:'Quote saved.',noRows:'No saved quotes.',notice:'A quote can become an invoice draft. Nothing is issued or sent automatically.',error:'Could not load or save the quote.',conflict:'The quote changed or was converted. Reopen it and try again.',convert:'Create invoice draft',converted:'Invoice draft created.',convertedBadge:'Converted',openDraft:'Open invoice draft',grandDiscount:'Quote discount (%)',pdfPreview:'Preview PDF',pdfDownload:'Download PDF',notConvertible:'Check that the quote is valid today, has a positive total and the customer is still active.'}
};
const contractLabels={
 sl:{title:'Pogodbe',loading:'Nalagam pogodbe …',new:'Nova pogodba',date:'Prvi obračun',due:'Zadnji obračun',save:'Shrani pogodbo',saved:'Pogodba je shranjena.',notice:'Iz predloge pripravi ponavljajoče se osnutke računov. Izdaja in pošiljanje ostaneta ročna.',error:'Pogodbe ni bilo mogoče naložiti ali shraniti.',conflict:'Pogodba je bila spremenjena ali pa želiš spremeniti že uporabljen urnik. Odpri jo znova.',label:'Naziv pogodbe',schedule:'Pogostost',monthly:'Mesečno',quarterly:'Vsake tri mesece',semiannual:'Vsakih šest mesecev',annually:'Letno',active:'Samodejno pripravljaj osnutke',finishHint:'Datum zaključka ni obvezen.',run:'Pripravi zapadle osnutke',history:'Ustvarjeni osnutki',nextDue:'Naslednji obračun',activeTag:'Aktivno',pausedTag:'Začasno ustavljeno',endedTag:'Zaključeno',details:'Podatki pogodbe',shortHint:'Izberi kupca in urnik ponavljanja.',perPeriod:'Na obračunsko obdobje',empty:'Pripravi prvo pogodbo',emptyHint:'Določi kupca, urnik in ponavljajoče se postavke.',generated:'Novi osnutki',remaining:'Nekaj obdobij še čaka. Ponovi zagon.',paused:'Pogodba je začasno ustavljena.',notDue:'Noben obračun še ni zapadel.',ended:'Pogodba je zaključena.',ineligible:'Kupec ne izpolnjuje pogojev za pripravo osnutka.',openDraft:'Odpri osnutek računa',period:'Obdobje'},
 en:{title:'Contracts',loading:'Loading contracts…',new:'New contract',date:'First billing date',due:'Last billing date',save:'Save contract',saved:'Contract saved.',notice:'Generate recurring invoice drafts from a template. Issuing and sending stay manual.',error:'Could not load or save the contract.',conflict:'The contract changed, or its schedule has already been used. Reopen it and try again.',label:'Contract name',schedule:'Frequency',monthly:'Monthly',quarterly:'Every three months',semiannual:'Every six months',annually:'Yearly',active:'Automatically prepare drafts',finishHint:'The end date is optional.',run:'Generate due drafts',history:'Generated drafts',nextDue:'Next billing date',activeTag:'Active',pausedTag:'Paused',endedTag:'Ended',details:'Contract details',shortHint:'Set the customer and recurring schedule.',perPeriod:'Per billing period',empty:'Create your first contract',emptyHint:'Set a customer, a schedule and recurring line items.',generated:'New drafts',remaining:'Some periods are still due. Run again to continue.',paused:'The contract is paused.',notDue:'No billing period is due yet.',ended:'The contract has ended.',ineligible:'The customer is not eligible for draft generation.',openDraft:'Open invoice draft',period:'Period'}
};
const contractActions={
 sl:{remove:'Izbriši pogodbo',pause:'Ustavi ponavljanje',prompt:'Trajno izbrišem to pogodbo?',removed:'Pogodba je izbrisana.',
  stopped:'Ponavljanje je ustavljeno. Povezani dokumenti ostanejo.',blocked:'Pogodba se je spremenila ali že ima zgodovino. Odpri jo znova.',
  keep:'Pogodba ima zgodovino. Izbris ni na voljo.',skipped:'Osnutek izbrisan. Obdobje je preskočeno.'},
 en:{remove:'Delete contract',pause:'Stop recurring drafts',prompt:'Permanently delete this contract?',removed:'Contract deleted.',
  stopped:'Recurring drafts stopped. Linked documents were kept.',blocked:'The contract changed or already has history. Reopen it.',
  keep:'This contract has history and cannot be deleted.',skipped:'Draft deleted. This period was skipped.'}
};
const readinessLabels:Record<Locale,Record<string,string>>={
 sl:{SELLER_ADDRESS:'Dopolni naziv in poslovni naslov izdajatelja.',SELLER_TAX_NUMBER:'Vnesi 8-mestno davčno številko izdajatelja brez predpone SI.',SELLER_IBAN:'Vnesi veljaven slovenski IBAN izdajatelja.',BUYER_DOMESTIC_ACTIVE:'Izberi aktivnega kupca iz Slovenije.',BUYER_ADDRESS:'Dopolni naziv in naslov kupca.',ISSUE_DATE_NOT_TODAY:'Datum izdaje nastavi na današnji dan.',SERVICE_DATE:'Vnesi datum opravljene storitve.',DUE_DATE:'Rok plačila ne sme biti pred datumom izdaje.',LINES:'Dodaj vsaj eno postavko.',POSITIVE_TOTAL:'Račun mora imeti pozitiven skupni znesek.',TEST_ISSUED:'Ta osnutek je že izdan kot testni račun.'},
 en:{SELLER_ADDRESS:'Complete the seller name and business address.',SELLER_TAX_NUMBER:'Enter the seller’s 8-digit tax number without the SI prefix.',SELLER_IBAN:'Enter a valid Slovenian IBAN for the seller.',BUYER_DOMESTIC_ACTIVE:'Select an active customer in Slovenia.',BUYER_ADDRESS:'Complete the customer name and address.',ISSUE_DATE_NOT_TODAY:'Set the issue date to today.',SERVICE_DATE:'Enter the date the service was performed.',DUE_DATE:'The due date cannot precede the issue date.',LINES:'Add at least one line.',POSITIVE_TOTAL:'The invoice must have a positive total.',TEST_ISSUED:'This draft has already been issued as a test invoice.'}
};
type Readiness={dataComplete:boolean;liveIssuanceEnabled:boolean;errors:string[];activationBlocks:string[]};
const today=()=>new Intl.DateTimeFormat('sv-SE',{timeZone:'Europe/Ljubljana'}).format(new Date());
const servicePeriods={
 sl:{title:'Kdaj je bila storitev opravljena?',day:'En dan',week:'Ves ta teden',weekToDate:'Ta teden do danes',month:'Ves ta mesec',monthToDate:'Ta mesec do danes',previousMonth:'Prejšnji mesec',custom:'Po meri',from:'Storitev od',to:'Storitev do',period:'Obdobje storitve',planned:'Osnutek lahko shraniš. Račun pregledaš za izdajo po koncu obdobja.'},
 en:{title:'When was the service provided?',day:'One day',week:'Whole week',weekToDate:'This week to date',month:'Whole month',monthToDate:'This month to date',previousMonth:'Previous month',custom:'Custom range',from:'Service from',to:'Service to',period:'Service period',planned:'You can save the draft. Review it for issuance after the period ends.'}
};
const servicePresets:ServicePreset[]=['day','weekToDate','week','monthToDate','month','previousMonth','custom'];
const isoDay=(date:Date)=>date.toISOString().slice(0,10);
function calendarRange(preset:Exclude<ServicePreset,'day'|'custom'>, anchor:string):[string,string]{
 const date=new Date(anchor+'T00:00:00Z');
 const y=date.getUTCFullYear(),m=date.getUTCMonth();
 if(preset==='week'||preset==='weekToDate'){
  date.setUTCDate(date.getUTCDate()-(date.getUTCDay()+6)%7);
  const from=isoDay(date);date.setUTCDate(date.getUTCDate()+6);return [from,preset==='weekToDate'?anchor:isoDay(date)];
 }
 const month=m-(preset==='previousMonth'?1:0);
 return [isoDay(new Date(Date.UTC(y,month,1))),preset==='monthToDate'?anchor:isoDay(new Date(Date.UTC(y,month+1,0)))];
}

const copyLabels={
 sl:{action:'Kopiraj v nov osnutek',copied:'Kopija še ni shranjena. Prenesene so postavke in cene. Preveri nove datume in dopiši opombe.',customer:'Prvotni kupec ni več na voljo. Izberi kupca za novo kopijo.'},
 en:{action:'Copy to new draft',copied:'The copy is not saved. Lines and prices were copied. Check the new dates and add any notes.',customer:'The original customer is no longer available. Choose a customer for the copy.'}
};
const dueDate=(input:string,days:number)=>{const d=new Date(input+'T00:00:00Z');d.setUTCDate(d.getUTCDate()+days);return d.toISOString().slice(0,10)};
const guides={
 sl:{title:'Računi',start:'Pripravi račun',intro:'Izberi kupca in storitev, nato preveri predogled.',customers:'Uredi kupce',services:'Uredi storitve',first:'Kupec',second:'Storitve',third:'Predogled in PDF',selectBuyer:'Izberi kupca. Rok plačila se izpolni sam.',selectService:'Izberi predpripravljeno storitev. Naziv, cena in enota se prenesejo na račun.',noService:'Še nimaš aktivnih storitev. Dodaj prvo ali vnesi postavko ročno.',saveReview:'Shrani in odpri predogled',reviewHint:'Preveri znesek in podatke. Testni PDF ne velja za plačilo.',liveOff:'Izdaja veljavnega računa še ni omogočena.',testOff:'Testni PDF je v tej namestitvi izklopljen.',issuePdf:'Pripravi testni PDF',linePick:'Izberi storitev',optional:'Neobvezno: opombe in popust',advanced:'Nastavitve računov in DDV',reviewTools:'Dodatna preverjanja',manage:'Dodaj ali uredi storitve'},
 en:{title:'Invoices',start:'Prepare invoice',intro:'Select a customer and service, then review the preview.',customers:'Manage customers',services:'Manage services',first:'Customer',second:'Services',third:'Preview and PDF',selectBuyer:'Select a customer. Their payment terms are filled in for you.',selectService:'Choose a saved service to copy its name, price and unit to the invoice.',noService:'You have no active services yet. Add one or enter a line manually.',saveReview:'Save and open preview',reviewHint:'Review the amount and details. A test PDF is not valid for payment.',liveOff:'Issuing a valid invoice is not enabled yet.',testOff:'Test PDF is disabled in this installation.',issuePdf:'Prepare test PDF',linePick:'Select a service',optional:'Optional: notes and discount',advanced:'Invoice and VAT settings',reviewTools:'Additional checks',manage:'Add or edit services'}
};
function emptyLine(l:Line){return !l.productId&&!l.description&&!l.unit&&l.quantity==='1'&&l.price==='0'&&l.discount==='0'}
const line=():Line=>({key:crypto.randomUUID(),productId:null,description:'',unit:'',quantity:'1',price:'0',discount:'0'});
const blank=():Draft=>({id:crypto.randomUUID(),partnerId:'',invoiceDate:today(),dueDate:today(),serviceDate:'',serviceStartDate:'',servicePreset:'day',notes:'',documentDiscount:'0',version:0,lines:[line()]});
const tidy=(raw:string)=>String(raw).includes('.')?String(raw).replace(/0+$/,'').replace(/\.$/,''):String(raw);
const fromSaved=(x:Saved):Draft=>({id:x.id,pricesIncludeVat:x.prices_include_vat===true,domesticStandardVat:x.domestic_standard_vat===true,officialIssued:x.official_issued,title:x.title,active:x.active,intervalMonths:x.interval_months,nextDueOn:x.next_due_on,runs:x.runs,testIssuance:x.test_issuance,convertedDraftId:x.converted_draft_id,savedBuyerName:x.buyer_name,partnerId:x.partner_id,invoiceDate:x.invoice_date,dueDate:x.due_date??'',serviceDate:x.service_date??'',serviceStartDate:x.service_start_date??'',servicePreset:x.service_start_date?'custom':'day',notes:x.notes,documentDiscount:tidy(x.document_discount),version:x.version,lines:x.lines.map(({product_id,vat_rate_code,...l})=>({...l,productId:product_id,vatRateCode:vat_rate_code??null,key:crypto.randomUUID(),quantity:tidy(l.quantity),price:tidy(l.price),discount:tidy(l.discount)}))});
function fixed(input:string,scale:number):bigint {
 const [whole,fraction='']=input.split('.');
 if(!/^\d+$/.test(whole)||!/^[0-9]*$/.test(fraction)||fraction.length>scale)throw Error('decimal');
 return BigInt(whole+fraction.padEnd(scale,'0'));
}
const halfUp=(n:bigint,d:bigint)=>(n+d/2n)/d;
const discountFactor=(n:string)=>{const pct=fixed(n,2);if(pct>10000n)throw Error('discount');return 10000n-pct};
const lineCents=(l:Line)=>halfUp(fixed(l.quantity,4)*fixed(l.price,4)*discountFactor(l.discount),10000000000n);
const centsText=(c:bigint)=>String(c/100n)+'.'+String(c%100n).padStart(2,'0');
const lineAmount=(l:Line)=>{try{return centsText(lineCents(l))}catch{return '–'}};
const money=(value:string,locale:Locale)=>{
 if(!/^\d+\.\d{2}$/.test(value))return '–';
 const [whole,fraction]=value.split('.');
 const groups=whole.replace(/\B(?=(\d{3})+(?!\d))/g,locale==='sl'?'.':',');
 return locale==='sl'?groups+','+fraction+' €':'€'+groups+'.'+fraction;
};
const shortDate=(value:string,locale:Locale)=>{
 if(!/^\d{4}-\d{2}-\d{2}$/.test(value))return '–';
 const date=new Date(value+'T00:00:00Z');
 return Number.isNaN(date.getTime())?'–':new Intl.DateTimeFormat(locale==='sl'?'sl-SI':'en-GB',{day:'numeric',month:'short',year:'numeric',timeZone:'UTC'}).format(date);
};
const designLabels={
 sl:{sales:'PRODAJA',documents:'Shranjeni dokumenti',details:'Podatki dokumenta',quoteDetails:'Podatki ponudbe',items:'Postavke',summary:'Znesek ponudbe',manualTag:'Ročno',catalogTag:'Iz šifranta',working:'Shranjujem …',unsaved:'Neshranjeno',stored:'Shranjeno',empty:'Izberi shranjeni dokument ali ustvari novega.',quoteEmpty:'Tvoja prva ponudba se začne tukaj.',quoteEmptyHint:'Dodaj kupca, postavke in datum veljavnosti.',lineHint:'Ročne postavke ali storitve in izdelki iz šifranta.',draftHint:'Uredi kupca, datum in veljavnost.',selectCatalog:'Izberi iz šifranta',footerHint:'Brez samodejne izdaje ali pošiljanja.',itemCount:'Postavke',detailsHint:'Uredi podatke za ta dokument.'},
 en:{sales:'SALES',documents:'Saved documents',details:'Document details',quoteDetails:'Quote details',items:'Line items',summary:'Quote total',manualTag:'Manual',catalogTag:'From catalog',working:'Saving…',unsaved:'Unsaved',stored:'Saved',empty:'Choose a saved document or create one.',quoteEmpty:'Your first quote starts here.',quoteEmptyHint:'Add a customer, lines and an expiration date.',lineHint:'Add manual lines or services and products from the catalog.',draftHint:'Set the customer, date and expiration.',selectCatalog:'Select from catalog',footerHint:'Nothing is issued or sent automatically.',itemCount:'Line items',detailsHint:'Edit the details for this document.'}
};
function total(d:Draft): string {
 try {
  const subtotal=d.lines.reduce((a,l)=>a+lineCents(l),0n);
  return centsText(halfUp(subtotal*discountFactor(d.documentDiscount),10000n));
 } catch {return '–'}
}
type InvoiceStage='WORK'|'DRAFT'|'TEST'|'ISSUED';
const invoiceStages:InvoiceStage[]=['WORK','DRAFT','ISSUED'];
const invoiceActions={
 sl:{filters:'Pregled računov',WORK:'Vsi',DRAFT:'Osnutki',TEST:'Testno izdani',ISSUED:'Izdani računi',
  emptyDraft:'Ni osnutkov.',emptyTest:'Ni testno izdanih računov.',emptyIssued:'Ni zares izdanih računov. Testni računi so v ločenem pregledu.',
  edit:'Uredi',remove:'Izbriši osnutek',deletePrompt:'Trajno izbrišem ta osnutek? To ne vpliva na izdane račune.',
  deleted:'Osnutek je izbrisan.',deleteConflict:'Osnutek je spremenjen, izdan ali povezan s ponudbo ali pogodbo, zato ga ni bilo mogoče izbrisati.',
  peek:'Poglej PDF',peekDraft:'PDF osnutka',peekTest:'PDF testnega računa',close:'Zapri',openTab:'Odpri PDF v novem zavihku',
  issue:'Preglej in izdaj testni račun',locked:'Zaklenjen testni račun',issued:'Izdan račun',correction:'Pripravi popravek',
  correctionNote:'Popravek testnega računa ',correctionSaved:'Izvirnik ostane zaklenjen. Uredi novi osnutek.'},
 en:{filters:'Invoice overview',WORK:'All',DRAFT:'Drafts',TEST:'Test-issued',ISSUED:'Issued invoices',
  emptyDraft:'No drafts.',emptyTest:'No test-issued invoices.',emptyIssued:'No live invoices have been issued. Test invoices have a separate view.',
  edit:'Edit',remove:'Delete draft',deletePrompt:'Permanently delete this draft? Issued invoices will not be affected.',
  deleted:'Draft deleted.',deleteConflict:'This draft was changed, issued, or linked to a quote or contract and could not be deleted.',
  peek:'View PDF',peekDraft:'Draft PDF',peekTest:'Test invoice PDF',close:'Close',openTab:'Open PDF in a new tab',
  issue:'Review and issue test invoice',locked:'Locked test invoice',issued:'Issued invoice',correction:'Prepare correction',
  correctionNote:'Correction of test invoice ',correctionSaved:'The original stays locked. Edit the new draft.'}
};
const invoiceHub={
 sl:{title:'Računi',listIntro:'Preglej osnutke in izdane račune ali pripravi novega.',create:'Nov račun',back:'Nazaj na račune',newDraft:'Nov račun',editDraft:'Uredi osnutek',noNumber:'Brez številke',reference:'Številka',customer:'Stranka',date:'Datum',amount:'Znesek',status:'Status',actions:'Dejanja',search:'Išči po stranki ali številki',noMatches:'Ni računov za izbrane filtre.',draft:'Osnutek',test:'Testno izdan',issued:'Izdan',issue:'Izdaj',more:'Dodatno',previewNote:'Predogled ne dodeli številke.',testNote:'Samo za preizkus. Dokument ni veljaven račun.'},
 en:{title:'Invoices',listIntro:'Find your drafts and issued invoices, or start a new one.',create:'New invoice',back:'Back to invoices',newDraft:'New invoice',editDraft:'Edit draft',noNumber:'Unnumbered',reference:'Number',customer:'Customer',date:'Date',amount:'Amount',status:'Status',actions:'Actions',search:'Search by customer or invoice number',noMatches:'No invoices match these filters.',draft:'Draft',test:'Test-issued',issued:'Issued',issue:'Issue',more:'More',previewNote:'Preview does not assign a number.',testNote:'For testing only. This is not a valid invoice.'}
};
export function Invoices({org,locale,canWrite,active,quote=false,recurring=false,issuerRevision=0}:{org:string;locale:Locale;canWrite:boolean;active:boolean;quote?:boolean;recurring?:boolean;issuerRevision?:number}){
 const ask=useConfirm();
 const ca=contractActions[locale],qt=quoteLabels[locale], ct=contractLabels[locale], t=recurring?{...label[locale],...ct}:quote?{...label[locale],...qt}:label[locale];
 const base='/api/v1/organizations/'+org, sectionId=recurring?'contracts':quote?'quotes':'invoice-drafts', path=recurring?'/recurring-contracts':'/'+sectionId;
 const invoice=!quote&&!recurring, actions=invoiceActions[locale], hub=invoiceHub[locale];
 const [searchText,setSearchText]=useState(''),[search,setSearch]=useState('');
 const [stage,setStage]=useState<InvoiceStage>('WORK'),[workMessage,setWorkMessage]=useState<'deleted'|'deleteConflict'|'correctionSaved'|null>(null);
 const [pdfDocument,setPdfDocument]=useState<{url:string;filename:string;test:boolean}|null>(null);
 const pdfDialog=useRef<HTMLDialogElement>(null),pdfAfterSave=useRef(false),issueAfterSave=useRef(false);
 const [contractNotice,setContractNotice]=useState<'removed'|'stopped'|'blocked'|null>(null);
 const [runResult,setRunResult]=useState<RunResult|null>(null);
 const [copyState,setCopyState]=useState<'kept'|'choose'|null>(null);
 const [historyPage,setHistoryPage]=useState(0),[history,setHistory]=useState<RecurringRun[]|null>(null);
 const handledHash=useRef('');
 const [rows,setRows]=useState<ListRow[]>([]),[partners,setPartners]=useState<Partner[]>([]),[products,setProducts]=useState<Product[]>([]),[units,setUnits]=useState<Unit[]>([]);
 const officialTrigger=useRef<HTMLButtonElement>(null),acceptanceTrigger=useRef<HTMLButtonElement>(null),downloadTrigger=useRef<HTMLAnchorElement>(null);
 const [official,setOfficial]=useState<{id:string;version:number;data:OfficialSnapshot;issue:boolean}|null>(null);
 const v=vatUi[locale];
 const [vatRates,setVatRates]=useState<VatRates>(unresolvedVatRates);
 const rateFor=(code?:VatRateCode|null):VatRateCode|null=>vatRates.issuerVatMode==='EXEMPT'?'SMALL_BUSINESS_EXEMPT':code==='SMALL_BUSINESS_EXEMPT'?null:code??null;
 const [readiness,setReadiness]=useState<Readiness|null>(null);
 const [canIssue,setCanIssue]=useState(false),[canIssueReviewed,setCanIssueReviewed]=useState(false),[snapshot,setSnapshot]=useState<Snapshot|null>(null);
 const [page,setPage]=useState(0),[draft,setDraft]=useState<Draft|null>(null),[busy,setBusy]=useState(false),[loading,setLoading]=useState(true),[preview,setPreview]=useState(false),[dirty,setDirty]=useState(false),[notice,setNotice]=useState<'saved'|'conflict'|'error'|'notConvertible'|null>(null);
 const listUrl=(p:number,filter=stage)=>path+'?page='+p+(invoice?'&stage='+filter+'&q='+encodeURIComponent(search):'');
 useEffect(()=>{
  if(!invoice||searchText.trim()===search)return;
  const timer=window.setTimeout(()=>{setPage(0);setSearch(searchText.trim());},250);
  return()=>window.clearTimeout(timer);
 },[invoice,searchText,search]);
 async function api<T>(url:string,options:RequestInit={}):Promise<T>{
  const r=await fetch(base+url,{cache:'no-store',...options});if(!r.ok)throw Error(String(r.status));return r.json();
 }
 useEffect(()=>{if(!active)return;let live=true;
  Promise.all([api<Partner[]>('/partners'),api<Product[]>('/products'),api<Unit[]>('/units'),!invoice?Promise.resolve({testIssuance:false,reviewedIssuance:false}):api<{testIssuance:boolean;reviewedIssuance?:boolean}>('/invoice-drafts/capabilities')]).then(([a,b,c,d])=>{if(live){setPartners(a);setProducts(b);setUnits(c);setCanIssue(d.testIssuance);setCanIssueReviewed(d.reviewedIssuance===true)}}).catch(()=>{if(live)setNotice('error')});
  return()=>{live=false};
 },[org,invoice,active]);
 const [vatRevision,reloadVatRates]=useState(0);
 useEffect(()=>{if(!active||!invoice)return;let live=true;
  api<VatRates>('/invoice-settings/vat-rates').then(x=>{if(live)setVatRates(x)}).catch(()=>{if(live)setVatRates(unresolvedVatRates)});
  return()=>{live=false};
 },[org,invoice,active,issuerRevision,vatRevision]);
 useEffect(()=>{let active=true;setLoading(true);
  api<ListRow[]>(listUrl(page)).then(x=>{if(active)setRows(x)}).catch(()=>{if(active){setRows([]);setNotice('error')}}).finally(()=>{if(active)setLoading(false)});
  return()=>{active=false};
 },[org,page,path,stage,search]);
 useEffect(()=>{
  if(!pdfDocument)return;
  pdfDialog.current?.showModal();
  return()=>URL.revokeObjectURL(pdfDocument.url);
 },[pdfDocument]);
 function change(p:Partial<Draft>){setRunResult(null);setDraft(d=>d?{...d,...p}:d);setDirty(true);setReadiness(null);setOfficial(null);setNotice(null)}
 function replace(d:Draft){setWorkMessage(null);setCopyState(null);setHistory(null);setHistoryPage(0);setRunResult(null);setDraft(d);setSnapshot(null);setReadiness(null);setOfficial(null);setPreview(false);setDirty(false);setNotice(null)}
 const canReplace=async()=>!dirty||await ask(t.unsaved,'discard');
 function clearInvoiceLink(){
  if(location.hash.startsWith('#'+sectionId+'/')){
   handledHash.current='';window.history.replaceState(null,'','#'+sectionId);
  }
 }
 async function open(id:string,followLink=false){
  const origin=location.hash;
  if(!await canReplace()){
   if(followLink&&location.hash===origin)window.history.replaceState(null,'','#'+sectionId);
   return;
  }
  if(!followLink)clearInvoiceLink();
  setBusy(true);try{
   const next=fromSaved(await api<Saved>(path+'/'+id));
   if(invoice&&next.officialIssued){location.hash='#booked-invoice/'+id;return;}
   replace(next);
   if(invoice&&followLink&&(next.testIssuance?.test_number?stage!=='TEST':stage==='TEST'||stage==='ISSUED')){setStage(next.testIssuance?.test_number?'TEST':'WORK');setPage(0);}
   if(next.testIssuance?.test_number)setSnapshot(await api<Snapshot>('/invoice-drafts/'+id+'/test-issuance'));
   if(!canWrite||next.testIssuance?.test_number||next.convertedDraftId)setPreview(true);
   if(followLink){
    if(page===0)setRows(await api<ListRow[]>(listUrl(0)));else setPage(0);
    requestAnimationFrame(()=>document.getElementById(sectionId)?.scrollIntoView());
   }
  }catch{setNotice('error')}finally{setBusy(false)}
 }
 useEffect(()=>{
  if(!active){handledHash.current='';return}
  function follow(){
   const hash=location.hash;
   const match=/^#(invoice-drafts|quotes|contracts)\/([0-9a-f]{8}-(?:[0-9a-f]{4}-){3}[0-9a-f]{12})$/i.exec(hash);
   if(!match||match[1]!==sectionId){handledHash.current='';return}
   if(busy||handledHash.current===hash)return;
   handledHash.current=hash;
   void open(match[2],true);
  }
  window.addEventListener('hashchange',follow);follow();
  return()=>window.removeEventListener('hashchange',follow);
 },[org,sectionId,active,busy,dirty,page]);
 async function copyInvoice(correction=false){
  if(!invoice||!canWrite||!draft||draft.version<1||dirty||busy)return;
  const isTest=!!draft.testIssuance?.test_number;
  if(isTest&&snapshot?.number!==draft.testIssuance?.test_number)return;
  setBusy(true);setNotice(null);
  try{
   const fresh=await api<Partner[]>('/partners');
   setPartners(fresh);
   const buyer=fresh.find(p=>p.id===draft.partnerId&&p.active&&p.country==='SI'&&(p.kind==='CUSTOMER'||p.kind==='BOTH'));
   const fields=isTest?snapshot!:draft;
   const initial={...blank(),pricesIncludeVat:true};
   if(draft.domesticStandardVat&&!draft.pricesIncludeVat&&!await ask(v.confirmConvert,'convert'))return;
   const lines=fields.lines.map(item=>{const {description,unit,quantity,price,discount}=item;return ({
    key:crypto.randomUUID(),productId:null,description,unit,quantity:tidy(quantity),price:tidy(price),discount:tidy(discount),
    vatRateCode:rateFor('vatRateCode' in item?item.vatRateCode as VatRateCode|null:undefined)
   })});
   if(!lines.length)throw Error('Missing lines');
   clearInvoiceLink();
   replace({...initial,partnerId:buyer?.id??'',dueDate:dueDate(initial.invoiceDate,buyer?.payment_days??0),
    documentDiscount:tidy(fields.documentDiscount),lines,
    ...(correction&&isTest?{notes:actions.correctionNote+snapshot!.number+(snapshot!.notes?'\n\n'+snapshot!.notes:''),
      serviceDate:snapshot!.serviceDate??'',serviceStartDate:snapshot!.serviceStartDate??'',servicePreset:snapshot!.serviceStartDate?'custom':'day'}:{})});
   if(stage==='TEST'||stage==='ISSUED')switchStageForNewDraft();
   if(correction&&isTest)setWorkMessage('correctionSaved');
   setDirty(true);setCopyState(buyer?'kept':'choose');
   requestAnimationFrame(()=>document.querySelector<HTMLSelectElement>('#invoice-drafts-editor select')?.focus());
  }catch{setNotice('error')}finally{setBusy(false)}
 }
 function switchStageForNewDraft(){setStage('DRAFT');setPage(0);}
 async function loadPdf(id:string,version:number,test=false){
  const href=base+path+'/'+id+(test?'/test-issuance/pdf?locale=':'/draft-pdf?version='+version+'&locale=')+locale;
  const response=await fetch(href,{cache:'no-store'});
  if(!response.ok||!response.headers.get('Content-Type')?.startsWith('application/pdf'))throw Error('PDF');
  const disposition=response.headers.get('Content-Disposition')??'';
  const encoded=/filename\*=UTF-8''([^;]+)/i.exec(disposition)?.[1];
  const plain=/filename="([^"]+)"/i.exec(disposition)?.[1];
  let filename=plain??(test?'TEST.pdf':'Osnutek.pdf');
  if(encoded){try{filename=decodeURIComponent(encoded)}catch{/* keep the fallback */}}
  setPdfDocument({url:URL.createObjectURL(await response.blob()),filename,test});
 }
 async function viewPdf(id:string,version:number,test=false){
  if(busy)return;
  setBusy(true);setNotice(null);
  try{await loadPdf(id,version,test)}catch{setNotice('error')}finally{setBusy(false)}
 }
 async function deleteDraft(id:string,version:number){
  if(!invoice||!canWrite||busy||!await ask(actions.deletePrompt,'delete'))return;
  setBusy(true);setNotice(null);setWorkMessage(null);
  try{
   const token=await csrf(),r=await fetch(base+path+'/'+id+'?version='+version,{method:'DELETE',headers:{[token.headerName]:token.token}});
   if(!r.ok)throw Error(String(r.status));
   if(draft?.id===id){setDraft(null);setDirty(false);setPreview(false);setSnapshot(null);setReadiness(null);setOfficial(null);clearInvoiceLink();}
   const next=await api<ListRow[]>(listUrl(page));
   if(page>0&&!next.length)setPage(page-1);else setRows(next);
   setWorkMessage('deleted');
  }catch(e){if(e instanceof Error&&e.message==='409')setWorkMessage('deleteConflict');else setNotice('error')}
  finally{setBusy(false)}
 }
 async function backToInvoices(){
  if(!await canReplace()||busy)return;
  clearInvoiceLink();setDraft(null);setDirty(false);setSnapshot(null);setPreview(false);setReadiness(null);setOfficial(null);setNotice(null);setWorkMessage(null);
  if(stage==='TEST'){setStage('WORK');setRows([]);setPage(0);setLoading(true);}
  requestAnimationFrame(()=>document.getElementById(sectionId+'-heading')?.focus());
 }
 async function pickStage(next:InvoiceStage){
  if(next===stage||busy||!await canReplace())return;
  clearInvoiceLink();setStage(next);setPage(0);setRows([]);setLoading(true);
  setDraft(null);setDirty(false);setSnapshot(null);setReadiness(null);setOfficial(null);setPreview(false);setWorkMessage(null);setNotice(null);
 }
 async function save(e:FormEvent){
  e.preventDefault();if(!draft||busy)return;
  const showPdf=pdfAfterSave.current,showIssue=issueAfterSave.current;pdfAfterSave.current=false;issueAfterSave.current=false;
  setBusy(true);setNotice(null);
  try{
   const token=await csrf();
   const {servicePreset,domesticStandardVat,pricesIncludeVat,...fields}=draft;
   const payload={...fields,...(invoice?{domesticStandardVat:domesticStandardVat===true,pricesIncludeVat:pricesIncludeVat===true}:{}),dueDate:draft.dueDate||null,serviceDate:draft.serviceDate||null,
    serviceStartDate:servicePreset==='day'?null:draft.serviceStartDate||null,lines:draft.lines.map(({key,vatRateCode,...rest})=>invoice&&pricesIncludeVat?{...rest,vatRateCode:rateFor(vatRateCode)}:rest)};
   const saved=await api<Saved>(path+'/'+draft.id,{method:'PUT',headers:{'Content-Type':'application/json',[token.headerName]:token.token},body:JSON.stringify(payload)});
   setCopyState(null);setDraft(fromSaved(saved));setHistory(null);setHistoryPage(0);setRunResult(null);setDirty(false);setNotice('saved');
   if(showPdf){try{await loadPdf(saved.id,saved.version)}catch{setNotice('error')}}
   if(showIssue)await openReview(saved.id,saved.version,true);
   if(page===0)setRows(await api<ListRow[]>(listUrl(0)));else setPage(0);
  }catch(e){setNotice(e instanceof Error&&e.message==='409'?'conflict':'error')}finally{setBusy(false)}
 }
 async function manageContract(id:string,version:number,remove:boolean){
  if(!recurring||!canWrite||busy)return;
  // Do not discard an edited contract merely to stop its saved schedule.
  if(dirty)return;
  if(remove&&!await ask(ca.prompt,'delete'))return;
  setBusy(true);setNotice(null);setContractNotice(null);
  try{
   const token=await csrf(),headers={[token.headerName]:token.token};
   if(remove){
    const r=await fetch(base+path+'/'+id+'?version='+version,{method:'DELETE',headers});
    if(!r.ok)throw Error(String(r.status));
    if(draft?.id===id){
     clearInvoiceLink();setDraft(null);setHistory(null);setHistoryPage(0);setRunResult(null);setPreview(false);
    }
    setRows(rows=>rows.filter(r=>r.id!==id));setContractNotice('removed');
   }else{
    const saved=await api<Saved>(path+'/'+id+'/pause',{method:'POST',
     headers:{...headers,'Content-Type':'application/json'},body:JSON.stringify({version})});
    if(draft?.id===id){setDraft(fromSaved(saved));setHistory(null);setHistoryPage(0);setRunResult(null)}
    setRows(rows=>rows.map(r=>r.id===id?{...r,version:saved.version,active:false}:r));setContractNotice('stopped');
   }
   const next=await api<ListRow[]>(listUrl(page));
   if(page>0&&!next.length)setPage(page-1);else setRows(next);
  }catch(e){if(e instanceof Error&&[404,409].includes(Number(e.message)))setContractNotice('blocked');else setNotice('error')}
  finally{setBusy(false)}
 }
 async function generateRecurring(){
  if(!recurring||!draft||!draft.version||dirty||busy)return;
  setBusy(true);setNotice(null);setRunResult(null);
  try{
   const token=await csrf();
   const result=await api<RunResult>(path+'/'+draft.id+'/generate',{
    method:'POST',headers:{'Content-Type':'application/json',[token.headerName]:token.token},
    body:JSON.stringify({version:draft.version})});
   const saved=await api<Saved>(path+'/'+draft.id);
   setDraft(fromSaved(saved));setHistory(null);setHistoryPage(0);setRunResult(result);
   if(page===0)setRows(await api<ListRow[]>(listUrl(0)));else setPage(0);
  }catch(e){setNotice(e instanceof Error&&e.message==='409'?'conflict':'error')}
  finally{setBusy(false)}
 }
 async function viewHistory(page:number){
  if(!draft||busy)return;
  setBusy(true);
  try{setHistory(await api<RecurringRun[]>(path+'/'+draft.id+'/runs?page='+page));setHistoryPage(page)}
  catch{setNotice('error')}finally{setBusy(false)}
 }
 async function convertQuote(){
  if(!quote||!draft||!draft.version||dirty||busy||draft.convertedDraftId)return;
  setBusy(true);setNotice(null);
  try{
   const token=await csrf();
   const result=await api<{draft_id:string}>(path+'/'+draft.id+'/convert',{method:'POST',
    headers:{'Content-Type':'application/json',[token.headerName]:token.token},body:JSON.stringify({version:draft.version})});
   setDraft({...draft,convertedDraftId:result.draft_id});setPreview(true);
   setRows(previous=>previous.map(row=>row.id===draft.id?{...row,converted_draft_id:result.draft_id}:row));
  }catch(e){setNotice(e instanceof Error&&e.message==='409'?'conflict':e instanceof Error&&e.message==='422'?'notConvertible':'error')}
  finally{setBusy(false)}
 }
 async function checkReadiness(){
  if(!draft||!draft.version||busy||dirty)return;
  setBusy(true);setNotice(null);setReadiness(null);
  try{setReadiness(await api<Readiness>('/invoice-drafts/'+draft.id+'/issue-readiness'))}
  catch{setNotice('error')}finally{setBusy(false)}
 }
 async function openOfficialPreview(issue=false){
  if(!draft||!draft.version||busy||dirty)return;
  setBusy(true);setNotice(null);setReadiness(null);
  try{await openReview(draft.id,draft.version,issue)}finally{setBusy(false)}
 }
 async function openReview(id:string,version:number,issue:boolean){
  setReadiness(null);
  try{setOfficial({id,version,issue,data:await fetchOfficialPreview(id,version)})}
  catch(e){
   if(e instanceof Error&&e.message==='409'){
    try{const state=await api<Readiness>('/invoice-drafts/'+id+'/issue-readiness');setReadiness(state);
     if(state.dataComplete&&state.activationBlocks.every(code=>!code.startsWith('VAT_STATUS_')))setNotice('conflict');
     requestAnimationFrame(()=>document.getElementById(sectionId+'-readiness')?.focus());
    }catch{setNotice('error')}
   }else setNotice('error');
  }
 }
 function fetchOfficialPreview(id:string,version:number){
  return api<OfficialSnapshot>('/invoice-drafts/'+id+'/official-preview?version='+version);
 }
 async function rehearseReview(target:{id:string;version:number},fingerprint:string){
  if(!canIssue)throw Error('404');
  const token=await csrf();
  const result=await api<{mode:string;confirmed:boolean;issued:boolean}>('/invoice-drafts/'+target.id+'/official-preview/rehearsal',{
   method:'POST',headers:{'Content-Type':'application/json',[token.headerName]:token.token},
   body:JSON.stringify({version:target.version,reviewFingerprint:fingerprint,acknowledged:true})
  });
  if(result.mode!=='REHEARSAL'||!result.confirmed||result.issued!==false)throw Error('invalid response');
 }
 async function downloadReviewSample(target:{id:string;version:number},fingerprint:string){
  const token=await csrf();
  const response=await fetch(base+'/invoice-drafts/'+target.id+'/official-preview/sample-pdf?locale='+locale,{
   method:'POST',cache:'no-store',headers:{'Content-Type':'application/json',[token.headerName]:token.token},
   body:JSON.stringify({version:target.version,reviewFingerprint:fingerprint})
  });
  if(!response.ok)throw Error(String(response.status));
  if(response.headers.get('Content-Type')!=='application/pdf')throw Error('invalid PDF response');
  const url=URL.createObjectURL(await response.blob()),link=document.createElement('a');
  link.href=url;link.download='invoice-preview-'+locale+'.pdf';
  document.body.append(link);link.click();link.remove();
  setTimeout(()=>URL.revokeObjectURL(url),30_000);
 }
 async function issueLive(target:{id:string;version:number},fingerprint:string,recipientRoute:'PRIVATE_BUSINESS_CONFIRMED',paymentMethod:'BANK_TRANSFER'){
  const token=await csrf();
  const result=await api<{number:string;issuedOn:string}>('/booked-invoices/'+target.id+'/issue',{method:'POST',
    headers:{'Content-Type':'application/json',[token.headerName]:token.token},
    body:JSON.stringify({version:target.version,reviewFingerprint:fingerprint,acknowledged:true,language:locale,recipientRoute,paymentMethod})});
  if(!result.number)throw Error('Missing invoice number');
  setDraft(previous=>previous?.id===target.id?{...previous,officialIssued:true}:previous);
  setReadiness(null);setPreview(false);
  setRows(previous=>previous.map(row=>row.id===target.id?{...row,official_reference:result.number}:row));
  return result.number;
 }
 const customers=partners.filter(p=>p.country==='SI'&&p.kind!=='SUPPLIER'&&(p.active||p.id===draft?.partnerId));
 function move(i:number,by:number){if(!draft)return;const next=[...draft.lines];[next[i],next[i+by]]=[next[i+by],next[i]];change({lines:next})}
 const numeric=(text:string,value:string,set:(v:string)=>void,maxDecimals:number,min=0,max?:number)=><label>{text}<input type="number" required min={min} max={max} step={10**-maxDecimals} value={value} onChange={e=>set(e.target.value)}/></label>;
 const quotePdf=quote&&draft&&draft.version>0&&!dirty?base+path+'/'+draft.id+'/pdf?version='+draft.version+'&locale='+locale:null;
 const ui=designLabels[locale], formId=sectionId+'-editor';
 const editable=!!(draft&&canWrite&&!draft.testIssuance?.test_number&&!draft.convertedDraftId&&!draft.officialIssued);
 const currentRuns=history??draft?.runs??[];
 const buyer=draft&&(snapshot?.buyer.name??(quote&&!dirty?draft.savedBuyerName:null)??partners.find(p=>p.id===draft.partnerId)?.name);
 const g=guides[locale],activeServices=products.filter(p=>p.active);
 const focusBuyer=()=>requestAnimationFrame(()=>document.getElementById(sectionId+'-buyer')?.focus());
 const startNew=async()=>{if(await canReplace()){
  clearInvoiceLink();const initial={...blank(),...(invoice?{pricesIncludeVat:true}:{})};replace(recurring?{...initial,dueDate:'',title:'',active:false,intervalMonths:1}:quote?{...initial,dueDate:dueDate(initial.invoiceDate,30)}:initial);
  if(invoice){if(stage==='TEST'||stage==='ISSUED')switchStageForNewDraft();setSearchText('');setSearch('');focusBuyer();}
 }};
 function chooseService(id:string){
  const p=activeServices.find(x=>x.id===id);
  if(!p||!draft)return;
  const next={...line(),productId:p.id,description:(p.name+(p.description?'\n'+p.description:'')).slice(0,10000),
   unit:units.find(u=>u.id===p.unit_id)?.symbol??'',price:tidy(p.price_text),discount:tidy(p.discount_text),
   vatRateCode:invoice&&draft.pricesIncludeVat?rateFor(p.vat_rate_code):null};
  change({lines:draft.lines.length===1&&emptyLine(draft.lines[0])?[next]:[...draft.lines,next]});
 }
 function beginIssue(){
  if(!draft||busy)return;
  if(draft.version>0&&!dirty){void openOfficialPreview(true);return;}
  const form=document.getElementById(formId) as HTMLFormElement|null;
  if(form?.reportValidity()){issueAfterSave.current=true;form.requestSubmit();}
 }
 function showDraftPdf(){
  if(!draft||busy)return;
  if(draft.version>0&&!dirty){void viewPdf(draft.id,draft.version);return;}
  const form=document.getElementById(formId) as HTMLFormElement|null;
  if(form?.reportValidity()){pdfAfterSave.current=true;form.requestSubmit();}
 }
 const viewingInvoice=invoice&&!!draft;
 function worklistCells(r:ListRow){
  const issued=!!r.official_reference,test=!!r.test_number;
  return <><span className="invoice-cell-number">{r.official_reference??r.test_number??hub.noNumber}</span>
    <strong className="invoice-cell-customer">{r.partner_name}</strong>
    <time className="invoice-cell-date" dateTime={r.invoice_date}>{shortDate(r.invoice_date,locale)}</time>
    <strong className="invoice-cell-amount">{money(r.total,locale)}</strong>
    <span className={'invoice-status-chip '+(issued?'issued':test?'test':'draft')}>{issued?hub.issued:test?hub.test:hub.draft}</span></>;
 }
 const newButton=canWrite&&<button className="primary-button" type="button" disabled={busy} onClick={startNew}><Icon name="plus"/>{invoice?hub.create:t.new}</button>;
 return <section id={sectionId} className="sales-workspace" aria-labelledby={sectionId+'-heading'}>
  <header className={'sales-hero'+(viewingInvoice?' invoice-editor-hero':'')}>
   <div>{viewingInvoice?<button id="invoice-back-to-list" type="button" className="secondary-button" disabled={busy} onClick={backToInvoices}>{hub.back}</button>:<span className="eyebrow">{recurring?(locale==='sl'?'PONAVLJANJE':'RECURRING'):ui.sales}</span>}
    <h1 id={sectionId+'-heading'} tabIndex={invoice||recurring?-1:undefined}>{viewingInvoice?(draft!.testIssuance?.test_number??(draft!.version?hub.editDraft:hub.newDraft)):invoice?hub.title:t.title}</h1>
    {!viewingInvoice&&<p>{quote?(locale==='sl'?'Pripravi ponudbo, izvozi PDF in po potrebi ustvari osnutek računa.':'Prepare a quote, export a PDF and create an invoice draft when needed.'):invoice?hub.listIntro:t.notice}</p>}</div>
   {!viewingInvoice&&newButton}
  </header>
  {invoice&&!viewingInvoice&&<div className="invoice-list-toolbar">
   <div className="invoice-stage-filters" role="group" aria-label={actions.filters}>{invoiceStages.map(key=><button
    key={key} type="button" className="secondary-button" aria-pressed={stage===key} data-invoice-stage={key}
    onClick={()=>pickStage(key)} disabled={busy}>{actions[key]}</button>)}</div>
   <details className="invoice-extra-views"><summary>{hub.more}</summary>
    <button type="button" className="secondary-button" data-invoice-stage="TEST" aria-pressed={stage==='TEST'} onClick={()=>pickStage('TEST')} disabled={busy}>{actions.TEST}</button>
   </details>
   <label className="invoice-search"><span className="sr-only">{hub.search}</span><input id="invoice-search" type="search" value={searchText} placeholder={hub.search}
    maxLength={120} onChange={e=>setSearchText(e.target.value)}/></label>
  </div>}
  {invoice&&!viewingInvoice&&stage==='TEST'&&<p className="feedback" role="status">{hub.testNote}</p>}
  {recurring&&contractNotice&&<p className={contractNotice==='blocked'?'feedback error':'feedback success'}
   role={contractNotice==='blocked'?'alert':'status'}>{ca[contractNotice]}</p>}
  {workMessage&&<p className={workMessage==='deleteConflict'?'feedback error':'feedback success'} role={workMessage==='deleteConflict'?'alert':'status'}>{actions[workMessage]}</p>}
  {notice&&<p className={notice==='saved'?'feedback success':'feedback error'} role={notice==='saved'?'status':'alert'}>{notice==='notConvertible'?qt.notConvertible:t[notice]}</p>}
  <div hidden={viewingInvoice}>
  {loading?<p className="loading" role="status">{t.loading}</p>:rows.length>0&&<div className={'saved-documents'+(invoice?' invoice-worklist':'')}>
   {invoice?<div className="invoice-table-head" aria-hidden="true"><div><span>{hub.reference}</span><span>{hub.customer}</span><span>{hub.date}</span><span>{hub.amount}</span><span>{hub.status}</span></div><span>{hub.actions}</span></div>:<h2>{ui.documents}</h2>}<ul className="document-list">{rows.map(r=><li key={r.id}>
    {invoice&&r.official_reference?<a className="document-row" data-document-id={r.id} href={'#booked-invoice/'+r.id}>
     {worklistCells(r)}
    </a>:<button className={draft?.id===r.id?'document-row selected':'document-row'} aria-pressed={draft?.id===r.id} data-document-id={r.id} type="button" disabled={busy} onClick={()=>void open(r.id)}>
     {invoice?worklistCells(r):<>
     <span className="document-icon"><Icon name={recurring?'contract':quote?'quote':'invoice'} size={19}/></span>
     <span className="document-identity"><strong>{recurring?r.title:r.partner_name}</strong><small>{recurring?r.partner_name+' · ':''}{r.test_number&&r.test_number+' · '}<time dateTime={r.invoice_date}>{shortDate(r.invoice_date,locale)}</time></small></span>
     <span className="document-value"><strong>{money(r.total,locale)}</strong><small>{recurring?(!r.active?ct.pausedTag:!r.next_due_on||r.due_date&&r.next_due_on>r.due_date?ct.endedTag:ct.activeTag):r.converted_draft_id?qt.convertedBadge:r.test_number?t.issued:ui.stored}</small></span>
     <Icon name="arrow" size={16}/></>}
    </button>}
    {recurring&&canWrite&&<div className="invoice-row-tools">
     {!r.has_runs&&<button type="button" data-delete-contract disabled={busy||dirty} onClick={()=>void manageContract(r.id,r.version,true)}>{ca.remove}</button>}
     {r.active&&<button type="button" data-stop-contract disabled={busy||dirty} onClick={()=>void manageContract(r.id,r.version,false)}>{ca.pause}</button>}
    </div>}
    {invoice&&<div className="invoice-row-tools">
     {r.official_reference&&canWrite&&<a href={'#credits/'+r.id}>{actions.correction}</a>}
     {!r.official_reference&&r.test_number&&<button type="button" disabled={busy} onClick={()=>void viewPdf(r.id,r.version,true)}>{actions.peek}</button>}
     {!r.official_reference&&!r.test_number&&canWrite&&<>
      <button type="button" data-edit-draft disabled={busy} onClick={()=>void open(r.id)}>{actions.edit}</button>
      <button type="button" data-delete-draft disabled={busy} onClick={()=>void deleteDraft(r.id,r.version)}>{actions.remove}</button>
     </>}
    </div>}
   </li>)}</ul>
   {(page>0||rows.length===25)&&<div className="document-pagination">{page>0&&<button className="secondary-button" type="button" disabled={loading} onClick={()=>setPage(page-1)}>{t.previous}</button>} {rows.length===25&&<button className="secondary-button" type="button" disabled={loading} onClick={()=>setPage(page+1)}>{t.next}</button>}</div>}
  </div>}
  {!loading&&!rows.length&&page>0&&<div className="document-pagination">
   <button className="secondary-button" type="button" onClick={()=>setPage(page-1)}>{t.previous}</button>
  </div>}
  {!draft&&!loading&&<div className="document-empty">
   <span className="empty-icon"><Icon name={recurring?'contract':quote?'quote':'invoice'} size={28}/></span>
   <div><h2>{!rows.length?(recurring?ct.empty:quote?ui.quoteEmpty:search?hub.noMatches:stage==='ISSUED'?actions.emptyIssued:stage==='TEST'?actions.emptyTest:stage==='DRAFT'?actions.emptyDraft:ui.empty):ui.empty}</h2>{!rows.length&&recurring&&<p>{ct.emptyHint}</p>}{quote&&!rows.length&&<p>{ui.quoteEmptyHint}</p>}</div>
  </div>}
  </div>
  {invoice&&draft&&<section className="invoice-actionbar" aria-label={hub.actions}>
   <div className="invoice-action-main">{editable&&<>
    <button className="secondary-button" type="submit" form={formId} disabled={busy}>{busy?ui.working:t.save}</button>
    <button id="invoice-view-draft-pdf" className="secondary-button" type="button" disabled={busy} onClick={showDraftPdf}>{actions.peek}</button>
    {canIssueReviewed&&<button id="invoice-issue" className="primary-button" type="button" ref={acceptanceTrigger} disabled={busy} onClick={beginIssue} aria-haspopup="dialog">{hub.issue}</button>}
   </>}
   {draft.testIssuance?.test_number&&<button className="secondary-button" type="button" disabled={busy} onClick={()=>void viewPdf(draft.id,draft.version,true)}>{actions.peek}</button>}
   </div>
   {draft.version>0&&!dirty&&!draft.testIssuance?.test_number&&<a className="secondary-button invoice-guide-action" download
    href={base+'/invoice-drafts/'+draft.id+'/draft-pdf?version='+draft.version+'&locale='+locale}>{locale==='sl'?'Prenesi PDF osnutka':'Download draft PDF'}</a>}
   {draft.testIssuance?.test_number&&<a className="secondary-button invoice-guide-action" ref={downloadTrigger} download href={base+'/invoice-drafts/'+draft.id+'/test-issuance/pdf?locale='+locale}>{locale==='sl'?'Prenesi PDF':'Download PDF'}</a>}
   <small className="invoice-pdf-state">{draft.testIssuance?.test_number?hub.testNote:hub.previewNote}</small>
   {readiness&&<div className="paper-card feedback" role="status" id={sectionId+'-readiness'} tabIndex={-1}>
    <p><strong>{readiness.dataComplete&&!readiness.activationBlocks.some(code=>code.startsWith('VAT_STATUS_'))?t.checkReady:t.checkIssues}</strong></p>
    {readiness.errors.length>0&&<ul>{readiness.errors.map(code=><li key={code}>
     {code==='SERVICE_DATE'&&draft.serviceDate>today()
      ? (locale==='sl'?'Obdobje storitve se konča '+shortDate(draft.serviceDate,locale)+'. Osnutek lahko shraniš zdaj in račun pregledaš za izdajo ob zaključku storitve.'
        :'The service period ends on '+shortDate(draft.serviceDate,locale)+'. You can save the draft now and review it for issuance when the service ends.')
      :readinessLabels[locale][code]??code}
     {code==='SERVICE_DATE'&&editable&&<> <button className="secondary-button" type="button" onClick={()=>document.getElementById(draft.servicePreset==='day'?'invoice-service-date':'invoice-service-to')?.focus()}>{locale==='sl'?'Odpri datum storitve':'Go to service date'}</button></>}
    </li>)}</ul>}
    {readiness.errors.some(code=>code.startsWith('SELLER_'))&&<p><a href="#company-profile">{locale==='sl'?'Odpri podatke podjetja':'Open company details'}</a></p>}
    {readiness.errors.some(code=>code.startsWith('BUYER_'))&&<p><a href="#partners">{locale==='sl'?'Odpri partnerje':'Open partners'}</a></p>}
    {readiness.activationBlocks.some(code=>code.startsWith('VAT_STATUS_'))&&<p>
     {readiness.activationBlocks.includes('VAT_STATUS_UNVERIFIED')&&t.checkVat}
     {readiness.activationBlocks.includes('VAT_STATUS_UNSUPPORTED')&&t.checkVatOther}
     {readiness.activationBlocks.includes('VAT_STATUS_OUTSIDE_PERIOD')&&t.checkVatDates}
     {readiness.activationBlocks.includes('VAT_STATUS_EXEMPT_CONFLICT')&&(locale==='sl'
      ?'Shranjena oprostitev se ne ujema z evidenco FURS. Pred izdajo preveri podatke izdajatelja.'
      :'The saved exemption conflicts with FURS evidence. Check the issuer details before issuing.')}
     {readiness.activationBlocks.includes('VAT_STATUS_STANDARD_EVIDENCE')&&(locale==='sl'
      ?'FURS za izdajatelja še ni potrdil redne identifikacije za DDV. Preveri podatke podjetja.'
      :'FURS has not confirmed full VAT registration for this issuer. Check the company details.')}
     {readiness.activationBlocks.includes('VAT_STATUS_LINE_RATE_MISSING')&&(locale==='sl'
      ?'Izberi stopnjo DDV na označenih postavkah ali jo shrani pri storitvi.'
      :'Pick the VAT rate for the affected lines or save it on the service.')}
     {readiness.activationBlocks.includes('VAT_STATUS_LINE_RATE_MISSING')
      ?<> <button className="secondary-button" type="button" onClick={()=>document.querySelector<HTMLSelectElement>('[data-invoice-line-vat]:has(option[value=""]:checked)')?.focus()}>{v.rate}</button></>
      :<> <button className="secondary-button" type="button" onClick={()=>{const settings=document.getElementById(sectionId)?.querySelector<HTMLDetailsElement>('[data-invoice-settings]');
        if(settings){settings.open=true;settings.querySelector('summary')?.focus()}}}>{locale==='sl'?'Podatki DDV izdajatelja':'Issuer VAT details'}</button></>}
    </p>}
   </div>}
  </section>}
  {draft&&<div className="document-workbench">
   <div className="document-editor">
    {copyState&&<div className="feedback" role="status" id="invoice-copy-status">
     <p>{copyLabels[locale].copied}</p>{copyState==='choose'&&<p>{copyLabels[locale].customer}</p>}
    </div>}
    {editable&&<form id={formId} onSubmit={save} className="invoice-form"><fieldset disabled={busy} className="document-fields">
     <div className="paper-card"><header className="paper-heading"><div><h2>{recurring?ct.details:quote?ui.quoteDetails:ui.details}</h2><p>{recurring?ct.shortHint:quote?ui.draftHint:ui.detailsHint}</p></div><span className="pill">{draft.version===0||dirty?ui.unsaved:ui.stored}</span></header>
      <div className={recurring?'document-details contract-fields':'document-details'}>
       {recurring&&<label>{ct.label}<input required maxLength={160} value={draft.title??''} onChange={e=>change({title:e.target.value})}/></label>}
       <label>{t.partner}<select id={sectionId+'-buyer'} required value={draft.partnerId} onChange={e=>{const p=customers.find(q=>q.id===e.target.value);change({partnerId:e.target.value,dueDate:invoice&&p?dueDate(draft.invoiceDate,p.payment_days):draft.dueDate})}}><option value="">{t.choose}</option>{customers.map(p=><option value={p.id} key={p.id}>{p.name}</option>)}</select></label>
       <label>{t.date}<span className="date-control"><span aria-hidden="true">{shortDate(draft.invoiceDate,locale)}</span><input lang={locale==='sl'?'sl-SI':'en-GB'} type="date" required min="1900-01-01" max="9999-12-31" value={draft.invoiceDate} onChange={e=>{const date=e.target.value;if(date&&/^\d{4}-\d{2}-\d{2}$/.test(date))change({invoiceDate:date,dueDate:recurring?draft.dueDate:quote?(draft.dueDate>=date?draft.dueDate:dueDate(date,30)):dueDate(date,customers.find(p=>p.id===draft.partnerId)?.payment_days??0)})}}/></span></label>
       <label>{t.due}<span className="date-control"><span aria-hidden="true">{shortDate(draft.dueDate,locale)}</span><input lang={locale==='sl'?'sl-SI':'en-GB'} type="date" required={!recurring} min={draft.invoiceDate} max="9999-12-31" value={draft.dueDate} onChange={e=>change({dueDate:e.target.value})}/></span></label>
       {invoice&&<><label>{servicePeriods[locale].title}<select id="invoice-service-period" value={draft.servicePreset} onChange={e=>{
        const preset=e.target.value as ServicePreset;
        if(preset==='day'){change({servicePreset:preset,serviceStartDate:'',serviceDate:draft.serviceDate<=draft.invoiceDate?draft.serviceDate:''});return;}
        const anchor=today(), end=draft.serviceDate||draft.invoiceDate||anchor;
        const [from,to]=preset==='custom'?[draft.serviceStartDate||end,end]:calendarRange(preset,anchor);
        change({servicePreset:preset,serviceStartDate:from,serviceDate:to});
       }}>{servicePresets.map(key=><option key={key} value={key}>{servicePeriods[locale][key]}</option>)}</select></label>
       {draft.servicePreset==='day'?<label>{t.serviceDate}<span className="date-control"><span aria-hidden="true">{shortDate(draft.serviceDate,locale)}</span><input lang={locale==='sl'?'sl-SI':'en-GB'} type="date" id="invoice-service-date" min="1900-01-01" max={draft.invoiceDate} value={draft.serviceDate} onChange={e=>change({serviceDate:e.target.value})}/></span></label>:<>
        <label>{servicePeriods[locale].from}<span className="date-control"><span aria-hidden="true">{shortDate(draft.serviceStartDate,locale)}</span><input lang={locale==='sl'?'sl-SI':'en-GB'} id="invoice-service-from" type="date" required min="1900-01-01" max={draft.serviceDate||'9999-12-31'} value={draft.serviceStartDate} onChange={e=>change({servicePreset:'custom',serviceStartDate:e.target.value})}/></span></label>
        <label>{servicePeriods[locale].to}<span className="date-control"><span aria-hidden="true">{shortDate(draft.serviceDate,locale)}</span><input lang={locale==='sl'?'sl-SI':'en-GB'} id="invoice-service-to" type="date" required min={draft.serviceStartDate||'1900-01-01'} max="9999-12-31" value={draft.serviceDate} onChange={e=>change({servicePreset:'custom',serviceDate:e.target.value})}/></span></label>
        {draft.serviceDate>draft.invoiceDate&&<p role="status">{servicePeriods[locale].planned}</p>}
       </>}</>}
       {recurring&&<><label>{ct.schedule}<select value={draft.intervalMonths??1} onChange={e=>change({intervalMonths:Number(e.target.value)})}><option value={1}>{ct.monthly}</option><option value={3}>{ct.quarterly}</option><option value={6}>{ct.semiannual}</option><option value={12}>{ct.annually}</option></select></label>
        <label className="contract-toggle"><input type="checkbox" checked={!!draft.active} onChange={e=>change({active:e.target.checked})}/>{ct.active}</label><small className="contract-hint">{ct.finishHint}</small></>}
      </div>
     </div>
     <div className="paper-card document-items"><header className="paper-heading"><div><h2>{ui.items}<span className="count-pill">{draft.lines.length}</span></h2><p>{invoice&&draft.pricesIncludeVat?v.explain:ui.lineHint}</p></div></header>
      {invoice&&draft.domesticStandardVat&&!draft.pricesIncludeVat&&<p className="feedback">{v.old}</p>}
      {invoice&&<div className="line-add guided-line-picker">
       {activeServices.length>0&&<label>{g.linePick}<select id={sectionId+'-service'} value="" onChange={e=>chooseService(e.target.value)}>
        <option value="">{g.linePick}</option>{activeServices.map(p=><option key={p.id} value={p.id}>{p.name} · {money(tidy(p.price_text),locale)}</option>)}</select></label>}
       {activeServices.length===0&&<p>{g.noService} <a href="#catalog">{g.manage}</a></p>}
      </div>}
      <div className="line-list">{draft.lines.map((l,i)=>{const update=(p:Partial<Line>)=>change({lines:draft.lines.map((x,j)=>j===i?{...x,...p}:x)});return <fieldset key={l.key} className="line-card">
       <legend className="sr-only">{ui.items} {i+1}</legend>
       <div className="line-meta"><span className="line-number">{String(i+1).padStart(2,'0')}</span><span className="line-source">{l.productId?ui.catalogTag:ui.manualTag}</span><strong>{money(lineAmount(l),locale)}</strong>
        <div className="line-actions">
         <button className="icon-button" type="button" aria-label={t.up} title={t.up} disabled={i===0} onClick={()=>move(i,-1)}><Icon name="up" size={17}/></button>
         <button className="icon-button" type="button" aria-label={t.down} title={t.down} disabled={i===draft.lines.length-1} onClick={()=>move(i,1)}><Icon name="down" size={17}/></button>
         <button className="icon-button delete" type="button" aria-label={t.remove} title={t.remove} disabled={draft.lines.length===1} onClick={()=>change({lines:draft.lines.filter((_,j)=>j!==i)})}><Icon name="remove" size={16}/></button>
        </div>
       </div>
       <label className="line-description"><span>{t.description}</span><textarea rows={2} required maxLength={10000} value={l.description} onChange={e=>update({description:e.target.value})}/></label>
       <div className="line-grid">
        {numeric(t.quantity,l.quantity,quantity=>update({quantity}),4,0.0001,99999999.9999)}
        <label>{t.unit}<input required maxLength={20} value={l.unit} onChange={e=>update({unit:e.target.value})}/></label>
        {numeric(invoice&&draft.pricesIncludeVat?v.grossUnit:invoice&&draft.domesticStandardVat?v.netUnit:t.price,l.price,price=>update({price}),4,0,999999999999.9999)}
        {invoice&&draft.pricesIncludeVat&&(vatRates.issuerVatMode==='EXEMPT'
         ?<p className="line-vat-note">{v.exempt}</p>
         :vatRates.rates.length>0&&<label>{v.rate}<select data-invoice-line-vat value={l.vatRateCode??''} onChange={e=>update({vatRateCode:(e.target.value||null) as VatRateCode|null})}>
           <option value="">{v.unspecified}</option>{vatRates.rates.filter(r=>r.code!=='SMALL_BUSINESS_EXEMPT').map(r=><option key={r.code} value={r.code}>{vatLabel(r.code,locale)}</option>)}
          </select></label>)}
        {numeric(t.discount,l.discount,discount=>update({discount}),2,0,100)}
       </div>
      </fieldset>})}</div>
      <div className="line-add">
       <button className="secondary-button" type="button" onClick={()=>change({lines:[...draft.lines,line()]})}><Icon name="plus" size={17}/>{t.manual}</button>
       {!invoice&&<label><span className="sr-only">{t.catalog}</span><select value="" onChange={e=>chooseService(e.target.value)}><option value="">{ui.selectCatalog}</option>{activeServices.map(p=><option key={p.id} value={p.id}>{p.code} · {p.name}</option>)}</select></label>}
      </div>
     </div>
     <details className="paper-card document-notes" open={!!draft.notes||tidy(draft.documentDiscount)!=='0'||undefined}><summary>{g.optional}</summary>
      {numeric(t.grandDiscount,draft.documentDiscount,documentDiscount=>change({documentDiscount}),2,0,100)}
      <label>{t.notes}<textarea rows={3} maxLength={10000} value={draft.notes} onChange={e=>change({notes:e.target.value})}/></label>
     </details>
    </fieldset></form>}
    {recurring&&((draft.runs?.length??0)>0||historyPage>0)&&<div className="paper-card contract-history"><header className="paper-heading"><h2>{ct.history}</h2></header>
     <ul className="contract-runs">{currentRuns.map(run=><li key={run.periodOn}><span>{ct.period}: <strong>{shortDate(run.periodOn,locale)}</strong></span>{run.draftId?<a href={'#invoice-drafts/'+run.draftId}>{ct.openDraft} <Icon name="arrow" size={16}/></a>:<span>{ca.skipped}</span>}</li>)}</ul>
     {(historyPage>0||currentRuns.length===25)&&<div className="document-pagination">{historyPage>0&&<button className="secondary-button" type="button" disabled={busy} onClick={()=>void viewHistory(historyPage-1)}>{t.previous}</button>}
      {currentRuns.length===25&&<button className="secondary-button" type="button" disabled={busy} onClick={()=>void viewHistory(historyPage+1)}>{t.next}</button>}</div>}
    </div>}
    {draft.testIssuance?.test_number&&<div className="paper-card issued-status"><p><strong>{t.issued}</strong></p><p>{draft.testIssuance.test_number} · {shortDate(draft.testIssuance.issued_on??'',locale)}</p></div>}
    {draft.convertedDraftId&&<div className="paper-card issued-status" role="status"><Icon name="check"/><p>{qt.converted} <a href={'#invoice-drafts/'+draft.convertedDraftId}>{qt.openDraft}</a></p></div>}
    {preview&&<div className="paper-card invoice-preview" id={sectionId+'-preview'} tabIndex={-1}><header className="paper-heading"><h2>{t.preview}</h2><Icon name="preview"/></header>
     {snapshot&&<p>{t.issuer}: <strong>{snapshot.seller.name}</strong></p>}
     <div className="preview-meta"><strong>{buyer??t.choose}</strong><span>{shortDate(snapshot?.draftDate??draft.invoiceDate,locale)} → {shortDate(snapshot?.dueDate??draft.dueDate,locale)}</span></div>
     {(snapshot?snapshot.serviceDate:draft.serviceDate)&&<p>{(snapshot?snapshot.serviceStartDate:draft.serviceStartDate)
      ?servicePeriods[locale].period+': '+shortDate((snapshot?snapshot.serviceStartDate:draft.serviceStartDate)??'',locale)+' – '
      :t.serviceDate+': '}{shortDate((snapshot?snapshot.serviceDate:draft.serviceDate)??'',locale)}</p>}
     <ol className="preview-lines">{(snapshot?.lines??draft.lines).map((l,i)=><li key={i}><strong>{l.description}</strong><span>{tidy(l.quantity)} {l.unit} × {tidy(l.price)} EUR · {tidy(l.discount)} %</span></li>)}</ol>
     <div className="preview-total"><span>{t.grandDiscount}: {tidy(snapshot?.documentDiscount??draft.documentDiscount)} %</span><strong>{money(snapshot?.total??total(draft),locale)}</strong></div>
     {(snapshot?.notes??draft.notes)&&<p className="preview-note">{snapshot?.notes??draft.notes}</p>}
    </div>}
   </div>
   <div className="document-rail">
    <div className="total-summary" aria-live="polite">
     <span className="eyebrow">{recurring?ct.perPeriod:quote?ui.summary:draft.pricesIncludeVat&&!snapshot?v.gross:draft.domesticStandardVat&&!snapshot?(locale==='sl'?'Skupaj brez DDV (EUR)':'Total excluding VAT (EUR)'):t.total}</span>
     <strong className="summary-money">{money(snapshot?.total??total(draft),locale)}</strong>
     <dl><div><dt>{t.partner}</dt><dd>{buyer??'–'}</dd></div><div><dt>{recurring?ct.nextDue:t.due}</dt><dd>{recurring?(!draft.active?ct.pausedTag:!draft.nextDueOn||draft.dueDate&&draft.nextDueOn>draft.dueDate?ct.endedTag:shortDate(draft.nextDueOn,locale)):shortDate(snapshot?.dueDate??draft.dueDate,locale)}</dd></div><div><dt>{ui.itemCount}</dt><dd>{(snapshot?.lines??draft.lines).length}</dd></div></dl>
    </div>
    <div className="document-actions">
     {editable&&!invoice&&<button className="primary-button" type="submit" form={formId} disabled={busy}><Icon name="check"/>{busy?ui.working:t.save}</button>}
     {(!invoice||!editable)&&<button className="secondary-button" type="button" aria-expanded={preview} onClick={()=>setPreview(!preview)}><Icon name="preview"/>{t.preview}</button>}
     {invoice&&canWrite&&draft.version>0&&<button id="invoice-copy-draft" className="secondary-button" type="button"
      disabled={busy||dirty||!!(draft.testIssuance?.test_number&&!snapshot)} onClick={()=>void copyInvoice()}>
      <Icon name="invoice"/>{copyLabels[locale].action}
     </button>}
     {invoice&&canWrite&&draft.testIssuance?.test_number&&<button id="invoice-correct-test" className="secondary-button" type="button"
       disabled={busy||!snapshot} onClick={()=>void copyInvoice(true)}>{actions.correction}</button>}
     {quotePdf&&<div className="quote-pdf-actions">
      <a href={quotePdf} target="_blank" rel="noopener"><Icon name="preview" size={17}/>{qt.pdfPreview}</a>
      <a href={quotePdf+'&download=true'} download><Icon name="download" size={17}/>{qt.pdfDownload}</a>
     </div>}
     {quote&&editable&&draft.version>0&&!dirty&&<button className="secondary-button convert-action" type="button" disabled={busy} onClick={()=>void convertQuote()}><Icon name="arrow"/>{qt.convert}</button>}
     {recurring&&editable&&draft.version>0&&!dirty&&<button className="secondary-button convert-action" type="button" disabled={busy} onClick={()=>void generateRecurring()}><Icon name="arrow"/>{ct.run}</button>}
     {runResult&&<p className="contract-run-status" role="status">{runResult.outcome==='GENERATED'?ct.generated+': '+runResult.created.length:
      runResult.outcome==='PAUSED'?ct.paused:runResult.outcome==='NOT_DUE'?ct.notDue:runResult.outcome==='ENDED'?ct.ended:ct.ineligible}
      {runResult.remainingDue&&<small>{ct.remaining}</small>}</p>}
     {recurring&&editable&&draft.version>0&&!dirty&&<>
      {draft.runs?.length?<small>{ca.keep}</small>:<button className="secondary-button" type="button" disabled={busy}
       onClick={()=>void manageContract(draft.id,draft.version,true)}>{ca.remove}</button>}
      {draft.active&&<button className="secondary-button" type="button" disabled={busy}
       onClick={()=>void manageContract(draft.id,draft.version,false)}>{ca.pause}</button>}
     </>}
     {invoice&&!draft.pricesIncludeVat&&editable&&draft.version>0&&!dirty&&<details className="catalog-option-panel"><summary>{g.reviewTools}</summary>
      <div><button className="secondary-button" type="button" disabled={busy} onClick={()=>void checkReadiness()}>{t.check}</button>
      <button id="invoice-final-review" className="secondary-button" ref={officialTrigger} type="button" aria-haspopup="dialog" disabled={busy} onClick={()=>void openOfficialPreview()}>{locale==='sl'?'Končni predogled':'Final review'}</button></div>
     </details>}
     <small>{ui.footerHint}</small>
    </div>
   </div>
  </div>}
  {invoice&&readiness?.activationBlocks.some(code=>code.startsWith('VAT_STATUS_')&&code!=='VAT_STATUS_LINE_RATE_MISSING')&&<details className="catalog-option-panel" data-invoice-settings><summary>{locale==='sl'?'Podatki DDV izdajatelja':'Issuer VAT details'}</summary><div className="vat-card"><InvoiceVatSettings base={base} locale={locale} canWrite={canWrite} issuerRevision={issuerRevision} onSaved={()=>{setReadiness(null);setOfficial(null);reloadVatRates(n=>n+1)}}/></div></details>}
  {invoice&&canIssue&&snapshot&&draft&&<InvoiceDelivery key={draft.id} base={base} id={draft.id} locale={locale} canWrite={canWrite}/>}
  {pdfDocument&&<dialog ref={pdfDialog} className="invoice-pdf-dialog" onClose={()=>setPdfDocument(null)} aria-labelledby="invoice-pdf-title">
   <header><h2 id="invoice-pdf-title">{pdfDocument.test?actions.peekTest:actions.peekDraft}</h2>
   <div><a href={pdfDocument.url} download={pdfDocument.filename}>{locale==='sl'?'Prenesi PDF':'Download PDF'}</a><a href={pdfDocument.url} target="_blank" rel="noopener">{actions.openTab}</a><button type="button" className="secondary-button" onClick={()=>pdfDialog.current?.close()}>{actions.close}</button></div></header>
   <iframe src={pdfDocument.url} title={pdfDocument.test?actions.peekTest:actions.peekDraft}/>
  </dialog>}
  {official&&<OfficialInvoicePreview data={official.data} locale={locale} onRefresh={()=>fetchOfficialPreview(official.id,official.version)} onRehearse={canIssue&&!official.issue?hash=>rehearseReview(official,hash):undefined} onSamplePdf={canIssue&&!official.issue?hash=>downloadReviewSample(official,hash):undefined} onIssue={canIssueReviewed&&official.issue?(hash,route,payment)=>issueLive(official,hash,route,payment):undefined} pdfHref={official.issue?base+'/booked-invoices/'+official.id+'/pdf':undefined} onClose={()=>{setOfficial(null);if(draft?.officialIssued){location.hash='#booked-invoice/'+official.id;return;}requestAnimationFrame(()=>{if(official.issue)acceptanceTrigger.current?.focus();else officialTrigger.current?.focus()})}}/>}
 </section>;
}
