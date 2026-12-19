package io.github.kaboom420.replay

import io.github.kaboom420.replay.engine.Result
import io.github.kaboom420.replay.engine.Costs
import io.github.kaboom420.replay.paper.Revision
import io.github.kaboom420.replay.paper.Preset
import io.github.kaboom420.replay.paper.planJson
import okio.Path
import kotlin.time.Clock
import kotlin.uuid.Uuid

internal expect fun selectFile(title: String): Path?
internal expect fun showDirectory(directory: Path)
internal expect suspend fun writeBundle(file: Path, export: Export, check: () -> Unit)

internal typealias Member = (String, Appendable.() -> Unit) -> Unit
internal typealias Export = (Member) -> Unit

/** Named, local revisions. A saved revision is never overwritten by another save. */
object Library {
    val scripts: Path get() = Storage.root / "strategies"
    val reports: Path get() = Storage.root / "reports"

    fun save(
        title: String, code: String, directory: Path = scripts,
        overrides: Map<String, Double> = emptyMap(), costs: Costs = Costs(),
    ): Path {
        require(code.isNotBlank() && code.length <= 32768 && !code.contains('\u0000'))
        val slug = title.trim().filter { it.isLetterOrDigit() || it in " _-" }.trim().take(64)
        require(slug.isNotBlank()) { "Name the strategy" }
        val params = planJson.encodeToString(Preset(sha256(code), overrides.toMap(), costs))
        for (i in 0..10000) {
            val file = directory / (if (i == 0) "$slug.pine" else "$slug ($i).pine")
            val settings = Revision.parameters(file)
            if (Storage.exists(file) || !Storage.create(settings, params)) continue
            try {
                if (Storage.create(file, code)) return file
            } catch (e: Exception) {
                Storage.delete(settings)
                throw e
            }
            Storage.delete(settings)
        }
        error("Too many revisions. Choose a new name.")
    }

    fun list(directory: Path = scripts): List<Path> = Storage.list(directory).filter { it.name.endsWith(".pine") }
    fun source(path: Path): String = Storage.readText(path, 131072).also {
        require(it.isNotBlank() && it.length <= 32768 && !it.contains('\u0000')) { "Expected a UTF-8 strategy" }
    }
    fun choose(title: String): Path? = selectFile(title)
    fun openFolder(directory: Path) = showDirectory(directory)

    private fun csv(text: String): String {
        // Keep script-provided fields inert when the CSV is opened in a spreadsheet.
        val clean = text.map { if (it.isISOControl()) ' ' else it }.joinToString("").trim()
        val literal = if (clean.firstOrNull() in listOf('=', '+', '-', '@')) "'$clean" else clean
        return "\"" + literal.replace("\"", "\"\"") + "\""
    }

    /** Reproduction bundle with exact parameters, orders and input hashes. No credentials or raw exchange archives. */
    suspend fun report(r: Result, directory: Path = reports, includeEquity: Boolean = true, check: () -> Unit = {}): Path {
        val token = Uuid.random().toString().take(8)
        val file = directory / "${r.market.symbol.filter { it.isLetterOrDigit() }}-${r.id.take(10)}-$token.zip"
        writeBundle(file, { member -> export(r, includeEquity, check, member) }, check)
        return file
    }

    internal fun export(r: Result, includeEquity: Boolean, check: () -> Unit, member: Member) {
        member("strategy.pine") { append(r.request.code) }
        member("run.txt") {
            appendLine("Market Replay $APP_VERSION | Simulation")
            appendLine("Exported ${Clock.System.now()}")
            appendLine("Run ${r.id}")
            appendLine("Script SHA-256 ${sha256(r.request.code)}")
            appendLine("${r.market.label} | ${r.market.origin.caption}")
            appendLine("Bars [${r.market.bars.start}, ${r.market.bars.time(r.until)}) UTC milliseconds")
            appendLine("First eligible signal index ${r.request.from}")
            appendLine("Source interval ${r.market.source.minutes}m")
            appendLine("Unknown order ${r.request.tie}, intrabar checks ${r.request.refine}, end settlement ${r.request.settle}")
            appendLine("Requested ${r.request.costs}")
            appendLine("Effective ${r.costs}")
            appendLine("Changed stop ${r.request.changed}")
            appendLine("Inputs")
            for (input in r.inputs) appendLine("${input.key}=${input.value}")
            appendLine("${r.metrics}")
            appendLine("Funding rates loaded ${r.market.funding.size}. Estimated marks ${r.market.funding.count { it.estimated }}")
            appendLine("Snapshot filters are current assumptions, not a reconstruction of past exchange rules.")
            appendLine("Intrabar times denote source intervals unless a finer execution sequence was used.")
            appendLine("Archive SHA-256 in load order")
            for (hash in r.market.hashes) appendLine(hash)
            for ((time, prints) in r.request.tapes.toList().sortedBy { it.first }) appendLine("Prints $time ${prints.hash}")
        }
        member("trades.csv") {
            appendLine("id,tag,signal_bar,line,side,entry_ms,entry,units,initial_stop,initial_target,exit_ms,exit,reason,fees,slippage,funding,net,ambiguous")
            for ((i, d) in r.deals.withIndex()) {
                if (i % 1024 == 0) check()
                val t = d.trade
                appendLine("${t.id},${csv(d.key.tag)},${d.key.signal},${d.signal.orderLine},${t.side}," +
                    "${d.enteredAt},${t.entry.price},${t.size},${t.stop ?: ""},${t.target ?: ""}," +
                    "${d.exitedAt ?: ""},${t.exit?.price ?: ""},${d.reason ?: "OPEN"}," +
                    "${t.fees},${d.friction},${d.funding},${d.net(r.mark)},${d.ambiguous}")
            }
        }
        member("evidence.csv") {
            appendLine("trade,bar,at_ms,resolution,worst_net,best_net,selected")
            for (d in r.deals) for (p in d.evidence) {
                appendLine("${d.trade.id},${p.bar},${p.at},${p.resolution},${p.worstNet},${p.bestNet},${p.chosen ?: "HELD"}")
            }
        }
        member("decisions.csv") {
            appendLine("trade,guard_line,guard,field,previous,current")
            for ((j, d) in r.deals.withIndex()) {
                if (j % 2048 == 0) check()
                val reason = csv(d.signal.guard)
                for ((i, key) in d.signal.names.withIndex()) {
                    appendLine("${d.trade.id},${d.signal.guardLine},$reason,${csv(key)}," +
                        "${d.signal.before[i]},${d.signal.now[i]}")
                }
            }
        }
        if (includeEquity) member("equity.csv") {
            appendLine("bar,close_time_exclusive_ms,equity")
            for (i in r.equity.indices) {
                if (i % 2048 == 0) check()
                appendLine("$i,${r.market.bars.time(i + 1)},${r.equity[i]}")
            }
        }
    }
}
