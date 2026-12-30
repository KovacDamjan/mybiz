# Izdaja računa na Synologyju

MyBiz uporablja en produkcijski stack. Z obstoječim trajnim volumnom
najprej preveri varnostno kopijo in posodobi preverjeni sliki v Portainerju.
V Računih izberi dejanskega kupca in storitev, preveri datum storitve,
nato izberi **Izdaj** in v končnem predogledu **Izdaj račun**. Računu
se v isti transakciji dodeli uradna številka, zaklene se in shrani izvirni
PDF. Ponovno odpiranje ne spremeni izvirnika. Če se je vsebina med
predogledom in izdajo spremenila, osveži predogled.

Podprti so domači računi v EUR z bančnim nakazilom, s potrjenim
ustreznim statusom DDV. MyBiz ne pošilja računa sam, ne predloži ga
FURS in ne nadomešča posebnih poti za e-račune. Ne izdajaj izmišljenih
računov na produkciji. Sintetični preizkusi se izvajajo v CI.
Stare testne izdaje ostanejo ločene in brez vpliva na uradno številčenje;
posodobitev ne briše podatkov.

## VAT-inclusive domestic invoice flow

- With the seller's tax status resolved, recurring invoice work does not ask the owner to confirm VAT again. With no reliable seller VAT status, the screen identifies the issuer details to check; absence from the public VAT list is not proof of an exemption.
- The service catalog offers the Slovenian VAT rate list and stores an optional default with each service. The invoice copies that default to the line, allows a line-specific override, and keeps saved line data independent of later catalog changes. A verified small-business exemption does not charge VAT, even if a catalog service has a taxable default.
- In the invoice editor the entered unit price is final. A €122.00 line at 22% gives €100.00 before VAT, €22.00 VAT and €122.00 payable; it does not produce €148.84. Render rates and amounts independently for mixed-rate invoices, and preserve the gross total after line and document discounts. The permitted domestic rates and the method for extracting VAT from an amount that includes it are defined in [ZDDV-1, Article 41](https://pisrs.si/Pis.web/pregledPredpisa?id=ZAKO4701) and the [implementing regulation, Article 41](https://pisrs.si/Pis.web/pregledPredpisa?id=PRAV7542). The issuer is responsible for a reduced rate applying to the specific service.
- VAT is not a per-invoice checkbox. Unresolved rates block issuance, not draft editing. Preview stays editable; issuing is one explicit action in the final review. Existing issued originals, numbering and amounts do not change. Previously saved pre-VAT-price drafts remain in their original calculation mode.
- The annual business overview shows actual issued invoices and their gross amounts in the issue year, with a link to the locked invoice. Relevant FURS revenue candidates use net amounts and remain subject to the separate annual reconciliation; test issues and drafts never count.
