package app.qiwi.q2.android.data.settings

import app.qiwi.q2.model.AppText

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.doublePreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import app.qiwi.q2.domain.SafetyGate
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import java.io.IOException

enum class ThemeMode(private val labelSource: String) { DARK("Escuro"), LIGHT("Claro"), SYSTEM("Seguir o sistema") ;
    val label: String get() = AppText.get(labelSource)
}

data class AppSettings(
    val theme: ThemeMode = ThemeMode.DARK,
    /** Apelido do perfil local (Eu). */
    val nickname: String = "",
    /** Modelos de demonstração antigos já foram apagados (uma vez, na inicialização). */
    val demoPurged: Boolean = false,
    /** Catálogos desligados pelo usuário (ids de CatalogSource); padrão: todos ligados. */
    val disabledCatalogs: Set<String> = emptySet(),
    val simulatorEnabled: Boolean = false,
    val safetyGate: SafetyGate = SafetyGate.DEFAULT,
    val lanOnly: Boolean = true,
    /** Endereço do servidor pessoal de fatiamento (token fica no SecretStore). */
    val slicerServerUrl: String? = null,
    /** Fatiar com motor ainda não comparado ao QIDI Studio (envio permitido; início bloqueado). */
    val allowExperimentalSlicing: Boolean = false,
    /** Endereço para o qual o usuário já consentiu enviar modelos. */
    val slicerConsentUrl: String? = null,
    /** Servidor de fatiamento REMOTO (nuvem/VPS/túnel), sempre https; token cifrado no SecretStore. */
    val remoteSlicerUrl: String? = null,
    /** Consentimento dado no pareamento do remoto ("o arquivo vai para aquele servidor"). */
    val remoteConsentUrl: String? = null,
    /** Avisar fim/erro/pausa de impressão mesmo com o app fechado (verificação a cada 15 min). */
    val notifyPrintEvents: Boolean = true,
    /** Progresso da impressão na notificação (serviço leve enquanto imprime). */
    val printProgressService: Boolean = true,
    /** Já viu a apresentação inicial (3 telas). */
    val onboardingDone: Boolean = false,
    /** Últimas escolhas no fatiamento (fluxo "um toque" reaproveita). */
    val lastFilamentPreset: String? = null,
    val lastQualityKey: String? = null,
    val lastSpoolId: String? = null,
    /** Carretel associado a cada impressora ("Ext" da Q2): printerId → spoolId. */
    val printerSpools: Map<String, String> = emptyMap(),
    /** Controles remotos liberados por impressora (P0-01): printerId → quando. Padrão: nenhuma. */
    val printerUnlocks: Map<String, Long> = emptyMap(),
    /** Foto do perfil local (arquivo privado em filesDir/profile) e quando mudou (invalida o cache da imagem). */
    val profilePhotoPath: String? = null,
    val profilePhotoStamp: Long = 0L,
    /** Cookies dos sites: true = o app aceita/rejeita sozinho (somente necessários, se houver); false = "Eu decido". */
    val consentAuto: Boolean = true,
    /** Ao precisar entrar num site: "ask" (perguntar), "app" (no app) ou "browser" (no meu navegador). */
    val loginMode: String = "ask",
    /** Fontes que o dono ocultou "por hoje": id → até quando (ms). */
    val hiddenSourcesUntil: Map<String, Long> = emptyMap(),
    /** Preço por kg (R$) da bobina sem carretel cadastrado; usado no custo estimado. */
    val defaultPricePerKg: Double? = null,
    /** Gravar time-lapse nas impressões (como no QIDI Maker; padrão ligado). */
    val timelapse: Boolean = true,
    /** Último filamento lido de cada impressora (mostrado quando ela está desligada). */
    val lastPrinterFilament: Map<String, LastFilament> = emptyMap(),
) {
    fun hasSlicerConsentFor(url: String?): Boolean = url != null && url == slicerConsentUrl
}

private val Context.qiwiSettingsDataStore: DataStore<Preferences> by preferencesDataStore(name = "qiwi_settings")

/** Preferências (DataStore). Padrões seguros: SafetyGate TRAVADA, LAN-only ligado, simulador desligado. */
class SettingsStore(context: Context) {
    private val store: DataStore<Preferences> = context.applicationContext.qiwiSettingsDataStore

    val settings: Flow<AppSettings> = store.data
        .catch { e -> if (e is IOException) emit(emptyPreferences()) else throw e }
        .map { p -> read(p) }

    suspend fun current(): AppSettings = settings.first()

    suspend fun setTheme(mode: ThemeMode) = store.edit { it[THEME] = mode.name }

    suspend fun setNickname(name: String) = store.edit { it[NICKNAME] = name.trim().take(40) }

    /** Grava (path != null) ou remove (null) a foto do perfil. */
    suspend fun setProfilePhoto(path: String?, stamp: Long) = store.edit {
        if (path == null) it.remove(PROFILE_PHOTO) else it[PROFILE_PHOTO] = path
        it[PROFILE_PHOTO_STAMP] = stamp
    }

    suspend fun setDemoPurged() = store.edit { it[DEMO_PURGED] = true }

    suspend fun setCatalogEnabled(id: String, enabled: Boolean) = store.edit {
        val set = CatalogIdsCodec.decode(it[DISABLED_CATALOGS]).toMutableSet()
        if (enabled) set.remove(id) else set.add(id)
        it[DISABLED_CATALOGS] = CatalogIdsCodec.encode(set)
    }

    suspend fun setSimulatorEnabled(enabled: Boolean) = store.edit { it[SIMULATOR] = enabled }
    suspend fun setConsentAuto(on: Boolean) = store.edit { it[CONSENT_AUTO] = on }
    suspend fun setLoginMode(mode: String) = store.edit { it[LOGIN_MODE] = mode.takeIf { m -> m in setOf("ask", "app", "browser") } ?: "ask" }
    suspend fun hideSourceUntil(id: String, until: Long) = store.edit { p ->
        val m = decodeHidden(p[HIDDEN_SOURCES]).toMutableMap(); m[id] = until
        p[HIDDEN_SOURCES] = m.entries.joinToString(",") { "${it.key}=${it.value}" }
    }

    suspend fun setDefaultPricePerKg(price: Double?) = store.edit {
        if (price == null || !price.isFinite() || price < 0 || price > 10_000) it.remove(DEFAULT_PRICE) else it[DEFAULT_PRICE] = price
    }

    suspend fun setTimelapse(on: Boolean) = store.edit { it[TIMELAPSE] = on }

    /** Lembra o que a impressora informou por último (tipo/cor), para quando ela estiver desligada. */
    suspend fun rememberPrinterFilament(printerId: String, value: LastFilament) = store.edit {
        val map = LastFilamentCodec.decode(it[LAST_PRINTER_FILAMENT]).toMutableMap()
        if (map[printerId] == value) return@edit
        map[printerId] = value
        it[LAST_PRINTER_FILAMENT] = LastFilamentCodec.encode(map)
    }

    suspend fun setLanOnly(lanOnly: Boolean) = store.edit { it[LAN_ONLY] = lanOnly }

    suspend fun setSlicerServer(url: String?) = store.edit {
        // Todo novo pareamento (ou esquecimento) exige consentimento de novo.
        it.remove(SLICER_CONSENT)
        if (url == null) it.remove(SLICER_URL) else it[SLICER_URL] = url
    }

    suspend fun setLastSliceChoices(filament: String?, quality: String?, spoolId: String?) = store.edit {
        if (filament != null) it[LAST_FILAMENT] = filament else it.remove(LAST_FILAMENT)
        if (quality != null) it[LAST_QUALITY] = quality else it.remove(LAST_QUALITY)
        if (spoolId != null) it[LAST_SPOOL] = spoolId else it.remove(LAST_SPOOL)
    }

    suspend fun setPrinterSpool(printerId: String, spoolId: String?) = store.edit {
        val map = PrinterSpoolCodec.decode(it[PRINTER_SPOOLS]).toMutableMap()
        if (spoolId == null) map.remove(printerId) else map[printerId] = spoolId
        it[PRINTER_SPOOLS] = PrinterSpoolCodec.encode(map)
    }

    /** Libera (at != null) ou revoga (null) os controles remotos de UMA impressora. */
    suspend fun setPrinterUnlock(printerId: String, at: Long?) = store.edit {
        val map = PrinterUnlockCodec.decode(it[PRINTER_UNLOCKS]).toMutableMap()
        if (at == null) map.remove(printerId) else map[printerId] = at
        it[PRINTER_UNLOCKS] = PrinterUnlockCodec.encode(map)
    }

    suspend fun setAllowExperimentalSlicing(allow: Boolean) = store.edit { it[ALLOW_EXPERIMENTAL] = allow }

    suspend fun setSlicerConsent(url: String) = store.edit { it[SLICER_CONSENT] = url }

    /** Pareia (url + consentimento) ou esquece (null) o servidor remoto. */
    suspend fun setRemoteSlicer(url: String?) = store.edit {
        if (url == null) { it.remove(REMOTE_SLICER_URL); it.remove(REMOTE_CONSENT) } else { it[REMOTE_SLICER_URL] = url; it[REMOTE_CONSENT] = url }
    }

    suspend fun setOnboardingDone() = store.edit { it[ONBOARDING_DONE] = true }

    suspend fun setNotifyPrintEvents(on: Boolean) = store.edit { it[NOTIFY_EVENTS] = on }

    suspend fun setPrintProgressService(on: Boolean) = store.edit { it[PROGRESS_SERVICE] = on }

    /** Destrava ações físicas (P0-01). A UI exige a frase de confirmação e uma nota antes de chamar. */
    suspend fun unlockSafetyGate(note: String, nowMillis: Long) = store.edit {
        it[GATE_UNLOCKED] = true
        it[GATE_NOTE] = note.take(500)
        it[GATE_AT] = nowMillis
    }

    suspend fun lockSafetyGate() = store.edit {
        it[GATE_UNLOCKED] = false
        it.remove(GATE_NOTE)
        it.remove(GATE_AT)
    }

    /** "Apagar todos os dados": volta aos padrões (não há mais dados de demonstração para recriar). */
    suspend fun resetAfterWipe() = store.edit {
        it.clear()
        it[DEMO_PURGED] = true
    }

    private fun read(p: Preferences): AppSettings {
        val unlocked = p[GATE_UNLOCKED] ?: false
        return AppSettings(
            theme = ThemeMode.entries.firstOrNull { it.name == p[THEME] } ?: ThemeMode.DARK,
            nickname = p[NICKNAME].orEmpty(),
            demoPurged = p[DEMO_PURGED] ?: false,
            disabledCatalogs = CatalogIdsCodec.decode(p[DISABLED_CATALOGS]),
            simulatorEnabled = p[SIMULATOR] ?: false,
            consentAuto = p[CONSENT_AUTO] ?: true,
            loginMode = p[LOGIN_MODE] ?: "ask",
            hiddenSourcesUntil = decodeHidden(p[HIDDEN_SOURCES]),
            safetyGate = SafetyGate(
                physicalActionsUnlocked = unlocked,
                unlockNote = if (unlocked) p[GATE_NOTE] else null,
                unlockedAtMillis = if (unlocked) p[GATE_AT] else null,
            ),
            lanOnly = p[LAN_ONLY] ?: true,
            slicerServerUrl = p[SLICER_URL],
            allowExperimentalSlicing = p[ALLOW_EXPERIMENTAL] ?: false,
            slicerConsentUrl = p[SLICER_CONSENT],
            remoteSlicerUrl = p[REMOTE_SLICER_URL],
            remoteConsentUrl = p[REMOTE_CONSENT],
            onboardingDone = p[ONBOARDING_DONE] ?: false,
            notifyPrintEvents = p[NOTIFY_EVENTS] ?: true,
            printProgressService = p[PROGRESS_SERVICE] ?: true,
            lastFilamentPreset = p[LAST_FILAMENT],
            lastQualityKey = p[LAST_QUALITY],
            lastSpoolId = p[LAST_SPOOL],
            printerSpools = PrinterSpoolCodec.decode(p[PRINTER_SPOOLS]),
            printerUnlocks = PrinterUnlockCodec.decode(p[PRINTER_UNLOCKS]),
            profilePhotoPath = p[PROFILE_PHOTO],
            profilePhotoStamp = p[PROFILE_PHOTO_STAMP] ?: 0L,
            defaultPricePerKg = p[DEFAULT_PRICE]?.takeIf { it.isFinite() && it >= 0 },
            timelapse = p[TIMELAPSE] ?: true,
            lastPrinterFilament = LastFilamentCodec.decode(p[LAST_PRINTER_FILAMENT]),
        )
    }

    private companion object {
        val THEME = stringPreferencesKey("theme")
        val NICKNAME = stringPreferencesKey("nickname")
        val DEMO_PURGED = booleanPreferencesKey("demo_purged_v1")
        val DISABLED_CATALOGS = stringPreferencesKey("disabled_catalogs")
        val SIMULATOR = booleanPreferencesKey("simulator_enabled")
        val CONSENT_AUTO = booleanPreferencesKey("consent_auto")
        val LOGIN_MODE = stringPreferencesKey("login_mode")
        val HIDDEN_SOURCES = stringPreferencesKey("hidden_sources_until")
        fun decodeHidden(raw: String?): Map<String, Long> = raw.orEmpty().split(',').mapNotNull { e ->
            val k = e.substringBefore('=', ""); val v = e.substringAfter('=', "").toLongOrNull()
            if (k.isNotEmpty() && v != null) k to v else null
        }.toMap()
        val LAN_ONLY = booleanPreferencesKey("lan_only")
        val GATE_UNLOCKED = booleanPreferencesKey("safety_unlocked")
        val GATE_NOTE = stringPreferencesKey("safety_note")
        val GATE_AT = longPreferencesKey("safety_unlocked_at")
        val SLICER_URL = stringPreferencesKey("slicer_server_url")
        val ALLOW_EXPERIMENTAL = booleanPreferencesKey("allow_experimental_slicing")
        val SLICER_CONSENT = stringPreferencesKey("slicer_consent_url")
        val REMOTE_SLICER_URL = stringPreferencesKey("remote_slicer_url")
        val REMOTE_CONSENT = stringPreferencesKey("remote_slicer_consent_url")
        val ONBOARDING_DONE = booleanPreferencesKey("onboarding_done_v1")
        val NOTIFY_EVENTS = booleanPreferencesKey("notify_print_events")
        val PROGRESS_SERVICE = booleanPreferencesKey("print_progress_service")
        val LAST_FILAMENT = stringPreferencesKey("last_filament_preset")
        val LAST_QUALITY = stringPreferencesKey("last_quality_key")
        val LAST_SPOOL = stringPreferencesKey("last_spool_id")
        val PRINTER_SPOOLS = stringPreferencesKey("printer_spools")
        val PRINTER_UNLOCKS = stringPreferencesKey("printer_unlocks")
        val PROFILE_PHOTO = stringPreferencesKey("profile_photo_path")
        val PROFILE_PHOTO_STAMP = longPreferencesKey("profile_photo_stamp")
        val DEFAULT_PRICE = doublePreferencesKey("default_price_per_kg")
        val TIMELAPSE = booleanPreferencesKey("timelapse_enabled")
        val LAST_PRINTER_FILAMENT = stringPreferencesKey("last_printer_filament")
    }
}

/** "printerId=millis;..." (puro, testado). Entradas inválidas são ignoradas = continuam TRAVADAS. */
object PrinterUnlockCodec {
    private val SAFE = Regex("[A-Za-z0-9-]{1,64}")
    fun encode(map: Map<String, Long>): String =
        map.filter { (k, v) -> SAFE.matches(k) && v > 0 }.entries.sortedBy { it.key }.joinToString(";") { "${it.key}=${it.value}" }
    fun decode(raw: String?): Map<String, Long> =
        raw.orEmpty().split(';').mapNotNull { part ->
            val k = part.substringBefore('=', "")
            val v = part.substringAfter('=', "").toLongOrNull()
            if (SAFE.matches(k) && v != null && v > 0) k to v else null
        }.toMap()
}

/** "makerworld,printables" — só ids simples (puro, testado). */
object CatalogIdsCodec {
    private val SAFE = Regex("[a-z0-9_-]{1,32}")
    fun encode(ids: Set<String>): String = ids.filter { SAFE.matches(it) }.sorted().joinToString(",")
    fun decode(raw: String?): Set<String> = raw.orEmpty().split(',').map { it.trim() }.filter { SAFE.matches(it) }.toSet()
}

/** "printerId=spoolId;..." — ids são UUIDs (sem ';' nem '='). Puro, testado. */
object PrinterSpoolCodec {
    private val SAFE = Regex("[A-Za-z0-9-]{1,64}")

    fun encode(map: Map<String, String>): String =
        map.filter { (k, v) -> SAFE.matches(k) && SAFE.matches(v) }.entries.sortedBy { it.key }.joinToString(";") { "${it.key}=${it.value}" }

    fun decode(raw: String?): Map<String, String> =
        raw.orEmpty().split(';').mapNotNull { part ->
            val k = part.substringBefore('=', "")
            val v = part.substringAfter('=', "")
            if (SAFE.matches(k) && SAFE.matches(v)) k to v else null
        }.toMap()
}

