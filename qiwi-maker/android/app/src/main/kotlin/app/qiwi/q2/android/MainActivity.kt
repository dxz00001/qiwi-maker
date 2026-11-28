package app.qiwi.q2.android

import app.qiwi.q2.model.AppText

import kotlinx.coroutines.launch
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.core.content.IntentCompat
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.flow.drop
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.qiwi.q2.android.data.settings.AppSettings
import app.qiwi.q2.android.library.ModelImporter
import app.qiwi.q2.android.ui.navigation.LocalAppContainer
import app.qiwi.q2.android.ui.navigation.QiwiRoot
import app.qiwi.q2.android.ui.theme.QiwiTheme

class MainActivity : ComponentActivity() {

    override fun attachBaseContext(newBase: android.content.Context) {
        super.attachBaseContext(app.qiwi.q2.android.i18n.AppLanguages.wrap(newBase))
    }

    private val container get() = (application as QiwiApp).container

    override fun onCreate(savedInstanceState: Bundle?) {
        installSplashScreen()
        super.onCreate(savedInstanceState)
        if (intent.getBooleanExtra("qiwi_reset_language", false)) {
            intent.removeExtra("qiwi_reset_language")
            app.qiwi.q2.android.i18n.AppLanguages.select(this, app.qiwi.q2.android.i18n.AppLanguage.SYSTEM)
        }
        app.qiwi.q2.android.util.Perf.mark("activity_oncreate")
        enableEdgeToEdge()
        lifecycleScope.launch {
            container.resetVersion.drop(1).collect {
                // A fresh task discards retained ViewModels and saved input fields after erasure.
                val message = container.resetError?.let { AppText.get("Falha ao apagar dados: {0}", it) }
                    ?: AppText.get("Todos os dados do QIWI Maker foram apagados deste aparelho.")
                android.widget.Toast.makeText(this@MainActivity, message, android.widget.Toast.LENGTH_LONG).show()
                startActivity(Intent(this@MainActivity, MainActivity::class.java)
                    .putExtra("qiwi_reset_language", container.resetError == null)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK))
                finish()
            }
        }
        // Só mede o primeiro quadro: navegação local não inicializa catálogos nem Chromium.
        window.decorView.viewTreeObserver.addOnPreDrawListener(object : android.view.ViewTreeObserver.OnPreDrawListener {
            override fun onPreDraw(): Boolean {
                window.decorView.viewTreeObserver.removeOnPreDrawListener(this)
                app.qiwi.q2.android.util.Perf.mark("first_frame")
                return true
            }
        })
        // Só trata o Intent na criação "nova": em recriação (rotação) ele já foi consumido.
        if (savedInstanceState == null) handleIncoming(intent)
        setContent {
            androidx.compose.runtime.SideEffect { app.qiwi.q2.android.util.Perf.mark("first_composition") }
            val settings by container.settings.settings.collectAsStateWithLifecycle(initialValue = AppSettings())
            CompositionLocalProvider(LocalAppContainer provides container) {
                QiwiTheme(mode = settings.theme) {
                    QiwiRoot()
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIncoming(intent)
    }

    /** Só content:// é aceito (file:// expõe caminhos arbitrários e não tem permissão concedida). */
    private fun importContentOnly(uris: List<Uri>) {
        val (content, other) = uris.partition { it.scheme.equals("content", ignoreCase = true) }
        if (other.isNotEmpty()) container.intake.post(ModelImporter.NON_CONTENT_MESSAGE, isError = true)
        if (content.isNotEmpty()) container.intake.importFiles(content)
    }

    /** ACTION_SEND (texto ou arquivo), ACTION_SEND_MULTIPLE e ACTION_VIEW content:// (ADR-04). */
    private fun handleIncoming(intent: Intent?) {
        if (intent == null) return
        val intake = container.intake
        when (intent.action) {
            Intent.ACTION_SEND -> {
                val stream = IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)
                if (stream != null) {
                    importContentOnly(listOf(stream))
                } else {
                    val text = intent.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString()
                    val subject = intent.getStringExtra(Intent.EXTRA_SUBJECT) ?: intent.getStringExtra(Intent.EXTRA_TITLE)
                    intake.handleText(text, subject)
                }
            }
            Intent.ACTION_SEND_MULTIPLE -> {
                val uris = IntentCompat.getParcelableArrayListExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)
                if (!uris.isNullOrEmpty()) importContentOnly(uris.toList())
                else intake.post(AppText.get("Nenhum arquivo recebido no compartilhamento."), isError = true)
            }
            Intent.ACTION_VIEW -> {
                val data = intent.data
                if (data != null) importContentOnly(listOf(data))
            }
        }
    }
}
