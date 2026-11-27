package org.kaijinlab.gadgetfs

import android.util.Base64
import java.util.Locale

object Configfs {
  data class ParsedProfile(
    val id: String,
    val name: String,
    val roleType: String,
    val manufacturer: String,
    val product: String,
    val serialNumber: String,
    val vendorId: Int,
    val productId: Int,
    val maxPowerMa: Int,
    val bDeviceClass: Int = 0,
    val bDeviceSubClass: Int = 0,
    val bDeviceProtocol: Int = 0,
  )


  internal fun functionNames(role: String, shared: Boolean): List<String> {
    val prefix = if (shared) "hid.gadgetfs" else "hid.usb"
    return when (role.lowercase(Locale.US)) {
      "keyboard", "mouse" -> listOf(prefix + "0")
      "composite" -> listOf(prefix + "0", prefix + "1")
      "ctap" -> listOf(if (shared) "hid.gadgetfs0" else "hid.ctap")
      "serial" -> listOf(if (shared) "acm.gadgetfs0" else "acm.usb0")
      "ccid" -> listOf(if (shared) "ccid.gadgetfs0" else "ccid.usb0")
      "uvc" -> listOf(if (shared) "uvc.gadgetfs0" else "uvc.usb0")
      "empty" -> emptyList()
      else -> throw IllegalArgumentException("Unsupported gadget role: " + role)
    }
  }

  internal fun buildProfileFunctions(p: ParsedProfile, shared: Boolean): String {
    val names = functionNames(p.roleType, shared)
    return when (p.roleType.lowercase(Locale.US)) {
      "keyboard" -> buildKeyboardFunctionScript(names.single())
      "mouse" -> buildMouseFunctionScript(names.single())
      "composite" -> buildKeyboardFunctionScript(names[0]) + "\n\n" + buildMouseFunctionScript(names[1])
      "ctap" -> buildCtapFunctionScript(names.single())
      "serial" -> buildSerialFunctionScript(names.single())
      "ccid" -> buildCcidFunctionScript(names.single())
      "uvc" -> buildUvcFunctionScript(names.single())
      "empty" -> ""
      else -> throw IllegalArgumentException("Unsupported gadget role: " + p.roleType)
    }
  }

  private fun buildMouseFunctionScript(fn: String): String {
    return buildHidFunctionScript(
      fn = fn,
      protocol = 2,
      subclass = 1,
      reportLength = 4,
      descriptor = HidSpec.MOUSE_REPORT_DESC,
    )
  }

  private fun buildKeyboardFunctionScript(fn: String): String {
    return buildHidFunctionScript(
      fn = fn,
      protocol = 1,
      subclass = 1,
      reportLength = 8,
      descriptor = HidSpec.KEYBOARD_REPORT_DESC,
    )
  }

  private fun buildHidFunctionScript(
    fn: String,
    protocol: Int,
    subclass: Int,
    reportLength: Int,
    descriptor: ByteArray,
    inputOnly: Boolean = true,
  ): String {
    val descEsc = bytesToPrintfB(descriptor)
    val descEscHex = bytesToPrintfX(descriptor)
    val descHex = bytesToHex(descriptor)
    val fallbackDescB64 = bytesToBase64(descriptor)
    val expectedLen = descriptor.size
    val expectedHex = bytesToHex(descriptor)
    val expectedHexLen = expectedHex.length
    return """
      if [ ! -d functions/$fn ]; then
        if ! mkdir functions/$fn; then
          echo "Cannot allocate USB HID function $fn. The kernel's HID function slots may all be in use (Android's stock USB can hold idle instances) or HID gadget support may be missing." >&2
          exit ${UsbSessionScripts.HID_ALLOCATION_FAILED}
        fi
      fi
      echo $protocol > functions/$fn/protocol
      echo $subclass > functions/$fn/subclass
      echo $reportLength > functions/$fn/report_length
      if [ -f functions/$fn/no_out_endpoint ]; then
        # The app sends reports to the host. Avoid queued interrupt OUT requests on disconnect.
        printf '${if (inputOnly) 1 else 0}\n' > functions/$fn/no_out_endpoint
      fi
      EXPECTED_LEN=$expectedLen
      EXPECTED_HEX=$expectedHex
      EXPECTED_HEX_LEN=$expectedHexLen
      CURRENT_HEX=
      CURRENT_LEN=
      verify_desc() {
        CURRENT_HEX=
        if command -v od >/dev/null 2>&1; then
          CURRENT_HEX=$(od -An -tx1 -N ${'$'}EXPECTED_LEN functions/$fn/report_desc 2>/dev/null | tr -d ' \n\r' | tr -d ' ' | tr 'A-F' 'a-f')
        elif command -v xxd >/dev/null 2>&1; then
          CURRENT_HEX=$(xxd -p -l ${'$'}EXPECTED_LEN functions/$fn/report_desc 2>/dev/null | tr -d '\n\r' | tr 'A-F' 'a-f')
        elif command -v busybox >/dev/null 2>&1; then
          CURRENT_HEX=$(busybox od -An -tx1 -N ${'$'}EXPECTED_LEN functions/$fn/report_desc 2>/dev/null | tr -d ' \n\r' | tr -d ' ' | tr 'A-F' 'a-f')
          if [ -z "${'$'}CURRENT_HEX" ]; then
            CURRENT_HEX=$(busybox xxd -p -l ${'$'}EXPECTED_LEN functions/$fn/report_desc 2>/dev/null | tr -d '\n\r' | tr 'A-F' 'a-f')
          fi
          if [ -z "${'$'}CURRENT_HEX" ]; then
            CURRENT_HEX=$(busybox hexdump -v -e '1/1 "%02x"' -n ${'$'}EXPECTED_LEN functions/$fn/report_desc 2>/dev/null | tr -d ' \n\r')
          fi
        else
          echo "No report descriptor verifier available in this shell (od/xxd/busybox missing)." >&2
          return 1
        fi
        if [ -z "${'$'}CURRENT_HEX" ]; then
          return 1
        fi
        CURRENT_LEN=${'$'}{#CURRENT_HEX}
        [ "${'$'}CURRENT_LEN" -eq "${'$'}EXPECTED_HEX_LEN" ] || return 1
        [ "${'$'}CURRENT_HEX" = "${'$'}EXPECTED_HEX" ] || return 1
        return 0
      }
      verify_written_desc() {
        DESC_TMP_LEN=$(wc -c < functions/$fn/report_desc 2>/dev/null | tr -d ' \n\r')
        if [ "${'$'}DESC_TMP_LEN" = "0" ]; then
          return 1
        fi
        verify_desc || return 1
        return 0
      }

      wrote_desc=0
      if [ "${'$'}wrote_desc" -eq 0 ] && command -v base64 >/dev/null 2>&1; then
        if printf '%s' '$fallbackDescB64' | base64 -d > functions/$fn/report_desc 2>/dev/null; then
          if verify_written_desc; then
            wrote_desc=1
          fi
        elif printf '%s' '$fallbackDescB64' | base64 --decode > functions/$fn/report_desc 2>/dev/null; then
          if verify_written_desc; then
            wrote_desc=1
          fi
        fi
      fi
      if [ "${'$'}wrote_desc" -eq 0 ] && command -v xxd >/dev/null 2>&1; then
        if printf '%s' '$descHex' | xxd -r -p > functions/$fn/report_desc 2>/dev/null; then
          if verify_written_desc; then
            wrote_desc=1
          fi
        fi
      fi
      if [ "${'$'}wrote_desc" -eq 0 ] && command -v busybox >/dev/null 2>&1; then
        # busybox xxd may not be available on all builds, so this is a best-effort fallback.
        if printf '%s' '$descHex' | busybox xxd -r -p > functions/$fn/report_desc 2>/dev/null; then
          if verify_written_desc; then
            wrote_desc=1
          fi
        fi
      fi
      if [ "${'$'}wrote_desc" -eq 0 ] && printf '$descEscHex' > functions/$fn/report_desc 2>/dev/null; then
        if verify_written_desc; then
          wrote_desc=1
        fi
      fi
      if [ "${'$'}wrote_desc" -eq 0 ] && printf '$descEsc' > functions/$fn/report_desc 2>/dev/null; then
        if verify_written_desc; then
          wrote_desc=1
        fi
      fi
      if [ "${'$'}wrote_desc" -eq 0 ]; then
        echo "Could not write and verify HID report descriptor for $fn (hex_len=${'$'}CURRENT_LEN, expected_len=${'$'}EXPECTED_HEX_LEN)" >&2
        exit 11
      fi

      if ! verify_written_desc; then
        echo "Invalid HID report descriptor for ${fn} (hex_len=${'$'}CURRENT_LEN, expected_len=${'$'}EXPECTED_HEX_LEN, hex=${'$'}CURRENT_HEX, expected=${'$'}EXPECTED_HEX)" >&2
        exit 11
      fi
    """.trimIndent()
  }

  private fun buildCtapFunctionScript(fn: String): String = buildHidFunctionScript(fn, 0, 0, 64, HidSpec.CTAP_REPORT_DESC, inputOnly = false)

  private fun buildSerialFunctionScript(fn: String): String {
    return """
      mkdir -p functions/$fn
    """.trimIndent()
  }

  private fun buildCcidFunctionScript(fn: String): String {
    return """
      mkdir -p functions/$fn
    """.trimIndent()
  }

  private fun buildUvcFunctionScript(fn: String): String {
    return """
      mkdir -p functions/$fn
      echo 3072 > functions/$fn/streaming_maxpacket
      echo 10 > functions/$fn/streaming_maxburst

      # Control header
      mkdir -p functions/$fn/control/header/h
      ln -s control/header/h functions/$fn/control/class/fs 2>/dev/null || true
      ln -s control/header/h functions/$fn/control/class/ss 2>/dev/null || true
      ln -s control/header/h functions/$fn/control/class/hs 2>/dev/null || true

      # Uncompressed YUYV - 360p
      mkdir -p functions/$fn/streaming/uncompressed/u/360p
      printf '666666\n1000000\n5000000\n' > functions/$fn/streaming/uncompressed/u/360p/dwFrameInterval

      # Uncompressed YUYV - 720p
      mkdir -p functions/$fn/streaming/uncompressed/u/720p
      echo 1280 > functions/$fn/streaming/uncompressed/u/720p/wWidth
      echo 720 > functions/$fn/streaming/uncompressed/u/720p/wHeight
      echo 29491200 > functions/$fn/streaming/uncompressed/u/720p/dwMinBitRate
      echo 29491200 > functions/$fn/streaming/uncompressed/u/720p/dwMaxBitRate
      echo 1843200 > functions/$fn/streaming/uncompressed/u/720p/dwMaxVideoFrameBufferSize
      printf '5000000\n' > functions/$fn/streaming/uncompressed/u/720p/dwFrameInterval
      echo 5000000 > functions/$fn/streaming/uncompressed/u/720p/dwDefaultFrameInterval

      # MJPEG - 360p
      mkdir -p functions/$fn/streaming/mjpeg/m/360p
      echo 640 > functions/$fn/streaming/mjpeg/m/360p/wWidth
      echo 360 > functions/$fn/streaming/mjpeg/m/360p/wHeight
      echo 18432000 > functions/$fn/streaming/mjpeg/m/360p/dwMinBitRate
      echo 55296000 > functions/$fn/streaming/mjpeg/m/360p/dwMaxBitRate
      echo 460800 > functions/$fn/streaming/mjpeg/m/360p/dwMaxVideoFrameBufferSize
      printf '333333\n666666\n1000000\n5000000\n' > functions/$fn/streaming/mjpeg/m/360p/dwFrameInterval
      echo 333333 > functions/$fn/streaming/mjpeg/m/360p/dwDefaultFrameInterval

      # MJPEG - 720p
      mkdir -p functions/$fn/streaming/mjpeg/m/720p
      echo 1280 > functions/$fn/streaming/mjpeg/m/720p/wWidth
      echo 720 > functions/$fn/streaming/mjpeg/m/720p/wHeight
      echo 29491200 > functions/$fn/streaming/mjpeg/m/720p/dwMinBitRate
      echo 29491200 > functions/$fn/streaming/mjpeg/m/720p/dwMaxBitRate
      echo 1843200 > functions/$fn/streaming/mjpeg/m/720p/dwMaxVideoFrameBufferSize
      printf '333333\n666666\n1000000\n5000000\n' > functions/$fn/streaming/mjpeg/m/720p/dwFrameInterval
      echo 333333 > functions/$fn/streaming/mjpeg/m/720p/dwDefaultFrameInterval

      # MJPEG - 1080p
      mkdir -p functions/$fn/streaming/mjpeg/m/1080p
      echo 1920 > functions/$fn/streaming/mjpeg/m/1080p/wWidth
      echo 1080 > functions/$fn/streaming/mjpeg/m/1080p/wHeight
      echo 66355200 > functions/$fn/streaming/mjpeg/m/1080p/dwMinBitRate
      echo 995328000 > functions/$fn/streaming/mjpeg/m/1080p/dwMaxBitRate
      echo 4147200 > functions/$fn/streaming/mjpeg/m/1080p/dwMaxVideoFrameBufferSize
      printf '333333\n666666\n1000000\n5000000\n' > functions/$fn/streaming/mjpeg/m/1080p/dwFrameInterval
      echo 333333 > functions/$fn/streaming/mjpeg/m/1080p/dwDefaultFrameInterval

      # MJPEG - 2160p (4K)
      mkdir -p functions/$fn/streaming/mjpeg/m/2160p
      echo 3840 > functions/$fn/streaming/mjpeg/m/2160p/wWidth
      echo 2160 > functions/$fn/streaming/mjpeg/m/2160p/wHeight
      echo 265420800 > functions/$fn/streaming/mjpeg/m/2160p/dwMinBitRate
      echo 3981312000 > functions/$fn/streaming/mjpeg/m/2160p/dwMaxBitRate
      echo 16588800 > functions/$fn/streaming/mjpeg/m/2160p/dwMaxVideoFrameBufferSize
      printf '333333\n666666\n1000000\n5000000\n' > functions/$fn/streaming/mjpeg/m/2160p/dwFrameInterval
      echo 333333 > functions/$fn/streaming/mjpeg/m/2160p/dwDefaultFrameInterval

      # H.264 - 960p
      mkdir -p functions/$fn/streaming/h264/h/960p
      echo 1920 > functions/$fn/streaming/h264/h/960p/wWidth
      echo 960 > functions/$fn/streaming/h264/h/960p/wHeight
      echo 40 > functions/$fn/streaming/h264/h/960p/bLevelIDC
      printf '333667\n' > functions/$fn/streaming/h264/h/960p/dwFrameInterval

      # H.264 - 1920p
      mkdir -p functions/$fn/streaming/h264/h/1920p
      echo 1920 > functions/$fn/streaming/h264/h/1920p/wWidth
      echo 1920 > functions/$fn/streaming/h264/h/1920p/wHeight
      echo 40 > functions/$fn/streaming/h264/h/1920p/bLevelIDC
      printf '333667\n' > functions/$fn/streaming/h264/h/1920p/dwFrameInterval

      # Streaming header linking
      mkdir -p functions/$fn/streaming/header/h
      ln -s streaming/uncompressed/u functions/$fn/streaming/header/h 2>/dev/null || true
      ln -s streaming/mjpeg/m functions/$fn/streaming/header/h 2>/dev/null || true
      ln -s streaming/h264/h functions/$fn/streaming/header/h 2>/dev/null || true
      ln -s streaming/header/h functions/$fn/streaming/class/fs/ 2>/dev/null || true
      ln -s streaming/header/h functions/$fn/streaming/class/hs/ 2>/dev/null || true
      ln -s streaming/header/h functions/$fn/streaming/class/ss/ 2>/dev/null || true
    """.trimIndent()
  }

  private fun bytesToPrintfB(bytes: ByteArray): String {
    val sb = StringBuilder()
    for (b in bytes) {
      sb.append(String.format(Locale.US, "\\%03o", b.toInt() and 0xFF))
    }
    return sb.toString()
  }

  private fun bytesToPrintfX(bytes: ByteArray): String {
    val sb = StringBuilder()
    for (b in bytes) {
      sb.append(String.format(Locale.US, "\\x%02x", b.toInt() and 0xFF))
    }
    return sb.toString()
  }

  private fun bytesToBase64(bytes: ByteArray): String {
    return Base64.encodeToString(bytes, Base64.NO_WRAP)
  }

  private fun bytesToHex(bytes: ByteArray): String {
    val sb = StringBuilder(bytes.size * 2)
    for (b in bytes) {
      sb.append(String.format(Locale.US, "%02x", b.toInt() and 0xFF))
    }
    return sb.toString()
  }

}
