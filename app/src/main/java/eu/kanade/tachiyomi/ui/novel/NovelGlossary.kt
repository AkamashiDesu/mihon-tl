package eu.kanade.tachiyomi.ui.novel

import kotlinx.serialization.Serializable

@Serializable
internal data class GlossaryTerm(val translation: String, val learned: Boolean = false)

@Serializable
internal data class NovelGlossary(
    val terms: Map<String, GlossaryTerm> = emptyMap(),
    val ignored: Set<String> = emptySet(),
    val automatic: Boolean = true,
) {
    fun put(original: String, translation: String): NovelGlossary {
        val name = original.trim()
        val value = translation.trim()
        require(name.isNotEmpty() && value.isNotEmpty())
        return copy(terms = terms + (name to GlossaryTerm(value)), ignored = ignored - name)
    }

    fun remove(original: String) = copy(terms = terms - original, ignored = ignored + original)

    fun learn(original: String, translation: String): NovelGlossary {
        if (!automatic || terms.size >= 2000 || original == translation) return this
        val additions = mutableMapOf<String, GlossaryTerm>()
        val sources = sentences.split(original)
        val results = sentences.split(translation)
        val pairs = if (sources.size == results.size) sources.zip(results) else listOf(original to translation)
        for ((from, to) in pairs) {
            val names = candidates(from)
            if (names.isEmpty()) continue
            val translations = candidates(to)
            for ((name, kind) in names) {
                if (name in terms || name in ignored || name in additions) continue
                // A translation can reorder people and places. Never pair names by position.
                val value = when {
                    name in translations -> name
                    names.size == 1 && translations.size == 1 -> translations.keys.single()
                    names.values.count { it == kind } == 1 ->
                        translations.filterValues { it == kind }.keys.singleOrNull()
                    else -> null
                } ?: continue
                if (value.length <= 80 && name.length <= 80) additions[name] = GlossaryTerm(value, learned = true)
            }
        }
        return if (additions.isEmpty()) this else copy(terms = terms + additions)
    }

    fun review(lines: List<String>, saved: Map<Int, String>, prompt: String) = buildMap {
        for ((index, reply) in saved) {
            val text = lines.getOrNull(index) ?: continue
            val result = cleanTranslation(text, reply, prompt) ?: continue
            if (matches(text).all { it.translation in result }) put(index, result)
        }
    }

    private val byInitial by lazy {
        terms.keys.sortedByDescending { it.length }.groupBy { it.first() }
    }

    fun matches(text: String): List<TermMatch> = buildList {
        var index = 0
        while (index < text.length) {
            val name = byInitial[text[index]]?.firstOrNull {
                text.startsWith(it, index) && !text.insideWord(index) && !text.insideWord(index + it.length)
            }
            if (name == null) {
                index++
            } else {
                add(TermMatch(index, name, terms.getValue(name).translation))
                index += name.length
            }
        }
    }
}

internal data class TermMatch(val start: Int, val name: String, val translation: String) {
    val end get() = start + name.length
}

private fun String.insideWord(index: Int): Boolean {
    fun Char.word() = (isLetterOrDigit() || this == '_') && this !in '\u3040'..'\u30ff' &&
        this !in '\u3400'..'\u9fff' && this !in '\uac00'..'\ud7af'
    return index in 1 until length && this[index - 1].word() && this[index].word()
}

private enum class Kind { NAME, PLACE, GROUP }

private val sentences = Regex("""[。！？]+|[.!?]+(?:\s+|$)""")
private val capitalized = Regex(
    """(?<![\p{L}\p{N}])(?:\p{Lu}[\p{Ll}\p{M}’'-]+|[A-Z]{2,})""" +
        """(?: +(?:\p{Lu}[\p{Ll}\p{M}’'-]+|[A-Z]{2,})){0,3}(?![\p{L}\p{N}])""",
)
private val skipWords = setOf(
    "The", "An", "A", "Then", "That", "This", "He", "She", "It", "They", "We", "You", "My", "His", "Her",
    "Our", "Their", "When", "After", "Before", "As", "At", "By", "On", "In", "From", "To", "But", "And",
    "For", "So", "If", "With", "Finally", "One", "There", "Chapter", "Part", "No", "Yes", "Now", "How",
    "What", "Where", "Why", "Who", "Suddenly", "However", "Mr", "Ms", "Mrs", "Dr", "Miss", "Sir", "Lady",
)
private val placeWords = setOf(
    "City", "Town", "Village", "River", "Mountain", "Castle", "Island", "Street", "Lake", "Valley", "Forest",
    "Park", "Station", "Palace", "Kingdom", "Empire", "Province", "State", "Port", "District", "Road",
)
private val groupWords = setOf("School", "University", "Academy", "Clan", "Guild", "Sect", "Company", "Group", "Team")
private val placePrefix = Regex("""(?i)(?:^|\s)(?:at|in|to|from|into|near|toward|towards|visited|entered) (?:the )?$""")
private val action = Regex(
    """^ +(?:said|asked|replied|smiled|went|stood|was|walked|entered|looked|saw|left|came|ran|waited|nodded)\b""",
)
private const val SURNAMES = "王李张張刘劉陈陳杨楊黄黃赵趙周吴吳徐孙孫马馬朱胡郭何林高罗羅郑鄭梁谢謝宋唐许許韩韓冯馮" +
    "邓鄧曹彭曾萧蕭田董袁潘余叶葉蒋蔣杜苏蘇魏程吕呂沈任姚卢盧钟鍾江黎顾顧陆陸白秦夏楚方傅肖温莫洛云雲"
private val chineseName = Regex(
    """(?:^|[，。！？：“、\s和与给对叫是见着了向找让问跟把被])([$SURNAMES][\u4e00-\u9fff]{1,2}?)""" +
        """(?=[说說问問答道笑喊叫看走去来來跑站坐在回把向与和的却点點摇推听是正不了，。！？：”、\s]|打开|先生|小姐|老师|同学|$)""",
)
private const val PLACE_START = """(?:^|[在到去自向了住从從往于於过過，。、「\s])((?:(?![在到去了从從往的和])[\u4e00-\u9fff]){1,5}?"""
private val easternPlace = Regex(
    PLACE_START + """(?:城市|王国|帝国|王國|帝國|山脉|小镇|公园|车站|市|城|村|镇|鎮|街|省|島|岛|県|駅|区|區))""" +
        """(?=的|に|へ|で|を|から|は|里|中|外|门|边|[，。！？、\s]|$)""",
)
private val easternGroup = Regex(
    PLACE_START + """(?:大学|大學|学院|學院|高中|中学|公司|集团|学園|高校|公会|宗门))""",
)
private val destination = Regex(
    """(?:来自|來自|前往|抵达|抵達|回到|搬到|住在|到了|去了|來到|来到)([\u4e00-\u9fff]{2,4})(?=[，。！？\s]|$)""",
)
private val commonPlaces = setOf("学校", "學校", "家里", "医院", "公司", "家中", "这里", "那里", "教室", "房间")
private val japaneseName = Regex("""([\u4e00-\u9fff]{2,4})(?=さん|くん|ちゃん|様|君|先生)""")
private val katakana = Regex("""[ァ-ヺ][ァ-ヺー・]{1,18}""")

private fun candidates(text: String) = buildMap {
    for (match in capitalized.findAll(text)) {
        val words = match.value.split(' ').dropWhile { it.isEmpty() || it in skipWords }
        val last = words.lastOrNull() ?: continue
        val prefix = text.substring(0, match.range.first)
        val kind = when {
            last in groupWords && words.size > 1 -> Kind.GROUP
            last in placeWords && words.size > 1 -> Kind.PLACE
            placePrefix.containsMatchIn(prefix) -> Kind.PLACE
            words.size > 1 || prefix.any(Char::isLetter) || last.all(Char::isUpperCase) ||
                action.containsMatchIn(text.substring(match.range.last + 1)) -> Kind.NAME
            else -> continue
        }
        put(words.joinToString(" "), kind)
    }
    for (match in chineseName.findAll(text)) put(match.groupValues[1], Kind.NAME)
    for (match in destination.findAll(text)) {
        val name = match.groupValues[1]
        if (name !in commonPlaces) put(name, Kind.PLACE)
    }
    for (match in easternPlace.findAll(text)) put(match.groupValues[1], Kind.PLACE)
    for (match in easternGroup.findAll(text)) put(match.groupValues[1], Kind.GROUP)
    for (match in japaneseName.findAll(text)) put(match.groupValues[1], Kind.NAME)
    for (match in katakana.findAll(text)) put(match.value, Kind.NAME)
}
