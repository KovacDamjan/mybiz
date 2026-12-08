import type {Locale} from './i18n';

export type VatRateCode='STANDARD_22'|'REDUCED_9_5'|'SUPER_REDUCED_5'|'SMALL_BUSINESS_EXEMPT';
export type VatRates={rates:{code:VatRateCode;percent:string|null}[];issuerVatMode:'REGISTERED'|'EXEMPT'|'UNVERIFIED'};
export const unresolvedVatRates:VatRates={rates:[],issuerVatMode:'UNVERIFIED'};
export const vatLabel=(code:VatRateCode,locale:Locale)=>({
 STANDARD_22:'22 %',
 REDUCED_9_5:locale==='sl'?'9,5 %':'9.5 %',
 SUPER_REDUCED_5:'5 %',
 SMALL_BUSINESS_EXEMPT:locale==='sl'?'Brez DDV (oprostitev za male zavezance)':'No VAT (small-business exemption)'
}[code]);
export const vatUi={
 sl:{rate:'Stopnja DDV',catalog:'Šifrant davčnih stopenj',grossPrice:'Končna cena (EUR)',grossUnit:'Končna cena na enoto (EUR)',netUnit:'Cena na enoto brez DDV (EUR)',gross:'Za plačilo (EUR)',unspecified:'Izberi stopnjo',automatic:'Brez privzete stopnje',exempt:'Brez DDV po statusu izdajatelja',old:'Ta osnutek uporablja prejšnji način vnosa cen brez DDV.',convert:'Uporabi vnesene zneske kot končne cene',confirmConvert:'Vnesene cene bodo postale končne, zato se lahko spremeni znesek za plačilo. Želiš nadaljevati?',explain:'Vnesi končno ceno. Če se DDV obračuna, je že vključen.'},
 en:{rate:'VAT rate',catalog:'VAT rate catalog',grossPrice:'Final price (EUR)',grossUnit:'Final unit price (EUR)',netUnit:'Unit price excluding VAT (EUR)',gross:'Amount due (EUR)',unspecified:'Select a rate',automatic:'No default rate',exempt:'No VAT under issuer status',old:'This draft still uses the older VAT-exclusive price entry.',convert:'Treat entered amounts as final prices',confirmConvert:'The entered prices will become final prices, so the amount due may change. Continue?',explain:'Enter the final price. Any applicable VAT is already included.'}
};
