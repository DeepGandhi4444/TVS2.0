package com.tvs2.nav.navigation

/**
 * Canonical turn/maneuver categories shared by Google Maps notification parsing
 * and the standalone OSRM turn-by-turn engine.
 */
enum class NavManeuver {
    STRAIGHT,
    TURN_LEFT,
    TURN_RIGHT,
    SLIGHT_LEFT,
    SLIGHT_RIGHT,
    SHARP_LEFT,
    SHARP_RIGHT,
    KEEP_LEFT,
    KEEP_RIGHT,
    KEEP_MIDDLE,
    RAMP_LEFT,
    RAMP_RIGHT,
    MERGE_LEFT,
    MERGE_RIGHT,
    U_TURN_LEFT,
    U_TURN_RIGHT,
    ROUNDABOUT_ENTER,
    ROUNDABOUT_EXIT_1,
    ROUNDABOUT_EXIT_2,
    ROUNDABOUT_EXIT_3,
    ROUNDABOUT_EXIT_4,
    ROUNDABOUT_EXIT_5,
    ROUNDABOUT_EXIT_6,
    ROUNDABOUT_EXIT_7,
    ROUNDABOUT_CLOCKWISE,
    ROUNDABOUT_COUNTERCLOCKWISE,
    DEPART,
    ARRIVE,
    REROUTING,
}

enum class ClusterProfile(val label: String) {
    AUTO("Auto (Detect from Cluster)"),
    NEW_TFT_OR_LCD("New TFT / LCD (U725)"),
    LEGACY_MMIV2("Legacy TFT (MMIv2)"),
}

/**
 * Maps canonical [NavManeuver]s to exact Raider BLE cluster pictogram bytes
 * verified from `com.tvsm.connect` (`getPictogramForU725`, `getMMIv2PictogramIdsForCluster`,
 * and `ManeuverUtils`).
 */
object PictogramMapper {

    fun toClusterByte(maneuver: NavManeuver, useNewOrLcdMapping: Boolean): Byte {
        return if (useNewOrLcdMapping) {
            toU725Byte(maneuver)
        } else {
            toLegacyMmiV2Byte(maneuver)
        }
    }

    /**
     * Byte table for Raider LCD (`vehicleModel == 0xE3`) and Raider clusters with
     * `primarySoftwareVersion > 3` (`getPictogramForU725` / `ic_picto_*`).
     */
    fun toU725Byte(maneuver: NavManeuver): Byte = when (maneuver) {
        NavManeuver.TURN_LEFT -> 0x00.toByte()
        NavManeuver.SHARP_LEFT -> 0x01.toByte()
        NavManeuver.SLIGHT_LEFT -> 0x02.toByte()
        NavManeuver.KEEP_LEFT -> 0x07.toByte()
        NavManeuver.RAMP_LEFT, NavManeuver.MERGE_LEFT -> 0x08.toByte()
        NavManeuver.U_TURN_LEFT -> 0x09.toByte()
        NavManeuver.TURN_RIGHT -> 0x0A.toByte()
        NavManeuver.SHARP_RIGHT -> 0x0B.toByte()
        NavManeuver.SLIGHT_RIGHT -> 0x0C.toByte()
        NavManeuver.MERGE_RIGHT -> 0x0E.toByte()
        NavManeuver.KEEP_RIGHT -> 0x11.toByte()
        NavManeuver.RAMP_RIGHT -> 0x12.toByte()
        NavManeuver.U_TURN_RIGHT -> 0x13.toByte()
        NavManeuver.ARRIVE, NavManeuver.DEPART, NavManeuver.REROUTING -> 0x16.toByte()
        NavManeuver.ROUNDABOUT_EXIT_1 -> 0x1B.toByte()
        NavManeuver.ROUNDABOUT_EXIT_2 -> 0x1C.toByte()
        NavManeuver.ROUNDABOUT_EXIT_3 -> 0x1D.toByte()
        NavManeuver.ROUNDABOUT_EXIT_5 -> 0x1F.toByte()
        NavManeuver.ROUNDABOUT_EXIT_6 -> 0x20.toByte()
        NavManeuver.ROUNDABOUT_EXIT_7 -> 0x21.toByte()
        NavManeuver.ROUNDABOUT_ENTER, NavManeuver.ROUNDABOUT_EXIT_4 -> 0x30.toByte()
        NavManeuver.KEEP_MIDDLE -> 0x31.toByte()
        NavManeuver.STRAIGHT -> 0x39.toByte()
        NavManeuver.ROUNDABOUT_CLOCKWISE -> 0x3E.toByte()
        NavManeuver.ROUNDABOUT_COUNTERCLOCKWISE -> 0x3F.toByte()
    }

    /**
     * Byte table for pre-v3 TFT clusters (`getMMIv2PictogramIdsForCluster`).
     */
    fun toLegacyMmiV2Byte(maneuver: NavManeuver): Byte = when (maneuver) {
        NavManeuver.ARRIVE -> 0x01.toByte()
        NavManeuver.STRAIGHT, NavManeuver.REROUTING -> 0x02.toByte()
        NavManeuver.DEPART -> 0x03.toByte()
        NavManeuver.KEEP_LEFT, NavManeuver.RAMP_LEFT, NavManeuver.MERGE_LEFT -> 0x08.toByte()
        NavManeuver.TURN_LEFT -> 0x18.toByte()
        NavManeuver.U_TURN_LEFT -> 0x19.toByte()
        NavManeuver.KEEP_MIDDLE -> 0x02.toByte()
        NavManeuver.KEEP_RIGHT -> 0x02.toByte()
        NavManeuver.RAMP_RIGHT -> 0x05.toByte()
        NavManeuver.MERGE_RIGHT -> 0x05.toByte()
        NavManeuver.TURN_RIGHT -> 0x49.toByte()
        NavManeuver.U_TURN_RIGHT, NavManeuver.SLIGHT_LEFT -> 0x4A.toByte()
        NavManeuver.SHARP_LEFT, NavManeuver.SHARP_RIGHT -> 0x4B.toByte()
        NavManeuver.SLIGHT_RIGHT -> 0x31.toByte()
        NavManeuver.ROUNDABOUT_ENTER -> 0x08.toByte()
        NavManeuver.ROUNDABOUT_EXIT_1 -> 0x00.toByte()
        NavManeuver.ROUNDABOUT_EXIT_2 -> 0x03.toByte()
        NavManeuver.ROUNDABOUT_EXIT_3 -> 0x00.toByte()
        NavManeuver.ROUNDABOUT_EXIT_4 -> 0x11.toByte()
        NavManeuver.ROUNDABOUT_EXIT_5 -> 0x12.toByte()
        NavManeuver.ROUNDABOUT_EXIT_6 -> 0x13.toByte()
        NavManeuver.ROUNDABOUT_EXIT_7 -> 0x14.toByte()
        NavManeuver.ROUNDABOUT_CLOCKWISE -> 0x3E.toByte()
        NavManeuver.ROUNDABOUT_COUNTERCLOCKWISE -> 0x3F.toByte()
    }

    /**
     * Shortens verbose navigation phrases (inspired by `BleNavigationViewModel.optimiseInstruction`)
     * and normalizes non-ASCII characters so direction strings fit crisply inside the 17-byte
     * Raider BLE instruction packet (`0x5B 0x4F`).
     */
    fun optimiseInstruction(raw: String): String {
        if (raw.isBlank()) return "Continue"
        var text = raw.trim()
            .replace("\u2022", " ")
            .replace("·", " ")
            .replace(Regex("""\s+"""), " ")

        val replacements = listOf(
            "SLIGHTLY LEFT" to "Slight Left",
            "SLIGHTLY RIGHT" to "Slight Right",
            "SHARP LEFT" to "Sharp Left",
            "SHARP RIGHT" to "Sharp Right",
            "TURN LEFT ONTO" to "Left:",
            "TURN LEFT ON" to "Left:",
            "TURN RIGHT ONTO" to "Right:",
            "TURN RIGHT ON" to "Right:",
            "KEEP LEFT TO TAKE" to "Keep L:",
            "KEEP RIGHT TO TAKE" to "Keep R:",
            "KEEP LEFT" to "Keep Left",
            "KEEP RIGHT" to "Keep Right",
            "CONTINUE ON" to "Straight",
            "HEAD NORTH" to "Head N",
            "HEAD SOUTH" to "Head S",
            "HEAD EAST" to "Head E",
            "HEAD WEST" to "Head W",
            "MAKE A U-TURN" to "U-Turn",
            "TAKE THE FLYOVER" to "Flyover",
            "TOWARDS " to "-> ",
        )
        val upper = text.uppercase()
        for ((needle, sub) in replacements) {
            val idx = upper.indexOf(needle)
            if (idx >= 0) {
                text = text.substring(0, idx) + sub + text.substring(idx + needle.length)
                break
            }
        }
        val ascii = text.map { ch -> if (ch.code in 32..126) ch else ' ' }
            .joinToString("")
            .replace(Regex("""\s+"""), " ")
            .trim()
        return ascii.ifEmpty { "Continue" }
    }
}
