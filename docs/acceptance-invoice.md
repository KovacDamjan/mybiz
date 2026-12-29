# Preizkus izdaje računa na Synologyju

V obstoječem zasebnem testnem stacku posodobi samo sliki v Portainerju.
Za ta potek ni treba spreminjati YAML-a ali nastavitve `MYBIZ_TEST_ISSUANCE`.
V Računih izberi vzorčnega kupca in storitev, preveri tudi datum storitve,
nato odpri predogled in izberi **Preglej in izdaj račun**. Po potrditvi se
račun oštevilči, zaklene in ponudi PDF. PDF je iz shranjenega posnetka in
je znova na voljo po ponovnem odprtju. Potrditev po spremenjenih podatkih
ne velja; predogled je treba osvežiti.

Ta pot uporablja ista preverjanja in iste podatke za postavitev kot
pripravljeni potek za domači račun brez obračunanega DDV z bančnim
nakazilom. Uporabi samo izmišljene podatke in zanje nastavi ustrezen
vzorčni profil izdajatelja in kupca. Trenutno ta pot ne podpira
izdajatelja z obračunanim DDV, e-računov ali uradnega izvoza DDD-DDD.

Številka je v ločeni seriji TEST in PDF je označen kot neveljaven.
Izdaja ničesar ne pošlje kupcu ali FURS, ne ustvari veljavnega dokumenta
in ne porabi uradne številke. Stara testna izdaja ostane berljiva.
Začetek poslovne uporabe in poznejše čiščenje testnih podatkov sta
ločena koraka; namestitev ne izbriše nobenega obstoječega podatka.

## VAT-inclusive domestic invoice flow

- With the seller's tax status resolved, recurring invoice work does not ask the owner to confirm VAT again. With no reliable seller VAT status, the screen identifies the issuer details to check; absence from the public VAT list is not proof of an exemption.
- The service catalog offers the Slovenian VAT rate list and stores an optional default with each service. The invoice copies that default to the line, allows a line-specific override, and keeps saved line data independent of later catalog changes. A verified small-business exemption does not charge VAT, even if a catalog service has a taxable default.
- In the invoice editor the entered unit price is final. A €122.00 line at 22% gives €100.00 before VAT, €22.00 VAT and €122.00 payable; it does not produce €148.84. Render rates and amounts independently for mixed-rate invoices, and preserve the gross total after line and document discounts. The permitted domestic rates and the method for extracting VAT from an amount that includes it are defined in [ZDDV-1, Article 41](https://pisrs.si/Pis.web/pregledPredpisa?id=ZAKO4701) and the [implementing regulation, Article 41](https://pisrs.si/Pis.web/pregledPredpisa?id=PRAV7542). The issuer is responsible for a reduced rate applying to the specific service.
- VAT is not a per-invoice checkbox. Unresolved rates block issuance, not draft editing. Preview stays editable; issuing is one explicit action in the final review. Existing issued originals, numbering and amounts do not change. Previously saved pre-VAT-price drafts remain in their original calculation mode.
- The annual business overview shows actual issued invoices and their gross amounts in the issue year, with a link to the locked invoice. Relevant FURS revenue candidates use net amounts and remain subject to the separate annual reconciliation; test issues and drafts never count.

## Confirm the supported live recipient and payment route (V38)

The live review includes one explicit, initially unchecked statement. Check
the customer in the official UJP recipient list and confirm the business is
outside the mandatory structured e-invoice route and the payment is direct
bank transfer. If the recipient or payment method is unknown or unsupported,
do not confirm; no legal number or PDF is created. The server requires the
explicit confirmation, records it in the new immutable original snapshot, and
does not automatically send an invoice or verify the UJP registry. Earlier
originals remain unchanged. V38 changes the booking function signature, so
restoring older backend code requires the compatible pre-upgrade backup.
