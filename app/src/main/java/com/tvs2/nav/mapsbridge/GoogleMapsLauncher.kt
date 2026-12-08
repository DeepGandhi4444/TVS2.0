package com.tvs2.nav.mapsbridge

import android.content.Context
import android.content.Intent
import android.net.Uri

/**
 * Launches turn-by-turn navigation directly in Google Maps (`com.google.android.apps.maps`)
 * once a shared WhatsApp / Google Maps location has been resolved to coordinates.
 */
object GoogleMapsLauncher {

    private const val GMAPS_PACKAGE = "com.google.android.apps.maps"

    fun isGoogleMapsInstalled(context: Context): Boolean =
        runCatching {
            context.packageManager.getPackageInfo(GMAPS_PACKAGE, 0)
            true
        }.getOrDefault(false)

    /**
     * Launches Google Maps directly into turn-by-turn navigation for [latitude],[longitude].
     * Returns `true` if Google Maps (or fallback navigation handler) started cleanly.
     */
    fun launchNavigation(context: Context, latitude: Double, longitude: Double): Boolean {
        val navUri = Uri.parse("google.navigation:q=$latitude,$longitude&mode=d")
        val directIntent = Intent(Intent.ACTION_VIEW, navUri).apply {
            setPackage(GMAPS_PACKAGE)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        val started = runCatching {
            context.startActivity(directIntent)
            true
        }.getOrDefault(false)
        if (started) return true

        val genericGeoIntent = Intent(
            Intent.ACTION_VIEW,
            Uri.parse("geo:$latitude,$longitude?q=$latitude,$longitude"),
        ).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return runCatching {
            context.startActivity(genericGeoIntent)
            true
        }.getOrDefault(false)
    }

    /**
     * Opens Google Maps for browsing/pinning a location so the user can Share it back to tvs2.0.
     */
    fun openMapForBrowse(context: Context, latitude: Double? = null, longitude: Double? = null): Boolean {
        val uri = if (latitude != null && longitude != null) {
            Uri.parse("geo:$latitude,$longitude?z=16")
        } else {
            Uri.parse("geo:0,0?q=")
        }
        val mapsIntent = Intent(Intent.ACTION_VIEW, uri).apply {
            setPackage(GMAPS_PACKAGE)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        if (runCatching { context.startActivity(mapsIntent); true }.getOrDefault(false)) {
            return true
        }
        val genericIntent = Intent(Intent.ACTION_VIEW, uri).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return runCatching { context.startActivity(genericIntent); true }.getOrDefault(false)
    }
}
