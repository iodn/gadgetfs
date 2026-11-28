package org.kaijinlab.gadgetfs

import java.util.Locale

object HidSpec {
    /* Standard boot mouse with wheel: buttons + X + Y + Wheel */
    val MOUSE_REPORT_DESC: ByteArray = byteArrayOf(
        0x05, 0x01, /* Usage Page (Generic Desktop) */
        0x09, 0x02, /* Usage (Mouse) */
        0xA1.toByte(), 0x01, /* Collection (Application) */
        0x09, 0x01, /* Usage (Pointer) */
        0xA1.toByte(), 0x00, /* Collection (Physical) */
        0x05, 0x09, /* Usage Page (Button) */
        0x19, 0x01, /* Usage Minimum (1) */
        0x29, 0x03, /* Usage Maximum (3) */
        0x15, 0x00, /* Logical Minimum (0) */
        0x25, 0x01, /* Logical Maximum (1) */
        0x95.toByte(), 0x03, /* Report Count (3) */
        0x75, 0x01, /* Report Size (1) */
        0x81.toByte(), 0x02, /* Input (Data,Var,Abs) */
        0x95.toByte(), 0x01, /* Report Count (1) */
        0x75, 0x05, /* Report Size (5) */
        0x81.toByte(), 0x03, /* Input (Const,Var,Abs) Padding */
        0x05, 0x01, /* Usage Page (Generic Desktop) */
        0x09, 0x30, /* Usage (X) */
        0x09, 0x31, /* Usage (Y) */
        0x09, 0x38, /* Usage (Wheel) */
        0x15, 0x81.toByte(), /* Logical Minimum (-127) */
        0x25, 0x7F, /* Logical Maximum (127) */
        0x75, 0x08, /* Report Size (8) */
        0x95.toByte(), 0x03, /* Report Count (3) */
        0x81.toByte(), 0x06, /* Input (Data,Var,Rel) */
        0xC0.toByte(), /* End Collection */
        0xC0.toByte(), /* End Collection */
    )

    /* FIDO CTAP (U2F): 64-byte IN/OUT reports, Usage Page 0xF1D0 */
    val CTAP_REPORT_DESC: ByteArray = byteArrayOf(
        0x06, 0xD0.toByte(), 0xF1.toByte(), /* Usage Page (FIDO Alliance 0xF1D0) */
        0x09, 0x01,                         /* Usage (0x01) */
        0xA1.toByte(), 0x01,                /* Collection (Application) */
        0x09, 0x20,                         /* Usage (0x20 - Data In) */
        0x15, 0x00,                         /* Logical Minimum (0) */
        0x26, 0xFF.toByte(), 0x00,          /* Logical Maximum (255) */
        0x75, 0x08,                         /* Report Size (8) */
        0x95.toByte(), 0x40,                /* Report Count (64) */
        0x81.toByte(), 0x02,                /* Input (Data,Var,Abs) */
        0x09, 0x21,                         /* Usage (0x21 - Data Out) */
        0x15, 0x00,                         /* Logical Minimum (0) */
        0x26, 0xFF.toByte(), 0x00,          /* Logical Maximum (255) */
        0x75, 0x08,                         /* Report Size (8) */
        0x95.toByte(), 0x40,                /* Report Count (64) */
        0x91.toByte(), 0x02,                /* Output (Data,Var,Abs) */
        0xC0.toByte(),                      /* End Collection */
    )

    /* Standard boot keyboard: 8-byte report */
    val KEYBOARD_REPORT_DESC: ByteArray = byteArrayOf(
        0x05, 0x01, /* Usage Page (Generic Desktop) */
        0x09, 0x06, /* Usage (Keyboard) */
        0xA1.toByte(), 0x01, /* Collection (Application) */
        0x05, 0x07, /* Usage Page (Key Codes) */
        0x19, 0xE0.toByte(), /* Usage Minimum (224) */
        0x29, 0xE7.toByte(), /* Usage Maximum (231) */
        0x15, 0x00, /* Logical Minimum (0) */
        0x25, 0x01, /* Logical Maximum (1) */
        0x75, 0x01, /* Report Size (1) */
        0x95.toByte(), 0x08, /* Report Count (8) */
        0x81.toByte(), 0x02, /* Input (Data,Var,Abs) */
        0x95.toByte(), 0x01, /* Report Count (1) */
        0x75, 0x08, /* Report Size (8) */
        0x81.toByte(), 0x03, /* Input (Const,Var,Abs) */
        0x95.toByte(), 0x05, /* Report Count (5) */
        0x75, 0x01, /* Report Size (1) */
        0x05, 0x08, /* Usage Page (LEDs) */
        0x19, 0x01, /* Usage Minimum (1) */
        0x29, 0x05, /* Usage Maximum (5) */
        0x91.toByte(), 0x02, /* Output (Data,Var,Abs) */
        0x95.toByte(), 0x01, /* Report Count (1) */
        0x75, 0x03, /* Report Size (3) */
        0x91.toByte(), 0x03, /* Output (Const,Var,Abs) */
        0x95.toByte(), 0x06, /* Report Count (6) */
        0x75, 0x08, /* Report Size (8) */
        0x15, 0x00, /* Logical Minimum (0) */
        0x25, 0x65, /* Logical Maximum (101) */
        0x05, 0x07, /* Usage Page (Key Codes) */
        0x19, 0x00, /* Usage Minimum (0) */
        0x29, 0x65, /* Usage Maximum (101) */
        0x81.toByte(), 0x00, /* Input (Data,Array) */
        0xC0.toByte(), /* End Collection */
    )


    /**
     * Existing API: maps a *named* key label to a HID usage id (no modifiers).
     * Keep this for single-key actions (ENTER, TAB, BACKSPACE, etc).
     */
    fun keyCodeFor(label: String): Int? {
        val k = label.trim().uppercase(Locale.US)
        if (k.length == 1) {
            val c = k[0]
            if (c in 'A'..'Z') {
                return 0x04 + (c.code - 'A'.code)
            }
            if (c in '0'..'9') {
                return when (c) {
                    '1' -> 0x1E
                    '2' -> 0x1F
                    '3' -> 0x20
                    '4' -> 0x21
                    '5' -> 0x22
                    '6' -> 0x23
                    '7' -> 0x24
                    '8' -> 0x25
                    '9' -> 0x26
                    '0' -> 0x27
                    else -> null
                }
            }
        }
        return when (k) {
            "ENTER" -> 0x28
            "ESC", "ESCAPE" -> 0x29
            "BACKSPACE" -> 0x2A
            "TAB" -> 0x2B
            "SPACE" -> 0x2C
            "DELETE", "DEL" -> 0x4C
            "UP" -> 0x52
            "DOWN" -> 0x51
            "LEFT" -> 0x50
            "RIGHT" -> 0x4F
            else -> null
        }
    }

}
