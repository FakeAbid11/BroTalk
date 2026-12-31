package com.fakeabid11.brotalk

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

class PushRegistrationTest {
    @Test fun changingLoginsWhileWaitingForFirebaseCancelsSubmission() = runTest {
        val started = CompletableDeferred<Unit>()
        val token = CompletableDeferred<String>()
        var current = true
        val outcome = async {
            registerPush({ current }, { started.complete(Unit); token.await() }) { fail("Account changed") }
        }
        started.await()
        current = false
        token.complete("old")
        assertFalse(outcome.await())
        assertFalse(registerPush({ false }, { error("Stale worker fetched a token") }) {})
    }

    @Test fun retriesReadTheNewTokenAndOnlyReportSuccessForTheSameLogin() = runTest {
        var current = true
        var latest = "original"
        val submitted = mutableListOf<String>()
        val failed = runCatching {
            registerPush({ current }, { latest }) { submitted += it; error("offline") }
        }
        assertTrue(failed.isFailure)
        latest = "replacement"
        assertTrue(registerPush({ current }, { latest }) { submitted += it })
        assertEquals(listOf("original", "replacement"), submitted)
        assertFalse(registerPush({ current }, { latest }) { current = false })
    }
}
