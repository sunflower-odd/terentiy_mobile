package ru.terentiy.mobile.data.repository

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.update
import ru.terentiy.mobile.domain.EventHistoryKey
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import ru.terentiy.mobile.MainActivity
import ru.terentiy.mobile.R
import ru.terentiy.mobile.data.remote.MobileEventDto
import ru.terentiy.mobile.data.remote.toInstantOrNull

@Singleton
class MobileEventInbox @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val json: Json,
) {
    private val changes = MutableStateFlow(0L)

    private val store = object : SQLiteOpenHelper(context, "mobile-events.db", null, 2) {
        override fun onCreate(db: SQLiteDatabase) {
            db.execSQL("""CREATE TABLE events (
                server TEXT NOT NULL, household TEXT NOT NULL, id TEXT NOT NULL, payload TEXT NOT NULL,
                notified INTEGER NOT NULL DEFAULT 0, PRIMARY KEY (server, household, id))""")
            db.execSQL("CREATE INDEX pending_by_installation ON events(server, household, notified)")
        }

        override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
            if (oldVersion < 2) {
                // В старых строках адреса сервера нет. Сохраняем их отдельно, без догадок об источнике.
                db.execSQL("ALTER TABLE events RENAME TO legacy_events")
                onCreate(db)
            }
        }
    }

    fun save(key: EventHistoryKey, items: List<MobileEventDto>) {
        val db = store.writableDatabase
        var inserted = false
        db.beginTransaction()
        try {
            for (event in items) {
                val values = ContentValues().apply {
                    put("server", key.server)
                    put("household", key.household)
                    put("id", event.eventId)
                    put("payload", json.encodeToString(MobileEventDto.serializer(), event))
                }
                if (db.insertWithOnConflict("events", null, values, SQLiteDatabase.CONFLICT_IGNORE) != -1L) {
                    inserted = true
                }
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        if (inserted) changes.update { it + 1 }
    }

    fun observe(key: EventHistoryKey) =
        if (key == EventHistoryKey.Demo) flowOf(emptyList()) else flow {
            var lastRow = 0L
            var events = emptyList<MobileEventDto>()
            changes.collect {
                val added = withContext(Dispatchers.IO) {
                    store.readableDatabase.rawQuery(
                        "SELECT rowid, payload FROM events WHERE server=? AND household=? AND rowid>? ORDER BY rowid",
                        arrayOf(key.server, key.household, lastRow.toString()),
                    ).use { rows ->
                        buildList {
                            while (rows.moveToNext()) {
                                lastRow = rows.getLong(0)
                                add(json.decodeFromString(MobileEventDto.serializer(), rows.getString(1)))
                            }
                        }
                    }
                }
                if (added.isNotEmpty() || events.isEmpty()) {
                    events = events + added
                    emit(events)
                }
            }
        }

    fun notifyPending(key: EventHistoryKey) {
        val manager = context.getSystemService(NotificationManager::class.java)
        if (!manager.areNotificationsEnabled()) return
        val channel = "monitoring"
        manager.createNotificationChannel(NotificationChannel(channel, context.getString(R.string.monitoring_channel), NotificationManager.IMPORTANCE_HIGH))
        if (manager.getNotificationChannel(channel).importance == NotificationManager.IMPORTANCE_NONE) return
        val db = store.writableDatabase
        val pending = db.rawQuery("SELECT payload FROM events WHERE server=? AND household=? AND notified=0 ORDER BY rowid LIMIT 100",
            arrayOf(key.server, key.household)).use { rows ->
            buildList { while (rows.moveToNext()) add(json.decodeFromString(MobileEventDto.serializer(), rows.getString(0))) }
        }
        for (event in pending) {
            val title = when (event.type) {
                "zone" -> if (event.trigger == "exit") R.string.notification_zone_exit else R.string.notification_zone_enter
                "detection_lost" -> R.string.notification_detection_lost
                "camera_shifted" -> R.string.notification_camera_shifted
                "camera_view_unavailable" -> R.string.notification_camera_view_unavailable
                "fall" -> R.string.event_fall
                else -> R.string.notification_camera_event
            }
            val intent = PendingIntent.getActivity(context, 0, Intent(context, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP), PendingIntent.FLAG_IMMUTABLE)
            val notification = Notification.Builder(context, channel)
                .setSmallIcon(android.R.drawable.ic_dialog_info).setContentTitle(context.getString(title))
                .setContentText(
                    when (event.type) {
                        "camera_shifted" -> context.getString(R.string.zone_camera_view_changed)
                        "camera_view_unavailable" -> context.getString(R.string.zone_camera_view_unavailable)
                        else -> event.zoneName ?: event.cameraId
                    }
                ).setContentIntent(intent)
                .setWhen(event.triggeredAt.toInstantOrNull()?.toEpochMilli() ?: 0L)
                .setOnlyAlertOnce(true).setAutoCancel(true).build()
            manager.notify("${key.storageKey}:${event.eventId}", 0, notification)
            db.update("events", ContentValues().apply { put("notified", 1) }, "server=? AND household=? AND id=?",
                arrayOf(key.server, key.household, event.eventId))
        }
    }
}
