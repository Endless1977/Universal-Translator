<p align="center">
  <img src="android/app/src/main/res/drawable-nodpi/wapen.png" height="120" alt="Wapen van Endless">
</p>

<h1 align="center">Universal Translator</h1>

<p align="center">
  <b>Realtime tolk · live ondertitels · voorlezen · Superhoren · dicteren naar Word · honden &amp; katten "vertalen"</b><br>
  Android-app (standalone, offline) · HTML-versie · Windows portable<br>
  <i>Een Endless-productie</i>
</p>

<p align="center">
  <a href="https://github.com/Endless1977/Universal-Translator/releases/tag/latest"><b>⬇ Download de laatste versie</b></a>
  &nbsp;·&nbsp; <a href="#installeren">Installeren</a>
  &nbsp;·&nbsp; <a href="#functies">Functies</a>
  &nbsp;·&nbsp; <a href="#ollama-op-de-pc">Ollama</a>
</p>

---

## Screenshots

### Android

| Vertalen (gesprek) | Superhoren | Dicteren | Dieren | Credits |
|---|---|---|---|---|
| <img src="docs/screenshots/android-vertalen.png" width="170"> | <img src="docs/screenshots/android-superhoren.png" width="170"> | <img src="docs/screenshots/android-dicteren.png" width="170"> | <img src="docs/screenshots/android-dieren.png" width="170"> | <img src="docs/screenshots/android-credits.png" width="170"> |

### HTML / Windows

| Start | Gesprek met live ondertitels | Superhoren | Dieren | Credits (klik op het wapen) |
|---|---|---|---|---|
| <img src="docs/screenshots/web-start.png" width="170"> | <img src="docs/screenshots/web-vertalen.png" width="170"> | <img src="docs/screenshots/web-superhoren.png" width="170"> | <img src="docs/screenshots/web-dieren.png" width="170"> | <img src="docs/screenshots/web-credits.png" width="170"> |

| Dicteren | Resultaat na AI-analyse | Het Word-bestand |
|---|---|---|
| <img src="docs/screenshots/web-dicteren.png" width="200"> | <img src="docs/screenshots/web-dicteren-resultaat.png" width="200"> | <img src="docs/screenshots/word-voorbeeld.png" width="330"> |

<img src="docs/screenshots/windows-vertalen.png" width="720" alt="Windows-versie">

> De screenshots tonen voorbeeldinhoud. De Android-screenshots worden automatisch gemaakt in een Android-emulator op GitHub (workflow *Android screenshots*).

---

## Wat is het?

Universal Translator is een tolk voor in je broekzak. Iemand praat, en jij ziet direct de vertaling als ondertitel. Als je wilt, wordt die ook voorgelezen. In **gespreksmodus** hoort de app zelf wie er praat (jij in het Nederlands, de ander in het Engels) en vertaalt hij steeds de andere kant op. De ondertitelmodus op volledig scherm zet de bovenste helft op z'n kop, zodat degene tegenover je mee kan lezen.

Daarnaast:
- **🎧 Superhoren**: richt je telefoon op een gesprek verderop en luister mee via je oortjes. Zachte stemmen worden versterkt, harde knallen worden begrensd (gehoorbescherming).
- **📝 Dicteren**: praat, en de app schrijft mee. Daarna maakt een AI er een logische tekst van (notitie, brief, verslag of lijst, met samenvatting en actiepunten), die je opslaat of deelt als **Word-bestand (.docx)**.
- **🐾 Dieren**: herkent blaffen, grommen, janken, miauwen, spinnen, blazen… en vertelt wat je hond of kat waarschijnlijk bedoelt.

## Functies

### 🌐 Vertalen
| | |
|---|---|
| **Talen** | 30 talen, waaronder Nederlands, Engels, Duits, Frans, Spaans, Pools, Turks, Arabisch, Oekraïens, Chinees, Japans |
| **Eenrichting** | iemand praat (taal vast of *automatisch herkennen*), jij leest/hoort jouw taal |
| **Gesprek** | twee talen heen en weer; de app herkent per zin wie er praat. Tik *Ik spreek* / *Ander spreekt* om iemand vast te zetten |
| **Taalherkenning** | **Whisper** (whisper.cpp) luistert naar het geluid zelf en kiest per zin tussen jouw talen. Werkt offline en op elke Android-versie |
| **Vertaling** | op het toestel (Google ML Kit, offline na één download), of via jouw eigen pc met Ollama |
| **Ondertitels** | live tijdens het praten, plus een ondertitelmodus op volledig scherm (gesprek: bovenste helft op z'n kop) |
| **Voorlezen** | vertaling hardop; de microfoon pauzeert zolang de app zelf praat |

### 🎧 Superhoren (gehoorbescherming)
De microfoon neemt maximaal op; jij hoort het op een veilig niveau:

```
microfoon → hoog-doorlaat 120 Hz → stemmen naar voren (2,5 kHz) → ruispoort
          → automatische versterking (max. instelbaar, tot +40 dB)
          → begrenzer + harde grens op het plafond → volume → oortjes
```

- **Plafond**: instelbaar van −30 tot −6 dB. Wat er ook binnenkomt (een klap, een toeter), het geluid in je oortjes komt **nooit** boven dat niveau.
- **Richten**: op Android wordt de microfoon achterop gebruikt (bij de camera), dus je richt met de achterkant. Op de pc kun je een (richt)microfoon kiezen.
- **Ondertitels + vertaling** van wat je hoort: een gesprek op afstand volgen, ook in een andere taal.
- Werkt alleen met oortjes of een koptelefoon (anders gaat de luidspreker rondzingen). Met draad is het direct, bij Bluetooth zit er wat vertraging in.

### 📝 Dicteren → Word
1. **Inspreken**: kies de dicteertaal en praat. De tekst verschijnt live; je kunt hem ook zelf aanpassen. Spraakopdrachten: *punt, komma, vraagteken, uitroepteken, dubbele punt, nieuwe regel, nieuwe alinea* (Engels: *full stop, comma, new paragraph…*). Begin met *"titel …"* voor een eigen titel.
2. **Analyse**: maak er iets logisch van, op drie niveaus:

| Analyse | Waar | Wat het doet |
|---|---|---|
| **Regels (direct)** | overal, offline, direct | leestekens en hoofdletters, opvulwoorden (*eh, ehm*) en dubbele woorden weg, alinea's, titel, genummerde lijsten (*ten eerste…*), actiepunten, kernwoorden, woordtelling |
| **Telefoon-AI** | Android, offline | een klein taalmodel (Qwen2.5 via llama.cpp) dat op je telefoon zelf draait en de tekst herschrijft; eenmalige download 0,4 / 1,1 / 2,0 GB |
| **PC (Ollama)** | Android, HTML, Windows | jouw eigen model op de pc; beste kwaliteit |

   Kies een vorm: **Notitie, Brief, Verslag** (onderwerpen, besluiten, actiepunten), **Lijst** of **Tekst**. De AI herstelt spraakfouten, ordent de inhoud, voegt een samenvatting en actiepunten toe en verzint niets bij.
3. **Word**: *Opslaan* of *Delen* (Android) / *Downloaden* (HTML/Windows) als `.docx` met echte Word-stijlen (Titel, Kop, opsommingen, nummering), zodat de inhoudsopgave en opmaak in Word gewoon werken. Optioneel komt het originele dictaat als bijlage mee.

### 🐾 Dieren
Google's **YAMNet**-geluidsmodel (521 geluidssoorten) herkent:

| Hond 🐕 | Kat 🐈 |
|---|---|
| blaffen (los, herhaald, alarm), keffen, janken/huilen, grommen, piepen | miauwen (los, aanhoudend), spinnen, blazen, krols gekrijs |

Per geluid laat de app zien wat het volgens gedragsonderzoek meestal betekent, met een tip erbij. Hij telt ook mee hoe vaak het klinkt: veel blaffen achter elkaar = *"Alarm! Er is iets of iemand – kom kijken!"*.
> Eerlijk is eerlijk: niemand kan dieren letterlijk vertalen. Dit is een interpretatie op basis van het soort geluid. Lichaamstaal blijft minstens zo belangrijk.

### 🛡 Wapen & credits
Tik op het wapen linksboven voor de credits.

---

## Drie versies

| | 📱 Android | 🌐 HTML | 🪟 Windows portable |
|---|---|---|---|
| Installatie | APK | niets (browser) | één `.exe`, geen installatie |
| Spraak → tekst | Whisper (offline) of Android | Chrome/Edge (online) | Chrome/Edge (online) |
| Taal automatisch herkennen | ✅ Whisper | ➖ kies *Ik / Ander* | ➖ kies *Ik / Ander* |
| Vertalen | ML Kit (offline) of Ollama | Chrome-vertaler (offline), Ollama of online | idem, Ollama zonder extra instellingen |
| Superhoren | ✅ | ✅ | ✅ |
| Dieren | ✅ offline | ✅ | ✅ |
| Dicteren → Word | ✅ regels, telefoon-AI, Ollama | ✅ regels, Ollama, browser-AI | ✅ regels, Ollama |

## Installeren

Elke wijziging bouwt automatisch een nieuwe [**release “latest”**](https://github.com/Endless1977/Universal-Translator/releases/tag/latest):

- 📱 **`UniversalTranslator.apk`**: openen op je telefoon of tablet en installeren (toestaan: *installeren uit onbekende bron*). Android 8 of hoger.
  De eerste keer dat de taalherkenning nodig is, downloadt de app het Whisper-model (standaard 57 MB, instelbaar: tiny 31 MB / small 181 MB).
- 🪟 **`UniversalTranslator.exe`**: dubbelklikken. Opent in een eigen Chrome- of Edge-venster.
- 🌐 **HTML**: open `index.html` in Chrome/Edge, of zet GitHub Pages aan (*Settings → Pages → main / root*) → `https://endless1977.github.io/Universal-Translator/`.

## Ollama op de pc

1. `ollama pull gemma3:4b` (snel) of `ollama pull qwen2.5:7b` (beter; past in 8 GB VRAM).
2. **Windows-exe**: werkt meteen met Ollama op dezelfde pc. Ander adres: `UniversalTranslator.exe --ollama 192.168.1.20:11434`.
3. **Telefoon → pc**: zet op de pc de omgevingsvariabele `OLLAMA_HOST=0.0.0.0`, herstart Ollama en open poort 11434 in de Windows-firewall. Vul in de app *Instellingen → PC via Ollama* het IP van je pc in en tik *Verbinding testen*.
4. **HTML vanaf GitHub Pages**: zet daarnaast `OLLAMA_ORIGINS=*`.

### Windows-exe opties
```
UniversalTranslator.exe [--ollama URL] [--port 8765] [--browser auto|chrome|edge|default|none]
```
Het browserprofiel (en dus de microfoontoestemming) staat in `UniversalTranslator-data\` naast de exe. Alles blijft portable.

---

## Techniek

```
android/      Kotlin + Jetpack Compose
  ├ SpeechEngine.kt       Android-spraakherkenning (live tekst)
  ├ Whisper.kt + cpp/     whisper.cpp via JNI: taal kiezen tussen jouw talen + transcriptie, eigen stemdetectie
  ├ Translators.kt        ML Kit (offline) en Ollama
  ├ SuperHearing.kt       AudioRecord → DSP (filters, AGC, begrenzer) → AudioTrack
  ├ Animals.kt            YAMNet (TensorFlow Lite) + betekenissen
  ├ Dictation.kt          dicteer-analyse, AI-prompts en eigen .docx-schrijver (unit-getest)
  ├ Ai.kt                 telefoon-AI (llama.cpp via JNI) + modeldownload
android/llm/  aparte module met llama.cpp (eigen ggml, afgeschermd van whisper.cpp)
  └ Ui.kt                 neon/glass-interface, hologram-wereldbol, credits
index.html    HTML-versie (Web Speech, Translator API, Web Audio, MediaPipe)
windows/      Go: embedt index.html, lokale server, Ollama-proxy, opent app-venster
```

### Zelf bouwen
- **Android**: clone whisper.cpp in `android/app/src/main/cpp/whisper.cpp` en llama.cpp in `android/llm/src/main/cpp/llama.cpp` (tags in de workflow), zet `yamnet.tflite` in `android/app/src/main/assets/` en open `android/` in Android Studio.
- **Windows**: `cd windows && mkdir web && copy ..\index.html web\ && go build -ldflags "-H=windowsgui" -o UniversalTranslator.exe .`
- **Vaste ondertekening** (zodat updates over de oude versie installeren): voeg de repo-secrets `UT_KEYSTORE_B64` (base64 van een `.jks` met alias `universaltranslator`) en `UT_KEYSTORE_PASSWORD` toe. Zonder deze secrets wordt met een tijdelijke sleutel ondertekend.

## Credits

**Een Endless-productie**: idee &amp; ontwerp door Joris Zuijdervliet (Endless).

Met dank aan: [whisper.cpp](https://github.com/ggml-org/whisper.cpp) &amp; [llama.cpp](https://github.com/ggml-org/llama.cpp) (MIT) · Whisper-modellen van OpenAI (MIT) · Qwen2.5-modellen (Apache 2.0) · Google ML Kit · YAMNet &amp; MediaPipe/TensorFlow Lite (Apache 2.0) · [Ollama](https://ollama.com) (MIT) · MyMemory · Jetpack Compose. Code geschreven met Claude (Anthropic).
