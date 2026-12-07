# Preprost potek v MyBiz

V glavnem meniju so neposredno dostopni vsi razdelki, vključno s **Podatki podjetja**, **Partnerji**, **Šifrantom** in **FURS**.

1. V **Šifrantu** dodaj naziv in ceno. MyBiz predlaga šifro in po potrebi
   v isti transakciji ustvari privzeto mersko enoto. Enoto lahko zamenjaš.
2. V **Računi → Pripravi račun** izberi kupca. Rok plačila se izračuna iz
   partnerjevih nastavitev. Izberi storitev, da se prenesejo naziv, cena in
   enota, nato preveri **Shrani in odpri predogled**. Ročna postavka je še
   vedno na voljo. Izbira predpripravljene storitve nadomesti prvo prazno
   postavko, ne pa tvojih vnosov.
3. Na shranjenem osnutku izberi **Prenesi PDF osnutka**. Za oštevilčen
   testni račun uporabi **Preglej in izdaj račun** in po potrditvi **Prenesi PDF**.
   Dodatna nastavitev ni potrebna. Noben od teh PDF-jev ni veljaven račun.
4. V **FURS** sta podatkovni pregled DDD-DDD in pregled leta.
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
