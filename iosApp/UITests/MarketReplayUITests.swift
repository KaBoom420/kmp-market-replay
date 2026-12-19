import XCTest

final class MarketReplayUITests: XCTestCase {
    @MainActor
    func testPortraitAndLandscape() throws {
        let app = XCUIApplication()
        XCUIDevice.shared.orientation = .portrait
        app.launch()
        XCTAssertTrue(app.wait(for: .runningForeground, timeout: 20))
        let items = app.descendants(matching: .any)
        let live = items["workspace-live"]
        let replay = items["workspace-replay"]
        let forward = items["workspace-forward"]
        let nav = items["workspace-game"]
        XCTAssertTrue(live.waitForExistence(timeout: 20), app.debugDescription)
        XCTAssertLessThan(live.frame.midX, replay.frame.midX)
        XCTAssertLessThan(replay.frame.midX, forward.frame.midX)
        XCTAssertLessThan(forward.frame.midX, nav.frame.midX)
        XCTAssertTrue(items["undo"].waitForExistence(timeout: 10))
        let addPair = items["add-pair"]
        XCTAssertTrue(addPair.waitForExistence(timeout: 10))
        addPair.tap()
        let eth = items["choice-ETHUSDT"]
        XCTAssertTrue(eth.waitForExistence(timeout: 10))
        eth.tap()
        items["pair-frame-5"].tap()
        let confirm = items["confirm-pair"]
        if !confirm.isHittable { app.swipeUp() }
        confirm.tap()
        XCTAssertTrue(items["pair-ETHUSDT-5"].waitForExistence(timeout: 10))
        replay.tap()
        XCTAssertTrue(items["market-chart"].waitForExistence(timeout: 15), app.debugDescription)
        XCTAssertTrue(nav.waitForExistence(timeout: 20), app.debugDescription)
        nav.tap()
        let flat = app.descendants(matching: .any)["pick-FLAT"]
        XCTAssertTrue(flat.waitForExistence(timeout: 10), app.debugDescription)
        flat.tap()
        let lock = app.descendants(matching: .any)["lock-practice"]
        XCTAssertTrue(lock.waitForExistence(timeout: 5))
        lock.tap()
        let reveal = app.descendants(matching: .any)["reveal"]
        XCTAssertTrue(reveal.waitForExistence(timeout: 10), app.debugDescription)
        reveal.tap()
        XCUIDevice.shared.orientation = .landscapeLeft
        XCTAssertTrue(nav.waitForExistence(timeout: 10))
        XCTAssertEqual(app.state, .runningForeground)
    }
}
