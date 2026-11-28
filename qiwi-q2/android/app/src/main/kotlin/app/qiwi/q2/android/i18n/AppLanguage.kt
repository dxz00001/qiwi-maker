package app.qiwi.q2.android.i18n

import androidx.core.content.edit
import android.app.LocaleManager
import android.content.Context
import android.content.res.Configuration
import android.os.Build
import android.os.LocaleList

/** Empty tag means follow the device, including subsequent system language changes. */
enum class AppLanguage(val tag: String, val nativeName: String) {
    SYSTEM("", ""), ENGLISH("en", "English"), BRAZILIAN_PORTUGUESE("pt-BR", "Português (Brasil)"),
    GERMAN("de", "Deutsch"), SPANISH("es", "Español"), FRENCH("fr", "Français"),
    HUNGARIAN("hu", "Magyar"), INDONESIAN("id", "Indonesia"), ITALIAN("it", "Italiano"),
    JAPANESE("ja", "日本語"), KOREAN("ko", "한국어"), DUTCH("nl", "Nederlands"),
    POLISH("pl", "Polski"), PORTUGUESE("pt-PT", "Português (Portugal)"), RUSSIAN("ru", "Русский"),
    SWEDISH("sv", "Svenska"), THAI("th", "ไทย"), VIETNAMESE("vi", "Tiếng Việt"),
    TRADITIONAL_CHINESE("zh-Hant", "中文（繁體）"), SIMPLIFIED_CHINESE("zh-Hans", "简体中文");

    companion object {
        fun fromTag(tag: String?): AppLanguage = entries.firstOrNull { it.tag == tag } ?: SYSTEM
    }
}

/** Android 13+ uses the OS locale preference; older releases store the same choice locally. */
object AppLanguages {
    private const val PREFS = "app_language"
    private const val TAG = "tag"

    fun selected(context: Context): AppLanguage = AppLanguage.fromTag(
        if (Build.VERSION.SDK_INT >= 33) context.getSystemService(LocaleManager::class.java).applicationLocales.toLanguageTags()
        else context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(TAG, "")
    )

    fun select(context: Context, language: AppLanguage) {
        if (Build.VERSION.SDK_INT >= 33) {
            context.getSystemService(LocaleManager::class.java).applicationLocales = LocaleList.forLanguageTags(language.tag)
        } else {
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit { putString(TAG, language.tag) }
            refreshLegacyResources(context)
        }
    }

    /** Reapply a manual override after rotation or a device configuration/language change. */
    fun refreshLegacyResources(context: Context) {
        if (Build.VERSION.SDK_INT >= 33) return
        val language = selected(context)
        val config = Configuration(context.applicationContext.resources.configuration)
        config.setLocales(if (language == AppLanguage.SYSTEM)
            android.content.res.Resources.getSystem().configuration.locales
            else LocaleList.forLanguageTags(language.tag))
        @Suppress("DEPRECATION")
        context.applicationContext.resources.updateConfiguration(config, context.resources.displayMetrics)
    }

    fun wrap(context: Context): Context {
        if (Build.VERSION.SDK_INT >= 33) return context
        val language = selected(context)
        if (language == AppLanguage.SYSTEM) return context
        val config = Configuration(context.resources.configuration)
        config.setLocales(LocaleList.forLanguageTags(language.tag))
        return context.createConfigurationContext(config)
    }
}
