package com.arth.meaning

import java.util.ArrayDeque

/**
 * Recognises a deliberate shake from accelerometer readings.
 *
 * A shake = for half a second, at least 3 out of 4 readings show strong
 * acceleration (the same rule Square's "seismic" library uses). Walking,
 * a bumpy ride or putting the phone down don't keep it up long enough.
 *
 * Pure logic, no Android parts, so it can be tested on a computer.
 */
class ShakeDetector(private val thresholdMs2: Float) {

    companion object {
        /** Thresholds in m/s² (gravity alone is 9.8). Lower = easier to trigger. */
        const val LIGHT = 11f
        const val MEDIUM = 13f
        const val HARD = 15f

        private const val WINDOW_NS = 500_000_000L     // look at the last 0.5 s
        private const val MIN_WINDOW_NS = 250_000_000L // need at least 0.25 s of data
        private const val MIN_SAMPLES = 4
    }

    private val times = ArrayDeque<Long>()
    private val strong = ArrayDeque<Boolean>()
    private var strongCount = 0

    /** Feed one reading (timestamp in nanoseconds, x/y/z in m/s²). Returns true when a shake completes. */
    fun add(timeNs: Long, x: Float, y: Float, z: Float): Boolean {
        val isStrong = x * x + y * y + z * z > thresholdMs2 * thresholdMs2
        times.addLast(timeNs)
        strong.addLast(isStrong)
        if (isStrong) strongCount++

        while (times.isNotEmpty() && timeNs - (times.peekFirst() ?: timeNs) > WINDOW_NS) {
            times.pollFirst()
            if (strong.pollFirst() == true) strongCount--
        }
        val span = timeNs - (times.peekFirst() ?: timeNs)
        if (span >= MIN_WINDOW_NS && times.size >= MIN_SAMPLES && strongCount * 4 >= times.size * 3) {
            clear()
            return true
        }
        return false
    }

    fun clear() {
        times.clear()
        strong.clear()
        strongCount = 0
    }
}
