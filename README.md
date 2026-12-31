# Mini Networks

**Mini Metro, but you're wiring the internet.**

An isometric network-routing strategy game for Android — wire devices from ISDN to fiber in **Kotlin** and **OpenGL ES**, built from scratch without a game engine.

- **Devices to Servers:** Connect homes, offices, and studios to service-specific servers (mail, telephony, gaming, streaming, video, backup) while keeping bandwidth and ping under control.
- **Evolving Tech & Incidents:** Upgrade cables from ISDN and DSL to coax and fiber, deploy routers, Wi-Fi access points, and cell towers, and react when excavators cut lines or servers overload.
- **Five Sceneries (1990s–2030):** Isometric camera with 45° snap rotation, tilt, pinch zoom, flat overview mode, colorblind palette, and automatic save/resume.
- **No Engine:** Pure Kotlin simulation and custom OpenGL ES renderer in `:core` and `:app`.

🌐 [robinrehbein.de/work/mini-networks](https://robinrehbein.de/work/mini-networks) · ⚖️ Licensed under **MIT**

<p align="center">
  <img src="docs/store/screenshots/phone/en/01-town.png" alt="Mini Networks isometric town map" width="240" />
  &nbsp;&nbsp;
  <img src="docs/store/screenshots/phone/en/05-wireless.png" alt="Mini Networks wireless coverage and routing" width="240" />
</p>

---

> **Note:** Detailed build commands and gameplay controls below are maintained in German.

- **Plan und Spieldesign:** [`docs/PLAN.md`](docs/PLAN.md)
- **Stilstudie (4 Looks) und Prototyp-Screenshots:** [`docs/style-explorations.html`](docs/style-explorations.html)

```bash
echo "sdk.dir=$ANDROID_HOME" > local.properties
./gradlew testDebugUnitTest assembleDebug
adb install app/build/outputs/apk/debug/app-debug.apk
```

**Steuerung:** Von Gerät/Server/Router zu einem anderen Knoten ziehen = Kabel legen ·
Kabeltechnik in der Leiste unten unter „Kabel“ wählen · Kabel antippen = auf gewählte Technik upgraden, sonst auswählen (nochmal antippen = entfernen) ·
ausgewähltes Kabel neu verlegen: Griff an einem Ende auf einen anderen Knoten ziehen, die Mitte ziehen = Knick umlegen
(bezahlt/erstattet wird nur die Preisdifferenz) · Kabel lange drücken = auswählen und nächstes Ende greifen ·
Router, WLAN und Mast unter „Netzwerk“ aufs Feld ziehen (oder antippen, dann ein freies Feld antippen) ·
die Punkte unter jedem Gerät sind seine Anschlüsse (● belegt, ○ frei: PC 2, Server 4, Router 6); sind sie voll,
kommt ein Router dazwischen · Server antippen = Vorschau mit Preis, nochmal antippen = aufrüsten ·
gekapptes Kabel antippen = reparieren · Gerät antippen = warum es hängt (seine Server leuchten auf) ·
WLAN antippen = Kanal wechseln, halten = 5 GHz · Mast antippen = Vorschau, nochmal = nächste Generation ·
„Pause“ hält die Uhr an (weiterbauen geht), Menü-Knopf oder Zurück öffnet das Pause-Menü ·
der Tempo-Knopf spielt doppelt so schnell, bis ein Gerät überlastet (auf engen Bildschirmen steht er anstelle des „?“) ·
„?“ unten öffnet die Legende („Was ist was?“) direkt aus dem Spiel, sie steht auch im Pause-Menü ·
Router oder WLAN ohne Kabel zweimal antippen = zurück ins Lager ·
Hinweise: abgelehnte Aktionen stehen auf einer roten Platte mit „!“, einmalige Tipps erklären eine Mechanik, wenn sie
zum ersten Mal zählt, und die Game-Over-Karte nennt neben dem Grund einen Tipp für die nächste Partie ·
Kamera: ziehen oder zwei Finger = verschieben, spreizen = zoomen, zwei Finger drehen = Karte drehen (rastet in
45°-Schritten ein: vier Ecken, vier Seiten), zwei Finger nebeneinander hoch/runter ziehen = flacher/steiler neigen;
die Knöpfe oben rechts drehen um 45° (⟲ ⟳), der Kompass dreht zurück nach Norden, die Würfel neigen flacher/steiler
(sie blenden sich ein paar Sekunden nach der letzten Kamerabewegung aus und kommen beim Verschieben zurück) ·
Doppeltipp = spielbare Fläche einpassen ·
der flache Übersichtsmodus, Ton, Musik, Haptik und eine Farbenblind-Palette stehen in den Einstellungen.
Das Spiel speichert automatisch nach jeder Woche, beim Pausieren und Verlassen; „Fortsetzen“ im Hauptmenü lädt den Stand.

**Welches Gerät braucht welchen Server?** Jeder Dienst hat seinen eigenen Server-Typ (Mail-Server, Telefonzentrale,
Game-Server, Streaming-Server, Video-Server, Kamera-Cloud, Backup-Server); ein Rechenzentrum ist nur die höchste
Ausbaustufe eines dieser Server, kein eigener Typ. Jeder Server trägt ein Namensschild mit dem Symbol seines Dienstes –
demselben, das die Anfragen der Geräte zeigen. Zieht man ein Kabel von einem Gerät (oder tippt es an), leuchten die
passenden Server auf und die übrigen treten zurück; die Legende („Was ist was?“) listet Gerät → Server.

![Server-Namensschilder](docs/screenshots/servers-labels-iso.png)
![Passende Server beim Ziehen](docs/screenshots/servers-highlight-drag-iso.png)
