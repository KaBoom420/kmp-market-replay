import XCTest

final class MarketReplayUITests: XCTestCase {
    @MainActor
    func testPortraitAndLandscape() throws {
        let app = XCUIApplication()
        XCUIDevice.shared.orientation = .portrait
        app.launch()
        XCTAssertTrue(app.wait(for: .runningForeground, timeout: 20))
        let nav = app.descendants(matching: .any)["workspace-game"]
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
