package one.vafa.tv2

import org.junit.Assert.*
import org.junit.Test

class RemoteKeysTest {
    private val keys = RemoteKeys()

    @Test fun missingReleaseDoesNotTrapNextClick() {
        keys.consumePress(1, 23, 100)
        assertTrue(keys.isContinuation(1, 23, 100, false, 1))
        assertFalse(keys.isContinuation(1, 23, 200, false, 0))
        assertFalse(keys.isContinuation(1, 23, 200, true, 0))
    }

    @Test fun remotesDoNotConsumeEachOthersEvents() {
        keys.consumePress(1, 23, 100)
        assertFalse(keys.isContinuation(2, 23, 100, false, 0))
        assertFalse(keys.isContinuation(2, 23, 100, true, 0))
        assertTrue(keys.isContinuation(1, 23, 100, true, 0))
        assertFalse(keys.isContinuation(1, 23, 100, true, 0))
    }

    @Test fun freshDownWithReusedTimestampIsAccepted() {
        keys.consumePress(1, 23, 0)
        assertFalse(keys.isContinuation(1, 23, 0, false, 0))
    }
}
