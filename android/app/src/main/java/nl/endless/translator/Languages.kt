package nl.endless.translator

/** code = ML Kit / ISO code, speechTag = BCP-47 tag for speech recognition + TTS. */
data class Lang(val code: String, val name: String, val english: String, val speechTag: String)

object Languages {
    val AUTO = Lang("auto", "Automatisch herkennen", "auto", "")
    val NL = Lang("nl", "Nederlands", "Dutch", "nl-NL")
    val EN = Lang("en", "Engels", "English", "en-US")
    val DE = Lang("de", "Duits", "German", "de-DE")
    val FR = Lang("fr", "Frans", "French", "fr-FR")
    val ES = Lang("es", "Spaans", "Spanish", "es-ES")

    val all: List<Lang> = listOf(
        NL, EN, DE, FR, ES,
        Lang("it", "Italiaans", "Italian", "it-IT"),
        Lang("pt", "Portugees", "Portuguese", "pt-PT"),
        Lang("pl", "Pools", "Polish", "pl-PL"),
        Lang("tr", "Turks", "Turkish", "tr-TR"),
        Lang("ar", "Arabisch", "Arabic", "ar-SA"),
        Lang("uk", "Oekraïens", "Ukrainian", "uk-UA"),
        Lang("ru", "Russisch", "Russian", "ru-RU"),
        Lang("ro", "Roemeens", "Romanian", "ro-RO"),
        Lang("bg", "Bulgaars", "Bulgarian", "bg-BG"),
        Lang("hu", "Hongaars", "Hungarian", "hu-HU"),
        Lang("cs", "Tsjechisch", "Czech", "cs-CZ"),
        Lang("el", "Grieks", "Greek", "el-GR"),
        Lang("sv", "Zweeds", "Swedish", "sv-SE"),
        Lang("da", "Deens", "Danish", "da-DK"),
        Lang("no", "Noors", "Norwegian", "nb-NO"),
        Lang("fi", "Fins", "Finnish", "fi-FI"),
        Lang("he", "Hebreeuws", "Hebrew", "he-IL"),
        Lang("fa", "Perzisch", "Persian", "fa-IR"),
        Lang("hi", "Hindi", "Hindi", "hi-IN"),
        Lang("zh", "Chinees", "Chinese (Simplified)", "zh-CN"),
        Lang("ja", "Japans", "Japanese", "ja-JP"),
        Lang("ko", "Koreaans", "Korean", "ko-KR"),
        Lang("th", "Thai", "Thai", "th-TH"),
        Lang("vi", "Vietnamees", "Vietnamese", "vi-VN"),
        Lang("id", "Indonesisch", "Indonesian", "id-ID"),
    )

    fun byCode(code: String?): Lang? = all.firstOrNull { it.code == code }

    /** Maps tags like "en-US", "nb_NO", "iw", "zh-Latn" to one of our languages. */
    fun fromTag(tag: String?): Lang? {
        if (tag.isNullOrBlank() || tag == "und") return null
        val base = tag.substringBefore('-').substringBefore('_').lowercase()
        val code = when (base) {
            "nb", "nn" -> "no"
            "iw" -> "he"
            "in" -> "id"
            "cmn", "yue" -> "zh"
            else -> base
        }
        return byCode(code)
    }
}

private val FLAGS = mapOf(
    "nl" to "🇳🇱", "en" to "🇬🇧", "de" to "🇩🇪", "fr" to "🇫🇷", "es" to "🇪🇸", "it" to "🇮🇹",
    "pt" to "🇵🇹", "pl" to "🇵🇱", "tr" to "🇹🇷", "ar" to "🇸🇦", "uk" to "🇺🇦", "ru" to "🇷🇺",
    "ro" to "🇷🇴", "bg" to "🇧🇬", "hu" to "🇭🇺", "cs" to "🇨🇿", "el" to "🇬🇷", "sv" to "🇸🇪",
    "da" to "🇩🇰", "no" to "🇳🇴", "fi" to "🇫🇮", "he" to "🇮🇱", "fa" to "🇮🇷", "hi" to "🇮🇳",
    "zh" to "🇨🇳", "ja" to "🇯🇵", "ko" to "🇰🇷", "th" to "🇹🇭", "vi" to "🇻🇳", "id" to "🇮🇩",
)
val Lang.flag: String get() = FLAGS[code] ?: "🌐"
