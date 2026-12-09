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
        // Extras used by the screenshot workflow: tab=translate|hearing|animals, demo=true, credits=true
        val startTab = when (intent?.getStringExtra("tab")) {
            "hearing" -> Tab.HEARING; "animals" -> Tab.ANIMALS; "dictate" -> Tab.DICTATE; else -> null
        }
        val demo = intent?.getBooleanExtra("demo", false) == true
        val credits = intent?.getBooleanExtra("credits", false) == true
        setContent { AppTheme { App(startTab = startTab, demo = demo, startCredits = credits) } }
    }
}

private val Accent = Neon.Cyan
private val Accent2 = Neon.Orange

@Composable
fun AppTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = Neon.Cyan,
            onPrimary = Color(0xFF001F2A),
            secondary = Neon.Orange,
            background = Neon.Bg0,
            surface = Neon.Bg0,
            onSurface = Neon.Text,
            surfaceVariant = Neon.Glass,
            surfaceContainer = Neon.Glass,
            surfaceContainerHigh = Color(0xFF10223A),
            surfaceContainerHighest = Color(0xFF132843),
            surfaceContainerLow = Neon.Glass2,
            outline = Neon.Cyan.copy(alpha = 0.4f),
        ),
    ) {
        // No Scaffold/Surface anymore: give all text a light default colour.
        CompositionLocalProvider(LocalContentColor provides Neon.Text, content = content)
    }
}

@Composable
fun App(vm: TranslatorViewModel = viewModel(), startTab: Tab? = null, demo: Boolean = false, startCredits: Boolean = false) {
    val s = vm.state
    val ctx = LocalContext.current
    var showSettings by remember { mutableStateOf(false) }
    var showCredits by remember { mutableStateOf(startCredits) }
    var subtitleMode by remember { mutableStateOf(false) }
    var pendingAction by remember { mutableStateOf<(() -> Unit)?>(null) }

    LaunchedEffect(Unit) {
        startTab?.let { vm.setTab(it) }
        if (demo) vm.loadDemo()
    }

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
    val toggleHearing = { if (s.hearOn) vm.stopHearing() else withMic { vm.startHearing() } }
    val toggleDictation = { if (s.dictating) vm.stopDictation() else withMic { vm.startDictation() } }

    // Word export: "save as" (Storage Access Framework) and "share" (FileProvider)
    val saveDocx = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/vnd.openxmlformats-officedocument.wordprocessingml.document")
    ) { uri ->
        if (uri != null) runCatching {
            ctx.contentResolver.openOutputStream(uri)?.use { vm.writeDocx(it) }
            vm.setStatus("Word-bestand opgeslagen ✓")
        }.onFailure { vm.setStatus("Opslaan mislukt: ${it.message}") }
    }
    val shareDocx = {
        runCatching {
            val dir = java.io.File(ctx.cacheDir, "exports").apply { mkdirs() }
            val f = java.io.File(dir, vm.exportFileName())
            f.outputStream().use { vm.writeDocx(it) }
            val uri = androidx.core.content.FileProvider.getUriForFile(ctx, ctx.packageName + ".files", f)
            val send = android.content.Intent(android.content.Intent.ACTION_SEND).apply {
                type = "application/vnd.openxmlformats-officedocument.wordprocessingml.document"
                putExtra(android.content.Intent.EXTRA_STREAM, uri)
                putExtra(android.content.Intent.EXTRA_SUBJECT, f.nameWithoutExtension)
                addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            ctx.startActivity(android.content.Intent.createChooser(send, "Word-bestand delen"))
        }.onFailure { vm.setStatus("Delen mislukt: ${it.message}") }
        Unit
    }

    val view = LocalView.current
    DisposableEffect(s.listening || s.animalListening || s.hearOn || s.dictating) {
        view.keepScreenOn = s.listening || s.animalListening || s.hearOn || s.dictating
        onDispose { view.keepScreenOn = false }
    }

    if (subtitleMode) {
        BackHandler { subtitleMode = false }
        SubtitleScreen(s, onExit = { subtitleMode = false }, onToggleMic = toggleMic)
        return
    }

    val active = when (s.tab) { Tab.TRANSLATE -> s.listening; Tab.HEARING -> s.hearOn; Tab.ANIMALS -> s.animalListening; Tab.DICTATE -> s.dictating }
    val level = when (s.tab) {
        Tab.HEARING -> ((s.hearInDb + 70f) / 70f).coerceIn(0f, 1f)
        else -> s.level
    }

    Box(Modifier.fillMaxSize().neonBackground()) {
        Column(Modifier.fillMaxSize()) {
            Header(onCrest = { showCredits = true }) {
                if (s.tab == Tab.TRANSLATE || s.tab == Tab.HEARING) {
                    IconButton(onClick = { subtitleMode = true }) { Icon(Icons.Filled.Fullscreen, "Ondertitelmodus", tint = Neon.Cyan) }
                }
                IconButton(onClick = {
                    when (s.tab) { Tab.ANIMALS -> vm.clearAnimals(); Tab.DICTATE -> vm.clearDictation(); else -> vm.clearLines() }
                }) {
                    Icon(Icons.Filled.DeleteSweep, "Wissen", tint = Neon.Cyan)
                }
                IconButton(onClick = { showSettings = true }) { Icon(Icons.Filled.Settings, "Instellingen", tint = Neon.Cyan) }
            }
            NeonTabs(
                listOf(
                    TabItem(Tab.TRANSLATE, "Vertalen", Icons.Filled.Translate),
                    TabItem(Tab.HEARING, "Superhoren", Icons.Filled.Hearing),
                    TabItem(Tab.ANIMALS, "Dieren", Icons.Filled.Pets),
                    TabItem(Tab.DICTATE, "Dicteren", Icons.Filled.EditNote),
                ),
                s.tab, vm::setTab,
            )
            Box(Modifier.weight(1f).fillMaxWidth()) {
                when (s.tab) {
                    Tab.TRANSLATE -> Column(Modifier.fillMaxSize()) {
                        Controls(s, vm)
                        Box(
                            Modifier.weight(1f).fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp)
                                .glass(20.dp).hudCorners()
                        ) { SubtitleList(s, vm, Modifier.fillMaxSize()) }
                    }
                    Tab.HEARING -> HearingScreen(s, vm, Modifier.fillMaxSize())
                    Tab.ANIMALS -> AnimalScreen(s, vm, Modifier.fillMaxSize())
                    Tab.DICTATE -> DictateScreen(
                        s, vm, Modifier.fillMaxSize(),
                        onSave = { saveDocx.launch(vm.exportFileName()) },
                        onShare = shareDocx,
                    )
                }
                Box(Modifier.align(Alignment.BottomEnd).padding(end = 6.dp, bottom = 2.dp)) {
                    GlowMic(
                        active = active,
                        idleIcon = if (s.tab == Tab.HEARING) Icons.Filled.Hearing else Icons.Filled.Mic,
                        onClick = when (s.tab) { Tab.TRANSLATE -> toggleMic; Tab.HEARING -> toggleHearing; Tab.ANIMALS -> toggleAnimals; Tab.DICTATE -> toggleDictation },
                    )
                }
            }
            StatusStrip(s.status, level, active)
        }
    }

    if (showSettings) SettingsSheet(s, vm) { showSettings = false }
    if (showCredits) CreditsDialog { showCredits = false }
}

// ------------------------------------------------------------------------ translate tab

@Composable
private fun Controls(s: UiState, vm: TranslatorViewModel) {
    val conv = s.mode == Mode.CONVERSATION
    Column(Modifier.padding(horizontal = 12.dp, vertical = 6.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            LanguagePanel(
                label = if (conv) "Hun taal" else "Uit taal",
                value = if (conv) s.convSource else s.source,
                includeAuto = !conv,
                onPick = vm::setSource,
                modifier = Modifier.weight(1f),
            )
            Box(
                Modifier.padding(horizontal = 6.dp).size(40.dp).glass(20.dp)
                    .clickable(enabled = s.source != Languages.AUTO, onClick = vm::swap),
                contentAlignment = Alignment.Center,
            ) { Icon(Icons.Filled.SwapHoriz, "Omdraaien", tint = Neon.Cyan) }
            LanguagePanel(
                label = if (conv) "Mijn taal" else "Naar taal",
                value = s.target,
                includeAuto = false,
                onPick = vm::setTarget,
                modifier = Modifier.weight(1f),
            )
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            NeonChip("Eenrichting", s.mode == Mode.ONE_WAY) { vm.setMode(Mode.ONE_WAY) }
            NeonChip("Gesprek", s.mode == Mode.CONVERSATION) { vm.setMode(Mode.CONVERSATION) }
            NeonChip("Op toestel", s.engine == Engine.ON_DEVICE) { vm.setEngine(Engine.ON_DEVICE) }
            NeonChip("PC (Ollama)", s.engine == Engine.OLLAMA) { vm.setEngine(Engine.OLLAMA) }
            NeonChip("🔊 Voorlezen", s.speak, Neon.Orange) { vm.setSpeak(!s.speak) }
        }
        if (conv) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TalkButton("Ik spreek", s.target, s.side == Side.MINE, s.listening, Modifier.weight(1f)) {
                    vm.setSide(if (s.side == Side.MINE) Side.AUTO else Side.MINE)
                }
                TalkButton("Ander spreekt", s.convSource, s.side == Side.THEIRS, s.listening, Modifier.weight(1f)) {
                    vm.setSide(if (s.side == Side.THEIRS) Side.AUTO else Side.THEIRS)
                }
            }
        }
        val auto = (s.mode == Mode.ONE_WAY && s.source == Languages.AUTO) || (conv && s.side == Side.AUTO)
        if (auto) {
            val how = if (s.recognizer == Recognizer.WHISPER && WhisperLib.available) "Whisper (offline)"
                else if (Build.VERSION.SDK_INT >= 34) "Android" else "tekst-gok – zet Whisper aan in Instellingen"
            Text(
                "AUTO · herkend: ${s.detected?.let { it.flag + " " + it.name } ?: "–"} · $how" +
                    if (conv) "   (tik een knop om iemand vast te zetten)" else "",
                fontSize = 12.sp, color = Neon.Cyan,
            )
        }
    }
}

@Composable
private fun TalkButton(label: String, lang: Lang, selected: Boolean, listening: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val color = if (selected) Neon.Orange else Neon.Cyan
    Row(
        modifier.glass(16.dp, edge = color, active = selected).clickable(onClick = onClick).padding(horizontal = 12.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Filled.Mic, null, tint = color, modifier = Modifier.size(22.dp))
        Spacer(Modifier.width(6.dp))
        Column(Modifier.weight(1f)) {
            Text(label, color = if (selected) Neon.Orange else Neon.Text, fontWeight = FontWeight.SemiBold, fontSize = 14.sp, maxLines = 1)
            Text("${lang.flag} ${lang.name}", color = Neon.Dim, fontSize = 12.sp, maxLines = 1)
        }
        if (selected) Equalizer(listening)
    }
}

@Composable
private fun LanguagePanel(label: String, value: Lang, includeAuto: Boolean, onPick: (Lang) -> Unit, modifier: Modifier) {
    var open by remember { mutableStateOf(false) }
    Column(modifier.glass(18.dp).padding(10.dp)) {
        Text(label, color = Neon.Dim, fontSize = 12.sp)
        Spacer(Modifier.height(6.dp))
        Box {
            Row(
                Modifier.fillMaxWidth().glass(12.dp).clickable { open = true }.padding(horizontal = 10.dp, vertical = 9.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(value.flag, fontSize = 18.sp)
                Spacer(Modifier.width(6.dp))
                Text(if (value == Languages.AUTO) "Auto" else value.name, Modifier.weight(1f), color = Neon.Text, fontWeight = FontWeight.SemiBold, fontSize = 16.sp, maxLines = 1)
                Icon(Icons.Filled.KeyboardArrowDown, null, tint = Neon.Cyan)
            }
            DropdownMenu(expanded = open, onDismissRequest = { open = false }, modifier = Modifier.heightIn(max = 440.dp)) {
                val items = if (includeAuto) listOf(Languages.AUTO) + Languages.all else Languages.all
                items.forEach { l ->
                    DropdownMenuItem(text = { Text("${l.flag}  ${l.name}") }, onClick = { onPick(l); open = false })
                }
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
        EmptyState(
            "Druk op de microfoon en begin te praten.",
            "De vertaling verschijnt hier als ondertitel.",
            modifier.padding(16.dp),
        )
        return
    }
    LazyColumn(
        modifier.fillMaxWidth(),
        state = listState,
        contentPadding = PaddingValues(start = 14.dp, end = 14.dp, top = 16.dp, bottom = 120.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        items(s.lines, key = { it.id }) { line ->
            Column(Modifier.fillMaxWidth().glass(14.dp, edge = Neon.Blue).clickable { vm.speakLine(line) }.padding(12.dp)) {
                Text("${line.from.flag} ${line.from.name}  →  ${line.to.flag} ${line.to.name}", fontSize = 11.sp, color = Neon.Cyan)
                Text(line.original, fontSize = 14.sp, color = Neon.Dim)
                Spacer(Modifier.height(4.dp))
                Text(
                    if (line.pending) "…" else line.translated,
                    fontSize = s.textSize.sp, lineHeight = (s.textSize * 1.25f).sp,
                    fontWeight = FontWeight.SemiBold, color = Neon.Text,
                )
            }
        }
        if (s.partial.isNotEmpty()) {
            item(key = "partial") {
                Column(Modifier.fillMaxWidth().padding(12.dp)) {
                    Text(s.partial, fontSize = 14.sp, color = Neon.Dim)
                    if (s.partialTranslation.isNotEmpty()) {
                        Text(s.partialTranslation, fontSize = s.textSize.sp, lineHeight = (s.textSize * 1.25f).sp, color = Neon.Orange)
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

// ------------------------------------------------------------------------ superhoren tab

@Composable
private fun HearingScreen(s: UiState, vm: TranslatorViewModel, modifier: Modifier) {
    val h = s.hear
    var headphones by remember { mutableStateOf(vm.headphones()) }
    LaunchedEffect(s.hearOn) { headphones = vm.headphones() }
    Column(modifier.fillMaxWidth()) {
        Column(
            Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp).glass(20.dp).hudCorners()
                .then(if (s.hearSubtitles) Modifier.heightIn(max = 360.dp) else Modifier)
                .verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(
                if (headphones) "🎧 Oortjes aangesloten" else "⚠ Geen oortjes gevonden – sluit oortjes/koptelefoon aan",
                color = if (headphones) MaterialTheme.colorScheme.primary else Color(0xFFFFB74D),
                fontWeight = FontWeight.SemiBold,
            )
            Text(
                "Richt de achterkant van je toestel op wat je wilt horen. Zachte geluiden worden versterkt; " +
                    "harde geluiden worden altijd begrensd tot het plafond (gehoorbescherming). Bluetooth-oortjes hebben wat vertraging, met draad is direct.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.65f),
            )
            // meters
            MeterRow("Ingang", ((s.hearInDb + 70f) / 70f).coerceIn(0f, 1f), "${s.hearInDb.toInt()} dB", Accent)
            MeterRow("Versterking", ((s.hearGainDb + 10f) / 50f).coerceIn(0f, 1f), "${s.hearGainDb.toInt()} dB", Accent2)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier.size(14.dp).background(
                        if (s.hearOn && s.hearLimiting) Color(0xFFE53935) else Color(0xFF2E3A46),
                        shape = androidx.compose.foundation.shape.CircleShape,
                    )
                )
                Spacer(Modifier.width(8.dp))
                Text(if (s.hearLimiting) "Begrenzer actief – hard geluid getemd" else "Begrenzer paraat", style = MaterialTheme.typography.bodySmall)
            }

            Text("Maximale versterking: ${h.maxGainDb.toInt()} dB", style = MaterialTheme.typography.labelLarge)
            Slider(h.maxGainDb, { v -> vm.setHear { it.copy(maxGainDb = v) } }, valueRange = 0f..40f)
            Text("Plafond (gehoorbescherming): ${h.ceilingDb.toInt()} dB", style = MaterialTheme.typography.labelLarge)
            Slider(h.ceilingDb, { v -> vm.setHear { it.copy(ceilingDb = v) } }, valueRange = -30f..-6f)
            Text("Volume: ${(h.volume * 100).toInt()}%", style = MaterialTheme.typography.labelLarge)
            Slider(h.volume, { v -> vm.setHear { it.copy(volume = v) } }, valueRange = 0.05f..1f)

            SwitchRow("Stemmen naar voren halen", h.voiceBoost) { b -> vm.setHear { it.copy(voiceBoost = b) } }
            SwitchRow("Ruisonderdrukking (gate)", h.noiseGate) { b -> vm.setHear { it.copy(noiseGate = b) } }
            SwitchRow("Achterste microfoon (richten)", h.rearMic) { b -> vm.setHear { it.copy(rearMic = b) } }
            SwitchRow("Ondertitels + vertaling (Whisper)", s.hearSubtitles, vm::setHearSubtitles)
            if (s.hearSubtitles) {
                Text(
                    "Talen en vertaalrichting komen van het tabblad Vertalen.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f),
                )
            }
            if (!headphones && !s.hearOn) {
                TextButton(onClick = { vm.startHearing(force = true) }) { Text("Toch starten zonder oortjes (op eigen risico)") }
            }
            if (!s.hearSubtitles) Spacer(Modifier.height(90.dp))
        }
        if (s.hearSubtitles) {
            HorizontalDivider()
            SubtitleList(s, vm, Modifier.weight(1f))
        }
    }
}

@Composable
private fun MeterRow(label: String, value: Float, text: String, color: Color) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.width(96.dp), style = MaterialTheme.typography.bodySmall)
        LinearProgressIndicator(progress = { value }, Modifier.weight(1f).height(8.dp), color = color)
        Text(text, Modifier.width(60.dp), style = MaterialTheme.typography.bodySmall, textAlign = TextAlign.End)
    }
}

// ------------------------------------------------------------------------ dictate tab

@Composable
private fun DictateScreen(s: UiState, vm: TranslatorViewModel, modifier: Modifier, onSave: () -> Unit, onShare: () -> Unit) {
    val scroll = rememberScrollState()
    LaunchedEffect(s.dictText.length, s.dictLive.length) { if (s.dictating || s.dictBusy) scroll.animateScrollTo(scroll.maxValue) }
    Column(
        modifier.verticalScroll(scroll).padding(horizontal = 12.dp).padding(bottom = 110.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        // language + recognizer
        Row(verticalAlignment = Alignment.CenterVertically) {
            LanguagePanel("Dicteertaal", s.dictLang, includeAuto = false, onPick = vm::setDictLang, modifier = Modifier.weight(1f))
            Spacer(Modifier.width(8.dp))
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                NeonChip("Android (live)", s.dictRecognizer == Recognizer.ANDROID) { vm.setDictRecognizer(Recognizer.ANDROID) }
                NeonChip("Whisper (offline)", s.dictRecognizer == Recognizer.WHISPER) { vm.setDictRecognizer(Recognizer.WHISPER) }
            }
        }

        // editor
        Column(Modifier.fillMaxWidth().glass(20.dp, active = s.dictating).hudCorners().padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(if (s.dictating) "● Dicteren…" else "Dictaat", color = if (s.dictating) Neon.Orange else Neon.Cyan, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                Text("${Regex("\\p{L}+").findAll(s.dictText).count()} woorden", color = Neon.Dim, fontSize = 12.sp)
            }
            Spacer(Modifier.height(6.dp))
            androidx.compose.foundation.text.BasicTextField(
                value = s.dictText,
                onValueChange = vm::setDictText,
                textStyle = androidx.compose.ui.text.TextStyle(color = Neon.Text, fontSize = 17.sp, lineHeight = 24.sp),
                cursorBrush = androidx.compose.ui.graphics.SolidColor(Neon.Cyan),
                modifier = Modifier.fillMaxWidth().heightIn(min = 150.dp),
                decorationBox = { inner ->
                    if (s.dictText.isEmpty()) {
                        Text(
                            "Druk op de microfoon en spreek. Zeg \"punt\", \"komma\", \"vraagteken\" of \"nieuwe alinea\". " +
                                "Begin met \"titel …\" voor een eigen titel. Je kunt de tekst hier ook zelf aanpassen.",
                            color = Neon.Dim, fontSize = 15.sp,
                        )
                    }
                    inner()
                },
            )
            if (s.dictPartial.isNotBlank()) Text(s.dictPartial, color = Neon.Orange, fontSize = 17.sp)
        }

        // analysis
        Column(Modifier.fillMaxWidth().glass(20.dp).padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("✨ Analyse – maak er iets logisch van", fontWeight = FontWeight.SemiBold)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                AiEngine.entries.forEach { e -> NeonChip(e.label, s.dictEngine == e) { vm.setDictEngine(e) } }
            }
            if (s.dictEngine != AiEngine.RULES) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Dictation.Style.entries.forEach { st -> NeonChip(st.label, s.dictStyle == st, Neon.Orange) { vm.setDictStyle(st) } }
                }
            }
            Text(
                when (s.dictEngine) {
                    AiEngine.RULES -> "Direct en offline: leestekens, hoofdletters, opvulwoorden weg, alinea's, titel, genummerde lijsten, actiepunten en kernwoorden."
                    AiEngine.PHONE -> "AI op je telefoon (${s.llmModel.label}): herschrijft tot een logische tekst met samenvatting. Offline, duurt ±1 minuut."
                    AiEngine.OLLAMA -> "AI op je pc (${s.ollamaModel}): de beste kwaliteit. Stel het adres in bij Instellingen."
                },
                color = Neon.Dim, fontSize = 12.sp,
            )
            if (s.dictEngine == AiEngine.PHONE && !vm.llmDownloaded(s.llmModel)) {
                OutlinedButton(onClick = vm::downloadLlm, enabled = !s.dictBusy) { Text("AI-model downloaden (${s.llmModel.sizeMb} MB, eenmalig)") }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = vm::analyzeDictation, enabled = !s.dictBusy && s.dictText.isNotBlank()) {
                    Icon(Icons.Filled.AutoAwesome, null); Spacer(Modifier.width(6.dp)); Text(if (s.dictBusy) "Bezig…" else "Analyseer")
                }
                if (s.dictBusy && s.dictEngine == AiEngine.PHONE) OutlinedButton(onClick = vm::cancelAi) { Text("Stop") }
            }
        }

        // result preview
        val preview = if (s.dictBusy && s.dictLive.isNotBlank()) s.dictLive else s.dictResult
        if (preview.isNotBlank()) {
            Column(Modifier.fillMaxWidth().glass(20.dp, edge = Neon.Orange, active = true).padding(16.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(if (s.dictBusy) "AI schrijft…" else "Resultaat", color = Neon.Orange, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                    if (!s.dictBusy) IconButton(onClick = vm::clearDictResult) { Icon(Icons.Filled.Close, "Resultaat wissen", tint = Neon.Dim) }
                }
                MarkdownPreview(preview)
            }
        }

        // export
        Column(Modifier.fillMaxWidth().glass(20.dp).padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("📄 Word (.docx)", fontWeight = FontWeight.SemiBold)
            SwitchRow("Origineel dictaat als bijlage toevoegen", s.dictWithOriginal, vm::setDictWithOriginal)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = onSave, enabled = s.dictText.isNotBlank() && !s.dictBusy) { Icon(Icons.Filled.Save, null); Spacer(Modifier.width(6.dp)); Text("Opslaan") }
                OutlinedButton(onClick = onShare, enabled = s.dictText.isNotBlank() && !s.dictBusy) { Icon(Icons.Filled.Share, null); Spacer(Modifier.width(6.dp)); Text("Delen") }
            }
            if (s.dictResult.isBlank()) Text("Zonder analyse gebruikt de export automatisch de snelle regel-analyse.", color = Neon.Dim, fontSize = 12.sp)
        }
    }
}

/** Renders markdown-lite (# title, ## heading, - bullet, 1. item, **bold**) in the app style. */
@Composable
private fun MarkdownPreview(md: String) {
    var n = 0
    Dictation.parse(md).forEach { b ->
        if (b.type != "ol") n = 0
        val text = b.text.replace("**", "")
        when (b.type) {
            "title" -> Text(text, color = Neon.Text, fontSize = 22.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(bottom = 6.dp))
            "h1", "h2" -> Text(text, color = Neon.Cyan, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 10.dp, bottom = 2.dp))
            "ul" -> Row { Text("•  ", color = Neon.Cyan); Text(text, color = Neon.Text) }
            "ol" -> { n++; Row { Text("$n.  ", color = Neon.Cyan); Text(text, color = Neon.Text) } }
            "meta" -> Text(text, color = Neon.Dim, fontSize = 12.sp)
            else -> Text(text, color = Neon.Text, modifier = Modifier.padding(vertical = 3.dp))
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
        Box(Modifier.fillMaxWidth().glass(20.dp, edge = Neon.Orange, active = s.animalNow != null).hudCorners(Neon.Orange)) {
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

            Section("Taalherkenning (wie praat er?)")
            Text(
                "Whisper luistert naar het geluid zelf en kiest per zin tussen jouw talen – werkt offline en op elke Android-versie. " +
                    "Android-herkenning geeft live tekst tijdens het praten, maar herkent de taal alleen op sommige Android 14+ toestellen.",
                style = MaterialTheme.typography.bodySmall,
            )
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                FilterChip(s.recognizer == Recognizer.WHISPER, { vm.setRecognizer(Recognizer.WHISPER) }, { Text("Whisper (aanbevolen)") })
                FilterChip(s.recognizer == Recognizer.ANDROID, { vm.setRecognizer(Recognizer.ANDROID) }, { Text("Android (live)") })
            }
            if (s.recognizer == Recognizer.WHISPER) {
                Text("Whisper-model:", style = MaterialTheme.typography.bodySmall)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    WhisperModel.entries.forEach { m ->
                        val have = vm.whisperDownloaded(m)
                        FilterChip(s.whisperModel == m, { vm.setWhisperModel(m) }, { Text("${m.label} · ${m.sizeMb} MB" + if (have) " ✓" else "") })
                    }
                }
                OutlinedButton(onClick = vm::downloadWhisper, enabled = !s.whisperBusy) { Text(if (s.whisperBusy) "Bezig…" else "Model nu downloaden") }
                if (!WhisperLib.available) Text("Whisper kon op dit toestel niet geladen worden.", color = Color(0xFFE57373))
            }

            Section("Dicteer-AI op de telefoon")
            Text(
                "Een klein taalmodel dat op je telefoon zelf draait (geen internet of pc nodig). Eén keer downloaden; " +
                    "groter = beter Nederlands maar trager en meer geheugen.",
                style = MaterialTheme.typography.bodySmall,
            )
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                LlmModel.entries.forEach { m ->
                    val have = vm.llmDownloaded(m)
                    FilterChip(s.llmModel == m, { vm.setLlmModel(m) }, { Text("${m.label} · ${m.sizeMb} MB" + if (have) " ✓" else "") })
                }
            }
            OutlinedButton(onClick = vm::downloadLlm, enabled = !s.dictBusy) { Text(if (s.dictBusy) "Bezig…" else "AI-model downloaden") }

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
