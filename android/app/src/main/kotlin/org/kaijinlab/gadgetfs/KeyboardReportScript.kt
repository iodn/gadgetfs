package org.kaijinlab.gadgetfs

import java.util.Locale

internal object KeyboardReportScript {
    const val MAX_CHARACTERS = 16

    fun build(path: String, reports: List<ByteArray>, delaysUs: List<Int>): String {
        require(reports.isNotEmpty() && reports.all { it.size == 8 })
        fun escaped(bytes: ByteArray) = bytes.joinToString("") {
            String.format(Locale.US, "\\%03o", it.toInt() and 0xff)
        }
        val release = escaped(ByteArray(8))
        val writes = reports.mapIndexed { index, report ->
            val delay = delaysUs.getOrNull(index)?.takeIf { index < reports.lastIndex && it > 0 }
            "printf '" + escaped(report) + "' >&3\n" +
                (delay?.let { "if [ -n \"${'$'}USLP\" ]; then ${'$'}USLP $it; else sleep 0.01; fi\n" } ?: "")
        }.joinToString("")
        return """
            set -e
            P=${UsbSessionScripts.shEscape(path)}
            test -c "${'$'}P"
            USLP=""
            if command -v toybox >/dev/null 2>&1 && toybox usleep 1 >/dev/null 2>&1; then
              USLP="toybox usleep"
            elif command -v usleep >/dev/null 2>&1; then
              USLP="usleep"
            fi
            exec 3> "${'$'}P"
            release_keys() { printf '$release' >&3; }
            trap release_keys EXIT
            trap 'exit 143' TERM HUP
            trap 'exit 130' INT
            $writes
        """.trimIndent()
    }

    fun bounded(script: String): String =
        "timeout -k 1 8 sh -c " + UsbSessionScripts.shEscape(script)
}
