package org.kaijinlab.gadgetfs

import java.util.Locale

// Controller transactions and recovery checks follow TapDucky 1.0.9.
internal object UsbSessionScripts {
  const val HID_ALLOCATION_FAILED = 23
  const val GADGET_CREATION_FAILED = 24
  const val HOST_ATTACHED_REFUSED = 26
  const val SETUP_NOT_STARTED = 27
  const val STOCK_BINDING_CHANGED = 28
  const val USB_DATA_RESTORE_FAILED = 29
  const val USB_LINK_NOT_RESTORED = 30

  private val refuseLiveLegacyUsbMutation = """
    if [ "${'$'}UDC_NAME" = msm_hsusb ] && ! usb_quiet; then
      echo "Unplug the USB cable before changing this controller's configuration." >&2
      exit $HOST_ATTACHED_REFUSED
    fi
  """.trimIndent()

  private val checkLiveStockSetup = """
    $refuseLiveLegacyUsbMutation
    LIVE_SETUP=0
    if ! usb_quiet; then
      if [ -z "${'$'}USB_DATA_MARKER" ] || [ -e "${'$'}USB_DATA_MARKER" ]; then
        echo "Live USB setup is unavailable while a data pause is disabled or pending recovery." >&2
        exit $SETUP_NOT_STARTED
      fi
      if [ "${'$'}(usb_port_status)" != enabled ]; then
        echo "Android did not report an enabled USB data port." >&2
        exit $SETUP_NOT_STARTED
      fi
      LIVE_SETUP=1
    fi
  """.trimIndent()

  private val stockFunctionProbe = """
    ANDROID_USB_MODES=${'$'}(getprop sys.usb.config 2>/dev/null || :)
    is_android_function() {
      case "${'$'}1" in
        ffs.adb|ffs.mtp|ffs.ptp|ffs.accessory|mtp.gs*|ptp.gs*|accessory.gs*|audio_source.gs*|midi.gs*|rndis.gs*|ncm.gs*|acm.gs*|mass_storage.gs*|uvc.gs*) return 0 ;;
        *) return 1 ;;
      esac
    }
    matches_android_mode() {
      case "${'$'}1" in
        ffs.*) mode=${'$'}{1#ffs.} ;;
        *.*) mode=${'$'}{1%%.*} ;;
        *) return 1 ;;
      esac
      case "${'$'}mode" in
        mtp|ptp|accessory|audio_source|midi|rndis|ncm|acm|mass_storage|uvc)
          case ",${'$'}ANDROID_USB_MODES," in *",${'$'}mode,"*) return 0 ;; esac
          ;;
      esac
      return 1
    }
    stock_evidence() {
      for link in "${'$'}1"/configs/*/*; do
        [ -L "${'$'}link" ] && [ -d "${'$'}link" ] || continue
        target=${'$'}(readlink "${'$'}link") || continue
        if is_android_function "${'$'}{target##*/}" || matches_android_mode "${'$'}{target##*/}"; then
          printf linked
          return
        fi
      done
      for fn in "${'$'}1"/functions/*; do
        [ -d "${'$'}fn" ] || continue
        if is_android_function "${'$'}{fn##*/}"; then
          printf defined
          return
        fi
      done
      printf unknown
    }
  """.trimIndent()

  fun buildStockInventoryScript(): String = """
    $stockFunctionProbe
    printf 'android:%s\n' "${'$'}(getprop sys.usb.controller 2>/dev/null)"
    for controller in /sys/class/udc/*; do
      [ -d "${'$'}controller" ] || continue
      printf 'udc:%s\n' "${'$'}{controller##*/}"
    done
    for base in /config/usb_gadget /sys/kernel/config/usb_gadget; do
      found=0
      for g in "${'$'}base"/*; do
        [ -d "${'$'}g" ] || continue
        udc=${'$'}(cat "${'$'}g/UDC") || exit 1
        printf 'gadget:%s:%s:%s\n' "${'$'}{g##*/}" "${'$'}udc" "${'$'}(stock_evidence "${'$'}g")"
        found=1
      done
      [ "${'$'}found" = 0 ] || exit 0
    done
    exit 1
  """.trimIndent()


  private val functionCleanup = """
    remove_function() {
      [ -d "${'$'}1" ] || return 0
      case "${'$'}{1##*/}" in
        uvc.*)
          find "${'$'}1" -type l -exec rm {} \;
          find "${'$'}1" -depth -type d -exec rmdir {} \; 2>/dev/null || :
          [ ! -d "${'$'}1" ]
          ;;
        *) rmdir "${'$'}1" ;;
      esac
    }
  """.trimIndent()

  internal fun useSeparateGadget(controller: String): Boolean = controller == "msm_hsusb"

  internal fun buildSeparateControllerProbe(controller: String): String {
    require(controller.matches(Regex("[A-Za-z0-9._-]+")))
    if (useSeparateGadget(controller)) return ":"
    return """
      device=/sys/class/udc/$controller/device
      driver=${'$'}(readlink "${'$'}device/driver")
      [ "${'$'}{driver##*/}" = dwc3 ] || exit 1
      parent=${'$'}(readlink -f "${'$'}device/..") || exit 1
      # Exynos data-pause HAL changes the role and binding, not only signaling.
      for capability in usb_data_enabled new_data_role dwc3_exynos_gadget_state; do
        [ -r "${'$'}parent/${'$'}capability" ] || exit 1
      done
    """.trimIndent()
  }

  fun buildSeparateSetupScript(p: Configfs.ParsedProfile, gadgetDir: String, stockDir: String, udc: String): String {
    val controllerProbe = buildSeparateControllerProbe(udc)
    require(gadgetDir.startsWith("gadgetfs_"))
    val functions = Configfs.buildProfileFunctions(p, shared = false)
    val names = Configfs.functionNames(p.roleType, shared = false).joinToString(" ")
    return """
      set -e
      ${stockGadgetLocation(stockDir)}
      STOCK="${'$'}G"
      UDC_NAME=${shEscape(udc)}
      (${controllerProbe}) || exit $SETUP_NOT_STARTED
      [ "${'$'}(cat "${'$'}STOCK/UDC")" = "${'$'}UDC_NAME" ] || exit $STOCK_BINDING_CHANGED
      BASE=${'$'}{STOCK%/*}
      G="${'$'}BASE/${sanitizeGadgetName(gadgetDir)}"
      [ ! -e "${'$'}G" ] || exit $GADGET_CREATION_FAILED
      for other in "${'$'}BASE"/*/UDC; do
        [ "${'$'}other" = "${'$'}STOCK/UDC" ] ||
          [ "${'$'}(cat "${'$'}other")" != "${'$'}UDC_NAME" ] || exit $STOCK_BINDING_CHANGED
      done
      mkdir "${'$'}G"
      cd "${'$'}G"
      printf '%s\n' ${shEscape(String.format(Locale.US, "0x%04x", p.vendorId and 0xffff))} > idVendor
      printf '%s\n' ${shEscape(String.format(Locale.US, "0x%04x", p.productId and 0xffff))} > idProduct
      echo 0x0200 > bcdUSB
      echo 0x0100 > bcdDevice
      echo ${p.bDeviceClass and 0xff} > bDeviceClass
      echo ${p.bDeviceSubClass and 0xff} > bDeviceSubClass
      echo ${p.bDeviceProtocol and 0xff} > bDeviceProtocol
      mkdir -p strings/0x409 configs/c.1/strings/0x409
      printf '%s\n' ${shEscape(p.manufacturer)} > strings/0x409/manufacturer
      printf '%s\n' ${shEscape(p.product)} > strings/0x409/product
      printf '%s\n' ${shEscape(p.serialNumber)} > strings/0x409/serialnumber
      echo Keyboard > configs/c.1/strings/0x409/configuration
      echo ${p.maxPowerMa.coerceIn(2, 500)} > configs/c.1/MaxPower
      $functions
      for fn in $names; do
        ln -s "${'$'}G/functions/${'$'}fn" "configs/c.1/${'$'}fn"
      done
      # Recheck ownership after preparation, immediately before the switch.
      [ "${'$'}(cat "${'$'}STOCK/UDC")" = "${'$'}UDC_NAME" ] || exit $STOCK_BINDING_CHANGED
      for other in "${'$'}BASE"/*/UDC; do
        [ "${'$'}other" = "${'$'}STOCK/UDC" ] ||
          [ "${'$'}(cat "${'$'}other")" != "${'$'}UDC_NAME" ] || exit $STOCK_BINDING_CHANGED
      done
      printf '\n' > "${'$'}STOCK/UDC"
      printf '%s\n' "${'$'}UDC_NAME" > UDC
      [ "${'$'}(cat UDC)" = "${'$'}UDC_NAME" ] || exit 25
      for fn in $names; do
        if [ "${'$'}{fn%%.*}" = hid ]; then
          printf '%s=%s\n' "${'$'}fn" "${'$'}(cat "functions/${'$'}fn/dev")"
        fi
      done
    """.trimIndent() + "\n"
  }

  fun buildSeparateRestoreScript(gadgetDir: String, stockDir: String, udc: String, originalConfig: String? = null): String {
    val controllerProbe = buildSeparateControllerProbe(udc)
    require(gadgetDir.startsWith("gadgetfs_"))
    require(sanitizeGadgetName(gadgetDir) != sanitizeGadgetName(stockDir))
    require(originalConfig == null || originalConfig.matches(Regex("[a-z0-9_,]+")))
    val reapplyMode = originalConfig?.let { mode -> """
      # Reapply through Android's owner so FunctionFS/adbd is restarted as needed.
      setprop sys.usb.config none
      sleep 0.1
      setprop sys.usb.config ${shEscape(mode)}
      for attempt in 1 2 3 4 5 6 7 8 9 10 11 12 13 14 15 16; do
        [ "${'$'}(getprop sys.usb.state)" != ${shEscape(mode)} ] || break
        sleep 0.5
      done
      binding=${'$'}(cat "${'$'}STOCK/UDC")
      [ -z "${'$'}binding" ] || [ "${'$'}binding" = "${'$'}UDC_NAME" ] || exit $STOCK_BINDING_CHANGED
      if [ -z "${'$'}binding" ]; then printf '%s\n' "${'$'}UDC_NAME" > "${'$'}STOCK/UDC"; fi
    """.trimIndent() }.orEmpty()
    return """
      set -e
      ${stockGadgetLocation(stockDir)}
      STOCK="${'$'}G"
      BASE=${'$'}{STOCK%/*}
      OWN="${'$'}BASE/${sanitizeGadgetName(gadgetDir)}"
      UDC_NAME=${shEscape(udc)}
      (${controllerProbe}) || exit $STOCK_BINDING_CHANGED
      for other in "${'$'}BASE"/*/UDC; do
        [ "${'$'}other" = "${'$'}STOCK/UDC" ] || [ "${'$'}other" = "${'$'}OWN/UDC" ] ||
          [ "${'$'}(cat "${'$'}other")" != "${'$'}UDC_NAME" ] || exit $STOCK_BINDING_CHANGED
      done
      if [ -d "${'$'}OWN" ]; then
        binding=${'$'}(cat "${'$'}OWN/UDC")
        [ -z "${'$'}binding" ] || [ "${'$'}binding" = "${'$'}UDC_NAME" ] || exit $STOCK_BINDING_CHANGED
        if [ -n "${'$'}binding" ]; then printf '\n' > "${'$'}OWN/UDC"; fi
      fi
      binding=${'$'}(cat "${'$'}STOCK/UDC")
      [ -z "${'$'}binding" ] || [ "${'$'}binding" = "${'$'}UDC_NAME" ] || exit $STOCK_BINDING_CHANGED
      if [ -z "${'$'}binding" ]; then printf '%s\n' "${'$'}UDC_NAME" > "${'$'}STOCK/UDC"; fi
      [ "${'$'}(cat "${'$'}STOCK/UDC")" = "${'$'}UDC_NAME" ] || exit 25
      (${buildUnbindAndCleanupScript(gadgetDir)})
      $reapplyMode
    """.trimIndent() + "\n"
  }

  fun buildUnbindAndCleanupScript(gadgetDir: String): String {
    require(gadgetDir.startsWith("gadgetfs_"))
    val gadget = sanitizeGadgetName(gadgetDir)
    return """
      set -e
      G=""
      for base in /config/usb_gadget /sys/kernel/config/usb_gadget; do
        if [ -d "${'$'}base/$gadget" ]; then G="${'$'}base/$gadget"; break; fi
      done
      [ -n "${'$'}G" ] || exit 0
      binding=${'$'}(cat "${'$'}G/UDC") || exit 25
      if [ -n "${'$'}binding" ]; then printf '\n' > "${'$'}G/UDC"; fi
      [ -z "${'$'}(cat "${'$'}G/UDC")" ] || exit 25
      for link in "${'$'}G"/configs/c.1/*; do
        if [ -L "${'$'}link" ]; then rm "${'$'}link"; fi
      done
      $functionCleanup
      for fn in "${'$'}G"/functions/*; do remove_function "${'$'}fn"; done
      for dir in configs/c.1/strings/0x409 configs/c.1 strings/0x409; do
        if [ -d "${'$'}G/${'$'}dir" ]; then rmdir "${'$'}G/${'$'}dir"; fi
      done
      rmdir "${'$'}G"
    """.trimIndent() + "\n"
  }

  fun buildAttachToStockScript(
    profile: Configfs.ParsedProfile,
    gadgetDir: String,
    udc: String,
    originalUdc: String,
    usbDataMarker: String? = null,
  ): String {
    val names = Configfs.functionNames(profile.roleType, shared = true).joinToString(" ")
    val functions = Configfs.buildProfileFunctions(profile, shared = true)
    return """
      set -e
      ${stockGadgetLocation(gadgetDir)}
      UDC_NAME=${shEscape(udc)}
      ${usbDataFunctions(usbDataMarker)}
      $checkLiveStockSetup
      CURRENT_UDC=${'$'}(cat UDC) || exit $STOCK_BINDING_CHANGED
      if [ "${'$'}CURRENT_UDC" != ${shEscape(originalUdc)} ] ||
        { [ -n "${'$'}CURRENT_UDC" ] && [ "${'$'}CURRENT_UDC" != "${'$'}UDC_NAME" ]; }; then
        echo "Android changed the USB controller binding before setup" >&2
        exit $STOCK_BINDING_CHANGED
      fi
      set -- configs/*
      if [ "${'$'}#" -ne 1 ] || [ ! -d "${'$'}1" ]; then
        echo "Stock USB gadget must have exactly one configuration" >&2
        exit 25
      fi
      CFG="${'$'}1"
      if [ "${'$'}LIVE_SETUP" = 1 ]; then
        [ -n "${'$'}CURRENT_UDC" ] || exit $SETUP_NOT_STARTED
        for link in "${'$'}CFG"/*; do
          [ -L "${'$'}link" ] || continue
          target=${'$'}(readlink "${'$'}link") || exit $SETUP_NOT_STARTED
          case "${'$'}{target##*/}" in hid.*) exit $SETUP_NOT_STARTED ;; esac
        done
      fi
      $stockFunctionProbe
      if [ "${'$'}(stock_evidence .)" = unknown ]; then
        echo "The gadget no longer has recognizable Android stock USB functions" >&2
        exit $STOCK_BINDING_CHANGED
      fi
      check_controller_owner() {
        for other in ../*/UDC; do
          [ -f "${'$'}other" ] || continue
          owner=${'$'}{other%/UDC}
          [ "${'$'}{owner##*/}" != "${'$'}NAME" ] || continue
          binding=${'$'}(cat "${'$'}other") || return 1
          [ "${'$'}binding" != "${'$'}UDC_NAME" ] || return 1
        done
        return 0
      }
      check_controller_owner || exit $STOCK_BINDING_CHANGED
      for old in hid.gadgetfs0 hid.gadgetfs1 hid.gadgetfs2 acm.gadgetfs0 ccid.gadgetfs0 uvc.gadgetfs0; do
        if [ -L "${'$'}CFG/${'$'}old" ]; then
          echo "Existing GadgetFS links must be restored before creating a new layout" >&2
          exit 25
        fi
      done
      if [ -d functions/hid.gadgetfs2 ]; then rmdir functions/hid.gadgetfs2; fi
      # Prepare and validate descriptors while the stock functions are still available.
      $functions
      for fn in $names; do
        case "${'$'}fn" in
          hid.*)
            if [ "${'$'}LIVE_SETUP" = 1 ] &&
              [ "${'$'}(cat "functions/${'$'}fn/no_out_endpoint" 2>/dev/null)" != 1 ]; then
              echo "The kernel cannot configure input-only HID for connected setup" >&2
              exit $HOST_ATTACHED_REFUSED
            fi
            dev=${'$'}(cat "functions/${'$'}fn/dev") || exit 25
            case "${'$'}dev" in *:[0-9]*) ;; *) exit 25 ;; esac
            printf '%s=%s\n' "${'$'}fn" "${'$'}dev"
            ;;
        esac
      done
      restore_stock_on_error() {
        rc=${'$'}?
        trap - EXIT
        if [ "${'$'}rc" -ne 0 ] && [ "${'$'}(cat UDC)" = "" ] && usb_quiet; then
          for fn in hid.gadgetfs0 hid.gadgetfs1 hid.gadgetfs2 acm.gadgetfs0 ccid.gadgetfs0 uvc.gadgetfs0; do
            [ "${'$'}(cat UDC)" = "" ] && usb_quiet || break
            [ ! -L "${'$'}CFG/${'$'}fn" ] || rm "${'$'}CFG/${'$'}fn" || :
          done
          if [ -n "${'$'}CURRENT_UDC" ] && [ "${'$'}(cat UDC)" = "" ] && usb_quiet; then
            printf '%s\n' "${'$'}CURRENT_UDC" > UDC || :
          fi
        fi
        if [ "${'$'}rc" -ne 0 ] && [ "${'$'}LIVE_SETUP" = 1 ] && [ -f "${'$'}USB_DATA_MARKER" ] &&
          [ "${'$'}(usb_port_status)" = disabled-force ] && usb_controller_detached &&
          [ "${'$'}(cat UDC)" = "" ] && check_controller_owner; then
          any_hid_link=0
          for fn in $names; do
            if [ -L "${'$'}CFG/${'$'}fn" ]; then any_hid_link=1; break; fi
          done
          if [ "${'$'}any_hid_link" = 0 ]; then printf '%s\n' "${'$'}CURRENT_UDC" > UDC || :; fi
        fi
        resume_usb_data || exit $USB_DATA_RESTORE_FAILED
        exit "${'$'}rc"
      }
      trap restore_stock_on_error EXIT
      trap 'exit 1' HUP INT TERM
      if [ "${'$'}LIVE_SETUP" = 1 ]; then
        pause_usb_data || exit $HOST_ATTACHED_REFUSED
      else
        usb_quiet || exit $HOST_ATTACHED_REFUSED
      fi
      [ "${'$'}(cat UDC)" = "${'$'}CURRENT_UDC" ] || exit 25
      check_controller_owner || exit 25
      usb_controller_detached || exit $HOST_ATTACHED_REFUSED
      if [ -n "${'$'}CURRENT_UDC" ]; then
        printf '\n' > UDC
      fi
      for fn in $names; do
        ln -s "${'$'}G/functions/${'$'}fn" "${'$'}CFG/${'$'}fn"
      done
      if ! usb_controller_detached || { [ "${'$'}LIVE_SETUP" = 0 ] && ! usb_quiet; }; then
        echo "USB became active during preparation" >&2
        exit $HOST_ATTACHED_REFUSED
      fi
      if [ -z "${'$'}(cat UDC)" ]; then
        printf '%s\n' "${'$'}UDC_NAME" > UDC || [ "${'$'}(cat UDC)" = "${'$'}UDC_NAME" ]
      fi
      [ "${'$'}(cat UDC)" = "${'$'}UDC_NAME" ] || exit 25
    """.trimIndent() + "\n"
  }

  fun buildResumeUsbDataScript(marker: String): String = """
    ${usbDataFunctions(marker)}
    resume_usb_data
  """.trimIndent()

  private fun usbDataFunctions(marker: String?): String = """
    USB_DATA_MARKER=${shEscape(marker.orEmpty())}
    usb_port_status() {
      dumpsys -t 2 usb 2>/dev/null | sed -n 's/^[[:space:]]*usb_data_status=//p'
    }
    pause_usb_data() {
      [ -n "${'$'}USB_DATA_MARKER" ] && [ ! -e "${'$'}USB_DATA_MARKER" ] || return 1
      [ "${'$'}(usb_port_status)" = enabled ] || return 1
      (umask 077 && : > "${'$'}USB_DATA_MARKER") || return 1
      if ! svc usb enableUsbDataSignal false; then
        echo "Android rejected the request to pause USB data." >&2
        return 1
      fi
      count=0
      until usb_data_paused; do
        if [ "${'$'}count" -ge 15 ]; then
          echo "Android did not confirm that USB data was paused and the controller detached." >&2
          return 1
        fi
        count=${'$'}((count + 1))
        sleep 0.15
      done
    }
    usb_data_paused() {
      [ -n "${'$'}USB_DATA_MARKER" ] && [ -f "${'$'}USB_DATA_MARKER" ] &&
        [ "${'$'}(usb_port_status)" = disabled-force ] && usb_controller_detached
    }
    resume_usb_data() {
      [ -n "${'$'}USB_DATA_MARKER" ] && [ -f "${'$'}USB_DATA_MARKER" ] || return 0
      case "${'$'}(usb_port_status)" in
        enabled) ;;
        disabled-force) svc usb enableUsbDataSignal true || return 1 ;;
        *) return 1 ;;
      esac
      count=0
      until [ "${'$'}(usb_port_status)" = enabled ]; do
        [ "${'$'}count" -lt 15 ] || return 1
        count=${'$'}((count + 1))
        sleep 0.15
      done
      rm "${'$'}USB_DATA_MARKER"
    }
  """.trimIndent()

  private fun stockGadgetLocation(gadgetDir: String): String = """
    NAME=${shEscape(sanitizeGadgetName(gadgetDir))}
    G="/config/usb_gadget/${'$'}NAME"
    [ -d "${'$'}G" ] || G="/sys/kernel/config/usb_gadget/${'$'}NAME"
    cd "${'$'}G"
  """.trimIndent()

  private val stockLayoutProbe = """
    stock_layout() {
      for name in sys.usb.config sys.usb.state persist.sys.usb.config; do
        printf '%s=%s\n' "${'$'}name" "${'$'}(getprop "${'$'}name")"
      done
      for descriptor in UDC idVendor idProduct bcdUSB bcdDevice bDeviceClass bDeviceSubClass bDeviceProtocol \
        configs/*/bmAttributes configs/*/MaxPower; do
        [ -f "${'$'}descriptor" ] || continue
        value=${'$'}(cat "${'$'}descriptor") || return 1
        printf '%s=%s\n' "${'$'}descriptor" "${'$'}value"
      done
      for link in configs/*/*; do
        [ -L "${'$'}link" ] || continue
        target=${'$'}(readlink "${'$'}link") || return 1
        case "${'$'}{target##*/}" in hid.gadgetfs0|hid.gadgetfs1|hid.gadgetfs2|acm.gadgetfs0|ccid.gadgetfs0|uvc.gadgetfs0) continue ;; esac
        printf '%s=%s\n' "${'$'}link" "${'$'}target"
      done
    }
  """.trimIndent()

  fun buildReadStockLayoutScript(gadgetDir: String, liveUsbDataMarker: String? = null): String = """
    set -e
    export LC_ALL=C
    ${stockGadgetLocation(gadgetDir)}
    ${liveUsbDataMarker?.let { usbDataFunctions(it) + "\n" + checkLiveStockSetup }.orEmpty()}
    $stockLayoutProbe
    mode=${'$'}(svc usb getFunctions 2>/dev/null) || mode='?'
    case "${'$'}mode" in *[!a-z0-9_,]*) mode='?' ;; esac
    printf 'mode=%s\n' "${'$'}mode"
    if [ "${'$'}(usb_controller_state)" = configured ]; then printf 'host_configured=1\n'; fi
    stock_layout
  """.trimIndent()

  fun buildVerifyStockLayoutScript(gadgetDir: String, layout: String, usbDataMarker: String? = null): String {
    val reportedMode = layout.lineSequence().first().removePrefix("mode=")
    val hostWasConfigured = layout.lineSequence().any { it == "host_configured=1" }
    val rawExpectedLayout = layout.substringAfter('\n').removePrefix("host_configured=1\n")
    val stateWasUnreported = rawExpectedLayout.lineSequence().any { it == "sys.usb.state=" }
    val expectedLayout = if (stateWasUnreported) rawExpectedLayout.lineSequence()
      .filterNot { it.startsWith("sys.usb.state=") }.joinToString("\n") else rawExpectedLayout
    val configuredMode = layout.lineSequence().firstOrNull { it.startsWith("sys.usb.config=") }
      ?.substringAfter('=')?.split(',')?.filterNot { it == "adb" || it == "none" }?.joinToString(",")
    val originalMode = reportedMode.takeUnless { it.isEmpty() || it == "?" } ?: configuredMode ?: reportedMode
    val powerAttributes = layout.lineSequence().mapNotNull { line ->
      val path = line.substringBefore('=')
      val value = line.substringAfter('=', "")
      val attribute = Regex("""configs/[A-Za-z0-9._-]+/(MaxPower|bmAttributes)""")
        .matchEntire(path)?.groupValues?.get(1) ?: return@mapNotNull null
      val valid = when (attribute) {
        "MaxPower" -> value.toIntOrNull()?.let { it in 0..2040 } == true
        else -> value in setOf("0x80", "0xa0", "0xc0", "0xe0")
      }
      if (valid) "restore_power_attribute ${shEscape(path)} ${shEscape(value)} || exit ${'$'}?" else null
    }.joinToString("\n")
    return """
    set -e
    export LC_ALL=C
    ${stockGadgetLocation(gadgetDir)}
    $stockLayoutProbe
    ${usbDataFunctions(usbDataMarker)}
    EXPECTED=${shEscape(expectedLayout)}
    ORIGINAL_MODE=${shEscape(originalMode)}
    verification_layout() {
      ${if (stateWasUnreported) "stock_layout | sed '/^sys[.]usb[.]state=/d'" else "stock_layout"}
    }
    matches_baseline() {
      actual=${'$'}(verification_layout) && [ "${'$'}actual" = "${'$'}EXPECTED" ]
    }
    verify_host_connection() {
      [ "${if (hostWasConfigured) 1 else 0}" = 1 ] || exit 0
      for attempt in ${ (1..30).joinToString(" ") }; do
        if ! usb_cable_present || [ "${'$'}(usb_controller_state)" = configured ]; then exit 0; fi
        sleep 0.5
      done
      echo "Android USB settings match, but the USB host connection has not returned." >&2
      exit $USB_LINK_NOT_RESTORED
    }
    without_power_attributes() {
      sed -e '/^configs\/[^/]*\/MaxPower=/d' -e '/^configs\/[^/]*\/bmAttributes=/d'
    }
    only_power_differs() {
      actual=${'$'}(verification_layout) || return 1
      [ "${'$'}(printf '%s\n' "${'$'}actual" | without_power_attributes)" = "${'$'}EXPECTED_WITHOUT_POWER" ]
    }
    restore_power_attribute() {
      [ -f "${'$'}1" ] && [ ! -L "${'$'}1" ] || return 25
      actual=${'$'}(cat "${'$'}1") || return 25
      [ "${'$'}actual" != "${'$'}2" ] || return 0
      usb_quiet || usb_data_paused || return $HOST_ATTACHED_REFUSED
      printf '%s\n' "${'$'}2" > "${'$'}1" || return 25
    }
    finish_verification() {
      rc=${'$'}?
      trap - EXIT
      resume_usb_data || exit $USB_DATA_RESTORE_FAILED
      exit "${'$'}rc"
    }
    if matches_baseline; then verify_host_connection; fi
    $refuseLiveLegacyUsbMutation
    EXPECTED_WITHOUT_POWER=${'$'}(printf '%s\n' "${'$'}EXPECTED" | without_power_attributes)
    if ! only_power_differs; then
      case "${'$'}ORIGINAL_MODE" in
        *[!a-z0-9_,]*) ;;
        '') svc usb setFunctions || : ;;
        *) svc usb setFunctions "${'$'}ORIGINAL_MODE" || : ;;
      esac
      for attempt in 1 2 3 4 5 6 7 8 9 10 11 12; do
        if matches_baseline; then verify_host_connection; fi
        if only_power_differs; then break; fi
        sleep 0.5
      done
    fi
    if only_power_differs; then
      trap finish_verification EXIT
      paused=0
      if ! usb_quiet; then
        pause_usb_data || exit $HOST_ATTACHED_REFUSED
        paused=1
      fi
      only_power_differs || exit 25
      $powerAttributes
      resume_usb_data || exit $USB_DATA_RESTORE_FAILED
      if [ "${'$'}paused" = 1 ]; then sleep 0.25; fi
      if matches_baseline; then verify_host_connection; fi
      if only_power_differs && ! usb_quiet; then exit $HOST_ATTACHED_REFUSED; fi
    fi
    echo "Android has not restored the USB layout captured before enabling" >&2
    actual=${'$'}(stock_layout) || exit 25
    { printf '%s\n\n' "${'$'}EXPECTED"; printf '%s\n' "${'$'}actual"; } |
      awk -F= '/^$/ { live=1; next }
        !live { expected[${'$'}1]=${'$'}0; next }
        { if (!(${'$'}1 in expected) || expected[${'$'}1] != ${'$'}0) print "Changed: " ${'$'}1; delete expected[${'$'}1] }
        END { for (field in expected) print "Missing: " field }' >&2
    exit 25
    """.trimIndent()
  }

  fun buildStockUsbTransaction(udc: String, operation: String): String = """
    UDC_NAME=${shEscape(udc)}
    usb_controller_state() {
      cat "/sys/class/udc/${'$'}UDC_NAME/state" 2>/dev/null
    }
    usb_controller_detached() {
      [ "${'$'}(usb_controller_state)" = "not attached" ]
    }
    usb_cable_present() {
      for partner in /sys/class/typec/*-partner; do
        [ ! -e "${'$'}partner" ] || return 0
      done
      for signal in present online; do
        [ "${'$'}(cat "/sys/class/power_supply/usb/${'$'}signal" 2>/dev/null)" != 1 ] || return 0
      done
      return 1
    }
    usb_quiet() {
      usb_controller_detached && ! usb_cable_present
    }
    $operation
  """.trimIndent()

  fun buildRestoreStockScript(gadgetDir: String, originalUdc: String, usbDataMarker: String? = null): String = """
    set -e
    ${stockGadgetLocation(gadgetDir)}
    ${usbDataFunctions(usbDataMarker)}
    ORIGINAL_UDC=${shEscape(originalUdc)}
    CURRENT_UDC=${'$'}(cat UDC)
    if [ -n "${'$'}CURRENT_UDC" ] && [ "${'$'}CURRENT_UDC" != "${'$'}UDC_NAME" ]; then
      exit 25
    fi
    $functionCleanup
    ARTIFACTS=0
    for fn in functions/hid.gadgetfs0 functions/hid.gadgetfs1 functions/hid.gadgetfs2 functions/acm.gadgetfs0 functions/ccid.gadgetfs0 functions/uvc.gadgetfs0; do
      if [ -d "${'$'}fn" ]; then ARTIFACTS=1; break; fi
    done
    if [ "${'$'}ARTIFACTS" -eq 0 ] && [ "${'$'}CURRENT_UDC" = "${'$'}ORIGINAL_UDC" ]; then
      exit 0
    fi
    $refuseLiveLegacyUsbMutation
    can_restore_binding() {
      usb_quiet || usb_data_paused
    }
    finish_restoration() {
      rc=${'$'}?
      trap - EXIT
      if [ "${'$'}BINDING_CHECK_NEEDED" = 1 ]; then
        BOUND_UDC=${'$'}(cat UDC) || rc=25
        if [ -n "${'$'}ORIGINAL_UDC" ] && [ -z "${'$'}BOUND_UDC" ]; then
          if can_restore_binding; then
            printf '%s\n' "${'$'}ORIGINAL_UDC" > UDC || :
          fi
          BOUND_UDC=${'$'}(cat UDC) || rc=25
        fi
        if [ "${'$'}BOUND_UDC" != "${'$'}ORIGINAL_UDC" ]; then
          echo "Android changed the USB controller binding during restoration" >&2
          rc=25
        fi
      fi
      resume_usb_data || exit $USB_DATA_RESTORE_FAILED
      exit "${'$'}rc"
    }
    set --
    for link in configs/*/hid.gadgetfs0 configs/*/hid.gadgetfs1 configs/*/hid.gadgetfs2 configs/*/acm.gadgetfs0 configs/*/ccid.gadgetfs0 configs/*/uvc.gadgetfs0; do
      if [ -L "${'$'}link" ]; then set -- "${'$'}@" "${'$'}link"; fi
    done
    BINDING_CHECK_NEEDED=0
    trap finish_restoration EXIT
    trap 'exit 1' HUP INT TERM
    if ! usb_quiet; then
      [ -n "${'$'}ORIGINAL_UDC" ] && [ "${'$'}CURRENT_UDC" = "${'$'}ORIGINAL_UDC" ] || exit $HOST_ATTACHED_REFUSED
      for link in configs/*/*; do
        [ -L "${'$'}link" ] || continue
        target=${'$'}(readlink "${'$'}link") || exit $HOST_ATTACHED_REFUSED
        case "${'$'}{target##*/}" in
          hid.gadgetfs0|hid.gadgetfs1|hid.gadgetfs2|acm.gadgetfs0|ccid.gadgetfs0|uvc.gadgetfs0)
            case "${'$'}{link##*/}" in
              hid.*) [ "${'$'}(cat "${'$'}link/no_out_endpoint" 2>/dev/null)" = 1 ] || exit $HOST_ATTACHED_REFUSED ;;
            esac
            ;;
          hid.*) exit $HOST_ATTACHED_REFUSED ;;
        esac
      done
      pause_usb_data || exit $HOST_ATTACHED_REFUSED
    fi
    can_restore_binding || exit $HOST_ATTACHED_REFUSED
    [ "${'$'}(cat UDC)" = "${'$'}CURRENT_UDC" ] || exit 25
    BINDING_CHECK_NEEDED=1
    if [ "${'$'}#" -gt 0 ]; then
      if [ -n "${'$'}CURRENT_UDC" ]; then
        printf '\n' > UDC
      fi
      [ -z "${'$'}(cat UDC)" ] || exit 25
      rm "${'$'}@"
    fi
    for fn in functions/hid.gadgetfs0 functions/hid.gadgetfs1 functions/hid.gadgetfs2 functions/acm.gadgetfs0 functions/ccid.gadgetfs0 functions/uvc.gadgetfs0; do
      remove_function "${'$'}fn"
    done
  """.trimIndent() + "\n"

  internal fun shEscape(s: String): String {
    return "'" + s.replace("'", "'\"'\"'") + "'"
  }

  private fun sanitizeGadgetName(name: String): String {
    val cleaned = name.trim().ifEmpty { "gadgetfs" }
    return cleaned.replace(Regex("[^a-zA-Z0-9._-]"), "_")
  }
}
