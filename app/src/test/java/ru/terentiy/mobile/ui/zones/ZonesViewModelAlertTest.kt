package ru.terentiy.mobile.ui.zones

import java.time.LocalTime
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import ru.terentiy.mobile.R
import ru.terentiy.mobile.core.error.AppError
import ru.terentiy.mobile.data.local.ZoneMonitoringRecovery
import ru.terentiy.mobile.data.local.ZoneRuleRecoveryStore
import ru.terentiy.mobile.data.repository.AgentsRepository
import ru.terentiy.mobile.data.repository.EventsRepository
import ru.terentiy.mobile.data.repository.ZonesRepository
import ru.terentiy.mobile.domain.Agent
import ru.terentiy.mobile.domain.CurrentFrame
import ru.terentiy.mobile.domain.EventHistoryKey
import ru.terentiy.mobile.domain.FallEvent
import ru.terentiy.mobile.domain.MediaPayload
import ru.terentiy.mobile.domain.Zone
import ru.terentiy.mobile.domain.ZoneBindingSession
import ru.terentiy.mobile.domain.ZoneDraft
import ru.terentiy.mobile.domain.ZonePatch
import ru.terentiy.mobile.domain.ZoneProjection
import ru.terentiy.mobile.domain.ZoneViewSnapshot
import ru.terentiy.mobile.domain.ZoneViewStatus
import ru.terentiy.mobile.domain.ZonePoint
import ru.terentiy.mobile.domain.ZoneRule
import ru.terentiy.mobile.domain.ZoneSchedule
import ru.terentiy.mobile.domain.ZoneState
import ru.terentiy.mobile.domain.ZoneTrigger

/** Переключатель, условие тревоги и частичная правка зоны в ViewModel. Сервер подменён. */
@OptIn(ExperimentalCoroutinesApi::class)
class ZonesViewModelAlertTest {

    private val dispatcher = StandardTestDispatcher()

    @Before
    fun setUp() = Dispatchers.setMain(dispatcher)

    @After
    fun tearDown() = Dispatchers.resetMain()

    private val triangle = listOf(ZonePoint(0.2f, 0.5f), ZonePoint(0.6f, 0.5f), ZonePoint(0.6f, 0.9f))

    private val night = ZoneSchedule(LocalTime.of(22, 0), LocalTime.of(7, 0))

    private val zone = Zone(
        id = "z1", agentId = "agent-1", cameraId = "camera-1", name = "Дверь", polygon = triangle,
        referenceFrameId = "frame-1", referenceMediaId = "media-ref", state = ZoneState.BOUND, version = 3,
        revision = 5, rules = listOf(ZoneRule(id = "r1")),
    )

    private class FakeZones(var list: List<Zone>) : ZonesRepository {
        val switches = mutableListOf<Pair<Int, Boolean>>()
        val patches = mutableListOf<Pair<Int, ZonePatch>>()
        val created = mutableListOf<ZoneDraft>()
        var frameRequests = 0
        val latestRequests = mutableListOf<Boolean>()
        var failWith: AppError? = null
        var failNewRules = false
        var loseDisableResponse = false
        var expireNextPatch = false
        var latestFrame = CurrentFrame("frame-2", "media-2", null, 640, 480)

        override suspend fun currentFrame(agentId: String, cameraId: String, latest: Boolean): CurrentFrame {
            frameRequests++
            latestRequests += latest
            return latestFrame
        }

        override suspend fun zones(agentId: String, cameraId: String) = list

        override suspend fun create(agentId: String, cameraId: String, draft: ZoneDraft): Zone {
            created += draft
            return list.first()
        }

        override suspend fun setMonitoring(zone: Zone, enabled: Boolean, rules: List<ZoneRule>): Zone {
            failWith?.let { throw it }
            switches += zone.revision to enabled
            if (zone.revision != list.single().revision) throw AppError.ZoneConflict
            if (enabled && failNewRules && rules != zone.rules) throw AppError.Network
            val saved = zone.copy(enabled = enabled, rules = rules, revision = zone.revision + 1)
            list = listOf(saved)
            if (!enabled && loseDisableResponse) throw AppError.Network
            return saved
        }

        override suspend fun patch(agentId: String, cameraId: String, zoneId: String, revision: Int, patch: ZonePatch): Zone {
            failWith?.let { throw it }
            patches += revision to patch
            if (expireNextPatch) {
                expireNextPatch = false
                throw AppError.ZoneFrameOutdated
            }
            val zone = list.single { it.id == zoneId }
            return zone.copy(
                name = patch.name ?: zone.name,
                rules = patch.rules ?: zone.rules,
                revision = zone.revision + 1,
            ).also { updated -> list = list.map { if (it.id == zoneId) updated else it } }
        }

        override suspend fun delete(agentId: String, cameraId: String, zoneId: String) = Unit
        override suspend fun startBinding(agentId: String, cameraId: String, zoneId: String, version: Int): ZoneBindingSession =
            error("not used")
        override suspend fun binding(agentId: String, cameraId: String, zoneId: String, sessionId: String): ZoneBindingSession =
            error("not used")
        override suspend fun cancelBinding(agentId: String, cameraId: String, zoneId: String, sessionId: String) = Unit
    }

    private val agents = object : AgentsRepository {
        override suspend fun agents() = listOf(Agent("agent-1", "Гостиная", "camera-1", online = true))
    }

    private val events = object : EventsRepository {
        override suspend fun events(agentId: String?): List<FallEvent> = emptyList()
        override suspend fun media(mediaId: String, onProgress: (Long, Long?) -> Unit) = MediaPayload.Image(ByteArray(0))
    }

    private val zones = FakeZones(listOf(zone))

    private val recovery = FakeZoneRuleRecoveryStore()

    private fun viewModel() = ZonesViewModel(agents, zones, events, recovery)

    @Test
    fun `выключение использует ревизию зоны`() = runTest(dispatcher) {
        val vm = viewModel()
        advanceUntilIdle()

        vm.setZoneEnabled("z1", false)
        assertFalse("переключатель меняется сразу", vm.state.value.zones.single().enabled)
        assertTrue(vm.state.value.switchingZoneIds.contains("z1"))
        advanceUntilIdle()

        assertEquals(listOf(5 to false), zones.switches)
        assertTrue(vm.state.value.switchingZoneIds.isEmpty())
        assertEquals(6, vm.state.value.zones.single().revision)
    }

    @Test
    fun `непроверенную зону включить и выключить нельзя`() = runTest(dispatcher) {
        zones.list = listOf(zone.copy(state = ZoneState.DRAFT))
        val vm = viewModel()
        advanceUntilIdle()

        vm.setZoneEnabled("z1", false)
        advanceUntilIdle()

        assertTrue(zones.patches.isEmpty())
        assertFalse(vm.state.value.zones.single().active)
    }

    @Test
    fun `если сервер не сохранил переключатель, он возвращается назад`() = runTest(dispatcher) {
        val vm = viewModel()
        advanceUntilIdle()
        zones.failWith = AppError.ZoneConflict

        vm.setZoneEnabled("z1", false)
        advanceUntilIdle()

        assertTrue(vm.state.value.zones.single().enabled)
        assertEquals(R.string.error_zone_conflict, vm.state.value.errorRes)
    }

    @Test
    fun `тревога из списка меняет первое правило и сохраняет его идентификатор`() = runTest(dispatcher) {
        zones.list = listOf(zone.copy(rules = listOf(ZoneRule(id = "r1"), ZoneRule(id = "r2", trigger = ZoneTrigger.EXIT))))
        val vm = viewModel()
        advanceUntilIdle()

        vm.openAlert("z1")
        assertFalse("по умолчанию — всегда", vm.state.value.alertEditor!!.scheduled)
        vm.setAlertTrigger(ZoneTrigger.EXIT)
        vm.setAlertScheduled(true)
        vm.setAlertFrom(LocalTime.of(22, 0))
        vm.setAlertTo(LocalTime.of(7, 0))
        vm.saveAlert()
        advanceUntilIdle()

        val expected = listOf(ZoneRule("r1", ZoneTrigger.EXIT, night), ZoneRule(id = "r2", trigger = ZoneTrigger.EXIT))
        assertEquals(listOf(5 to false, 6 to true), zones.switches)
        assertNull(vm.state.value.alertEditor)
        assertEquals(expected, vm.state.value.zones.single().rules)
    }

    @Test
    fun `пустой промежуток не сохраняется, «всегда» уходит без промежутка`() = runTest(dispatcher) {
        val vm = viewModel()
        advanceUntilIdle()

        vm.openAlert("z1")
        vm.setAlertScheduled(true)
        vm.setAlertFrom(LocalTime.of(9, 0))
        vm.setAlertTo(LocalTime.of(9, 0))
        vm.saveAlert()
        advanceUntilIdle()
        assertNotNull(vm.state.value.alertEditor?.problemRes)
        assertTrue(zones.patches.isEmpty())

        vm.setAlertScheduled(false)
        vm.saveAlert()
        advanceUntilIdle()
        assertNull(zones.list.single().rule.schedule)
    }

    @Test
    fun `если новые правила не применились, наблюдение возвращается с прежними`() = runTest(dispatcher) {
        val vm = viewModel()
        advanceUntilIdle()
        zones.failNewRules = true
        vm.openAlert("z1")
        vm.setAlertTrigger(ZoneTrigger.EXIT)
        vm.saveAlert()
        advanceUntilIdle()

        assertEquals(listOf(5 to false, 6 to true, 6 to true), zones.switches)
        assertTrue(vm.state.value.zones.single().enabled)
        assertEquals(zone.rules, zones.list.single().rules)
        assertNotNull(vm.state.value.alertEditor?.errorRes)
        assertNull(recovery.read(EventHistoryKey.Demo, zone))
    }

    @Test
    fun `после перезапуска подтверждённая пауза восстанавливается с прежними правилами`() = runTest(dispatcher) {
        zones.list = listOf(zone.copy(enabled = false, revision = 6))
        recovery.save(EventHistoryKey.Demo, zone, ZoneMonitoringRecovery(3, 6, disableConfirmed = true))

        val restarted = viewModel()
        advanceUntilIdle()

        assertEquals(listOf(6 to true), zones.switches)
        assertTrue(restarted.state.value.zones.single().enabled)
        assertEquals(zone.rules, zones.list.single().rules)
        assertNull(recovery.read(EventHistoryKey.Demo, zone))
    }

    @Test
    fun `после потерянного ответа на выключение восстановление требует переключателя`() = runTest(dispatcher) {
        val vm = viewModel()
        advanceUntilIdle()
        zones.loseDisableResponse = true
        vm.openAlert("z1")
        vm.setAlertTrigger(ZoneTrigger.EXIT)
        vm.saveAlert()
        advanceUntilIdle()

        val restarted = viewModel()
        advanceUntilIdle()
        assertEquals(listOf(5 to false), zones.switches)
        assertEquals(setOf("z1"), restarted.state.value.interruptedZoneIds)

        restarted.setZoneEnabled("z1", true)
        advanceUntilIdle()
        assertEquals(listOf(5 to false, 6 to true), zones.switches)
        assertEquals(zone.rules, zones.list.single().rules)
        assertTrue(restarted.state.value.interruptedZoneIds.isEmpty())
    }

    @Test
    fun `новая серверная ревизия не восстанавливается автоматически`() = runTest(dispatcher) {
        zones.list = listOf(zone.copy(enabled = false, revision = 7))
        recovery.save(EventHistoryKey.Demo, zone, ZoneMonitoringRecovery(3, 6, disableConfirmed = true))

        val restarted = viewModel()
        advanceUntilIdle()

        assertTrue(zones.switches.isEmpty())
        assertFalse(restarted.state.value.zones.single().enabled)
        assertTrue(restarted.state.value.interruptedZoneIds.isEmpty())
    }

    @Test
    fun `новая зона уходит вместе с условием тревоги`() = runTest(dispatcher) {
        val vm = viewModel()
        advanceUntilIdle()
        vm.startNew()
        advanceUntilIdle()
        triangle.forEach(vm::addPoint)
        vm.setName("Окно")
        vm.openDraftAlert()
        vm.setAlertTrigger(ZoneTrigger.EXIT)
        vm.setAlertScheduled(true)
        vm.saveAlert()
        assertEquals("до сохранения зоны на сервер ничего не ушло", 0, zones.created.size + zones.patches.size)
        vm.save()
        advanceUntilIdle()

        assertEquals(listOf(true), zones.latestRequests)
        val draft = zones.created.single()
        assertEquals(listOf(ZoneRule(trigger = ZoneTrigger.EXIT, schedule = ZoneSchedule.DEFAULT_NIGHT)), draft.rules)
        assertEquals("frame-2", draft.referenceFrameId)
    }

    @Test
    fun `правка имени без нового контура не требует кадра и не сбрасывает проверку`() = runTest(dispatcher) {
        val vm = viewModel()
        advanceUntilIdle()

        vm.edit("z1")
        advanceUntilIdle()
        vm.setName("Входная дверь")
        vm.save()
        advanceUntilIdle()

        assertEquals(0, zones.frameRequests)
        assertEquals(listOf(5 to ZonePatch(name = "Входная дверь")), zones.patches)
        assertNull(vm.state.value.edited)
    }

    @Test
    fun `контур с просроченного кадра надо нарисовать заново`() = runTest(dispatcher) {
        val vm = viewModel()
        advanceUntilIdle()

        vm.edit("z1")
        advanceUntilIdle()
        vm.movePoint(0, ZonePoint(0.1f, 0.4f))
        zones.expireNextPatch = true
        vm.save()
        advanceUntilIdle()

        assertEquals("frame-1", zones.patches.single().second.redraw?.referenceFrameId)
        assertEquals(1, zones.frameRequests)
        assertEquals("frame-2", vm.state.value.frameId)
        assertEquals(R.string.zone_redraw_on_new_frame, vm.state.value.errorRes)
        assertTrue(vm.state.value.edited!!.points.isEmpty())

        vm.save()
        advanceUntilIdle()
        assertEquals(1, zones.patches.size)

        triangle.forEach(vm::addPoint)
        vm.save()
        advanceUntilIdle()
        val patch = zones.patches.last().second
        assertEquals(2, zones.patches.size)
        assertEquals("frame-2", patch.redraw?.referenceFrameId)
        assertEquals(1, zones.frameRequests)
        assertNull(patch.name)
        assertNull(patch.rules)
    }

    @Test
    fun `свежий вид показывает проекцию, а обновление не меняет разметку зоны`() = runTest(dispatcher) {
        val moved = triangle.map { it.copy(x = it.x + 0.04f) }
        zones.latestFrame = zones.latestFrame.copy(zoneProjections = mapOf(zone.id to ZoneProjection(zone.version, moved)))
        val vm = viewModel()
        advanceUntilIdle()

        vm.fetchFrame()
        advanceUntilIdle()
        assertEquals(moved, vm.state.value.shownZones.single().polygon)
        assertEquals(triangle, vm.state.value.zones.single().polygon)

        vm.edit(zone.id)
        advanceUntilIdle()
        vm.fetchFrame()
        advanceUntilIdle()
        assertEquals(moved, vm.state.value.edited!!.points)

        vm.save()
        advanceUntilIdle()
        assertTrue(zones.patches.isEmpty())
    }

    @Test
    fun `после сброса контура можно начать заново на последнем кадре`() = runTest(dispatcher) {
        zones.latestFrame = zones.latestFrame.copy(
            zoneProjections = mapOf(zone.id to ZoneProjection(zone.version, triangle)),
        )
        val vm = viewModel()
        advanceUntilIdle()
        vm.edit(zone.id)
        advanceUntilIdle()
        vm.movePoint(0, ZonePoint(0.1f, 0.4f))

        vm.fetchFrame()
        advanceUntilIdle()
        assertEquals("frame-1", vm.state.value.frameId)
        assertEquals(R.string.zone_keep_drawing_frame, vm.state.value.errorRes)

        vm.clearPoints()
        vm.fetchFrame()
        advanceUntilIdle()
        assertEquals(listOf(false, true), zones.latestRequests)
        assertEquals("frame-2", vm.state.value.frameId)
        assertTrue(vm.state.value.edited!!.points.isEmpty())

        triangle.forEach(vm::addPoint)
        vm.save()
        advanceUntilIdle()
        assertEquals("frame-2", zones.patches.single().second.redraw?.referenceFrameId)
    }

    @Test
    fun `потерянная привязка скрывает контур и открывает чистый свежий кадр`() = runTest(dispatcher) {
        zones.list = listOf(zone.copy(viewStatus = ZoneViewStatus.REDRAW))
        zones.latestFrame = zones.latestFrame.copy(
            zoneProjections = emptyMap(), zoneViewStatuses = mapOf(zone.id to ZoneViewSnapshot(zone.version, ZoneViewStatus.REDRAW)),
        )
        val vm = viewModel()
        advanceUntilIdle()
        vm.fetchFrame()
        advanceUntilIdle()

        assertFalse(vm.state.value.zones.single().active)
        assertTrue(vm.state.value.shownZones.isEmpty())

        vm.edit(zone.id)
        advanceUntilIdle()
        assertEquals("frame-2", vm.state.value.frameId)
        assertEquals(listOf(false, true), zones.latestRequests)
        assertTrue(vm.state.value.edited!!.points.isEmpty())
        assertTrue(vm.state.value.edited!!.redrawn)

        triangle.forEach(vm::addPoint)
        vm.save()
        advanceUntilIdle()
        assertEquals("frame-2", zones.patches.single().second.redraw?.referenceFrameId)
    }

    @Test
    fun `временная пауза снимается после обновления состояния с сервера`() = runTest(dispatcher) {
        zones.list = listOf(zone.copy(viewStatus = ZoneViewStatus.UNAVAILABLE))
        val vm = viewModel()
        advanceUntilIdle()
        assertFalse(vm.state.value.zones.single().active)

        zones.list = listOf(zone)
        vm.refreshViewStatus()
        assertTrue(vm.state.value.zones.single().active)
    }

    @Test
    fun `без изменений сохранение ничего не отправляет`() = runTest(dispatcher) {
        val vm = viewModel()
        advanceUntilIdle()

        vm.edit("z1")
        advanceUntilIdle()
        vm.save()
        advanceUntilIdle()

        assertTrue(zones.patches.isEmpty())
        assertNull(vm.state.value.edited)
    }
}

internal class FakeZoneRuleRecoveryStore : ZoneRuleRecoveryStore {
    private val pending = mutableMapOf<Pair<EventHistoryKey, String>, ZoneMonitoringRecovery>()

    override suspend fun read(scope: EventHistoryKey, zone: Zone): ZoneMonitoringRecovery? =
        pending[scope to zone.id]

    override suspend fun save(scope: EventHistoryKey, zone: Zone, pending: ZoneMonitoringRecovery) {
        this.pending[scope to zone.id] = pending
    }

    override suspend fun remove(scope: EventHistoryKey, zone: Zone) {
        pending.remove(scope to zone.id)
    }
}
