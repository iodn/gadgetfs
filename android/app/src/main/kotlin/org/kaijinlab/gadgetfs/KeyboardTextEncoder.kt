package org.kaijinlab.gadgetfs

import java.text.Normalizer

/** Literal text never passes through named-key parsing or silent transliteration. */
internal object KeyboardTextEncoder {
    fun encode(text: String, layout: Int): List<List<KeyStroke>> {
        require(KeyboardLayout.getAllLayouts().any { it.first == layout }) { "Unknown keyboard layout." }
        require(text.length <= 8192) { "Text is limited to 8192 characters per send." }
        val mapper = KeyboardMapper(layout)
        val normalized = Normalizer.normalize(text.replace("\r\n", "\n"), Normalizer.Form.NFC)
        return normalized.map { ch ->
            mapper.getStrokeForChar(ch)?.let { return@map listOf(it) }
            val decomposed = Normalizer.normalize(ch.toString(), Normalizer.Form.NFD)
            val accent = if (decomposed.length == 2) when (decomposed[1]) {
                '\u0300' -> '`'
                '\u0301' -> '\u00b4'
                '\u0302' -> '^'
                '\u0303' -> '~'
                '\u0308' -> '\u00a8'
                else -> null
            } else null
            val dead = accent?.let(mapper::getStrokeForChar)
            val base = decomposed.firstOrNull()?.let(mapper::getStrokeForChar)
            require(dead?.terminatorKeyCode != null && base != null) {
                "Unsupported character U+" + ch.code.toString(16).uppercase().padStart(4, '0') +
                    " for " + KeyboardLayout.getLayoutName(layout) + ". No text was sent."
            }
            listOf(KeyStroke(dead.modifiers, dead.keyCode), base)
        }
    }

    fun reports(strokes: List<KeyStroke>): List<ByteArray> = buildList {
        fun report(mods: Int = 0, key: Int = 0) = byteArrayOf(
            mods.toByte(), 0, key.toByte(), 0, 0, 0, 0, 0)
        add(report())
        for (stroke in strokes) {
            add(report(stroke.modifiers, stroke.keyCode))
            add(report())
            stroke.terminatorKeyCode?.let {
                add(report(key = it))
                add(report())
            }
        }
    }
}
