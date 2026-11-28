package app.qiwi.q2.android.ui.devices

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import app.qiwi.q2.android.R

/** Real Q2 artwork is bundled: no network, placeholder or per-component download race.
 * Unmodified QIDIStudio PNG; source and AGPL-3.0 license are in assets/qidi-artwork.
 */
@Composable
fun QidiProductImage(modifier: Modifier = Modifier) {
    Box(modifier.testTag("qidi_q2_product").semantics { contentDescription = "QIDI Q2" }, contentAlignment = Alignment.Center) {
        Image(painterResource(R.drawable.qidi_q2_product), contentDescription = null,
            contentScale = ContentScale.Fit, modifier = Modifier.fillMaxSize().testTag("qidi_q2_photo"))
    }
}
