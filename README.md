# Casa (app Android)

Un'unica app per tutta la casa, con **una sola barra in basso, per tipo di dispositivo**:

| Voce | Cosa fa |
|---|---|
| **Tutti** | l'elenco di tutti i dispositivi (pagina del relay) |
| **Plancia** | la plancia del relay |
| **Termostati** | uno solo: lo apre; più di uno: pannello con tutti, con stato e temperatura |
| **Clima** | i condizionatori via relay (Wi-Fi) e via Bluetooth nello stesso pannello |
| **Accessi** | cancelli e garage |
| **Altro** | Sensori, Ospiti, Scorciatoie, Condizionatori Bluetooth, Personalizza |

Le voci senza dispositivi non compaiono. Dentro la pagina di un dispositivo
basta toccare di nuovo la sua voce per passare a un altro dello stesso tipo.
La barra del relay dentro l'app è nascosta (nel browser e per gli ospiti
resta com'è); la barra della pagina del dispositivo (Home, Avanzate…) è del
firmware e resta.

## Pagine del relay

- È una WebView: non serve Chrome, quindi funziona anche su autoradio e
  tablet dove Chrome non installa le app (niente pagina "Installa l'app").
- Il primo accesso si fa con la password come sempre; la sessione resta.
- **Indietro** torna alla pagina precedente; sulla prima l'app va in
  secondo piano (non si chiude).
- Gli inviti degli ospiti (**Condividi**) aprono la condivisione di Android.

## Scorciatoie (Accessi)

1. Nella scheda Casa entra nei dispositivi dei cancelli (se non l'hai già fatto).
2. **Altro → Scorciatoie** → **Apri come**: il nome che compare nello storico
   (si prende da solo da quello della pagina Accessi).
3. **Accesso 1, 2, 3**: scegli quale pulsante (garage, cancello,
   cancellino...) va su ciascuno.
4. **Riquadri nelle impostazioni rapide**: su Android 13+ l'app chiede di
   aggiungerli; su quelli più vecchi: impostazioni rapide → matita →
   trascina "Accesso 1/2/3".
5. **Widget nella schermata Home**: una fila con i pulsanti scelti.

Un tocco apre: il riquadro mostra "invio…" e poi "inviato ✓" (o il motivo,
per esempio "già in corso"). A telefono bloccato Android chiede prima di
sbloccarlo. Le aperture passano dal relay con la sessione della scheda Casa,
come dalla pagina Accessi (canale **relay** nello storico).

## Clima BT

Come prima (vedi sotto, "Clima BT in dettaglio"). La scheda chiede il
permesso "Dispositivi nelle vicinanze" solo quando la apri.

## Compilare

Con GitHub: **Actions** → **Compila APK** (parte da sola a ogni modifica) →
in fondo all'esecuzione scarica **Casa-apk** e installa `Casa.apk`.

La chiave di firma è fissa (`app/casa.keystore`, password nel file
`app/build.gradle.kts`): ogni APK si installa sopra il precedente. Tieni il
repository **privato** e una copia della chiave fuori da GitHub: senza la
stessa chiave Android non accetta gli aggiornamenti.

## Clima BT in dettaglio

- All'apertura si collega all'ultimo condizionatore, senza elenchi.
- Prima un collegamento diretto (rapido); se non risponde entro 10 s,
  Android continua a cercarlo da solo e si collega appena lo sente.
- Se il collegamento cade riparte da sola; spegnendo il Bluetooth del
  telefono mostra "Bluetooth spento" e si ricollega quando lo riaccendi.
- Più condizionatori: tocca il nome in alto per l'elenco; ognuno col suo PIN.
- Impostazioni: Wi-Fi, modalità di collegamento, info, PIN, nome,
  "Dimentica questo condizionatore".

## File

```
app/src/main/java/me/synology/davidevinavil/casa/
  MainActivity.kt     tre schede
  Web.kt              scheda Casa (WebView del relay)
  Relay.kt            richieste al relay per gli Accessi
  Shortcuts.kt        riquadri delle impostazioni rapide e widget
  ShortcutsScreen.kt  scheda Scorciatoie
  Ble.kt              Clima BT: collegamento e ricollegamento automatico
  Model.kt            Clima BT: protocollo
  Store.kt            impostazioni salvate
  App.kt, Control.kt  Clima BT: schermate
  Theme.kt            colori e icone
```

## MPD (app per l'orologio, modulo `mpd`)

Comanda un player MPD (per esempio moOde) direttamente dall'orologio: niente
telefono, relay o Home Assistant. È un'app a sé (`MpdWear.apk`), si installa
accanto a Casa.

- **Collegamento**: in automatico passa dall'app MPD del telefono via
  Bluetooth e non accende mai il Wi-Fi, che serve solo per le copertine con
  l'orologio in carica. Sul telefono va permesso in Impostazioni → Orologio
  senza Wi-Fi. Senza telefono: Impostazioni → Connessione → Solo Wi-Fi orologio.
- **Player**: tieni premuto play/pausa per fermare; tocca il tempo per andare
  avanti e indietro con la corona.
- **Impostazioni**: tutte dall'orologio (player, corona, passi, volume
  massimo, notifica fissa, cartella delle radio).
- **Aggiornamento**: l'orologio legge `mpd-versione.txt` dall'ultima release
  pubblica. A ogni modifica va aumentato `versionCode` in `mpd/build.gradle.kts`.

## App Launcher (app per l'orologio, modulo `launcher`)

Una scheda (riquadro) con sei icone per aprire le app scelte. Indipendente da
Casa e da MPD (`AppLauncher.apk`).

- Le app si scelgono dall'orologio: aprendo App Launcher, toccando un "+" della
  scheda o tenendo premuta la scheda → modifica.
- La scheda si ridisegna solo quando cambia un posto o una delle sue app.
- **Aggiornamento**: come MPD, dall'ultima release pubblica
  (`launcher-versione.txt`). A ogni modifica va aumentato `versionCode` in
  `launcher/build.gradle.kts`.

## MPD per Ubuntu (cartella `ubuntu`)

La stessa app per il computer: coda, cartelle, playlist, radio, ricerca, volume,
Deezer e testi. Finestra GTK4/libadwaita scritta in Python, pacchetto
`MPD-Ubuntu.deb` (Ubuntu 24.04 o più recente).

- **Installazione**: scaricare `MPD-Ubuntu.deb` dall'ultima release, aprirlo e
  premere Installa; oppure `sudo apt install ./MPD-Ubuntu.deb`.
- **Tasti**: spazio play/pausa, ← → avanti e indietro veloce, Ctrl+F cerca,
  Ctrl+L testo, Ctrl+1…4 viste, Ctrl+Q esce; tasti multimediali e menu di sistema (MPRIS)
  finché l'app è aperta.
- **Cartelle**: albero a sinistra, contenuto a destra; tasto destro su entrambi per
  sostituire la coda o aggiungere sopra o sotto.
- **Deezer**: a icone o a elenco; di ogni artista brani piu' ascoltati, ultime uscite
  e discografia (dal catalogo pubblico, senza passare dal player). `Aggiungi sopra`
  richiede deezer-ponte 1.6.
- **Viste**: solo elenco, elenco e brano in esecuzione (anche col testo),
  copertina a tutta finestra, testo della canzone.
  Un clic su copertina piccola o titolo apre copertina o spettro; il testo si apre
  col pulsante «Testo».
- **Impostazioni** in `~/.config/mpd-casa`, copertine in `~/.cache/mpd-casa`.
- **Aggiornamento**: l'app legge `mpd-ubuntu-versione.txt` dall'ultima release e
  apre il download. A ogni modifica aumentare `VERSIONE` e `NOME` in
  `ubuntu/mpdcasa/__init__.py`.

## Deezer nelle app MPD (telefono e orologio)

Deezer lo suona il player (servizio `deezer-ponte` sul Raspberry con moOde, HTTP
sulla porta 6611): l'app lo comanda soltanto e non conosce la password.

- `DzApi.kt` (richieste) e `Deezer.kt` (stato, comandi, elenchi) sono uguali nei
  moduli `mpd` e `mpdphone`: modificarli in tutti e due.
- `Player.status`, `song`, `at` e `queueVer` valgono per chi sta suonando: Deezer
  se è attivo, se no MPD. A fermare uno quando parte l'altro ci pensa il ponte.
- Sì/no e porta sono nelle impostazioni di ogni player. Se il ponte non risponde
  la sezione non compare e MPD funziona come sempre.

## Release

A ogni push su `stable` GitHub compila tutto, ma nella release cambiano solo le app la cui cartella
è stata modificata: le altre restano il file di prima, identico, e nessuno riceve un aggiornamento per niente.
Le note della release dicono quali app sono cambiate.
