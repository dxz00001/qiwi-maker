package app.qiwi.q2.android.catalog.feed

import kotlinx.serialization.json.*

/** Read Nuxt/devalue references as data, never evaluate server scripts. Bounded and cycle safe. */
internal object NuxtBootstrap {
    fun expand(pool: JsonArray): JsonObject? {
        if (pool.size > 50_000) return null
        var nodes = 0
        val active = HashSet<Int>()
        fun reference(el: JsonElement, depth: Int): JsonElement {
            if (++nodes > 100_000 || depth > 48) return JsonNull
            val index = (el as? JsonPrimitive)?.intOrNull ?: return JsonNull
            if (index < 0 || index >= pool.size || !active.add(index)) return JsonNull
            val value = pool[index]
            val result = when (value) {
                is JsonObject -> JsonObject(value.mapValues { reference(it.value, depth + 1) })
                is JsonArray -> {
                    val tag = (value.firstOrNull() as? JsonPrimitive)?.takeIf { it.isString }?.content
                    if (tag in setOf("Reactive", "ShallowReactive", "Ref", "ShallowRef"))
                        value.getOrNull(1)?.let { reference(it, depth + 1) } ?: JsonNull
                    else if (tag != null) JsonNull // Unknown executable/typed payload: do not guess.
                    else JsonArray(value.map { reference(it, depth + 1) })
                }
                else -> value
            }
            active.remove(index)
            return result
        }
        return reference(JsonPrimitive(0), 0) as? JsonObject
    }
}
