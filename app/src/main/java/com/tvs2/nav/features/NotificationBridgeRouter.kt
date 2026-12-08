package com.tvs2.nav.features

import android.app.Notification
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.provider.Telephony
import android.service.notification.StatusBarNotification
import androidx.compose.runtime.Immutable
import com.tvs2.nav.Tvs2Application
import com.tvs2.nav.ble.BleConnectionState
import com.tvs2.nav.ble.RaiderBleManager
import com.tvs2.nav.ble.RaiderHandshakeProtocol
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

@Immutable
data class SocialNotificationSnapshot(
    val whatsappMessages: Int = 0,
    val whatsappChats: Int = 0,
    val facebookCount: Int = 0,
    val instagramCount: Int = 0,
    val smsCount: Int = 0,
    val lastAlertBanner: String = "",
)

/**
 * Aggregates app & SMS notifications from `NotificationListenerService` and [SmsAlertReceiver],
 * forwarding `0x5B 0x9C` social media counts, `0x5B 0x53` SMS alerts, and `0x5B 0x4C` banner text
 * to the TVS Raider cluster.
 */
class NotificationBridgeRouter(
    private val bleManager: RaiderBleManager,
    private val settingsRepo: TvsSettingsRepository,
    private val callBridgeManager: CallBridgeManager,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val activeWhatsAppKeys = LinkedHashMap<String, String>()
    private val activeFacebookKeys = LinkedHashSet<String>()
    private val activeInstagramKeys = LinkedHashSet<String>()
    private val activeSmsKeys = LinkedHashSet<String>()

    private val _snapshot = MutableStateFlow(SocialNotificationSnapshot())
    val snapshot: StateFlow<SocialNotificationSnapshot> = _snapshot.asStateFlow()

    fun onNotificationPosted(sbn: StatusBarNotification) {
        val pkg = sbn.packageName ?: return
        val notif = sbn.notification ?: return
        val extras = notif.extras ?: return
        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()?.trim().orEmpty()
        val text = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString()?.trim().orEmpty()

        // Relay incoming call metadata from dialer notifications when phone number is masked
        if (notif.category == Notification.CATEGORY_CALL &&
            (notif.flags and Notification.FLAG_ONGOING_EVENT) != 0
        ) {
            callBridgeManager.onIncomingCallFromNotification(title, text)
            return
        }

        val key = sbn.key ?: "$pkg:${sbn.id}"
        val settings = settingsRepo.settings.value
        val banner = buildBannerLabel(title, text)

        when {
            pkg == PKG_WHATSAPP || pkg == PKG_WHATSAPP_BUSINESS -> {
                if (!settings.whatsappSocialAlertsEnabled || sbn.isOngoing) return
                val senderKey = title.ifEmpty { key }
                activeWhatsAppKeys[key] = senderKey
                emitSocialUpdate(banner.ifEmpty { "WhatsApp" })
            }

            pkg == PKG_INSTAGRAM -> {
                if (!settings.whatsappSocialAlertsEnabled || sbn.isOngoing) return
                activeInstagramKeys.add(key)
                emitSocialUpdate(banner.ifEmpty { "Instagram" })
            }

            pkg == PKG_FACEBOOK || pkg == PKG_MESSENGER -> {
                if (!settings.whatsappSocialAlertsEnabled || sbn.isOngoing) return
                activeFacebookKeys.add(key)
                emitSocialUpdate(banner.ifEmpty { "Facebook" })
            }

            pkg == PKG_TELEGRAM -> {
                if (!settings.whatsappSocialAlertsEnabled || sbn.isOngoing) return
                val senderKey = title.ifEmpty { key }
                activeWhatsAppKeys[key] = senderKey
                emitSocialUpdate(banner.ifEmpty { "Telegram" })
            }

            pkg in SMS_PACKAGES -> {
                if (!settings.smsAlertsEnabled || sbn.isOngoing) return
                activeSmsKeys.add(key)
                val sender = title.ifEmpty { "SMS" }
                sendSmsAlert(sender, text)
            }
        }
    }

    fun onNotificationRemoved(sbn: StatusBarNotification) {
        val key = sbn.key ?: return
        var changed = false
        if (activeWhatsAppKeys.remove(key) != null) changed = true
        if (activeFacebookKeys.remove(key)) changed = true
        if (activeInstagramKeys.remove(key)) changed = true
        if (activeSmsKeys.remove(key)) changed = true
        if (changed) {
            updateSnapshotOnly("")
            if (settingsRepo.settings.value.whatsappSocialAlertsEnabled) {
                pushSocialBadgePacket()
            }
        }
    }

    fun onDirectSmsReceived(sender: String, body: String) {
        if (!settingsRepo.settings.value.smsAlertsEnabled) return
        activeSmsKeys.add("sms:${System.currentTimeMillis()}")
        sendSmsAlert(sender, body)
    }

    fun clearAllCounts() {
        activeWhatsAppKeys.clear()
        activeFacebookKeys.clear()
        activeInstagramKeys.clear()
        activeSmsKeys.clear()
        updateSnapshotOnly("")
        if (bleManager.connectionState.value == BleConnectionState.READY) {
            pushSocialBadgePacket()
        }
    }

    private fun emitSocialUpdate(banner: String) {
        updateSnapshotOnly(banner)
        if (settingsRepo.settings.value.doNotDisturbEnabled) return
        if (bleManager.connectionState.value != BleConnectionState.READY) return
        pushSocialBadgePacket()
        if (banner.isNotEmpty()) {
            scope.launch {
                val pkt = RaiderHandshakeProtocol.buildCustomTextBannerPacket(banner)
                bleManager.sendFeaturePacket(pkt, "TX 5B4C Alert($banner)")
            }
        }
    }

    private fun sendSmsAlert(sender: String, body: String) {
        val label = buildBannerLabel(sender, body).ifEmpty { "New SMS" }
        updateSnapshotOnly("SMS: $sender")
        if (settingsRepo.settings.value.doNotDisturbEnabled) return
        if (bleManager.connectionState.value != BleConnectionState.READY) return
        scope.launch {
            // BleEngine.processSMSData skips 0x5B 0x53 on BikeType.RAIDER and dispatches the
            // custom text banner (`0x5B 0x4C`) directly.
            val bannerPkt = RaiderHandshakeProtocol.buildCustomTextBannerPacket("SMS $label")
            bleManager.sendFeaturePacket(bannerPkt, "TX 5B4C SMSBanner($sender)")
        }
    }

    private fun pushSocialBadgePacket() {
        val snap = _snapshot.value
        scope.launch {
            val pkt = RaiderHandshakeProtocol.buildSocialMediaPacket(
                whatsappMessageCount = snap.whatsappMessages,
                whatsappChatCount = snap.whatsappChats,
                facebookCount = snap.facebookCount,
                instagramCount = snap.instagramCount,
            )
            bleManager.sendFeaturePacket(pkt, "TX 5B9C Social(${snap.whatsappMessages}/${snap.facebookCount}/${snap.instagramCount})")
        }
    }

    private fun updateSnapshotOnly(banner: String) {
        _snapshot.value = SocialNotificationSnapshot(
            whatsappMessages = activeWhatsAppKeys.size,
            whatsappChats = activeWhatsAppKeys.values.toSet().size,
            facebookCount = activeFacebookKeys.size,
            instagramCount = activeInstagramKeys.size,
            smsCount = activeSmsKeys.size,
            lastAlertBanner = banner.ifEmpty { _snapshot.value.lastAlertBanner },
        )
    }

    private fun buildBannerLabel(title: String, text: String): String = when {
        title.isNotEmpty() && text.isNotEmpty() -> "$title: $text"
        title.isNotEmpty() -> title
        else -> text
    }

    companion object {
        private const val PKG_WHATSAPP = "com.whatsapp"
        private const val PKG_WHATSAPP_BUSINESS = "com.whatsapp.w4b"
        private const val PKG_INSTAGRAM = "com.instagram.android"
        private const val PKG_FACEBOOK = "com.facebook.katana"
        private const val PKG_MESSENGER = "com.facebook.orca"
        private const val PKG_TELEGRAM = "org.telegram.messenger"
        private val SMS_PACKAGES = setOf(
            "com.google.android.apps.messaging",
            "com.android.mms",
            "com.samsung.android.messaging",
        )
    }
}

class SmsAlertReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Telephony.Sms.Intents.SMS_RECEIVED_ACTION) return
        val app = context.applicationContext as? Tvs2Application ?: return
        val messages = Telephony.Sms.Intents.getMessagesFromIntent(intent) ?: return
        val first = messages.firstOrNull() ?: return
        val sender = first.displayOriginatingAddress ?: "SMS"
        val body = messages.joinToString(" ") { it.displayMessageBody.orEmpty() }.trim()
        app.container.notificationRouter.onDirectSmsReceived(sender, body)
    }
}
