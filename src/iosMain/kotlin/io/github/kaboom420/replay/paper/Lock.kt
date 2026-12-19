@file:OptIn(kotlin.concurrent.atomics.ExperimentalAtomicApi::class)

package io.github.kaboom420.replay.paper

import okio.Path
import kotlin.concurrent.atomics.AtomicReference

/** The sandbox has a single process, but UIKit may create multiple scenes. */
private val active = AtomicReference(setOf<Path>())

internal actual suspend fun claim(folder: Path): Lease {
    while (true) {
        val old = active.load()
        require(folder !in old) { "Already running in another window" }
        if (active.compareAndSet(old, old + folder)) break
    }
    return Lease {
        while (true) {
            val old = active.load()
            if (active.compareAndSet(old, old - folder)) break
        }
    }
}
