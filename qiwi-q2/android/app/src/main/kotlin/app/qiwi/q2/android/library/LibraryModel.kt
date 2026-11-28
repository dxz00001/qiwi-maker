package app.qiwi.q2.android.library

import app.qiwi.q2.model.AppText

import app.qiwi.q2.android.data.db.ModelEntity
import app.qiwi.q2.model.ModelFormat
import app.qiwi.q2.model.ModelSourceType
import java.text.Normalizer

/** Modelo da biblioteca local, já com enums e relatório decodificados (camada de domínio da UI). */
data class LibraryModel(
    val id: String,
    val title: String,
    val source: ModelSourceType,
    val format: ModelFormat,
    val canonicalUrl: String?,
    val externalId: String?,
    val profileId: String?,
    val author: String?,
    val license: String?,
    val localPath: String?,
    val sha256: String?,
    val sizeBytes: Long?,
    val inspection: InspectionSummary?,
    val isDemo: Boolean,
    val notes: String,
    val createdAt: Long,
    val lastAccessedAt: Long,
) {
    val isLinkOnly: Boolean get() = format == ModelFormat.LINK_ONLY

    /** Há geometria local que um motor poderia fatiar (CTA "Preparar para imprimir"). */
    val hasGeometry: Boolean
        get() = localPath != null && format in GEOMETRY_FORMATS

    val isGcode: Boolean get() = format == ModelFormat.GCODE && localPath != null

    companion object {
        val GEOMETRY_FORMATS = setOf(ModelFormat.STL, ModelFormat.THREE_MF, ModelFormat.OBJ)
    }
}

fun ModelFormat.label(): String = when (this) {
    ModelFormat.STL -> "STL"
    ModelFormat.THREE_MF -> "3MF"
    ModelFormat.OBJ -> "OBJ"
    ModelFormat.STEP -> "STEP"
    ModelFormat.GCODE -> "G-code"
    ModelFormat.LINK_ONLY -> AppText.get("Só link")
    ModelFormat.UNKNOWN -> AppText.get("Desconhecido")
}

object ModelMapper {
    fun parseSource(raw: String): ModelSourceType =
        ModelSourceType.entries.firstOrNull { it.name == raw } ?: ModelSourceType.GENERIC

    fun parseFormat(raw: String): ModelFormat =
        ModelFormat.entries.firstOrNull { it.name == raw } ?: ModelFormat.UNKNOWN

    fun toDomain(e: ModelEntity): LibraryModel = LibraryModel(
        id = e.id,
        title = e.title,
        source = parseSource(e.sourceType),
        format = parseFormat(e.format),
        canonicalUrl = e.canonicalUrl,
        externalId = e.externalId,
        profileId = e.profileId,
        author = e.author,
        license = e.license,
        localPath = e.localPath,
        sha256 = e.sha256,
        sizeBytes = e.sizeBytes,
        inspection = InspectionJson.decode(e.inspectionJson),
        isDemo = e.isDemo,
        notes = e.notes,
        createdAt = e.createdAt,
        lastAccessedAt = e.lastAccessedAt,
    )

    fun toEntity(m: LibraryModel): ModelEntity = ModelEntity(
        id = m.id,
        title = m.title,
        sourceType = m.source.name,
        canonicalUrl = m.canonicalUrl,
        externalId = m.externalId,
        profileId = m.profileId,
        author = m.author,
        license = m.license,
        format = m.format.name,
        localPath = m.localPath,
        sha256 = m.sha256,
        sizeBytes = m.sizeBytes,
        inspectionJson = m.inspection?.let { InspectionJson.encode(it) },
        isDemo = m.isDemo,
        notes = m.notes,
        createdAt = m.createdAt,
        lastAccessedAt = m.lastAccessedAt,
    )
}

/** Filtros de origem exibidos como chips na tela Modelos. */
enum class SourceFilter(private val labelSource: String, val sources: Set<ModelSourceType>?) {
    ALL("Todos", null),
    LOCAL("Arquivos locais", setOf(ModelSourceType.LOCAL)),
    MAKERWORLD("MakerWorld", setOf(ModelSourceType.MAKERWORLD)),
    CREALITY("Creality Cloud", setOf(ModelSourceType.CREALITY)),
    OTHER("Outros links", setOf(ModelSourceType.PRINTABLES, ModelSourceType.THINGIVERSE, ModelSourceType.GENERIC)),
    DEMO("Demonstração", setOf(ModelSourceType.DEMO)),
;
    val label: String get() = AppText.get(labelSource)
}

enum class SortOrder(private val labelSource: String) { RECENT("Recentes"), NEWEST("Adicionados"), NAME("Nome"), SIZE("Tamanho") ;
    val label: String get() = AppText.get(labelSource)
}

data class LibraryQuery(
    val text: String = "",
    val source: SourceFilter = SourceFilter.ALL,
    val favoritesOnly: Boolean = false,
    val showDemo: Boolean = false,
    /** null = todos os formatos. */
    val format: ModelFormat? = null,
    val sort: SortOrder = SortOrder.RECENT,
) {
    /** Há busca ou filtro ativo (a tela mostra só a grade de resultados). */
    val isFiltering: Boolean get() = text.isNotBlank() || source != SourceFilter.ALL || favoritesOnly || format != null
}

/** Busca/filtro da biblioteca LOCAL (Plano §14.1: não finge catálogo externo). */
object LibraryFilter {
    fun normalize(s: String): String =
        Normalizer.normalize(s, Normalizer.Form.NFD).replace(DIACRITICS, "").lowercase().trim()

    fun matchesText(m: LibraryModel, text: String): Boolean {
        val terms = normalize(text).split(WS).filter { it.isNotEmpty() }
        if (terms.isEmpty()) return true
        val haystack = normalize(listOfNotNull(m.title, m.author, m.source.label, m.source.name, m.license).joinToString(" "))
        return terms.all { haystack.contains(it) }
    }

    fun apply(models: List<LibraryModel>, favorites: Set<String>, q: LibraryQuery): List<LibraryModel> =
        sort(
            models.filter { m ->
                (q.showDemo || !m.isDemo) &&
                    (q.source.sources?.contains(m.source) != false) &&
                    (!q.favoritesOnly || m.id in favorites) &&
                    (q.format == null || m.format == q.format) &&
                    matchesText(m, q.text)
            },
            q.sort,
        )

    /** Ordenação estável (empates mantêm a ordem de entrada). */
    fun sort(models: List<LibraryModel>, order: SortOrder): List<LibraryModel> = when (order) {
        SortOrder.RECENT -> models.sortedByDescending { it.lastAccessedAt }
        SortOrder.NEWEST -> models.sortedByDescending { it.createdAt }
        SortOrder.NAME -> models.sortedBy { normalize(it.title) }
        SortOrder.SIZE -> models.sortedByDescending { it.sizeBytes ?: -1L }
    }

    /** Seções da Biblioteca: continuar (recentes), favoritos e importados (com arquivo local). */
    data class Sections(val recent: List<LibraryModel>, val favorites: List<LibraryModel>, val imported: List<LibraryModel>)

    fun sections(models: List<LibraryModel>, favorites: Set<String>, showDemo: Boolean, max: Int = 12): Sections {
        val visible = models.filter { showDemo || !it.isDemo }
        return Sections(
            recent = visible.sortedByDescending { it.lastAccessedAt }.take(max),
            favorites = visible.filter { it.id in favorites }.sortedByDescending { it.lastAccessedAt }.take(max),
            imported = visible.filter { it.localPath != null }.sortedByDescending { it.createdAt }.take(max),
        )
    }

    /** Histórico de busca em memória: mais recente primeiro, sem duplicatas, no máximo [max]. */
    fun pushHistory(history: List<String>, term: String, max: Int = 8): List<String> {
        val t = term.trim()
        if (t.length < 2) return history
        return (listOf(t) + history.filterNot { it.equals(t, ignoreCase = true) }).take(max)
    }

    private val DIACRITICS = Regex("\\p{Mn}+")
    private val WS = Regex("\\s+")
}

/** Abas do feed da biblioteca (estilo feed: Para você / Recentes / Favoritos / Importados). */
enum class FeedMode(private val labelSource: String) { FOR_YOU("Para você"), RECENT("Recentes"), FAVORITES("Favoritos"), IMPORTED("Importados") ;
    val label: String get() = AppText.get(labelSource)
}

/** Regras puras do feed em mosaico (testadas). */
object FeedRules {
    /** Para você: favoritos primeiro, depois com arquivo (fatiáveis), depois o resto; recentes antes. */
    fun forYou(models: List<LibraryModel>, favorites: Set<String>): List<LibraryModel> =
        models.sortedWith(
            compareByDescending<LibraryModel> { it.id in favorites }
                .thenByDescending { it.hasGeometry }
                .thenByDescending { it.lastAccessedAt },
        )

    fun apply(mode: FeedMode, models: List<LibraryModel>, favorites: Set<String>): List<LibraryModel> = when (mode) {
        FeedMode.FOR_YOU -> forYou(models, favorites)
        FeedMode.RECENT -> models.sortedByDescending { it.lastAccessedAt }
        FeedMode.FAVORITES -> models.filter { it.id in favorites }.sortedByDescending { it.lastAccessedAt }
        FeedMode.IMPORTED -> models.filter { it.localPath != null }.sortedByDescending { it.createdAt }
    }

    /** Prateleira "Continuar" + grade da aba Para você, sem repetir itens entre as duas. */
    data class ForYouLayout(val shelf: List<LibraryModel>, val grid: List<LibraryModel>)

    /**
     * "Continuar" só mostra itens com arquivo no aparelho (prontos para preparar/fatiar) e a grade
     * abaixo exclui o que já está na prateleira. Se sobrar grade vazia, a prateleira some e tudo
     * fica na grade (nunca "aba vazia" com itens visíveis acima).
     */
    fun forYouLayout(feed: List<LibraryModel>, recent: List<LibraryModel>, maxShelf: Int = 8): ForYouLayout {
        val shelf = recent.filter { it.localPath != null }.take(maxShelf)
        if (shelf.isEmpty()) return ForYouLayout(emptyList(), feed)
        val ids = shelf.mapTo(HashSet()) { it.id }
        val rest = feed.filterNot { it.id in ids }
        return if (rest.isEmpty()) ForYouLayout(emptyList(), feed) else ForYouLayout(shelf, rest)
    }

    /** Proporção (largura/altura) da imagem no mosaico: estável por modelo, variando para dar ritmo. */
    fun aspectFor(id: String): Float = when (Math.floorMod(id.hashCode(), 3)) {
        0 -> 1f
        1 -> 0.8f
        else -> 1.25f
    }
}
