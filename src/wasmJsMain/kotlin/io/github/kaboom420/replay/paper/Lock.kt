@file:OptIn(kotlin.js.ExperimentalWasmJsInterop::class)

package io.github.kaboom420.replay.paper

import kotlinx.coroutines.await
import kotlin.js.JsString
import kotlin.js.Promise
import okio.Path

private fun lock(name: String): Promise<JsString> = js("""
    new Promise(resolve => {
        if (!navigator.locks) { resolve('unavailable'); return; }
        navigator.locks.request(name, {ifAvailable:true}, ticket => {
            if (!ticket) { resolve('busy'); return; }
            return new Promise(release => {
                if (!globalThis.marketReplayWriters) globalThis.marketReplayWriters = new Map();
                globalThis.marketReplayWriters.set(name, release);
                resolve('ok');
            });
        }).catch(() => resolve('unavailable'));
    })
""")
private fun unlock(name: String): Unit = js("""
    (() => {
        const writers = globalThis.marketReplayWriters;
        const release = writers && writers.get(name);
        if (release) { writers.delete(name); release(); }
    })()
""")

/** One writer across tabs sharing this origin. */
internal actual suspend fun claim(folder: Path): Lease {
    val name = "market-replay/$folder"
    when (lock(name).await().toString()) {
        "ok" -> return Lease { unlock(name) }
        "busy" -> error("Already running in another tab")
        else -> error("Forward storage needs HTTPS or localhost and Web Locks support")
    }
}
