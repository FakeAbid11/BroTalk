package com.fakeabid11.brotalk
import org.junit.Assert.*
import org.junit.Test
class UsernameTest {
    @Test fun usernamesUseOneCanonicalLoginIdentity() {
        val pattern=Regex("^[A-Za-z][A-Za-z0-9_]{2,23}$")
        assertTrue(pattern.matches("FakeAbid"));assertTrue(pattern.matches("Friend_12"))
        for(name in listOf("ab","ab id","1abc","a".repeat(25)))assertFalse(pattern.matches(name))
        assertEquals("fakeabid","FakeAbid".lowercase(java.util.Locale.ROOT))
    }
}
