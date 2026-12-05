package io.github.nevesz.onehz.core

/**
 * Bounded retries after a negative video verdict while playback audio is active.
 *
 * This is deliberately not a polling loop: audio transitions and foreground changes decide
 * when a retry is allowed, and the cap prevents repeated failures from waking the privileged
 * probe forever.
 */
object VideoRetryPolicy {

    const val MAX_ATTEMPTS = 2

    fun shouldSchedule(audioActive: Boolean, attempts: Int): Boolean =
        audioActive && attempts < MAX_ATTEMPTS
}
