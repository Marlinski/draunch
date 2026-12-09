package org.marlinski.draunch

import android.app.Notification
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import kotlinx.coroutines.flow.MutableStateFlow

/** Counts what's waiting in the shade, and lets Arc see media sessions (Spotify & co). */
class NotificationService : NotificationListenerService() {
    companion object {
        val unread = MutableStateFlow(0)
        val connected = MutableStateFlow(false)
    }

    override fun onListenerConnected() {
        connected.value = true
        update()
    }

    override fun onListenerDisconnected() {
        connected.value = false
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) = update()
    override fun onNotificationRemoved(sbn: StatusBarNotification?) = update()

    private fun update() {
        unread.value = try {
            activeNotifications.count {
                it.isClearable && !it.isOngoing && it.packageName != packageName &&
                    (it.notification.flags and Notification.FLAG_GROUP_SUMMARY) == 0
            }
        } catch (_: Exception) {
            0
        }
    }
}
