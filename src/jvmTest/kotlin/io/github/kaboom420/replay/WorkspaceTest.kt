package io.github.kaboom420.replay

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import io.github.kaboom420.chart.binance.*
import io.github.kaboom420.replay.ai.Provider
import io.github.kaboom420.replay.engine.*
import io.github.kaboom420.replay.paper.*
import io.github.kaboom420.replay.ui.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.swing.Swing
import okio.Path.Companion.toPath
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import kotlin.test.*

/** Drive the same controls as the app. No exchange requests or model credentials. */
@OptIn(ExperimentalTestApi::class)
class WorkspaceTest {
    @get:Rule val ui = createComposeRule()
    @get:Rule val folder = TemporaryFolder()

    private val session = CoroutineScope(Dispatchers.Swing + SupervisorJob())
    private lateinit var d: Desk

    @BeforeTest fun open() {
        val replay = Engine.run(Market.sample(4), Request(Examples.average.code, Costs(tickSize = 0.01)))
        val fixture = object : MarketFeed {
            override fun observe(request: MarketRequest) = flow<QuoteUpdate> { awaitCancellation() }
        }
        val station = Station(session, fixture, folder.root.path.toPath())
        d = Desk(session, station = station)
        d.publish(DisplayRun(replay), true)
        ui.setContent { AppContent(d) }
    }

    @AfterTest fun close() {
        try {
            if (::d.isInitialized) runBlocking { withTimeout(12_000) { d.station.shutdown() } }
        } finally { session.cancel() }
    }

    private fun node(tag: String) = ui.onNodeWithTag(tag)
    private fun hit(tag: String) = node(tag).performClick()
    private fun waitFor(condition: () -> Boolean) = ui.waitUntil(10_000) { condition() }

    @Test fun savedRevisionToFourAccountsThenPauseAll() {
        hit("save-script")
        node("save-name").performTextReplacement("Demo session")
        hit("save-new")
        waitFor { d.busy == null && d.recentScript != null }
        val saved = Library.scripts / requireNotNull(d.recentScript)
        val revision = Revision.read(saved)
        assertEquals(Examples.average.code, revision.code)
        ui.runOnIdle { d.editCode("incomplete draft") }
        hit("workspace-forward")
        hit("forward-setup")
        node("paper-symbols").performTextReplacement("BTCUSDC,ETHUSDT")
        node("forward-5").performClick()
        ui.onNodeWithText("Apply public Binance contract rules").performScrollTo().performClick()
        node("start-forward").performScrollTo().assertIsEnabled().performClick()
        val station = d.station
        waitFor { d.busy == null && station.accounts.value.size == 4 && station.connections.value == 4 }
        val slots = station.accounts.value
        assertEquals(setOf("BTCUSDC", "ETHUSDT"), slots.map { it.plan.instrument.symbol }.toSet())
        assertEquals(setOf(5, 15), slots.map { it.plan.instrument.minutes }.toSet())
        assertTrue(slots.all { it.plan.code == revision.code && it.plan.sha == sha256(revision.code) })
        hit("pause-all")
        waitFor { slots.all { it.state.value.phase == Phase.PAUSED } }
        hit("resume-all")
        waitFor { station.connections.value == 4 }
        hit("pause-all")
        waitFor { slots.all { it.state.value.phase == Phase.PAUSED } }
        hit("workspace-replay")
        assertEquals("incomplete draft", d.source.text.toString())
    }

    @Test fun blindModelReceivesOnlyPrefixAndCannotSeeChoice() {
        var received: String? = null
        ui.runOnIdle {
            d.assistant.provider = object : Provider {
                override val label = "Test model"
                override suspend fun ask(prompt: String): String {
                    received = prompt
                    return "SHORT"
                }
            }
        }
        hit("workspace-game")
        waitFor { d.workspace == Workspace.CHALLENGE && d.busy == null }
        val round = assertNotNull(d.round)
        hit("pick-LONG")
        node("lock-model").performScrollTo().performClick()
        waitFor { d.lock != null && d.busy == null }
        assertEquals(round.view.prompt, received)
        assertNull(d.outcome)
        assertEquals(Pick.SHORT, d.lock?.model)
        node("reveal").performScrollTo().performClick()
        val result = assertNotNull(d.outcome)
        assertEquals(Pick.LONG, result.human.pick)
        assertEquals(Pick.SHORT, result.model?.pick)
        assertEquals(108, result.path.size)
    }

    @Test fun aiDraftReviewDoesNotTriggerRunOrReplaceNewerEdits() {
        val original = d.result
        val prompts = mutableListOf<String>()
        val draft = "strategy(\"Alternative\")\nif close > open\n    strategy.entry(\"L\", strategy.long)"
        ui.runOnIdle {
            d.assistant.provider = object : Provider {
                override val label = "Test model"
                override suspend fun ask(prompt: String): String {
                    prompts += prompt
                    return draft
                }
            }
        }
        hit("assistant")
        node("prompt").performTextInput("A long-only rule")
        hit("preview")
        val expected = assertNotNull(d.assistant.preview)
        assertTrue(prompts.isEmpty())
        node("prompt").performTextInput(" with a stop")
        hit("send")
        val revised = assertNotNull(d.assistant.preview)
        assertNotEquals(expected, revised)
        assertTrue(prompts.isEmpty())
        hit("send")
        waitFor { d.assistant.reply != null && d.assistant.busy == null }
        assertEquals(revised, prompts.single())
        assertSame(original, d.result)
        assertEquals(Examples.average.code, d.source.text.toString())
        node("apply-draft").performScrollTo().performClick()
        assertEquals(draft, d.source.text.toString())
        assertSame(original, d.result)
        ui.runOnIdle {
            d.assistant.restore()
            assertEquals(Examples.average.code, d.source.text.toString())
            d.editCode("newer edit")
            d.assistant.apply(requireNotNull(d.assistant.reply))
            assertEquals("newer edit", d.source.text.toString())
        }
    }
}
