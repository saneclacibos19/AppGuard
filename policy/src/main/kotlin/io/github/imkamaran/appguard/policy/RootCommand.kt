package io.github.imkamaran.appguard.policy

/**
 * Turns a finished root command into a result with the limits the app applies: a timeout, an
 * output cap and a non-zero exit are all failures, and the message a caller sees says which one.
 *
 * Kept apart from the process plumbing so the rules can be tested without a device: the app feeds
 * it what actually happened, the tests feed it a fake root that answers garbage, floods output or
 * never returns.
 */
object RootCommand {
    /** Combined stdout+stderr above this is treated as a broken command, not as data. */
    const val MAX_OUTPUT_CHARS = 262_144

    /** How much of a failing command's output is kept in the error message. */
    const val MAX_ERROR_CHARS = 300

    /** What a caller should do after [decide]: either the output or the reason it is unusable. */
    sealed interface Outcome {
        data class Ok(val output: String) : Outcome
        data class Failed(val reason: String) : Outcome
    }

    fun decide(
        output: String,
        exitCode: Int,
        timedOut: Boolean = false,
        readerStuck: Boolean = false,
    ): Outcome = when {
        timedOut -> Outcome.Failed("timed out waiting for root")
        readerStuck -> Outcome.Failed("root output incomplete")
        output.length > MAX_OUTPUT_CHARS -> Outcome.Failed("root output too large")
        exitCode != 0 -> Outcome.Failed(output.trim().take(MAX_ERROR_CHARS).ifBlank { "su exited with $exitCode" })
        else -> Outcome.Ok(output)
    }
}
