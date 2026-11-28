package app.qiwi.q2.android.printer

import app.qiwi.q2.model.AppText

/**
 * Regras puras de identidade da impressora (fingerprint "moonraker:<hostname>").
 * Limitação conhecida: duas Q2 com o hostname de fábrica têm o mesmo fingerprint (documentado como INV).
 */
object IdentityRules {
    sealed class Verdict {
        /** Fingerprint salvo confere. */
        data object Same : Verdict()
        /** Nada salvo ainda: confiar no primeiro uso (TOFU) e gravar [found]. */
        data class FirstUse(val found: String) : Verdict()
        /** Salvo ≠ encontrado: outra máquina neste endereço. */
        data class Mismatch(val saved: String, val found: String) : Verdict()
        /** Não foi possível saber a identidade agora (probe sem hostname): nunca apaga o salvo. */
        data object Unknown : Verdict()
    }

    fun compare(saved: String?, found: String?): Verdict = when {
        found == null -> Verdict.Unknown
        saved == null -> Verdict.FirstUse(found)
        saved == found -> Verdict.Same
        else -> Verdict.Mismatch(saved, found)
    }

    fun hostnameOf(fingerprint: String): String = fingerprint.removePrefix("moonraker:")

    fun otherMachineMessage(hostname: String): String =
        AppText.get("A impressora neste endereço é outra máquina (hostname {0}). Remova e cadastre de novo se a troca for intencional.", hostname)
}
