package com.wingman.app.ai.pipeline

/**
 * Port of Python's `difflib.SequenceMatcher(None, a, b).ratio()`, including its tie-breaking (earliest
 * match in a, then in b) and the autojunk "popular element" rule for b of 200+ characters, so fuzzy
 * word matches agree with the frozen Python exactly.
 */
internal object SequenceMatcher {
    fun ratio(a: String, b: String): Double {
        val total = a.length + b.length
        if (total == 0) return 1.0
        return 2.0 * matches(a, b) / total
    }

    private fun matches(a: String, b: String): Int {
        val b2j = HashMap<Char, MutableList<Int>>()
        b.forEachIndexed { i, c -> b2j.getOrPut(c) { mutableListOf() }.add(i) }
        if (b.length >= 200) {
            val ntest = b.length / 100 + 1
            b2j.entries.removeAll { it.value.size > ntest }
        }
        var total = 0
        val queue = ArrayDeque<IntArray>()
        queue.addLast(intArrayOf(0, a.length, 0, b.length))
        while (queue.isNotEmpty()) {
            val (alo, ahi, blo, bhi) = queue.removeLast()
            val (i, j, k) = longestMatch(a, b, b2j, alo, ahi, blo, bhi)
            if (k > 0) {
                total += k
                if (alo < i && blo < j) queue.addLast(intArrayOf(alo, i, blo, j))
                if (i + k < ahi && j + k < bhi) queue.addLast(intArrayOf(i + k, ahi, j + k, bhi))
            }
        }
        return total
    }

    private fun longestMatch(
        a: String,
        b: String,
        b2j: Map<Char, List<Int>>,
        alo: Int,
        ahi: Int,
        blo: Int,
        bhi: Int,
    ): IntArray {
        var besti = alo
        var bestj = blo
        var bestsize = 0
        var j2len = HashMap<Int, Int>()
        for (i in alo until ahi) {
            val newj2len = HashMap<Int, Int>()
            for (j in b2j[a[i]].orEmpty()) {
                if (j < blo) continue
                if (j >= bhi) break
                val k = (j2len[j - 1] ?: 0) + 1
                newj2len[j] = k
                if (k > bestsize) {
                    besti = i - k + 1
                    bestj = j - k + 1
                    bestsize = k
                }
            }
            j2len = newj2len
        }
        // No junk: extend over equal neighbours (popular elements removed by autojunk count as non-junk here too).
        while (besti > alo && bestj > blo && a[besti - 1] == b[bestj - 1]) {
            besti--
            bestj--
            bestsize++
        }
        while (besti + bestsize < ahi && bestj + bestsize < bhi && a[besti + bestsize] == b[bestj + bestsize]) {
            bestsize++
        }
        return intArrayOf(besti, bestj, bestsize)
    }
}
