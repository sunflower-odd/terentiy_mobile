package ru.terentiy.mobile.data.repository

import java.time.Duration
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import ru.terentiy.mobile.core.network.AuthorizedCall
import ru.terentiy.mobile.core.poll.Backoff
import ru.terentiy.mobile.data.remote.TerentiyApi
import ru.terentiy.mobile.domain.EventHistoryKey
import timber.log.Timber

@Singleton
class MobileEventDelivery @Inject constructor(
    private val inbox: MobileEventInbox,
    private val api: TerentiyApi,
    private val authorized: AuthorizedCall,
) {
    suspend fun poll(key: EventHistoryKey): Unit = withContext(Dispatchers.IO) {
        val backoff = Backoff(Duration.ofSeconds(5))
        while (true) {
            try {
                val items = authorized { api.mobileEvents().items }
                if (items.isNotEmpty()) inbox.save(key, items)
                inbox.notifyPending(key)
                for (event in items) authorized { api.acknowledgeEvent(event.eventId) }
                backoff.success()
                if (items.size == 100) continue
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                Timber.w(error, "Не удалось завершить доставку событий")
                backoff.failure()
            }
            delay(backoff.current.toMillis())
        }
    }
}
