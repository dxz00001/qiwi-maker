package app.qiwi.q2.android

import app.qiwi.q2.android.data.repo.SpoolRules
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class SpoolValidationTest {
    @Test fun nonFiniteInputCannotEnterTheInventory() {
        for (bad in listOf(Double.NaN, Double.POSITIVE_INFINITY, Double.NEGATIVE_INFINITY)) {
            assertNotNull(SpoolRules.validate("PLA", "#FFFFFF", bad, 1.0, null))
            assertNotNull(SpoolRules.validate("PLA", "#FFFFFF", 1000.0, bad, null))
            assertNotNull(SpoolRules.validate("PLA", "#FFFFFF", 1000.0, 1.0, bad))
        }
    }

    @Test fun initialWeightMatchesTheOneGramMinimumShownToTheUser() {
        assertNotNull(SpoolRules.validate("PLA", "#FFFFFF", 0.5, 0.5, null))
        assertNull(SpoolRules.validate("PLA", "#FFFFFF", 1.0, 0.0, null))
    }

    @Test(expected = IllegalArgumentException::class)
    fun nonFiniteConsumptionCannotReplaceRemainingWeight() {
        SpoolRules.deduct(1000.0, Double.NaN)
    }
}
