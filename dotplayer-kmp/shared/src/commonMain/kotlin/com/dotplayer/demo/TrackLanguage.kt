package com.dotplayer.demo

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal expect fun loadLanguageRows(): String

// Canonical codes and names from ISO 639-2 and the IANA registry (2026-11-30).
private val chineseVariants = setOf("zh-hans", "zh-hant", "yue", "gan", "hak", "hsn", "nan", "wuu")
private val simplifiedRegions = setOf("cn", "sg")
private val traditionalRegions = setOf("tw", "hk", "mo")

private val mediaLanguageNames = mapOf(
    "zh-hant" to listOf("traditional chinese", "chinese traditional", "chinese (traditional)", "繁体", "繁體", "正體", "繁中", "繁体中文", "繁體中文", "正體中文", "中文繁体", "中文繁體"),
    "zh-hans" to listOf("simplified chinese", "chinese simplified", "chinese (simplified)", "简体", "簡體", "简中", "簡中", "简体中文", "簡體中文", "中文简体", "中文簡體"),
    "yue" to listOf("cantonese", "cantonese chinese", "粤语", "粵語", "广东话", "廣東話"),
    "zh" to listOf("mandarin", "mandarin chinese", "中文", "汉语", "漢語", "国语", "國語", "普通话", "普通話"),
    "en" to listOf("英语", "英語", "英文", "american english", "british english", "english (us)", "english (uk)", "english (gb)"),
    "ja" to listOf("日语", "日語", "日文", "日本語"),
    "ko" to listOf("韩语", "韓語", "韩文", "韓文", "한국어", "조선말"),
    "fr" to listOf("法语", "法語", "法文", "francais"),
    "de" to listOf("deutsch", "德语", "德語", "德文"),
    "es" to listOf("español", "espanol", "西班牙语", "西班牙語", "西语", "西語", "latin american spanish"),
    "it" to listOf("italiano", "意大利语", "意大利語", "義大利語"),
    "pt" to listOf("português", "portugues", "葡萄牙语", "葡萄牙語", "葡语", "葡語", "brazilian portuguese", "european portuguese", "portuguese (br)", "portuguese (pt)"),
    "ru" to listOf("русский", "русский язык", "俄语", "俄語", "俄文"),
    "ar" to listOf("العربية", "阿拉伯语", "阿拉伯語"),
    "hi" to listOf("हिन्दी", "हिंदी", "印地语", "印地語"),
    "th" to listOf("ไทย", "ภาษาไทย", "泰语", "泰語"),
    "vi" to listOf("tiếng việt", "越南语", "越南語", "越语", "越語"),
    "id" to listOf("bahasa indonesia", "印尼语", "印尼語", "印度尼西亚语", "印度尼西亞語"),
    "ms" to listOf("bahasa melayu", "马来语", "馬來語"),
    "nl" to listOf("nederlands", "荷兰语", "荷蘭語"),
    "el" to listOf("greek", "modern greek", "ελληνικά", "希腊语", "希臘語"),
    "cs" to listOf("čeština", "捷克语", "捷克語"),
    "fa" to listOf("فارسی", "farsi", "波斯语", "波斯語"),
    "bn" to listOf("বাংলা", "孟加拉语", "孟加拉語"),
    "pl" to listOf("polski", "波兰语", "波蘭語"),
    "tr" to listOf("türkçe", "土耳其语", "土耳其語"),
    "uk" to listOf("українська", "українська мова", "乌克兰语", "烏克蘭語"),
    "sv" to listOf("svenska", "瑞典语", "瑞典語"),
    "no" to listOf("norsk", "挪威语", "挪威語"),
    "nb" to listOf("bokmål", "bokmal", "norsk bokmål"),
    "nn" to listOf("nynorsk", "norsk nynorsk"),
    "da" to listOf("dansk", "丹麦语", "丹麥語"),
    "fi" to listOf("suomi", "芬兰语", "芬蘭語"),
    "hu" to listOf("magyar", "匈牙利语", "匈牙利語"),
    "ro" to listOf("română", "罗马尼亚语", "羅馬尼亞語"),
    "he" to listOf("עברית", "希伯来语", "希伯來語"),
    "tl" to listOf("tagalog", "塔加洛语", "塔加洛語"),
    "fil" to listOf("filipino", "菲律宾语", "菲律賓語"),
    "nan" to listOf("min nan", "taiwanese hokkien", "闽南语", "閩南語", "台语", "台語"),
)

private class LanguageIndex {
    val codes = mutableMapOf<String, String>()
    val names = mutableMapOf<String, String>()

    init {
        for (line in loadLanguageRows().lineSequence()) {
            if (line.isBlank()) continue
            val (language, aliases, labels) = line.split('|', limit = 3)
            codes[language] = language
            if (aliases.isNotEmpty()) for (alias in aliases.split(',')) codes[alias] = language
            if (labels.isNotEmpty()) for (label in labels.split(';')) names[label] = language
        }
        for ((language, labels) in mediaLanguageNames) for (label in labels) names[label] = language
    }
}

private val languages by lazy { LanguageIndex() }
suspend fun prepareTrackLanguages() = withContext(Dispatchers.Default) {
    languages
    Unit
}
private val space = Regex("""[\s\p{Zs}]+""")
private val tagSyntax = Regex("""[a-z]{2,3}(?:-[a-z0-9]{1,8})*""")
private val brackets = Regex("""[\[(（【{]([^\[\]()（）【】{}]+)[\])）】}]""")
private val subtitleExtension = Regex("""\.(srt|ass|ssa|vtt|sub|idx|sup|smi|sami|ttml|dfxp|lrc)$""")
private val trackFields = Regex("""[|/:;+,&]|\s+[-–—]\s+""")
private val fileFields = Regex("""[._]|\s+[-–—]\s+""")
private val trackHeading = Regex(
    """^(?:audio(?:\s+track)?|subtitle(?:s|\s+track)?|track|language|音轨|音軌|字幕|轨道|軌道)(?:[\s.#_-]*(?:no\.?\s*)?\d+)?(?:\s+|[:=_-]+\s*)""",
)
private val trackSuffix = Regex(
    """(?:^|[\s._-])(?:audio description|descriptive audio|director's commentary|commentary|hearing impaired|signs and songs|dolby digital(?: plus)?|dts(?:-hd(?: ma)?)?|he-aac|aac|e?ac-?3|lpcm|pcm|truehd|atmos|flac|stereo|mono|forced|default|sdh|cc|subtitles?|audio|language|track|[257]\.[01](?:\.[246])?|\d+ch|强制|強制|听障|聽障|解说|解說|全字幕)$""",
)
private val chineseTrackSuffix = Regex("""(?:字幕|中字|配音|音轨|音軌|内封|內封|内嵌|內嵌|外挂|外掛|特效|声道|聲道)$""")
private val technicalLabels = setOf(
    "aac", "ac3", "ass", "bd", "cc", "dts", "dvb", "dvd", "eac3", "flac", "h264", "h265", "hdr",
    "he-aac", "hevc", "lpcm", "mkv", "mov", "mp4", "pcm", "pgs", "rip", "sdh", "smi", "srt", "ssa",
    "sub", "sup", "ttml", "vtt", "web", "web-dl", "bluray", "no commentary", "no subtitles", "no audio", "no track", "no-track",
)
private val mediaCodeAliases = mapOf(
    "chs" to "zh-hans", "zhs" to "zh-hans", "cht" to "zh-hant", "zht" to "zh-hant", "jp" to "ja",
)

fun trackLanguage(metadata: String?, name: String): String? {
    val tagged = metadata?.let { languageToken(cleanLabel(it)) ?: inferLanguage(it) }
    if (tagged != null && tagged != "zh") return tagged
    val inferred = inferLanguage(name)
    return if (tagged == "zh" && inferred !in chineseVariants) tagged else inferred ?: tagged
}

private fun cleanLabel(text: String): String =
    space.replace(text.trim().lowercase().replace('’', '\''), " ")

private fun languageToken(text: String, fromLabel: Boolean = false): String? {
    val label = cleanLabel(text)
    val tag = label.replace('_', '-')
    if (fromLabel && (label in technicalLabels || tag.substringBefore('-') in technicalLabels)) return null
    // These aliases are in common use in subtitle filenames and language metadata.
    mediaCodeAliases[tag]?.takeIf { fromLabel || tag !in languages.codes }?.let { return it }
    val exact = languages.codes[tag]
    if (exact != null && (exact != "zh" || '-' !in tag)) return exact
    if (exact == null) {
        languages.names[label]?.let { return it }
        if ('_' in label || '-' in label) {
            languages.names[cleanLabel(label.replace('_', ' ').replace('-', ' '))]?.let { return it }
        }
    }
    if (!tagSyntax.matches(tag)) return null
    val parts = tag.split('-').takeWhile { it.length > 1 }
    val primary = parts.first()
    val extended = parts.getOrNull(1)?.let { languages.codes["$primary-$it"] }
    val language = exact ?: extended ?: languages.codes[primary] ?: return null
    if (language != "zh") return language
    val subtags = parts.drop(1)
    return when {
        "hans" in subtags -> "zh-hans"
        "hant" in subtags -> "zh-hant"
        subtags.any { it in simplifiedRegions } -> "zh-hans"
        subtags.any { it in traditionalRegions } -> "zh-hant"
        else -> language
    }
}

private fun inferLanguage(value: String): String? {
    val label = cleanLabel(value)
    val extension = subtitleExtension.find(label)
    val filename = extension != null
    val text = if (extension != null) label.substring(0, extension.range.first)
        .substringAfterLast('/').substringAfterLast('\\') else label
    languageToken(text, fromLabel = true)?.let { return it }

    val marked = brackets.findAll(text).mapNotNull { tag -> decoratedLanguage(tag.groupValues[1]) }.toSet()
    val plain = brackets.replace(text, " ").trim()
    val named = if (filename) {
        // Only use clearly delimited filename suffixes and bracketed labels.
        val suffix = trimDecoration(plain)
        val language = sequenceOf(suffix).plus(fileFields.findAll(suffix).map { suffix.substring(it.range.last + 1) })
            .mapNotNull { languageToken(it, fromLabel = true) }.firstOrNull()
        setOfNotNull(language)
    } else {
        trackFields.split(plain).mapNotNull(::decoratedLanguage).toSet()
    }
    return resolveLanguage(marked + named)
}

private fun decoratedLanguage(text: String): String? {
    val label = cleanLabel(text).trim(' ', '-', '_', '.', ':')
    if (label in technicalLabels) return null
    languageToken(label, fromLabel = true)?.let { return it }
    val withoutHeading = trackHeading.replaceFirst(label, "").trim(' ', '-', '_', '.', ':')
    if (withoutHeading in technicalLabels) return null
    return languageToken(trimDecoration(withoutHeading), fromLabel = true)
}

private fun trimDecoration(label: String): String {
    var candidate = cleanLabel(label).trim(' ', '-', '_', '.', ':')
    while (true) {
        val withoutTechnicalSuffix = trackSuffix.replace(candidate, "")
        val shortened = chineseTrackSuffix.replace(withoutTechnicalSuffix, "").trim(' ', '-', '_', '.', ':')
        if (shortened == candidate) return candidate
        candidate = shortened
    }
}

private fun resolveLanguage(matches: Set<String>): String? =
    matches.singleOrNull() ?: matches.singleOrNull { it in chineseVariants }
        ?.takeIf { matches.size == 2 && "zh" in matches }
