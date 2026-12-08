package com.tvs2.nav.mapsbridge

import android.app.Notification
import android.content.ComponentName
import android.content.Context
import android.provider.Settings
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import com.tvs2.nav.Tvs2Application

/**
 * Subscribes to live Google Maps ongoing turn-by-turn notifications with millisecond latency.
 *
 * Parses [RemoteViews] text & arrow icon via [RemoteViewsExtractor] and forwards updates
 * directly to [NavigationBridgeCoordinator].
 */
class MapsNotificationListenerService : NotificationListenerService() {

    override fun onListenerConnected() {
        super.onListenerConnected()
        val app = application as? Tvs2Application
        runCatching {
            val active = activeNotifications.orEmpty()
            active.firstOrNull { it.packageName == GOOGLE_MAPS_PACKAGE }?.let { processMapsNotification(it) }
            active.filter { it.packageName != GOOGLE_MAPS_PACKAGE }.forEach {
                app?.container?.notificationRouter?.onNotificationPosted(it)
            }
            app?.container?.mediaBridge?.syncRegistration()
        }
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        if (sbn == null) return
        if (sbn.packageName == GOOGLE_MAPS_PACKAGE) {
            processMapsNotification(sbn)
        } else {
            val app = application as? Tvs2Application ?: return
            app.container.notificationRouter.onNotificationPosted(sbn)
        }
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification?) {
        if (sbn == null) return
        val app = application as? Tvs2Application ?: return
        if (sbn.packageName == GOOGLE_MAPS_PACKAGE) {
            val notif = sbn.notification
            val isOngoingNav = (notif.flags and Notification.FLAG_ONGOING_EVENT) != 0 ||
                notif.category.equals(Notification.CATEGORY_NAVIGATION, ignoreCase = true)
            if (isOngoingNav) {
                app.container.coordinator.onGoogleMapsNotificationEnded()
            }
        } else {
            app.container.notificationRouter.onNotificationRemoved(sbn)
        }
    }

    private fun processMapsNotification(sbn: StatusBarNotification) {
        val notification = sbn.notification ?: return
        val isOngoing = (notification.flags and Notification.FLAG_ONGOING_EVENT) != 0
        if (!isOngoing && !notification.category.equals(Notification.CATEGORY_NAVIGATION, ignoreCase = true)) {
            return
        }
        val app = application as? Tvs2Application ?: return
        val extracted = RemoteViewsExtractor.extract(applicationContext, notification) ?: return
        app.container.coordinator.onGoogleMapsNotification(extracted)
    }

    companion object {
        const val GOOGLE_MAPS_PACKAGE = "com.google.android.apps.maps"

        fun isEnabled(context: Context): Boolean {
            val enabled = Settings.Secure.getString(
                context.contentResolver,
                "enabled_notification_listeners",
            ).orEmpty()
            val expected = ComponentName(context, MapsNotificationListenerService::class.java).flattenToString()
            return enabled.split(":").any { it.equals(expected, ignoreCase = true) }
        }
    }
}
