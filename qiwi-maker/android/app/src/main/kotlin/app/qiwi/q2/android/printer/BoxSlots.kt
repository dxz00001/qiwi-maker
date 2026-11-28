package app.qiwi.q2.android.printer

import app.qiwi.q2.model.AppText

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull

/** Um slot do QIDI Box lido da Q2 (só consulta). [index] = caixa × 4 + slot (0..15). */
data class BoxSlot(
    val box: Int,
    val slot: Int,
    val inserted: Boolean,
    val type: String?,
    val colorHex: String?,
    val vendor: String?,
    /** Nome do slot no Klipper (ex.: "slot1"), só se a Q2 expõe esse nome; senão não dá para selecionar. */
    val klipperName: String?,
) {
    val index: Int get() = box * 4 + slot
    /** "Slot 2" (caixa 1) ou "Caixa 2 · Slot 3". */
    fun label(multiBox: Boolean): String = if (multiBox) "Caixa ${box + 1} · Slot ${slot + 1}" else "Slot ${slot + 1}"
}

/** Bobina externa ("Ext"): o que a Q2 diz sobre ela (pode ser vazio). */
data class ExternalSpool(val type: String?, val colorHex: String?, val vendor: String?)

/** Escolha do dono para o filamento desta impressão. */
sealed class BoxChoice {
    data class Slot(val klipperName: String, val label: String) : BoxChoice()
    data object External : BoxChoice()
}

/** Leitura completa do Box. [supported] = a Q2 expõe o objeto; sem ele o app trata como "sem Box". */
data class BoxState(
    val supported: Boolean,
    val boxCount: Int = 0,
    val slots: List<BoxSlot> = emptyList(),
    val external: ExternalSpool? = null,
    /** `save_variables.enable_box` (1/0) e `value_t0` (ex.: "slot1") atuais. */
    val enableBox: Int? = null,
    val valueT0: String? = null,
) {
    val hasBox: Boolean get() = supported && boxCount > 0
    val multiBox: Boolean get() = boxCount > 1
    /** Só a caixa 1 pode ser escolhida (o documento descreve uma). */
    val selectable: List<BoxSlot> get() = slots.filter { it.box == 0 && it.inserted && it.klipperName != null }
    /** Dá para trocar o slot por aqui? Precisa do Box lido E dos nomes de slot da própria Q2. */
    val canChoose: Boolean get() = hasBox && selectable.isNotEmpty() && enableBox != null

    /** Slot que a Q2 vai usar agora (ou null = bobina externa / desconhecido). */
    val current: BoxSlot? get() = if (enableBox == 1) slots.firstOrNull { it.klipperName != null && it.klipperName == valueT0 } else null
    val usesExternal: Boolean get() = enableBox == 0

    companion object { val NONE = BoxState(supported = false) }
}

/** Leitura, validação e comandos fixos do Box (puro, testado). Nenhum texto livre vira comando. */
object BoxRules {
    const val OBJECT = "multi_color_controller"
    private val SLOT_NAME = Regex("slot(\\d{1,2})")
    private val BASES = listOf("PLA", "PETG", "ABS", "ASA", "TPU", "PA", "PC", "PVA", "HIPS", "PET")

    /** A Q2 expõe o Box? (capacidade, pelo `objects/list`). */
    fun supported(objects: Set<String>): Boolean = OBJECT in objects

    /** Objetos a consultar: só leitura. */
    fun queryNames(objects: Set<String>): List<String> =
        listOfNotNull(OBJECT.takeIf { it in objects }, "save_variables".takeIf { it in objects })

    private fun str(e: JsonElement?): String? = when (e) {
        is JsonPrimitive -> e.contentOrNull?.trim()?.takeIf { it.isNotEmpty() && it != "null" }
        is JsonArray -> str(e.firstOrNull())
        else -> null
    }

    private fun int(e: JsonElement?): Int? = (e as? JsonPrimitive)?.let { it.intOrNull ?: it.contentOrNull?.toDoubleOrNull()?.toInt() }

    /** Interpreta a resposta de `objects/query?multi_color_controller&save_variables`. */
    fun parse(queryText: String, objects: Set<String>): BoxState {
        if (!supported(objects)) return BoxState.NONE
        val st = MoonrakerStatus.parse(queryText) ?: return BoxState(supported = true)
        val mccRaw = st[OBJECT] as? JsonObject
        // As chaves podem vir direto no objeto ou aninhadas em `box`: junta as duas.
        val mcc: Map<String, JsonElement> = (mccRaw?.get("box") as? JsonObject).orEmpty() + mccRaw.orEmpty()
        val vars = ((st["save_variables"] as? JsonObject)?.get("variables") as? JsonObject).orEmpty()
        val names = slotNames(vars.keys)
        val boxCount = (int(mcc["box_count"]) ?: int(vars["box_count"]) ?: inferBoxCount(mcc)).coerceIn(0, 4)
        val slots = buildList {
            for (b in 0 until boxCount) for (s in 0..3) {
                val inserted = int(mcc["box${b}_box_inserted_$s"]) == 1
                val type = str(mcc["box${b}_filament_info_${s}_filament_type"])
                val vendor = str(mcc["box${b}_filament_info_${s}_vendor_str"])
                val color = FilamentDetect.normalizeHex(str(mcc["box${b}_filament_info_${s}_color_rgb_str"]))
                add(BoxSlot(b, s, inserted, type, color, vendor, names.nameFor(b * 4 + s)))
            }
        }
        val extra = mcc["extra"] as? JsonObject
        val fi = (extra?.get("filament_info") as? JsonObject) ?: (mcc["filament_info"] as? JsonObject)
        val ext = fi?.let { ExternalSpool(str(it["filament_type"]), FilamentDetect.normalizeHex(str(it["color_rgb_str"])), str(it["vendor_str"])) }
            ?.takeIf { it.type != null || it.colorHex != null || it.vendor != null }
        return BoxState(
            supported = true,
            boxCount = boxCount,
            slots = slots,
            external = ext,
            enableBox = int(vars["enable_box"]),
            valueT0 = str(vars["value_t0"]),
        )
    }

    private fun inferBoxCount(mcc: Map<String, JsonElement>): Int =
        (0..3).count { b -> mcc.keys.any { it.startsWith("box${b}_") } }

    /** Nomes de slot que a Q2 realmente usa (ex.: slot0..slot15 ou slot1..slot16), lidos do `save_variables`. */
    private class SlotNames(val base: Int?, val known: Set<Int>) {
        fun nameFor(globalIndex: Int): String? {
            val b = base ?: return null
            val n = globalIndex + b
            return "slot$n".takeIf { n in known }
        }
    }

    private fun slotNames(keys: Set<String>): SlotNames {
        val nums = keys.mapNotNull { k -> SLOT_NAME.matchEntire(k)?.groupValues?.get(1)?.toIntOrNull() }.toSet()
        if (nums.isEmpty()) return SlotNames(null, emptySet())
        return SlotNames(if (0 in nums) 0 else 1, nums)
    }

    // ------------------------------------------------------------ tipo × material

    /** "PLA+", "PLA Basic", "Generic PLA" → "PLA"; "PETG-CF" → "PETG". null se não reconhece. */
    fun baseType(raw: String?): String? {
        val t = raw?.uppercase() ?: return null
        return BASES.firstOrNull { Regex("(^|[^A-Z])" + it + "([^A-Z]|$)").containsMatchIn(t) }
    }

    /** Tipo do slot confere com o material do arquivo? (null/desconhecido = não bloqueia). */
    fun typeMatches(slotType: String?, fileMaterial: String?): Boolean {
        val a = baseType(slotType) ?: return true
        val b = baseType(fileMaterial) ?: return true
        return a == b
    }

    fun mismatchMessage(slotLabel: String, slotType: String?, fileMaterial: String?): String =
        AppText.get("O {0} tem {1} e o arquivo é {2}.", slotLabel, baseType(slotType) ?: slotType, baseType(fileMaterial) ?: fileMaterial)

    // ------------------------------------------------------------ comandos fixos e leitura de volta

    /** Valida a escolha contra o que a Q2 expõe: só slots da caixa 1 já lidos, ou a bobina externa. */
    fun validate(choice: BoxChoice, state: BoxState): String? = when {
        !state.hasBox -> AppText.get("Esta Q2 não informou um QIDI Box.")
        !state.canChoose -> AppText.get("A Q2 não informou os nomes dos slots; escolha na tela da Q2.")
        choice is BoxChoice.Slot && state.selectable.none { it.klipperName == choice.klipperName } -> AppText.get("Slot inválido.")
        choice is BoxChoice.Slot && !SLOT_NAME.matches(choice.klipperName) -> AppText.get("Slot inválido.")
        else -> null
    }

    /**
     * Comandos (parâmetros FIXOS) para a Q2 ficar como [choice], só os que diferem do valor atual.
     * Exatamente a sequência do QIDI Studio: `enable_box` e `value_t0`.
     */
    fun commands(choice: BoxChoice, state: BoxState): List<String> = when (choice) {
        BoxChoice.External -> if (state.enableBox != 0) listOf("SAVE_VARIABLE VARIABLE=enable_box VALUE=0") else emptyList()
        is BoxChoice.Slot -> buildList {
            if (state.enableBox != 1) add("SAVE_VARIABLE VARIABLE=enable_box VALUE=1")
            if (state.valueT0 != choice.klipperName) add("SAVE_VARIABLE VARIABLE=value_t0 VALUE=\"'${choice.klipperName}'\"")
        }
    }

    /** A leitura de volta confirma a escolha? */
    fun confirms(after: BoxState, choice: BoxChoice): Boolean = when (choice) {
        BoxChoice.External -> after.enableBox == 0
        is BoxChoice.Slot -> after.enableBox == 1 && after.valueT0 == choice.klipperName
    }

    /** Qual escolha corresponde ao que a Q2 usa agora (para marcar na lista). */
    fun currentChoice(state: BoxState): BoxChoice? = when {
        state.usesExternal -> BoxChoice.External
        state.current != null -> state.current!!.let { BoxChoice.Slot(it.klipperName!!, it.label(state.multiBox)) }
        else -> null
    }
}
