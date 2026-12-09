package nl.endless.translator

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

const val APP_VERSION = "1.2"

// ------------------------------------------------------------------ palette

object Neon {
    val Bg0 = Color(0xFF030913)
    val Bg1 = Color(0xFF07162A)
    val Glass = Color(0xFF0C1B30)
    val Glass2 = Color(0xFF0A1526)
    val Cyan = Color(0xFF39C6FF)
    val Blue = Color(0xFF1E7BFF)
    val Orange = Color(0xFFFFA726)
    val Green = Color(0xFF3DDC84)
    val Red = Color(0xFFFF5252)
    val Text = Color(0xFFE8F3FF)
    val Dim = Color(0xFF8FA6C2)
}

/** App background: deep navy with a soft glow at the top and a faint tech grid. */
fun Modifier.neonBackground(): Modifier = this
    .background(Brush.verticalGradient(listOf(Neon.Bg1, Neon.Bg0, Neon.Bg0)))
    .drawBehind {
        drawCircle(
            Brush.radialGradient(listOf(Neon.Blue.copy(alpha = 0.18f), Color.Transparent), center = Offset(size.width / 2, 0f), radius = size.width),
            radius = size.width, center = Offset(size.width / 2, 0f),
        )
        val step = 36.dp.toPx()
        var x = 0f
        while (x < size.width) { drawLine(Neon.Cyan.copy(alpha = 0.025f), Offset(x, 0f), Offset(x, size.height)); x += step }
        var y = 0f
        while (y < size.height) { drawLine(Neon.Cyan.copy(alpha = 0.025f), Offset(0f, y), Offset(size.width, y)); y += step }
    }

/** Translucent glass panel with a glowing edge. */
fun Modifier.glass(radius: Dp = 18.dp, edge: Color = Neon.Cyan, active: Boolean = false): Modifier {
    val shape = RoundedCornerShape(radius)
    return this
        .drawBehind {
            if (active) {
                drawRoundRect(
                    edge.copy(alpha = 0.22f),
                    topLeft = Offset(-6f, -6f), size = Size(size.width + 12f, size.height + 12f),
                    cornerRadius = androidx.compose.ui.geometry.CornerRadius(radius.toPx() + 6f),
                )
            }
        }
        .clip(shape)
        .background(Brush.verticalGradient(listOf(Neon.Glass.copy(alpha = 0.92f), Neon.Glass2.copy(alpha = 0.92f))))
        .border(
            if (active) 2.dp else 1.dp,
            Brush.verticalGradient(listOf(edge.copy(alpha = if (active) 1f else 0.55f), edge.copy(alpha = if (active) 0.7f else 0.12f))),
            shape,
        )
}

/** Sci-fi corner brackets like a HUD frame. */
fun Modifier.hudCorners(color: Color = Neon.Cyan, len: Dp = 22.dp): Modifier = drawWithContent {
    drawContent()
    val l = len.toPx(); val w = 2.dp.toPx(); val i = 10.dp.toPx()
    val c = color.copy(alpha = 0.8f)
    // top-left
    drawLine(c, Offset(i, i), Offset(i + l, i), w, StrokeCap.Round); drawLine(c, Offset(i, i), Offset(i, i + l), w, StrokeCap.Round)
    // top-right
    drawLine(c, Offset(size.width - i, i), Offset(size.width - i - l, i), w, StrokeCap.Round); drawLine(c, Offset(size.width - i, i), Offset(size.width - i, i + l), w, StrokeCap.Round)
    // bottom-left
    drawLine(c, Offset(i, size.height - i), Offset(i + l, size.height - i), w, StrokeCap.Round); drawLine(c, Offset(i, size.height - i), Offset(i, size.height - i - l), w, StrokeCap.Round)
    // bottom-right
    drawLine(c, Offset(size.width - i, size.height - i), Offset(size.width - i - l, size.height - i), w, StrokeCap.Round); drawLine(c, Offset(size.width - i, size.height - i), Offset(size.width - i, size.height - i - l), w, StrokeCap.Round)
}

// ------------------------------------------------------------------ header & tabs

@Composable
fun Header(onCrest: () -> Unit, actions: @Composable RowScope.() -> Unit) {
    Row(
        Modifier.fillMaxWidth().statusBarsPadding().padding(start = 12.dp, end = 6.dp, top = 6.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Image(
            painterResource(R.drawable.wapen), contentDescription = "Wapen van Endless – credits",
            modifier = Modifier.height(48.dp).clickable(onClick = onCrest),
        )
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text("Universal", color = Neon.Text, fontSize = 18.sp, fontWeight = FontWeight.SemiBold, lineHeight = 19.sp)
            Text("Translator", color = Neon.Cyan, fontSize = 20.sp, fontWeight = FontWeight.Bold, lineHeight = 21.sp)
        }
        actions()
    }
}

data class TabItem(val tab: Tab, val label: String, val icon: ImageVector)

@Composable
fun NeonTabs(items: List<TabItem>, selected: Tab, onSelect: (Tab) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        items.forEach { item ->
            val on = item.tab == selected
            Column(
                Modifier.weight(1f).glass(14.dp, active = on).clickable { onSelect(item.tab) }.padding(vertical = 8.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Icon(item.icon, null, tint = if (on) Neon.Cyan else Neon.Dim, modifier = Modifier.size(22.dp))
                Text(item.label, color = if (on) Neon.Text else Neon.Dim, fontSize = 12.sp, fontWeight = if (on) FontWeight.SemiBold else FontWeight.Normal)
            }
        }
    }
}

@Composable
fun NeonChip(text: String, selected: Boolean, color: Color = Neon.Cyan, onClick: () -> Unit) {
    Text(
        text,
        Modifier.glass(20.dp, edge = color, active = selected).clickable(onClick = onClick).padding(horizontal = 12.dp, vertical = 7.dp),
        color = if (selected) color else Neon.Dim,
        fontSize = 13.sp,
        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
    )
}

// ------------------------------------------------------------------ mic button & meters

@Composable
fun GlowMic(active: Boolean, idleIcon: ImageVector = Icons.Filled.Mic, size: Dp = 84.dp, onClick: () -> Unit) {
    val t = rememberInfiniteTransition(label = "mic")
    val pulse by t.animateFloat(1f, 1.45f, infiniteRepeatable(tween(1300, easing = LinearEasing), RepeatMode.Restart), label = "p")
    val color = if (active) Neon.Orange else Neon.Cyan
    Box(Modifier.size(size * 1.5f), contentAlignment = Alignment.Center) {
        Canvas(Modifier.size(size * 1.5f)) {
            val r = size.toPx() / 2
            if (active) drawCircle(color.copy(alpha = (1.45f - pulse) * 1.1f), radius = r * pulse, style = Stroke(3.dp.toPx()))
            drawCircle(Brush.radialGradient(listOf(color.copy(alpha = 0.45f), Color.Transparent), radius = r * 1.5f), radius = r * 1.5f)
        }
        Box(
            Modifier.size(size).clip(CircleShape)
                .background(Brush.radialGradient(listOf(color.copy(alpha = 0.95f), Neon.Blue.copy(alpha = 0.55f), Neon.Bg1)))
                .border(2.dp, Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.9f), color)), CircleShape)
                .clickable(onClick = onClick),
            contentAlignment = Alignment.Center,
        ) {
            Icon(if (active) Icons.Filled.Stop else idleIcon, if (active) "Stop" else "Start", tint = Color.White, modifier = Modifier.size(size * 0.45f))
        }
    }
}

@Composable
fun SignalBars(level: Float, active: Boolean) {
    Row(horizontalArrangement = Arrangement.spacedBy(3.dp), verticalAlignment = Alignment.Bottom) {
        for (i in 0 until 4) {
            val lit = active && level * 4.5f > i
            Box(
                Modifier.width(5.dp).height((7 + i * 5).dp).clip(RoundedCornerShape(2.dp))
                    .background(if (lit) Neon.Green else Neon.Dim.copy(alpha = 0.25f))
            )
        }
    }
}

@Composable
fun Equalizer(active: Boolean, color: Color = Neon.Orange) {
    val t = rememberInfiniteTransition(label = "eq")
    val ph by t.animateFloat(0f, (2 * PI).toFloat(), infiniteRepeatable(tween(900, easing = LinearEasing)), label = "ph")
    Row(horizontalArrangement = Arrangement.spacedBy(2.dp), verticalAlignment = Alignment.CenterVertically) {
        for (i in 0 until 6) {
            val h = if (active) 6f + 12f * abs(sin(ph + i * 0.9f)) else 4f
            Box(Modifier.width(2.dp).height(h.dp).background(color, RoundedCornerShape(1.dp)))
        }
    }
}

@Composable
fun StatusStrip(status: String, level: Float, active: Boolean) {
    val warn = status.contains("⚠") || status.contains("Geen ", ignoreCase = false) || status.contains("fout", true) ||
        status.contains("niet ", true) || status.contains("mislukt", true)
    val ok = !warn && (status.startsWith("Verbonden") || status.startsWith("Klaar") || status.contains("klaar"))
    Row(
        Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 10.dp, vertical = 6.dp)
            .glass(14.dp).padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            when { warn -> Icons.Filled.Warning; ok -> Icons.Filled.CheckCircle; else -> Icons.Filled.Info },
            null, tint = when { warn -> Neon.Orange; ok -> Neon.Green; else -> Neon.Cyan }, modifier = Modifier.size(20.dp),
        )
        Spacer(Modifier.width(10.dp))
        Text(status.ifBlank { "Klaar voor gebruik" }, Modifier.weight(1f), color = Neon.Text, fontSize = 13.sp, maxLines = 2)
        SignalBars(level, active)
    }
}

// ------------------------------------------------------------------ holographic globe

@Composable
fun HoloGlobe(modifier: Modifier = Modifier) {
    val t = rememberInfiniteTransition(label = "globe")
    val spin by t.animateFloat(0f, 360f, infiniteRepeatable(tween(24000, easing = LinearEasing)), label = "spin")
    val orbit by t.animateFloat(0f, 360f, infiniteRepeatable(tween(6000, easing = LinearEasing)), label = "orbit")
    Canvas(modifier) {
        val c = Offset(size.width / 2, size.height / 2)
        val r = minOf(size.width, size.height) * 0.30f
        // glow + sphere
        drawCircle(Brush.radialGradient(listOf(Neon.Blue.copy(alpha = 0.35f), Color.Transparent), center = c, radius = r * 2f), radius = r * 2f, center = c)
        drawCircle(Brush.radialGradient(listOf(Neon.Blue.copy(alpha = 0.55f), Neon.Bg1.copy(alpha = 0.6f)), center = Offset(c.x - r * 0.3f, c.y - r * 0.3f), radius = r * 1.3f), radius = r, center = c)
        drawCircle(Neon.Cyan.copy(alpha = 0.8f), radius = r, center = c, style = Stroke(1.5.dp.toPx()))
        // meridians
        for (k in 0 until 9) {
            val lon = Math.toRadians((spin + k * 20.0) % 180.0)
            val w = (r * abs(cos(lon))).toFloat()
            drawOval(Neon.Cyan.copy(alpha = 0.28f), topLeft = Offset(c.x - w, c.y - r), size = Size(w * 2, r * 2), style = Stroke(1.dp.toPx()))
        }
        // parallels
        for (k in -3..3) {
            val lat = k * 22.5 * PI / 180
            val y = c.y + (r * sin(lat)).toFloat()
            val w = (r * cos(lat)).toFloat()
            drawOval(Neon.Cyan.copy(alpha = 0.22f), topLeft = Offset(c.x - w, y - w * 0.12f), size = Size(w * 2, w * 0.24f), style = Stroke(1.dp.toPx()))
        }
        // "continents": dot clusters that rotate with the globe
        val seeds = listOf(-40 to 20, -10 to 45, 20 to -10, 60 to 30, 100 to 10, 140 to -25, 200 to 40, 250 to -5, 300 to 25)
        for ((lon0, lat0) in seeds) for (d in 0 until 14) {
            val lon = Math.toRadians(lon0 + spin + (d % 5) * 6.0)
            val lat = Math.toRadians(lat0 + (d / 5) * 7.0 - 7)
            val z = cos(lat) * cos(lon)
            if (z < 0) continue
            val px = c.x + (r * cos(lat) * sin(lon)).toFloat()
            val py = c.y - (r * sin(lat)).toFloat()
            drawCircle(Neon.Cyan.copy(alpha = (0.25 + 0.6 * z).toFloat()), radius = 1.6.dp.toPx(), center = Offset(px, py))
        }
        // orbit rings
        rotate(-12f, c) {
            for ((i, f) in listOf(1.55f, 1.85f).withIndex()) {
                val w = r * f
                drawOval(Neon.Cyan.copy(alpha = 0.45f - i * 0.15f), topLeft = Offset(c.x - w, c.y - w * 0.22f), size = Size(w * 2, w * 0.44f), style = Stroke(1.5.dp.toPx()))
            }
            val a = Math.toRadians(orbit.toDouble())
            val w = r * 1.55f
            val p = Offset(c.x + (w * cos(a)).toFloat(), c.y + (w * 0.22f * sin(a)).toFloat())
            drawCircle(Neon.Cyan.copy(alpha = 0.35f), radius = 7.dp.toPx(), center = p)
            drawCircle(Color.White, radius = 2.5.dp.toPx(), center = p)
        }
    }
}

@Composable
fun EmptyState(title: String, subtitle: String, modifier: Modifier = Modifier) {
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
        HoloGlobe(Modifier.fillMaxWidth().height(240.dp))
        Text(title, color = Neon.Text, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center)
        Spacer(Modifier.height(4.dp))
        Text(subtitle, color = Neon.Dim, fontSize = 14.sp, textAlign = TextAlign.Center)
    }
}

// ------------------------------------------------------------------ credits

@Composable
fun CreditsDialog(onDismiss: () -> Unit) {
    val uri = LocalUriHandler.current
    val t = rememberInfiniteTransition(label = "crest")
    val breathe by t.animateFloat(0.97f, 1.03f, infiniteRepeatable(tween(2200), RepeatMode.Reverse), label = "b")
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Column(
            Modifier.fillMaxWidth(0.92f).glass(22.dp, active = true).hudCorners()
                .verticalScroll(rememberScrollState()).padding(22.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Image(painterResource(R.drawable.wapen), "Wapen van Endless", Modifier.height(150.dp).scale(breathe))
            Spacer(Modifier.height(8.dp))
            Text("Universal Translator", color = Neon.Cyan, fontSize = 22.sp, fontWeight = FontWeight.Bold)
            Text("versie $APP_VERSION", color = Neon.Dim, fontSize = 12.sp)
            Spacer(Modifier.height(10.dp))
            Text("Een Endless-productie", color = Neon.Text, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
            Text("Idee & ontwerp: Joris Zuijdervliet (Endless)", color = Neon.Text, fontSize = 14.sp, textAlign = TextAlign.Center)
            Text(
                "github.com/Endless1977/Universal-Translator",
                Modifier.clickable { uri.openUri("https://github.com/Endless1977/Universal-Translator") }.padding(4.dp),
                color = Neon.Cyan, fontSize = 13.sp,
            )
            Spacer(Modifier.height(12.dp))
            Text("Met dank aan", color = Neon.Orange, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
            val credits = listOf(
                "whisper.cpp – ggml-org (MIT)",
                "Whisper-spraakmodellen – OpenAI (MIT)",
                "ML Kit vertaling & taalherkenning – Google",
                "YAMNet-geluidsmodel – Google (Apache 2.0)",
                "TensorFlow Lite / MediaPipe – Google (Apache 2.0)",
                "llama.cpp – ggml-org (MIT) · Qwen2.5-modellen – Alibaba (Apache 2.0)",
                "Ollama – lokale taalmodellen (MIT)",
                "Jetpack Compose – Android (Apache 2.0)",
                "Code geschreven met Claude (Anthropic)",
            )
            credits.forEach { Text(it, color = Neon.Dim, fontSize = 13.sp, textAlign = TextAlign.Center) }
            Spacer(Modifier.height(14.dp))
            TextButton(onClick = onDismiss) { Text("Sluiten", color = Neon.Cyan) }
        }
    }
}
