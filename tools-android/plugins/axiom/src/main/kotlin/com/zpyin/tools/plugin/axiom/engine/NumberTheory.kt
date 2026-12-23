package com.zpyin.tools.plugin.axiom.engine

import java.math.BigInteger
import kotlin.math.abs

/** Fast prime factorisation for integers up to 10¹⁵ (trial division + Miller–Rabin + Pollard's rho). */
object NumberTheory {
    const val MAX_FACTOR_ABS = 1_000_000_000_000_000L

    /** Returns sorted (prime, exponent) pairs for |n| >= 2, or empty if |n| < 2 or out of range. */
    fun factorize(n: Long): List<Pair<Long, Int>> {
        if (n == Long.MIN_VALUE) return emptyList()
        val mag = abs(n)
        if (mag < 2L || mag > MAX_FACTOR_ABS) return emptyList()
        val counts = sortedMapOf<Long, Int>()
        var rem = mag

        // Small primes first (2, 3, then 6k ± 1 up to 10_000).
        fun strip(p: Long) {
            while (rem % p == 0L) {
                counts[p] = (counts[p] ?: 0) + 1
                rem /= p
            }
        }
        strip(2L)
        strip(3L)
        var d = 5L
        while (d <= 10_000L && d * d <= rem) {
            strip(d)
            strip(d + 2L)
            d += 6L
        }
        if (rem > 1L) factorLarge(rem, counts)
        return counts.entries.map { it.key to it.value }
    }

    private fun factorLarge(n: Long, out: MutableMap<Long, Int>) {
        if (n <= 1L) return
        if (BigInteger.valueOf(n).isProbablePrime(20)) {
            out[n] = (out[n] ?: 0) + 1
            return
        }
        val d = pollardRho(n)
        factorLarge(d, out)
        factorLarge(n / d, out)
    }

    private fun pollardRho(n: Long): Long {
        if (n % 2L == 0L) return 2L
        val mod = BigInteger.valueOf(n)
        var c = 1L
        while (true) {
            var x = 2L
            var y = 2L
            var d = 1L
            fun f(v: Long): Long {
                val bv = BigInteger.valueOf(v)
                return bv.multiply(bv).add(BigInteger.valueOf(c)).mod(mod).toLong()
            }
            while (d == 1L) {
                x = f(x)
                y = f(f(y))
                d = gcd(abs(x - y), n)
            }
            if (d != n) return d
            c++
        }
    }

    private fun gcd(a: Long, b: Long): Long {
        var x = a
        var y = b
        while (y != 0L) {
            val t = x % y
            x = y
            y = t
        }
        return x
    }
}
