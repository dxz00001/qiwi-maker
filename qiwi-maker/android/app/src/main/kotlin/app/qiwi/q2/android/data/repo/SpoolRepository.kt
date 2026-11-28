package app.qiwi.q2.android.data.repo

import app.qiwi.q2.model.AppText

import androidx.room.withTransaction
import app.qiwi.q2.android.data.db.QiwiDatabase
import app.qiwi.q2.android.data.db.SpoolEntity
import kotlinx.coroutines.flow.Flow
import java.util.UUID

/** Regras puras do inventário (testadas em SpoolRulesTest). */
object SpoolRules {
    val MATERIALS = listOf("PLA", "PETG", "ABS", "ASA", "TPU", "PA", "PC", "PLA-CF", "PETG-CF", "Outro")

    /** Paleta rápida do seletor de cor. */
    val COLORS = listOf(
        "#FFFFFF", "#1B1B1B", "#8C8C8C", "#E53935", "#FB8C00", "#FDD835", "#8BD320", "#43A047",
        "#00ACC1", "#1E88E5", "#3949AB", "#8E24AA", "#D81B60", "#6D4C41", "#C0A060", "#B0BEC5",
    )

    fun materialLabel(material: String): String = if (material == "Outro") AppText.get("Outro") else material

    fun deduct(remaining: Double, grams: Double): Double {
        require(remaining.isFinite() && grams.isFinite())
        return (remaining - grams.coerceAtLeast(0.0)).coerceAtLeast(0.0)
    }

    fun usedGrams(s: SpoolEntity): Double = (s.initialGrams - s.remainingGrams).coerceAtLeast(0.0)

    fun fraction(s: SpoolEntity): Float = if (s.initialGrams <= 0) 0f else (s.remainingGrams / s.initialGrams).toFloat().coerceIn(0f, 1f)

    /** Validação do formulário; null = ok. */
    fun validate(material: String, colorHex: String, initialGrams: Double?, remainingGrams: Double?, pricePerKg: Double?): String? = when {
        material.isBlank() -> AppText.get("Escolha o material.")
        !colorHex.matches(Regex("#[0-9A-Fa-f]{6}")) -> AppText.get("Cor inválida (use #RRGGBB).")
        initialGrams == null || !initialGrams.isFinite() || initialGrams < 1 || initialGrams > 20_000 -> AppText.get("Peso inicial entre 1 g e 20 kg.")
        remainingGrams == null || !remainingGrams.isFinite() || remainingGrams < 0 || remainingGrams > initialGrams -> AppText.get("O restante deve ficar entre 0 e o peso inicial.")
        pricePerKg != null && (!pricePerKg.isFinite() || pricePerKg < 0 || pricePerKg > 10_000) -> AppText.get("Preço por kg inválido.")
        else -> null
    }

    /** "1,2 kg" / "350 g". */
    fun grams(g: Double): String = if (g >= 1000) String.format(app.qiwi.q2.model.AppText.locale(), "%.1f kg", g / 1000) else "${g.toLong()} g"
}

class SpoolRepository(
    private val db: QiwiDatabase,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val dao = db.spoolDao()

    fun observeAll(): Flow<List<SpoolEntity>> = dao.observeAll()

    suspend fun get(id: String): SpoolEntity? = dao.getById(id)

    suspend fun getAll(): List<SpoolEntity> = dao.getAll()

    suspend fun save(
        id: String?,
        material: String,
        brand: String,
        colorHex: String,
        initialGrams: Double,
        remainingGrams: Double,
        pricePerKg: Double?,
        filamentPreset: String?,
        notes: String,
    ): String {
        val problem = SpoolRules.validate(material, colorHex, initialGrams, remainingGrams, pricePerKg)
        require(problem == null) { problem.orEmpty() }
        val now = clock()
        val existing = id?.let { dao.getById(it) }
        val sid = existing?.id ?: UUID.randomUUID().toString()
        dao.upsert(
            SpoolEntity(
                id = sid,
                material = material.trim().take(30),
                brand = brand.trim().take(40),
                colorHex = colorHex.uppercase(),
                initialGrams = initialGrams,
                remainingGrams = remainingGrams,
                pricePerKg = pricePerKg,
                filamentPreset = filamentPreset?.trim()?.takeIf { it.isNotEmpty() },
                notes = notes.take(500),
                createdAt = existing?.createdAt ?: now,
                updatedAt = now,
            ),
        )
        return sid
    }

    /** Desconta o consumo ESTIMADO (o usuário confirma na tela). Retorna o novo restante. */
    suspend fun deduct(id: String, grams: Double): Double? = db.withTransaction {
        val s = dao.getById(id) ?: return@withTransaction null
        val left = SpoolRules.deduct(s.remainingGrams, grams)
        dao.setRemaining(id, left, clock())
        left
    }

    suspend fun delete(id: String) = dao.delete(id)
}
