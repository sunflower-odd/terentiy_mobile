package ru.terentiy.mobile.data.local

import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import ru.terentiy.mobile.core.error.AppError
import ru.terentiy.mobile.domain.EventHistoryKey
import ru.terentiy.mobile.domain.Zone
import ru.terentiy.mobile.domain.ZoneState

@Serializable
data class ZoneMonitoringRecovery(
    val version: Int,
    val disabledRevision: Int,
    val disableConfirmed: Boolean = false,
) {
    // Отключение увеличивает revision на единицу, контур и правила сохраняются.
    fun matches(zone: Zone): Boolean =
        zone.state == ZoneState.BOUND && !zone.enabled &&
            zone.version == version && zone.revision == disabledRevision
}

interface ZoneRuleRecoveryStore {
    suspend fun read(scope: EventHistoryKey, zone: Zone): ZoneMonitoringRecovery?
    suspend fun save(scope: EventHistoryKey, zone: Zone, pending: ZoneMonitoringRecovery)
    suspend fun remove(scope: EventHistoryKey, zone: Zone)
}

@Singleton
class DataStoreZoneRuleRecoveryStore @Inject constructor(
    private val settings: AppSettings,
    private val json: Json,
) : ZoneRuleRecoveryStore {
    override suspend fun read(scope: EventHistoryKey, zone: Zone): ZoneMonitoringRecovery? =
        local { settings.pendingZoneRules(key(scope, zone))?.let { json.decodeFromString<ZoneMonitoringRecovery>(it) } }

    override suspend fun save(scope: EventHistoryKey, zone: Zone, pending: ZoneMonitoringRecovery) =
        local { settings.savePendingZoneRules(key(scope, zone), json.encodeToString(ZoneMonitoringRecovery.serializer(), pending)) }

    override suspend fun remove(scope: EventHistoryKey, zone: Zone) =
        local { settings.savePendingZoneRules(key(scope, zone), null) }

    private fun key(scope: EventHistoryKey, zone: Zone): String =
        listOf(scope.storageKey, zone.agentId, zone.cameraId, zone.id).joinToString("") { "${it.length}:$it" }

    private suspend fun <T> local(block: suspend () -> T): T = try {
        block()
    } catch (error: IOException) {
        throw AppError.Unexpected(error)
    } catch (error: IllegalArgumentException) {
        throw AppError.Unexpected(error)
    }
}
