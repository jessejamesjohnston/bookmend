package com.merrimentlabs.bookmend.update

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Every answer GitHub can give the update check, and what it asks. */
@RunWith(RobolectricTestRunner::class)
class UpdateCheckerTest {

    private fun check(github: FakeGitHub, installed: String = "0.1.0") = runBlocking { github.checker.check(installed) }

    @Test
    fun aNewerReleaseIsAvailableWithoutItsV() {
        assertEquals(UpdateCheckResult.Available("0.2.0"), check(FakeGitHub(body = """{"tag_name":"v0.2.0","name":"x"}""")))
    }

    @Test
    fun theSameOrAnOlderReleaseIsTheLatest() {
        assertEquals(UpdateCheckResult.UpToDate, check(FakeGitHub(body = """{"tag_name":"v0.1.0"}""")))
        assertEquals(UpdateCheckResult.UpToDate, check(FakeGitHub(body = """{"tag_name":"0.0.9"}""")))
    }

    @Test
    fun noPublishedReleaseIsSaidSo() {
        assertEquals(UpdateCheckResult.NoRelease, check(FakeGitHub(code = 404, body = "")))
    }

    @Test
    fun aServerErrorARateLimitOrAnOddAnswerFails() {
        assertEquals(UpdateCheckResult.Failed, check(FakeGitHub(code = 500)))
        assertEquals(UpdateCheckResult.Failed, check(FakeGitHub(code = 403)))
        assertEquals(UpdateCheckResult.Failed, check(FakeGitHub(body = "not json")))
        assertEquals(UpdateCheckResult.Failed, check(FakeGitHub(body = """{"tag_name":"nightly"}""")))
        assertEquals(UpdateCheckResult.Failed, check(FakeGitHub(body = """{"name":"no tag"}""")))
    }

    @Test
    fun anAnswerFarLargerThanAReleaseIsRefusedNotRead() {
        // A real answer is a few kilobytes; a megabyte is not GitHub's answer, and is never held whole.
        val huge = """{"tag_name":"v9.0.0","body":"""" + "x".repeat(1_000_000) + """"}"""
        assertEquals(UpdateCheckResult.Failed, check(FakeGitHub(body = huge)))
    }

    @Test
    fun anErrorWhileReadingTheAnswerEndsAsAFailedCheckNotACrash() {
        val github = FakeGitHub()
        github.stream = { object : java.io.InputStream() { override fun read(): Int = throw OutOfMemoryError("too big") } }
        assertEquals(UpdateCheckResult.Failed, check(github))
    }

    @Test
    fun anAnswerThatTricklesInPastTheTotalTimeIsAFailedCheck() {
        val github = FakeGitHub()
        github.stream = {
            object : java.io.InputStream() {
                override fun read(): Int { Thread.sleep(20); return '{'.code }
                override fun read(b: ByteArray, off: Int, len: Int): Int { b[off] = read().toByte(); return 1 }
            }
        }
        val started = System.currentTimeMillis()
        assertEquals(UpdateCheckResult.Failed, runBlocking { github.checker(totalMillis = 300).check("0.1.0") })
        assertTrue("it gave up near the limit", System.currentTimeMillis() - started < 3_000)
    }

    @Test
    fun noConnectionIsOffline() {
        assertEquals(UpdateCheckResult.Offline, check(FakeGitHub(offline = true)))
    }

    @Test
    fun itAsksOneAddressWithTheAppsNameAndNothingElse() {
        val github = FakeGitHub()
        check(github)
        assertEquals(listOf("https://api.github.com/repos/jessejamesjohnston/bookmend/releases/latest"), github.asked)
        assertEquals(mapOf("Accept" to "application/vnd.github+json", "User-Agent" to "Bookmend"), github.headers.single())
    }

    @Test
    fun versionsCompareNumberByNumber() {
        assertEquals(true, AppVersion.isNewer("v0.10.0", "0.9.0"))
        assertEquals(false, AppVersion.isNewer("1.0", "1.0.0"))
        assertEquals(false, AppVersion.isNewer("v1.0.0-beta1", "1.0.0"))
        assertNull(AppVersion.isNewer("latest", "1.0.0"))
        assertTrue(AppVersion.parse("V2.3") == listOf(2, 3))
        assertFalse(AppVersion.isNewer("0.1.0", "0.1.0")!!)
        assertEquals("0.2.0", AppVersion.display("v0.2.0"))
    }
}
