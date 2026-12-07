package app.metro.core.lan

import kotlin.math.abs

/** Row-major QR matrix, no quiet zone. */
class QrMatrix(val size: Int, val dark: BooleanArray)

/**
 * Shared ISO/IEC 18004 QR Code encoder (byte mode, ECC level L, versions 1–5) used by both `:app` (LAN setup) and
 * `:phone` (LAN QR Cross-Phone Instant Clone). Zero external dependencies.
 */
object QrEncoder {
    private val TOTAL = intArrayOf(26, 44, 70, 100, 134)
    private val EC = intArrayOf(7, 10, 15, 20, 26)
    private const val ECC_L_BITS = 0b01
    const val MAX_BYTES = 106

    fun encode(text: String): QrMatrix? {
        val bytes = text.toByteArray(Charsets.UTF_8)
        val version = (1..5).firstOrNull { bytes.size <= dataCodewords(it) - 2 } ?: return null
        val data = dataCodewords(bytes, dataCodewords(version))
        val codewords = data + reedSolomon(data, EC[version - 1])
        val size = 17 + 4 * version
        val function = BooleanArray(size * size)
        val base = BooleanArray(size * size)
        drawFunctionPatterns(base, function, size, version)
        placeCodewords(base, function, size, codewords)

        var best: BooleanArray? = null
        var bestPenalty = Int.MAX_VALUE
        for (mask in 0..7) {
            val candidate = base.copyOf()
            applyMask(candidate, function, size, mask)
            drawFormatBits(candidate, size, mask)
            val p = penalty(candidate, size)
            if (p < bestPenalty) {
                bestPenalty = p
                best = candidate
            }
        }
        return QrMatrix(size, best!!)
    }

    fun dataCodewords(version: Int): Int = TOTAL[version - 1] - EC[version - 1]

    fun dataCodewords(bytes: ByteArray, capacity: Int): ByteArray {
        val out = ByteArray(capacity)
        var bit = 0
        fun put(value: Int, count: Int) {
            for (i in count - 1 downTo 0) {
                if ((value ushr i) and 1 != 0) out[bit ushr 3] = (out[bit ushr 3].toInt() or (0x80 ushr (bit and 7))).toByte()
                bit++
            }
        }
        put(0b0100, 4)
        put(bytes.size, 8)
        for (b in bytes) put(b.toInt() and 0xFF, 8)
        bit += minOf(4, capacity * 8 - bit)
        var index = (bit + 7) ushr 3
        var pad = 0xEC
        while (index < capacity) {
            out[index++] = pad.toByte()
            pad = pad xor (0xEC xor 0x11)
        }
        return out
    }

    private val EXP = IntArray(512)
    private val LOG = IntArray(256)

    init {
        var x = 1
        for (i in 0 until 255) {
            EXP[i] = x
            LOG[x] = i
            x = x shl 1
            if (x and 0x100 != 0) x = x xor 0x11D
        }
        for (i in 255 until 512) EXP[i] = EXP[i - 255]
    }

    fun gfMul(a: Int, b: Int): Int = if (a == 0 || b == 0) 0 else EXP[LOG[a] + LOG[b]]

    fun generator(degree: Int): IntArray {
        var poly = intArrayOf(1)
        for (i in 0 until degree) {
            val next = IntArray(poly.size + 1)
            for (j in poly.indices) {
                next[j] = next[j] xor poly[j]
                next[j + 1] = next[j + 1] xor gfMul(poly[j], EXP[i])
            }
            poly = next
        }
        return poly
    }

    fun reedSolomon(data: ByteArray, ecCount: Int): ByteArray {
        val gen = generator(ecCount)
        val rem = IntArray(ecCount)
        for (b in data) {
            val factor = (b.toInt() and 0xFF) xor rem[0]
            for (i in 0 until ecCount - 1) rem[i] = rem[i + 1] xor gfMul(gen[i + 1], factor)
            rem[ecCount - 1] = gfMul(gen[ecCount], factor)
        }
        return ByteArray(ecCount) { rem[it].toByte() }
    }

    fun formatBits(mask: Int): Int {
        val data = (ECC_L_BITS shl 3) or mask
        var rem = data shl 10
        for (i in 14 downTo 10) if ((rem ushr i) and 1 != 0) rem = rem xor (0x537 shl (i - 10))
        return ((data shl 10) or rem) xor 0x5412
    }

    private fun set(m: BooleanArray, f: BooleanArray, size: Int, row: Int, col: Int, dark: Boolean) {
        m[row * size + col] = dark
        f[row * size + col] = true
    }

    private fun drawFunctionPatterns(m: BooleanArray, f: BooleanArray, size: Int, version: Int) {
        for (i in 0 until size) {
            set(m, f, size, 6, i, i % 2 == 0)
            set(m, f, size, i, 6, i % 2 == 0)
        }
        finder(m, f, size, 3, 3)
        finder(m, f, size, 3, size - 4)
        finder(m, f, size, size - 4, 3)
        if (version >= 2) {
            val c = size - 7
            for (dr in -2..2) for (dc in -2..2) {
                set(m, f, size, c + dr, c + dc, maxOf(abs(dr), abs(dc)) != 1)
            }
        }
        for (i in 0..8) {
            f[8 * size + i] = true
            f[i * size + 8] = true
        }
        for (i in 0 until 8) {
            f[8 * size + size - 1 - i] = true
            f[(size - 1 - i) * size + 8] = true
        }
        set(m, f, size, size - 8, 8, true)
    }

    private fun finder(m: BooleanArray, f: BooleanArray, size: Int, row: Int, col: Int) {
        for (dr in -4..4) for (dc in -4..4) {
            val r = row + dr
            val c = col + dc
            if (r !in 0 until size || c !in 0 until size) continue
            val d = maxOf(abs(dr), abs(dc))
            set(m, f, size, r, c, d != 2 && d != 4)
        }
    }

    private fun placeCodewords(m: BooleanArray, f: BooleanArray, size: Int, codewords: ByteArray) {
        val bits = codewords.size * 8
        var i = 0
        var right = size - 1
        while (right >= 1) {
            if (right == 6) right = 5
            val upward = ((right + 1) and 2) == 0
            for (vert in 0 until size) {
                val row = if (upward) size - 1 - vert else vert
                for (j in 0..1) {
                    val col = right - j
                    val idx = row * size + col
                    if (!f[idx] && i < bits) {
                        m[idx] = (codewords[i ushr 3].toInt() ushr (7 - (i and 7))) and 1 != 0
                        i++
                    }
                }
            }
            right -= 2
        }
    }

    fun maskBit(mask: Int, row: Int, col: Int): Boolean = when (mask) {
        0 -> (row + col) % 2 == 0
        1 -> row % 2 == 0
        2 -> col % 3 == 0
        3 -> (row + col) % 3 == 0
        4 -> (row / 2 + col / 3) % 2 == 0
        5 -> (row * col) % 2 + (row * col) % 3 == 0
        6 -> ((row * col) % 2 + (row * col) % 3) % 2 == 0
        else -> ((row + col) % 2 + (row * col) % 3) % 2 == 0
    }

    private fun applyMask(m: BooleanArray, f: BooleanArray, size: Int, mask: Int) {
        for (r in 0 until size) for (c in 0 until size) {
            val idx = r * size + c
            if (!f[idx] && maskBit(mask, r, c)) m[idx] = !m[idx]
        }
    }

    private fun drawFormatBits(m: BooleanArray, size: Int, mask: Int) {
        val bits = formatBits(mask)
        fun bit(i: Int) = (bits ushr i) and 1 != 0
        for (i in 0..5) m[i * size + 8] = bit(i)
        m[7 * size + 8] = bit(6)
        m[8 * size + 8] = bit(7)
        m[8 * size + 7] = bit(8)
        for (i in 9..14) m[8 * size + (14 - i)] = bit(i)
        for (i in 0..7) m[8 * size + (size - 1 - i)] = bit(i)
        for (i in 8..14) m[(size - 15 + i) * size + 8] = bit(i)
    }

    fun penalty(m: BooleanArray, size: Int): Int {
        var score = 0
        for (line in 0 until size) {
            score += linePenalty(m, size, line, horizontal = true)
            score += linePenalty(m, size, line, horizontal = false)
        }
        for (r in 0 until size - 1) for (c in 0 until size - 1) {
            val v = m[r * size + c]
            if (m[r * size + c + 1] == v && m[(r + 1) * size + c] == v && m[(r + 1) * size + c + 1] == v) score += 3
        }
        val dark = m.count { it }
        val percent = dark * 100 / (size * size)
        score += abs(percent - 50) / 5 * 10
        return score
    }

    private fun linePenalty(m: BooleanArray, size: Int, line: Int, horizontal: Boolean): Int {
        fun at(i: Int) = if (horizontal) m[line * size + i] else m[i * size + line]
        var score = 0
        var run = 1
        for (i in 1 until size) {
            if (at(i) == at(i - 1)) {
                run++
            } else {
                if (run >= 5) score += 3 + run - 5
                run = 1
            }
        }
        if (run >= 5) score += 3 + run - 5
        for (i in 0..size - 11) {
            if (matches(FINDER_THEN_LIGHT, i, ::at) || matches(LIGHT_THEN_FINDER, i, ::at)) score += 40
        }
        return score
    }

    private inline fun matches(pattern: BooleanArray, start: Int, at: (Int) -> Boolean): Boolean {
        for (k in pattern.indices) if (at(start + k) != pattern[k]) return false
        return true
    }

    private val FINDER_THEN_LIGHT = "10111010000".map { it == '1' }.toBooleanArray()
    private val LIGHT_THEN_FINDER = "00001011101".map { it == '1' }.toBooleanArray()
}
