package app.qiwi.q2.android.catalog.feed

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull
import kotlin.math.roundToLong

/** MakerWorld prediction is seconds; weight/filaments.usedG are grams, not filament length. */
internal object MakerWorldProfileEstimates {
    data class Estimate(val seconds: Long?, val grams: Double?)
    private const val MAX_SECONDS = 366.0 * 24 * 60 * 60
    private const val MAX_GRAMS = 1_000_000.0

    private fun number(value: JsonElement?, max: Double, zero: Boolean = false): Double? =
        (value as? JsonPrimitive)?.doubleOrNull?.takeIf {
            it.isFinite() && (if (zero) it >= 0 else it > 0) && it <= max
        }

    fun read(profile: JsonObject): Estimate {
        val extension = profile["extention"] as? JsonObject
        val info = extension?.get("modelInfo") as? JsonObject
        val plates = ((info?.get("plates") ?: profile["plateEstimates"]) as? JsonArray)
            ?.takeIf { it.size in 1..200 }
        fun completeSum(max: Double, value: (JsonObject) -> Double?): Double? {
            if (plates == null) return null
            var total = 0.0
            for (plate in plates) {
                val objectPlate = plate as? JsonObject ?: return null
                total += value(objectPlate) ?: return null
                if (!total.isFinite() || total > max) return null
            }
            return total.takeIf { it > 0 }
        }
        fun plateWeight(plate: JsonObject): Double? {
            number(plate["weight"], MAX_GRAMS)?.let { return it }
            val filaments = (plate["filaments"] as? JsonArray)?.takeIf { it.size in 1..64 } ?: return null
            var total = 0.0
            for (filament in filaments) {
                total += number((filament as? JsonObject)?.get("usedG"), MAX_GRAMS, zero = true) ?: return null
                if (!total.isFinite() || total > MAX_GRAMS) return null
            }
            return total.takeIf { it > 0 }
        }
        val seconds = number(profile["prediction"], MAX_SECONDS)
            ?: completeSum(MAX_SECONDS) { number(it["prediction"], MAX_SECONDS) }
        val grams = number(profile["weight"], MAX_GRAMS) ?: completeSum(MAX_GRAMS, ::plateWeight)
        return Estimate(seconds?.roundToLong()?.takeIf { it > 0 }, grams)
    }
}
