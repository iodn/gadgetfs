package org.kaijinlab.gadgetfs

import android.content.Context
import org.json.JSONObject

internal data class UsbSessionRecord(
    val profileId: String,
    val role: String,
    val gadget: String,
    val stock: String,
    val controller: String,
    val originalBinding: String,
    val layout: String,
    val bootId: String,
    val shared: Boolean,
    val ready: Boolean = false,
) {
    init {
        val name = Regex("[A-Za-z0-9._-]+")
        require(listOf(gadget, stock, controller).all { name.matches(it) && it != "." && it != ".." })
        require(originalBinding.isEmpty() || originalBinding == controller)
        require(layout.startsWith("mode=") && layout.lineSequence().any { it == "UDC=" + originalBinding })
        require(bootId.isNotBlank())
        Configfs.functionNames(role, shared)
    }

    fun encode(): String = JSONObject().apply {
        put("profileId", profileId); put("role", role); put("gadget", gadget); put("stock", stock)
        put("controller", controller); put("binding", originalBinding); put("layout", layout)
        put("boot", bootId); put("shared", shared); put("ready", ready)
    }.toString()

    companion object {
        fun decode(raw: String): UsbSessionRecord = JSONObject(raw).let {
            UsbSessionRecord(it.getString("profileId"), it.getString("role"), it.getString("gadget"),
                it.getString("stock"), it.getString("controller"), it.getString("binding"),
                it.getString("layout"), it.getString("boot"), it.getBoolean("shared"), it.getBoolean("ready"))
        }
    }
}

internal interface UsbSessionStore {
    fun read(): UsbSessionRecord?
    fun save(record: UsbSessionRecord): Boolean
    fun clear(): Boolean
}

internal class AndroidUsbSessionStore(context: Context) : UsbSessionStore {
    private val prefs = context.getSharedPreferences("usb_session_v2", Context.MODE_PRIVATE)
    override fun read(): UsbSessionRecord? = prefs.getString("journal", null)?.let(UsbSessionRecord::decode)
    override fun save(record: UsbSessionRecord): Boolean =
        prefs.edit().putString("journal", record.encode()).commit()
    override fun clear(): Boolean = prefs.edit().remove("journal").commit()
}

internal data class UsbEndpoints(val keyboard: String?, val mouse: String?)

/** Journal before mutation; only retire it after Android's baseline is verified. */
internal class UsbSession(
    private val execute: (String, Long) -> RootShell.ExecResult,
    private val store: UsbSessionStore,
    private val marker: String,
    private val owner: String,
) {
    fun record(): UsbSessionRecord? = store.read()
    val pending: Boolean get() = record() != null

    private fun checked(script: String, timeout: Long = 45): String {
        val result = execute(script, timeout)
        check(result.ok) {
            "USB operation failed (exit=" + result.exitCode + "). " +
                result.stderr.trim().ifEmpty { result.stdout.trim() }
        }
        return result.stdout
    }

    private fun transact(controller: String, script: String): String =
        checked(UsbSessionScripts.buildStockUsbTransaction(controller, script))

    private fun bootId(): String = checked("cat /proc/sys/kernel/random/boot_id", 5).trim().also {
        check(it.matches(Regex("[0-9a-fA-F-]{36}"))) { "Could not identify the current Android boot." }
    }

    private fun validateOwnership(record: UsbSessionRecord) {
        check(if (record.shared) record.gadget == record.stock
            else record.gadget.startsWith("gadgetfs_" + owner + "_")) {
            "Recovery metadata does not belong to this application."
        }
    }

    fun enable(profile: Configfs.ParsedProfile): Pair<UsbSessionRecord, UsbEndpoints> = synchronized(sessionLock) {
        check(!pending) { "USB recovery is pending. Disable before starting another session." }
        val peers = UsbPeerSession.parse(checked(UsbPeerSession.buildInventoryScript(), 5))
        check(peers.none { it.owner != owner }) {
            "Another app owns the USB gadget. Stop its session before switching."
        }
        val boot = bootId()
        val inventory = checked(UsbSessionScripts.buildStockInventoryScript(), 8)
        val target = StockUsbDiscovery.select(inventory, null, null, null)
        val separate = UsbSessionScripts.useSeparateGadget(target.controller) ||
            execute(UsbSessionScripts.buildSeparateControllerProbe(target.controller), 3).ok
        check(!separate || target.binding == target.controller) {
            "Android's separate-gadget controller is not currently bound. No USB settings were changed."
        }
        val role = profile.roleType.lowercase(java.util.Locale.US)
        check(separate || role !in setOf("empty", "ctap")) {
            "This profile requires a separate-gadget controller; shared controllers preserve Android's stock functions and input-only HID."
        }
        val layout = transact(target.controller, UsbSessionScripts.buildReadStockLayoutScript(
            target.gadget, if (separate) null else marker)).trimEnd('\n')
        check(layout.startsWith("mode=") && layout.lineSequence().any { it == "UDC=" + target.binding }) {
            "Android changed the USB layout before it could be saved."
        }
        val dir = if (separate) "gadgetfs_" + owner + "_" +
            java.util.UUID.randomUUID().toString().replace("-", "") else target.gadget
        val record = UsbSessionRecord(profile.id, role, dir, target.gadget,
            target.controller, target.binding, layout, boot, !separate)
        check(store.save(record)) { "Could not durably save USB recovery metadata; setup was not started." }
        try {
            val setup = if (separate)
                UsbSessionScripts.buildSeparateSetupScript(profile, dir, target.gadget, target.controller)
            else UsbSessionScripts.buildAttachToStockScript(profile, dir, target.controller, target.binding, marker)
            transact(target.controller, setup)
            val endpoints = probe(record)
            val ready = record.copy(ready = true)
            check(store.save(ready)) { "Could not save the verified USB session." }
            return@synchronized ready to endpoints
        } catch (failure: Throwable) {
            try {
                disable()
            } catch (recovery: Throwable) {
                throw IllegalStateException((failure.message ?: "USB setup failed.") +
                    " Recovery is pending: " + recovery.message, failure)
            }
            throw failure
        }
    }

    fun resume(): Pair<UsbSessionRecord, UsbEndpoints> = synchronized(sessionLock) {
        val record = checkNotNull(record()) { "No USB session is saved." }
        validateOwnership(record)
        check(record.ready && record.bootId == bootId()) { "USB recovery must finish before reports can resume." }
        record to probe(record)
    }

    private fun probe(record: UsbSessionRecord): UsbEndpoints {
        validateOwnership(record)
        val names = Configfs.functionNames(record.role, record.shared)
        val q = UsbSessionScripts::shEscape
        val script = """
            set -e
            NAME=${q(record.gadget)}
            G="/config/usb_gadget/${'$'}NAME"
            [ -d "${'$'}G" ] || G="/sys/kernel/config/usb_gadget/${'$'}NAME"
            [ "${'$'}(cat "${'$'}G/UDC")" = ${q(record.controller)} ] || exit 25
            set -- "${'$'}G"/configs/*
            [ "${'$'}#" = 1 ] && [ -d "${'$'}1" ] || exit 25
            CFG="${'$'}1"
            for fn in ${names.joinToString(" ")}; do
              link="${'$'}CFG/${'$'}fn"
              [ -L "${'$'}link" ] && [ -d "${'$'}link" ] || exit 25
              target=${'$'}(readlink -f "${'$'}link") || exit 25
              [ "${'$'}target" = "${'$'}(readlink -f "${'$'}G/functions/${'$'}fn")" ] || exit 25
              case "${'$'}fn" in
                hid.*)
                  dev=${'$'}(cat "${'$'}G/functions/${'$'}fn/dev") || exit 25
                  protocol=${'$'}(cat "${'$'}G/functions/${'$'}fn/protocol") || exit 25
                  minor=${'$'}{dev##*:}
                  case "${'$'}minor" in ''|*[!0-9]*) exit 25 ;; esac
                  for attempt in 1 2 3 4 5 6 7 8 9 10; do
                    [ ! -c "/dev/hidg${'$'}minor" ] || break
                    sleep 0.1
                  done
                  [ -c "/dev/hidg${'$'}minor" ] || exit 25
                  printf '%s:%s:%s\n' "${'$'}fn" "${'$'}protocol" "${'$'}dev"
                  ;;
              esac
            done
            [ "${'$'}(cat "${'$'}G/UDC")" = ${q(record.controller)} ] || exit 25
        """.trimIndent()
        val output = checked(script, 6)
        fun endpoint(index: Int, protocol: Int): String {
            val fn = names[index]
            val row = output.lineSequence().map { it.split(':') }
                .singleOrNull { it.firstOrNull() == fn }
            check(row != null && row.size == 4 && row[1] == protocol.toString() &&
                row[2].toIntOrNull() != null && row[3].toIntOrNull() != null) {
                "The HID endpoint allocation could not be verified."
            }
            return "/dev/hidg" + row[3].toInt()
        }
        return when (record.role) {
            "keyboard" -> UsbEndpoints(endpoint(0, 1), null)
            "mouse" -> UsbEndpoints(null, endpoint(0, 2))
            "composite" -> UsbEndpoints(endpoint(0, 1), endpoint(1, 2))
            else -> UsbEndpoints(null, null)
        }
    }

    fun disable(): Unit = synchronized(sessionLock) {
        val record = record()
        if (record == null) {
            checked(UsbSessionScripts.buildResumeUsbDataScript(marker), 15)
            return@synchronized
        }
        validateOwnership(record)
        if (record.bootId != bootId()) {
            // ConfigFS functions do not survive a reboot. Do not replay an old device layout.
            checked("rm -f -- " + UsbSessionScripts.shEscape(marker), 5)
            check(store.clear()) { "Could not clear the previous boot's recovery metadata." }
            return@synchronized
        }
        // The original layout remains durable even if this intent update cannot be saved.
        if (record.ready) store.save(record.copy(ready = false))
        transact(record.controller, UsbSessionScripts.buildResumeUsbDataScript(marker))
        val originalConfig = record.layout.lineSequence().firstOrNull { it.startsWith("sys.usb.config=") }
            ?.substringAfter('=')?.takeIf { it.matches(Regex("[a-z0-9_,]+")) }
        val restore = if (record.shared)
            UsbSessionScripts.buildRestoreStockScript(record.gadget, record.originalBinding, marker)
        else UsbSessionScripts.buildSeparateRestoreScript(record.gadget, record.stock, record.controller, originalConfig)
        transact(record.controller, restore)
        transact(record.controller, UsbSessionScripts.buildVerifyStockLayoutScript(record.stock, record.layout, marker))
        check(store.clear()) { "USB was restored, but recovery metadata could not be cleared." }
    }

    companion object {
        private val sessionLock = Any()

        fun create(context: Context, root: RootShell): UsbSession = UsbSession(
            { script, timeout -> root.exec(script, timeout) },
            AndroidUsbSessionStore(context),
            java.io.File(context.filesDir, "usb-data-paused").path,
            "gadgetfs",
        )
    }
}
