package io.github.kaboom420.replay

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.*
import io.github.kaboom420.chart.Tool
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
        d = Desk(session, station = station, liveFeed = fixture)
        assertTrue(d.live)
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

    @Test fun addSwitchAndReopenFromTheLiveRail() {
        hit("workspace-live")
        node("pair-rail").assertIsDisplayed()
        node("pair-BTCUSDT-15").assertIsDisplayed()
        val initial = d.pairs.page
        val old = d.liveControls
        ui.runOnIdle { d.liveState.editStudies(old) { add("EMA") } }
        hit("add-pair")
        node("pair-search").performTextReplacement("ETH")
        hit("choice-ETHUSDT")
        hit("pair-frame-5")
        hit("confirm-pair")
        waitFor { d.liveSymbol == "ETHUSDT" && d.liveFrame == 5 }
        assertEquals(5, d.pairs.rows.size)
        assertTrue(d.liveControls.studies.isEmpty())
        hit("pair-BTCUSDT-15")
        assertSame(initial, d.pairs.page)
        assertEquals("EMA", d.liveControls.studies.single().id)
        hit("pair-collapse")
        node("pair-ETHUSDT-5").performScrollTo().performClick()
        assertEquals("ETHUSDT", d.liveSymbol)
        hit("pair-collapse")
        hit("add-pair-wide")
        node("pair-search").performTextReplacement("ETHUSDT")
        hit("confirm-pair")
        assertEquals(5, d.pairs.rows.size)
        hit("add-pair")
        node("pair-search").performTextReplacement("ETHUSDT")
        hit("unpin-ETHUSDT-5")
        ui.runOnIdle { d.dismiss() }
        assertEquals(4, d.pairs.rows.size)
        hit("reopen-pair")
        assertEquals(5, d.pairs.rows.size)
        assertEquals(5, d.liveFrame)
        hit("workspace-replay")
        node("pair-rail").assertIsDisplayed()
        node("market-chart").assertIsDisplayed()
        ui.runOnIdle { assertTrue(d.station.accounts.value.isEmpty()) }
    }

    @Test fun localPairLayoutDoesNotPersistCandlesOrStudyEdits() {
        val path = folder.root.path.toPath() / "saved" / "pairs.json"
        val open = PairTabs.restore(path, null)
        open.pin(Instrument("ETHUSDC", 30), false)
        open.toggle()
        open.page.chart.state.editStudies(open.page.chart.controls) { add("EMA") }
        val again = PairTabs.restore(path, null)
        assertTrue(open.saved)
        assertEquals(open.layout, again.layout)
        assertTrue(again.page.chart.controls.studies.isEmpty())
        assertEquals(0, again.page.history.size)
        Storage.save(path, "invalid")
        val recovered = PairTabs.restore(path, null)
        assertFalse(recovered.saved)
        assertEquals(PairLayout(), recovered.layout)
        assertEquals("invalid", Storage.readText(path, 256))
    }

    @Test fun historyViewsAreIndependentAndLiveStateIsUntouched() {
        val first = requireNotNull(d.result)
        val chart = d.chart
        val live = d.pairs.page
        ui.runOnIdle {
            d.chart.editStudies(d.controls) { add("EMA") }
            d.publish(DisplayRun(Engine.run(first.market.copy(symbol = "ETHUSDT"), first.request)), true)
            assertNotSame(chart, d.chart)
            assertTrue(d.controls.studies.isEmpty())
            d.publish(DisplayRun(first), true)
            assertSame(chart, d.chart)
            assertEquals("EMA", d.controls.studies.single().id)
            assertSame(live, d.pairs.page)
        }
    }

    @Test fun chartEditingIsScopedToTheSelectedWorkspace() {
        val x = listOf("live", "replay", "forward", "game").map {
            node("workspace-$it").fetchSemanticsNode().boundsInRoot.left
        }
        assertTrue(x.zipWithNext().all { it.first < it.second })
        val chart = node("market-chart")
        node("undo").assertIsDisplayed().assertIsNotEnabled()
        node("tool-MEASURE").performScrollTo().performClick()
        chart.performTouchInput {
            swipe(Offset(width * 0.18f, height * 0.22f), Offset(width * 0.54f, height * 0.55f), 150)
        }
        node("delete-selection").assertIsDisplayed()
        ui.runOnIdle { assertEquals(Tool.MEASURE, d.chart.drawings.single().tool) }
        chart.performMouseInput { click(Offset(width * 0.7f, height * 0.65f)) }
        node("delete-selection").assertDoesNotExist()
        chart.performMouseInput { click(Offset(width * 0.36f, height * 0.4f)) }
        node("delete-selection").assertIsDisplayed()
        chart.performKeyInput { pressKey(Key.Delete) }
        ui.runOnIdle { assertTrue(d.chart.drawings.isEmpty()) }
        hit("undo")
        ui.runOnIdle { assertEquals(Tool.MEASURE, d.chart.drawings.single().tool) }
        hit("redo")
        ui.runOnIdle { assertTrue(d.chart.drawings.isEmpty()) }
        hit("undo")
        hit("workspace-live")
        node("undo").assertIsDisplayed().assertIsNotEnabled()
        ui.runOnIdle {
            assertTrue(d.live)
            d.liveState.editStudies(d.liveControls) { add("EMA") }
        }
        node("undo").assertIsEnabled().performClick()
        ui.runOnIdle { assertTrue(d.liveControls.studies.isEmpty()) }
        hit("workspace-replay")
        chart.performMouseInput { click(Offset(width * 0.36f, height * 0.4f)) }
        hit("delete-selection")
        ui.runOnIdle { assertTrue(d.chart.drawings.isEmpty()) }
        hit("undo")
        ui.runOnIdle { assertEquals(Tool.MEASURE, d.chart.drawings.single().tool) }
    }

    @Test fun editorRetainsItsOwnDeleteAndUndoKeys() {
        ui.runOnIdle {
            d.chart.editStudies(d.controls) { add("EMA") }
            d.chart.selectStudy(d.controls, d.controls.studies.single().key)
        }
        node("delete-selection").assertIsDisplayed()
        node("script-source").performClick().performTextInputSelection(androidx.compose.ui.text.TextRange(1))
        node("script-source").performKeyInput { pressKey(Key.Delete) }
        ui.runOnIdle {
            assertEquals(Examples.average.code.removeRange(1, 2), d.source.text.toString())
            assertEquals(1, d.controls.studies.size)
        }
        node("script-source").performKeyInput { withKeyDown(Key.CtrlLeft) { pressKey(Key.Z) } }
        ui.runOnIdle { assertEquals(1, d.controls.studies.size) }
        hit("delete-selection")
        ui.runOnIdle { assertTrue(d.controls.studies.isEmpty()) }
        hit("undo")
        ui.runOnIdle { assertEquals(1, d.controls.studies.size) }
    }

    @Test fun coldStartPreparesHistoryWithoutLeavingTheFirstTab() {
        val fresh = Desk(session, archive = Archive(folder.root.path.toPath()), station = d.station, liveFeed = d.liveFeed)
        ui.runOnIdle {
            fresh.symbol("ETHUSDT")
            fresh.frame(5)
            fresh.start()
        }
        waitFor { fresh.busy == null && fresh.result != null }
        ui.runOnIdle {
            assertTrue(fresh.live)
            assertEquals("ETHUSDT", fresh.liveSymbol)
            assertEquals(5, fresh.liveFrame)
            assertFalse(fresh.chart.canUndo)
        }
    }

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
        ui.runOnIdle {
            d.selectAccount(slots.first())
            d.paperState.editStudies(d.paperControls) { add("RSI") }
            d.selectAccount(slots.last())
            assertFalse(d.paperState.canUndo)
            assertTrue(d.paperControls.studies.isEmpty())
            d.selectAccount(slots.first())
            assertEquals("RSI", d.paperControls.studies.single().id)
            d.paperState.undo()
            assertTrue(d.paperControls.studies.isEmpty())
        }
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
