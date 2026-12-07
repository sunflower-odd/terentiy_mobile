package ru.terentiy.mobile.ui.navigation

import android.content.ContextWrapper
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import retrofit2.Retrofit
import ru.terentiy.mobile.core.error.ErrorMapper
import ru.terentiy.mobile.core.network.AuthorizedCall
import ru.terentiy.mobile.data.local.SecureStorage
import ru.terentiy.mobile.data.local.SessionHolder
import ru.terentiy.mobile.data.remote.TerentiyApi
import ru.terentiy.mobile.data.repository.AuthRepository
import ru.terentiy.mobile.data.repository.EventsRepository
import ru.terentiy.mobile.data.repository.MobileEventDelivery
import ru.terentiy.mobile.data.repository.MobileEventInbox
import ru.terentiy.mobile.domain.EventHistoryKey
import ru.terentiy.mobile.domain.FallEvent
import ru.terentiy.mobile.domain.MediaPayload
import ru.terentiy.mobile.domain.Session
import ru.terentiy.mobile.domain.SessionState

@OptIn(ExperimentalCoroutinesApi::class)
class RootViewModelTest {
    @Test
    fun `сессия и опрос ждут восстановления адреса`() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        try {
            val serverRestored = CompletableDeferred<Unit>()
            val active = SessionState.Active("Ольга", "home")
            val auth = object : AuthRepository {
                override val sessionState = flowOf(active)
                override val serverUrl = flowOf("http://server.test/")
                override suspend fun restoreServerUrl() = serverRestored.await()
                override suspend fun checkServer(url: String) = error("not used")
                override suspend fun activate(serverUrl: String, installationCode: String, userName: String, pin: String) =
                    error("not used")
                override suspend fun login(pin: String) = error("not used")
                override suspend fun logout() = error("not used")
                override suspend fun forgetActivation() = error("not used")
            }
            val events = object : EventsRepository {
                override val historyKey = flowOf(EventHistoryKey("http://server.test/", "home"))
                override suspend fun events(agentId: String?): List<FallEvent> = error("not used")
                override suspend fun media(mediaId: String, onProgress: (Long, Long?) -> Unit): MediaPayload =
                    error("not used")
            }

            val vm = RootViewModel(auth, delivery(), events)
            var pollStarts = 0
            launch {
                vm.pollEvents {
                    pollStarts++
                    throw CancellationException("Останавливаем перед первым HTTP-запросом")
                }
            }

            runCurrent()
            assertNull(vm.sessionState.value)
            assertEquals(0, pollStarts)

            serverRestored.complete(Unit)
            runCurrent()
            assertEquals(active, vm.sessionState.value)
            assertEquals(1, pollStarts)
        } finally {
            Dispatchers.resetMain()
        }
    }

    private fun delivery(): MobileEventDelivery {
        val storage = object : SecureStorage {
            override fun session(): Session? = null
            override fun deviceId() = error("not used")
            override fun rotateDeviceId() = error("not used")
            override fun saveSession(session: Session) = error("not used")
            override fun clearSession() = error("not used")
        }
        val api = Retrofit.Builder().baseUrl("http://server.test/").build().create(TerentiyApi::class.java)
        return MobileEventDelivery(
            MobileEventInbox(ContextWrapper(null), Json),
            api,
            AuthorizedCall(ErrorMapper(Json), SessionHolder(storage)),
        )
    }
}
