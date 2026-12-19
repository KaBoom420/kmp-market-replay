package io.github.kaboom420.replay

import io.github.kaboom420.replay.engine.Limits
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.LocalDate

/** Command-line prefetch for an offline workstation. Use an exclusive end date in UTC. */
object Prepare {
    @JvmStatic
    fun main(args: Array<String>) = runBlocking {
        require(args.size >= 3 && args.drop(3).all { it in setOf("--funding", "--filters", "--offline") }) {
            "Expected SYMBOL[,SYMBOL...] START UNTIL [--funding] [--filters] [--offline]"
        }
        val assets = args.first().split(',').map(String::uppercase).distinct()
        val first = LocalDate.parse(args[1])
        val end = LocalDate.parse(args[2])
        val archive = Archive()
        val online = "--offline" !in args
        for (symbol in assets) {
            val spec = PeriodSpec(symbol, first, end)
            val m = archive.open(spec, 1, online, includeFunding = "--funding" in args) {
                System.err.println("$symbol · $it")
            }
            if ("--filters" in args) {
                val filters = if (online) Limits.refresh(symbol) else requireNotNull(Limits.read(symbol))
                println("filters=${filters.encode()}")
            }
            println("${m.symbol} ${m.period} · ${m.source.size} minutes · ${m.hashes.size} verified files" +
                " · ${m.funding.size} funding events · ${m.funding.count { it.estimated }} estimates")
        }
    }
}
