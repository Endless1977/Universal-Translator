@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)

package nl.endless.translator

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.viewmodel.compose.viewModel

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent { AppTheme { App() } }
    }
}

private val Accent = Color(0xFF4FC3F7)
private val Accent2 = Color(0xFFFFB74D)

@Composable
fun AppTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = Accent,
            onPrimary = Color(0xFF001F2A),
            secondary = Accent2,
            background = Color(0xFF0B0F14),
            surface = Color(0xFF0B0F14),
            surfaceVariant = Color(0xFF16202B),
            surfaceContainer = Color(0xFF121A23),
            surfaceContainerHigh = Color(0xFF16202B),
            surfaceContainerLow = Color(0xFF0F161E),
        ),
        content = content,
    )
}

@Composable
fun App(vm: TranslatorViewModel = viewModel()) {
    val s = vm.state
    val ctx = LocalContext.current
    var showSettings by remember { mutableStateOf(false) }
    var subtitleMode by remember { mutableStateOf(false) }
    var pendingAction by remember { mutableStateOf<(() -> Unit)?>(null) }

    val permLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) pendingAction?.invoke() else vm.setStatus("Microfoon-toestemming is nodig.")
        pendingAction = null
    }

    fun withMic(action: () -> Unit) {
        if (ContextCompat.checkSelfPermission(ctx, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            action()
        } else {
            pendingAction = action
            permLauncher.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    val toggleMic = { if (s.listening) vm.stopListening() else withMic { vm.startListening() } }
    val toggleAnimals = { if (s.animalListening) vm.stopAnimals() else withMic { vm.startAnimals() } }

    val view = LocalView.current
    DisposableEffect(s.listening || s.animalListening) {
        view.keepScreenOn = s.listening || s.animalListening
        onDispose { view.keepScreenOn = false }
    }

    if (subtitleMode) {
        BackHandler { subtitleMode = false }
        SubtitleScreen(s, onExit = { subtitleMode = false }, onToggleMic = toggleMic)
        return
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Universal Translator", fontWeight = FontWeight.Bold) },
                actions = {
                    if (s.tab == Tab.TRANSLATE) {
                        IconButton(onClick = { vm.clearLines() }) { Icon(Icons.Filled.DeleteSweep, "Wissen") }
                        IconButton(onClick = { subtitleMode = true }) { Icon(Icons.Filled.Fullscreen, "Ondertitelmodus") }
                    } else {
                        IconButton(onClick = { vm.clearAnimals() }) { Icon(Icons.Filled.DeleteSweep, "Wissen") }
                    }
                    IconButton(onClick = { showSettings = true }) { Icon(Icons.Filled.Settings, "Instellingen") }
                },
            )
        },
        bottomBar = {
            NavigationBar {
                NavigationBarItem(
                    selected = s.tab == Tab.TRANSLATE, onClick = { vm.setTab(Tab.TRANSLATE) },
                    icon = { Icon(Icons.Filled.Translate, null) }, label = { Text("Vertalen") },
                )
                NavigationBarItem(
                    selected = s.tab == Tab.ANIMALS, onClick = { vm.setTab(Tab.ANIMALS) },
                    icon = { Icon(Icons.Filled.Pets, null) }, label = { Text("Dieren") },
                )
            }
        },
        floatingActionButton = {
            val on = if (s.tab == Tab.TRANSLATE) s.listening else s.animalListening
            LargeFloatingActionButton(
                onClick = if (s.tab == Tab.TRANSLATE) toggleMic else toggleAnimals,
                containerColor = if (on) Color(0xFFE53935) else MaterialTheme.colorScheme.primary,
            ) {
                Icon(if (on) Icons.Filled.Stop else Icons.Filled.Mic, if (on) "Stop" else "Start", Modifier.size(36.dp))
            }
        },
    ) { pad ->
        Column(Modifier.padding(pad).fillMaxSize()) {
            if (s.tab == Tab.TRANSLATE) {
                Controls(s, vm)
                if (s.listening) {
                    LinearProgressIndicator(progress = { s.level }, Modifier.fillMaxWidth().height(3.dp))
                }
                SubtitleList(s, vm, Modifier.weight(1f))
            } else {
                AnimalScreen(s, vm, Modifier.weight(1f))
            }
            if (s.status.isNotBlank()) {
                Text(
                    s.status,
                    Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceVariant).padding(10.dp),
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }
    }

    if (showSettings) SettingsSheet(s, vm) { showSettings = false }
}

// ------------------------------------------------------------------------ translate tab

@Composable
private fun Controls(s: UiState, vm: TranslatorViewModel) {
    Column(Modifier.padding(horizontal = 12.dp, vertical = 6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            val conv = s.mode == Mode.CONVERSATION
            LanguagePicker(
                label = if (conv) "Hun taal" else "Van",
                value = if (conv) s.convSource else s.source,
                includeAuto = !conv,
                onPick = vm::setSource,
                modifier = Modifier.weight(1f),
            )
            IconButton(onClick = vm::swap, enabled = s.source != Languages.AUTO) {
                Icon(Icons.Filled.SwapHoriz, "Omdraaien")
            }
            LanguagePicker(
                label = if (conv) "Mijn taal" else "Naar",
                value = s.target,
                includeAuto = false,
                onPick = vm::setTarget,
                modifier = Modifier.weight(1f),
            )
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            FilterChip(s.mode == Mode.ONE_WAY, { vm.setMode(Mode.ONE_WAY) }, { Text("Eenrichting") })
            FilterChip(s.mode == Mode.CONVERSATION, { vm.setMode(Mode.CONVERSATION) }, { Text("Gesprek") })
            FilterChip(s.engine == Engine.ON_DEVICE, { vm.setEngine(Engine.ON_DEVICE) }, { Text("Op toestel") })
            FilterChip(s.engine == Engine.OLLAMA, { vm.setEngine(Engine.OLLAMA) }, { Text("PC (Ollama)") })
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Filled.RecordVoiceOver, null, tint = MaterialTheme.colorScheme.secondary)
            Spacer(Modifier.width(6.dp))
            Text("Voorlezen", Modifier.weight(1f))
            Switch(checked = s.speak, onCheckedChange = vm::setSpeak)
        }
        if (s.mode == Mode.CONVERSATION) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("Wie spreekt:", style = MaterialTheme.typography.labelMedium)
                FilterChip(s.side == Side.AUTO, { vm.setSide(Side.AUTO) }, { Text("Auto") })
                FilterChip(s.side == Side.MINE, { vm.setSide(Side.MINE) }, { Text("Ik") })
                FilterChip(s.side == Side.THEIRS, { vm.setSide(Side.THEIRS) }, { Text("Ander") })
            }
        }
        val auto = (s.mode == Mode.ONE_WAY && s.source == Languages.AUTO) || (s.mode == Mode.CONVERSATION && s.side == Side.AUTO)
        if (auto) {
            Text(
                "Herkend: ${s.detected?.name ?: "–"}" +
                    if (Build.VERSION.SDK_INT < 34) "  (spraak-taaldetectie vanaf Android 14; daaronder gokt de app op basis van de tekst)" else "",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.primary,
            )
        }
    }
}

@Composable
private fun LanguagePicker(label: String, value: Lang, includeAuto: Boolean, onPick: (Lang) -> Unit, modifier: Modifier) {
    var open by remember { mutableStateOf(false) }
    Box(modifier) {
        OutlinedButton(onClick = { open = true }, Modifier.fillMaxWidth(), contentPadding = PaddingValues(10.dp, 6.dp)) {
            Column(Modifier.fillMaxWidth()) {
                Text(label, style = MaterialTheme.typography.labelSmall)
                Text(value.name, maxLines = 1, fontWeight = FontWeight.SemiBold)
            }
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }, modifier = Modifier.heightIn(max = 440.dp)) {
            val items = if (includeAuto) listOf(Languages.AUTO) + Languages.all else Languages.all
            items.forEach { l ->
                DropdownMenuItem(text = { Text(l.name) }, onClick = { onPick(l); open = false })
            }
        }
    }
}

@Composable
private fun SubtitleList(s: UiState, vm: TranslatorViewModel, modifier: Modifier) {
    val listState = rememberLazyListState()
    val count = s.lines.size + if (s.partial.isNotEmpty()) 1 else 0
    LaunchedEffect(count, s.partialTranslation, s.lines.lastOrNull()?.translated) {
        if (count > 0) listState.animateScrollToItem(count - 1)
    }
    if (count == 0) {
        Box(modifier.fillMaxWidth().padding(32.dp), contentAlignment = Alignment.Center) {
            Text(
                "Druk op de microfoon en begin te praten.\nDe vertaling verschijnt hier als ondertitel.",
                textAlign = TextAlign.Center,
                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f),
            )
        }
        return
    }
    LazyColumn(
        modifier.fillMaxWidth(),
        state = listState,
        contentPadding = PaddingValues(start = 12.dp, end = 12.dp, top = 8.dp, bottom = 110.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        items(s.lines, key = { it.id }) { line ->
            Card(Modifier.fillMaxWidth().clickable { vm.speakLine(line) }) {
                Column(Modifier.padding(12.dp)) {
                    Text("${line.from.name} → ${line.to.name}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                    Text(line.original, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.65f))
                    Spacer(Modifier.height(4.dp))
                    Text(if (line.pending) "…" else line.translated, fontSize = s.textSize.sp, lineHeight = (s.textSize * 1.25f).sp, fontWeight = FontWeight.SemiBold)
                }
            }
        }
        if (s.partial.isNotEmpty()) {
            item(key = "partial") {
                Column(Modifier.fillMaxWidth().padding(12.dp)) {
                    Text(s.partial, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.5f))
                    if (s.partialTranslation.isNotEmpty()) {
                        Text(s.partialTranslation, fontSize = s.textSize.sp, lineHeight = (s.textSize * 1.25f).sp, color = MaterialTheme.colorScheme.secondary)
                    }
                }
            }
        }
    }
}

/** Fullscreen subtitles. In conversation mode the top half is upside down for the person opposite you. */
@Composable
private fun SubtitleScreen(s: UiState, onExit: () -> Unit, onToggleMic: () -> Unit) {
    Box(
        Modifier.fillMaxSize().background(Color.Black).systemBarsPadding()
            .pointerInput(Unit) { detectTapGestures(onDoubleTap = { onExit() }) },
    ) {
        if (s.mode == Mode.CONVERSATION) {
            Column(Modifier.fillMaxSize()) {
                SubtitlePane(textsFor(s, s.convSource), s.textSize * 1.3f, Modifier.weight(1f).fillMaxWidth().rotate(180f))
                HorizontalDivider(color = Color.DarkGray)
                SubtitlePane(textsFor(s, s.target), s.textSize * 1.3f, Modifier.weight(1f).fillMaxWidth())
            }
        } else {
            val texts = s.lines.takeLast(3).map { it.translated.ifBlank { "…" } } +
                listOfNotNull(s.partialTranslation.takeIf { it.isNotBlank() })
            SubtitlePane(texts, s.textSize * 1.5f, Modifier.fillMaxSize())
        }
        Text("dubbeltik om te sluiten", Modifier.align(Alignment.BottomStart).padding(8.dp), color = Color.DarkGray, fontSize = 11.sp)
        SmallFloatingActionButton(
            onClick = onToggleMic,
            modifier = Modifier.align(Alignment.BottomEnd).padding(12.dp),
            containerColor = if (s.listening) Color(0xFFE53935) else Accent,
        ) { Icon(if (s.listening) Icons.Filled.Stop else Icons.Filled.Mic, null) }
    }
}

private fun textsFor(s: UiState, lang: Lang): List<String> {
    val list = s.lines.mapNotNull {
        when {
            it.to == lang -> it.translated.ifBlank { "…" }
            it.from == lang -> it.original
            else -> null
        }
    }.takeLast(3).toMutableList()
    if (s.partialTo == lang && s.partialTranslation.isNotBlank()) list += s.partialTranslation
    else if (s.partialFrom == lang && s.partial.isNotBlank()) list += s.partial
    return list
}

@Composable
private fun SubtitlePane(texts: List<String>, size: Float, modifier: Modifier) {
    Column(modifier.padding(20.dp), verticalArrangement = Arrangement.Bottom) {
        texts.forEachIndexed { i, t ->
            val latest = i == texts.lastIndex
            Text(
                t,
                Modifier.fillMaxWidth().padding(vertical = 4.dp),
                color = if (latest) Color.White else Color(0xFF8A8A8A),
                fontSize = (if (latest) size else size * 0.75f).sp,
                lineHeight = (size * 1.2f).sp,
                fontWeight = if (latest) FontWeight.Bold else FontWeight.Normal,
                textAlign = TextAlign.Center,
            )
        }
    }
}

// ------------------------------------------------------------------------ animals tab

@Composable
private fun AnimalScreen(s: UiState, vm: TranslatorViewModel, modifier: Modifier) {
    Column(modifier.fillMaxWidth().padding(horizontal = 12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("🐕 Hond & 🐈 Kat", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
            Text("Voorlezen", style = MaterialTheme.typography.labelMedium)
            Spacer(Modifier.width(6.dp))
            Switch(checked = s.animalSpeak, onCheckedChange = vm::setAnimalSpeak)
        }
        Text(
            "Herkent blaffen, keffen, janken, grommen, piepen, miauwen, spinnen, blazen en krols gekrijs, " +
                "en vertelt wat dat volgens gedragsonderzoek meestal betekent. Een interpretatie – geen letterlijke vertaling.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f),
        )
        Spacer(Modifier.height(8.dp))

        val now = s.animalNow
        Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
            Column(Modifier.padding(16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                if (now == null) {
                    Text(if (s.animalListening) "👂" else "🐾", fontSize = 54.sp)
                    Text(
                        if (s.animalListening) "Ik luister… laat je hond of kat maar 'praten'." else "Druk op de microfoon om te luisteren.",
                        textAlign = TextAlign.Center,
                    )
                } else {
                    Text(now.emoji, fontSize = 54.sp)
                    Text("${now.animal} · ${now.sound} (${(now.confidence * 100).toInt()}%)", color = MaterialTheme.colorScheme.primary)
                    Spacer(Modifier.height(6.dp))
                    Text("“${now.meaning}”", fontSize = (s.textSize * 0.9f).sp, lineHeight = (s.textSize * 1.15f).sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
                    Spacer(Modifier.height(6.dp))
                    Text(now.tip, style = MaterialTheme.typography.bodySmall, textAlign = TextAlign.Center, color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.75f))
                }
            }
        }

        if (s.animalListening && s.animalTop.isNotEmpty()) {
            Spacer(Modifier.height(8.dp))
            Text("Wat ik hoor:", style = MaterialTheme.typography.labelMedium)
            s.animalTop.take(4).forEach { (label, score) ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(labelNl(label), Modifier.width(120.dp), style = MaterialTheme.typography.bodySmall, maxLines = 1)
                    LinearProgressIndicator(progress = { score }, Modifier.weight(1f).height(6.dp), color = MaterialTheme.colorScheme.secondary)
                }
            }
        }

        Spacer(Modifier.height(8.dp))
        Text("Geschiedenis", style = MaterialTheme.typography.labelMedium)
        LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(bottom = 110.dp)) {
            items(s.animalHistory.reversed()) { r ->
                Row(Modifier.padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(r.emoji, fontSize = 22.sp)
                    Spacer(Modifier.width(8.dp))
                    Column {
                        Text(r.sound, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                        Text(r.meaning, style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
        }
    }
}

// ------------------------------------------------------------------------ settings

@Composable
private fun SettingsSheet(s: UiState, vm: TranslatorViewModel, onDismiss: () -> Unit) {
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).padding(bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text("Instellingen", style = MaterialTheme.typography.titleLarge)

            Section("Spraakherkenning")
            SwitchRow("Liefst offline herkenning (op toestel)", s.preferOffline, vm::setPreferOffline)
            SwitchRow("Live vertalen tijdens het spreken", s.livePartials, vm::setLivePartials)
            Text("Verwachte talen bij 'Automatisch herkennen' (kies er 2–5):", style = MaterialTheme.typography.bodySmall)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Languages.all.forEach { l -> FilterChip(l in s.expected, { vm.toggleExpected(l) }, { Text(l.name) }) }
            }

            Section("Weergave & stem")
            Text("Tekstgrootte: ${s.textSize.toInt()}")
            Slider(value = s.textSize, onValueChange = vm::setTextSize, valueRange = 16f..56f)
            Text("Spreeksnelheid: ${"%.1f".format(s.speechRate)}×")
            Slider(value = s.speechRate, onValueChange = vm::setSpeechRate, valueRange = 0.5f..2f)

            Section("Offline vertaling (op toestel)")
            Text("Taalmodellen worden één keer gedownload (±30 MB per taal) en werken daarna zonder internet.", style = MaterialTheme.typography.bodySmall)
            OutlinedButton(onClick = vm::downloadModels) { Text("Modellen voor huidige talen downloaden") }

            Section("PC via Ollama")
            Text("Ollama moet bereikbaar zijn op je netwerk: zet op de pc OLLAMA_HOST=0.0.0.0 en sta poort 11434 toe in de firewall.", style = MaterialTheme.typography.bodySmall)
            OutlinedTextField(s.ollamaUrl, vm::setOllamaUrl, label = { Text("Adres (bijv. 192.168.1.20:11434)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(s.ollamaModel, vm::setOllamaModel, label = { Text("Model") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            Button(onClick = vm::testOllama) { Text("Verbinding testen & modellen ophalen") }
            if (s.ollamaModels.isNotEmpty()) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    s.ollamaModels.forEach { m -> FilterChip(m == s.ollamaModel, { vm.setOllamaModel(m) }, { Text(m) }) }
                }
            }
            if (s.status.isNotBlank()) Text(s.status, color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
private fun Section(title: String) {
    HorizontalDivider()
    Text(title, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
}

@Composable
private fun SwitchRow(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f))
        Switch(checked = checked, onCheckedChange = onChange)
    }
}
