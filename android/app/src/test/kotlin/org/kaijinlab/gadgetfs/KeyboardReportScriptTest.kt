package org.kaijinlab.gadgetfs

import java.io.File
import java.nio.file.Files
import java.util.concurrent.TimeUnit
import org.junit.Assert.*
import org.junit.Test

class KeyboardReportScriptTest {
    private val down = byteArrayOf(0, 0, 4, 0, 0, 0, 0, 0)
    private val up = ByteArray(8)

    private fun runFixture(interrupt: Boolean): Pair<Int, ByteArray> {
        val directory = Files.createTempDirectory("keyboard-report").toFile()
        try {
            val target = File(directory, "reports with ' quote").apply { createNewFile() }
            var script = KeyboardReportScript.build(target.path, listOf(down, up), emptyList())
                .replace("test -c ", "test -f ")
            if (interrupt) {
                script = script.replace(
                    "printf '\\000\\000\\004\\000\\000\\000\\000\\000' >&3",
                    "printf '\\000\\000\\004\\000\\000\\000\\000\\000' >&3\nkill -TERM ${'$'}${'$'}")
            }
            val process = ProcessBuilder("/bin/sh", "-c", KeyboardReportScript.bounded(script))
                .redirectErrorStream(true).start()
            try {
                assertTrue(process.waitFor(5, TimeUnit.SECONDS))
                val output = process.inputStream.bufferedReader().readText()
                assertEquals(output, if (interrupt) 143 else 0, process.exitValue())
                return process.exitValue() to target.readBytes()
            } finally {
                process.destroyForcibly()
            }
        } finally {
            directory.deleteRecursively()
        }
    }

    @Test fun normalCompletionWritesExactReportsAndReleasesKeys() {
        assertArrayEquals(down + up + up, runFixture(false).second)
    }

    @Test fun terminationReleasesHeldKeyWithoutReplayingInput() {
        assertArrayEquals(down + up, runFixture(true).second)
    }

    @Test fun boundedWorkerHasAHardKillFallback() {
        assertTrue(KeyboardReportScript.bounded("exit 0").startsWith("timeout -k 1 8 sh -c "))
        assertTrue(KeyboardReportScript.MAX_CHARACTERS <= 16)
    }

    @Test fun rejectsPartialReportsBeforeStartingAWorker() {
        assertThrows(IllegalArgumentException::class.java) {
            KeyboardReportScript.build("/dev/hidg0", listOf(byteArrayOf(4)), emptyList())
        }
    }
}
