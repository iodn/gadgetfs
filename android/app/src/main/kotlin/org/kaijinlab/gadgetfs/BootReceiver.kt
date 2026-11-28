package org.kaijinlab.gadgetfs

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import org.json.JSONObject
import java.util.Locale

/**
 * Boot-time gadget automation receiver.
 *
 * Reads the boot profile JSON from SharedPreferences and recreates the gadget
 * on device boot. Only fires if the user explicitly enabled "Activate at boot"
 * in the profile settings.
 *
 * Safety: After 3 consecutive failures, boot automation is disabled to prevent
 * boot loops. The counter resets when the user opens the app and re-saves the
 * boot profile.
 */
class BootReceiver : BroadcastReceiver() {

    companion object {
        private const val TAG = "GadgetFS-Boot"
        private const val MAX_BOOT_ATTEMPTS = 3
        private const val PREFS_NAME = "gadgetfs_prefs"
        private const val KEY_BOOT_PROFILE_JSON = "boot_profile_json"
        private const val KEY_BOOT_ATTEMPT_COUNT = "boot_attempt_count"
    }

    override fun onReceive(context: Context, intent: Intent) {
        if (Intent.ACTION_BOOT_COMPLETED != intent.action) return

        Log.i(TAG, "Boot completed – checking for boot profile")

        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val bootJson = prefs.getString(KEY_BOOT_PROFILE_JSON, null)

        if (bootJson.isNullOrBlank()) {
            Log.i(TAG, "No boot profile configured – nothing to do")
            return
        }

        val attemptCount = prefs.getInt(KEY_BOOT_ATTEMPT_COUNT, 0)
        if (attemptCount >= MAX_BOOT_ATTEMPTS) {
            Log.w(TAG, "Boot automation disabled after $MAX_BOOT_ATTEMPTS failed attempts. " +
                "Open GadgetFS to re-enable.")
            return
        }

        val pendingResult = goAsync()
        Thread {
          try {
            val profile = JSONObject(bootJson)
            if (!profile.optBoolean("activateAtBoot", false)) return@Thread
            val parsed = parseBootProfile(profile)
            val session = UsbSession.create(context.applicationContext, RootShell(LogBus()))
            // Retire previous-boot metadata before taking the current Android baseline.
            session.disable()
            val (record, endpoints) = session.enable(parsed)
            Prefs(context).setActive(record.profileId, record.role, record.gadget, endpoints.keyboard, endpoints.mouse)
            prefs.edit().putInt(KEY_BOOT_ATTEMPT_COUNT, 0).apply()
            Log.i(TAG, "Boot gadget verified: ${record.gadget}")
          } catch (t: Throwable) {
            val newCount = attemptCount + 1
            prefs.edit().putInt(KEY_BOOT_ATTEMPT_COUNT, newCount).apply()
            Log.e(TAG, "Boot profile parse/exec error (attempt $newCount/$MAX_BOOT_ATTEMPTS): ${t.message}")
          } finally {
            pendingResult.finish()
          }
        }.start()
    }

    private fun parseBootProfile(json: JSONObject): Configfs.ParsedProfile {
        val id = json.optString("id", "boot")
        val name = json.optString("name", "Boot Profile")
        val roleType = json.optString("roleType", "mouse")
        val manufacturer = json.optString("manufacturer", "KaijinLab")
        val product = json.optString("product", "GadgetFS")
        val serialNumber = json.optString("serialNumber", "boot")
        val vendorId = parseId(json.optString("vendorId", "0x1d6b"), 0x1d6b)
        val productId = parseId(json.optString("productId", "0x0104"), 0x0104)
        val maxPowerMa = json.optInt("maxPowerMa", 250).coerceIn(2, 500)

        val (devClass, devSubClass, devProtocol) = when (roleType.lowercase(Locale.US)) {
            "serial", "uvc" -> Triple(0xEF, 0x02, 0x01)
            else -> Triple(0, 0, 0)
        }

        return Configfs.ParsedProfile(
            id = id,
            name = name,
            roleType = roleType,
            manufacturer = manufacturer,
            product = product,
            serialNumber = serialNumber,
            vendorId = vendorId,
            productId = productId,
            maxPowerMa = maxPowerMa,
            bDeviceClass = devClass,
            bDeviceSubClass = devSubClass,
            bDeviceProtocol = devProtocol,
        )
    }

    private fun parseId(raw: String, fallback: Int): Int {
        val trimmed = raw.trim()
        return try {
            if (trimmed.startsWith("0x", ignoreCase = true)) {
                trimmed.substring(2).toInt(16)
            } else {
                trimmed.toInt()
            }
        } catch (_: Throwable) {
            fallback
        }
    }

}
