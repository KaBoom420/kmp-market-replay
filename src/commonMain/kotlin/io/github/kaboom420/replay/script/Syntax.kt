package io.github.kaboom420.replay.script

/** An actionable editor diagnostic. Line and column numbers start at one. */
class ScriptError(val line: Int, val column: Int, val detail: String) :
    IllegalArgumentException("Line $line, column $column · $detail")

internal data class Token(val text: String, val line: Int, val column: Int, val string: Boolean = false) {
    fun fail(message: String): Nothing = throw ScriptError(line, column, message)
    fun isWord(word: String) = !string && text == word
    val isName: Boolean get() = !string && text.isNotEmpty() && (text.first().isLetter() || text.first() == '_')
}
internal data class Argument(val name: Token?, val expr: Expr)
internal sealed class Expr(val at: Token) {
    class Atom(token: Token) : Expr(token)
    class Unary(token: Token, val value: Expr) : Expr(token)
    class Binary(token: Token, val left: Expr, val right: Expr) : Expr(token)
    class Choice(token: Token, val test: Expr, val yes: Expr, val no: Expr) : Expr(token)
    class Call(token: Token, val args: List<Argument>) : Expr(token)
    class History(token: Token, val value: Expr, val bars: Expr) : Expr(token)
}

internal sealed class Statement(val at: Token) {
    class Define(
        val bindings: List<Token>, val expression: Expr, val assign: Boolean,
        val persistent: Boolean, val type: Token?,
    ) : Statement(bindings.first())
    class Branch(token: Token, val test: Expr, val yes: List<Statement>, val no: List<Statement>) : Statement(token)
    class Invoke(val function: Expr.Call) : Statement(function.at)
}

private data class Line(val indent: Int, val tokens: List<Token>) {
    val first = tokens.first()
}

/**
 * This parser accepts a deliberately bounded, deterministic subset. It never loads a
 * plugin, compiles Kotlin, interprets JavaScript, or evaluates user-provided machine code.
 */
internal class Syntax(private val text: String) {
    private val lines = mutableListOf<Line>()
    private var line = 0
    var version = 6
        private set

    private fun scan() {
        if (text.isBlank()) throw ScriptError(1, 1, "Enter a strategy")
        if (text.length > 32_768) throw ScriptError(1, 1, "Maximum source length is 32,768 characters")
        var count = 0
        var indent = 0
        var nesting = 0
        var explicitVersion = false
        val tokens = mutableListOf<Token>()
        for ((i, row) in text.removePrefix("\uFEFF").lines().withIndex()) {
            val lineno = i + 1
            if (row.trimStart().startsWith("//@version")) {
                if (explicitVersion || lines.isNotEmpty() || tokens.isNotEmpty()) {
                    throw ScriptError(lineno, 1, "Declare the version once before the code")
                }
                version = Regex("""//@version\s*=\s*([56])""").matchEntire(row.trim())?.groupValues?.get(1)?.toInt()
                    ?: throw ScriptError(lineno, 1, "Supported strategy headers are //@version=5 and //@version=6")
                explicitVersion = true
                continue
            }
            var p = 0
            var padding = 0
            while (p < row.length && row[p].isWhitespace()) {
                padding += if (row[p++] == '\t') 4 else 1
            }
            if (tokens.isEmpty()) indent = padding
            while (p < row.length) {
                val c = row[p]
                if (c.isWhitespace()) { p++; continue }
                if (row.startsWith("//", p)) break
                val start = p
                fun fail(why: String): Nothing = throw ScriptError(lineno, start + 1, why)
                fun add(value: String, string: Boolean = false) {
                    if (++count > 5500 || tokens.size >= 420) fail("Script is too complex. Split the expression.")
                    tokens += Token(value, lineno, start + 1, string)
                }
                when {
                    c == '"' || c == '\'' -> {
                        p++
                        val b = StringBuilder()
                        while (p < row.length && row[p] != c) {
                            val ch = row[p++]
                            if (ch != '\\') {
                                b.append(ch)
                            } else {
                                if (p == row.length) fail("Incomplete escape")
                                when (val next = row[p++]) {
                                    't' -> b.append('\t')
                                    'n' -> b.append('\n')
                                    '"', '\'', '\\' -> b.append(next)
                                    else -> fail("Unsupported string escape")
                                }
                            }
                        }
                        if (p == row.length) fail("Unclosed string")
                        p++
                        if (b.length > 240) fail("A label may contain at most 240 characters")
                        add(b.toString(), string = true)
                    }
                    c.isLetter() || c == '_' -> {
                        p++
                        while (p < row.length && (row[p].isLetterOrDigit() || row[p] in "_.")) p++
                        add(row.substring(start, p))
                    }
                    c.isDigit() || c == '.' && row.getOrNull(p + 1)?.isDigit() == true -> {
                        while (p < row.length && row[p].isDigit()) p++
                        if (p < row.length && row[p] == '.') {
                            p++
                            while (p < row.length && row[p].isDigit()) p++
                        }
                        if (p < row.length && row[p] in "eE") {
                            p++
                            if (p < row.length && row[p] in "+-") p++
                            while (p < row.length && row[p].isDigit()) p++
                        }
                        val value = row.substring(start, p)
                        if (value.toDoubleOrNull()?.isFinite() != true) fail("Invalid number")
                        add(value)
                    }
                    c == '#' -> {
                        p++
                        while (p < row.length && row[p] in "0123456789abcdefABCDEF") p++
                        if (p - start !in setOf(7, 9)) fail("Use #RRGGBB or #RRGGBBAA")
                        add(row.substring(start, p))
                    }
                    else -> {
                        if (c !in "()[],?:=<>+-*/%!") fail("Unsupported character '$c'")
                        if (c == '(' || c == '[') {
                            if (++nesting > 40) fail("Expression nested too deeply")
                        }
                        if (c == ')' || c == ']') {
                            if (--nesting < 0) fail("Unexpected closing bracket")
                        }
                        p++
                        if (c in ":=<>!+-*/%" && row.getOrNull(p) == '=') p++
                        add(row.substring(start, p))
                    }
                }
            }
            if (nesting == 0 && tokens.isNotEmpty()) {
                lines += Line(indent, tokens.toList())
                tokens.clear()
            }
        }
        if (tokens.isNotEmpty()) tokens.last().fail("Unclosed bracket")
        if (lines.isEmpty()) throw ScriptError(1, 1, "Expected strategy(...)")
    }

    fun program(): List<Statement> {
        scan()
        val statements = block(0, 0)
        lines.getOrNull(line)?.first?.fail("Unexpected indentation or unmatched else")
        return statements
    }

    private fun block(indent: Int, depth: Int): List<Statement> {
        val body = mutableListOf<Statement>()
        while (line < lines.size) {
            val row = lines[line]
            if (row.indent < indent || row.first.isWord("else")) break
            if (row.indent > indent) row.first.fail("Unexpected indentation")
            if (depth > 12) row.first.fail("Too many nested conditions")
            val expr = Terms(row.tokens)
            line++
            body += if (expr.take("if")) branch(row, expr, depth) else expr.statement()
        }
        return body
    }

    private fun branch(header: Line, expr: Terms, depth: Int): Statement {
        if (depth > 12) header.first.fail("Too many nested conditions")
        val condition = expr.read()
        expr.end()
        fun body(): List<Statement> {
            val next = lines.getOrNull(line)
            if (next == null || next.indent <= header.indent || next.first.isWord("else")) {
                header.first.fail("Indent at least one statement under this condition")
            }
            return block(next.indent, depth + 1)
        }
        val yes = body()
        val tail = lines.getOrNull(line)
        val no = if (tail != null && tail.indent == header.indent && tail.first.isWord("else")) {
            line++
            val rest = Terms(tail.tokens.drop(1))
            if (rest.take("if")) listOf(branch(tail, rest, depth + 1)) else {
                rest.end()
                body()
            }
        } else emptyList()
        return Statement.Branch(header.first, condition, yes, no)
    }
}

private class Terms(private val list: List<Token>) {
    private var pos = 0
    private var depth = 0
    private val next: Token? get() = list.getOrNull(pos)
    private fun readToken(): Token = list.getOrNull(pos++) ?: list.last().fail("Incomplete expression")
    fun take(s: String): Boolean {
        if (next?.isWord(s) != true) return false
        pos++
        return true
    }
    fun end() { next?.fail("Unexpected '${next?.text}'") }
    private fun expect(s: String) {
        if (!take(s)) (next ?: list.last()).fail("Expected '$s'")
    }

    fun statement(): Statement {
        val persistent = take("var")
        val type = next?.takeIf { it.isName && it.text in setOf("int", "float", "bool", "color", "string") &&
            list.getOrNull(pos + 1)?.isName == true }?.also { pos++ }
        val names = mutableListOf<Token>()
        val tuple = take("[")
        val assignment = list.getOrNull(pos + 1)?.text in setOf("=", ":=", "+=", "-=", "*=", "/=", "%=")
        if (!tuple && !assignment) {
            if (persistent || type != null) list.first().fail("Expected a variable declaration")
            val call = read()
            end()
            return Statement.Invoke(call as? Expr.Call ?: call.at.fail("Expected a function call or an assignment"))
        }
        do {
            val key = readToken()
            if (!key.isName || '.' in key.text) key.fail("Expected a variable name")
            names += key
        } while (tuple && take(","))
        if (tuple) expect("]")
        val op = readToken()
        if (op.text !in setOf("=", ":=", "+=", "-=", "*=", "/=", "%=") || op.string) op.fail("Expected '='")
        if (tuple && op.text != "=" || persistent && op.text != "=") op.fail("Use '=' for a declaration")
        val value = read()
        end()
        val rhs = if (op.text in setOf("=", ":=")) value else
            Expr.Binary(op.copy(text = op.text.take(1)), Expr.Atom(names.first()), value)
        return Statement.Define(names, rhs, op.text != "=", persistent, type)
    }

    fun read(level: Int = 0): Expr {
        val first = readToken()
        if (++depth > 42) first.fail("Expression nested too deeply")
        var left = when {
            first.isWord("(") -> read().also { expect(")") }
            first.isName && take("(") -> call(first)
            !first.string && first.text in setOf("-", "+", "not") -> Expr.Unary(first, read(8))
            first.string || first.isName || first.text.first() in "0123456789.#" -> Expr.Atom(first)
            else -> first.fail("Expected a value")
        }
        var terms = 0
        while (true) {
            val symbol = next ?: break
            if (symbol.string) break
            if (++terms > 60) symbol.fail("Split the expression into smaller statements")
            if (take("[")) {
                val bars = read()
                expect("]")
                left = Expr.History(symbol, left, bars)
                continue
            }
            if (level == 0 && take("?")) {
                val yes = read()
                expect(":")
                left = Expr.Choice(symbol, left, yes, read())
                continue
            }
            val power = when (symbol.text) {
                "or" -> 1
                "and" -> 2
                "==", "!=" -> 3
                ">", "<", ">=", "<=" -> 4
                "+", "-" -> 5
                "*", "/", "%" -> 6
                else -> break
            }
            if (power < level) break
            pos++
            left = Expr.Binary(symbol, left, read(power + 1))
        }
        depth--
        return left
    }

    private fun call(fn: Token): Expr.Call {
        val args = mutableListOf<Argument>()
        if (!take(")")) {
            do {
                val key = next?.takeIf { it.isName && list.getOrNull(pos + 1)?.isWord("=") == true }
                if (key != null) pos += 2
                args += Argument(key, read())
            } while (take(","))
            expect(")")
        }
        return Expr.Call(fn, args)
    }
}

internal fun Expr.display(): String = when (this) {
    is Expr.Atom -> if (at.string) "\"${at.text}\"" else at.text
    is Expr.History -> "${value.display()}[${bars.display()}]"
    is Expr.Choice -> "${test.display()} ? ${yes.display()} : ${no.display()}"
    is Expr.Binary -> "(${left.display()} ${at.text} ${right.display()})"
    is Expr.Unary -> "${at.text} ${value.display()}"
    is Expr.Call -> at.text + "(" + args.joinToString(", ") { it.expr.display() } + ")"
}
