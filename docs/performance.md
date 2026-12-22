# Teljesítmény gyenge készüléken

## 3.0.0: a pályák

- A talaj egyetlen magasság-textúra a GPU-n, 64 m-es darabokban, négy részletességgel (150 / 320 / 640 m-től ritkább), példányosítva: az egész domborzat 4 rajzhívás. Könnyített eszközön (`pp.lite` 2, 3) a váltás 0,65, illetve 0,45-ször közelebb van.
- Barlang, híd, hurok, szikla: darabolva, a képen és a ködön kívüliek kimaradnak. A fák 88 m-ig teljesek, onnan ugyanaz a fa kevesebb lappal (100–150), kb. 180 m-től még kevesebbel (kb. 50) látszik, ligetenként és fajonként egy hívással.
- Az ütközés egy rácsból keres: egy orb 120 al-lépése másodpercenként összesen kb. 0,02 ms képkockánként egy asztali magon, három ellenféllel 0,05–0,1 ms.
- Egy pálya felépítése kb. 1 s asztali magon (telefonon több), háttérszálon, a kártyák lapozásakor; egyszerre legfeljebb két pálya van a memóriában.
- Versenyben nincs mélységélesség, és a mozgáselmosás csak nagy tempónál, halványan megy.

A kinézet és a hang változatlan; csak az fut le, ami látszik, és a terhelés-szabályzó gyorsabban reagál.

## 4.0.9: olcsóbb, ugyanaz a kép

- **Csak a látható fák** (a 4.0.8 utáni munka): a képen kívüli fák kimaradnak a rajzolásból (fánként egy dobozos ellenőrzés, a doboz csak a fa-hálók cseréjekor számolódik újra), árnyékot továbbra is vetnek; a közeli fák kerülnek előre (a takart lomb ki sem színeződik); előbb az erdő, aztán a talaj (a talaj csak ott árnyalódik, ahol kilátszik; Ghost alatt a régi sorrend).
- **Shader-mentés** (`GlUtil.binaryDir`): a lefordított programok a cache-be kerülnek (a kulcsban a forrás, a GPU és a driver), a második indítástól nincs fordítási akadás. Driver-frissítés után újrafordít; 300 fájl fölött a mappa ürül.
- **CPU-tipp** (`HintApi31`, Android 12+): a rendszer tudja, mennyi idő jut egy képkockára és mennyi kellett, így időben emeli az órajelet (kevesebb hirtelen lassú képkocka, kevesebb melegedés).
- **Egyenletes 30 fps** (`Scaler.steady30`): ha a legkisebb felbontáson, a legkönnyebb szinten (lite 4) is lassú, a futás 30 fps-en áll (a képernyő is 30 Hz-et kap), ami simább, mint a 40 és 55 közt ugráló kép. 2 percenként megpróbálja a 60-at; ha nem megy, a következő próbáig kétszer annyit vár (legfeljebb 8 percet). A szimuláció 30 fps-en ugyanúgy viselkedik (72 menetes ellenőrzés).
- **Kisebb képformátum** (`PostFx.setPacked`): könnyített eszközön (lite 2-től) a jelenet R11F_G11F_B10F formátumban (4 bájt/minta az RGBA16F 8 bájtja helyett: fele memória-forgalom); a bloom-lánc mindig így. Ahol az eszköz nem tud ebbe rajzolni, marad az RGBA16F.
- **Szemétmentes kapu**: a nappali kapu lyukának számítása (`holeBox`) nem foglal memóriát képkockánként. A használaton kívüli talaj-darabolás kódja törölve.

- **4.0.x (Follow orb):** az új ellenőrzések (sarokba szorulás, a nyílt út preferálása, a kitörés vonala) csak törzsek közelében vagy újratervezéskor futnak, a kitörés irányának keresése csak egy kitörés indulásakor; nincs új képkockánkénti foglalás, és nincs új render-menet, kivéve a Ghost átlátszást (az orbok és fényük még egyszer kirajzolva, csak amíg a Ghost tart).

- **Intró-előrejelzés** (`introForecastLead`): csak a futó előrejelzett pályájától 16 m-en belüli törzseket vizsgálja (`INTRO_FC_REACH`), és minden második előrejelzési lépést (0,2 s). Kb. 3-5x kevesebb számítás képkockánként az intró alatt, ugyanaz az eredmény (az orb két lépés között a törzs szélességénél jóval kevesebbet mozog).
- **Felbontás-skálázó** (`Scaler`): gyorsabb átlag (0,1), 0,7 s tartós lassulás után lép, a padló 0,8x sűrűség (volt 1,0). Alacsony memóriájú / kevés magos eszköz (`isLowRamDevice`, vagy <=4 mag és <=192 MB memóriaosztály) 1,0-n indul, nem 1,5-ön.
- **Hatás-szintek** (`pp.lite`): 1,5 s tartós lassulás után a legalacsonyabb felbontáson lép: 1 rövidebb fénysugár-menet, 2 nincs DoF/mozgáselmosás, 3 az árnyéktérkép minden 3. képkockán frissül (2 helyett). 8 s könnyű képkocka után egy szintet visszaad.
- Erős eszközön semmi sem lép be: a skálázó csak tartós lassulásra reagál.

## Teljes átnézés (kép-azonos megtakarítások)

- **Lit shader:** a lámpa és a helyi fények teljes megvilágítási modellje kimarad, ha a fragment a fény hatósugarán kívül van (a `falloff()` ott pontosan 0, a pocsolya-fény sugara kisebb a hatósugárnál), így a kép bitre ugyanaz. A helyi fény fák általi takarása (`trunkShadow`, 6 henger-teszt) a fényenként korábban kétszer futott a talajon, most egyszer.
- **Hang:** a hurok `AudioTrack`-je energiatakarékos módban fut (ritkább ébresztés, ugyanaz a hang); a hurok és a drón mintánkénti munkája már csak egy aluláteresztő és egy táblázatos limiter.
- Átnézve, már rendben volt: példányok kibocsátása (nincs allokáció, kihagyott árnyék-gyűjtés), módosítatlan sprite-építés, árnyék 2 képkockánként, fénysugár negyedfelbontáson + időbeli újrahasználat, SSAO fél felbontáson, bloom lépcsők, 30 fps menüben.

## A legnagyobb terhelések levétele (gyenge készülék)

A hatás-szintek sorrendje (`pp.lite`, mindig a legalacsonyabb felbontáson, tartós lassulásnál): 1 rövidebb fénysugár-menet és nincs fa-szél, 2 nincs DoF / mozgáselmosás és az ablakon kívüli, csak árnyékot vető fák fele kimarad, 3 árnyék minden 3. képkockán és a köd szélén (az elérés 85%-án túl) minden második fa nem rajzolódik (az árnyékuk marad), 4 nincs MSAA (`PostFx.setMsaa(1)`, a legnagyobb egyedi tétel). Gyenge készülék (kevés memória / mag) már a 2. szinten indul. Könnyű képkockák után (8 s) szintenként visszajön. Az orb hangja és működése nincs szinthez kötve: a szintek csak a képet érintik.

## Finomhangoló csúszkák

A csúszkák közepe (0) a tervezett erősség (1×), +100 a 1,5×. Lefelé az erősség a végtől mért távolság négyzetével esik (-50 → 0,25×), és -100-on pontosan 0: az effekt kikapcsol ("Off"), a hozzá tartozó passzok (bloom, árnyéktérkép, fénysugár, DoF, mozgáselmosás) le sem futnak (küszöb: 0,01). Régi mentett értékek (0,5×) a csúszkán kb. -29%-ra esnek.

## Automatikus beállítás az eszközhöz

A skálázó (felbontás + `pp.lite` szintek) már futás közben az eszközhöz állítja a terhelést; most a tanult szintet meg is jegyzi:

- Egy szint (felbontás, lite) 12 s stabil futás után a `perf` beállításokba kerül; a következő indulás onnan kezd, nem kell minden indításkor akadással újra megtanulnia. Mentés nélkül a gyenge-eszköz becslés (kevés memória / mag) dönt.
- Az indulás utáni 2,5 s (világépítés, shader-bemelegedés) nem számít bele a lassulásba.
- A mentett szint csak kiindulópont: a mentett felbontás fölé 120 s után újra felkapaszkodik, ha az eszköz bírja (pl. lehűlt), és 8 s könnyű képkocka után az effektek is visszajönnek szintenként. Ha romlik a helyzet (hő), újra lejjebb lép.
- A felhasználó csúszkái ettől függetlenül a kívánt erősséget adják; az automatika csak ezen felül vesz el, ha az eszköz nem bírja.

## Fák szele (Tree sway)

A szél a lombok mozgatása a csúcspont-shaderben (3 `sin` csúcspontonként, csak a fő passzban; az árnyék nem követi). CPU-t nem terhel, GPU-n kicsi, de gyenge (csúcspont-kötött) készüléken számít. Beállítás: Settings → "Tree sway" (alapból be). Az első low-end szint (`pp.lite` >= 1) magától is kikapcsolja, mert futás közben nem látszik.

## Menü

A főmenüben a kiválasztott módról egy sor leírás látszik. A Graphics blokk tartalmazza a "Tree sway" kapcsolót és egy állapotsort (`PerfStatus.eased`): "Auto: full quality" vagy "Auto: eased a little to keep it smooth", hogy a gyengébb telefonon lekapcsolt effektek ne hibának tűnjenek. A "Reset to 0" felirata "Reset".

## Indítás és panelek

- Futást csak valódi koppintás indít: a panel melletti oldalsó sávokban (`startTapZone`), nem a panel feletti/alatti részen, nem a képernyő szélén (24 dp: vissza-gesztus) és nem a felső/alsó 15%-ban (értesítési és navigációs sáv). 12 dp-nél többet mozgó ujj (húzás), több ujj vagy 450 ms-nál hosszabb nyomás nem indít. A körbenézés húzása a menüben változatlan.
- Ha a beállítások panel nyitva van, a HUD (táv, iránytű, szünet gomb) nem látszik, így a panel teteje nem lóg bele.

## Takarítás (átnézés)

- Törölve a megtekintő (Gallery) régi, hurok-útvonalas orb-útja (`Route`, `buildRoute`, `routeClearance`) és a tesztje: a megtekintő a menekülő-útvonalat (`fleePath`/`Flee`) használja, a régi kódot már semmi nem hívta.
- Törölve két fölösleges import (`animateColorAsState`, `RunTrace` `abs`).
- `PostFx`: 1 mintánál (MSAA ki) sima renderbuffer, nem 1 mintás multisample (egyes drivereken elutasítja).
