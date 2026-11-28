package com.nex.pass

import java.security.SecureRandom
import kotlin.math.ln
import kotlin.math.min

object Gen {
    private val rng = SecureRandom()

    private fun strip(s: String, noAmb: Boolean) = if (!noAmb) s else s.filter { "O0Il1o|".indexOf(it) < 0 }

    fun make(len: Int, up: Boolean, lo: Boolean, dg: Boolean, sy: Boolean, noAmb: Boolean): String {
        val pools = mutableListOf<String>()
        if (lo) pools.add(strip("abcdefghijklmnopqrstuvwxyz", noAmb))
        if (up) pools.add(strip("ABCDEFGHIJKLMNOPQRSTUVWXYZ", noAmb))
        if (dg) pools.add(strip("0123456789", noAmb))
        if (sy) pools.add("!@#\$%^&*()-_=+[]{};:,.?/")
        if (pools.isEmpty()) pools.add(strip("abcdefghijklmnopqrstuvwxyz", noAmb))
        val n = maxOf(len, pools.size)
        val all = pools.joinToString("")
        val r = mutableListOf<Char>()
        for (p in pools) r.add(p[rng.nextInt(p.length)])
        while (r.size < n) r.add(all[rng.nextInt(all.length)])
        for (i in r.size - 1 downTo 1) {
            val j = rng.nextInt(i + 1)
            val t = r[i]; r[i] = r[j]; r[j] = t
        }
        return String(r.toCharArray())
    }
}

object Strength {
    fun bits(p: String): Double {
        if (p.isEmpty()) return 0.0
        var lo = false; var up = false; var dg = false; var sy = false
        for (c in p) {
            when {
                c in 'a'..'z' -> lo = true
                c in 'A'..'Z' -> up = true
                c in '0'..'9' -> dg = true
                else -> sy = true
            }
        }
        val pool = (if (lo) 26 else 0) + (if (up) 26 else 0) + (if (dg) 10 else 0) + (if (sy) 33 else 0)
        var bits = p.length * (ln(maxOf(2, pool).toDouble()) / ln(2.0))
        if (p.toSet().size * 2 < p.length) bits *= 0.6
        val low = p.lowercase()
        val common = listOf("password", "123456", "qwerty", "abc123", "letmein", "admin", "welcome", "iloveyou", "sandi", "rahasia")
        for (w in common) if (low.contains(w)) {
            bits = min(bits, 24.0); break
        }
        return bits
    }

    fun label(b: Double): String = when {
        b <= 0 -> ""
        b < 28 -> "Sangat lemah"
        b < 40 -> "Lemah"
        b < 60 -> "Sedang"
        b < 80 -> "Kuat"
        else -> "Sangat kuat"
    }

    fun color(b: Double): Int = when {
        b < 28 -> 0xFFE5484D.toInt()
        b < 40 -> 0xFFF08A24.toInt()
        b < 60 -> 0xFFE9B824.toInt()
        b < 80 -> 0xFF5BC25B.toInt()
        else -> 0xFF22B573.toInt()
    }
}
