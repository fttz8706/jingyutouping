// Jingyu Cast · GPL-3.0
package io.github.jqssun.airplay.renderer

/**
 * One instance per mirror stream. Input and output have a single codec writer.
 * A replacement GL thread may finish alongside the old one, so the first successful
 * visible submission is recorded only once. Zero milliseconds is a valid sample.
 */
internal class FirstFrames(private val startMs: Long) {
    @Volatile var input: Long? = null
        private set
    @Volatile var output: Long? = null
        private set
    @Volatile var submitted: Long? = null
        private set

    fun received(now: Long) {
        if (input == null && now >= startMs) input = now - startMs
    }

    fun decoded(now: Long) {
        val first = input ?: return
        if (output == null && now - startMs >= first) output = now - startMs
    }

    @Synchronized fun displayed(now: Long) {
        val first = output ?: return
        if (submitted == null && now - startMs >= first) submitted = now - startMs
    }
}
