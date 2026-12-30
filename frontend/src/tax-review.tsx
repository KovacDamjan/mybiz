import {useConfirm} from './confirmation-dialog';
import {useEffect,useImperativeHandle,useRef,useState,type FormEvent,type Ref} from 'react';
import {csrf} from './auth';
import {Icon} from './icons';
import {FilingArchive} from './filing-archive';
import {AnnualDisclosure,disclosureReady,normalizeDisclosure,type Disclosure} from './annual-disclosure';
import {RevenueEvidence,evidenceWireTotal,itemFromInvoice,type RevenueItem,type Source} from './revenue-evidence';
import {type Locale} from './i18n';
import {openTaxPrint,type TaxPrintSection} from './tax-review-print';

type Regime='UNCONFIRMED'|'NORMIRANI'|'OTHER';
type Insurance='UNCONFIRMED'|'PART_TIME'|'OTHER_OR_CHANGED';
type Status='DRAFT'|'INPUTS_REVIEWED';
type AdvanceEvidence={periodStart:string|null;periodEnd:string|null;source:string};
type InitialAdvanceEstimate={amount:string|null;source:string};
type DirectionalAdjustment={decreases:string|null;increases:string|null;source:string};
type Inputs={schemaVersion:1;periodStart:string|null;periodEnd:string|null;regime:Regime;insurance:Insurance;
 accountingRevenue:string|null;revenueSource:string;adjustment:string|null;adjustmentSource:string;advancesAssessed:string|null;
 advancesPaid:string|null;contributionsRecorded:string|null;reconciliationSource:string;revenueItems?:RevenueItem[];disclosure?:Disclosure|null;directionalAdjustment?:DirectionalAdjustment|null;advanceEvidence?:AdvanceEvidence|null;initialAdvanceEstimate?:InitialAdvanceEstimate|null};
type Review={year:number;revision:number;status:Status;inputs:Inputs;reviewBlockers:string[];filingAvailable:boolean;recordedAt:string|null;calendarStart?:string|null};
type History={items:{revision:number;status:Status;recordedAt:string}[];nextBefore:number|null};
const copies={
 sl:{title:'Letni obračun FURS',eyebrow:'DDD-DDD / DOHDEJ',intro:'Zberi in preveri podatke za letni davčni obračun, ločeno od poslovnega pregleda.',
 archiveLink:'Odpri arhiv oddaj',year:'Davčno leto',show:'Prikaži leto',yearError:'Vnesi štirimestno leto med 1900 in 9998.',period:'Obdobje in status',start:'Od',end:'Do',regime:'Način ugotavljanja davčne osnove',insurance:'Status zavarovanja za obdobje',
 unknown:'Še ni potrjeno',norm:'Dejanski prihodki in normirani odhodki',other:'Drugačen način',part:'Popoldanski s.p.',otherInsurance:'Drugačen ali spremenjen status',
 revenue:'Prihodki in uskladitve',revenueAmount:'Potrjeni prihodki po računovodskih pravilih (EUR)',revenueSource:'Vir zneska prihodkov',adjustment:'Neto uskladitev iz prejšnjega vnosa (EUR)',
 adjustmentHelp:'Starejši neto vnos se ne pretvori samodejno v povečanja ali zmanjšanja.',adjustmentSource:'Pojasnilo in vir uskladitve',
 refNote:'MyBiz predizpolni prihodke iz izdanih računov brez DDV, tudi če še niso plačani. Plačila so ločeno v letnem poslovnem pregledu.',invoiceImport:'Prevzemi izdane račune za obdobje',invoiceScope:'Samodejno se upoštevajo računi, pri katerih sta izdaja in celotna storitev v izbranem obdobju. Račune na meji obdobja preveri v podlagi spodaj.',invoiceNone:'Ni primernih računov za samodejni prevzem.',invoiceError:'Računov ni bilo mogoče prevzeti. Poskusi znova.',invoiceLimit:'Več kot 120 postavk. Delni seštevek ni bil prevzet.',invoiceReplace:'Uporabi izračunani seštevek namesto vnesenega zneska?',invoiceSource:'Izdani računi v MyBiz',missingDocuments:'V pregledu manjkajo izdani računi ali dobropisi',alreadyIncluded:'Vsi primerni izdani računi in dobropisi so že vključeni.',reconciliation:'Letni poračun',bookkeeping:'Plačila in prispevki (neobvezno)',advanceOptions:'Podlaga in začetna ocena (neobvezno)',advancedRevenue:'Posebni popravki prihodkov',
 advanceEvidence:'Dodaj podlago za odmerjene akontacije',advanceHelp:'Vnesi obdobje in vir zneska. Uporabi podlago za odmerjene akontacije, ne potrdila o plačilu.',copyPeriod:'Uporabi datuma pregleda',advanceStart:'Podlaga velja od',advanceEnd:'Podlaga velja do',advanceSource:'Vir odmerjenih akontacij',
 ASSESSED_EVIDENCE_INCOMPLETE:'Vnesi odmerjeni znesek, obdobje podlage in vir.',
 ASSESSED_EVIDENCE_PERIOD_MISMATCH:'Obdobje odmerjenih akontacij se ne ujema z obdobjem pregleda.',
 assessed:'Obračunana akontacija za leto (EUR)',paid:'Plačane akontacije (EUR)',contributions:'Evidentirani prispevki (EUR)',reconcileSource:'Vir in opomba k akontacijam in prispevkom',
 initialEstimate:'Dodaj začetno oceno iz DD-IPDO',initialEstimateAmount:'Začetna ocena akontacije (EUR)',initialEstimateSource:'Vir začetne ocene',
 initialEstimateHelp:'Samo za evidenco. Ocena ne nadomesti odmerjene ali plačane akontacije.',
 initialEstimateInvalid:'Vnesi znesek in vir začetne ocene ali odstrani to polje.',
 zero:'Uporabi obračunani znesek akontacije za to leto, ne seštevka nakazil. Vpiši 0 le, če obračunani znesek res znaša 0 EUR.',
 noticeTitle:'Delovni pregled, ne uradni obračun',notice:'MyBiz omogoča delovni pregled in XML za preverjanje. Davčni izračun v XML je predhoden, uvoz ni potrjen in MyBiz ne odda obrazca.',
 readiness:'Kaj še manjka',complete:'Vsi zahtevani podatki za ta delovni pregled so vneseni.',history:'Zgodovina različic',noHistory:'Ni še shranjene različice.',
 older:'Starejše različice',newer:'Novejše različice',latest:'Odpri zadnjo različico',past:'Starejša različica samo za vpogled.',revision:'Različica',
 DRAFT:'Osnutek',INPUTS_REVIEWED:'Podatki pregledani',save:'Shrani osnutek',review:'Shrani kot pregledano',
 confirm:'Preveril sem obdobje, zneske, njihove vire in odgovor za Prilogo 16.',saved:'Osnutek je shranjen.',reviewed:'Podatki so shranjeni kot pregledani.',
 loading:'Nalagam …',retry:'Poskusi znova',error:'Podatkov ni bilo mogoče naložiti ali shraniti.',
 conflict:'Različica se je spremenila ali je izbrani račun že v pregledu drugega leta. Preveri zadnjo različico in izbrane račune.',invalid:'Preveri obdobje in zneske. Zneski naj imajo največ dve decimalki.',
 staleRevision:'Med urejanjem je bila shranjena novejša različica. Tvoji neshranjeni vnosi so še odprti.',
 revenueConflict:'Izbrani račun je že v pregledani različici drugega leta. Preveri izbrane račune. Tvoji vnosi so še odprti.',
 reusedRequest:'Ta zahteva za shranjevanje je bila že uporabljena. Tvoji vnosi so še odprti. Poskusi znova.',
 blocked:'Preden označiš podatke kot pregledane, dopolni manjkajoča polja.',discard:'Želiš zavreči neshranjene spremembe?',
 periodFromCalendar:'Začetek iz koledarja obveznosti',useCalendarStart:'Uporabi ta datum',
 calendarStartHint:'Datum je iz tvojega vnosa v koledarju. Krajše prvo leto lahko shraniš kot osnutek, ne kot pregledano za izvoz.',
 calendarStartTooLate:'Najprej popravi datum konca obdobja.',
 FIRST_YEAR_START_MISMATCH:'Začetek obdobja se ne ujema z začetkom iz koledarja obveznosti.',
 REGULAR_YEAR_REQUIRED:'Za krajše obdobje je trenutno na voljo samo osnutek.',NORMIRANI_REQUIRED:'Potrdi normirani način.',
 PART_TIME_REQUIRED:'Potrdi status popoldanskega s.p. za izbrano obdobje.',REVENUE_AND_SOURCE_REQUIRED:'Vnesi potrjene prihodke in njihov vir.',REVENUE_ITEMS_MISMATCH:'Seštevek podlage se mora ujemati s potrjenimi prihodki.',
 direction:'Vnesi povečanja in zmanjšanja ločeno',decreases:'Zmanjšanja prihodkov (EUR)',increases:'Povečanja prihodkov (EUR)',directionSource:'Vir obeh zneskov',
 directionHelp:'Vnesi zneska iz preverjene podlage. Nič vnesi izrecno; prazno pomeni, da podatek manjka. MyBiz ne presoja davčne obravnave.',
 DIRECTIONAL_ADJUSTMENT_INCOMPLETE:'Vnesi obe uskladitvi in vir, tudi če sta zneska nič.',
 DIRECTIONAL_ADJUSTMENT_CONFLICT:'Razlika med povečanji in zmanjšanji se ne ujema z neto vnosom.',
 ADJUSTMENT_SOURCE_REQUIRED:'Dodaj pojasnilo in vir uskladitve.',RECONCILIATION_REQUIRED:'Vnesi obračunano akontacijo za leto.',
 DISCLOSURE_REQUIRED:'Dopolni pregled za Prilogo 16: potrdi, da takih prihodkov ni bilo, ali navedi prihodke in vire.'},
 en:{title:'Annual FURS review',eyebrow:'DDD-DDD / DOHDEJ',intro:'Collect and review the inputs for the annual tax return, separately from the business overview.',
 archiveLink:'Open filed returns archive',year:'Tax year',show:'Show year',yearError:'Enter a four-digit year between 1900 and 9998.',period:'Period and status',start:'From',end:'To',regime:'Tax regime',insurance:'Insurance status for the period',
 unknown:'Not confirmed',norm:'Actual revenue and flat-rate expenses',other:'Another regime',part:'Part-time sole proprietor',otherInsurance:'Different or changed status',
 revenue:'Revenue and adjustments',revenueAmount:'Confirmed accounting revenue (EUR)',revenueSource:'Source of accounting revenue',adjustment:'Net adjustment from an earlier entry (EUR)',
 adjustmentHelp:'An earlier net entry is never split into increases and decreases automatically.',adjustmentSource:'Explanation and source of adjustment',
 refNote:'MyBiz fills draft revenue from issued invoices excluding VAT, even if unpaid. Receipts are separate in the annual business overview.',invoiceImport:'Use issued invoices for this period',invoiceScope:'Automatic inclusion requires both issuance and the full service to be in the period. Review boundary invoices in the evidence below.',invoiceNone:'No invoices qualify for automatic inclusion.',invoiceError:'Could not retrieve issued invoices. Try again.',invoiceLimit:'More than 120 items. No partial total was applied.',invoiceReplace:'Replace the entered amount with the calculated total?',invoiceSource:'MyBiz issued invoices',missingDocuments:'Issued invoices or credit notes are missing from the review',alreadyIncluded:'All qualifying invoices and credit notes are already included.',reconciliation:'Annual settlement',bookkeeping:'Payments and contributions (optional)',advanceOptions:'Evidence and initial estimate (optional)',advancedRevenue:'Special revenue adjustments',
 advanceEvidence:'Add evidence for assessed advances',advanceHelp:'Enter the covered period and the source of the amount. Use a record of assessed advances, not a payment receipt.',copyPeriod:'Use review dates',advanceStart:'Evidence period start',advanceEnd:'Evidence period end',advanceSource:'Source of assessed advances',
 ASSESSED_EVIDENCE_INCOMPLETE:'Enter the assessed amount, the evidence period and its source.',
 ASSESSED_EVIDENCE_PERIOD_MISMATCH:'The assessed-advance period does not match the review period.',
 assessed:'Assessed advance for the year (EUR)',paid:'Paid tax advances (EUR)',contributions:'Recorded contributions (EUR)',reconcileSource:'Source and note for advances and contributions',
 initialEstimate:'Add initial DD-IPDO estimate',initialEstimateAmount:'Initial advance estimate (EUR)',initialEstimateSource:'Source of initial estimate',
 initialEstimateHelp:'For reference only. The estimate does not replace assessed or paid advances.',
 initialEstimateInvalid:'Enter the amount and source of the initial estimate, or remove it.',
 zero:'Use the assessed advance for this year, not the sum of payments. Enter 0 only if the assessment is actually zero.',
 noticeTitle:'Working review, not an official return',notice:'MyBiz provides a working review and XML to check. The XML tax calculation is provisional, import is not confirmed, and MyBiz does not file the return.',
 readiness:'What is missing',complete:'All required inputs for this working review are present.',history:'Revision history',noHistory:'No saved revision yet.',
 older:'Older revisions',newer:'Newer revisions',latest:'Open latest revision',past:'Older revision, read-only.',revision:'Revision',
 DRAFT:'Draft',INPUTS_REVIEWED:'Inputs reviewed',save:'Save draft',review:'Save as reviewed',
 confirm:'I checked the period, figures, their sources and the Annex 16 answer.',saved:'Draft saved.',reviewed:'Inputs saved as reviewed.',
 loading:'Loading…',retry:'Retry',error:'Could not load or save the inputs.',
 conflict:'The revision changed, or a selected invoice is already in a different reviewed year. Check your revision and selected invoices.',invalid:'Check the period and amounts. Use no more than two decimals.',
 staleRevision:'A newer revision was saved while you were editing. Your unsaved inputs are still open.',
 revenueConflict:'A selected invoice is already in a reviewed revision for a different year. Check the selected invoices. Your inputs are still open.',
 reusedRequest:'This save request was already used. Your inputs are still open. Try saving again.',
 blocked:'Complete the missing inputs before marking them reviewed.',discard:'Discard your unsaved changes?',
 periodFromCalendar:'Start from the obligations calendar',useCalendarStart:'Use this date',
 calendarStartHint:'This date comes from your calendar entry. You can save a shorter first year as a draft, but not mark it reviewed for export.',
 calendarStartTooLate:'Correct the period end date first.',
 FIRST_YEAR_START_MISMATCH:'The period start does not match the start in the obligations calendar.',
 REGULAR_YEAR_REQUIRED:'Only a draft is currently available for a shorter period.',NORMIRANI_REQUIRED:'Confirm the flat-rate expense regime.',
 PART_TIME_REQUIRED:'Confirm part-time sole proprietor status for the selected period.',REVENUE_AND_SOURCE_REQUIRED:'Enter confirmed accounting revenue and its source.',REVENUE_ITEMS_MISMATCH:'The evidence total must match confirmed revenue.',
 direction:'Record increases and decreases separately',decreases:'Revenue decreases (EUR)',increases:'Revenue increases (EUR)',directionSource:'Source of both amounts',
 directionHelp:'Enter amounts from reviewed evidence. Enter zero explicitly; a blank means unknown. MyBiz does not determine tax treatment.',
 DIRECTIONAL_ADJUSTMENT_INCOMPLETE:'Enter both adjustments and their source, even if the amounts are zero.',
 DIRECTIONAL_ADJUSTMENT_CONFLICT:'Increases minus decreases do not match the net adjustment.',
 ADJUSTMENT_SOURCE_REQUIRED:'Add the explanation and source for the adjustment.',RECONCILIATION_REQUIRED:'Enter the assessed advance for the year.',
 DISCLOSURE_REQUIRED:'Complete the Annex 16 review: confirm no such revenue or enter the amounts and sources.'}
};
type CopyKey=keyof typeof copies.sl;
const yearNow=()=>Number(new Intl.DateTimeFormat('en',{timeZone:'Europe/Ljubljana',year:'numeric'}).format(new Date()));
const printCopies={
 sl:{open:'Odpri izpis',command:'Natisni / shrani PDF',title:'Delovni izpis letnega pregleda',warning:'Ni uradni obračun in ni za oddajo.',
  savedOnly:'Za izpis najprej shrani spremembe.',blocked:'Brskalnik ni odprl izpisa. Dovoli pojavna okna za MyBiz in poskusi znova.',
  missing:'Ni vneseno',annex:'Priloga 16',annexNone:'Brez takih prihodkov',annexSuggested:'Predlog: brez takih prihodkov',annexDeclared:'Vnosi v pregledu'},
 en:{open:'Open print view',command:'Print / save PDF',title:'Working annual review printout',warning:'Not an official tax return. Do not file.',
  savedOnly:'Save changes before printing.',blocked:'The browser did not open the print view. Allow pop-ups for MyBiz and try again.',
  missing:'Not entered',annex:'Annex 16',annexNone:'No such revenue',annexSuggested:'Suggested: no such revenue',annexDeclared:'Entries in review'}
};
const downloadCopy={
 sl:{title:'Prenos DDD-DDD (XML)', unavailable:'Uradni prenos še ni na voljo.',
  manual:'Preneseno datoteko lahko ročno uvoziš za preverjanje. Ne podpiši ali oddaj je, dokler ne preveriš podatkov.',preview:'Prenesi XML za preverjanje',previewReady:'XML za preverjanje je pripravljen.',previewDraft:'Uporabljeni so podatki iz shranjenega osnutka.',previewWarning:'Predhoden izračun po pravilih 2026; predpostavljen je redni obračun rezidenta, popoldanski normirani s.p., brez posebnih obravnav. Obroki za naslednje leto uporabljajo isto predhodno davčno stopnjo; neznani podatki lahko manjkajo. XML ni potrjen v eDavkih.',previewRequired:'Za prenos shrani obdobje, normirani način, status popoldanskega s.p. in prihodke.',previewError:'XML ni bilo mogoče pripraviti. Preveri shranjene podatke (tudi dolžino nazivov v Prilogi 16).',
  notSupported:'MyBiz za to davčno leto še nima preverjenega izvoza.',
  verification:'Za to leto še preverjamo pravila in vsebino datoteke za uvoz.',
  beta:'Preden bo datoteka na voljo za oddajo, je treba preveriti uvoz v testne eDavke.',schema:'Objavljena shema v11 velja do konca leta 2026. Za 2027 je prikaz le delovni.',
  download:'Prenesi XML za ročni uvoz',ready:'Datoteka je pripravljena za ročni uvoz.',readFailed:'Stanja prenosa ni bilo mogoče preveriti.',
  unsaved:'Neshranjene spremembe niso del pregledane različice.',
  historical:'Gledaš zgodovinsko različico. Za pripravo izvoza uporabi zadnjo različico.',
  reviewed:'Podatki so pregledani, vendar datoteka za oddajo še ni na voljo.',
  draft:'Najprej dopolni podatke in shrani pregledano različico.',missing:'V shranjenem pregledu manjkajo izdani računi ali dobropisi. Prevzemi jih in ponovno shrani pregled.',scope:'Podlaga vsebuje dokumente na meji obdobja ali drug primer, ki zahteva ločeno preverjanje.'},
 en:{title:'DDD-DDD download (XML)', unavailable:'The official download is not available yet.',
  manual:'Import the downloaded file manually for checking. Do not sign or file before verifying the data.',preview:'Download XML for checking',previewReady:'XML for checking is ready.',previewDraft:'Uses the saved draft inputs.',previewWarning:'Provisional calculation using 2026 rules; assumes a regular resident part-time flat-rate sole proprietor without special treatment. Next-year advance estimates use the same provisional rates; unknown values may be missing. Import not confirmed by eDavki.',previewRequired:'Save the period, flat-rate regime, part-time status and revenue to download.',previewError:'Could not prepare XML. Check the saved inputs (including Annex 16 name lengths).',
  notSupported:'MyBiz does not have a verified export for this tax year yet.',
  verification:'The rules and import file for this year are still being verified.',
  beta:'Import must be verified in the eDavki test portal before a file is offered for filing.',schema:'The published v11 schema covers periods through 2026. The 2027 view is provisional.',
  download:'Download XML for manual import',ready:'The file is ready for manual import.',readFailed:'Could not check download availability.',
  unsaved:'Unsaved changes are not part of the reviewed revision.',
  historical:'This is a past revision. Use the latest revision to prepare for export.',
  reviewed:'Inputs are reviewed, but a file for filing is not available yet.',
  draft:'Complete the inputs and save a reviewed revision first.',missing:'Issued invoices or credit notes are missing from the saved review. Import them and save the review again.',scope:'The evidence contains boundary-period documents or another case requiring separate review.'},
};

type XmlReadiness={year:number;revision:number;downloadAvailable:boolean;blockers:string[];previewAvailable?:boolean};
function DddDownloadStatus({root,year,revision,locale,dirty,historical,reviewed,active,canWrite}:{
 root:string;year:number;revision:number;locale:Locale;dirty:boolean;historical:boolean;reviewed:boolean;active:boolean;canWrite:boolean;
}){
 const c=downloadCopy[locale],url=root+year+'/ddd-xml',byRevision='?revision='+revision;
 const supported=year===2026||year===2027;
 const enabled=active&&canWrite&&supported&&!dirty&&!historical&&revision>0;
 const [previewError,setPreviewError]=useState(false),[downloading,setDownloading]=useState(false);
 const [result,setResult]=useState<{key:string;value:XmlReadiness|null}|null>(null);
 const key=enabled?url+byRevision:'';
 useEffect(()=>{
  if(!key)return;
  const controller=new AbortController();
  fetch(url+'/readiness'+byRevision,{signal:controller.signal,cache:'no-store'})
   .then(async r=>{if(!r.ok)throw Error('readiness');return r.json() as Promise<XmlReadiness>})
   .then(value=>{if(!controller.signal.aborted&&value.year===year&&value.revision===revision)setResult({key,value})})
   .catch(()=>{if(!controller.signal.aborted)setResult({key,value:null})});
  return()=>controller.abort();
 },[key]);
 const status=key&&result?.key===key?result:null;
 const exportReady=status?.value?.downloadAvailable===true&&status.value.blockers.length===0;
 const state=historical?'historical':dirty?'unsaved':reviewed?'reviewed':'draft';
 const previewReady=enabled&&status?.value?.previewAvailable===true;
 async function downloadPreview(){
  if(!previewReady||downloading)return;setDownloading(true);setPreviewError(false);
  try{
   const r=await fetch(url+'/preview'+byRevision,{cache:'no-store'});
   if(!r.ok||!r.headers.get('content-type')?.includes('xml'))throw Error('preview');
   const blob=await r.blob();const objectUrl=URL.createObjectURL(blob);
   const link=document.createElement('a');link.href=objectUrl;link.download='DDD-DDD-'+year+'-PREVERJANJE-r'+revision+'.xml';
   document.body.append(link);link.click();link.remove();window.setTimeout(()=>URL.revokeObjectURL(objectUrl),30000);
  }catch{setPreviewError(true)}finally{setDownloading(false)}
 }
 return <section className="paper-card" id="tax-ddd-download" aria-labelledby="tax-ddd-download-heading">
  <header className="paper-heading"><div><p>{year}</p><h2 id="tax-ddd-download-heading">{c.title}</h2></div></header>
  <p><strong>{exportReady?c.ready:previewReady?c.previewReady:c.unavailable}</strong></p>
  {previewReady&&<button id="tax-ddd-preview-download" type="button" className="primary-button" disabled={downloading} onClick={downloadPreview}><Icon name="download"/>{c.preview}</button>}
  {!exportReady&&<p>{previewReady?c.unavailable:year===2026?c.verification:c.notSupported}</p>}
  {year===2027&&<p>{c.schema}</p>}
  {(!exportReady||state!=='reviewed')&&<p data-ddd-preparation={state}>{previewReady&&state==='draft'?c.previewDraft:c[state]}</p>}
  {status?.value?.blockers.includes('REVENUE_DOCUMENTS_MISSING')&&<p className="feedback error" role="status">{c.missing}</p>}
  {status?.value?.blockers.includes('REVENUE_EVIDENCE_BEYOND_SCOPE')&&<p role="status">{c.scope}</p>}
  {status?.value?.blockers.includes('EDAVKI_TEST_IMPORT_REQUIRED')&&<p>{c.beta}</p>}
  {status&&!status.value&&<p role="status">{c.readFailed}</p>}
  {previewReady&&<p>{c.previewWarning}</p>}
  {supported&&!historical&&!dirty&&!previewReady&&<p>{c.previewRequired}</p>}
  {previewError&&<p role="alert" className="feedback error">{c.previewError}</p>}
  {exportReady&&<a className="primary-button" download href={url+byRevision}><Icon name="download"/>{c.download}</a>}
  {previewReady&&<p>{c.manual}</p>}
 </section>;
}

const moneyKeys=['accountingRevenue','adjustment','advancesAssessed','advancesPaid','contributionsRecorded'] as const;
type MoneyKey=typeof moneyKeys[number];

function normalized(v:string|null,signed:boolean){
 if(!v?.trim())return null;
 const n=v.trim().replace(',','.');
 if(!(signed?/^-?\d{1,22}(\.\d{1,2})?$/:/^\d{1,22}(\.\d{1,2})?$/).test(n))throw Error('amount');
 return n;
}
const comparisonCopy={
 sl:{open:'Primerjaj s prejšnjo različico',close:'Zapri primerjavo',field:'Podatek',
  dates:{periodStart:'Začetek obračuna',periodEnd:'Konec obračuna',assessmentStart:'Začetek obdobja odmere akontacije',assessmentEnd:'Konec obdobja odmere akontacije'},
  annex:'Ugotovitev za Prilogo 16',annexNone:'Brez takih prihodkov',annexSuggested:'Predlog: brez takih prihodkov',annexDeclared:'Vnosi v pregledu',
  none:'Med shranjenima različicama se prikazani podatki niso spremenili.',missing:'Ni vneseno',
  note:'Primerjava prikazuje spremenjen davčni profil, datume, zneske in povzetek Priloge 16. Ne primerja posameznih vnosov ali virov in ne izračuna davka.'},
 en:{open:'Compare with previous revision',close:'Close comparison',field:'Field',
  dates:{periodStart:'Return period start',periodEnd:'Return period end',assessmentStart:'Advance assessment period start',assessmentEnd:'Advance assessment period end'},
  annex:'Annex 16 finding',annexNone:'No such revenue',annexSuggested:'Suggested: no such revenue',annexDeclared:'Entries in review',
  none:'None of the displayed fields changed between the saved revisions.',missing:'Not entered',
  note:'Shows changes to the tax profile, dates, amounts and the Annex 16 summary. This does not compare individual entries or evidence, or calculate tax.'}
};
const amountPairs=[
 ['revenueAmount',(x:Inputs)=>x.accountingRevenue],['adjustment',(x:Inputs)=>x.adjustment],
 ['decreases',(x:Inputs)=>x.directionalAdjustment?.decreases??null],
 ['increases',(x:Inputs)=>x.directionalAdjustment?.increases??null],
 ['initialEstimateAmount',(x:Inputs)=>x.initialAdvanceEstimate?.amount??null],
 ['assessed',(x:Inputs)=>x.advancesAssessed],['paid',(x:Inputs)=>x.advancesPaid],
 ['contributions',(x:Inputs)=>x.contributionsRecorded]
] as const;

const datePairs=[
 ['periodStart',(x:Inputs)=>x.periodStart],['periodEnd',(x:Inputs)=>x.periodEnd],
 ['assessmentStart',(x:Inputs)=>x.advanceEvidence?.periodStart??null],
 ['assessmentEnd',(x:Inputs)=>x.advanceEvidence?.periodEnd??null]
] as const;

const profileLabels={
 UNCONFIRMED:'unknown',NORMIRANI:'norm',OTHER:'other',PART_TIME:'part',OTHER_OR_CHANGED:'otherInsurance'
} as const satisfies Record<Regime|Insurance,keyof typeof copies.en>;
const profilePairs=['regime','insurance'] as const;

function canonicalSavedAmount(value:string|null){
 const n=normalized(value,true);
 if(n===null)return null;
 const [whole,fraction='']=n.replace(/^-/,'').split('.');
 const hundredths=BigInt(whole)*100n+BigInt(fraction.padEnd(2,'0'));
 const sign=n.startsWith('-')&&hundredths!==0n?'-':'';
 return sign+String(hundredths/100n)+'.'+String(hundredths%100n).padStart(2,'0');
}

function annexFinding(value:Inputs['disclosure']):string|null{
 if(!value)return null;
 // Keep an explicit finding of no related income distinct from no finding,
 // or a declared draft whose rows have not been entered yet.
 return value.choice==='NONE'?(value.source.trim()?'NONE':'NONE_SUGGESTED'):String(value.entries.length);
}

function TaxRevisionComparison({root,saved,locale}:{root:string;saved:Review;locale:Locale}){
 const c=comparisonCopy[locale],t=copies[locale],previous=saved.revision-1;
 const [open,setOpen]=useState(false),[request,retry]=useState(0);
 type Line=({
  kind:'amount';label:typeof amountPairs[number][0]
 }|{kind:'date';label:typeof datePairs[number][0]}|{kind:'annex';label:'annexFinding'})&{before:string|null;after:string|null}
  |{kind:'profile';label:typeof profilePairs[number];before:Regime|Insurance;after:Regime|Insurance};
 const [result,setResult]=useState<{request:number;rows:Line[]|null}|null>(null);
 useEffect(()=>{
  if(!open)return;
  const abort=new AbortController();
  fetch(root+saved.year+'?revision='+previous,{cache:'no-store',signal:abort.signal})
   .then(async r=>{
    if(!r.ok)throw Error(String(r.status));
    const prior=await r.json() as Review;
    if(prior.year!==saved.year||prior.revision!==previous)throw Error('Different revision');
    const rows:Line[]=[
     ...profilePairs.map(label=>({kind:'profile' as const,label,before:prior.inputs[label],after:saved.inputs[label]})),
     ...datePairs.map(([label,read])=>({kind:'date' as const,label,before:read(prior.inputs),after:read(saved.inputs)})),
     ...amountPairs.map(([label,read])=>({kind:'amount' as const,label,before:canonicalSavedAmount(read(prior.inputs)),
      after:canonicalSavedAmount(read(saved.inputs))})),
     {kind:'annex' as const,label:'annexFinding' as const,before:annexFinding(prior.inputs.disclosure),after:annexFinding(saved.inputs.disclosure)}
    ].filter(row=>row.before!==row.after);
    if(!abort.signal.aborted)setResult({request,rows});
   }).catch(()=>{if(!abort.signal.aborted)setResult({request,rows:null})});
  return()=>abort.abort();
 },[root,saved,previous,open,request]);
 const current=result?.request===request?result:null;
 const dateDisplay=new Intl.DateTimeFormat(locale==='sl'?'sl-SI':'en-GB',{timeZone:'UTC',dateStyle:'medium'});
 function display(row:Line,side:'before'|'after'){
  if(row.kind==='profile')return t[profileLabels[row[side]]??'unknown'];
  const {kind}=row,value=row[side];
  if(value===null)return c.missing;
  if(kind==='amount')return (locale==='sl'?value.replace('.',','):value)+' EUR';
  if(kind==='annex')return value==='NONE'?c.annexNone:value==='NONE_SUGGESTED'?c.annexSuggested:c.annexDeclared+': '+value;
  const date=new Date(value+'T00:00:00Z');
  return <time dateTime={value}>{Number.isNaN(date.getTime())?value:dateDisplay.format(date)}</time>;
 }
 return <div id="tax-amount-comparison">
  <button id="tax-compare-open" className="secondary-button" type="button" aria-expanded={open}
   aria-controls="tax-compare-result" onClick={()=>{if(!open)retry(x=>x+1);setOpen(!open)}}>{open?c.close:c.open}</button>
  <div id="tax-compare-result" hidden={!open}>
   {open&&<><p>{c.note}</p>
   {!current?<p role="status">{t.loading}</p>:current.rows===null?<div className="feedback error">
    <p role="alert">{t.error}</p><button className="secondary-button" type="button" onClick={()=>retry(x=>x+1)}>{t.retry}</button>
   </div>:current.rows.length===0?<p role="status">{c.none}</p>:<table>
    <thead><tr><th scope="col">{c.field}</th><th scope="col">{t.revision} {previous}</th><th scope="col">{t.revision} {saved.revision}</th></tr></thead>
    <tbody>{current.rows.map(row=><tr data-tax-change={row.label} key={row.label}>
     <th scope="row">{row.kind==='date'?c.dates[row.label]:row.kind==='annex'?c.annex:t[row.label]}</th>
     <td>{display(row,'before')}</td><td>{display(row,'after')}</td>
    </tr>)}</tbody>
   </table>}
   </>}
  </div>
 </div>;
}

const fieldMap={
 sl:{heading:'Povezava z obrazcem DDD-DDD',details:'Del VI · pregled vnosov za 2026',unmapped:'Za izbrano leto povezava s polji obrazca še ni preverjena. Vnose lahko še vedno shraniš.',
   provisional:'2027 · delovni prikaz po poljih iz 2026',provisionalNote:'Številke polj so iz obrazca 2026. Za leto 2027 niso potrjene. Ta prikaz ni obrazec za oddajo in ne omogoča prenosa XML.',
   note:'Prikazani so tvoji vnosi, ne izračun davka. Pregled ni pripravljen za oddajo.',
   hasSource:'Vir je vnesen',needsSource:'Manjka vir',needsPeriod:'Manjka ujemajoče se obdobje podlage',local:'Neshranjeni vnosi',saved:'Shranjena različica',missing:'Ni vneseno',bad:'Neveljaven znesek',
   outside:'Plačane akontacije in prispevki ostanejo ločena evidenca. Neto uskladitev ne nadomesti ločenih zneskov.',
   labels:['Prihodki po računovodskih pravilih','Zmanjšanja prihodkov','Povečanja prihodkov','Odmerjene akontacije']},
 en:{heading:'DDD-DDD form reference',details:'Part VI · 2026 input review',unmapped:'Form fields have not been verified for the selected year. You can still save your inputs.',
   provisional:'2027 · working view using the 2026 fields',provisionalNote:'Field numbers come from the 2026 form and are not confirmed for 2027. This view is not for filing and does not provide an XML download.',
   note:'These are your inputs, not a tax calculation. This review is not ready to file.',
   hasSource:'Source entered',needsSource:'Source missing',needsPeriod:'Matching evidence period missing',local:'Unsaved inputs',saved:'Saved revision',missing:'Not entered',bad:'Invalid amount',
   outside:'Paid advances and contributions stay separate. A net adjustment does not replace both separate amounts.',
   labels:['Accounting revenue','Revenue decreases','Revenue increases','Assessed tax advances']}
};
const dddSource='https://edavki.durs.si/EDavkiPortal/openportal/pages/technicals/FormsXml.aspx';
function DddFieldMap({year,inputs,dirty,revision,locale}:{year:number;inputs:Inputs;dirty:boolean;revision:number;locale:Locale}){
 const t=fieldMap[locale];
 const periodMatches=!!inputs.advanceEvidence?.periodStart&&!!inputs.advanceEvidence?.periodEnd
  &&inputs.advanceEvidence.periodStart===inputs.periodStart&&inputs.advanceEvidence.periodEnd===inputs.periodEnd;
 const fields=[
  {row:'1',value:inputs.accountingRevenue,source:inputs.revenueSource},
  {row:'2',value:inputs.directionalAdjustment?.decreases,source:inputs.directionalAdjustment?.source},
  {row:'3',value:inputs.directionalAdjustment?.increases,source:inputs.directionalAdjustment?.source},
  {row:'25',value:inputs.advancesAssessed,source:inputs.advanceEvidence?.source,needsPeriod:!periodMatches}
 ];
 function display(raw:string|null|undefined){
  try{
   const n=normalized(raw??null,false);
   if(n===null)return {text:t.missing,missing:true};
   const [whole,fraction='']=n.split('.');
   return {text:BigInt(whole).toString()+(locale==='sl'?',':'.')+fraction.padEnd(2,'0')+' EUR',missing:false};
  }catch{return {text:t.bad,missing:true}}
 }
 return <section id="tax-ddd-map" className="paper-card" aria-labelledby="tax-ddd-map-heading">
  <header className="paper-heading"><h2 id="tax-ddd-map-heading">{t.heading}</h2></header>
  {year!==2026&&year!==2027?<p data-ddd-unmapped>{t.unmapped}</p>:<>
   <p>{year===2027?t.provisional:t.details}{dirty?' · '+t.local:revision>0?' · '+t.saved+' '+revision:''}</p>
   {year===2027&&<p data-ddd-provisional><strong>{t.provisionalNote}</strong></p>}
   <p>{t.note}</p>
   <dl className="tax-ddd-fields">
    {fields.map((f,i)=>{const a=display(f.value);return <div key={f.row} data-ddd-field={f.row}>
     <dt><span>{f.row}</span> {t.labels[i]}
      {!a.missing&&<small data-ddd-source>{!f.source?.trim()?t.needsSource:f.needsPeriod?t.needsPeriod:t.hasSource}</small>}
     </dt><dd data-missing={a.missing}>{a.text}</dd>
    </div>})}
   </dl>
   <p>{t.outside}</p>
   <a className="tax-ddd-source" href={dddSource} target="_blank" rel="noopener noreferrer">eDavki: DDD-DDD v11 (2026)</a>
  </>}
 </section>;
}
function directionalBlockers(value:DirectionalAdjustment,legacy:string|null):CopyKey[]{
 try{
  const decrease=normalized(value.decreases,false),increase=normalized(value.increases,false),net=normalized(legacy,true);
  const out:CopyKey[]=[];
  if(decrease===null||increase===null||!value.source.trim())out.push('DIRECTIONAL_ADJUSTMENT_INCOMPLETE');
  if(decrease!==null&&increase!==null&&net!==null){
   const minor=(text:string)=>{const [whole,fraction='']=text.split('.');return BigInt(whole+fraction.padEnd(2,'0'))};
   if(minor(increase)-minor(decrease)!==minor(net))out.push('DIRECTIONAL_ADJUSTMENT_CONFLICT');
  }
  return out;
 }catch{return ['DIRECTIONAL_ADJUSTMENT_INCOMPLETE']}
}
function indicators(year:number,v:Inputs,calendarStart?:string|null):CopyKey[]{
 const result:CopyKey[]=[];
 if(v.periodStart!==year+'-01-01'||v.periodEnd!==year+'-12-31')result.push('REGULAR_YEAR_REQUIRED');
 if(calendarStart&&calendarStart!==v.periodStart)result.push('FIRST_YEAR_START_MISMATCH');
 if(v.regime!=='NORMIRANI')result.push('NORMIRANI_REQUIRED');
 if(v.insurance!=='PART_TIME')result.push('PART_TIME_REQUIRED');
 if(!v.accountingRevenue?.trim()||!v.revenueSource.trim())result.push('REVENUE_AND_SOURCE_REQUIRED');
 const items=v.revenueItems??[];
 const total=evidenceWireTotal(items);
 const revenue=v.accountingRevenue??'';
 if(items.length&&(!total||evidenceWireTotal([{...items[0],amount:revenue}])!==total))result.push('REVENUE_ITEMS_MISMATCH');
 if(v.adjustment&&/[1-9]/.test(v.adjustment)&&!v.adjustmentSource.trim())result.push('ADJUSTMENT_SOURCE_REQUIRED');
 if(v.directionalAdjustment)result.push(...directionalBlockers(v.directionalAdjustment,v.adjustment));
 if(!v.advancesAssessed?.trim())result.push('RECONCILIATION_REQUIRED');
 const ev=v.advanceEvidence;
 if(ev){
  if(!ev.periodStart||!ev.periodEnd||!ev.source.trim()||!v.advancesAssessed?.trim())result.push('ASSESSED_EVIDENCE_INCOMPLETE');
  else if(ev.periodStart!==v.periodStart||ev.periodEnd!==v.periodEnd)result.push('ASSESSED_EVIDENCE_PERIOD_MISMATCH');
 }
 if(v.disclosure?.choice!=='NONE'&&!disclosureReady(v.disclosure))result.push('DISCLOSURE_REQUIRED');
 return result;
}

function reviewField(blocker:CopyKey,year:number,v:Inputs):string|undefined{
 const blank=(value:string|null|undefined)=>!value?.trim();
 const missingValue=(value:string|null|undefined)=>{try{return normalized(value??null,false)===null}catch{return true}};
 switch(blocker){
  case 'REGULAR_YEAR_REQUIRED':return v.periodStart!==year+'-01-01'?'tax-period-start':'tax-period-end';
  case 'FIRST_YEAR_START_MISMATCH':return 'tax-period-start';
  case 'NORMIRANI_REQUIRED':return 'tax-regime';
  case 'PART_TIME_REQUIRED':return 'tax-insurance';
  case 'REVENUE_AND_SOURCE_REQUIRED':return blank(v.accountingRevenue)?'tax-accountingRevenue':'tax-revenueSource';
  case 'REVENUE_ITEMS_MISMATCH':return 'revenue-evidence-title';
  case 'ADJUSTMENT_SOURCE_REQUIRED':return 'tax-adjustmentSource';
  case 'DIRECTIONAL_ADJUSTMENT_INCOMPLETE':return missingValue(v.directionalAdjustment?.decreases)?'tax-directional-decreases':
    missingValue(v.directionalAdjustment?.increases)?'tax-directional-increases':'tax-directional-source';
  case 'DIRECTIONAL_ADJUSTMENT_CONFLICT':return 'tax-adjustment';
  case 'RECONCILIATION_REQUIRED':return 'tax-advancesAssessed';
  case 'ASSESSED_EVIDENCE_INCOMPLETE':return blank(v.advancesAssessed)?'tax-advancesAssessed':
    blank(v.advanceEvidence?.periodStart)?'tax-advance-periodStart':blank(v.advanceEvidence?.periodEnd)?'tax-advance-periodEnd':'tax-advance-source';
  case 'ASSESSED_EVIDENCE_PERIOD_MISMATCH':return v.advanceEvidence?.periodStart!==v.periodStart?'tax-advance-periodStart':'tax-advance-periodEnd';
  case 'DISCLOSURE_REQUIRED':return v.disclosure?.entries.length?'annual-disclosure-title':v.disclosure?.choice==='DECLARED'?'tax-disclosure-add':'tax-disclosure-choice';
 }
}

type Suggestion={rows:Source[];hasNext:boolean};
function suggestedInputs(input:Inputs,rows:Source[],source:string):Partial<Inputs>|null{
 const prior=input.revenueItems??[];
 const ids=new Set(prior.map(item=>item.invoiceId));
 const items=[...prior,...rows.filter(row=>!ids.has(row.id)).map(itemFromInvoice)];
 if(items.length>120)return null;
 const sum=evidenceWireTotal(items);
 if(sum===null||sum.startsWith('-'))return {revenueItems:items};
 return {revenueItems:items,accountingRevenue:sum,revenueSource:input.revenueSource||source};
}
function suggestionPath(year:number,from:string,through:string){
 return year+'/revenue-suggestion?'+new URLSearchParams({from,through});
}

export type TaxReviewNavigation={openYear:(year:number)=>Promise<boolean>};
export function TaxReview({org,locale,canWrite,active,navigation}:{
 org:string;locale:Locale;canWrite:boolean;active:boolean;navigation:Ref<TaxReviewNavigation>
}){
 const ask=useConfirm();
 const t=copies[locale],root='/api/v1/organizations/'+org+'/tax/annual-review/';
 const pt=printCopies[locale];
 const [year,setYear]=useState(yearNow),[invalidYear,setInvalidYear]=useState(false);
 const yearField=useRef<HTMLInputElement>(null),heading=useRef<HTMLHeadingElement>(null);
 const focusOnAccess=useRef(false);
 const [revision,setRevision]=useState<number|null>(null),[loaded,setLoaded]=useState<Review|null>(null),[draft,setDraft]=useState<Inputs|null>(null);
 const [dirty,setDirty]=useState(false),[ack,setAck]=useState(false),[busy,setBusy]=useState(false),[loading,setLoading]=useState(false);
 const [reload,setReload]=useState(0),[pastPages,setPastPages]=useState<number[]>([]);
 const [history,setHistory]=useState<History|null>(null),[historyError,setHistoryError]=useState(false);
 const [notice,setNotice]=useState<{key:CopyKey;error?:boolean}|null>(null);
 const conflictAlert=useRef<HTMLParagraphElement>(null);
 const [printError,setPrintError]=useState(false);
 const [archiveDirty,setArchiveDirty]=useState(false);
 const pending=useRef<{signature:string;id:string}|null>(null);
 const [loadError,setLoadError]=useState(false);
 const [importing,setImporting]=useState(false);
 const [available,setAvailable]=useState<{key:string;data:Suggestion|null}|null>(null);
 // A saved annual review must not be silently rewritten when a new invoice
 // or credit is issued. Surface the difference next to the one-click import.
 const suggestionKey=active&&canWrite&&revision===null&&loaded?.year===year&&draft?.periodStart&&draft.periodEnd&&
  draft.periodStart<=draft.periodEnd?root+suggestionPath(year,draft.periodStart,draft.periodEnd):'';
 useEffect(()=>{
  if(!suggestionKey)return;
  const controller=new AbortController();
  fetch(suggestionKey,{cache:'no-store',signal:controller.signal})
   .then(async r=>{if(!r.ok)throw Error('suggestion');return r.json() as Promise<Suggestion>})
   .then(data=>{if(!controller.signal.aborted)setAvailable({key:suggestionKey,data})})
   .catch(()=>{if(!controller.signal.aborted)setAvailable({key:suggestionKey,data:null})});
  return()=>controller.abort();
 },[suggestionKey,loaded?.revision,reload]);
 const currentSuggestion=suggestionKey&&available?.key===suggestionKey?available.data:null;
 const existingDocuments=new Set(draft?.revenueItems?.map(item=>item.invoiceId)??[]);
 const missingCount=currentSuggestion?.rows.filter(row=>!existingDocuments.has(row.id)).length??0;
 const importRequest=useRef<AbortController|null>(null);
 useEffect(()=>{
  setImporting(false);
  return()=>{importRequest.current?.abort();importRequest.current=null};
 },[root,active,year,revision,reload]);
 const before=pastPages.at(-1);
 async function read<T>(path:string,signal:AbortSignal):Promise<T>{
  const r=await fetch(root+path,{cache:'no-store',signal});
  if(!r.ok)throw Error(String(r.status));return r.json();
 }
 useEffect(()=>{
  if(!active)return;
  // Returning to this section must not replace an unsaved draft.
  if(loaded?.year===year&&(revision===null||revision===loaded.revision)&&dirty)return;
  const abort=new AbortController();setLoading(true);setLoadError(false);
  read<Review>(String(year)+(revision===null?'':'?revision='+revision),abort.signal)
    .then(async x=>{
    let initial=x.inputs;
    if(x.revision===0&&canWrite&&revision===null&&!initial.disclosure)
     initial={...initial,disclosure:{choice:'NONE',source:'',entries:[]}};
    if(x.revision===0&&canWrite&&revision===null&&initial.periodStart&&initial.periodEnd){
     const from=x.calendarStart??initial.periodStart;
     try{
      const data=await read<Suggestion>(suggestionPath(year,from,initial.periodEnd),abort.signal);
      if(abort.signal.aborted)return;
      if(data.hasNext)setNotice({key:'invoiceLimit',error:true});
      else if(data.rows.length)initial={...initial,periodStart:from,...suggestedInputs(initial,data.rows,t.invoiceSource)};
     }catch{if(!abort.signal.aborted)setNotice({key:'invoiceError',error:true})}
    }
    if(!abort.signal.aborted){setLoaded(x);setDraft(initial);setDirty(false);setAck(false)}
   })
   .catch(()=>{if(!abort.signal.aborted){setLoadError(true);setLoaded(null);setDraft(null)}})
   .finally(()=>{if(!abort.signal.aborted)setLoading(false)});
  return()=>abort.abort();
 },[root,active,year,revision,reload]);
 useEffect(()=>{
  if(!active)return;
  const abort=new AbortController();setHistory(null);setHistoryError(false);
  read<History>(year+'/history'+(before?'?before='+before:''),abort.signal)
   .then(x=>{if(!abort.signal.aborted)setHistory(x)})
   .catch(()=>{if(!abort.signal.aborted)setHistoryError(true)});
  return()=>abort.abort();
 },[root,active,year,before,reload,loaded?.revision]);

 useEffect(()=>{
  if(active&&focusOnAccess.current){
   focusOnAccess.current=false;
   heading.current?.focus();
  }
 },[active]);
 useEffect(()=>{if(active&&notice)conflictAlert.current?.focus()},[active,notice]);
 async function leave(){return !dirty||await ask(t.discard,'discard')}
 async function openRevision(value:number|null){
  if(busy||importing||!await leave())return;
  setPrintError(false);
  setDirty(false);setNotice(null);setAck(false);setRevision(value);setReload(x=>x+1);
 }
 function chooseYear(e:FormEvent<HTMLFormElement>){
  e.preventDefault();if(busy||importing)return;
  const raw=new FormData(e.currentTarget).get('year');
  const n=typeof raw==='string'&&/^[0-9]{4}$/.test(raw)?Number(raw):0;
  if(n<1900||n>9998){setInvalidYear(true);yearField.current?.focus();return}
  selectYear(n);
 }
 async function selectYear(n:number){
  setInvalidYear(false);
  if((dirty||(archiveDirty&&n!==year))&&!await ask(t.discard,'discard')){
   if(yearField.current)yearField.current.value=String(year);
   return false;
  }
  if(yearField.current)yearField.current.value=String(n);
  setPrintError(false);
  setDirty(false);setAck(false);setNotice(null);setRevision(null);setPastPages([]);setYear(n);setReload(x=>x+1);
  return true;
 }
 useImperativeHandle(navigation,()=>({async openYear(n){
  if(busy||importing||!Number.isInteger(n)||n<1900||n>9998)return false;
  // Opening the same tax year from Calendar must not discard the current work.
  if(n!==year&&!await selectYear(n))return false;
  if(n===year&&yearField.current)yearField.current.value=String(year);
  setInvalidYear(false);
  focusOnAccess.current=true;
  return true;
 }}));
 function patch(values:Partial<Inputs>){if(draft){setDraft({...draft,...values});setDirty(true);setAck(false)}}
 function updateRevenueItems(items:RevenueItem[]){
  const derived=draft?.revenueSource===copies.sl.invoiceSource||draft?.revenueSource===copies.en.invoiceSource;
  const sum=derived?evidenceWireTotal(items):null;
  patch({revenueItems:items,...(derived?{accountingRevenue:sum?.startsWith('-')?null:sum}:{})});
 }
 async function importInvoices(){
  if(!draft?.periodStart||!draft.periodEnd||readonly||busy||loading||importing)return;
  const controller=new AbortController();importRequest.current=controller;setImporting(true);setNotice(null);
  try{
   const data=await read<Suggestion>(suggestionPath(year,draft.periodStart,draft.periodEnd),controller.signal);
   if(controller.signal.aborted)return;
   if(data.hasNext){setNotice({key:'invoiceLimit',error:true});return}
   setAvailable({key:root+suggestionPath(year,draft.periodStart,draft.periodEnd),data});
   if(!data.rows.length){setNotice({key:'invoiceNone'});return}
   const currentIds=new Set(draft.revenueItems?.map(item=>item.invoiceId)??[]);
   if(data.rows.every(row=>currentIds.has(row.id))&&draft.accountingRevenue===evidenceWireTotal(draft.revenueItems??[])){
    setNotice({key:'alreadyIncluded'});return;
   }
   const suggested=suggestedInputs(draft,data.rows,t.invoiceSource);
   if(!suggested){setNotice({key:'invoiceLimit',error:true});return}
   if(suggested.accountingRevenue&&draft.accountingRevenue&&
      draft.accountingRevenue!==evidenceWireTotal(draft.revenueItems??[])&&!await ask(t.invoiceReplace,'replace'))return;
   patch(suggested);
  }catch{if(!controller.signal.aborted)setNotice({key:'invoiceError',error:true})}
  finally{if(!controller.signal.aborted){setImporting(false);importRequest.current=null}}
 }
 async function save(e:FormEvent){
  e.preventDefault();if(!draft||loaded?.year!==year||loading||busy||importing||revision!==null||!canWrite)return;
  const submitter=(e.nativeEvent as SubmitEvent).submitter as HTMLButtonElement|null;
  const reviewed=submitter?.value==='reviewed';
  if(reviewed&&!ack)return;
  const inputs={...draft};
  if(draft.initialAdvanceEstimate){
   const estimate=draft.initialAdvanceEstimate;
   let amount:string|null=null;
   try{amount=normalized(estimate.amount,false)}catch{/* Invalid amounts are handled below. */}
   if(amount===null||!estimate.source.trim()){
    setNotice({key:'initialEstimateInvalid',error:true});
    const options=document.getElementById('tax-advance-options') as HTMLDetailsElement|null;
    if(options)options.open=true;
    document.getElementById(amount===null?'tax-initial-estimate-amount':'tax-initial-estimate-source')?.focus();
    return;
   }
   inputs.initialAdvanceEstimate={amount,source:estimate.source};
  }
  try{
   for(const key of moneyKeys)inputs[key]=normalized(draft[key],key==='adjustment');
   inputs.revenueItems=(draft.revenueItems??[]).map(x=>x.kind==='EXTERNAL'?{...x,amount:normalized(x.amount,true)??''}:x);
   inputs.disclosure=normalizeDisclosure(draft.disclosure);
   if(reviewed&&inputs.disclosure?.choice==='NONE'&&!inputs.disclosure.source.trim()){
    // The existing explicit review is the evidence; an untouched draft is not.
    inputs.disclosure={...inputs.disclosure,source:locale==='sl'?'Izjava uporabnika pri letnem pregledu':'User declaration at annual review'};
   }
   if(draft.directionalAdjustment){
    const value=draft.directionalAdjustment;
    inputs.directionalAdjustment={decreases:normalized(value.decreases,false),increases:normalized(value.increases,false),source:value.source};
   }
  }
  catch{setNotice({key:'invalid',error:true});return}
  const body=JSON.stringify({expectedRevision:loaded.revision,reviewed,inputs});
  const signature=year+':'+body;
  const id=pending.current?.signature===signature?pending.current.id:crypto.randomUUID();
  pending.current={signature,id};
  setBusy(true);setNotice(null);
  try{
   const token=await csrf();
   const r=await fetch(root+year+'/revisions/'+id,{method:'PUT',cache:'no-store',
    headers:{[token.headerName]:token.token,'Content-Type':'application/json'},body});
   if(r.status===409){
    const code=r.headers.get('X-MyBiz-Review-Conflict');
    if(code==='REQUEST_ID_REUSED')pending.current=null;
    setNotice({error:true,key:code==='STALE_REVISION'?'staleRevision':code==='REVENUE_ALREADY_REVIEWED'?
     'revenueConflict':code==='REQUEST_ID_REUSED'?'reusedRequest':'conflict'});
    return;
   }
   if(!r.ok)throw Error(String(r.status));
   const result:Review=await r.json();setLoaded(result);setDraft(result.inputs);setDirty(false);setAck(false);setPastPages([]);
   pending.current=null;setNotice({key:reviewed?'reviewed':'saved'});
  }catch(error){
   const code=(error as Error).message;
   setNotice({error:true,key:code==='422'?'blocked':code==='400'?'invalid':'error'});
  }finally{setBusy(false)}
 }
 const valid=loaded?.year===year&&!!draft&&!loading;
 const readonly=revision!==null||!canWrite;
 const check=valid&&draft?(dirty||loaded!.revision===0&&!readonly?indicators(year,draft,loaded?.calendarStart):
  (loaded!.reviewBlockers as CopyKey[]).filter(code=>!(code==='DISCLOSURE_REQUIRED'&&!readonly&&draft.disclosure?.choice==='NONE'))):[];
 const editable=valid&&!readonly;
 const canOpenNewer=notice?.key==='staleRevision'||notice?.key==='conflict';
 const reviewConflict=canOpenNewer||notice?.key==='revenueConflict'||notice?.key==='reusedRequest';
 const calendarStart=loaded?.calendarStart;
 const calendarFits=!calendarStart||!draft?.periodEnd||draft.periodEnd>=calendarStart;
 const formatHistory=(stamp:string)=>new Intl.DateTimeFormat(locale==='sl'?'sl-SI':'en-GB',{timeZone:'Europe/Ljubljana',
  dateStyle:'short',timeStyle:'short'}).format(new Date(stamp));
 function printSaved(){
  if(!active||!valid||!loaded||!loaded.revision||loaded.year!==year||dirty||busy)return;
  const v=loaded.inputs;
  const show=(value:string|null|undefined)=>value?.trim()?value:pt.missing;
  const euro=(value:string|null|undefined)=>value==null?pt.missing:value.replace('.',locale==='sl'?',':'.')+' EUR';
  const span=(start:string|null|undefined,end:string|null|undefined)=>show(start)+' / '+show(end);
  const annex=v.disclosure;
  const sections:TaxPrintSection[]=[
   {title:t.period,rows:[[t.year,String(loaded.year)],[t.start,show(v.periodStart)],[t.end,show(v.periodEnd)],
    [t.regime,v.regime==='NORMIRANI'?t.norm:v.regime==='OTHER'?t.other:t.unknown],
    [t.insurance,v.insurance==='PART_TIME'?t.part:v.insurance==='OTHER_OR_CHANGED'?t.otherInsurance:t.unknown]]},
   {title:t.revenue,rows:[[t.revenueAmount,euro(v.accountingRevenue)],[t.revenueSource,show(v.revenueSource)],
    [t.decreases,euro(v.directionalAdjustment?.decreases)],[t.increases,euro(v.directionalAdjustment?.increases)],
    [t.directionSource,show(v.directionalAdjustment?.source)],[t.adjustment,euro(v.adjustment)],[t.adjustmentSource,show(v.adjustmentSource)]]},
   {title:t.reconciliation,rows:[[t.assessed,euro(v.advancesAssessed)],[t.paid,euro(v.advancesPaid)],
    [t.contributions,euro(v.contributionsRecorded)],[t.reconcileSource,show(v.reconciliationSource)],
    [t.advanceEvidence,span(v.advanceEvidence?.periodStart,v.advanceEvidence?.periodEnd)],[t.advanceSource,show(v.advanceEvidence?.source)],
    ...(v.initialAdvanceEstimate?[[t.initialEstimateAmount,euro(v.initialAdvanceEstimate.amount)] as [string,string],
      [t.initialEstimateSource,show(v.initialAdvanceEstimate.source)] as [string,string]]:[])]},
   {title:pt.annex,rows:[[pt.annex,annex?.choice==='DECLARED'?pt.annexDeclared+': '+annex.entries.length:
      annex?.choice==='NONE'?(annex.source.trim()?pt.annexNone:pt.annexSuggested):pt.missing]]}
  ];
  const subtitle=t.revision+' '+loaded.revision+' · '+t[loaded.status]+
   (loaded.recordedAt?' · '+formatHistory(loaded.recordedAt):'');
  setPrintError(!openTaxPrint(locale,pt.title+' · '+loaded.year,subtitle,pt.warning,sections,pt.command));
 }
 const amount=(key:MoneyKey,label:string)=> <label>{label}<input id={'tax-'+key} value={draft?.[key]??''}
  inputMode="decimal" maxLength={26} onChange={e=>patch({[key]:e.target.value})}/></label>;
 const reference=(key:'revenueSource'|'adjustmentSource'|'reconciliationSource',label:string)=><label className="expense-wide">{label}
  <textarea id={'tax-'+key} maxLength={400} rows={2} value={draft?.[key]??''} onChange={e=>patch({[key]:e.target.value})}/></label>;
 return <section id="tax-review" className="sales-workspace" aria-labelledby="tax-heading">
  <header className="sales-hero"><div><span className="eyebrow">{t.eyebrow}</span><h1 id="tax-heading" ref={heading} tabIndex={-1}>{t.title}</h1><p>{t.intro}</p></div></header>
  <div className="report-controls"><form onSubmit={chooseYear}>
   <label htmlFor="tax-year">{t.year}</label><div><input id="tax-year" name="year" type="text"
    inputMode="numeric" autoComplete="off" disabled={busy} ref={yearField} defaultValue={String(year)}
    onInput={()=>setInvalidYear(false)} aria-invalid={invalidYear} aria-describedby={invalidYear?'tax-year-error':undefined}/>
    <button className="secondary-button" type="submit" disabled={busy}>{t.show}</button></div>
    {invalidYear&&<p id="tax-year-error" className="feedback error" role="alert">{t.yearError}</p>}</form>
   <button type="button" className="secondary-button" onClick={()=>document.getElementById('tax-filing-archive')?.focus()}>{t.archiveLink}</button></div>
  <aside className="report-notice"><strong>{t.noticeTitle}</strong><p>{t.notice}</p></aside>
  {notice&&<div>
   <p className={'feedback '+(notice.error?'error':'success')} role={notice.error?'alert':'status'}
    id={reviewConflict?'tax-save-conflict':undefined} tabIndex={reviewConflict?-1:undefined}
    ref={reviewConflict?conflictAlert:undefined}>{t[notice.key]}</p>
   {canOpenNewer&&<button id="tax-open-newer-review" className="secondary-button" type="button" disabled={busy}
    onClick={()=>openRevision(null)}>{t.latest}</button>}
  </div>}
  {printError&&<p className="feedback error" role="alert">{pt.blocked}</p>}
  {loadError?<div className="feedback error"><p role="alert">{t.error}</p>
   <button className="secondary-button" type="button" onClick={()=>openRevision(null)}>{t.retry}</button></div>
  :!valid?<p className="loading" role="status">{t.loading}</p>:draft&&loaded&&<div className="tax-workspace">
   <form id="tax-inputs" className="paper-card" onSubmit={save} aria-label={t.title}>
    <header className="paper-heading"><div><p>{year}{loaded.revision>0?' · '+t.revision+' '+loaded.revision:''}</p><h2>{t.period}</h2></div>
     <span className="pill" data-tax-status>{dirty?t.DRAFT:t[loaded.status]}</span></header>
    {loaded.revision>0&&<div><button id="tax-print-open" className="secondary-button" type="button" disabled={dirty||busy}
     aria-describedby={dirty?'tax-print-unsaved':undefined} onClick={printSaved}>{pt.open}</button>
     {dirty&&<p id="tax-print-unsaved">{pt.savedOnly}</p>}</div>}
    {revision!==null&&<p className="credit-test-note">{t.past}</p>}
    {calendarStart&&<section className="tax-readiness" id="tax-calendar-start" aria-labelledby="tax-calendar-start-title">
     <h3 id="tax-calendar-start-title">{t.periodFromCalendar}: <time dateTime={calendarStart}>
      {new Intl.DateTimeFormat(locale==='sl'?'sl-SI':'en-GB',{timeZone:'UTC',dateStyle:'medium'}).format(new Date(calendarStart+'T00:00:00Z'))}
     </time></h3>
     <p>{t.calendarStartHint}</p>
     {editable&&draft.periodStart!==calendarStart&&<button type="button" className="secondary-button" id="tax-use-calendar-start"
      disabled={busy||!calendarFits} onClick={()=>patch({periodStart:calendarStart})}>{t.useCalendarStart}</button>}
     {!calendarFits&&<p>{t.calendarStartTooLate}</p>}
    </section>}
    <section className="tax-readiness" aria-labelledby="tax-readiness-title">
     <h3 id="tax-readiness-title">{t.readiness}</h3>
     {check.length?<ul className="tax-blockers">{check.map(k=>{
      const target=editable?reviewField(k,year,draft):undefined;
      return <li key={k}>{target?<button type="button" className="secondary-button tax-blocker-link" disabled={busy}
       data-review-blocker={k} onClick={()=>{
        const element=document.getElementById(target);const options=element?.closest('details');
        if(options)options.open=true;
        element?.focus();
       }}>
       <span>{t[k]}</span><Icon name="arrow" size={16}/>
      </button>:t[k]}</li>;
     })}</ul>:<p>{t.complete}</p>}
    </section>
    <fieldset className="document-fields" disabled={busy||importing||readonly}>
     <div className="finance-fields">
      <label>{t.start}<input id="tax-period-start" type="date" min={year+'-01-01'} max={year+'-12-31'} value={draft.periodStart??''}
       onChange={e=>patch({periodStart:e.target.value||null})}/></label>
      <label>{t.end}<input id="tax-period-end" type="date" min={draft.periodStart??year+'-01-01'} max={year+'-12-31'} value={draft.periodEnd??''}
       onChange={e=>patch({periodEnd:e.target.value||null})}/></label>
      <label className="expense-wide">{t.regime}<select id="tax-regime" value={draft.regime} onChange={e=>patch({regime:e.target.value as Regime})}>
       <option value="UNCONFIRMED">{t.unknown}</option><option value="NORMIRANI">{t.norm}</option><option value="OTHER">{t.other}</option></select></label>
      <label className="expense-wide">{t.insurance}<select id="tax-insurance" value={draft.insurance} onChange={e=>patch({insurance:e.target.value as Insurance})}>
       <option value="UNCONFIRMED">{t.unknown}</option><option value="PART_TIME">{t.part}</option><option value="OTHER_OR_CHANGED">{t.otherInsurance}</option></select></label>
     </div>
     <div className="tax-cluster"><h3>{t.revenue}</h3><p>{t.refNote}</p>
      {!readonly&&<><p>{t.invoiceScope}</p>
       {currentSuggestion?.hasNext?<p role="status" className="feedback error">{t.invoiceLimit}</p>:
        missingCount>0?<p id="tax-missing-documents" role="status" className="feedback error">{t.missingDocuments}: {missingCount}</p>:null}
       <button id="tax-import-invoices" type="button" className="secondary-button"
       disabled={busy||importing||!draft.periodStart||!draft.periodEnd||draft.periodStart>draft.periodEnd}
       onClick={importInvoices}>{importing?t.loading:t.invoiceImport}</button></>}
      <div className="finance-fields">{amount('accountingRevenue',t.revenueAmount)}{reference('revenueSource',t.revenueSource)}</div>
      <details key={year+'-extra-revenue'} id="tax-extra-revenue" className="catalog-option-panel"><summary>{t.advancedRevenue}</summary>
       <div className="finance-fields">{amount('adjustment',t.adjustment)}{reference('adjustmentSource',t.adjustmentSource)}</div><p>{t.adjustmentHelp}</p>
       <label className="tax-confirm"><input id="tax-directional" type="checkbox" checked={!!draft.directionalAdjustment}
         onChange={e=>patch({directionalAdjustment:e.target.checked?{decreases:null,increases:null,source:''}:null})}/>{t.direction}</label>
       {draft.directionalAdjustment&&<><p>{t.directionHelp}</p><div className="finance-fields">
        {(['decreases','increases'] as const).map(key=><label key={key}>{t[key]}<input id={'tax-directional-'+key}
          inputMode="decimal" maxLength={26} value={draft.directionalAdjustment?.[key]??''}
          onChange={e=>patch({directionalAdjustment:{...draft.directionalAdjustment!,[key]:e.target.value}})}/></label>)}
        <label className="expense-wide">{t.directionSource}<textarea id="tax-directional-source" maxLength={400}
          value={draft.directionalAdjustment.source}
          onChange={e=>patch({directionalAdjustment:{...draft.directionalAdjustment!,source:e.target.value}})}/></label>
       </div></>}
      </details></div>
     <RevenueEvidence key={year+':'+(revision??'latest')} root={root+year} locale={locale} readonly={readonly}
      items={draft.revenueItems??[]} periodStart={draft.periodStart} periodEnd={draft.periodEnd} onChange={updateRevenueItems}
      onUseTotal={total=>patch({accountingRevenue:total})}/>
     <AnnualDisclosure year={year} locale={locale} value={draft.disclosure} onChange={disclosure=>patch({disclosure})}/>
     <div className="tax-cluster"><h3>{t.reconciliation}</h3><p>{t.zero}</p>
      <div className="finance-fields">{amount('advancesAssessed',t.assessed)}</div>
      <details key={year+'-bookkeeping-notes'} id="tax-bookkeeping-notes" className="catalog-option-panel"><summary>{t.bookkeeping}</summary>
       <div className="finance-fields">{amount('advancesPaid',t.paid)}
        {amount('contributionsRecorded',t.contributions)}{reference('reconciliationSource',t.reconcileSource)}</div>
      </details>
      <details key={year+'-advance-options'} id="tax-advance-options" className="catalog-option-panel"><summary>{t.advanceOptions}</summary>
      <label className="tax-confirm">
       <input id="tax-advance-evidence" type="checkbox" checked={!!draft.advanceEvidence}
         onChange={e=>patch({advanceEvidence:e.target.checked?{periodStart:null,periodEnd:null,source:''}:null})}/>{t.advanceEvidence}</label>
      {draft.advanceEvidence&&<><p>{t.advanceHelp}</p>
       <div><button id="tax-advance-copy-period" className="secondary-button" type="button"
        disabled={!draft.periodStart||!draft.periodEnd} onClick={()=>patch({advanceEvidence:{...draft.advanceEvidence!,periodStart:draft.periodStart,periodEnd:draft.periodEnd}})}>{t.copyPeriod}</button></div>
       <div className="finance-fields">
       {(['periodStart','periodEnd'] as const).map(key=><label key={key}>{key==='periodStart'?t.advanceStart:t.advanceEnd}
        <input id={'tax-advance-'+key} type="date" min={year+'-01-01'} max={year+'-12-31'}
          value={draft.advanceEvidence?.[key]??''}
          onChange={e=>patch({advanceEvidence:{...draft.advanceEvidence!,[key]:e.target.value||null}})}/></label>)}
       <label className="expense-wide">{t.advanceSource}<textarea id="tax-advance-source" maxLength={400} rows={2}
         value={draft.advanceEvidence.source} onChange={e=>patch({advanceEvidence:{...draft.advanceEvidence!,source:e.target.value}})}/></label>
      </div></>}
      <label className="tax-confirm"><input id="tax-initial-estimate" type="checkbox" checked={!!draft.initialAdvanceEstimate}
       onChange={e=>patch({initialAdvanceEstimate:e.target.checked?{amount:null,source:''}:null})}/>{t.initialEstimate}</label>
      {draft.initialAdvanceEstimate&&<><p>{t.initialEstimateHelp}</p>
       <div className="finance-fields">
        <label>{t.initialEstimateAmount}<input id="tax-initial-estimate-amount" inputMode="decimal" maxLength={26}
         value={draft.initialAdvanceEstimate.amount??''}
         onChange={e=>patch({initialAdvanceEstimate:{...draft.initialAdvanceEstimate!,amount:e.target.value}})}/></label>
        <label className="expense-wide">{t.initialEstimateSource}<textarea id="tax-initial-estimate-source" maxLength={400} rows={2}
         value={draft.initialAdvanceEstimate.source}
         onChange={e=>patch({initialAdvanceEstimate:{...draft.initialAdvanceEstimate!,source:e.target.value}})}/></label>
       </div>
      </>}
      </details>
     </div>
     {editable&&<div className="tax-cluster">
      <label className="tax-confirm"><input id="tax-confirm" type="checkbox" checked={ack} disabled={check.length>0} onChange={e=>setAck(e.target.checked)}/>{t.confirm}</label>
      <div className="finance-form-footer"><button className="secondary-button" type="submit" value="draft">{t.save}</button>
       <button className="primary-button" type="submit" value="reviewed" disabled={!ack||check.length>0}><Icon name="check"/>{t.review}</button></div>
     </div>}
    </fieldset>
   </form>
   <div className="tax-rail">
    <DddDownloadStatus root={root} year={year} revision={loaded.revision} locale={locale} dirty={dirty} historical={revision!==null}
      reviewed={loaded.status==='INPUTS_REVIEWED'} active={active} canWrite={canWrite}/>
    <DddFieldMap year={year} inputs={draft} dirty={dirty} revision={loaded.revision} locale={locale}/>
    <div className="paper-card"><header className="paper-heading"><h2>{t.history}</h2></header>
     {active&&!dirty&&!busy&&loaded.revision>1&&<TaxRevisionComparison key={year+':'+loaded.revision} root={root} saved={loaded} locale={locale}/>}

     {historyError?<p role="alert">{t.error}</p>:!history?<p>{t.loading}</p>:history.items.length?<ul className="tax-history">
      {history.items.map(x=><li key={x.revision}><button type="button" className="document-row" disabled={busy} onClick={()=>openRevision(x.revision)}>
       <span><strong>{t.revision} {x.revision}</strong><small>{formatHistory(x.recordedAt)}</small></span><span>{t[x.status]}</span></button></li>)}
     </ul>:<p>{t.noHistory}</p>}
     <div className="document-pagination">
      {revision!==null?<button className="secondary-button" type="button" disabled={busy} onClick={()=>openRevision(null)}>{t.latest}</button>:null}
      {pastPages.length>0&&<button className="secondary-button" type="button" onClick={()=>setPastPages(p=>p.slice(0,-1))}>{t.newer}</button>}
      {history?.nextBefore&&<button className="secondary-button" type="button" onClick={()=>setPastPages(p=>[...p,history.nextBefore!])}>{t.older}</button>}
     </div>
    </div>
   </div>
  </div>}
  <FilingArchive key={org+'-filings-'+year} org={org} year={year} revision={loaded?.year===year?loaded.revision:0} locale={locale} canWrite={canWrite} active={active} onDirtyChange={setArchiveDirty}/>
 </section>;
}
