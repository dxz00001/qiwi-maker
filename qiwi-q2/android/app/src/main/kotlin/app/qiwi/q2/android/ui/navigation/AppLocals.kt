package app.qiwi.q2.android.ui.navigation

import androidx.core.net.toUri
import app.qiwi.q2.model.AppText

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.widget.Toast
import androidx.browser.customtabs.CustomTabsIntent
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Job
import app.qiwi.q2.android.library.UserWorkRegistry
import app.qiwi.q2.android.di.AppContainer

/** Contêiner de dependências disponível às telas (fornecido em MainActivity). */
val LocalAppContainer = staticCompositionLocalOf<AppContainer> { error(AppText.get("AppContainer não fornecido")) }

/** Fábrica simples de ViewModel para DI manual. */
inline fun <reified VM : ViewModel> vmFactory(crossinline creator: () -> VM): ViewModelProvider.Factory =
    object : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T = creator().also {
            it.viewModelScope.coroutineContext[Job]?.let(UserWorkRegistry::register)
        } as T
    }

/** Links externos (catálogos) em Custom Tabs; sem navegador, avisa em vez de travar. */
object ExternalLinks {
    const val MAKERWORLD = "https://makerworld.com"
    const val CREALITY_CLOUD = "https://www.crealitycloud.com"
    val DOWNLOAD_HINT: String get() = AppText.get("Baixe no site e use Compartilhar → QIWI Maker")

    fun open(context: Context, url: String) {
        val uri = url.toUri()
        if (uri.scheme != "https" && uri.scheme != "http") {
            Toast.makeText(context, AppText.get("Link inválido."), Toast.LENGTH_SHORT).show()
            return
        }
        try {
            val tabs = CustomTabsIntent.Builder().setShowTitle(true).build()
            if (context !is android.app.Activity) tabs.intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            tabs.launchUrl(context, uri)
        } catch (e: ActivityNotFoundException) {
            Toast.makeText(context, AppText.get("Nenhum navegador encontrado para abrir o link."), Toast.LENGTH_LONG).show()
        }
    }
}
