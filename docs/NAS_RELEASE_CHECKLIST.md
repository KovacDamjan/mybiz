# MyBiz: pogoji za prvo namestitev na Synology

**Stanje 4. 12. 2026: razvojna različica, še ne za poslovno uporabo.**
Cilj je ena namestitev v Portainerju, en lastnik, ena trajna baza in dostop
prek zasebnega HTTPS. Lastnik namestitev izvede sam. Preizkusi z vzorčnimi
podatki, obnovitev in preizkus uvoza v eDavke ne zahtevajo drugega strežniškega
okolja na Synologyju.

| Pred izdajo | Preverljiv pogoj |
| --- | --- |
| Računi in popravki | Potrjena pravila za podprte domače račune, jasen sklic dobropisa na izvirnik in spremenjene postavke, nespremenljivost po izdaji, števec ter sočasni poskusi in ponovitve. Skupni pregled osnutkov dobropisov še ne knjiži. Preveriti je treba kumulativni limit tudi proti že knjiženim dobropisom ter učinek na odprte postavke in vračila. |
| Plačilni podatki in dostava | Usklajeni prejemnik, referenca in znesek na PDF-ju ter uspešno odčitavanje UPN z zaslona in izpisa z vzorčnimi podatki. Ločeno odobriti morebitni poštni račun in preizkus dejanske dostave; lokalni test ne pošilja zunaj. |
| Letni DDD-DDD | Obrazec za potrjeno davčno obdobje, neodvisno preverjen izračun, priloge in usklajen vir prihodkov. Za XML: uporabiti shemo za zadevno obdobje in dokazati uvoz sintetičnega vzorca v uradnem testnem okolju, brez dejanske oddaje. |
| Namestitveni paket | Določena različica in nespremenljivi identifikatorji slik za Synology, ena definicija Compose, trajen zasebni prenos z manifestom točnih digestov, zasebne skrivnosti, svež preizkus varnostne kopije in neodvisne obnove. Preveriti tudi povezavo med oznakama `:latest` in preverjenima digestoma. Ponoviti osnovne preizkuse dostopnosti in uporabnosti pred izdajo. |
| Potrditev po namestitvi | Lastnik po [vodniku](DEPLOYMENT.md) preveri [omejitev neposrednega HTTP dostopa](PORTAINER_PACKAGE.md#zahteve-za-končno-predajo-prek-zasebnega-ghcr), zasebni HTTPS, prijavo in TOTP, trajnost podatkov po ponovnem zagonu, kopijo zunaj NAS-a in postopek za vrnitev na prejšnjo različico. Šele nato začne uporabljati prave podatke. |

[Seznam zahtev in dokazil](ACCEPTANCE.md) ostaja merilo za celotno izdajo;
ta tabela opredeljuje zaporedje zaključnih preverjanj in ne oži obsega.

## Preizkus uporabnikovega postopka tik pred predajo

V ločenem okolju s končnimi slikami ustvari storitev v šifrantu, jo dodaj
na račun in ročno spremeni eno postavko računa. Zaključi vzorčni preizkus
izdaje, nato spremeni ceno storitve v šifrantu; na že izdanem vzorčnem
dokumentu se prvotna postavka in znesek ne smeta spremeniti. Preveri še,
da novi osnutek iz šifranta dobi novo ceno. Ponovi na telefonu in namizju.
Poveži dokaz s točnim manifestom izdaje, ne z drugim razvojnim paketom.

## Odvisnost pri eDavkih

V [uradnem seznamu shem](https://edavki.durs.si/EdavkiPortal/OpenPortal/Pages/Technicals/FormsXml.aspx)
je bila 4. 12. 2026 za DDD-DDD navedena shema v11 z zadnjim podprtim datumom
obdobja 31. 12. 2026. Te sheme ne smemo samodejno uporabiti za leto 2027.
[FURS](https://www.gov.si/novice/2026-10-16-ugotavljanje-davcne-osnove-z-normiranimi-odhodki-v-letu-2026-v-povezavi-z-interventivnim-zakonom-ziurs/)
opozarja, da bi ob uveljavitvi ZIURS njegove določbe vplivale tudi na leto
2026. Pred sprostitvijo pravila za zadevno leto ponovno preverimo veljavno
besedilo in navodila. Zbiranje podlag, uskladitve in interna poročila lahko
napredujejo ločeno; niso dokaz pripravljenosti uradnega obračuna.


## Preverjeno v ločenem okolju

[Preizkusi CI](https://github.com/KovacDamjan/mybiz/actions/runs/47413623714)
so uspešni v obeh načinih, z vklopljeno in izklopljeno testno izdajo.
Preverjeni so ločeni zneski odprtih terjatev in zapadlega dela, dvojezični
mobilni pregled ter interni letni PDF, CSV in Excel. Nobeden ni uradni
DDD-DDD. [Prehod na Synology pilot](https://github.com/KovacDamjan/mybiz/actions/runs/47339570632)
je bil preizkušen v laboratoriju na istem omrežju 172.26.0.0/16, z istim
trajnim volumnom in brez ročnih pravil za komunikacijo med vsebniki.
Lastnikova prijava in ponovni zagon na dejanskem NAS-u še nista potrjena.
Pilot uporablja samo izmišljene podatke in ni paket za poslovno izdajo. [Preizkus trenutnih razvojnih slik](https://github.com/KovacDamjan/mybiz/actions/runs/47491561817) je v isti postavitvi potrdil zasebni HTTPS, ohranitev vzorčnih podatkov po ponovni postavitvi in nedostopnost baze ter API-ja neposredno z omrežja. Slike niso bile objavljene in NAS ni bil spremenjen.

Preizkus paketa pred in po vrnitvi ponovno odpre vzorčni davčni dosje prek
HTTPS: preveri starejši pregled, zadnji osnutek, razveljavitev lokalnega
arhivskega zapisa in točno vsebino priponke. Pri tem ne uporablja eDavkov,
pravih podatkov ali lastnikovega NAS-a.
