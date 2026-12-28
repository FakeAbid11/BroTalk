package com.fakeabid11.brotalk

import kotlinx.coroutines.test.runTest
import org.json.JSONArray
import org.junit.Assert.*
import org.junit.Test
import java.io.File

class AppUpdateTest {
    private val service = "https://project.test"
    private val hash = "a".repeat(64)
    private val path = "$service/storage/v1/object/sign/brotalk-updates/0.1.11/android/$hash"
    private val first = "$path/0?token=first"
    private val second = "$path/1?token=second"
    private fun manifest() = obj(
        "available" to true, "size" to UPDATE_PART_SIZE + 1, "version" to "0.1.11", "sha256" to hash,
        "urls" to JSONArray().put(first).put(second),
    )

    @Test fun acceptsOnlyNewerStableVersions() {
        val result = parseUpdate(manifest(), "0.1.9", service)!!
        assertEquals("0.1.11", result.update.version)
        assertEquals(listOf(first, second), result.parts.map { it.toString() })
        assertNull(parseUpdate(manifest(), "0.1.11", service))
        assertNull(parseUpdate(manifest(), "0.2.0", service))
        assertNull(parseUpdate(obj("available" to false), "0.1.10", service))
        for (version in listOf("1.0", "0.01.11", "0.1.11-rc", "1000000.0.0")) {
            assertThrows(IllegalArgumentException::class.java) {
                parseUpdate(manifest().put("version", version), "0.1.10", service)
            }
        }
    }

    @Test fun rejectsOtherOriginsCredentialsMissingPartsAndWrongOrder() {
        for (url in listOf(
            first.replace("https:", "http:"), first.replace(service, "$service:8080"),
            first.replace(service, "$service.unrelated.test"), first.replace("//", "//user@"),
            first.replace("android", "windows"), first.substringBefore("?"), first + "#extra", second,
        )) {
            val data = manifest().put("urls", JSONArray().put(url).put(second))
            assertThrows(IllegalArgumentException::class.java) { parseUpdate(data, "0.1.10", service) }
        }
        assertThrows(IllegalArgumentException::class.java) {
            parseUpdate(manifest().put("urls", JSONArray().put(first)), "0.1.10", service)
        }
    }

    @Test fun rejectsUnboundedOrInconsistentMetadata() {
        for (size in listOf(0L, -1L, 134217729L, 4294967296L + UPDATE_PART_SIZE + 1, 5242881.5)) {
            assertThrows(IllegalArgumentException::class.java) {
                parseUpdate(manifest().put("size", size), "0.1.10", service)
            }
        }
        assertThrows(IllegalArgumentException::class.java) {
            parseUpdate(manifest().put("sha256", "not-a-hash"), "0.1.10", service)
        }
    }

    @Test fun verifiesFileBeforeHandingOffToInstaller() = runTest {
        val file = File.createTempFile("update", ".apk")
        try {
            val update = AppUpdate("0.1.11", "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad", 3)
            file.writeText("abc")
            update.checkFile(file)
            for (changed in listOf("abd", "ab", "abcd")) {
                file.writeText(changed)
                assertTrue(runCatching { update.checkFile(file) }.isFailure)
            }
        } finally {
            file.delete()
        }
    }
}
