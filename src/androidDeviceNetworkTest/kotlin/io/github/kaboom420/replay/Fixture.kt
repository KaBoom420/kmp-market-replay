package io.github.kaboom420.replay

import androidx.test.platform.app.InstrumentationRegistry

internal fun fixtureHome(): okio.Path {
    initializeReplay(InstrumentationRegistry.getInstrumentation().targetContext)
    return Storage.root / "network-exercise"
}
