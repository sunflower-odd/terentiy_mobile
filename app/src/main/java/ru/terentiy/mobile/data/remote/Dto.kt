package ru.terentiy.mobile.data.remote

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject

/**
 * DTO по контракту 1.0.0 — тому, который backend действительно реализует.
 *
 * Классы намеренно повторяют форму ответа сервера, включая nullable-поля, и не
 * используются выше слоя данных. Это единственное место в приложении, знающее
 * имена JSON-полей: контракт менялся уже трижды, и когда это повторится, правка
 * должна ограничиться этим файлом и мапперами.
 *
 * Перечисления приходят строками и разбираются вручную: kotlinx.serialization по
 * умолчанию бросает исключение на неизвестном значении, а сервер вправе добавить
 * вариант раньше, чем обновится установленное приложение.
 */

@Serializable
data class MobileActivationRequestDto(
    @SerialName("installation_code") val installationCode: String,
    @SerialName("device_id") val deviceId: String,
    /**
     * PIN — **строка** по схеме `^\d{6}$`, никогда не число: `"012345"` обязан
     * сохранить ведущий ноль на всём пути до сервера.
     */
    val pin: String,
)

@Serializable
data class MobileLoginRequestDto(
    @SerialName("device_id") val deviceId: String,
    val pin: String,
)

@Serializable
data class MobileTokenDto(
    @SerialName("access_token") val accessToken: String,
    @SerialName("token_type") val tokenType: String = "bearer",
    @SerialName("household_id") val householdId: String,
)

@Serializable
data class HealthDto(
    val status: String = "",
    val database: String = "",
)

@Serializable
data class AgentListDto(
    val items: List<AgentDto> = emptyList(),
)

/** Агент в ответе `GET /api/v1/agents` (контракт 2.0.0-draft). */
@Serializable
data class AgentDto(
    @SerialName("agent_id") val id: String,
    val name: String = "",
    @SerialName("camera_id") val cameraId: String = "",
    val online: Boolean = false,
)

@Serializable
data class FallEventListDto(
    val items: List<FallEventDto> = emptyList(),
)

/**
 * Событие падения.
 *
 * `analysis` остаётся сырым [JsonObject] и разбирается в мапперe: это свободный
 * объект контракта, и его форма меняется вместе с правилами распознавания.
 * Выше слоя данных [JsonObject] не поднимается.
 */
@Serializable
data class FallEventDto(
    val id: String,
    @SerialName("agent_id") val agentId: String = "",
    @SerialName("frame_id") val frameId: String = "",
    @SerialName("frame_media_id") val frameMediaId: String = "",
    @SerialName("clip_media_id") val clipMediaId: String? = null,
    @SerialName("captured_at") val capturedAt: String? = null,
    @SerialName("created_at") val createdAt: String? = null,
    val status: String = "",
    val analysis: JsonObject? = null,
)

// --- Критические зоны (mobile-server 2.0.0-draft) ---

/** Последний кадр камеры для разметки. JPEG — через `GET /api/v1/media/{media_id}`. */
@Serializable
data class CurrentFrameDto(
    @SerialName("frame_id") val frameId: String,
    @SerialName("media_id") val mediaId: String,
    @SerialName("captured_at") val capturedAt: String? = null,
    val width: Int = 0,
    val height: Int = 0,
    @SerialName("zone_projections") val zoneProjections: Map<String, ZoneProjectionDto>? = null,
    @SerialName("zone_view_statuses") val zoneViewStatuses: Map<String, ZoneViewSnapshotDto> = emptyMap(),
)

@Serializable
data class ZoneProjectionDto(val version: Int, val polygon: List<List<Double>>)

@Serializable
data class ZoneViewSnapshotDto(val version: Int, val status: String)

/** Зона камеры. Вершины — доли кадра `reference_frame_id`: `[[x, y], ...]`. */
@Serializable
data class ZoneDto(
    @SerialName("zone_id") val zoneId: String,
    @SerialName("agent_id") val agentId: String = "",
    @SerialName("camera_id") val cameraId: String = "",
    val name: String = "",
    val polygon: List<List<Double>> = emptyList(),
    @SerialName("reference_frame_id") val referenceFrameId: String = "",
    @SerialName("reference_media_id") val referenceMediaId: String = "",
    val state: String = "draft",
    val version: Int = 1,
    val revision: Int = 1,
    @SerialName("view_status") val viewStatus: String = "ready",
    val enabled: Boolean = true,
    @SerialName("enabled_at") val enabledAt: String? = null,
    /** `null` — сервер без правил (до 0004_zone_rules): у зоны правило по умолчанию. */
    val rules: List<ZoneRuleDto>? = null,
)

@Serializable
data class ZoneListDto(val items: List<ZoneDto> = emptyList())

/**
 * Условие тревоги — и в ответе, и в теле запроса. В запросе [ruleId] сохраняет
 * идентификатор прежнего правила; у нового правила его нет. Нет [schedule] —
 * правило действует всегда.
 */
@Serializable
data class ZoneRuleDto(
    @SerialName("rule_id") val ruleId: String? = null,
    val trigger: String,
    val schedule: ZoneScheduleDto? = null,
    @SerialName("hold_seconds") val holdSeconds: Int = 0,
)

/** Время — `HH:mm` в часовом поясе [timeZone] (IANA, например `Europe/Moscow`). */
@Serializable
data class ZoneScheduleDto(
    val from: String,
    val to: String,
    @SerialName("time_zone") val timeZone: String,
)

/** Новая зона создаётся выключенной. */
@Serializable
data class ZoneRequestDto(
    val name: String,
    val polygon: List<List<Double>>,
    @SerialName("reference_frame_id") val referenceFrameId: String,
    val rules: List<ZoneRuleDto>,
)

@Serializable
data class EnableMonitoringDto(val revision: Int, val rules: List<ZoneRuleDto>)

@Serializable
data class DisableMonitoringDto(val revision: Int)

/**
 * Тело `PATCH …/zones/{zone_id}`: [revision] и только изменённые поля — `null`
 * не отправляется. [polygon] и [referenceFrameId] — только вместе.
 */
@Serializable
data class ZonePatchRequestDto(
    val revision: Int,
    val name: String? = null,
    val polygon: List<List<Double>>? = null,
    @SerialName("reference_frame_id") val referenceFrameId: String? = null,
    val rules: List<ZoneRuleDto>? = null,
)

/** Тело `POST …/binding-sessions`: версия зоны, которую пользователь только что видел. */
@Serializable
data class StartZoneBindingRequestDto(
    @SerialName("zone_version") val zoneVersion: Int,
)

/** Сессия проверки зоны. `binding` (запись о результате) приложению не нужна и не разбирается. */
@Serializable
data class ZoneBindingSessionDto(
    @SerialName("binding_session_id") val bindingSessionId: String,
    @SerialName("zone_id") val zoneId: String = "",
    @SerialName("zone_version") val zoneVersion: Int = 0,
    val state: String = "",
    @SerialName("started_at") val startedAt: String? = null,
    @SerialName("expires_at") val expiresAt: String? = null,
    @SerialName("recommended_stand_seconds") val recommendedStandSeconds: Int,
    val progress: ZoneBindingProgressDto? = null,
    val failure: ZoneBindingFailureDto? = null,
) {
    init {
        require(recommendedStandSeconds > 0) { "recommended_stand_seconds must be positive" }
    }
}

@Serializable
data class ZoneBindingProgressDto(
    @SerialName("accepted_observations") val accepted: Int = 0,
    @SerialName("required_observations") val required: Int? = null,
    @SerialName("last_observation") val lastObservation: ZoneAnchorObservationDto? = null,
)

@Serializable
data class ZoneAnchorObservationDto(
    @SerialName("media_id") val mediaId: String = "",
    val point: NormalizedPointDto? = null,
    @SerialName("in_zone") val inZone: Boolean = false,
    val polygon: List<List<Double>>? = null,
)

@Serializable
data class NormalizedPointDto(val x: Double, val y: Double)

@Serializable
data class ZoneBindingFailureDto(val code: String? = null)

@Serializable
data class MobileEventListDto(val items: List<MobileEventDto>)

@Serializable
data class MobileEventDto(
    @SerialName("event_id") val eventId: String,
    val type: String,
    @SerialName("agent_id") val agentId: String,
    @SerialName("camera_id") val cameraId: String,
    @SerialName("triggered_at") val triggeredAt: String,
    @SerialName("zone_id") val zoneId: String? = null,
    @SerialName("zone_name") val zoneName: String? = null,
    val trigger: String? = null,
    @SerialName("rule_ids") val ruleIds: List<String> = emptyList(),
    @SerialName("frame_id") val frameId: String? = null,
    @SerialName("frame_media_id") val frameMediaId: String? = null,
    @SerialName("timeout_seconds") val timeoutSeconds: Int? = null,
)
