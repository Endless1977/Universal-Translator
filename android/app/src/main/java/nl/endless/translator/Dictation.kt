package nl.endless.translator

import java.io.OutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * Dictation: turns raw speech-recognition text into a tidy document.
 *  - [clean]: spoken commands ("punt", "nieuwe alinea"…), filler words, repeats, capitals.
 *  - [analyze]: local "analysis" (title, paragraphs, numbered lists, action items, keywords, stats).
 *  - [prompt]/[tidyAi]: instructions + clean-up for an AI model (Ollama or on-device).
 * Every result is "markdown-lite" (# title, ## heading, - bullet, 1. item, paragraphs), which
 * [Docx] turns into a Word document. Kept free of Android classes so it is unit-tested on the JVM.
 * (Same algorithm as the JavaScript version in index.html.)
 */
object Dictation {

    enum class Style(val label: String, val nl: String, val en: String) {
        NOTE("Notitie", "een overzichtelijke notitie met korte alinea's en waar nuttig kopjes", "a clear note with short paragraphs and headings where useful"),
        LETTER("Brief", "een nette brief met aanhef, logische alinea's en afsluiting (geen samenvatting)", "a proper letter with salutation, logical paragraphs and closing (no summary)"),
        MINUTES("Verslag", "notulen/verslag met de kopjes Onderwerpen, Besluiten en Actiepunten", "minutes/report with the headings Topics, Decisions and Action items"),
        LIST("Lijst", "een overzichtelijke lijst met opsommingen, gegroepeerd onder kopjes", "a tidy list of bullet points, grouped under headings"),
        TEXT("Tekst", "een vloeiende, doorlopende tekst", "a fluent, continuous text"),
    }

    // Note: no (?U) flag – Android's ICU regex engine rejects it (and is Unicode-aware anyway).
    private fun rx(p: String) = Regex(p, RegexOption.IGNORE_CASE)

    private val CMD_NL = listOf(
        rx("\\bnieuwe alinea\\b") to "\n\n", rx("\\bnieuwe regel\\b") to "\n",
        rx("\\bdubbele punt\\b") to ":", rx("\\bpuntkomma\\b") to ";", rx("\\bvraagteken\\b") to "?",
        rx("\\buitroepteken\\b") to "!", rx("\\bkomma\\b") to ",", rx("\\bhaakje openen\\b") to "(", rx("\\bhaakje sluiten\\b") to ")",
    )
    private val CMD_EN = listOf(
        rx("\\bnew paragraph\\b") to "\n\n", rx("\\bnew line\\b") to "\n", rx("\\bfull stop\\b") to ".",
        rx("\\bquestion mark\\b") to "?", rx("\\bexclamation (?:mark|point)\\b") to "!", rx("\\bsemicolon\\b") to ";",
        rx("\\bcolon\\b") to ":", rx("\\bcomma\\b") to ",", rx("\\bopen bracket\\b") to "(", rx("\\bclose bracket\\b") to ")",
    )
    private val PUNT = rx("(^|\\s)(\\S+\\s+)?punt\\b")
    private val DET = setOf("het", "een", "dit", "dat", "elk", "ieder", "welk", "ons", "mijn", "jouw", "zijn", "haar", "op",
        "volgende", "eerste", "laatste", "belangrijkste", "dood")
    private val FILLERS = rx("\\b(?:eh|ehm|euh|uh|uhm|um|umm|erm|hm|hmm|mmm)\\b[,.]?\\s*")
    private val REPEAT = rx("\\b(\\p{L}+)(\\s+\\1\\b)+")
    private val STOP = ("de het een en of maar dat die dit deze is was zijn ben bent heb hebt heeft hebben had niet wel ook nog al dan als in op aan met voor van naar bij uit over om te tot door zo er hier daar wat wie waar hoe ik je jij u hij zij ze we wij jullie mij me mijn jouw zijn haar ons onze hun hen men kan kunnen kun moet moeten wil willen zal zullen zou zouden gaat gaan ga doe doen doet word wordt worden heel erg veel meer echt even gewoon eigenlijk toch dus nou ja nee oké okay " +
        "the a an and or but that this these those is are was were be been have has had not also still then than in on at with for of to from by about as it its i you he she we they me my your our their can could will would should must do does did just really very so yeah yes no okay")
        .split(" ").toSet()
    private val ACTION = rx("\\b(moet(?:en)?|niet vergeten|vergeet niet|zorgen dat|zorg dat|afspra(?:ak|ken)|bellen|mailen|regelen|uitzoeken|bestellen|kopen|deadline|uiterlijk|to ?do|need to|have to|must|remember to|don't forget|call|email|schedule|buy|order)\\b")
    private val ORD_NL = rx("^(ten eerste|ten tweede|ten derde|ten vierde|ten vijfde|als laatste|tot slot|eerst|daarna|vervolgens|ten slotte)[, ]+")
    private val ORD_EN = rx("^(first(?:ly)?|second(?:ly)?|third(?:ly)?|fourth(?:ly)?|next|then|finally|lastly)[, ]+")
    private val PARA_NL = rx("^(verder|daarnaast|bovendien|tot slot|samenvattend|kortom|conclusie|ten slotte|anderzijds|aan de andere kant|wat betreft|over)\\b")
    private val PARA_EN = rx("^(furthermore|moreover|in addition|finally|in conclusion|to summarize|on the other hand|regarding|about)\\b")
    private val SENT = Regex("[^.!?]+[.!?]+[\"')]?|[^.!?]+$")

    private fun cap(s: String): String =
        Regex("^(\\s*[\"'(]?)(\\p{L})").replace(s) { it.groupValues[1] + it.groupValues[2].uppercase() }

    fun sentences(p: String): List<String> = SENT.findAll(p).map { it.value.trim() }.filter { it.isNotEmpty() }.toList()

    /** Raw dictation (one recognised utterance per line) -> cleaned paragraphs. */
    fun clean(raw: String, lang: String = "nl"): List<String> {
        var t = "\n" + raw.trim() + "\n"
        val cmds = when (lang) { "nl" -> CMD_NL; "en" -> CMD_EN; else -> CMD_NL.take(2) }
        for ((re, rep) in cmds) t = re.replace(t, Regex.escapeReplacement(rep))
        if (lang == "nl") {
            t = PUNT.replace(t) { m ->
                val pre = m.groupValues[1]; val prev = m.groupValues[2]
                if (prev.trim().lowercase() in DET) m.value else "$pre$prev."
            }
        } else {
            t = Regex("(?i)\\bperiod\\b(?=\\s*(?:\\n|$))").replace(t, ".")
        }
        t = FILLERS.replace(t, "")
        t = REPEAT.replace(t) { it.groupValues[1] }
        t = Regex("[ \\t]+([.,!?;:)])").replace(t, "$1").replace(Regex("([(])\\s+"), "$1")
        t = Regex("([.,!?;:])(?=[^\\s\\d.,!?;:)\"'\\n])").replace(t, "$1 ")
        t = Regex("[ \\t]{2,}").replace(t, " ").replace(Regex(" *\\n *"), "\n")
        val paras = t.split(Regex("\\n{2,}")).map { p ->
            p.split("\n").map { it.trim() }.filter { it.isNotEmpty() }.joinToString(" ") { s0 ->
                var s = cap(s0)
                if (lang == "en") s = Regex("\\bi\\b").replace(s, "I")
                if (Regex("[.!?:;…]$").containsMatchIn(s)) s else "$s."
            }
        }.filter { it.isNotEmpty() }
        return paras.map { p -> Regex("([.!?])\\s+(\\p{Ll})").replace(p) { it.groupValues[1] + " " + it.groupValues[2].uppercase() } }
    }

    /** Local analysis -> markdown-lite. Instant, offline, no AI needed. */
    fun analyze(raw: String, lang: String = "nl", date: Date = Date()): String {
        val en = lang == "en"
        val lAct = if (en) "Action items" else "Actiepunten"
        val lKw = if (en) "Keywords" else "Kernwoorden"
        val lWords = if (en) "words" else "woorden"
        val lRead = if (en) "min reading time" else "min leestijd"
        val paras = clean(raw, lang).toMutableList()
        var title = ""
        if (paras.isNotEmpty()) {
            val m = Regex("(?i)^(?:titel|title)[:,]?\\s+([^.!?]+)[.!?]\\s*").find(paras[0])
            if (m != null) {
                title = cap(m.groupValues[1].trim())
                paras[0] = paras[0].substring(m.value.length).trim()
                if (paras[0].isEmpty()) paras.removeAt(0)
            }
        }
        val ord = if (en) ORD_EN else ORD_NL
        val para = if (en) PARA_EN else PARA_NL
        data class B(val type: String, val text: String)
        val blocks = mutableListOf<B>()
        for (p in paras) {
            val ss = sentences(p)
            val ordered = ss.count { ord.containsMatchIn(it) } >= 2
            val cur = mutableListOf<String>()
            fun flush() { if (cur.isNotEmpty()) { blocks += B("p", cur.joinToString(" ")); cur.clear() } }
            for (s in ss) {
                if (ordered && ord.containsMatchIn(s)) { flush(); blocks += B("ol", cap(ord.replace(s, ""))); continue }
                if (para.containsMatchIn(s) && cur.isNotEmpty()) flush()
                cur += s
                if (cur.size >= 5) flush()
            }
            flush()
        }
        if (title.isEmpty()) {
            val first = blocks.firstOrNull { it.text.isNotEmpty() }?.text.orEmpty()
            val words = first.replace(Regex("[.!?,:;]"), "").split(Regex("\\s+")).filter { it.isNotEmpty() }
            title = if (words.isEmpty()) (if (en) "Dictation" else "Dictaat")
                    else cap(words.take(7).joinToString(" ")) + if (words.size > 7) "…" else ""
        }
        val all = blocks.joinToString(" ") { it.text }
        val actions = sentences(all).filter { ACTION.containsMatchIn(it) }
        val freq = HashMap<String, Int>()
        Regex("\\p{L}{4,}").findAll(all.lowercase()).forEach { if (it.value !in STOP) freq[it.value] = (freq[it.value] ?: 0) + 1 }
        val kws = freq.entries.filter { it.value >= 2 }.sortedByDescending { it.value }.take(6).map { it.key }
        val nWords = Regex("\\p{L}+").findAll(all).count()
        val loc = if (en) Locale.UK else Locale("nl", "NL")
        val dateStr = SimpleDateFormat("d MMMM yyyy", loc).format(date)

        val sb = StringBuilder("# $title\n\n")
        var inList = false
        for (b in blocks) {
            if (b.type == "ol") { sb.append("1. ").append(b.text).append('\n'); inList = true }
            else { if (inList) sb.append('\n'); inList = false; sb.append(b.text).append("\n\n") }
        }
        if (inList) sb.append('\n')
        if (actions.isNotEmpty()) sb.append("## $lAct\n").append(actions.joinToString("\n") { "- $it" }).append("\n\n")
        if (kws.isNotEmpty()) sb.append("## $lKw\n").append(kws.joinToString(" · ")).append("\n\n")
        sb.append("## Info\n_$dateStr · $nWords $lWords · ±${maxOf(1, Math.round(nWords / 200.0).toInt())} ${lRead}_\n")
        return sb.toString()
    }

    fun prompt(raw: String, lang: String = "nl", style: Style = Style.NOTE): String {
        val st = if (lang == "en") style.en else style.nl
        val langName = when (lang) { "en" -> "Engels"; "nl" -> "Nederlands"; else -> Languages.byCode(lang)?.name ?: lang }
        return """Je bent een zorgvuldige redacteur. Hieronder staat een gedicteerde tekst uit spraakherkenning; die kan fouten, herhalingen, opvulwoorden en ontbrekende leestekens bevatten.
Maak er een logische, goed leesbare tekst van IN DEZELFDE TAAL ALS HET DICTAAT ($langName).
- Herstel duidelijke spraakherkenningsfouten, leestekens en hoofdletters.
- Verwijder herhalingen en opvulwoorden, orden de inhoud logisch.
- Verzin geen nieuwe feiten, laat niets belangrijks weg.
- Vorm: $st.
Formaat (verplicht, niets anders):
# korte titel
## kopje
- opsommingspunt
gewone alinea's gescheiden door een lege regel
Sluit af met "## Samenvatting" (2 à 3 zinnen) en, als er taken of afspraken in staan, "## Actiepunten" als lijst.
Geen uitleg vooraf of achteraf.

DICTAAT:
${raw.trim()}"""
    }

    /** Remove model chatter / code fences and make sure there is a title. */
    fun tidyAi(out: String, fallbackTitle: String = "Dictaat"): String {
        var t = out.replace(Regex("(?s)<think>.*?</think>"), "").replace(Regex("(?i)```[a-z]*\\n?"), "").trim()
        val lines = t.split("\n").toMutableList()
        val first = lines.indexOfFirst { it.isNotBlank() }
        if (first >= 0 && !lines[first].startsWith("#") &&
            Regex("(?i)^(hier|here|sure|natuurlijk|zeker|okay|oké)\\b").containsMatchIn(lines[first])
        ) lines.removeAt(first)
        t = lines.joinToString("\n").trim()
        if (!t.startsWith("# ")) t = "# $fallbackTitle\n\n$t"
        return t
    }

    data class Block(val type: String, val text: String) // title, h1, h2, p, ul, ol, meta

    fun parse(md: String): List<Block> {
        val out = mutableListOf<Block>()
        val para = mutableListOf<String>()
        fun flush() { if (para.isNotEmpty()) { out += Block("p", para.joinToString(" ")); para.clear() } }
        for (line in md.replace("\r", "").split("\n")) {
            val l = line.trim()
            if (l.isEmpty()) { flush(); continue }
            var m: MatchResult?
            when {
                Regex("^#\\s+(.*)").find(l).also { m = it } != null -> { flush(); out += Block(if (out.any { it.type == "title" }) "h1" else "title", m!!.groupValues[1]) }
                Regex("^#{2,}\\s+(.*)").find(l).also { m = it } != null -> { flush(); out += Block("h2", m!!.groupValues[1]) }
                Regex("^[-*•]\\s+(.*)").find(l).also { m = it } != null -> { flush(); out += Block("ul", m!!.groupValues[1]) }
                Regex("^\\d+[.)]\\s+(.*)").find(l).also { m = it } != null -> { flush(); out += Block("ol", m!!.groupValues[1]) }
                Regex("^_(.*)_$").find(l).also { m = it } != null -> { flush(); out += Block("meta", m!!.groupValues[1]) }
                else -> para += l
            }
        }
        flush()
        return out
    }

    fun titleOf(md: String): String = parse(md).firstOrNull { it.type == "title" }?.text ?: "Dictaat"
}

/** Minimal, dependency-free .docx writer (title, headings, paragraphs, bullets, numbered lists, **bold**). */
object Docx {
    private fun esc(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")

    private fun runs(text: String): String {
        val parts = mutableListOf<String>()
        var last = 0
        Regex("\\*\\*[^*]+\\*\\*").findAll(text).forEach { m ->
            if (m.range.first > last) parts += text.substring(last, m.range.first)
            parts += m.value
            last = m.range.last + 1
        }
        if (last < text.length) parts += text.substring(last)
        return parts.filter { it.isNotEmpty() }.joinToString("") { part ->
            val bold = part.startsWith("**") && part.endsWith("**") && part.length > 4
            val t = if (bold) part.substring(2, part.length - 2) else part
            "<w:r>${if (bold) "<w:rPr><w:b/></w:rPr>" else ""}<w:t xml:space=\"preserve\">${esc(t)}</w:t></w:r>"
        }
    }

    fun documentXml(blocks: List<Dictation.Block>, nums: MutableList<Int>): String {
        val body = StringBuilder()
        var prev: String? = null
        var numId = 2
        for (b in blocks) {
            if (b.type == "ol" && prev != "ol") { numId++; nums += numId }
            val style = when (b.type) { "title" -> "Title"; "h1" -> "Heading1"; "h2" -> "Heading2"; "ul", "ol" -> "ListParagraph"; "meta" -> "Subtle"; else -> null }
            val numPr = when (b.type) {
                "ul" -> "<w:numPr><w:ilvl w:val=\"0\"/><w:numId w:val=\"1\"/></w:numPr>"
                "ol" -> "<w:numPr><w:ilvl w:val=\"0\"/><w:numId w:val=\"$numId\"/></w:numPr>"
                else -> ""
            }
            body.append("<w:p>")
            if (style != null || numPr.isNotEmpty()) body.append("<w:pPr>${if (style != null) "<w:pStyle w:val=\"$style\"/>" else ""}$numPr</w:pPr>")
            body.append(runs(b.text)).append("</w:p>")
            prev = b.type
        }
        return "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>\n" +
            "<w:document xmlns:w=\"http://schemas.openxmlformats.org/wordprocessingml/2006/main\" xmlns:r=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships\"><w:body>" +
            body + "<w:sectPr><w:pgSz w:w=\"11906\" w:h=\"16838\"/><w:pgMar w:top=\"1418\" w:right=\"1418\" w:bottom=\"1418\" w:left=\"1418\" w:header=\"709\" w:footer=\"709\" w:gutter=\"0\"/></w:sectPr></w:body></w:document>"
    }

    private const val STYLES = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<w:styles xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main">
<w:docDefaults><w:rPrDefault><w:rPr><w:rFonts w:ascii="Calibri" w:hAnsi="Calibri" w:eastAsia="Calibri" w:cs="Calibri"/><w:sz w:val="23"/><w:szCs w:val="23"/><w:lang w:val="nl-NL"/></w:rPr></w:rPrDefault><w:pPrDefault><w:pPr><w:spacing w:after="160" w:line="288" w:lineRule="auto"/></w:pPr></w:pPrDefault></w:docDefaults>
<w:style w:type="paragraph" w:default="1" w:styleId="Normal"><w:name w:val="Normal"/><w:qFormat/></w:style>
<w:style w:type="paragraph" w:styleId="Title"><w:name w:val="Title"/><w:basedOn w:val="Normal"/><w:next w:val="Normal"/><w:qFormat/><w:pPr><w:pBdr><w:bottom w:val="single" w:sz="8" w:space="6" w:color="39C6FF"/></w:pBdr><w:spacing w:after="280"/></w:pPr><w:rPr><w:b/><w:color w:val="0B2545"/><w:sz w:val="48"/><w:szCs w:val="48"/></w:rPr></w:style>
<w:style w:type="paragraph" w:styleId="Heading1"><w:name w:val="heading 1"/><w:basedOn w:val="Normal"/><w:next w:val="Normal"/><w:qFormat/><w:pPr><w:keepNext/><w:spacing w:before="320" w:after="120"/><w:outlineLvl w:val="0"/></w:pPr><w:rPr><w:b/><w:color w:val="1E5BB8"/><w:sz w:val="32"/><w:szCs w:val="32"/></w:rPr></w:style>
<w:style w:type="paragraph" w:styleId="Heading2"><w:name w:val="heading 2"/><w:basedOn w:val="Normal"/><w:next w:val="Normal"/><w:qFormat/><w:pPr><w:keepNext/><w:spacing w:before="240" w:after="80"/><w:outlineLvl w:val="1"/></w:pPr><w:rPr><w:b/><w:color w:val="1E7BFF"/><w:sz w:val="27"/><w:szCs w:val="27"/></w:rPr></w:style>
<w:style w:type="paragraph" w:styleId="ListParagraph"><w:name w:val="List Paragraph"/><w:basedOn w:val="Normal"/><w:qFormat/><w:pPr><w:spacing w:after="60"/><w:ind w:left="720"/><w:contextualSpacing/></w:pPr></w:style>
<w:style w:type="paragraph" w:styleId="Subtle"><w:name w:val="Subtle"/><w:basedOn w:val="Normal"/><w:rPr><w:i/><w:color w:val="7A8899"/><w:sz w:val="18"/><w:szCs w:val="18"/></w:rPr></w:style>
</w:styles>"""

    private fun numberingXml(nums: List<Int>) = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<w:numbering xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main">
<w:abstractNum w:abstractNumId="0"><w:multiLevelType w:val="singleLevel"/><w:lvl w:ilvl="0"><w:start w:val="1"/><w:numFmt w:val="bullet"/><w:lvlText w:val="•"/><w:lvlJc w:val="left"/><w:pPr><w:ind w:left="720" w:hanging="360"/></w:pPr><w:rPr><w:color w:val="1E7BFF"/></w:rPr></w:lvl></w:abstractNum>
<w:abstractNum w:abstractNumId="1"><w:multiLevelType w:val="singleLevel"/><w:lvl w:ilvl="0"><w:start w:val="1"/><w:numFmt w:val="decimal"/><w:lvlText w:val="%1."/><w:lvlJc w:val="left"/><w:pPr><w:ind w:left="720" w:hanging="360"/></w:pPr></w:lvl></w:abstractNum>
<w:num w:numId="1"><w:abstractNumId w:val="0"/></w:num><w:num w:numId="2"><w:abstractNumId w:val="1"/></w:num>
""" + nums.joinToString("") { "<w:num w:numId=\"$it\"><w:abstractNumId w:val=\"1\"/><w:lvlOverride w:ilvl=\"0\"><w:startOverride w:val=\"1\"/></w:lvlOverride></w:num>" } +
        "\n</w:numbering>"

    /** All parts of the .docx package, in order. */
    fun parts(md: String, date: Date = Date()): List<Pair<String, String>> {
        val blocks = Dictation.parse(md)
        val title = blocks.firstOrNull { it.type == "title" }?.text ?: "Dictaat"
        val nums = mutableListOf<Int>()
        val doc = documentXml(blocks, nums)
        val now = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC") }.format(date)
        return listOf(
            "[Content_Types].xml" to """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types"><Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/><Default Extension="xml" ContentType="application/xml"/><Override PartName="/word/document.xml" ContentType="application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml"/><Override PartName="/word/styles.xml" ContentType="application/vnd.openxmlformats-officedocument.wordprocessingml.styles+xml"/><Override PartName="/word/numbering.xml" ContentType="application/vnd.openxmlformats-officedocument.wordprocessingml.numbering+xml"/><Override PartName="/docProps/core.xml" ContentType="application/vnd.openxmlformats-package.core-properties+xml"/><Override PartName="/docProps/app.xml" ContentType="application/vnd.openxmlformats-officedocument.extended-properties+xml"/></Types>""",
            "_rels/.rels" to """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships"><Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" Target="word/document.xml"/><Relationship Id="rId2" Type="http://schemas.openxmlformats.org/package/2006/relationships/metadata/core-properties" Target="docProps/core.xml"/><Relationship Id="rId3" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/extended-properties" Target="docProps/app.xml"/></Relationships>""",
            "word/_rels/document.xml.rels" to """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships"><Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/styles" Target="styles.xml"/><Relationship Id="rId2" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/numbering" Target="numbering.xml"/></Relationships>""",
            "word/document.xml" to doc,
            "word/styles.xml" to STYLES,
            "word/numbering.xml" to numberingXml(nums),
            "docProps/core.xml" to """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<cp:coreProperties xmlns:cp="http://schemas.openxmlformats.org/package/2006/metadata/core-properties" xmlns:dc="http://purl.org/dc/elements/1.1/" xmlns:dcterms="http://purl.org/dc/terms/" xmlns:xsi="http://www.w3.org/2001/XMLSchema-instance"><dc:title>${esc(title)}</dc:title><dc:creator>Universal Translator</dc:creator><dcterms:created xsi:type="dcterms:W3CDTF">$now</dcterms:created><dcterms:modified xsi:type="dcterms:W3CDTF">$now</dcterms:modified></cp:coreProperties>""",
            "docProps/app.xml" to """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<Properties xmlns="http://schemas.openxmlformats.org/officeDocument/2006/extended-properties"><Application>Universal Translator</Application></Properties>""",
        )
    }

    fun write(md: String, out: OutputStream, date: Date = Date()) {
        ZipOutputStream(out).use { zip ->
            for ((name, content) in parts(md, date)) {
                zip.putNextEntry(ZipEntry(name))
                zip.write(content.toByteArray(Charsets.UTF_8))
                zip.closeEntry()
            }
        }
    }

    /** File name from the title: letters, digits, spaces, '-' and '_' only. */
    fun fileName(md: String): String {
        val t = Dictation.titleOf(md).replace(Regex("[^\\p{L}\\p{Nd} _-]"), "").trim().take(60)
        return (t.ifEmpty { "Dictaat" }) + ".docx"
    }
}
