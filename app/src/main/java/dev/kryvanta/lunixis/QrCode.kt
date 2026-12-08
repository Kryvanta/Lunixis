// Lunixis. SPDX-License-Identifier: AGPL-3.0-or-later
package dev.kryvanta.lunixis

import java.nio.charset.StandardCharsets

/**
 * Pure-Kotlin ISO/IEC 18004 Byte-mode QR Code generator (EC Level L, versions 1..6, up to 134 bytes).
 */
object QrCode {
    class Matrix(val size: Int, val modules: BooleanArray) {
        operator fun get(x: Int, y: Int): Boolean = modules[y * size + x]
    }

    private class Spec(
        val size: Int,
        val dataCodewords: Int,
        val ecPerBlock: Int,
        val blocks: Int,
        val alignCoords: IntArray,
    ) {
        val maxBytes: Int get() = (dataCodewords * 8 - 12) / 8
    }

    private val SPECS = listOf(
        Spec(21, 19, 7, 1, intArrayOf()),
        Spec(25, 34, 10, 1, intArrayOf(6, 18)),
        Spec(29, 55, 15, 1, intArrayOf(6, 22)),
        Spec(33, 80, 20, 1, intArrayOf(6, 26)),
        Spec(37, 108, 26, 1, intArrayOf(6, 30)),
        Spec(41, 136, 18, 2, intArrayOf(6, 34)),
    )

    private val GF_EXP = IntArray(512)
    private val GF_LOG = IntArray(256)

    init {
        var x = 1
        for (i in 0 until 255) {
            GF_EXP[i] = x
            GF_LOG[x] = i
            x = x shl 1
            if (x and 0x100 != 0) x = x xor 0x11d
        }
        for (i in 255 until 512) {
            GF_EXP[i] = GF_EXP[i - 255]
        }
    }

    fun encode(text: String): Matrix? {
        val bytes = text.toByteArray(StandardCharsets.UTF_8)
        val spec = SPECS.firstOrNull { bytes.size <= it.maxBytes } ?: return null

        val data = encodeDataCodewords(bytes, spec)
        val codewords = interleaveWithEcc(data, spec)

        val n = spec.size
        val fixed = BooleanArray(n * n)
        val base = BooleanArray(n * n)
        placeFunctionPatterns(spec, base, fixed)
        placeDataBits(codewords, n, base, fixed)

        var bestPenalty = Int.MAX_VALUE
        var bestGrid = BooleanArray(0)
        for (mask in 0 until 8) {
            val grid = applyMaskAndFormat(base, fixed, n, mask)
            val p = penalty(grid, n)
            if (p < bestPenalty) {
                bestPenalty = p
                bestGrid = grid
            }
        }
        return Matrix(n, bestGrid)
    }

    private fun encodeDataCodewords(bytes: ByteArray, spec: Spec): ByteArray {
        val bits = ArrayList<Boolean>(spec.dataCodewords * 8)
        fun pushBits(value: Int, count: Int) {
            for (i in count - 1 downTo 0) bits += ((value ushr i) and 1) != 0
        }
        // Mode 0100 (Byte), 8-bit character count (versions 1..9)
        pushBits(0b0100, 4)
        pushBits(bytes.size, 8)
        for (b in bytes) pushBits(b.toInt() and 0xFF, 8)

        val totalBits = spec.dataCodewords * 8
        val term = minOf(4, totalBits - bits.size)
        repeat(term) { bits += false }
        while (bits.size % 8 != 0) bits += false

        val out = ByteArray(spec.dataCodewords)
        val byteLen = bits.size / 8
        for (i in 0 until byteLen) {
            var v = 0
            for (b in 0 until 8) {
                if (bits[i * 8 + b]) v = v or (1 shl (7 - b))
            }
            out[i] = v.toByte()
        }
        var pad = 0xEC
        for (i in byteLen until spec.dataCodewords) {
            out[i] = pad.toByte()
            pad = if (pad == 0xEC) 0x11 else 0xEC
        }
        return out
    }

    private fun rsGenerator(ecCount: Int): IntArray {
        var poly = intArrayOf(1)
        for (i in 0 until ecCount) {
            val factor = intArrayOf(1, GF_EXP[i])
            val next = IntArray(poly.size + 1)
            for (a in poly.indices) {
                for (b in factor.indices) {
                    val pa = poly[a]
                    val fb = factor[b]
                    if (pa != 0 && fb != 0) {
                        next[a + b] = next[a + b] xor GF_EXP[GF_LOG[pa] + GF_LOG[fb]]
                    }
                }
            }
            poly = next
        }
        return poly
    }

    private fun rsRemainder(data: ByteArray, ecCount: Int): ByteArray {
        val gen = rsGenerator(ecCount)
        val res = IntArray(ecCount)
        for (b in data) {
            val factor = (b.toInt() and 0xFF) xor res[0]
            System.arraycopy(res, 1, res, 0, ecCount - 1)
            res[ecCount - 1] = 0
            if (factor != 0) {
                val logF = GF_LOG[factor]
                for (j in 0 until ecCount) {
                    val g = gen[j + 1]
                    if (g != 0) res[j] = res[j] xor GF_EXP[logF + GF_LOG[g]]
                }
            }
        }
        return ByteArray(ecCount) { res[it].toByte() }
    }

    private fun interleaveWithEcc(data: ByteArray, spec: Spec): ByteArray {
        val blockDataLen = spec.dataCodewords / spec.blocks
        val dataBlocks = Array(spec.blocks) { b ->
            data.copyOfRange(b * blockDataLen, (b + 1) * blockDataLen)
        }
        val ecBlocks = Array(spec.blocks) { b -> rsRemainder(dataBlocks[b], spec.ecPerBlock) }
        val out = ByteArray(spec.dataCodewords + spec.blocks * spec.ecPerBlock)
        var k = 0
        for (i in 0 until blockDataLen) {
            for (b in 0 until spec.blocks) out[k++] = dataBlocks[b][i]
        }
        for (i in 0 until spec.ecPerBlock) {
            for (b in 0 until spec.blocks) out[k++] = ecBlocks[b][i]
        }
        return out
    }

    private fun placeFunctionPatterns(spec: Spec, grid: BooleanArray, fixed: BooleanArray) {
        val n = spec.size
        fun setFixed(x: Int, y: Int, dark: Boolean) {
            if (x in 0 until n && y in 0 until n) {
                grid[y * n + x] = dark
                fixed[y * n + x] = true
            }
        }

        fun finder(cx: Int, cy: Int) {
            for (dy in -4..4) {
                for (dx in -4..4) {
                    val dist = maxOf(kotlin.math.abs(dx), kotlin.math.abs(dy))
                    val dark = dist != 2 && dist != 4
                    setFixed(cx + dx, cy + dy, dark)
                }
            }
        }
        finder(3, 3)
        finder(n - 4, 3)
        finder(3, n - 4)

        // Timing patterns
        for (i in 8 until n - 8) {
            val dark = i % 2 == 0
            setFixed(i, 6, dark)
            setFixed(6, i, dark)
        }

        // Alignment patterns (versions 2..6)
        for (cy in spec.alignCoords) {
            for (cx in spec.alignCoords) {
                val overlapsFinder = (cx == 6 && cy == 6) ||
                    (cx == 6 && cy == n - 7) ||
                    (cx == n - 7 && cy == 6)
                if (overlapsFinder) continue
                for (dy in -2..2) {
                    for (dx in -2..2) {
                        val dist = maxOf(kotlin.math.abs(dx), kotlin.math.abs(dy))
                        setFixed(cx + dx, cy + dy, dist != 1)
                    }
                }
            }
        }

        // Reserve format info strips + dark module
        setFixed(8, n - 8, true)
        for (i in 0..8) {
            if (i != 6) {
                setFixed(8, i, false)
                setFixed(i, 8, false)
            }
        }
        for (i in n - 8 until n) {
            setFixed(i, 8, false)
            if (i > n - 8) setFixed(8, i, false)
        }
    }

    private fun placeDataBits(codewords: ByteArray, n: Int, grid: BooleanArray, fixed: BooleanArray) {
        var bitIdx = 0
        val totalBits = codewords.size * 8
        var right = n - 1
        var upward = true
        while (right >= 1) {
            if (right == 6) right--
            for (step in 0 until n) {
                val y = if (upward) n - 1 - step else step
                for (dx in 0..1) {
                    val x = right - dx
                    if (fixed[y * n + x]) continue
                    val dark = if (bitIdx < totalBits) {
                        val b = codewords[bitIdx ushr 3].toInt() and 0xFF
                        ((b ushr (7 - (bitIdx and 7))) and 1) != 0
                    } else {
                        false
                    }
                    grid[y * n + x] = dark
                    bitIdx++
                }
            }
            right -= 2
            upward = !upward
        }
    }

    private fun applyMaskAndFormat(base: BooleanArray, fixed: BooleanArray, n: Int, mask: Int): BooleanArray {
        val grid = base.copyOf()
        for (y in 0 until n) {
            for (x in 0 until n) {
                if (fixed[y * n + x]) continue
                val invert = when (mask) {
                    0 -> (x + y) % 2 == 0
                    1 -> y % 2 == 0
                    2 -> x % 3 == 0
                    3 -> (x + y) % 3 == 0
                    4 -> ((y / 2) + (x / 3)) % 2 == 0
                    5 -> (x * y) % 2 + (x * y) % 3 == 0
                    6 -> ((x * y) % 2 + (x * y) % 3) % 2 == 0
                    else -> ((x + y) % 2 + (x * y) % 3) % 2 == 0
                }
                if (invert) grid[y * n + x] = !grid[y * n + x]
            }
        }
        val fmt = formatBits(mask)
        for (i in 0..5) setFmt(grid, n, 8, i, fmt, i)
        setFmt(grid, n, 8, 7, fmt, 6)
        setFmt(grid, n, 8, 8, fmt, 7)
        setFmt(grid, n, 7, 8, fmt, 8)
        for (i in 0..5) setFmt(grid, n, 5 - i, 8, fmt, 9 + i)

        for (i in 0..7) setFmt(grid, n, n - 1 - i, 8, fmt, i)
        for (i in 0..6) setFmt(grid, n, 8, n - 7 + i, fmt, 8 + i)
        return grid
    }

    private fun setFmt(grid: BooleanArray, n: Int, x: Int, y: Int, fmt: Int, bitPos: Int) {
        grid[y * n + x] = ((fmt ushr bitPos) and 1) != 0
    }

    private fun formatBits(mask: Int): Int {
        // EC level L = 0b01
        val data = (0b01 shl 3) or mask
        var rem = data shl 10
        val poly = 0x537
        for (i in 14 downTo 10) {
            if ((rem ushr i) and 1 != 0) rem = rem xor (poly shl (i - 10))
        }
        return ((data shl 10) or rem) xor 0x5412
    }

    private fun penalty(grid: BooleanArray, n: Int): Int {
        var score = 0
        // Rule 1: 5+ consecutive same-color modules in row or column
        for (r in 0 until n) {
            var runLen = 1
            var prev = grid[r * n]
            for (c in 1 until n) {
                val cur = grid[r * n + c]
                if (cur == prev) runLen++ else {
                    if (runLen >= 5) score += 3 + (runLen - 5)
                    prev = cur
                    runLen = 1
                }
            }
            if (runLen >= 5) score += 3 + (runLen - 5)
        }
        for (c in 0 until n) {
            var runLen = 1
            var prev = grid[c]
            for (r in 1 until n) {
                val cur = grid[r * n + c]
                if (cur == prev) runLen++ else {
                    if (runLen >= 5) score += 3 + (runLen - 5)
                    prev = cur
                    runLen = 1
                }
            }
            if (runLen >= 5) score += 3 + (runLen - 5)
        }
        // Rule 2: 2x2 blocks
        for (r in 0 until n - 1) {
            for (c in 0 until n - 1) {
                val v = grid[r * n + c]
                if (v == grid[r * n + c + 1] && v == grid[(r + 1) * n + c] && v == grid[(r + 1) * n + c + 1]) {
                    score += 3
                }
            }
        }
        // Rule 4: dark/light balance
        var dark = 0
        for (m in grid) if (m) dark++
        val pct = dark * 100 / grid.size
        val k = kotlin.math.abs(pct - 50) / 5
        score += k * 10
        return score
    }
}
