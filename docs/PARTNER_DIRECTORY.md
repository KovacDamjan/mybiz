# Predizpolnjevanje slovenskih poslovnih partnerjev

Pri novem partnerju s slovensko osemmestno davčno številko (vnos s predpono
SI ali brez nje) se po kratkem premoru poišče točen zadetek in dopolni prazna
polja: naziv, matično številko, naslov ter poštno številko in kraj, kadar je
razdelitev naslova jasna. Vnos ostane osnutek; ročni podatki se ne prepišejo.
Če zadetka ni ali vir ni na voljo, je ročni vnos še vedno mogoč. Predizpolnitev
ne ugotavlja statusa DDV in ni neodvisna potrditev poslovnega naslova.

Vir: [FURS, seznama pravnih oseb in fizičnih oseb, ki opravljajo dejavnost](https://www.fu.gov.si/e_storitve/seznami_davcnih_zavezancev),
objavljena prek [OPSI, CC BY 4.0](https://podatki.gov.si/dataset/seznam-davcnih-zavezancev).
Objavljeni podatki so pretvorjeni v lokalni indeks. Zasebnih davčnih številk
strank, obrazcev in prijavnih podatkov osveževalnik ne pošilja zunaj NAS-a.
Za status DDV osveževalnik prebere tudi javni seznam DDV fizičnih oseb.
Iz njega shrani le oznako za davčne številke, ki se ujemajo s poslovnim
seznamom oseb z dejavnostjo; druga imena, naslovi in vpisi se ne shranijo.

Za Portainer uporabi celotni `deploy/portainer.synology.compose.yml` v
istem obstoječem zasebnem stacku. Po tem enkratnem prehodu lahko
preverjene nadgradnje aplikacije preneseš z **Update the stack → Re-pull
image**. Backend, frontend in osveževalnik uporabljajo isti kanal `latest`,
PostgreSQL pa ostaja pripet na nespremenljiv digest. Dodatni vsebnik nima javnih vrat, ne
dostopa do baze, ne deli aplikacijskega omrežja in uporablja le ločeno
omrežje za izhodne HTTPS prenose javnih seznamov. MyBiz bere skupni indeks
samo za branje. Ne spreminjaj volumna baze niti nastavitev DSM. Ob izpadu vira
se prejšnji indeks ohrani, vendar se po sedmih dneh ne uporablja več.
