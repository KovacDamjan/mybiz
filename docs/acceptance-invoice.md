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
