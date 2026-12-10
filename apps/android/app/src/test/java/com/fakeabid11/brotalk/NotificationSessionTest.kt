package com.fakeabid11.brotalk

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NotificationSessionTest {
    private val posted = SessionVersions().restarted().loginChanged()

    private fun opens(current: SessionVersions, currentActor: String = "alice", call: Boolean = false) =
        notificationMatchesSession("alice", posted.revision, posted.loginGeneration, call, currentActor, current)

    @Test fun deliveredMessageStillOpensAfterProcessRestart() {
        val restored = posted.restarted().restarted()
        assertTrue(opens(restored))
    }

    @Test fun deliveredCallActionCannotSurviveProcessRestart() {
        assertTrue(opens(posted, call = true))
        assertFalse(opens(posted.restarted(), call = true))
    }

    @Test fun logoutThenLoginToSameAccountInvalidatesOldMessage() {
        val loggedOut = posted.loginChanged()
        assertFalse(opens(loggedOut, currentActor = ""))
        val loggedInAgain = loggedOut.loginChanged()
        assertFalse(opens(loggedInAgain))
        assertFalse(opens(loggedInAgain.restarted()))
    }

    @Test fun differentAccountCannotUseTheMessageLink() {
        assertFalse(opens(posted, currentActor = "bob"))
        assertFalse(opens(posted.loginChanged(), currentActor = "bob"))
    }

    @Test fun legacyCallNavigationRetainsItsStrictRevisionCheck() {
        assertTrue(notificationMatchesSession("alice", posted.revision, null, false, "alice", posted))
        assertTrue(notificationMatchesSession("alice", posted.revision, null, true, "alice", posted))
        assertFalse(notificationMatchesSession("alice", posted.revision, null, true, "alice", posted.restarted()))
    }

    @Test fun legacyMessageLinkSurvivesRestartForTheSameAccount() {
        assertTrue(notificationMatchesSession("alice", posted.revision, null, false, "alice", posted.restarted()))
        assertFalse(notificationMatchesSession("alice", posted.revision, null, false, "bob", posted.restarted()))
    }

    @Test fun legacyUntaggedNavigationRemainsCompatible() {
        assertTrue(notificationMatchesSession(null, -1, null, false, "alice", posted))
    }
}
