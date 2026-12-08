package com.tvs2.nav.features

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.tvs2.nav.Tvs2Application

/**
 * Receives Android Geofence transition callbacks (ENTER / DWELL / EXIT) and notification "Mark Done"
 * actions for 500 m Location Reminders.
 */
class ReminderGeofenceReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent?) {
        val app = context.applicationContext as? Tvs2Application ?: return
        val action = intent?.action ?: return
        val container = app.container

        when (action) {
            ACTION_GEOFENCE_EVENT -> container.reminderEngine.onGeofenceEvent(intent)
            ACTION_MARK_REMINDER_DONE -> {
                val placeId = intent.getStringExtra(EXTRA_PLACE_ID) ?: return
                container.placesRepo.setReminderDone(placeId, true)
            }
        }
    }

    companion object {
        const val ACTION_GEOFENCE_EVENT = "com.tvs2.nav.ACTION_GEOFENCE_EVENT"
        const val ACTION_MARK_REMINDER_DONE = "com.tvs2.nav.ACTION_MARK_REMINDER_DONE"
        const val EXTRA_PLACE_ID = "extra_place_id"
    }
}
