# Preprost potek v MyBiz

Glavni meni ima tri strani: **Računi**, **Storitve** in **Letni obračun**.
Poslovni podatki, partnerji in varnost so pod **Nastavitve**. Dodatna
orodja ostanejo na voljo tam, obstoječi zapisi in povezave se ne brišejo.

1. V **Storitve** dodaj naziv in ceno. MyBiz predlaga šifro in po potrebi
   v isti transakciji ustvari privzeto mersko enoto. Enoto lahko zamenjaš.
2. V **Računi → Pripravi račun** izberi kupca. Rok plačila se izračuna iz
   partnerjevih nastavitev. Izberi storitev, da se prenesejo naziv, cena in
   enota, nato preveri **Shrani in odpri predogled**. Ročna postavka je še
   vedno na voljo. Izbira predpripravljene storitve nadomesti prvo prazno
   postavko, ne pa tvojih vnosov.
3. Na namestitvi z izmišljenimi podatki omogoči `MYBIZ_TEST_ISSUANCE=true`.
   Na shranjenem predogledu izberi **Pripravi testni PDF**, nato
   **Prenesi testni PDF**. Testni dokument ima ločeno številčenje in
   vidno oznako, da ni veljaven račun. Ne pošiljaj ga kupcem kot pravega
   računa. Potrditev statusa DDV za test ni potrebna.
4. V **Letni obračun** sta podatkovni pregled DDD-DDD in pregled leta.
   Uradni XML in prava izdaja računov v tej preizkusni izdaji nista
   omogočena. Aktivacija poslovne izdaje in prehod na čisto bazo se opravita
   posebej, šele po varnostni kopiji in potrditvi lastnika.

Na Synologyju ohrani isti stack, obstoječi volumen, gesla, DSM in
nastavitev omrežja osveževalnika FURS. Poznejše izdaje aplikacije
pridejo kot `latest`; ob spremembi Compose je potrebno enkratno
uskladiti ustrezen del konfiguracije.

## Samodejna nastavitev DDV

MyBiz uporabi davčno številko iz podatkov izdajatelja in preveri lokalni
indeks javnega vira FURS. Pozitiven vpis (redna, posebna ali skupinska
identifikacija) lahko prvič samodejno nastavi kot »Drug status DDV«.
Izrecno shranjenih nastavitev ne prepisuje. Če zadetka ni ali vir ni
dostopen, statusa ne spreminja. Oprostitve, vrste zavarovanja (popoldanski
s.p.) in davčne obravnave posamezne transakcije ne ugotavlja po številki.
