package app.qiwi.q2.android

import kotlinx.coroutines.delay
import android.app.Application
import android.webkit.WebSettings
import app.qiwi.q2.android.catalog.ThumbnailLoader
import app.qiwi.q2.android.di.AppContainer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

class QiwiApp : Application() {
    override fun attachBaseContext(base: android.content.Context) {
        super.attachBaseContext(app.qiwi.q2.android.i18n.AppLanguages.wrap(base))
    }

    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        app.qiwi.q2.android.i18n.MessageCatalog(this).install()
        app.qiwi.q2.android.util.Perf.mark("app_oncreate")
        container = AppContainer(this) // tudo é preguiçoso: nada pesado acontece aqui
        // Só atribui o provedor do fatiador do celular (o motor em si é criado sob demanda).
        app.qiwi.q2.android.slicing.local.LocalSlicerRegistrar.register(this)
        registerActivityLifecycleCallbacks(app.qiwi.q2.android.notify.AppForeground)
        // Trabalho de manutenção FORA do caminho crítico: espera o app aparecer antes de abrir banco/arquivos.
        container.applicationScope.launch {
            delay(MAINTENANCE_DELAY_MS)
            // Avisos de fim/erro de impressão com o app fechado (WorkManager, 15 min), se ligado.
            runCatching {
                if (container.settings.current().notifyPrintEvents) app.qiwi.q2.android.notify.PrintWatchWorker.schedule(this@QiwiApp)
                else app.qiwi.q2.android.notify.PrintWatchWorker.cancel(this@QiwiApp)
            }
            container.purgeLegacyDemo()
            container.cleanupTemporaryFiles()
        }
        // Cache HTTP em disco das miniaturas (só atribui a pasta; o cliente é criado no 1º uso).
        ThumbnailLoader.diskCacheDir = cacheDir
    }

    override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {
        super.onConfigurationChanged(newConfig)
        app.qiwi.q2.android.i18n.AppLanguages.refreshLegacyResources(this)
    }

    private companion object {
        const val MAINTENANCE_DELAY_MS = 2_500L
    }
}
