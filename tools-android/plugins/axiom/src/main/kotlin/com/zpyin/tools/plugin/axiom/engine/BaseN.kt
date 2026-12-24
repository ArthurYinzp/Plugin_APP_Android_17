package com.zpyin.tools.plugin.axiom.engine

import java.math.BigInteger

enum class Radix(val radix: Int, val label: String) { DEC(10, "DEC"), HEX(16, "HEX"), BIN(2, "BIN"), OCT(8, "OCT") }

/** Base-N arithmetic on 32-bit two's-complement integers: + − × ÷ (truncating), and, or, xor, xnor, not, neg. */
object BaseN {
    fun eval(src: String, radix: Radix, env: Env): Int = ev(Parser(src, radix.radix).parse(), env)

    private fun ev(a: Ast, env: Env): Int = when (a) {
        is Lit -> wrap(a.v)
        is Ref -> if (a.name in VARIABLES) wrap(env[a.name]) else throw MathError()
        is Un -> when (a.op) {
            "-", "neg" -> -ev(a.x, env)
            "not" -> ev(a.x, env).inv()
            else -> throw MathError()
        }
        is Bin -> {
            val l = ev(a.a, env)
            val r = ev(a.b, env)
            when (a.op) {
                "+" -> l + r
                "-" -> l - r
                "×" -> l * r
                "÷" -> if (r == 0) throw MathError() else l / r
                "and" -> l and r
                "or" -> l or r
                "xor" -> l xor r
                "xnor" -> (l xor r).inv()
                else -> throw MathError()
            }
        }
        is Post, is Call, is Eq -> throw MathError()
    }

    /** An integer value reduced to 32 bits (so FFFFFFFF in HEX is −1). */
    private fun wrap(v: Num): Int {
        val q = (v as? Q)?.v ?: throw MathError()
        if (!q.isInteger || q.num < MIN || q.num > MASK) throw MathError() // more than 32 bits
        return q.num.and(MASK).toLong().toInt()
    }

    fun format(v: Int, radix: Radix): String = when (radix) {
        Radix.DEC -> v.toString()
        Radix.HEX -> Integer.toHexString(v).uppercase().padStart(8, '0')
        Radix.OCT -> Integer.toOctalString(v)
        Radix.BIN -> Integer.toBinaryString(v).padStart(if (v < 0) 32 else 1, '0').reversed().chunked(4)
            .joinToString(" ").reversed()
    }

    private val MIN = BigInteger.valueOf(Int.MIN_VALUE.toLong())
    private val MASK = BigInteger.ONE.shiftLeft(32) - BigInteger.ONE
}
