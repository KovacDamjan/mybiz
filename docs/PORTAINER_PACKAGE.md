# MyBiz: paket za eno namestitev v Portainerju

**Ne za poslovno uporabo.** Oznaka `production_release=not_authorized` v
`BUILD.info` pomeni, da pravi poslovni podatki, izdaja in oddaja še niso
odobreni. Paket `deployment_scope=isolated-ci` je le za avtomatske preizkuse
in ni za NAS. Posebej predani paket `deployment_scope=synthetic-private-nas`
lahko lastnik uporabi za eno zasebno namestitev in preizkus z izmišljenimi
podatki. Uporablja prazno podatkovno zbirko in izklopljeno izdajanje računov.
To ni končna izdaja. [Pogoji za izdajo](https://github.com/KovacDamjan/mybiz/blob/develop/docs/NAS_RELEASE_CHECKLIST.md).

## Zasebni register in oznaki latest

Pri različici za zasebni GHCR lahko uporabita frontend in backend oznako
`:latest`, ki jo GitHub premakne le ob izrecni predaji in preverjenih
nespremenljivih slikah iz [seznama pilotnih slik](../deploy/nas-pilot-latest.txt).
To ni povezava s poljubnimi razvojnimi spremembami. PostgreSQL naj ostane
pripet na točen digest. Pri naslednji posodobitvi v Portainerju izberi
ponovni prenos slik in posodobi obstoječi stack; samodejna posodobitev na
NAS-u ni vklopljena. Pred posodobitvijo backenda z migracijo izdelaj
varnostno kopijo in preveri postopek obnove.

## Kaj vsebuje potrjeni paket

- `BUILD.info` navaja točen Git commit in arhitekturo. Synology DS425+
  uporablja 64-bitni Intel in ciljni paket je `linux/amd64`.
  [Specifikacija DS425+](https://www.synology.com/en-global/products/DS425%2B?tab=specs)
- `images.tar.gz` vsebuje točne tri slike, ki jih je uporabil CI.
  `IMAGE_IDS` in `SHA256SUMS` omogočata preverjanje naloženih slik, konfiguracije
  in drugih datotek. Stack slik ne prenaša in jih ne prevaja na NAS-u.
- `portainer.compose.yml` določa en stack s tremi vsebniki in eno zunanjo
  trajno podatkovno zbirko. Noben vsebnik nima objavljenih vrat. Spletni
  vhod je na notranjem Dockerjevem omrežju, dosegljiv z gostitelja za
  prehod prek DSM HTTPS.
- Vodnik za [kopiranje in obnovo](BACKUP_RESTORE.md) je v paketu in je vključen v preverjanje kontrolne vsote.
- V paketu ni gesel, ključev, poslovnih podatkov ali varnostne kopije.

## Namestitev na NAS po predaji točnega paketa

1. Prenesi točni paket iz zasebne predaje; ne uporabi kar zadnje razvojne
   veje ali CI artefakta. V razširjeni mapi preveri `sha256sum -c SHA256SUMS`
   in dogovorjeni obseg v `BUILD.info`. Če karkoli ne ustreza, ne nadaljuj.
2. Slike enkrat naloži s `sudo docker image load -i images.tar.gz` in preveri
   z `sudo sh scripts/verify-portainer-images.sh`. Za novo prazno namestitev
   v Portainerju ustvari imenovani volume `mybiz_data`, če ga še ni.
   Pri nadgradnji uporabi obstoječi volumen; ne briši ga.
3. Na lokalnem **Docker Standalone** v Portainerju odpri **Stacks → Add stack
   → Web editor**, določi ime `mybiz` in vanj vstavi `portainer.compose.yml`.
   [Portainerjeva navodila](https://docs.portainer.io/user/docker/stacks/add)
4. V istem stacku zasebno nastavi močno unikatno `DB_PASSWORD`, naključni
   `MYBIZ_TOTP_KEY` (32 naključnih bajtov v base64), prvo uporabniško ime,
   začetno geslo in ime organizacije s spremenljivkami
   `MYBIZ_OWNER_USERNAME`, `MYBIZ_OWNER_PASSWORD` in
   `MYBIZ_ORGANIZATION_NAME`. Geslo baze in ključ TOTP shrani ločeno od
   varnostne kopije. Ne zapisuj ju v Compose, Git ali sporočilo. Po prvi
   prijavi in potrditvi lastnika odstrani tri začetne spremenljivke, ne
   pa gesla baze ali ključa TOTP, in ponovno ustvari vsebnike brez brisanja
   volumna. Ne uporabi samodejnega osveževanja slik.
5. Pred zagonom preveri, da notranja mreža `172.30.252.0/28` ni v uporabi
   v nobeni obstoječi Docker, LAN ali VPN poti. Če se prekriva, izberi drug
   prost subnet in v stacku skupaj nastavi `MYBIZ_WEB_SUBNET`,
   `MYBIZ_WEB_DYNAMIC_RANGE` ter `MYBIZ_FRONTEND_IP`. Fiksni naslov frontenda
   mora biti znotraj te mreže, a zunaj dinamičnega razpona.
6. V DSM nastavi zasebni HTTPS reverse proxy na **HTTP 172.30.252.2:8080**
   (oziroma izbrani `MYBIZ_FRONTEND_IP`) in zaupanja vreden certifikat.
   Notranji most omogoča dostop z gostitelja brez objave vrat; s tem se
   izognemo tudi omejitvi z vezavo objavljenih vrat na localhost pri
   starejšem Dockerju. Ne odpiraj vrat na usmerjevalniku. Pred uporabo
   preveri, da drugi LAN odjemalec ne more neposredno na notranji HTTP
   in da pride do MyBiza le prek namenskega zasebnega HTTPS. Preveri še
   TOTP in obnovitvene kode, izvoz kopije in trajnost podatkov po ponovnem
   zagonu. Ta preizkus na Synologyju ni bil opravljen v CI.
   [Notranja omrežja Docker](https://docs.docker.com/reference/cli/docker/network/create/#network-internal-mode---internal)
   · [DSM reverse proxy](https://kb.synology.com/en-me/DSM/help/DSM/AdminCenter/system_login_portal_advanced)

## Kopije in vrnitev na prejšnjo različico

Pred nadgradnjo z natančnim imenom vsebnika baze izvedi
`sudo sh scripts/backup-database.sh IME_VSEBNIKA_BAZE POT_DO_KOPIJ`.
Preverjeno kopijo in kopijo zunaj NAS-a hrani s podatki o različici; ključ
TOTP in gesla hrani ločeno. Preizkus obnovitve izvedi na drugem, začasnem
računalniku z Dockerjem, z zaupanja vrednim lastnim arhivom in sliko
`postgres:17-alpine` na tem računalniku: `sh scripts/verify-restore.sh
POT_DO_KOPIJE`. Ta ukaz ni živa obnovitev.
[Postopek kopiranja in obnove](https://github.com/KovacDamjan/mybiz/blob/develop/docs/BACKUP_RESTORE.md)

Če nova različica potrebuje migracijo baze, starejših slik ne zaganjaj na
že spremenjeni bazi. Pred vrnitvijo preveri združljivost ali obnovi preverjeno
prednadgradno kopijo v ločen trajni volumen; prvotnega ne prepiši. Ohraniti
je treba tudi pravilen ključ TOTP in prejšnji točen paket.


Pri [preizkusu vrnitve v ločenem okolju](BACKUP_RESTORE.md#portainer-rollback-check-disposable-docker-only)
namerno odpove kandidat po vzorčni spremembi baze. Prejšnje točne slike
morajo nato delovati s potrjeno kopijo na drugem, praznem volumnu.
Prek HTTPS se ponovno preverijo osnutek računa, pregledana davčna različica
in poznejši osnutek, razveljavljen lokalni arhivski zapis ter nespremenjene
bajtne vrednosti njegove sintetične priponke. Prenos brez prijave mora
ostati zavrnjen, izvoz DDD-DDD pa onemogočen.
To ni samodejna obnova na Synologyju niti zagotovilo, da je vsaka prihodnja
migracija združljiva s prejšnjimi slikami.

## DSM požarni zid po ponovnem ustvarjanju stacka

Če je PostgreSQL zdrav, backend pa se ponovno zaganja z `08001` /
`Connect timed out`, najprej preveri dejanski promet. Na konfiguraciji
pilota `my-biz` je DSM veriga `FORWARD_FIREWALL` pred običajnim Dockerjevim
preverjanjem. Ponovna postavitev lahko ustvari drug most in drugačne
naslove, zato začasna pravila s starimi naslovi prenehajo delovati.

[Namenska skripta za ta stack](../deploy/synology-mybiz-firewall.sh) poišče
aktualne vsebnike in notranja mostova. `--check` je samo za branje.
`--apply` doda označena, ozka pravila za frontend → backend (8080) in
backend → baza (5432) ter njune odgovore. Vsako velja znotraj pravega
mostu in promet vrne v obstoječe Dockerjeve verige; ne objavi vrat.
`--remove` odstrani le lastna zapomnjena pravila. Skripta ne spreminja
stacka, volumna, poverilnic, reverse proxyja ali pravil za druge storitve.

Skripto preglej, shrani v mapo, v katero lahko piše samo skrbnik, in na
NAS-u najprej preizkusi `sudo sh /POT/synology-mybiz-firewall.sh --check`,
nato `--apply`. Pred periodičnim zagonom preveri delujoč MyBiz in uporabi
kopijo skripte v mapi, v katero lahko piše samo root. Pri obnovi DSM pravil
ali ponovni postavitvi lahko isti ukaz ponoviš; ne naredi dvojnikov. Po
lastnikovi potrditvi se lahko isti `--apply` nastavi v
[DSM Task Schedulerju](https://kb.synology.com/en-uk/DSM/help/DSM/AdminCenter/system_taskscheduler).
Ne shranjuj in ne obnavljaj celotnega požarnega zidu zaradi MyBiza.
Simulacijski test ne nadomesti preizkusa na dejanskem NAS-u.
