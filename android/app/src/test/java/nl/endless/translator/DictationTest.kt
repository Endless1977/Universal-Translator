package nl.endless.translator

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.Date
import java.util.zip.ZipInputStream
import javax.xml.parsers.DocumentBuilderFactory

class DictationTest {

    private val raw = listOf(
        "titel boodschappen en planning voor de week",
        "eh ik moet morgen de de huisarts bellen punt",
        "verder ehm zorgen dat het pakket voor vrijdag besteld is",
        "nieuwe alinea het punt is dat de planning voor het project nog niet rond is komma we hebben nog geen datum",
        "ten eerste de offerte nalopen",
        "ten tweede de planning met het team afstemmen",
        "ten derde de planning delen met het team",
        "kortom de planning is het belangrijkste van deze week vraagteken",
    ).joinToString("\n")

    @Test fun spokenCommandsAndFillers() {
        val p = Dictation.clean(raw, "nl")
        assertEquals(2, p.size)
        assertTrue(p[0].contains("Ik moet morgen de huisarts bellen."))
        assertFalse(p[0].contains(" eh "))
        assertTrue(p[1].startsWith("Het punt is dat"))          // "het punt" stays a word
        assertTrue(p[1].contains("rond is, we hebben"))
        assertTrue(p[1].endsWith("week?"))
    }

    @Test fun analysisStructure() {
        val md = Dictation.analyze(raw, "nl", Date(1796817600000L))
        assertTrue(md.startsWith("# Boodschappen en planning voor de week\n"))
        assertTrue(md.contains("1. De offerte nalopen."))
        assertTrue(md.contains("## Actiepunten\n- Ik moet morgen de huisarts bellen."))
        assertTrue(md.contains("## Kernwoorden\nplanning"))
        assertTrue(md.contains("december 2026"))
    }

    @Test fun english() {
        val md = Dictation.analyze("uh so i need to call the plumber tomorrow\nnew paragraph first check the boiler\nsecond order the new parts\nfinally email the landlord", "en")
        assertTrue(md.contains("So I need to call the plumber tomorrow."))
        assertTrue(md.contains("1. Check the boiler."))
        assertTrue(md.contains("## Action items"))
    }

    @Test fun tidyAiOutput() {
        val t = Dictation.tidyAi("Hier is de tekst:\n```\n## Taken\n- Bellen\n```", "Mijn dictaat")
        assertTrue(t.startsWith("# Mijn dictaat\n"))
        assertFalse(t.contains("```"))
        assertFalse(t.contains("Hier is"))
    }

    @Test fun docxIsValid() {
        val md = Dictation.analyze(raw, "nl") + "\n## Extra\nTekst met **vet** & <tekens>.\n- punt\n2. nummer\n"
        val bytes = ByteArrayOutputStream().also { Docx.write(md, it) }.toByteArray()
        val names = mutableListOf<String>()
        ZipInputStream(bytes.inputStream()).use { zip ->
            while (true) {
                val e = zip.nextEntry ?: break
                names += e.name
                if (e.name.endsWith(".xml") || e.name.endsWith(".rels")) {
                    DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }
                        .newDocumentBuilder().parse(zip.readBytes().inputStream()) // throws if not well-formed
                }
            }
        }
        assertEquals("[Content_Types].xml", names.first())
        assertTrue(names.containsAll(listOf("word/document.xml", "word/styles.xml", "word/numbering.xml", "docProps/core.xml")))
        assertEquals("Boodschappen en planning voor de week.docx", Docx.fileName(md))
        // keep a copy so the build can publish it for inspection
        File("build/test-docx").mkdirs()
        File("build/test-docx/test-dictaat.docx").writeBytes(bytes)
    }
}
