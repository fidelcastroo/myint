package com.myintplus.util

import java.text.Collator
import java.text.Normalizer
import java.util.Locale

data class CountryOption(
    val code: String,
    val nameTr: String,
    val nameEn: String,
    val searchKey: String,
) {
    val flagEmoji: String
        get() = CountryCatalog.toFlagEmoji(code)
}

/**
 * ISO 3166-1 country catalog backed by JVM/Android locale tables (~249 entries)
 * with Turkish and English search normalization and common VPN aliases.
 */
object CountryCatalog {
    private val TURKISH_LOCALE = Locale.forLanguageTag("tr-TR")
    private val DIACRITICS_REGEX = Regex("\\p{InCombiningDiacriticalMarks}+")

    private val EXTRA_ALIASES = mapOf(
        "TR" to "turkiye turkey istanbul ankara tr",
        "DE" to "almanya germany deutschland frankfurt berlin de",
        "NL" to "hollanda netherlands amsterdam nl",
        "US" to "amerika abd usa united states new york los angeles dallas us",
        "GB" to "ingiltere birlesik krallik uk united kingdom london londra gb",
        "FR" to "fransa france paris fr",
        "IT" to "italya italy roma milan it",
        "ES" to "ispanya spain madrid barcelona es",
        "CH" to "isvicre switzerland zurich zurih ch",
        "SE" to "isvec sweden stockholm se",
        "NO" to "norvec norway oslo no",
        "FI" to "finlandiya finland helsinki fi",
        "DK" to "danimarka denmark kopenhag copenhagen dk",
        "PL" to "polonya poland varsova warsaw pl",
        "UA" to "ukrayna ukraine kiev kyiv ua",
        "RU" to "rusya russia moskova moscow ru",
        "RO" to "romanya romania bukres bucharest ro",
        "BG" to "bulgaristan bulgaria sofya sofia bg",
        "GR" to "yunanistan greece atina athens gr",
        "AZ" to "azerbaycan azerbaijan baku az",
        "GE" to "gurcistan georgia tiflis tbilisi ge",
        "AE" to "birlesik arap emirlikleri bae uae dubai abu dhabi ae",
        "JP" to "japonya japan tokyo jp",
        "KR" to "guney kore south korea korea seul seoul kr",
        "SG" to "singapur singapore sg",
        "CA" to "kanada canada toronto montreal ca",
        "AU" to "avustralya australia sydney au",
        "AT" to "avusturya austria viyana vienna at",
        "BE" to "belcika belgium bruksel brussels be",
        "CZ" to "cekya cek cumhuriyeti czech prag prague cz",
        "HU" to "macaristan hungary budapeste budapest hu",
        "PT" to "portekiz portugal lizbon lisbon pt",
        "IE" to "irlanda ireland dublin ie",
        "HK" to "hong kong hk",
        "IN" to "hindistan india mumbai in",
        "BR" to "brezilya brazil sao paulo br",
        "MX" to "meksika mexico mx",
        "IL" to "israil israel tel aviv il",
        "SA" to "suudi arabistan saudi arabia riyad sa",
        "EG" to "misir egypt kahire cairo eg",
        "ZA" to "guney afrika south africa za",
        "CY" to "kibris cyprus cy",
        "KZ" to "kazakistan kazakhstan kz",
        "UZ" to "ozbekistan uzbekistan uz",
        "CN" to "cin china cn",
        "TW" to "tayvan taiwan tw",
        "TH" to "tayland thailand bangkok th",
        "MY" to "malezya malaysia my",
        "ID" to "endonezya indonesia id",
        "VN" to "vietnam vn",
        "PH" to "filipinler philippines ph",
    )

    val allCountries: List<CountryOption> by lazy {
        val collator = Collator.getInstance(TURKISH_LOCALE).apply { strength = Collator.PRIMARY }
        Locale.getISOCountries()
            .asSequence()
            .map { it.uppercase(Locale.ROOT) }
            .filter { it.length == 2 && it.all { ch -> ch in 'A'..'Z' } }
            .distinct()
            .map { code ->
                val loc = Locale.Builder().setRegion(code).build()
                val nameTr = loc.getDisplayCountry(TURKISH_LOCALE).trim().ifBlank { code }
                val nameEn = loc.getDisplayCountry(Locale.ENGLISH).trim().ifBlank { code }
                val extra = EXTRA_ALIASES[code].orEmpty()
                CountryOption(
                    code = code,
                    nameTr = nameTr,
                    nameEn = nameEn,
                    searchKey = normalizeSearch("$code $nameTr $nameEn $extra"),
                )
            }
            .sortedWith { a, b ->
                when {
                    a.code == "TR" && b.code != "TR" -> -1
                    b.code == "TR" && a.code != "TR" -> 1
                    else -> collator.compare(a.nameTr, b.nameTr)
                }
            }
            .toList()
    }

    private val byCode: Map<String, CountryOption> by lazy {
        allCountries.associateBy { it.code }
    }

    fun normalizeCode(raw: String?): String? {
        val clean = raw?.trim()?.uppercase(Locale.ROOT).orEmpty()
        if (clean.length != 2 || !clean.all { it in 'A'..'Z' }) return null
        return clean
    }

    fun findByCode(raw: String?): CountryOption? {
        val code = normalizeCode(raw) ?: return null
        return byCode[code] ?: CountryOption(
            code = code,
            nameTr = code,
            nameEn = code,
            searchKey = code.lowercase(Locale.ROOT),
        )
    }

    fun turkishName(raw: String?): String {
        val opt = findByCode(raw) ?: return ""
        return opt.nameTr
    }

    fun search(query: String): List<CountryOption> {
        val norm = normalizeSearch(query)
        if (norm.isEmpty()) return allCountries
        return allCountries.filter { opt ->
            opt.code.equals(norm, ignoreCase = true) || opt.searchKey.contains(norm)
        }.sortedWith(
            compareBy<CountryOption> { !it.code.equals(norm, ignoreCase = true) }
                .thenBy { !normalizeSearch(it.nameTr).startsWith(norm) }
                .thenBy { !normalizeSearch(it.nameEn).startsWith(norm) }
                .thenBy { it.code != "TR" }
        )
    }

    fun normalizeSearch(value: String): String {
        val lowered = value.trim()
            .replace('İ', 'i')
            .replace('I', 'i')
            .replace('ı', 'i')
            .lowercase(Locale.ROOT)
        val decomposed = Normalizer.normalize(lowered, Normalizer.Form.NFD)
        return DIACRITICS_REGEX.replace(decomposed, "")
            .replace('ş', 's')
            .replace('ğ', 'g')
            .replace('ü', 'u')
            .replace('ö', 'o')
            .replace('ç', 'c')
    }

    fun toFlagEmoji(rawCode: String?): String {
        val code = normalizeCode(rawCode) ?: return ""
        val base = 0x1F1E6 - 'A'.code
        val first = Character.toChars(base + code[0].code)
        val second = Character.toChars(base + code[1].code)
        return String(first) + String(second)
    }
}
