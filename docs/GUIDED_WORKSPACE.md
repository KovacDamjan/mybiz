# Preprost potek v MyBiz

V glavnem meniju so neposredno dostopni vsi razdelki, vključno s **Podatki podjetja**, **Partnerji**, **Šifrantom** in **FURS**.

1. V **Šifrantu** dodaj naziv in ceno. MyBiz predlaga šifro in po potrebi
   v isti transakciji ustvari privzeto mersko enoto. Enoto lahko zamenjaš.
2. V **Računi → Pripravi račun** izberi kupca. Rok plačila se izračuna iz
   partnerjevih nastavitev. Izberi storitev, da se prenesejo naziv, cena in
   enota, nato preveri **Shrani in odpri predogled**. Ročna postavka je še
   vedno na voljo. Izbira predpripravljene storitve nadomesti prvo prazno
   postavko, ne pa tvojih vnosov.
3. Račun pripravi z dejanskimi podatki izdajatelja in kupca. Izberi
   **Izdaj**, preveri končni predogled in izberi **Izdaj račun**. MyBiz
   dodeli uradno zaporedno številko, shrani nespremenljiv izvirnik PDF
   in ponudi prenos. Podprti so domači računi v EUR z bančnim nakazilom.
   Pošiljanje kupcu je ročno. PDF osnutka še ni izdan račun.
4. V **FURS** sta podatkovni pregled DDD-DDD in pregled leta. Uradni
   XML ostaja ločen: ne izvažaj podatkov kot veljaven uradni obrazec,
   dokler ustrezna shema za davčno leto ni preverjena.
   
Obstoječi testni računi ostanejo v ločenem arhivu in ne štejejo med
prave izdane račune. Produkcijska namestitev ne potrebuje testne izdaje
ali drugega stacka. Posodobitev ne briše podatkov.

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
