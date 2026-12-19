package io.github.kaboom420.replay.paper

import io.github.kaboom420.replay.Storage
import io.github.kaboom420.replay.sha256
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.yield
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okio.Path

/** Immutable input pages. Only the short, current tail is replaced on a fill or a final close. */
@Serializable
private data class Page(val index: Int, val previous: String, val events: List<Step>)

@Serializable
private data class Tail(val index: Int, val previous: String, val events: List<Step>, val receipt: String)

internal data class SavedAccount(val file: Path, val plan: Plan?, val error: String? = null)

/**
 * The plan pins the script, inputs, execution model and simulated capital. Every page includes the
 * digest of the page before it. This detects accidental damage, not deliberate edits by the owner.
 * The tail is committed last, so an interrupted rollover cannot erase the prior checkpoint.
 */
internal class Journal private constructor(
    private val root: Path, val paper: Paper, private var index: Int,
    private var previous: String, events: List<Step>, private var last: String?,
) {
    private val folder = root / paper.plan.id
    private val buffered = ArrayList(events)

    suspend fun commit(step: Step) = commit(listOf(step))

    suspend fun commit(steps: List<Step>) {
        if (steps.isEmpty() && last != null) return
        val head = folder / HEAD
        if (last != null) {
            require(sha256(Storage.binary(head, MAX_BYTES)) == last) {
                "This account changed in another window. Reopen it before resuming."
            }
        }
        buffered.addAll(steps)
        var first = 0
        while (buffered.size - first >= PAGE_SIZE) {
            val group = buffered.subList(first, first + PAGE_SIZE)
            val payload = Json.encodeToString(Page(index, previous, group)).encodeToByteArray()
            Storage.saveBinary(folder / "$index.json", payload)
            previous = sha256(payload)
            index++
            first += PAGE_SIZE
        }
        if (first > 0) buffered.subList(0, first).clear()
        val body = Tail(index, previous, buffered, sha256(paper.receipt()))
        val bytes = protect(Json.encodeToString(body)).encodeToByteArray()
        Storage.saveBinary(head, bytes)
        last = sha256(bytes)
    }

    companion object {
        private const val PAGE_SIZE = 256
        private const val MAX_BYTES = 500_000
        private const val HEAD = "checkpoint.json"
        private const val PLAN = ".plan.json"
        val home get() = Storage.root / "paper-v1"

        private fun protect(text: String): String = "${sha256(text)}\n$text"
        private fun unwrap(text: String): String {
            val value = text.substringAfter('\n')
            require(text.indexOf('\n') == 64 && sha256(value) == text.take(64)) { "Damaged forward-test file" }
            return value
        }

        private fun readPlan(path: Path): Pair<Plan, String> {
            val body = unwrap(Storage.readText(path, MAX_BYTES))
            val data = planJson.decodeFromString<Plan>(body)
            require(path.name == data.id + PLAN) { "Saved account ID does not match" }
            return data to sha256(body)
        }

        /** A damaged record stays on disk and does not hide other accounts. */
        fun list(root: Path = home): List<SavedAccount> =
            Storage.list(root).filter { it.name.endsWith(PLAN) }.map { file ->
                try {
                    SavedAccount(file, readPlan(file).first)
                } catch (_: Exception) {
                    SavedAccount(file, null, "Cannot verify ${file.name}")
                }
            }.sortedByDescending { it.plan?.created ?: 0L }

        suspend fun create(plan: Plan, root: Path = home): Journal {
            val file = root / (plan.id + PLAN)
            require(!Storage.exists(file)) { "That paper account already exists" }
            val serialized = planJson.encodeToString(plan)
            val journal = Journal(root, Paper(plan), 0, sha256(serialized), emptyList(), null)
            journal.commit(emptyList())
            check(Storage.create(file, protect(serialized))) { "Cannot register this paper account" }
            return journal
        }

        suspend fun open(plan: Plan, root: Path = home): Journal {
            val (disk, seed) = readPlan(root / (plan.id + PLAN))
            require(plan == disk) { "Account settings have changed" }
            val folder = root / plan.id
            val bytes = Storage.binary(folder / HEAD, MAX_BYTES)
            val tail = Json.decodeFromString<Tail>(unwrap(bytes.decodeToString(throwOnInvalidSequence = true)))
            require(tail.index in 0..100_000 && tail.events.size < PAGE_SIZE)
            var previous = seed
            val paper = Paper(disk)
            for (p in 0 until tail.index) {
                currentCoroutineContext().ensureActive()
                val encoded = Storage.binary(folder / "$p.json", MAX_BYTES)
                val page = Json.decodeFromString<Page>(encoded.decodeToString(throwOnInvalidSequence = true))
                require(page.index == p && page.previous == previous && page.events.size == PAGE_SIZE) {
                    "Corrupt forward-test page $p"
                }
                previous = sha256(encoded)
                for (event in page.events) paper.restore(event)
                if (p % 8 == 0) yield()
            }
            require(previous == tail.previous) { "Missing or damaged history page" }
            for (event in tail.events) paper.restore(event)
            require(sha256(paper.receipt()) == tail.receipt) {
                "Restored positions differ from the last checkpoint. The original journal is unchanged."
            }
            return Journal(root, paper, tail.index, previous, tail.events, sha256(bytes))
        }
    }
}
