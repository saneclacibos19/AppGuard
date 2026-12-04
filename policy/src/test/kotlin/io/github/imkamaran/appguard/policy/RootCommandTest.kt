package io.github.imkamaran.appguard.policy

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The rules a root command's outcome must obey, tested without a device. */
class RootCommandTest {

    private fun failed(outcome: RootCommand.Outcome): String {
        assertTrue("expected a failure, got $outcome", outcome is RootCommand.Outcome.Failed)
        return (outcome as RootCommand.Outcome.Failed).reason
    }

    @Test
    fun aSuccessfulCommandKeepsItsOutput() {
        val outcome = RootCommand.decide("AGVPN_10342\n", exitCode = 0)
        assertEquals("AGVPN_10342\n", (outcome as RootCommand.Outcome.Ok).output)
    }

    @Test
    fun aSilentTimeoutIsAFailureNotAnEmptySuccess() {
        assertEquals("timed out waiting for root", failed(RootCommand.decide("", exitCode = -1, timedOut = true)))
    }

    @Test
    fun aFloodOfOutputIsRejected() {
        val huge = "x".repeat(RootCommand.MAX_OUTPUT_CHARS + 1)
        assertEquals("root output too large", failed(RootCommand.decide(huge, exitCode = 0)))
    }

    @Test
    fun aStuckReaderIsAFailure() {
        assertEquals("root output incomplete", failed(RootCommand.decide("partial", exitCode = 0, readerStuck = true)))
    }

    @Test
    fun aNonZeroExitCarriesTheCommandMessage() {
        assertEquals("Permission denied", failed(RootCommand.decide("Permission denied\n", exitCode = 1)))
    }

    @Test
    fun aNonZeroExitWithoutOutputSaysWhatHappened() {
        assertEquals("su exited with 3", failed(RootCommand.decide("  \n", exitCode = 3)))
    }

    @Test
    fun anUnrealisticallyLongErrorMessageIsTrimmed() {
        val reason = failed(RootCommand.decide("e".repeat(5_000), exitCode = 1))
        assertEquals(RootCommand.MAX_ERROR_CHARS, reason.length)
    }
}
