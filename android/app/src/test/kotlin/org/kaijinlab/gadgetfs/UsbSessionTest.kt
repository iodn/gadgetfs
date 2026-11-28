package org.kaijinlab.gadgetfs

import java.io.File
import java.nio.file.Files
import java.util.concurrent.TimeUnit
import org.junit.Assert.*
import org.junit.Test

class UsbSessionTest {
    private val boot = "11111111-1111-1111-1111-111111111111"
    private fun profile(role: String = "composite") = Configfs.ParsedProfile(
        id = "fixture", name = "Fixture", roleType = role,
        manufacturer = "Fixture", product = "Fixture", serialNumber = "Fixture",
        vendorId = 0x1234, productId = 0x5678, maxPowerMa = 250)

    private class Store : UsbSessionStore {
        var value: UsbSessionRecord? = null
        var saveAllowed = true
        var clearAllowed = true
        override fun read() = value
        override fun save(record: UsbSessionRecord): Boolean {
            if (!saveAllowed) return false
            value = record
            return true
        }
        override fun clear(): Boolean {
            if (!clearAllowed) return false
            value = null
            return true
        }
    }

    private inner class Device(
        val controller: String = "msm_hsusb",
        val separateProbeAllowed: Boolean = false,
    ) {
        val store = Store()
        var currentBoot = boot
        var failSetup = false
        var failProbe = false
        var failVerify = false
        var setupCount = 0
        var restoreCount = 0
        var markerCleanup = 0
        var peerInventory = ""
        var stockLayout = "mode=mtp\nsys.usb.config=mtp,adb\nsys.usb.state=mtp,adb\n" +
            "persist.sys.usb.config=adb\nUDC=$controller\n"
        var verificationScript: String? = null
        val session = UsbSession({ script, _ ->
            fun ok(text: String = "") = RootShell.ExecResult(true, 0, text, "", 0)
            fun fail() = RootShell.ExecResult(false, 25, "", "fixture failure", 0)
            when {
                script == "cat /proc/sys/kernel/random/boot_id" -> ok(currentBoot)
                script.startsWith("rm -f -- ") -> { markerCleanup++; ok() }
                script.contains("printf 'function:%s") -> ok(peerInventory)
                script.contains("printf 'android:%s") -> ok(
                    "android:$controller\nudc:$controller\ngadget:g1:$controller:linked\n")
                script.startsWith("device=/sys/class/udc/") ->
                    if (separateProbeAllowed) ok() else fail()
                script.contains("printf 'mode=%s") -> ok(stockLayout)
                script.contains("EXPECTED=") -> {
                    verificationScript = script
                    if (failVerify) fail() else ok()
                }
                script.contains("OWN=") || script.contains("ARTIFACTS=0") -> { restoreCount++; ok() }
                script.contains("mkdir \"${'$'}G\"") || script.contains("restore_stock_on_error()") -> {
                    assertNotNull("Journal must be durable before ConfigFS changes", store.value)
                    setupCount++
                    if (failSetup) fail() else ok("hid.usb0=239:0\nhid.usb1=239:1\n")
                }
                script.contains("printf '%s:%s:%s") ->
                    if (failProbe) fail()
                    else if (store.value!!.shared)
                        ok("hid.gadgetfs0:1:239:7\nhid.gadgetfs1:2:239:9\n")
                    else ok("hid.usb0:1:239:7\nhid.usb1:2:239:9\n")
                else -> ok()
            }
        }, store, "/fixture/marker", "gadgetfs")
    }

    @Test fun anotherAppsLinkedGadgetCannotBecomeTheNewBaseline() {
        val device = Device("16751000.usb0")
        device.peerInventory = "function:g1:16751000.usb0:hid.tapducky0\n"
        assertThrows(IllegalStateException::class.java) { device.session.enable(profile()) }
        assertEquals(0, device.setupCount)
        assertNull(device.store.value)
    }

    @Test fun actualFunctionAllocationsOverrideGuessedHidNumbers() {
        val device = Device()
        val (record, endpoints) = device.session.enable(profile())
        assertTrue(record.ready)
        assertFalse(record.shared)
        assertEquals("/dev/hidg7", endpoints.keyboard)
        assertEquals("/dev/hidg9", endpoints.mouse)
        assertEquals(record, UsbSessionRecord.decode(record.encode()))
    }

    @Test fun cannotMutateUsbWhenDurableJournalCannotBeSaved() {
        val device = Device()
        device.store.saveAllowed = false
        assertThrows(IllegalStateException::class.java) { device.session.enable(profile()) }
        assertEquals(0, device.setupCount)
        assertNull(device.store.value)
    }

    @Test fun mediatekUsesSharedStockAndKeepsRecoverableEndpoints() {
        val device = Device("16751000.usb0")
        val (record, endpoints) = device.session.enable(profile())
        assertTrue(record.shared)
        assertEquals("g1", record.gadget)
        assertEquals("/dev/hidg7", endpoints.keyboard)
        assertEquals(endpoints, device.session.resume().second)
        device.session.disable()
        assertEquals(1, device.restoreCount)
        assertFalse(device.session.pending)
    }

    @Test fun verifiedExynosCapabilitiesChooseAnIsolatedGadget() {
        val device = Device("11110000.dwc3", separateProbeAllowed = true)
        val record = device.session.enable(profile()).first
        assertFalse(record.shared)
        assertNotEquals("g1", record.gadget)
        device.session.disable()
        assertEquals(1, device.restoreCount)
    }

    @Test fun failedSetupRollsBackAndVerifiesBeforeClearingJournal() {
        val device = Device()
        device.failSetup = true
        assertThrows(IllegalStateException::class.java) { device.session.enable(profile()) }
        assertEquals(1, device.restoreCount)
        assertNull(device.store.value)
    }

    @Test fun failedEndpointProbeNeverMarksTheGadgetReady() {
        val device = Device()
        device.failProbe = true
        assertThrows(IllegalStateException::class.java) { device.session.enable(profile()) }
        assertEquals(1, device.restoreCount)
        assertFalse(device.session.pending)
    }

    @Test fun unverifiedRollbackKeepsMetadataAndCanBeRetried() {
        val device = Device()
        device.failSetup = true
        device.failVerify = true
        assertThrows(IllegalStateException::class.java) { device.session.enable(profile()) }
        assertTrue(device.session.pending)
        device.failVerify = false
        device.session.disable()
        assertFalse(device.session.pending)
        assertEquals(2, device.restoreCount)
    }

    @Test fun verifiedDisableRetiresOnlyItsOwnJournal() {
        val device = Device()
        device.session.enable(profile())
        device.session.disable()
        assertEquals(1, device.restoreCount)
        assertNull(device.store.value)
    }

    @Test fun journalClearFailureDoesNotClaimRecoveryFinished() {
        val device = Device()
        device.session.enable(profile())
        device.store.clearAllowed = false
        assertThrows(IllegalStateException::class.java) { device.session.disable() }
        assertTrue(device.session.pending)
        device.store.clearAllowed = true
        device.session.disable()
        assertFalse(device.session.pending)
    }

    @Test fun rebootDoesNotReplayOldKernelBindings() {
        val device = Device()
        device.session.enable(profile())
        device.currentBoot = "22222222-2222-2222-2222-222222222222"
        device.session.disable()
        assertEquals(0, device.restoreCount)
        assertEquals(1, device.markerCleanup)
        assertFalse(device.session.pending)
    }

    @Test fun foreignRecoveryPathIsNeverTouched() {
        val device = Device()
        device.store.value = UsbSessionRecord("fixture", "mouse", "g1", "stock", "msm_hsusb",
            "msm_hsusb", "mode=mtp\nUDC=msm_hsusb", boot, false)
        assertThrows(IllegalStateException::class.java) { device.session.disable() }
        assertEquals(0, device.restoreCount)
        assertNotNull(device.store.value)
    }

    @Test fun overlappingEnableDoesNotOverwriteTheBaseline() {
        val device = Device()
        device.session.enable(profile())
        val saved = device.store.value
        assertThrows(IllegalStateException::class.java) { device.session.enable(profile("mouse")) }
        assertEquals(saved, device.store.value)
        assertEquals(1, device.setupCount)
    }

    @Test fun eachEnableCapturesItsOwnBaselineAndDisableVerifiesThatSnapshot() {
        for (controller in listOf("msm_hsusb", "16751000.usb0", "11110000.dwc3")) {
            val device = Device(controller, separateProbeAllowed = controller.endsWith(".dwc3"))
            val first = device.session.enable(profile()).first
            device.stockLayout = device.stockLayout.replace("mtp", "ptp")
            device.session.disable()
            assertTrue(device.verificationScript!!.contains(
                "EXPECTED=" + UsbSessionScripts.shEscape(first.layout.substringAfter('\n'))))
            assertNull(device.store.value)

            val second = device.session.enable(profile()).first
            assertNotEquals(first.layout, second.layout)
            assertEquals(device.stockLayout.trimEnd('\n'), second.layout)
            device.session.disable()
            assertTrue(device.verificationScript!!.contains(
                "EXPECTED=" + UsbSessionScripts.shEscape(second.layout.substringAfter('\n'))))
            assertNull(device.store.value)
        }
    }

    @Test fun failedDisableRetainsExactBaselineUntilVerifiedRetry() {
        val device = Device("16751000.usb0")
        val original = device.session.enable(profile()).first
        device.failVerify = true
        assertThrows(IllegalStateException::class.java) { device.session.disable() }
        assertEquals(original.layout, device.store.value!!.layout)
        assertFalse(device.store.value!!.ready)
        val failedVerification = device.verificationScript
        assertThrows(IllegalStateException::class.java) { device.session.enable(profile()) }
        assertEquals(original.layout, device.store.value!!.layout)
        device.failVerify = false
        device.session.disable()
        assertEquals(failedVerification, device.verificationScript)
        assertNull(device.store.value)
    }

    @Test fun reportDescriptorsAreWrittenAsExactBytes() {
        val dir = Files.createTempDirectory("hid-descriptor").toFile()
        try {
            File(dir, "functions/hid.usb0").mkdirs()
            File(dir, "functions/hid.usb1").mkdirs()
            File(dir, "functions/hid.usb0/no_out_endpoint").writeText("0")
            File(dir, "functions/hid.usb1/no_out_endpoint").writeText("0")
            val process = ProcessBuilder("/bin/sh", "-c", Configfs.buildProfileFunctions(profile(), false))
                .directory(dir).redirectErrorStream(true).start()
            assertTrue(process.waitFor(5, TimeUnit.SECONDS))
            assertEquals(process.inputStream.bufferedReader().readText(), 0, process.exitValue())
            assertArrayEquals(HidSpec.KEYBOARD_REPORT_DESC, File(dir, "functions/hid.usb0/report_desc").readBytes())
            assertArrayEquals(HidSpec.MOUSE_REPORT_DESC, File(dir, "functions/hid.usb1/report_desc").readBytes())
            assertEquals("1", File(dir, "functions/hid.usb0/no_out_endpoint").readText().trim())
            assertEquals("8", File(dir, "functions/hid.usb0/report_length").readText().trim())
            assertEquals("4", File(dir, "functions/hid.usb1/report_length").readText().trim())
            assertEquals("2", File(dir, "functions/hid.usb1/protocol").readText().trim())
        } finally { dir.deleteRecursively() }
    }

    @Test fun setupScriptsAreSyntacticallyValidAndAvoidGlobalCleanup() {
        for (role in listOf("keyboard", "mouse", "composite", "ctap", "serial", "ccid", "uvc", "empty")) {
            val p = profile(role)
            val scripts = listOf(
                UsbSessionScripts.buildSeparateSetupScript(p, "gadgetfs_gadgetfs_fixture", "stock", "msm_hsusb"),
                UsbSessionScripts.buildAttachToStockScript(p, "stock", "fixture_udc", "fixture_udc", "/marker"))
            for (script in scripts) {
                assertFalse(script.contains("rm -rf"))
                assertFalse(script.contains("find \"${'$'}CFGBASE\""))
                val process = ProcessBuilder("/bin/sh", "-n").start()
                process.outputStream.bufferedWriter().use { it.write(script) }
                assertTrue(process.waitFor(5, TimeUnit.SECONDS))
                assertEquals(process.errorStream.bufferedReader().readText(), 0, process.exitValue())
            }
        }
    }
}
