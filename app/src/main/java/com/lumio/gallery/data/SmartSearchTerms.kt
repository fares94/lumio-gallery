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
    "airplane" to "طياره طائره طيارات طائرات",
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

internal fun containsSearchTerms(text: String, query: String): Boolean {
    val normalized = searchForm(text)
    val words = normalized.split(separators).toHashSet()
    return searchForm(query).trim().split(spaces).filter { it.isNotBlank() && it !in excluded }.all { token ->
        val unprefixed = if (token.startsWith("ال") && token.length > 3) token.drop(2) else token
        val translated = translations[token] ?: translations[unprefixed]
        normalized.contains(token) || translated in words ||
            (unprefixed != token && normalized.contains(unprefixed))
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

internal fun documentTerms(rawText: String): String {
    val text = searchForm(rawText).replace(spaces, " ")
    fun any(vararg phrases: String) = phrases.any { text.contains(searchForm(it)) }
    val labels = mutableListOf<String>()
    if (any("passport", "جواز سفر") || Regex("p<[a-z]{3}[a-z<]{10,}").containsMatchIn(text)) {
        labels.add("passport travel document official")
    }
    if (any("civil id", "civil identification", "البطاقة المدنية", "بطاقة مدنية", "الرقم المدني")) {
        labels.add("civilid civil id identity card document official")
    } else if (any("identity card", "identification card", "national id", "بطاقة الهوية", "بطاقة هوية", "إثبات شخصية")) {
        labels.add("identity card document official")
    }
    if (any("driving licence", "driving license", "driver license", "driver's license", "رخصة القيادة", "رخصة قيادة", "إجازة سوق")) {
        labels.add("driving licence license document official")
    }
    if (any("invoice", "فاتورة")) labels.add("invoice document")
    if (any("receipt", "إيصال", "وصل استلام") || any("subtotal", "المجموع") && any("cash", "visa", "change due", "نقدا")) {
        labels.add("receipt document")
    }
    if (any("state of kuwait", "دولة الكويت", "وزارة", "ministry", "official document", "وثيقة رسمية") &&
        text.count { it.isLetter() } >= 18) {
        labels.add("official document")
    }
    if (labels.isEmpty() && text.count { it.isLetter() } > 90 && rawText.lineSequence().count { it.any(Char::isLetter) } > 3) {
        labels.add("document")
    }
    return labels.joinToString(" ")
}
