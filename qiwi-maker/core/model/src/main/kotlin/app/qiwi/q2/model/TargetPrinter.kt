package app.qiwi.q2.model

import app.qiwi.q2.model.AppText

/**
 * Limites físicos do alvo usados por pré-voo e validação de mesa.
 * Valores com [provenance] — nada aqui é "medido no hardware do usuário".
 */
data class TargetPrinterProfile(
    val id: String,
    val displayName: String,
    val bedXmm: Double,
    val bedYmm: Double,
    val maxZmm: Double,
    val maxNozzleTempC: Double,
    val maxBedTempC: Double,
    val maxChamberTempC: Double?,
    val nozzleDiametersMm: List<Double>,
    val defaultNozzleMm: Double,
    /** Nomes que o slicer escreve no cabeçalho G-code para esta máquina (minúsculo). */
    val gcodePrinterModelNames: Set<String>,
    val provenance: String,
) {
    /** Igualdade exata (sem distinção de caixa) com o `printer_model` declarado pelo slicer. */
    fun matchesPrinterModel(declared: String): Boolean =
        declared.trim().trim('"').lowercase() in gcodePrinterModelNames

    fun fitsBed(x: Double, y: Double, z: Double): Boolean =
        x <= bedXmm && y <= bedYmm && z <= maxZmm

    companion object {
        /**
         * QIDI Q2 — especificação pública do fabricante e perfis QIDIStudio
         * (ver docs/slicing/qidi-q2-profile-notes.md). NÃO VERIFICADO no aparelho do usuário.
         */
        val QIDI_Q2 = TargetPrinterProfile(
            id = "qidi-q2",
            displayName = "QIDI Q2",
            bedXmm = 270.0,
            bedYmm = 270.0,
            maxZmm = 256.0,
            maxNozzleTempC = 370.0, // marketing 370; printer.cfg max_temp 375
            maxBedTempC = 120.0, // marketing 120; printer.cfg 125
            maxChamberTempC = 65.0, // macro M141 limita a 65
            nozzleDiametersMm = listOf(0.2, 0.4, 0.6, 0.8),
            defaultNozzleMm = 0.4,
            // QIDIStudio grava "Q2"; OrcaSlicer grava "Qidi Q2" (docs/slicing/qidi-q2-profile-notes.md).
            gcodePrinterModelNames = setOf("q2", "qidi q2"),
            provenance = AppText.get("Especificação QIDI + printer.cfg/perfis QIDI_Q2 V1.1.1 e QIDIStudio (docs/integration/qidi-q2-firmware-matrix.md); não medido no aparelho do usuário"),
        )
    }
}
