package com.example.i18n

import java.text.Collator

data class CountryInfo(
    val iso: String,
    val flag: String,
    val dialCode: String,
    val minDigits: Int,
    val maxDigits: Int,
    val nameEn: String,
    val nameFa: String,
    val nameDe: String,
    val nameAr: String
) {
    fun localizedName(language: AppLanguage): String = when (language) {
        AppLanguage.EN -> nameEn
        AppLanguage.FA -> nameFa
        AppLanguage.DE -> nameDe
        AppLanguage.AR -> nameAr
    }
}

object CountryCatalog {
    val allCountries: List<CountryInfo> = listOf(
        CountryInfo("IR", "", "+98", 10, 10, "Iran", "ایران", "Iran", "إيران"),
        CountryInfo("US", "\uD83C\uDDFA\uD83C\uDDF8", "+1", 10, 10, "United States", "ایالات متحده", "Vereinigte Staaten", "الولايات المتحدة"),
        CountryInfo("DE", "\uD83C\uDDE9\uD83C\uDDEA", "+49", 7, 12, "Germany", "آلمان", "Deutschland", "ألمانيا"),
        CountryInfo("GB", "\uD83C\uDDEC\uD83C\uDDE7", "+44", 9, 10, "United Kingdom", "بریتانیا", "Vereinigtes Königreich", "المملكة المتحدة"),
        CountryInfo("AE", "\uD83C\uDDE6\uD83C\uDDEA", "+971", 9, 9, "United Arab Emirates", "امارات متحده عربی", "Vereinigte Arabische Emirate", "الإمارات العربية المتحدة"),
        CountryInfo("SA", "\uD83C\uDDF8\uD83C\uDDE6", "+966", 9, 9, "Saudi Arabia", "عربستان سعودی", "Saudi-Arabien", "المملكة العربية السعودية"),
        CountryInfo("TR", "\uD83C\uDDF9\uD83C\uDDF7", "+90", 10, 10, "Turkey", "ترکیه", "Türkei", "تركيا"),
        CountryInfo("FR", "\uD83C\uDDEB\uD83C\uDDF7", "+33", 9, 9, "France", "فرانسه", "Frankreich", "فرنسا"),
        CountryInfo("AT", "\uD83C\uDDE6\uD83C\uDDF9", "+43", 7, 13, "Austria", "اتریش", "Österreich", "النمسا"),
        CountryInfo("CH", "\uD83C\uDDE8\uD83C\uDDED", "+41", 9, 9, "Switzerland", "سوئیس", "Schweiz", "سويسرا"),
        CountryInfo("CA", "\uD83C\uDDE8\uD83C\uDDE6", "+1", 10, 10, "Canada", "کانادا", "Kanada", "كندا"),
        CountryInfo("AU", "\uD83C\uDDE6\uD83C\uDDFA", "+61", 9, 9, "Australia", "استرالیا", "Australien", "أستراليا"),
        CountryInfo("NL", "\uD83C\uDDF3\uD83C\uDDF1", "+31", 9, 9, "Netherlands", "هلند", "Niederlande", "هولندا"),
        CountryInfo("SE", "\uD83C\uDDF8\uD83C\uDDEA", "+46", 7, 10, "Sweden", "سوئد", "Schweden", "السويد"),
        CountryInfo("IT", "\uD83C\uDDEE\uD83C\uDDF9", "+39", 8, 11, "Italy", "ایتالیا", "Italien", "إيطاليا"),
        CountryInfo("ES", "\uD83C\uDDEA\uD83C\uDDF8", "+34", 9, 9, "Spain", "اسپانیا", "Spanien", "إسبانيا"),
        CountryInfo("RU", "\uD83C\uDDF7\uD83C\uDDFA", "+7", 10, 10, "Russia", "روسیه", "Russland", "روسيا"),
        CountryInfo("UA", "\uD83C\uDDFA\uD83C\uDDE6", "+380", 9, 9, "Ukraine", "اوکراین", "Ukraine", "أوكرانيا"),
        CountryInfo("PL", "\uD83C\uDDF5\uD83C\uDDF1", "+48", 9, 9, "Poland", "لهستان", "Polen", "بولندا"),
        CountryInfo("IQ", "\uD83C\uDDEE\uD83C\uDDF6", "+964", 10, 10, "Iraq", "عراق", "Irak", "العراق"),
        CountryInfo("EG", "\uD83C\uDDEA\uD83C\uDDEC", "+20", 9, 10, "Egypt", "مصر", "Ägypten", "مصر"),
        CountryInfo("QA", "\uD83C\uDDF6\uD83C\uDDE6", "+974", 8, 8, "Qatar", "قطر", "Katar", "قطر"),
        CountryInfo("KW", "\uD83C\uDDF0\uD83C\uDDFC", "+965", 8, 8, "Kuwait", "کویت", "Kuwait", "الكويت"),
        CountryInfo("OM", "\uD83C\uDDF4\uD83C\uDDF2", "+968", 8, 8, "Oman", "عمان", "Oman", "عُمان"),
        CountryInfo("BH", "\uD83C\uDDE7\uD83C\uDDED", "+973", 8, 8, "Bahrain", "بحرین", "Bahrain", "البحرين"),
        CountryInfo("JO", "\uD83C\uDDEF\uD83C\uDDF4", "+962", 8, 9, "Jordan", "اردن", "Jordanien", "الأردن"),
        CountryInfo("LB", "\uD83C\uDDF1\uD83C\uDDE7", "+961", 7, 8, "Lebanon", "لبنان", "Libanon", "لبنان"),
        CountryInfo("IN", "\uD83C\uDDEE\uD83C\uDDF3", "+91", 10, 10, "India", "هند", "Indien", "الهند"),
        CountryInfo("PK", "\uD83C\uDDF5\uD83C\uDDF0", "+92", 10, 10, "Pakistan", "پاکستان", "Pakistan", "باكستان"),
        CountryInfo("AF", "\uD83C\uDDE6\uD83C\uDDEB", "+93", 9, 9, "Afghanistan", "افغانستان", "Afghanistan", "أفغانستان"),
        CountryInfo("CN", "\uD83C\uDDE8\uD83C\uDDF3", "+86", 11, 11, "China", "چین", "China", "الصين"),
        CountryInfo("JP", "\uD83C\uDDEF\uD83C\uDDF5", "+81", 9, 10, "Japan", "ژاپن", "Japan", "اليابان"),
        CountryInfo("KR", "\uD83C\uDDF0\uD83C\uDDF7", "+82", 9, 11, "South Korea", "کره جنوبی", "Südkorea", "كوريا الجنوبية"),
        CountryInfo("SG", "\uD83C\uDDF8\uD83C\uDDEC", "+65", 8, 8, "Singapore", "سنگاپور", "Singapur", "سنغافورة"),
        CountryInfo("MY", "\uD83C\uDDF2\uD83C\uDDFE", "+60", 9, 10, "Malaysia", "مالزی", "Malaysia", "ماليزيا"),
        CountryInfo("BR", "\uD83C\uDDE7\uD83C\uDDF7", "+55", 10, 11, "Brazil", "برزیل", "Brasilien", "البرازيل"),
        CountryInfo("MX", "\uD83C\uDDF2\uD83C\uDDFD", "+52", 10, 10, "Mexico", "مکزیک", "Mexiko", "المكسيك"),
        CountryInfo("AR", "\uD83C\uDDE6\uD83C\uDDF7", "+54", 10, 10, "Argentina", "آرژانتین", "Argentinien", "الأرجنتين"),
        CountryInfo("ZA", "\uD83C\uDDFF\uD83C\uDDE6", "+27", 9, 9, "South Africa", "آفریقای جنوبی", "Südafrika", "جنوب أفريقيا"),
        CountryInfo("AZ", "\uD83C\uDDE6\uD83C\uDDFF", "+994", 9, 9, "Azerbaijan", "جمهوری آذربایجان", "Aserbaidschan", "أذربيجان"),
        CountryInfo("AM", "\uD83C\uDDE6\uD83C\uDDF2", "+374", 8, 8, "Armenia", "ارمنستان", "Armenien", "أرمينيا"),
        CountryInfo("GE", "\uD83C\uDDEC\uD83C\uDDEA", "+995", 9, 9, "Georgia", "گرجستان", "Georgien", "جورجيا"),
        CountryInfo("KZ", "\uD83C\uDDF0\uD83C\uDDFF", "+7", 10, 10, "Kazakhstan", "قزاقستان", "Kasachstan", "كازاخستان"),
        CountryInfo("UZ", "\uD83C\uDDFA\uD83C\uDDFF", "+998", 9, 9, "Uzbekistan", "ازبکستان", "Usbekistan", "أوزبكستان")
    )

    fun sortedFor(language: AppLanguage): List<CountryInfo> {
        val collator = Collator.getInstance(language.locale).apply {
            strength = Collator.PRIMARY
        }
        return allCountries.sortedWith { a, b ->
            collator.compare(a.localizedName(language), b.localizedName(language))
        }
    }

    fun validatePhone(country: CountryInfo, rawNationalDigits: String): Boolean {
        val digits = rawNationalDigits.filter { it.isDigit() }.trimStart('0')
        return digits.length in country.minDigits..country.maxDigits
    }

    fun toE164(country: CountryInfo, rawNationalDigits: String): String {
        val digits = rawNationalDigits.filter { it.isDigit() }.trimStart('0')
        return "${country.dialCode}$digits"
    }
}
