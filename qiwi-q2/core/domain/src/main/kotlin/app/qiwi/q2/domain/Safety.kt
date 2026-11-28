package app.qiwi.q2.domain

import app.qiwi.q2.model.AppText

import app.qiwi.q2.model.DataOrigin
import app.qiwi.q2.model.PrinterSnapshot
import app.qiwi.q2.model.PrinterState
import java.security.SecureRandom
import java.util.Base64

/** Ações que afetam o mundo físico ou a máquina. */
enum class PrinterAction(private val labelSource: String, val isPhysical: Boolean) {
    UPLOAD("Enviar arquivo", false),
    START("Iniciar impressão", true),
    PAUSE("Pausar", true),
    RESUME("Retomar", true),
    CANCEL("Cancelar", true),
    HEAT("Aquecer", true),
    MOVE("Mover eixos", true),
;
    val label: String get() = AppText.get(labelSource)
}

/**
 * Trava de segurança física (P0-01). Padrão: TRAVADA, pois o usuário relatou desligamento
 * inesperado da Q2. Só o proprietário destrava, registrando a revisão do equipamento.
 */
data class SafetyGate(
    val physicalActionsUnlocked: Boolean = false,
    val unlockNote: String? = null,
    val unlockedAtMillis: Long? = null,
) {
    companion object {
        val LOCKED_MESSAGE: String get() = AppText.get("Impressora marcada como requerendo verificação. Impressão remota desabilitada até revisão do equipamento.")
        val DEFAULT = SafetyGate()
    }
}

/**
 * Situação do pipeline de fatiamento (P0-03, ADR-023): o início exige motor validado OU a confiança
 * explícita do dono neste arquivo experimental. O padrão continua BLOQUEADO.
 *
 * [experimentalTrusted] só pode ser true quando o app tem a confirmação do dono para ESTE arquivo
 * (caixa "Confio neste arquivo experimental") E o arquivo passou no pré-voo (`VerifiedGCode`).
 */
data class SlicingValidation(
    val validatedEngineIds: Set<String> = emptySet(),
    val experimentalTrusted: Boolean = false,
) {
    val allowsStart: Boolean get() = validatedEngineIds.isNotEmpty() || experimentalTrusted
}

sealed class Decision {
    data object Allowed : Decision()
    data class Denied(val reason: String) : Decision()
    val allowed: Boolean get() = this is Allowed
}

/**
 * Matriz de operação do Plano §18.2, mais travas P0-01/P0-03 e frescor do status.
 * Função pura — testada em OperationPolicyTest.
 */
object OperationPolicy {
    /** Status mais velho que isso não autoriza controle (Plano §14.7 "Leitura antiga"). */
    const val MAX_STATUS_AGE_FOR_CONTROL_MS = 15_000L

    val START_NEEDS_TRUST: String get() = AppText.get("Nenhum fatiador validado para a Q2 ainda. Marque \"Confio neste arquivo experimental\" para liberar o início deste arquivo.")

    /** Observação para mostrar junto de um START permitido (null = nada a dizer). */
    fun startNote(snapshot: PrinterSnapshot?): String? =
        if (snapshot?.state == PrinterState.ERROR && snapshot.klippyState == "ready")
            AppText.get("A Q2 mostra o erro da impressão anterior") + (snapshot.stateMessage?.let { " (${it.take(120)})" } ?: "") +
                AppText.get("; ele é apagado ao iniciar este arquivo.")
        else null

    fun evaluate(
        action: PrinterAction,
        snapshot: PrinterSnapshot?,
        nowMillis: Long,
        gate: SafetyGate,
        slicing: SlicingValidation = SlicingValidation(),
    ): Decision {
        if (snapshot == null) return Decision.Denied(AppText.get("Sem conexão com a impressora."))
        if (snapshot.origin == DataOrigin.MOCK) return Decision.Denied(AppText.get("Dados de demonstração não autorizam comandos reais."))
        if (snapshot.origin == DataOrigin.CACHED) return Decision.Denied(AppText.get("Status em cache. Atualize a conexão antes de controlar a máquina."))
        val ageMs = nowMillis - snapshot.receivedAtMillis
        if (ageMs > MAX_STATUS_AGE_FOR_CONTROL_MS) {
            val min = (ageMs / 60_000L).coerceAtLeast(1)
            return Decision.Denied(AppText.get("Último status há {0} min. Atualize a conexão antes de controlar a máquina.", min))
        }
        if (action.isPhysical && !gate.physicalActionsUnlocked) return Decision.Denied(SafetyGate.LOCKED_MESSAGE)

        val s = snapshot.state
        return when (action) {
            PrinterAction.UPLOAD -> when (s) {
                PrinterState.READY, PrinterState.COMPLETED, PrinterState.CANCELLED -> Decision.Allowed
                PrinterState.HEATING, PrinterState.PRINTING ->
                    Decision.Denied(AppText.get("A QIDI Q2 está imprimindo. Envie apenas para a biblioteca ou espere a conclusão."))
                PrinterState.PAUSED -> Decision.Denied(AppText.get("Impressão pausada: envio não recomendado agora."))
                // print_stats "error" com o Klipper "ready" = o ÚLTIMO trabalho terminou com erro (ex.: um
                // G-code que a macro recusou). O Klipper guarda esse estado até a próxima impressão, então
                // bloquear o envio (print=false, sem efeito físico) deixava o usuário preso. Iniciar segue
                // bloqueado em ERROR (ver START).
                PrinterState.ERROR -> if (snapshot.klippyState == "ready") Decision.Allowed
                else Decision.Denied(
                    AppText.get("O Klipper da Q2 está parado ({0})", snapshot.klippyState ?: AppText.get("erro")) +
                        (snapshot.stateMessage?.let { ": ${it.take(160)}" } ?: "") +
                        AppText.get(". Reinicie o firmware pela tela da impressora antes de enviar."),
                )
                else -> Decision.Denied(AppText.get("Estado da impressora não confirmado."))
            }
            PrinterAction.START -> when {
                !slicing.allowsStart -> Decision.Denied(START_NEEDS_TRUST)
                s == PrinterState.READY || s == PrinterState.COMPLETED || s == PrinterState.CANCELLED -> Decision.Allowed
                // print_stats "error" com o Klipper pronto = o ÚLTIMO trabalho falhou. Iniciar outro arquivo zera
                // o print_stats (virtual_sdcard._load_file → print_stats.set_current_file → reset(), INV-032).
                s == PrinterState.ERROR && snapshot.klippyState == "ready" -> Decision.Allowed
                s == PrinterState.ERROR -> Decision.Denied(
                    AppText.get("A Q2 está parada ({0})", snapshot.klippyState ?: AppText.get("erro")) +
                        (snapshot.stateMessage?.let { ": ${it.take(160)}" } ?: "") + AppText.get(". Reinicie o firmware pela tela da impressora."),
                )
                else -> Decision.Denied(AppText.get("Só é possível iniciar com a impressora pronta (estado atual: {0}).", s.label))
            }
            PrinterAction.PAUSE -> if (s == PrinterState.PRINTING || s == PrinterState.HEATING) Decision.Allowed
            else Decision.Denied(AppText.get("Não há impressão em andamento para pausar."))
            PrinterAction.RESUME -> if (s == PrinterState.PAUSED) Decision.Allowed
            else Decision.Denied(AppText.get("A impressão não está pausada."))
            PrinterAction.CANCEL -> when (s) {
                PrinterState.PRINTING, PrinterState.HEATING, PrinterState.PAUSED -> Decision.Allowed
                PrinterState.ERROR -> Decision.Denied(AppText.get("Impressora em erro: prefira a tela da impressora e revisão."))
                else -> Decision.Denied(AppText.get("Não há impressão para cancelar."))
            }
            // Só chega aqui com a trava P0-01 liberada pelo dono (checado acima).
            PrinterAction.HEAT -> when (s) {
                PrinterState.READY, PrinterState.COMPLETED, PrinterState.CANCELLED,
                PrinterState.HEATING, PrinterState.PRINTING, PrinterState.PAUSED -> Decision.Allowed
                PrinterState.ERROR -> Decision.Denied(AppText.get("Impressora em erro: aquecimento bloqueado. Resolva na tela da impressora."))
                else -> Decision.Denied(AppText.get("Aquecimento bloqueado no estado {0}.", s.label))
            }
            PrinterAction.MOVE -> when (s) {
                PrinterState.READY, PrinterState.COMPLETED, PrinterState.CANCELLED -> Decision.Allowed
                PrinterState.HEATING, PrinterState.PRINTING, PrinterState.PAUSED ->
                    Decision.Denied(AppText.get("Movimento manual bloqueado durante a impressão."))
                else -> Decision.Denied(AppText.get("Movimento bloqueado no estado {0}.", s.label))
            }
        }
    }
}

/**
 * Aprovação explícita do usuário, limitada a ação + impressora + hash e com validade curta
 * (Plano §16 Invariantes).
 */
class UserApproval private constructor(
    val action: PrinterAction,
    val printerFingerprint: String,
    val subjectSha256: String?,
    val issuedAtMillis: Long,
    val expiresAtMillis: Long,
    val nonce: String,
) {
    fun validFor(action: PrinterAction, printerFingerprint: String, subjectSha256: String?, nowMillis: Long): Decision = when {
        action != this.action -> Decision.Denied(AppText.get("Aprovação emitida para outra ação."))
        printerFingerprint != this.printerFingerprint -> Decision.Denied(AppText.get("Aprovação emitida para outra impressora."))
        subjectSha256 != this.subjectSha256 -> Decision.Denied(AppText.get("Aprovação emitida para outro arquivo."))
        nowMillis > expiresAtMillis -> Decision.Denied(AppText.get("Aprovação expirada. Confirme novamente."))
        nowMillis < issuedAtMillis -> Decision.Denied(AppText.get("Aprovação com horário inválido."))
        else -> Decision.Allowed
    }

    companion object {
        const val DEFAULT_TTL_MS = 60_000L
        private val rng = SecureRandom()

        /** Deve ser chamado apenas a partir de um gesto explícito de confirmação na UI. */
        fun grant(
            action: PrinterAction,
            printerFingerprint: String,
            subjectSha256: String?,
            nowMillis: Long,
            ttlMillis: Long = DEFAULT_TTL_MS,
        ): UserApproval {
            val bytes = ByteArray(16).also(rng::nextBytes)
            return UserApproval(action, printerFingerprint, subjectSha256, nowMillis, nowMillis + ttlMillis,
                Base64.getUrlEncoder().withoutPadding().encodeToString(bytes))
        }
    }
}

/** Frescor do status para exibição (nunca rotular online só por IP salvo). */
object Freshness {
    fun describe(receivedAtMillis: Long?, nowMillis: Long): String {
        if (receivedAtMillis == null) return AppText.get("Sem leitura ainda")
        val sec = ((nowMillis - receivedAtMillis) / 1000).coerceAtLeast(0)
        return when {
            sec < 5 -> "Atualizado agora"
            sec < 60 -> AppText.get("Atualizado há {0}s", sec)
            sec < 3600 -> AppText.get("Último status há {0} min", sec / 60)
            else -> AppText.get("Último status há {0} h", sec / 3600)
        }
    }
}
