package ru.terentiy.mobile.data

import android.Manifest
import android.app.NotificationManager
import android.os.Build
import android.os.SystemClock
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.util.UUID
import kotlinx.serialization.json.Json
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import ru.terentiy.mobile.data.remote.MobileEventDto
import ru.terentiy.mobile.data.repository.MobileEventInbox
import ru.terentiy.mobile.domain.EventHistoryKey
import kotlinx.coroutines.flow.first

@RunWith(AndroidJUnit4::class)
class MobileEventInboxTest {
    @Test
    fun redeliveryAfterRestartDoesNotRepostDismissedAlert() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        if (Build.VERSION.SDK_INT >= 33) {
            instrumentation.uiAutomation.grantRuntimePermission(context.packageName, Manifest.permission.POST_NOTIFICATIONS)
        }
        val manager = context.getSystemService(NotificationManager::class.java)
        val household = UUID.randomUUID().toString()
        val key = EventHistoryKey("https://home.example/", household)
        val otherKey = key.copy(server = "https://test.example/")
        val event = MobileEventDto(UUID.randomUUID().toString(), "zone", "a", "c", "2026-11-25T12:00:00Z",
            zoneName = "Дверь", trigger = "enter")
        val inbox = MobileEventInbox(context, Json)
        inbox.save(key, listOf(event, event))
        inbox.notifyPending(key)
        fun visible() = manager.activeNotifications.count { it.tag?.endsWith(event.eventId) == true }
        fun awaitCount(expected: Int) {
            val deadline = SystemClock.elapsedRealtime() + 3000
            while (visible() != expected && SystemClock.elapsedRealtime() < deadline) SystemClock.sleep(50)
            assertEquals(expected, visible())
        }
        awaitCount(1)
        manager.activeNotifications.single { it.tag?.endsWith(event.eventId) == true }.let { manager.cancel(it.tag, it.id) }
        awaitCount(0)
        val reopened = MobileEventInbox(context, Json)
        reopened.save(key, listOf(event))
        reopened.notifyPending(key)
        assertEquals(0, visible())
        assertEquals(listOf(event), runBlocking { reopened.observe(key).first() })
        assertEquals(emptyList<MobileEventDto>(), runBlocking { reopened.observe(otherKey).first() })
        context.openOrCreateDatabase("mobile-events.db", 0, null).use { db ->
            db.rawQuery("SELECT count(*), min(notified) FROM events WHERE household=?", arrayOf(household)).use {
                it.moveToFirst()
                assertEquals(1, it.getInt(0))
                assertEquals(1, it.getInt(1))
            }
        }
    }
}
