package app.metro.launcher.lan

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test

/** Bug caught: wrong Reed–Solomon bytes, format bits or module placement make the code unscannable. */
class QrEncoderTest {

    /** ISO/IEC 18004 Annex C, Table C.1: the 15 format bits for level L, masks 0–7 (after the 0x5412 XOR). */
    @Test fun formatBitsMatchTheSpecTableForLevelL() {
        val expected = listOf(
            "111011111000100", "111001011110011", "111110110101010", "111100010011101",
            "110011000101111", "110001100011000", "110110001000001", "110100101110110",
        )
        expected.forEachIndexed { mask, bits ->
            assertEquals("mask $mask", bits.toInt(2), QrEncoder.formatBits(mask))
        }
    }

    /** The well-known "HELLO WORLD" 1-M example: 16 data codewords give these 10 error-correction codewords. */
    @Test fun reedSolomonMatchesHelloWorldReference() {
        val data = bytes(32, 91, 11, 120, 209, 114, 220, 77, 67, 64, 236, 17, 236, 17, 236, 17)
        assertArrayEquals(bytes(196, 35, 39, 119, 235, 215, 231, 226, 93, 23), QrEncoder.reedSolomon(data, 10))
    }

    /** "A" in version 1-L byte mode: 0100 | 00000001 | 01000001 | 0000, then 0xEC/0x11 padding to 19 codewords. */
    @Test fun byteModeBitstreamAndPadding() {
        val expected = bytes(0x40, 0x14, 0x10, 0xEC, 0x11, 0xEC, 0x11, 0xEC, 0x11, 0xEC, 0x11, 0xEC, 0x11, 0xEC, 0x11, 0xEC, 0x11, 0xEC, 0x11)
        assertArrayEquals(expected, QrEncoder.dataCodewords("A".toByteArray(), 19))
    }

    /**
     * Reads every symbol back the way a scanner does: both format copies agree and are valid L codes, and the
     * unmasked codewords are exactly the data bitstream followed by its Reed–Solomon block.
     */
    @Test fun encodedSymbolsReadBackForEveryVersion() {
        val lengths = mapOf(1 to 17, 2 to 32, 3 to 53, 4 to 78, 5 to 106)
        for ((version, length) in lengths) {
            val text = "http://192.168.1.20:41234/".padEnd(length, 'x').take(length)
            val qr = QrEncoder.encode(text)!!
            assertEquals("version for $length bytes", 17 + 4 * version, qr.size)
            val size = qr.size
            fun dark(r: Int, c: Int) = qr.dark[r * size + c]

            var copy1 = 0
            val copy1Cells = (0..5).map { it to 8 } + listOf(7 to 8, 8 to 8, 8 to 7) + (9..14).map { 8 to 14 - it }
            copy1Cells.forEachIndexed { i, (r, c) -> if (dark(r, c)) copy1 = copy1 or (1 shl i) }
            var copy2 = 0
            val copy2Cells = (0..7).map { 8 to size - 1 - it } + (8..14).map { size - 15 + it to 8 }
            copy2Cells.forEachIndexed { i, (r, c) -> if (dark(r, c)) copy2 = copy2 or (1 shl i) }
            assertEquals(copy1, copy2)
            val mask = (0..7).single { QrEncoder.formatBits(it) == copy1 }
            assertEquals("dark module", true, dark(size - 8, 8))

            val bytes = text.toByteArray()
            val data = QrEncoder.dataCodewords(bytes, QrEncoder.dataCodewords(version))
            val expected = data + QrEncoder.reedSolomon(data, TOTAL[version - 1] - data.size)
            assertArrayEquals("version $version", expected, readCodewords(qr.dark, size, version, mask, expected.size))
        }
    }

    // ---- an independent reader: function-module map and zigzag written from the spec, not shared with the encoder ----

    private fun readCodewords(m: BooleanArray, size: Int, version: Int, mask: Int, count: Int): ByteArray {
        fun isFunction(r: Int, c: Int): Boolean {
            if (r == 6 || c == 6) return true
            if (r <= 8 && c <= 8) return true                // top-left finder, separator, format
            if (r <= 8 && c >= size - 8) return true         // top-right finder, separator, format
            if (r >= size - 8 && c <= 8) return true         // bottom-left finder, separator, format, dark module
            if (version >= 2 && r in size - 9..size - 5 && c in size - 9..size - 5) return true
            return false
        }
        val out = ByteArray(count)
        var bit = 0
        var col = size - 1
        var upward = true
        while (col > 0 && bit < count * 8) {
            if (col == 6) col--
            for (step in 0 until size) {
                val r = if (upward) size - 1 - step else step
                for (c in intArrayOf(col, col - 1)) {
                    if (isFunction(r, c) || bit >= count * 8) continue
                    val value = m[r * size + c] xor QrEncoder.maskBit(mask, r, c)
                    if (value) out[bit / 8] = (out[bit / 8].toInt() or (0x80 shr (bit % 8))).toByte()
                    bit++
                }
            }
            upward = !upward
            col -= 2
        }
        return out
    }

    private fun bytes(vararg v: Int) = ByteArray(v.size) { v[it].toByte() }

    private companion object {
        val TOTAL = intArrayOf(26, 44, 70, 100, 134)
    }
}
