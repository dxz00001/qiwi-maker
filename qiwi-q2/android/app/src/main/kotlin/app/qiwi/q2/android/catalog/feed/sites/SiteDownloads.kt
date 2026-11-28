package app.qiwi.q2.android.catalog.feed.sites

import app.qiwi.q2.android.catalog.feed.DownloadKind
import app.qiwi.q2.android.catalog.feed.PageDriver
import app.qiwi.q2.android.catalog.feed.StepResult

/** O que uma estratégia de site recebe do [app.qiwi.q2.android.catalog.feed.DownloadSteps]. */
class SiteStepContext(
    val driver: PageDriver,
    val siteLabel: String,
    val deadline: Long,
    val clock: () -> Long,
    val chosenLabel: String?,
    val allowAsk: Boolean,
    val excludeKinds: Set<DownloadKind>,
    val progress: (String) -> Unit,
    val pollMs: Long,
    /** Script de assets/catalog/sites/<nome>.js (null = não disponível). */
    val siteScript: (String) -> String?,
    /** Perfil escolhido numa pergunta [StepResult.AskProfile] devolvida pela própria estratégia (índice dela). */
    val chosenProfile: Int? = null,
    val chosenProfileId: String? = null,
)

/**
 * Estratégia de download específica de um site (lista de arquivos da própria página, links gerados pela API
 * do site com a sessão do WebView...). `run` devolve null para cair no fluxo genérico do download.js.
 */
interface SiteDownload {
    fun handles(url: String?): Boolean
    suspend fun run(ctx: SiteStepContext): StepResult?
}

/** Ponto único de despacho por site: cada site acrescenta UMA linha em [all]. */
object SiteDownloads {
    val all: List<SiteDownload> = listOf(
        CrealityDownload,
        MakerWorldDownload,
    )

    fun forUrl(url: String?): SiteDownload? = url?.let { u -> all.firstOrNull { it.handles(u) } }
}
