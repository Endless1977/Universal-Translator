# Universal Translator

Realtime tolk met spraakherkenning, taalherkenning, live ondertitels en voorlezen, plus een **dieren-sectie** die honden- en kattengeluiden "vertaalt".

Drie versies, één repo:

| Versie | Waar | Spraak → tekst | Vertalen | Taal automatisch herkennen |
|---|---|---|---|---|
| **Android-app** (`android/`) | telefoon, standalone | Android spraakherkenning (offline als het taalpakket er is) | **op het toestel** (Google ML Kit, offline) of je pc via Ollama | ✅ Android 14+ (uit de spraak), daaronder op basis van de tekst |
| **HTML** (`index.html`) | Chrome / Edge, ook GitHub Pages | Web Speech API | Chrome-ingebouwde vertaler (offline), Ollama of online (MyMemory) | kies "Ik spreek / Ander spreekt" |
| **Windows portable** (`windows/`) | één `.exe`, geen installatie | zoals HTML | zoals HTML, Ollama zonder CORS-instellingen | zoals HTML |

## Downloaden

Elke push naar `main` bouwt alles automatisch (GitHub Actions) en zet het in de release **latest**:

- 📱 `UniversalTranslator.apk` – op je telefoon openen en installeren (toestaan: "installeren uit onbekende bron")
- 🪟 `UniversalTranslator.exe` – dubbelklikken, opent in een eigen venster
- 🌐 `index.html` – of via GitHub Pages: Settings → Pages → Branch `main` / root → `https://endless1977.github.io/Universal-Translator/`

## Functies

- **Eenrichting**: iemand praat (bijv. Engels, of *Automatisch herkennen*), jij leest/hoort Nederlands.
- **Gesprek**: twee talen heen en weer. De app herkent wie er praat (Android 14+) of je tikt *Ik / Ander*.
- **Live ondertitels** terwijl er nog gepraat wordt, en een **ondertitelmodus** op volledig scherm. In gespreksmodus staat de bovenste helft op z'n kop, zodat degene tegenover je mee kan lezen.
- **Voorlezen** van de vertaling (TTS). De microfoon pauzeert zolang de app zelf praat.
- Tik op een ondertitel om hem opnieuw te laten voorlezen.
- 30 talen.

### 🐾 Dieren

Herkent met Google's **YAMNet**-geluidsmodel (521 geluidsklassen, draait offline/in de browser):
blaffen, keffen, janken, grommen, piepen (hond) en miauwen, spinnen, blazen, krols gekrijs (kat).
Daarna laat de app zien wat zo'n geluid volgens gedragsonderzoek meestal betekent, met een tip erbij. Het telt ook mee hoe vaak het geluid klinkt: veel blaffen achter elkaar = "Alarm!", aanhoudend miauwen = "Nu!".

> Eerlijk is eerlijk: niemand kan dieren letterlijk vertalen. Dit is een interpretatie op basis van het soort geluid. Lichaamstaal (staart, oren, houding) blijft minstens zo belangrijk.

## Ollama op de pc

1. Installeer een model, bijvoorbeeld `ollama pull gemma3:4b` (snel) of `qwen2.5:7b` (beter, past in 8 GB VRAM).
2. **Windows-exe**: werkt direct met Ollama op dezelfde pc. Ander adres? Start met `UniversalTranslator.exe --ollama 192.168.1.20:11434`.
3. **Android → pc**: laat Ollama op het netwerk luisteren: Windows-omgevingsvariabele `OLLAMA_HOST=0.0.0.0`, Ollama herstarten, poort 11434 openzetten in de firewall. Vul in de app het IP van je pc in (Instellingen → PC via Ollama → Verbinding testen).
4. **HTML vanaf GitHub Pages**: zet daarnaast `OLLAMA_ORIGINS=*`.

## Windows-exe opties

```
UniversalTranslator.exe [--ollama URL] [--port 8765] [--browser auto|chrome|edge|default|none]
```
Opent bij voorkeur Chrome (die heeft de offline vertaler), anders Edge. Het browserprofiel (en dus de microfoontoestemming) staat in `UniversalTranslator-data\` naast de exe, dus alles blijft portable.

## Zelf bouwen

- Android: `android/` openen in Android Studio. Zet eerst `yamnet.tflite` in `android/app/src/main/assets/` (zie de URL in `.github/workflows/build.yml`).
- Windows: `cd windows && mkdir web && copy ..\index.html web\ && go build -ldflags "-H=windowsgui" -o UniversalTranslator.exe .`

## Bekende beperkingen

- Spraakherkenning op Android gebruikt de spraakdienst van Google. Offline herkenning werkt alleen als het offline taalpakket geïnstalleerd is (Instellingen → Google → Spraak). Anders schakelt de app automatisch over op online herkenning.
- Sommige toestellen geven een piepje bij elke nieuwe zin. Dat komt van de Google-spraakdienst.
- In de browser/exe is spraakherkenning online (Chrome/Edge-dienst).
