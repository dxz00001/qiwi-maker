package app.qiwi.q2.android.ui.models

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import app.qiwi.q2.android.catalog.RemoteThumbnail
import app.qiwi.q2.android.catalog.feed.CatalogCommunity
import app.qiwi.q2.android.catalog.feed.CatalogReview
import app.qiwi.q2.android.ui.components.InitialsAvatar
import app.qiwi.q2.android.ui.components.SectionCard
import app.qiwi.q2.android.ui.components.SectionTitle
import app.qiwi.q2.android.ui.theme.QiwiTheme
import app.qiwi.q2.model.AppText
import java.text.DateFormat
import java.util.Date

/** Public records live in the model page; opening a sheet is never required to read them. */
@Composable
internal fun ModelCommunitySection(
    community: CatalogCommunity,
    source: String,
    onLoadReviews: (() -> Unit)? = null,
    loading: Boolean = false,
    error: String? = null,
    referer: String = "",
    onLoadMoreReviews: (() -> Unit)? = null,
    onOpenReviews: () -> Unit,
) {
    var filter by rememberSaveable { mutableStateOf("all") }
    val rows = rememberLazyListState()
    val listHeight = (LocalConfiguration.current.screenHeightDp.dp * 0.65f).coerceIn(240.dp, 560.dp)
    LaunchedEffect(filter) { rows.scrollToItem(0) }
    val confirmedEmpty = community.totalRecords == 0 && !loading && error == null
    val visible = remember(community.reviews, filter) {
        when (filter) {
            "photos" -> community.reviews.filter { it.images.isNotEmpty() || it.replies.any { reply -> reply.images.isNotEmpty() } }
            "low" -> community.reviews.filter { it.rating != null && it.rating < 3 }
            "recent" -> community.reviews.sortedByDescending { it.publishedAt ?: Long.MIN_VALUE }
            else -> community.reviews
        }
    }
    SectionCard(Modifier.testTag("model_community")) {
        Column(Modifier.fillMaxWidth().testTag("model_reviews_list"), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            SectionTitle(AppText.get("Avaliações e comentários"))
            CommunitySummary(community)
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("all" to AppText.get("Todos"), "recent" to AppText.get("Últimas"),
                    "photos" to AppText.get("Com fotos"), "low" to AppText.get("Baixa classificação")).forEach { (key, label) ->
                    if (key != "recent" || community.reviews.any { it.publishedAt != null }) {
                        FilterChip(selected = filter == key, onClick = { filter = key }, label = { Text(label) }, modifier = Modifier.testTag("review_filter_$key"))
                    }
                }
            }
            if (loading) LinearProgressIndicator(modifier = Modifier.fillMaxWidth().testTag("reviews_loading"))
            if (error != null && community.reviews.isNotEmpty()) Text(error, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
            if (visible.isEmpty()) {
                Text(if (community.reviews.isNotEmpty()) AppText.get("Nenhuma avaliação com este filtro.")
                    else error ?: if (loading) AppText.get("Carregando…") else if (confirmedEmpty) AppText.get("Nenhuma avaliação ainda.") else AppText.get("As avaliações deste modelo ainda não estão disponíveis no app."),
                    style = MaterialTheme.typography.bodyMedium, color = QiwiTheme.colors.textSecondary)
                if (!loading && !confirmedEmpty && onLoadReviews != null && community.reviews.isEmpty()) {
                    TextButton(onClick = onLoadReviews, modifier = Modifier.testTag("retry_model_reviews")) { Text(AppText.get("Tentar de novo")) }
                }
            }
            if (visible.isNotEmpty()) LazyColumn(
                state = rows, modifier = Modifier.fillMaxWidth().heightIn(max = listHeight).testTag("model_review_records"),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                itemsIndexed(visible, key = { index, review -> review.id ?: "review:$index" }) { index, review ->
                    Column(Modifier.fillMaxWidth().testTag("model_review_$index"), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        ReviewContent(review, referer)
                        HorizontalDivider()
                    }
                }
            }
            community.totalRecords?.takeIf { it > community.reviews.size }?.let { total ->
                Text(AppText.get("Mostrando {0} de {1} avaliações", community.reviews.size, total), style = MaterialTheme.typography.bodySmall)
            }
            if (community.nextOffset != null && onLoadMoreReviews != null) {
                TextButton(onClick = onLoadMoreReviews, enabled = !loading, modifier = Modifier.testTag("load_more_reviews")) { Text(AppText.get("Mais")) }
            }
            if (!loading && community.reviews.isEmpty() && !confirmedEmpty) {
                TextButton(onClick = onOpenReviews, modifier = Modifier.testTag("open_source_reviews")) { Text(AppText.get("Ver avaliações no {0}", source)) }
            }
        }
    }
}

@Composable
private fun CommunitySummary(community: CatalogCommunity) {
    community.rating?.let { score -> Text("★ ${String.format(AppText.locale(), "%.1f", score)} / 5", style = MaterialTheme.typography.titleLarge) }
    val summary = listOfNotNull(community.ratingCount?.let { AppText.get("{0} avaliações", it) }, community.commentCount?.let { AppText.get("{0} comentários", it) })
    if (summary.isNotEmpty()) Text(summary.joinToString(" · "), style = MaterialTheme.typography.bodyMedium, color = QiwiTheme.colors.textSecondary)
}

@Composable
private fun ReviewContent(review: CatalogReview, referer: String, reply: Boolean = false) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (review.author != null || review.avatar != null) {
                RemoteThumbnail(review.avatar, review.author, Modifier.size(32.dp).clip(CircleShape), referer, maxDim = 72,
                    placeholder = { InitialsAvatar(review.author ?: "?", size = 32.dp) })
            }
            Column(Modifier.weight(1f)) {
                review.author?.let { Text(it, style = MaterialTheme.typography.labelLarge) }
                review.publishedAt?.let { Text(DateFormat.getDateInstance(DateFormat.MEDIUM, AppText.locale()).format(Date(it)), style = MaterialTheme.typography.bodySmall, color = QiwiTheme.colors.textSecondary) }
            }
        }
        review.rating?.let { Text("★ ${String.format(AppText.locale(), "%.1f", it)} / 5", style = MaterialTheme.typography.labelLarge) }
        if (review.text.isNotBlank()) Text(review.text, style = MaterialTheme.typography.bodyMedium)
        if (review.images.isNotEmpty()) ModelPhotoGallery(review.images, referer, Modifier.fillMaxWidth().height(180.dp), previewMaxDim = 480)
        if (!reply && review.replies.isNotEmpty()) {
            var allReplies by remember(review) { mutableStateOf(false) }
            // Photo replies are visible immediately, including under the photos filter.
            val preview = (review.replies.filter { it.images.isNotEmpty() }.take(2) + review.replies.take(2)).distinct()
            Column(Modifier.padding(start = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                (if (allReplies) review.replies else preview).forEach { ReviewContent(it, referer, reply = true) }
                if (review.replies.size > preview.size && !allReplies) TextButton(onClick = { allReplies = true }) { Text(AppText.get("Ver tudo")) }
            }
        }
    }
}
