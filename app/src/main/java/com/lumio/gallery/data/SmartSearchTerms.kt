package com.lumio.gallery.data

import java.text.Normalizer
import java.util.Locale

private val accents = Regex("[\\p{M}\\p{Cf}]+")
private val letterForms = Regex("[أإآٱ]")
private val separators = Regex("[^\\p{L}\\p{N}]+")
private val spaces = Regex("\\s+")
private val excluded = setOf("في", "يوم", "on", "in", "of", "a", "an", "the")

internal fun searchForm(value: String): String = Normalizer.normalize(value, Normalizer.Form.NFKC)
    .lowercase(Locale.ROOT).replace(accents, "").replace(letterForms, "ا").replace('ى', 'ي')
    .replace('ة', 'ه').replace("ـ", "")
    .map { if (it.isDigit()) ('0'.code + it.digitToInt()).toChar() else it }.joinToString("")

private val translations = mapOf(
    "car" to "سياره سيارات موتر مواتر",
    "sedan" to "صالون سيدان",
    "suv" to "جيب جيبات دفع رباعي",
    "airplane" to "طياره طائره طيارات طائرات airplanes aircraft",
    "building" to "مبني مباني بنايه بنايات buildings",
    "animal" to "حيوان حيوانات animals",
    "furniture" to "اثاث عفش",
    "beach" to "شاطي شاطئ شواطي شواطئ beaches",
    "restaurant" to "مطعم مطاعم restaurants",
    "blue" to "ازرق زرقاء زرقا زرقه",
    "red" to "احمر حمراء حمرا حمره",
    "yellow" to "اصفر صفراء صفرا صفره",
    "white" to "ابيض بيضاء بيضا بيضه",
    "black" to "اسود سوداء سودا سوده",
    "green" to "اخضر خضراء خضرا خضره",
    "gray" to "grey رمادي رماديه",
    "orange" to "برتقالي برتقاليه",
    "brown" to "بني بنيه",
    "purple" to "بنفسجي بنفسجيه",
    "pink" to "وردي ورديه",
    "photo" to "صور صوره",
    "video" to "فيديو",
    "sea" to "بحر",
    "food" to "طعام اكل",
    "cat" to "قط قطه بزون",
    "dog" to "كلب",
    "sky" to "سماء",
    "sunset" to "غروب",
    "tree" to "شجره",
    "screenshot" to "لقطه",
    "today" to "اليوم",
    "yesterday" to "امس",
    "favorite" to "مفضله",
    "document" to "وثيقه وثايق مستند مستندات documents",
    "passport" to "جواز جوازات passports",
    "civilid" to "مدنيه مدني civilid",
    "id" to "ids",
    "card" to "بطاقه بطاقات cards",
    "identity" to "هويه هويات",
    "licence" to "رخصه رخص license licences licenses",
    "receipt" to "ايصال ايصالات receipts",
    "invoice" to "فاتوره فواتير invoices",
    "official" to "رسمي رسميه"
).flatMap { (word, variants) -> variants.split(' ').map { searchForm(it) to word } }.toMap()

private val canonicalTerms = translations.values.toSet()

internal fun containsSearchTerms(text: String, query: String): Boolean {
    val normalized = searchForm(text)
    val words = normalized.split(separators).toHashSet()
    return searchForm(query).trim().split(spaces).filter { it.isNotBlank() && it !in excluded }.all { token ->
        val unprefixed = if (token.startsWith("ال") && token.length > 3) token.drop(2) else token
        val translated = translations[token] ?: translations[unprefixed] ?: token.takeIf { it in canonicalTerms }
        if (translated != null) translated in words || token in words || unprefixed in words
        else normalized.contains(token) || (unprefixed != token && normalized.contains(unprefixed))
    }
}

internal fun objectTerms(id: Int, label: String): List<String> = buildList {
    val name = label.substringBefore(',').lowercase(Locale.ROOT)
    add(label)
    when {
        id < 398 -> {
            add("animal")
            if (id in 151..268) add("dog")
            if (id in 281..285) add("cat")
        }
        name == "jeep" -> add("car suv jeep")
        name == "limousine" -> add("car sedan")
        name in setOf("beach wagon", "cab", "convertible", "minivan", "racer", "sports car", "pickup") -> add("car")
        name in setOf("airliner", "warplane") -> add("airplane aircraft")
        name in setOf("seashore", "sandbar") -> add("beach sea")
        name in setOf("castle", "church", "monastery", "palace", "mosque", "stupa", "library", "barn", "greenhouse", "planetarium") -> add("building")
        name in setOf("desk", "chest", "wardrobe", "bookcase", "studio couch", "dining table", "rocking chair", "folding chair", "four-poster", "entertainment center") -> add("furniture")
    }
}
