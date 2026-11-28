package app.qiwi.q2.domain

import app.qiwi.q2.model.AppText

/** Estimativa de custo (Plano §14.6). Nunca é medição. */
data class CostEstimate(val materialCost: Double, val purgeCost: Double, val energyCost: Double?, val total: Double, val explanation: String)

object CostEstimator {
    fun estimate(
        massGrams: Double,
        pricePerKg: Double,
        purgeGrams: Double = 0.0,
        printHours: Double? = null,
        powerWatts: Double? = null,
        tariffPerKwh: Double? = null,
    ): CostEstimate {
        require(massGrams >= 0 && pricePerKg >= 0 && purgeGrams >= 0) { AppText.get("valores negativos") }
        val material = massGrams * pricePerKg / 1000.0
        val purge = purgeGrams * pricePerKg / 1000.0
        val energy = if (printHours != null && powerWatts != null && tariffPerKwh != null) printHours * powerWatts / 1000.0 * tariffPerKwh else null
        val total = material + purge + (energy ?: 0.0)
        val parts = buildList {
            add("material ${"%.1f".format(massGrams)} g")
            if (purgeGrams > 0) add("purga ${"%.1f".format(purgeGrams)} g")
            add(if (energy != null) "energia estimada" else AppText.get("energia não incluída (defina potência e tarifa)"))
        }
        return CostEstimate(material, purge, energy, total, "Estimativa: " + parts.joinToString(", "))
    }
}
