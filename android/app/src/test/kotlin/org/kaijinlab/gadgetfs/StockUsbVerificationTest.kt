package org.kaijinlab.gadgetfs

import java.io.File
import java.nio.file.Files
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class StockUsbVerificationTest {
  @get:Rule val directory = TemporaryFolder()

  @Test
  fun attachedLegacyControllerCanConfirmAnUnchangedStockLayoutWithoutWrites() {
    val fixture = Fixture(directory.newFolder(), attached = true, udc = "msm_hsusb")
    val (exit, layout) = fixture.snapshot()
    assertEquals(0, exit)
    assertEquals(0, fixture.restore().first)
    assertEquals(0, fixture.verify(layout).first)

    fixture.maxPower.writeText("500\n")
    assertEquals(UsbSessionScripts.HOST_ATTACHED_REFUSED, fixture.verify(layout).first)
    assertEquals("500", fixture.maxPower.readText().trim())

    val hid = fixture.addFunction("hid.gadgetfs0", "hid.gadgetfs0")
    File(hid, "no_out_endpoint").writeText("1\n")
    assertEquals(UsbSessionScripts.HOST_ATTACHED_REFUSED, fixture.restore().first)
    assertTrue(Files.isSymbolicLink(hid.toPath()))
    assertTrue(fixture.calls().isEmpty())
  }

  @Test
  fun connectedSetupPreflightDoesNotChangeUsbState() {
    val legacy = Fixture(directory.newFolder(), attached = true, udc = "msm_hsusb")
    assertEquals(UsbSessionScripts.HOST_ATTACHED_REFUSED, legacy.snapshot(preflight = true).first)
    assertTrue(legacy.calls().isEmpty())
    assertFalse(legacy.marker.exists())

    val modern = Fixture(directory.newFolder(), attached = true)
    modern.status.writeText("unknown\n")
    assertEquals(UsbSessionScripts.SETUP_NOT_STARTED, modern.snapshot(preflight = true).first)
    modern.status.writeText("enabled\n")
    assertEquals(0, modern.snapshot(preflight = true).first)
    assertTrue(modern.calls().isEmpty())
    assertFalse(modern.marker.exists())
  }

  @Test
  fun restoresOnlyChangedPowerDescriptorsOnAnUnpluggedPhone() {
    val fixture = Fixture(directory.newFolder())
    assertEquals(0, fixture.verify().first)
    fixture.assertRestored()
    assertEquals(emptyList<String>(), fixture.calls())
  }

  @Test
  fun pausesAndResumesDataBeforeRestoringAnAttachedPhone() {
    val fixture = Fixture(directory.newFolder(), attached = true)
    assertEquals(0, fixture.verify().first)
    fixture.assertRestored()
    assertEquals(listOf("usb enableUsbDataSignal false", "usb enableUsbDataSignal true"), fixture.calls())
    assertEquals("enabled", fixture.status.readText().trim())
    assertFalse(fixture.marker.exists())
  }

  @Test
  fun defersWhenItCannotPauseAConnectedPort() {
    val fixture = Fixture(directory.newFolder(), attached = true, canPause = false)
    assertEquals(UsbSessionScripts.HOST_ATTACHED_REFUSED, fixture.verify().first)
    assertEquals("0", fixture.maxPower.readText().trim())
    assertEquals("0xc0", fixture.attributes.readText().trim())
    assertFalse(fixture.marker.exists())
  }

  @Test
  fun reportsWhenAndroidNeverConfirmsThePause() {
    val fixture = Fixture(directory.newFolder(), attached = true, confirmsPause = false)
    val (exit, output) = fixture.verify()
    assertEquals(UsbSessionScripts.HOST_ATTACHED_REFUSED, exit)
    assertTrue(output.contains("Android did not confirm that USB data was paused"))
    assertEquals("0", fixture.maxPower.readText().trim())
    assertFalse(fixture.marker.exists())
  }

  @Test
  fun matchingDescriptorsDoNotHideALostHostConnection() {
    val fixture = Fixture(directory.newFolder(), attached = true)
    val (snapshotExit, layout) = fixture.snapshot()
    assertEquals(0, snapshotExit)
    assertTrue(layout.contains("host_configured=1\n"))

    fixture.controllerState = "not attached"
    val (exit, output) = fixture.verify(layout)
    assertEquals(UsbSessionScripts.USB_LINK_NOT_RESTORED, exit)
    assertTrue(output.contains("the USB host connection has not returned"))

    fixture.controllerState = "configured"
    assertEquals(0, fixture.verify(layout).first)
    assertTrue(fixture.calls().isEmpty())
  }

  @Test
  fun anInitiallyUnreportedUsbStateDoesNotRejectARecoveredLink() {
    val fixture = Fixture(directory.newFolder(), attached = true)
    val (exit, baseline) = fixture.snapshot()
    assertEquals(0, exit)
    val unreported = baseline.replace("sys.usb.state=adb", "sys.usb.state=")
    assertEquals(0, fixture.verify(unreported).first)
    fixture.controllerState = "not attached"
    assertEquals(UsbSessionScripts.USB_LINK_NOT_RESTORED, fixture.verify(unreported).first)
  }

  @Test
  fun keepsExactVerificationAndReportsOtherMismatches() {
    val fixture = Fixture(directory.newFolder())
    File(fixture.gadget, "idProduct").writeText("0x0002\n")
    val (exit, output) = fixture.verify()
    assertEquals(25, exit)
    assertTrue(output.contains("Changed: idProduct"))
    assertEquals("0", fixture.maxPower.readText().trim())
  }

  @Test
  fun disarmPreservesAdbAndMtpLinksWithOrWithoutCable() {
    for (attached in listOf(false, true)) {
      val fixture = Fixture(directory.newFolder(), attached = attached, stockMode = "mtp,adb")
      val adb = fixture.addFunction("f1", "ffs.adb")
      val mtp = fixture.addFunction("f2", "mtp.gs0")
      fixture.maxPower.writeText("500\n")
      fixture.attributes.writeText("0x80\n")
      val (snapshotExit, layout) = fixture.snapshot()
      assertEquals(0, snapshotExit)
      assertTrue(layout.contains("configs/b.1/f1="))
      assertTrue(layout.contains("configs/b.1/f2="))

      val hid = fixture.addFunction("hid.gadgetfs0", "hid.gadgetfs0")
      File(hid, "no_out_endpoint").writeText("1\n")
      val (restoreExit, restoreOutput) = fixture.restore()
      assertEquals(restoreOutput, 0, restoreExit)
      assertFalse(Files.isSymbolicLink(hid.toPath()))
      assertFalse(File(fixture.gadget, "functions/hid.gadgetfs0").exists())
      assertEquals(adb.toPath().toRealPath(), File(fixture.gadget, "functions/ffs.adb").toPath())
      assertEquals(mtp.toPath().toRealPath(), File(fixture.gadget, "functions/mtp.gs0").toPath())
      val (verifyExit, verifyOutput) = fixture.verify(layout)
      assertEquals(verifyOutput, 0, verifyExit)
      fixture.assertRestored()
      val calls = if (attached) listOf("usb enableUsbDataSignal false", "usb enableUsbDataSignal true") else emptyList()
      assertEquals(calls, fixture.calls())
      assertEquals("enabled", fixture.status.readText().trim())
      assertFalse(fixture.marker.exists())
    }
  }

  @Test
  fun verificationRejectsMissingAdbOrMtpLinksEvenWhenUsbModeMatches() {
    val fixture = Fixture(directory.newFolder(), stockMode = "mtp,adb")
    val adb = fixture.addFunction("f1", "ffs.adb")
    val mtp = fixture.addFunction("f2", "mtp.gs0")
    val (snapshotExit, layout) = fixture.snapshot()
    assertEquals(0, snapshotExit)

    for (link in listOf(adb, mtp)) {
      val target = Files.readSymbolicLink(link.toPath())
      Files.delete(link.toPath())
      val (exit, output) = fixture.verify(layout)
      assertEquals(output, 25, exit)
      assertTrue(output.contains("Missing: configs/b.1/${link.name}"))
      Files.createSymbolicLink(link.toPath(), target)
    }
    assertEquals(0, fixture.verify(layout).first)
  }

  private class Fixture(
    private val root: File,
    private val attached: Boolean = false,
    canPause: Boolean = true,
    private val stockMode: String = "adb",
    private val udc: String = "fixture_udc",
    private val confirmsPause: Boolean = true,
  ) {
    var controllerState = if (attached) "configured" else "not attached"
    val gadget = File(root, "stock")
    val status = File(root, "status").apply { writeText(if (canPause) "enabled" else "disabled-dock") }
    val marker = File(root, "restore-data")
    private val commands = File(root, "commands").apply { writeText("") }
    private val config = File(gadget, "configs/b.1").apply { mkdirs() }
    val maxPower = File(config, "MaxPower").apply { writeText("0\n") }
    val attributes = File(config, "bmAttributes").apply { writeText("0xc0\n") }

    init {
      File(gadget, "UDC").writeText("$udc\n")
      File(gadget, "idProduct").writeText("0x0001\n")
    }

    fun calls(): List<String> = commands.readLines()

    fun assertRestored() {
      assertEquals("500", maxPower.readText().trim())
      assertEquals("0x80", attributes.readText().trim())
      assertEquals("fixture_udc", File(gadget, "UDC").readText().trim())
    }

    fun addFunction(link: String, name: String): File {
      val function = File(gadget, "functions/$name").apply { mkdirs() }
      return File(config, link).also {
        Files.createSymbolicLink(it.toPath(), function.toPath())
      }
    }

    fun snapshot(preflight: Boolean = false): Pair<Int, String> {
      val (exit, layout) = run(UsbSessionScripts.buildReadStockLayoutScript("stock", marker.path.takeIf { preflight }))
      return exit to layout.trimEnd('\n')
    }

    fun restore(): Pair<Int, String> = run(UsbSessionScripts.buildRestoreStockScript("stock", udc, marker.path))

    fun verify(layout: String = """
        mode=
        sys.usb.config=adb
        sys.usb.state=adb
        persist.sys.usb.config=adb
        UDC=fixture_udc
        idProduct=0x0001
        configs/b.1/bmAttributes=0x80
        configs/b.1/MaxPower=500
      """.trimIndent()): Pair<Int, String> = run(UsbSessionScripts.buildVerifyStockLayoutScript("stock", layout, marker.path))

    private fun run(operation: String): Pair<Int, String> {
      assumeTrue(File("/bin/sh").canExecute())
      val script = operation
        .replace("G=\"/config/usb_gadget/", "G=\"${root.path}/")
      val fixture = """
        UDC_NAME='$udc'
        usb_quiet() { [ "${if (attached) "yes" else "no"}" = no ]; }
        usb_cable_present() { ! usb_quiet; }
        usb_controller_state() { echo '$controllerState'; }
        usb_controller_detached() { usb_quiet || [ "${'$'}(cat '${status.path}')" = disabled-force ]; }
        getprop() { echo '$stockMode'; }
        dumpsys() { printf 'usb_data_status=%s\n' "${'$'}(cat '${status.path}')"; }
        sleep() { :; }
        rmdir() {
          # ConfigFS attributes are virtual and do not prevent removal of a function.
          if [ "${'$'}1" = functions/hid.gadgetfs0 ]; then rm -f "${'$'}1/no_out_endpoint"; fi
          command rmdir "${'$'}@"
        }
        svc() {
          if [ "${'$'}*" = 'usb getFunctions' ]; then echo '${stockMode.substringBefore(",adb").takeUnless { it == "adb" }.orEmpty()}'; return; fi
          echo "${'$'}*" >> '${commands.path}'
          case "${'$'}*" in
            'usb enableUsbDataSignal false') ${if (confirmsPause) "echo disabled-force > '${status.path}'" else ":"} ;;
            'usb enableUsbDataSignal true') echo enabled > '${status.path}' ;;
          esac
        }
      """.trimIndent()
      val shell = ProcessBuilder("/bin/sh", "-c", "$fixture\n$script").redirectErrorStream(true).start()
      try {
        assertTrue(shell.waitFor(5, TimeUnit.SECONDS))
        return shell.exitValue() to shell.inputStream.bufferedReader().readText()
      } finally {
        shell.destroyForcibly()
      }
    }
  }
}
