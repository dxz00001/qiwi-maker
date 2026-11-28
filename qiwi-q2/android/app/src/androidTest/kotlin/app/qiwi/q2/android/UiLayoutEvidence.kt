package app.qiwi.q2.android

import android.graphics.Bitmap
import android.util.Log
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File

/** Preserve viewport and clipping evidence before an assertion fails; never changes layout or assertions. */
internal fun captureUiLayoutEvidence(compose: ComposeContentTestRule, name: String, target: SemanticsMatcher) {
    compose.waitForIdle()
    val inst = InstrumentationRegistry.getInstrumentation()
    val directory = File(inst.targetContext.getExternalFilesDir(null), "screenshots").apply { mkdirs() }
    val resources = inst.targetContext.resources
    val text = buildString {
        appendLine("LAYOUT $name density=${resources.displayMetrics.density} fontScale=${resources.configuration.fontScale} screenDp=${resources.configuration.screenWidthDp}x${resources.configuration.screenHeightDp}")
        val nodes = compose.onAllNodes(target, useUnmergedTree = true).fetchSemanticsNodes()
        appendLine("matchedTargets=${nodes.size}")
        nodes.forEachIndexed { index, node ->
            appendLine("target[$index] boundsInRoot=${node.boundsInRoot} boundsInWindow=${node.boundsInWindow} size=${node.size}")
        }
        val roots = compose.onAllNodes(isRoot(), useUnmergedTree = true)
        val rootCount = roots.fetchSemanticsNodes().size
        appendLine("roots=$rootCount")
        repeat(rootCount) { index ->
            appendLine("ROOT $index")
            appendLine(roots[index].printToString(maxDepth = 30))
        }
    }
    File(directory, "$name-layout.txt").writeText(text)
    text.lineSequence().take(8).forEach { Log.i("ITEST", it) }
    inst.uiAutomation.takeScreenshot()?.let { screenshot ->
        File(directory, "$name.png").outputStream().use { screenshot.compress(Bitmap.CompressFormat.PNG, 100, it) }
        screenshot.recycle()
    }
}
