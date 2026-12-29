package com.zpyin.tools.plugin.axiom.engine

import java.math.BigInteger

/** Expression tree. [pos] is the character offset used for "Syntax ERROR" positions. */
sealed interface Ast { val pos: Int }
data class Lit(val v: Num, override val pos: Int) : Ast
data class Ref(val name: String, override val pos: Int) : Ast
data class Un(val op: String, val x: Ast, override val pos: Int) : Ast
data class Bin(val op: String, val a: Ast, val b: Ast, override val pos: Int) : Ast
data class Post(val op: String, val x: Ast, override val pos: Int) : Ast
data class Call(val name: String, val args: List<Ast>, override val pos: Int) : Ast
data class Eq(val l: Ast, val r: Ast, override val pos: Int) : Ast

private enum class T { NUM, ID, OP, END }

private class Tok(val type: T, val text: String, val pos: Int, val value: Rational? = null)

/** Functions with their argument counts (a range for optional arguments). */
val FUNCTIONS: Map<String, IntRange> = buildMap {
    for (f in listOf("sin", "cos", "tan", "sec", "csc", "cot", "asin", "acos", "atan", "sinh", "cosh", "tanh", "asinh", "acosh",
        "atanh", "log", "log2", "ln", "sqrt", "cbrt", "abs", "floor", "ceil", "arg", "conj", "Re", "Im", "exp",
        "tenpow", "fact", "det", "trn", "trnH", "tr", "adj", "iden", "rref", "rank", "unitV", "norm")) put(f, 1..1)
    put("round", 1..2)
    put("dms", 2..3)
    for (f in listOf("logb", "root", "gcd", "lcm", "mod", "RanInt", "Pol", "Rec", "frac", "deriv", "dot", "cross", "angle")) put(f, 2..2)
    for (f in listOf("integ", "sum", "prod")) put(f, 3..3)
    put("Rand", 0..0)
}

val VARIABLES = listOf("A", "B", "C", "D", "E", "F", "x", "y", "M", "Ans", "PreAns") +
    listOf("MatA", "MatB", "MatC", "MatD", "MatAns", "VctA", "VctB", "VctC", "VctD", "VctAns")
private val CONSTANTS = listOf("π", "e", "i")
private val INFIX_WORDS = listOf("xnor", "xor", "and", "or", "nPr", "nCr")
private val PREFIX_WORDS = listOf("not", "neg")

/** Every identifier, longest first, so "sinh" wins over "sin" and "PreAns" over "P". */
private val WORDS = (FUNCTIONS.keys + VARIABLES + CONSTANTS + INFIX_WORDS + PREFIX_WORDS).sortedByDescending { it.length }

private const val IMPLICIT = 30
private const val PREFIX = 35

/**
 * Pratt parser for the calculator syntax: implicit multiplication (2π, 3sin(x), 2(3+4)) binds tighter
 * than × and ÷, so 1÷2π = 1÷(2π); ^ is right-associative; − in front binds looser than ^ (−2² = −4);
 * a missing closing parenthesis at the end is allowed. In Base-N mode ([radix] ≠ 10) numbers are
 * integers in that radix and A–F are digits.
 */
class Parser(private val src: String, private val radix: Int = 10) {
    private val toks = lex()
    private var at = 0
    private var depth = 0

    fun parse(): Ast {
        if (toks.size == 1) throw SyntaxError(0)
        val e = expr(0)
        if (peek().type != T.END) throw SyntaxError(peek().pos)
        return e
    }

    private fun peek() = toks[at]
    private fun next() = toks[at++]
    private fun isOp(t: Tok, vararg s: String) = (t.type == T.OP || t.type == T.ID) && t.text in s

    private fun expr(minBp: Int): Ast {
        if (++depth > MAX_DEPTH) throw SyntaxError(peek().pos)
        try {
            var left = nud()
            while (true) {
                val t = peek()
                val post = t.type == T.OP && t.text in POSTFIX
                if (post) {
                    if (50 <= minBp) break
                    next()
                    left = Post(t.text, left, t.pos)
                    continue
                }
                val bp = infixBp(t)
                if (bp != null) {
                    if (bp <= minBp) break
                    next()
                    if (t.text == "=") {
                        if (minBp > 0 || left is Eq) throw SyntaxError(t.pos)
                        left = Eq(left, expr(1), t.pos)
                        continue
                    }
                    if (t.text == "^" && isOp(peek(), "(")) {
                        // A raised exponent is complete: 2^(3)! is (2³)!, and 2^(3)^(2) is (2³)².
                        next()
                        val e = expr(0)
                        closeParen()
                        left = Bin("^", left, e, t.pos)
                        continue
                    }
                    val rbp = if (t.text == "^") bp - 1 else bp
                    left = Bin(norm(t.text), left, expr(rbp), t.pos)
                    continue
                }
                if (startsOperand(t)) {
                    if (IMPLICIT <= minBp) break
                    left = Bin("×", left, expr(IMPLICIT), t.pos)
                    continue
                }
                break
            }
            return left
        } finally {
            depth--
        }
    }

    private fun nud(): Ast {
        val t = next()
        return when {
            t.type == T.NUM -> Lit(exact(t.value!!), t.pos)
            t.type == T.ID && t.text in PREFIX_WORDS -> Un(t.text, expr(PREFIX), t.pos)
            t.type == T.ID && t.text in FUNCTIONS -> call(t)
            t.type == T.ID && t.text !in INFIX_WORDS -> Ref(t.text, t.pos)
            isOp(t, "(") -> {
                val e = expr(0)
                closeParen()
                e
            }
            isOp(t, "-", "−") -> Un("-", expr(PREFIX), t.pos)
            isOp(t, "+") -> expr(PREFIX)
            isOp(t, "√") -> Call("sqrt", listOf(rootArg()), t.pos)
            isOp(t, "∛") -> Call("cbrt", listOf(rootArg()), t.pos)
            else -> throw SyntaxError(t.pos)
        }
    }

    /** What a typed √ covers: just the group in √(12)%, otherwise everything that binds tighter than a sign (√2²). */
    private fun rootArg(): Ast {
        if (!isOp(peek(), "(")) return expr(PREFIX)
        next()
        return expr(0).also { closeParen() }
    }

    private fun call(t: Tok): Ast {
        val arity = FUNCTIONS.getValue(t.text)
        if (!isOp(peek(), "(")) {
            if (arity.first == 0) return Call(t.text, emptyList(), t.pos)
            if (arity.first > 1) throw SyntaxError(peek().pos)
            return Call(t.text, listOf(expr(PREFIX)), t.pos) // sin 30
        }
        next()
        val args = ArrayList<Ast>()
        if (!isOp(peek(), ")")) {
            args += expr(0)
            while (isOp(peek(), ",")) {
                next()
                args += expr(0)
            }
        }
        if (args.size !in arity) throw SyntaxError(peek().pos)
        closeParen()
        return Call(t.text, args, t.pos)
    }

    private fun closeParen() {
        val t = peek()
        when {
            isOp(t, ")") -> next()
            t.type == T.END -> Unit // auto-close at the end
            else -> throw SyntaxError(t.pos)
        }
    }

    private fun infixBp(t: Tok): Int? {
        if (t.type != T.OP && t.type != T.ID) return null
        return infixPrecedence(t.text)
    }

    private fun startsOperand(t: Tok) = when (t.type) {
        T.NUM -> true
        T.ID -> t.text !in INFIX_WORDS && t.text !in PREFIX_WORDS
        T.OP -> t.text == "(" || t.text == "√" || t.text == "∛"
        T.END -> false
    }

    private fun norm(op: String) = when (op) {
        "−" -> "-"
        "*", "·" -> "×"
        "/" -> "÷"
        else -> op
    }

    /** A Base-N digit; hex digits are capitals, so "and" or "Ans" right after a number ends it. */
    private fun isDigitAt(i: Int): Boolean {
        val c = src[i]
        return !c.isLowerCase() && Character.digit(c, radix) >= 0 && WORDS.none { it.length > 1 && src.startsWith(it, i) }
    }

    private fun lex(): List<Tok> {
        val out = ArrayList<Tok>()
        var i = 0
        while (i < src.length) {
            val c = src[i]
            if (c == ' ') { i++; continue }
            val start = i
            val word = WORDS.firstOrNull { src.startsWith(it, i) && !(radix == 16 && it.length == 1 && it[0] in 'A'..'F') }
            when {
                radix != 10 && isDigitAt(i) -> {
                    while (i < src.length && isDigitAt(i)) i++
                    out += Tok(T.NUM, src.substring(start, i), start, Rational.of(BigInteger(src.substring(start, i), radix)))
                }
                radix == 10 && (c.isDigit() || c == '.') -> {
                    while (i < src.length && (src[i].isDigit() || src[i] == '.')) i++
                    val mant = src.substring(start, i)
                    var exp = 0
                    if (i < src.length && src[i] == 'ᴇ') {
                        i++
                        val es = i
                        if (i < src.length && (src[i] == '-' || src[i] == '−' || src[i] == '+')) i++
                        while (i < src.length && src[i].isDigit()) i++
                        val e = src.substring(es, i).replace('−', '-')
                        exp = e.toIntOrNull() ?: throw SyntaxError(es)
                        if (exp !in -999..999) throw MathError()
                    }
                    if (mant == "." || mant.count { it == '.' } > 1) throw SyntaxError(start)
                    out += Tok(T.NUM, mant, start, Rational.parse(if (mant.startsWith(".")) "0$mant" else mant, exp))
                }
                word != null -> {
                    i += word.length
                    out += Tok(T.ID, word, start)
                }
                src.startsWith("⁻¹", i) -> {
                    i += 2
                    out += Tok(T.OP, "⁻¹", start)
                }
                c in "+-−×*÷/·^!%(),=∠²³√∛" -> {
                    i++
                    out += Tok(T.OP, c.toString(), start)
                }
                else -> throw SyntaxError(start)
            }
        }
        out += Tok(T.END, "", src.length)
        return out
    }

    companion object {
        val POSTFIX = setOf("!", "%", "²", "³", "⁻¹")
        private const val MAX_DEPTH = 128

        /** Binding power of an infix operator, shared with CalcState for smart parenthesising. */
        fun infixPrecedence(op: String): Int? = when (op) {
            "=" -> 1
            "or", "xor", "xnor" -> 2
            "and" -> 3
            "+", "-", "−" -> 10
            "×", "*", "÷", "/", "·" -> 20
            "nPr", "nCr", "∠" -> 25
            "^" -> 40
            else -> null
        }
    }
}
