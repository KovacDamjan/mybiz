# MyBiz na Synologyju: preizkus TEST

Samo za izmišljene podatke. Testni računi imajo številko TEST in niso veljavni.
Prava izdaja, pošiljanje in uradni izvoz DDD-DDD ostanejo izklopljeni.
Shema v11 se nanaša na leto 2026; ne nalagaj vzorčnih podatkov v prave eDavke.

1. Shrani YAML in varnostno kopijo obstoječe namestitve, če jo imaš. V
   Portainerju ne briši obstoječega stacka, baze, nastavitev ali volumna
   `mybiz_data`. Na `172.26.0.0/16` naj hkrati teče samo en MyBiz.
2. V Portainerju ustvari nov prazen volume `mybiz_trial_data`. V oknu
   za urejanje stacka uporabi `portainer.test.compose.yml` in zasebni
   register MyBiz GHCR. Če isti subnet še zaseda obstoječi stack, preizkusa
   ne zaženi, dokler ni urejen nedestruktiven prehod; ne odstranjuj aktivnih
   omrežij.
3. V okoljske spremenljivke preizkusa vnesi nova `DB_PASSWORD`,
   `MYBIZ_TOTP_KEY` (32 naključnih bajtov v base64), `MYBIZ_OWNER_USERNAME`,
   `MYBIZ_OWNER_PASSWORD` in izmišljeno `MYBIZ_ORGANIZATION_NAME`. Gesel in
   ključev ne pošiljaj po klepetu. Slike se prenesejo iz GHCR, ročno kopiranje
   ni potrebno. Noben vsebnik nima javno objavljenih vrat.
4. DSM naj obstoječ zasebni HTTPS za MyBiz usmeri na HTTP
   `172.26.0.2:8080`. Prijavi se, ustvari izmišljenega kupca in osnutek računa
   ter izberi testno izdajo. PDF mora imeti oznako TEST. Preveri še interni
   davčni pregled; ne pričakuj uradnega XML-ja.
5. Preizkusne podatke pusti ločene. Tega volumna ali njegovih računov ne
   prenesi v poslovno namestitev. Prejšnjih nastavitev in podatkov ne spreminjaj.
