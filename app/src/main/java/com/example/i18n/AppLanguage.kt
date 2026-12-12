package com.example.i18n

import androidx.compose.ui.unit.LayoutDirection
import java.util.Locale

enum class AppLanguage(
    val code: String,
    val nativeLabel: String,
    val shortCode: String,
    val flag: String,
    val layoutDirection: LayoutDirection,
    val locale: Locale
) {
    EN("en", "English", "EN", "\uD83C\uDDFA\uD83C\uDDF8", LayoutDirection.Ltr, Locale.ENGLISH),
    FA("fa", "فارسی", "FA", "\uD83C\uDDEE\uD83C\uDDF7", LayoutDirection.Rtl, Locale.forLanguageTag("fa")),
    DE("de", "Deutsch", "DE", "\uD83C\uDDE9\uD83C\uDDEA", LayoutDirection.Ltr, Locale.GERMAN),
    AR("ar", "العربية", "AR", "\uD83C\uDDF8\uD83C\uDDE6", LayoutDirection.Rtl, Locale.forLanguageTag("ar"));

    companion object {
        fun fromCode(code: String?): AppLanguage =
            entries.firstOrNull { it.code.equals(code, ignoreCase = true) } ?: EN
    }
}

fun stringsFor(language: AppLanguage): AppStrings = when (language) {
    AppLanguage.EN -> StringsEn
    AppLanguage.FA -> StringsFa
    AppLanguage.DE -> StringsDe
    AppLanguage.AR -> StringsAr
}
