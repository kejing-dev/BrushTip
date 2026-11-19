package io.embodit.brushtip.platform

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings

/**
 * `com.picovr.permission.SPATIAL_DATA` (profile D58; Vibe Lab review 2026-11-16: MR apps found no planes on the headset
 * without it). Plane detection (finding the desk, S02 / S03 / S04 / S19) only runs once it is granted. Checked on its own
 * (it is the only runtime permission this app asks for), requested before plane detection starts, re-checked on every
 * ON_RESUME so turning it on in the system settings brings the desk search back without restarting the app.
 */
object SpatialDataPermission {
    const val SPATIAL_DATA = "com.picovr.permission.SPATIAL_DATA"
    private const val REQUEST_CODE = 0x5D47

    /** Debug `perm deny|grant|real`: stands in for the system's answer (the emulator image does not define the permission). */
    @Volatile var debugOverride: Boolean? = null

    /**
     * True when granted, or when this system does not define the permission at all (older PICO OS images and the
     * emulator without it: nothing to ask for, plane detection works as before).
     */
    fun granted(context: Context?): Boolean {
        debugOverride?.let { return it }
        if (context == null) return true
        if (!defined(context)) return true
        return context.checkSelfPermission(SPATIAL_DATA) == PackageManager.PERMISSION_GRANTED
    }

    fun defined(context: Context): Boolean =
        runCatching { context.packageManager.getPermissionInfo(SPATIAL_DATA, 0); true }.getOrDefault(false)

    /** Shows the system prompt; the answer is read back on the next ON_RESUME ([granted]). */
    fun request(activity: Activity?): Boolean {
        if (activity == null) return false
        return runCatching { activity.requestPermissions(arrayOf(SPATIAL_DATA), REQUEST_CODE); true }
            .onFailure { BtLog.e("PERM request failed: $it", it) }
            .getOrDefault(false)
    }

    /** [去系统设置]: this app's permission page. */
    fun openSettings(context: Context?) {
        context ?: return
        runCatching {
            context.startActivity(
                Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            )
        }.onFailure { BtLog.e("PERM settings failed: $it", it) }
    }
}
