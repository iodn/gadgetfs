package org.kaijinlab.gadgetfs

import android.content.Context
import android.util.Log
import android.content.Intent
import android.os.Build
import android.os.Handler
import android.os.Looper
import androidx.core.content.ContextCompat
import io.flutter.plugin.common.EventChannel
import java.util.ArrayList
import java.util.LinkedHashMap
import java.util.Locale
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.min

class GadgetManager(
    private val context: Context,
    private val log: LogBus,
) {
    private val main = Handler(Looper.getMainLooper())
    private val root = RootShell(log)
    private val prefs = Prefs(context)
    private val usbSession = UsbSession.create(context, root)
    private var startupRecoveryChecked = false
    private val udcNameRegex = Regex("^[A-Za-z0-9._-]+$")

    // Batch descriptors exist only in timeout-bounded child shells.
    private val HID_KBD_FD = 3

    /**
     * Keyboard timing: we must hold a key "down" long enough that the host polling interval
     * will actually observe it. This is why we do down -> usleep -> up.
     */
    private val keyDownHoldUs: Int = 9000
    private val interKeyDelayUs: Int = 1500

    /**
     * Avoid building extremely large scripts. We chunk text typing into batches.
     * With a persistent su session, you can safely raise this somewhat, but keep it bounded.
     */
    private val maxTypedCharsPerBatch: Int = 60

    data class Status(
        val rootAvailable: Boolean,
        val supportAvailable: Boolean,
        val udcList: List<String>,
        val state: String,
        val activeProfileId: String?,
        val message: String?,
    ) {
        fun toMap(): Map<String, Any?> = mapOf(
            "rootAvailable" to rootAvailable,
            "supportAvailable" to supportAvailable,
            "udcList" to udcList,
            "state" to state,
            "activeProfileId" to activeProfileId,
            "message" to message,
        )
    }

    private val statusRef = AtomicReference(
        Status(
            rootAvailable = false,
            supportAvailable = false,
            udcList = emptyList(),
            state = "IDLE",
            activeProfileId = null,
            message = null,
        )
    )
    private val sinkRef = AtomicReference<EventChannel.EventSink?>(null)


    fun attachStatusSink(sink: EventChannel.EventSink) {
        sinkRef.set(sink)
        val snap = statusRef.get().toMap()
        main.post {
            try {
                sink.success(snap)
            } catch (_: Throwable) {
            }
        }
    }

    fun detachStatusSink() {
        sinkRef.set(null)
    }

    fun getStatusSnapshot(): Status {
        return refreshAndEmitStatus(restoreFromPrefs = false)
    }

    @Synchronized
    fun refreshAndEmitStatus(restoreFromPrefs: Boolean): Status {
        val current = statusRef.get()
        val rootOk = checkRoot()
        val configfsOk = rootOk && ensureConfigfsAvailable()
        val udcs = if (rootOk) listUdcs() else emptyList()
        val supportOk = rootOk && configfsOk && udcs.isNotEmpty()

        var state = current.state
        var activeId = current.activeProfileId
        var msg = current.message

        val recover = restoreFromPrefs || !startupRecoveryChecked
        if (rootOk) {
            startupRecoveryChecked = true
            try {
                if (recover && usbSession.pending) {
                    usbSession.disarm()
                    prefs.clearActive()
                    prefs.clearUsbSnapshot()
                    stopForeground()
                    state = "IDLE"
                    activeId = null
                    msg = "Session disarmed."
                } else if (state == "ACTIVE") {
                    val (record, endpoints) = usbSession.resume()
                    prefs.setActive(record.profileId, record.role, record.gadget, endpoints.keyboard, endpoints.mouse)
                } else if (usbSession.pending) {
                    state = "ERROR"
                    msg = msg ?: "USB recovery is pending. Disarm to retry."
                } else if (recover && !prefs.activeGadgetDir.isNullOrBlank()) {
                    val oldDir = prefs.activeGadgetDir!!
                    // Shared-gadget paths are only cached hints; the journal owns recovery.
                    val exists = oldDir.matches(Regex("gadgetfs_[A-Za-z0-9._-]+")) &&
                        root.exec("test -d /config/usb_gadget/" + oldDir +
                            " || test -d /sys/kernel/config/usb_gadget/" + oldDir, timeoutSec = 5).ok
                    check(!exists) { "An older USB session has no recovery journal. Restore Android USB before switching." }
                    prefs.clearActive()
                    prefs.clearUsbSnapshot()
                    state = "IDLE"
                    activeId = null
                }
            } catch (failure: Throwable) {
                state = "ERROR"
                msg = failure.message ?: "USB recovery could not be verified."
                log.logError("usb", msg)
            }
        }

        val next = Status(
            rootAvailable = rootOk,
            supportAvailable = supportOk,
            udcList = udcs,
            state = state,
            activeProfileId = activeId,
            message = msg,
        )
        statusRef.set(next)
        emit(next)
        return next
    }

    fun checkRoot(): Boolean = root.hasRoot()

    fun checkSupport(): Boolean {
        if (!checkRoot()) return false
        if (!ensureConfigfsAvailable()) return false
        return listUdcs().isNotEmpty()
    }

    fun listUdcs(): List<String> {
        val r = root.exec("ls -1 /sys/class/udc 2>/dev/null || true")
        val items = r.stdout
            .lineSequence()
            .map { it.trim().trim('\r') }
            .filter { it.isNotBlank() }
            .filter { udcNameRegex.matches(it) }
            .toList()
        if (items.isNotEmpty()) return items

        val p = root.exec("getprop sys.usb.controller 2>/dev/null || true")
        val lines = p.stdout
            .lineSequence()
            .map { it.trim().trim('\r') }
            .filter { it.isNotBlank() }
            .toList()

        val direct = lines.firstOrNull { udcNameRegex.matches(it) }
        if (!direct.isNullOrBlank()) return listOf(direct)

        val dumpLine = lines.firstOrNull { it.startsWith("[sys.usb.controller]") }
        if (!dumpLine.isNullOrBlank()) {
            val m = Regex("\\[sys\\.usb\\.controller\\]: \\[(.*)]").find(dumpLine)
            val v = m?.groupValues?.getOrNull(1)?.trim()
            if (!v.isNullOrBlank() && udcNameRegex.matches(v)) return listOf(v)
        }
        return emptyList()
    }

    @Synchronized
    fun activate(profileMap: Map<*, *>) {
        if (!startupRecoveryChecked) refreshAndEmitStatus(restoreFromPrefs = true)
        val profile = parseProfile(profileMap)
        if (!checkRoot() || !checkSupport()) {
            setError("Root or ConfigFS USB gadget support is unavailable.")
            return
        }
        try {
            if (usbSession.pending || prefs.activeGadgetDir != null) {
                deactivate()
                check(!usbSession.pending && prefs.activeGadgetDir == null) {
                    "Finish USB recovery before changing profiles."
                }
            }
            setState("ACTIVATING", profile.id, "Preparing USB session...")
            val (record, endpoints) = usbSession.arm(profile)
            prefs.setActive(profile.id, record.role, record.gadget, endpoints.keyboard, endpoints.mouse)
            startForeground("USB gadget active: " + profile.name)
            setState("ACTIVE", profile.id,
                if (record.shared) "Shared Android USB gadget; stock USB identity preserved." else null)
            log.log("usb", "Armed " + record.controller + " using " +
                (if (record.shared) "shared stock functions" else "a separate gadget"))
        } catch (failure: Throwable) {
            setError(failure.message ?: "USB setup failed.")
        }
    }

    @Synchronized
    fun deactivate() {
        val current = statusRef.get()
        setState("ACTIVATING", current.activeProfileId, "Disarming session...")
        try {
            val (record, endpoints) = usbSession.resume()
            prefs.setActive(record.profileId, record.role, record.gadget, endpoints.keyboard, endpoints.mouse)
            releaseAllKeysBestEffort()
        } catch (_: Throwable) {
            // Recovery must still run if the session no longer owns a usable HID endpoint.
        }
        try {
            check(usbSession.pending || prefs.activeGadgetDir == null) {
                "This older session has no recovery journal. Restore Android USB before switching."
            }
            usbSession.disarm()
            prefs.clearActive()
            prefs.clearUsbSnapshot()
            stopForeground()
            setState("IDLE", null, "Session disarmed.")
            log.log("usb", "Session disarmed and Android USB layout verified")
        } catch (failure: Throwable) {
            setError(failure.message ?: "USB recovery is pending. Disarm to retry.")
        }
    }

    @Synchronized
    fun panicStop() {
        // Only recover this app's session; never globally unbind Android or other apps.
        deactivate()
    }

    @Synchronized
    fun testMouseMove(dx: Int, dy: Int, wheel: Int, buttons: Int) {
        val current = statusRef.get()
        if (current.state != "ACTIVE") throw IllegalStateException("Gadget is not active")
        val roleType = prefs.activeRoleType ?: "mouse"
        if (roleType.lowercase(Locale.US) !in setOf("mouse", "composite")) {
            throw IllegalStateException("Active role '$roleType' does not support mouse HID reports")
        }
        val path = prefs.activeMouseDev ?: throw IllegalStateException("Mouse HID device not available")

        val report = byteArrayOf(
            (buttons and 0xFF).toByte(),
            (dx.coerceIn(-127, 127) and 0xFF).toByte(),
            (dy.coerceIn(-127, 127) and 0xFF).toByte(),
            (wheel.coerceIn(-127, 127) and 0xFF).toByte(),
        )

        writeMouseReport(path, report)
        log.log("test", "Mouse report to $path dx=$dx dy=$dy wheel=$wheel buttons=$buttons")
    }

    /**
     * Backward-compatible API called by Flutter for both:
     * - single key (ENTER, A, BACKSPACE, etc)
     * - typed text batches (e.g. "hello world")
     *
     * Rule:
     * - If keyLabel resolves to a known key -> send one tap.
     * - Else -> treat as text, type it (with chunking).
     */
    @Synchronized
    fun testKeyboardKey(keyLabel: String) {
        val current = statusRef.get()
        if (current.state != "ACTIVE") throw IllegalStateException("Gadget is not active")
        val roleType = prefs.activeRoleType ?: "keyboard"
        if (roleType.lowercase(Locale.US) !in setOf("keyboard", "composite")) {
            throw IllegalStateException("Active role '$roleType' does not support keyboard HID reports")
        }
        val path = prefs.activeKeyboardDev ?: throw IllegalStateException("Keyboard HID device not available")

        val trimmed = keyLabel.trimEnd('\r')
        if (trimmed.isEmpty()) return

        val code = HidSpec.keyCodeFor(trimmed)
        if (code != null) {
            // Single key tap
            writeKeyboardTap(path, mods = 0x00, key = code, downHoldUs = keyDownHoldUs)
            log.log("test", "Keyboard key=$trimmed code=0x${Integer.toHexString(code)}")
            return
        }

        // Otherwise treat as text (batch typing)
        typeText(path, trimmed)
        val preview = if (trimmed.length <= 18) trimmed else trimmed.take(18) + "…"
        log.log("test", "Keyboard text(len=${trimmed.length}) \"$preview\"")
    }

    @Synchronized
    fun testCtrlAltDel() {
        val current = statusRef.get()
        if (current.state != "ACTIVE") throw IllegalStateException("Gadget is not active")
        val roleType = prefs.activeRoleType ?: "keyboard"
        if (roleType.lowercase(Locale.US) !in setOf("keyboard", "composite")) {
            throw IllegalStateException("Active role '$roleType' does not support keyboard HID reports")
        }
        val path = prefs.activeKeyboardDev ?: throw IllegalStateException("Keyboard HID device not available")

        val mods = 0x01 or 0x04 // left-ctrl + left-alt
        val del = HidSpec.keyCodeFor("DELETE") ?: 0x4C
        writeKeyboardTap(path, mods = mods, key = del, downHoldUs = 12000)
        log.log("test", "Ctrl+Alt+Del sent")
    }

    fun addFunction(gadgetDir: String, functionType: String): Boolean {
        log.logError("usb", "Live USB function edits are disabled. Change the profile and re-arm.")
        return false
    }

    fun removeFunction(gadgetDir: String, functionName: String): Boolean {
        log.logError("usb", "Live USB function edits are disabled. Change the profile and re-arm.")
        return false
    }

    private fun parseProfile(map: Map<*, *>): Configfs.ParsedProfile {
        val id = (map["id"] ?: "").toString().ifBlank { throw IllegalArgumentException("Profile id missing") }
        val name = (map["name"] ?: "Profile").toString()
        val roleType = (map["roleType"] ?: "mouse").toString()
        val tunables = (map["tunables"] as? Map<*, *>)

        fun str(key: String, fallback: String): String {
            val v = (tunables?.get(key) ?: map[key])?.toString()
            return if (v.isNullOrBlank()) fallback else v
        }

        fun intHexOrDec(key: String, fallback: Int): Int {
            val raw = (tunables?.get(key) ?: map[key])?.toString()?.trim()
            if (raw.isNullOrBlank()) return fallback
            return try {
                if (raw.startsWith("0x", ignoreCase = true)) raw.substring(2).toInt(16) else raw.toInt()
            } catch (_: Throwable) {
                fallback
            }
        }

        val manufacturer = str("manufacturer", "KaijinLab")
        val product = str("product", "GadgetFS")
        val serial = str("serialNumber", "GadgetFS:${id.take(12)}")
        val vendorId = intHexOrDec("vendorId", 0x1d6b)
        val productId = intHexOrDec(
            "productId",
            when (roleType.lowercase(Locale.US)) {
                "keyboard" -> 0x0104
                "mouse" -> 0x0104
                else -> 0x0104
            }
        )
        val maxPower = intHexOrDec("maxPowerMa", 250)

        // Derive USB device class for roles that need non-zero values (IAD-based composite for serial/uvc)
        val (devClass, devSubClass, devProtocol) = when (roleType.lowercase(Locale.US)) {
            "serial", "uvc" -> Triple(0xEF, 0x02, 0x01)
            else -> Triple(0, 0, 0)
        }

        // Overridable from profile JSON if explicitly set
        val bDeviceClass = intHexOrDec("bDeviceClass", devClass)
        val bDeviceSubClass = intHexOrDec("bDeviceSubClass", devSubClass)
        val bDeviceProtocol = intHexOrDec("bDeviceProtocol", devProtocol)

        return Configfs.ParsedProfile(
            id = id,
            name = name,
            roleType = roleType,
            manufacturer = manufacturer,
            product = product,
            serialNumber = serial,
            vendorId = vendorId,
            productId = productId,
            maxPowerMa = maxPower,
            bDeviceClass = bDeviceClass,
            bDeviceSubClass = bDeviceSubClass,
            bDeviceProtocol = bDeviceProtocol,
        )
    }

    private fun keyboardReport(mods: Int, key: Int): ByteArray {
        return byteArrayOf(
            (mods and 0xFF).toByte(),
            0x00,
            (key and 0xFF).toByte(),
            0x00, 0x00, 0x00, 0x00, 0x00
        )
    }

    private fun releaseAllKeysBestEffort() {
        val path = prefs.activeKeyboardDev ?: return
        val up = keyboardReport(0x00, 0x00)
        try {
            writeKeyboardReportsWithDelays(
                path,
                reports = listOf(up, up, up),
                delaysUs = listOf(0, 0)
            )
            log.log("kbd", "Sent all-keys-up before teardown")
        } catch (t: Throwable) {
            log.logError("kbd", "Failed to send all-keys-up: ${t.message}")
        }
    }

    private fun writeKeyboardTap(path: String, mods: Int, key: Int, downHoldUs: Int) {
        val up = keyboardReport(0x00, 0x00)
        val down = keyboardReport(mods, key)
        // Sequence: up -> down -> (hold) -> up
        writeKeyboardReportsWithDelays(
            path,
            reports = listOf(up, down, up),
            delaysUs = listOf(interKeyDelayUs, downHoldUs)
        )
    }

    private fun typeText(path: String, text: String) {
        var idx = 0
        while (idx < text.length) {
            val end = min(text.length, idx + maxTypedCharsPerBatch)
            val chunk = text.substring(idx, end)
            typeTextChunk(path, chunk)
            idx = end
        }
    }

    private fun typeTextChunk(path: String, chunk: String) {
        val strokes = ArrayList<HidSpec.KeyStroke>(chunk.length)
        for (ch in chunk) {
            val s = HidSpec.strokeForChar(ch)
            if (s != null) {
                strokes.add(s)
            } else {
                val c = if (ch.code in 32..126) ch.toString() else "U+${ch.code.toString(16)}"
                log.log("kbd", "Skipping unsupported char: $c")
            }
        }
        if (strokes.isEmpty()) return

        val reports = ArrayList<ByteArray>(1 + strokes.size * 2)
        val delays = ArrayList<Int>(strokes.size * 2)

        // Start from "all keys up"
        reports.add(keyboardReport(0x00, 0x00))

        // Then for each keystroke: DOWN -> UP
        for (stroke in strokes) {
            reports.add(keyboardReport(stroke.mods, stroke.key))
            reports.add(keyboardReport(0x00, 0x00))
        }

        // Delay list is (reports.size - 1)
        for (i in 0 until (reports.size - 1)) {
            val isDownReport = (i % 2 == 1) // 1,3,5... are DOWN
            delays.add(if (isDownReport) keyDownHoldUs else interKeyDelayUs)
        }

        writeKeyboardReportsWithDelays(path, reports, delays)
    }

    /**
     * Writes multiple HID keyboard reports in a single root exec.
     * The bounded child process owns its descriptor so a stalled host cannot retain it.
     */
    private fun writeKeyboardReportsWithDelays(path: String, reports: List<ByteArray>, delaysUs: List<Int>) {
        if (reports.isEmpty()) return


        val usleepSnippet = """
          USLP=""
          if command -v toybox >/dev/null 2>&1 && toybox usleep 1 >/dev/null 2>&1; then
            USLP="toybox usleep"
          elif command -v usleep >/dev/null 2>&1; then
            USLP="usleep"
          elif command -v busybox >/dev/null 2>&1 && busybox usleep 1 >/dev/null 2>&1; then
            USLP="busybox usleep"
          fi
        """.trimIndent()

        fun toHexEsc(bytes: ByteArray): String {
            return bytes.joinToString(separator = "") { b ->
                val v = b.toInt() and 0xFF
                String.format(Locale.US, "\\%03o", v)
            }
        }

        val writes = StringBuilder()
        for (i in reports.indices) {
            val hex = toHexEsc(reports[i])
            writes.append("printf '").append(hex).append("' >&").append(HID_KBD_FD).append("\n")
            if (i != reports.lastIndex) {
                val d = delaysUs.getOrNull(i) ?: 0
                if (d > 0) {
                    writes.append(
                        """
                          if [ -n "${'$'}USLP" ]; then
                            ${'$'}USLP $d
                          else
                            sleep 0.01
                          fi
                        """.trimIndent()
                    ).append("\n")
                }
            }
        }

        val openLocal = "exec $HID_KBD_FD> \"${'$'}P\""
        val closeLocal = "exec $HID_KBD_FD>&-"

        val script = """
          set -e
          P=${shQuote(path)}
          test -c "${'$'}P"
          $usleepSnippet
          $openLocal

          $writes

          $closeLocal
        """.trimIndent()

        val r = root.exec("timeout 4 sh -c " + shQuote(script), timeoutSec = 6)
        if (!r.ok) {
          val detail = r.stderr.trim().ifEmpty { r.stdout.trim() }
          throw IllegalStateException(
            "Failed to write keyboard reports to $path (exit=${r.exitCode}). " +
              (detail.ifEmpty { "no stderr/stdout" })
          )
        }
    }

    /** Bound writes so disconnecting the host cannot stall disarm indefinitely. */
    private fun writeMouseReport(path: String, bytes: ByteArray) {
        val octal = bytes.joinToString("") { String.format(Locale.US, "\\%03o", it.toInt() and 0xff) }
        val command = "test -c " + shQuote(path) + " && printf '" + octal + "' > " + shQuote(path)
        val result = root.exec("timeout 2 sh -c " + shQuote(command), timeoutSec = 4)
        check(result.ok) { "HID report write failed or the USB host stopped reading." }
    }

    private fun shQuote(s: String): String = "'" + s.replace("'", "'\\''") + "'"

    /**
     * Returns true if configfs USB gadget is available.
     *
     * On many Android devices configfs is mounted at /config (not /sys/kernel/config).
     * Some ROMs do not mount configfs automatically; we try a best-effort mount.
     */
    private fun ensureConfigfsAvailable(): Boolean {
        val fast = root.exec("test -d /config/usb_gadget || test -d /sys/kernel/config/usb_gadget")
        if (fast.ok) return true

        val script = """
            if [ -d /config ] && [ ! -d /config/usb_gadget ]; then
              mount | grep -q " /config " || mount -t configfs none /config 2>/dev/null
            fi
            if [ -d /sys/kernel ] && [ ! -d /sys/kernel/config/usb_gadget ]; then
              mkdir -p /sys/kernel/config 2>/dev/null
              mount | grep -q " /sys/kernel/config " || mount -t configfs none /sys/kernel/config 2>/dev/null
            fi
            test -d /config/usb_gadget || test -d /sys/kernel/config/usb_gadget
        """.trimIndent()

        val mounted = root.exec(script, timeoutSec = 10)
        return mounted.ok
    }

    private fun startForeground(title: String) {
        val intent = Intent(context, GadgetForegroundService::class.java).apply {
            putExtra(GadgetForegroundService.EXTRA_TITLE, title)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            ContextCompat.startForegroundService(context, intent)
        } else {
            context.startService(intent)
        }
    }

    private fun stopForeground() {
        try {
            context.stopService(Intent(context, GadgetForegroundService::class.java))
        } catch (_: Throwable) {
        }
    }

    private fun setState(state: String, activeProfileId: String?, message: String?) {
        val current = statusRef.get()
        val next = current.copy(state = state, activeProfileId = activeProfileId, message = message)
        statusRef.set(next)
        emit(next)
    }

    private fun setError(message: String) {
        val current = statusRef.get()
        val next = current.copy(state = "ERROR", message = message)
        statusRef.set(next)
        emit(next)
        log.logError("gadget", message)
    }

    /* ---- Kernel config diagnostics (unchanged) ---- */

    private fun kernelVersionBase(unameR: String): String {
        val trimmed = unameR.trim()
        if (trimmed.isEmpty()) return "Unknown"
        val first = trimmed.split(Regex("[\\s\\-\\+]")).firstOrNull()?.trim()
        return first?.takeIf { it.isNotEmpty() } ?: trimmed
    }

    private fun readKernelUnameR(): String? {
        val r = root.exec("uname -r 2>/dev/null || true", timeoutSec = 5)
        val v = r.stdout.lineSequence().firstOrNull()?.trim()?.trim('\r')
        return v?.takeIf { it.isNotBlank() }
    }

    private fun readKernelConfigConfigfsLines(): String? {
        val script = """
            if [ -r /proc/config.gz ]; then
              ( toybox gzip -dc /proc/config.gz 2>/dev/null \
                || toybox gunzip -c /proc/config.gz 2>/dev/null \
                || gunzip -c /proc/config.gz 2>/dev/null \
                || busybox zcat /proc/config.gz 2>/dev/null \
                || zcat /proc/config.gz 2>/dev/null ) \
                | grep -i configfs \
                | sed 's/^# //; s/ is not set/=NOT_SET/' || true
              exit 0
            fi

            CFG="/boot/config-`uname -r 2>/dev/null`"
            if [ -r "${'$'}CFG" ]; then
              cat "${'$'}CFG" 2>/dev/null \
                | grep -i configfs \
                | sed 's/^# //; s/ is not set/=NOT_SET/' || true
              exit 0
            fi

            echo "__NO_KERNEL_CONFIG__"
        """.trimIndent()

        val r = root.exec(script, timeoutSec = 15)
        val out = r.stdout.trim()
        if (out.isEmpty()) return null
        if (out.contains("__NO_KERNEL_CONFIG__")) return null
        return out
    }

    private fun readKernelConfigFlags(keys: List<String>): Map<String, String> {
        val uniqueKeys = LinkedHashSet(keys)
        val out = LinkedHashMap<String, String>()
        for (k in uniqueKeys) out[k] = "Unknown"
        val raw = readKernelConfigConfigfsLines() ?: return out

        val parsed = HashMap<String, String>(512)
        for (line in raw.lineSequence()) {
            val l = line.trim()
            if (l.isEmpty()) continue
            val idx = l.indexOf('=')
            if (idx <= 0) continue
            val name = l.substring(0, idx).trim()
            val value = l.substring(idx + 1).trim()
            if (name.startsWith("CONFIG_")) parsed[name] = value
        }

        for (k in uniqueKeys) {
            val v = parsed[k] ?: continue
            out[k] = when (v.lowercase(Locale.US)) {
                "y" -> "Yes"
                "m" -> "Module"
                "not_set" -> "Not set"
                "n" -> "No"
                else -> v
            }
        }
        return out
    }

    private fun collectKernelConfigInfo(): Map<String, Any?> {
        val keys = listOf(
            "CONFIG_CONFIGFS_FS",
            "CONFIG_IIO_CONFIGFS",
            "CONFIG_PCI_ENDPOINT_CONFIGFS",
            "CONFIG_USB_CONFIGFS",
            "CONFIG_USB_CONFIGFS_ACM",
            "CONFIG_USB_CONFIGFS_ECM",
            "CONFIG_USB_CONFIGFS_ECM_SUBSET",
            "CONFIG_USB_CONFIGFS_EEM",
            "CONFIG_USB_CONFIGFS_F_ACC",
            "CONFIG_USB_CONFIGFS_F_AUDIO_SRC",
            "CONFIG_USB_CONFIGFS_F_CCID",
            "CONFIG_USB_CONFIGFS_F_CDEV",
            "CONFIG_USB_CONFIGFS_F_DIAG",
            "CONFIG_USB_CONFIGFS_F_EMS",
            "CONFIG_USB_CONFIGFS_F_FS",
            "CONFIG_USB_CONFIGFS_F_GSI",
            "CONFIG_USB_CONFIGFS_F_HID",
            "CONFIG_USB_CONFIGFS_F_LB_SS",
            "CONFIG_USB_CONFIGFS_F_MIDI",
            "CONFIG_USB_CONFIGFS_F_PRINTER",
            "CONFIG_USB_CONFIGFS_F_QDSS",
            "CONFIG_USB_CONFIGFS_F_UAC1",
            "CONFIG_USB_CONFIGFS_F_UAC1_LEGACY",
            "CONFIG_USB_CONFIGFS_F_UAC2",
            "CONFIG_USB_CONFIGFS_F_UVC",
            "CONFIG_USB_CONFIGFS_MASS_STORAGE",
            "CONFIG_USB_CONFIGFS_NCM",
            "CONFIG_USB_CONFIGFS_OBEX",
            "CONFIG_USB_CONFIGFS_RNDIS",
            "CONFIG_USB_CONFIGFS_SERIAL",
            "CONFIG_USB_CONFIGFS_UEVENT",
        )

        val unameR = readKernelUnameR()
        val kver = if (!unameR.isNullOrBlank()) kernelVersionBase(unameR) else "Unknown"
        val flags = if (checkRoot()) readKernelConfigFlags(keys) else keys.associateWith { "Unknown" }

        val out = LinkedHashMap<String, Any?>()
        out["KERNEL_VERSION"] = kver
        for ((k, v) in flags) out[k] = v
        return out
    }

    fun getDiagnostics(): Map<String, Any?> {
        val out = LinkedHashMap<String, Any?>()
        out["timestampMs"] = System.currentTimeMillis()
        out["status"] = getStatusSnapshot().toMap()

        try {
            out["kernelConfig"] = collectKernelConfigInfo()
        } catch (t: Throwable) {
            out["kernelConfigError"] = t.toString()
        }

        try {
            val raw = readKernelConfigConfigfsLines()
            out["kernelConfigRawFirstLines"] = raw?.lineSequence()?.take(60)?.toList() ?: emptyList<String>()
        } catch (t: Throwable) {
            out["kernelConfigRawError"] = t.toString()
        }

        try {
            out["rootId"] = root.exec("id").stdout.trim()
        } catch (t: Throwable) {
            out["rootIdError"] = t.toString()
        }

        try {
            out["sysUsbController"] = root.exec("getprop sys.usb.controller").stdout.trim()
        } catch (t: Throwable) {
            out["sysUsbControllerError"] = t.toString()
        }

        try {
            out["udcList"] = listUdcs()
        } catch (t: Throwable) {
            out["udcListError"] = t.toString()
        }

        try {
            val bases = listOf("/config/usb_gadget", "/sys/kernel/config/usb_gadget")
            val existing = ArrayList<String>()
            for (b in bases) {
                val ec = root.exec("test -d $b").exitCode
                if (ec == 0) existing.add(b)
            }
            out["configfsBases"] = existing
            out["configfsMount"] = root.exec("mount | grep -i configfs || true").stdout.trim()
        } catch (t: Throwable) {
            out["configfsError"] = t.toString()
        }

        try {
            out["paths"] = mapOf(
                "config" to root.exec("ls -ld /config 2>/dev/null || echo MISSING").stdout.trim(),
                "sysKernelConfig" to root.exec("ls -ld /sys/kernel/config 2>/dev/null || echo MISSING").stdout.trim(),
                "sysClassUdc" to root.exec("ls -ld /sys/class/udc 2>/dev/null || echo MISSING").stdout.trim(),
            )
        } catch (t: Throwable) {
            out["pathsError"] = t.toString()
        }

        try {
            val gadgets = root.exec("ls -1 /config/usb_gadget 2>/dev/null || true").stdout
                .split("\n")
                .map { it.trim() }
                .filter { it.isNotEmpty() }
            out["existingGadgetsInConfig"] = gadgets
        } catch (t: Throwable) {
            out["existingGadgetsError"] = t.toString()
        }

        return out
    }

    private fun emit(status: Status) {
        val map = status.toMap()
        main.post {
            try {
                sinkRef.get()?.success(map)
            } catch (_: Throwable) {
            }
        }
    }
}
