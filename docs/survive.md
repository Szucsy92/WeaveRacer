
## Szünet a rush után

Az orb átrohanása (`SURVIVE_ORB_START` + `SURVIVE_ORB_TIME`) után fél másodperc (`SURVIVE_RED_DELAY` = 0,5 s) csend és sötét jön, csak utána indul a vörös fény és a fenyegetés-hang (`DARK_PAUSE` 1,75 → 2,25 s). A sötét szakasz így összesen 2,25 s a fények kialvása után; a vörös fény halványodása is ennyivel később kezdődik (`Effects`).

## Az orb tempója

A szembejövő orb útja ugyanaz, de `SURVIVE_ORB_SPEED` = 0,75× tempóval megy (`SURVIVE_ORB_TIME` 2,5 → 3,33 s; a kanyargás is arányosan lassabb). A sötét szakasz (`DARK_PAUSE`) az orb idejéből és a fél másodperces szünetből számolódik, így a vörös fény és a hang továbbra is az orb eltűnése után fél másodperccel indul (kb. 3,1 s a fények kialvása után).

## Freeroam: kapu a Survive-ba

Ha a Freeroamben egy kapu átvisz a Survive-ba (`surviveTime` 0-ra áll), ugyanaz az intró fut, mint a Survive módban: a vörös orb szembejön, elrobog, aztán a vörös fény és a hang. Korábban az orb elhelyezése (`placeSurviveOrb`) és az oldal-/lencse-rúgás nullázása csak a Survive módban futott, így Freeroamben nem jelent meg. Most mindkettő a Freeroamben is fut; a kapun kifelé jövet (`surviveTime` = -1) az orb ki van kapcsolva. Teszt: `aFreeroamGateIntoSurviveBringsTheSameOrbIntro`.

The colour of the pursuer's light from behind follows the Follow orb's colour of the developer settings (4.2.1, see `docs/follow-orb.md`); at the default it is the red it always was.
