package app.qiwi.q2.android.ui.models

import app.qiwi.q2.android.catalog.CatalogSource
import app.qiwi.q2.android.catalog.feed.CatalogItem
import app.qiwi.q2.android.catalog.feed.FeedMix
import app.qiwi.q2.model.AppText

/** Saudação curta do topo de Explorar (puro, testado). */
object Greeting {
    fun of(hour: Int, name: String): String {
        val period = when (hour) {
            in 5..11 -> AppText.get("Bom dia")
            in 12..17 -> AppText.get("Boa tarde")
            else -> AppText.get("Boa noite")
        }
        val first = name.trim().split(Regex("\\s+")).firstOrNull { it.isNotBlank() }
        return if (first == null) period else "$period, $first"
    }
}

/** Uma prateleira horizontal por fonte. */
data class Shelf(val source: CatalogSource, val title: String, val items: List<CatalogItem>)

/** Organização de Explorar: destaques → prateleiras por fonte → mosaico (puro, testado). */
data class ExploreLayout(val highlights: List<CatalogItem>, val shelves: List<Shelf>, val mosaic: List<CatalogItem>) {
    companion object {
        const val HIGHLIGHTS_PER_SOURCE = 2
        const val MAX_HIGHLIGHTS = 6
        const val SHELF_SIZE = 10
        const val MIN_SHELF = 3

        const val LIBRARY_SHELF = 12

        /** Prateleira "Seus modelos": com filtro, o resultado; sem filtro, recentes + o resto da biblioteca. Vazia ⇒ oculta. */
        fun <T : Any> libraryShelf(filtering: Boolean, recent: List<T>, shelf: List<T>, items: List<T>, id: (T) -> Any = { it }): List<T> =
            if (filtering) items.take(LIBRARY_SHELF) else (recent + shelf + items).distinctBy(id).take(LIBRARY_SHELF)

        fun shelfTitle(s: CatalogSource): String = when (s) {
            CatalogSource.MAKERWORLD -> AppText.get("Em alta no MakerWorld")
            CatalogSource.PRINTABLES -> AppText.get("Novidades no Printables")
            CatalogSource.CREALITY -> AppText.get("Populares na Creality")
            CatalogSource.THINGIVERSE -> AppText.get("Em alta no Thingiverse")
        }

        /**
         * [perSource] na ordem das fontes ligadas. Destaques = os primeiros itens COM foto de cada fonte
         * (rodízio). Prateleiras só no feed misto ([withShelves]). Nada se repete entre as três partes.
         */
        fun build(perSource: List<Pair<CatalogSource, List<CatalogItem>>>, withShelves: Boolean): ExploreLayout {
            val used = HashSet<String>()
            val highlights = ArrayList<CatalogItem>()
            val pools = perSource.map { (_, list) -> list.filter { it.imageUrl != null }.take(HIGHLIGHTS_PER_SOURCE) }
            var round = 0
            while (highlights.size < MAX_HIGHLIGHTS && pools.any { round < it.size }) {
                pools.forEach { p -> if (round < p.size && highlights.size < MAX_HIGHLIGHTS) highlights += p[round] }
                round++
            }
            highlights.forEach { used += it.key }
            val shelves = if (!withShelves || perSource.size < 2) emptyList() else perSource.mapNotNull { (src, list) ->
                val items = list.filter { it.key !in used }.take(SHELF_SIZE)
                if (items.size < MIN_SHELF) null else Shelf(src, shelfTitle(src), items)
            }
            shelves.forEach { sh -> sh.items.forEach { used += it.key } }
            val mosaic = FeedMix.interleave(perSource.map { (_, list) -> list.filter { it.key !in used } })
            return ExploreLayout(highlights, shelves, mosaic)
        }
    }
}
