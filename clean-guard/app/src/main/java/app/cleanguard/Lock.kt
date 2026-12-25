package app.cleanguard

/**
 * The "delay to disable" lock.
 *
 * Time is counted with the phone's uptime clock (elapsedRealtime), never the wall clock, so
 * changing the date in Settings does not shorten the wait. Uptime restarts at zero on reboot; time
 * while the phone is off is not counted, so a reboot can only make the wait longer.
 */
data class Lock(
    val on: Boolean = false,
    /** Time still to wait before turning off is allowed; -1 when no request is running. */
    val waitLeft: Long = -1,
    /** Once the wait is over: how much longer turning off stays allowed. */
    val openLeft: Long = 0,
    val lastSeen: Long = 0,
) {
    enum class Phase { OFF, LOCKED, WAITING, OPEN }

    val phase: Phase
        get() = when {
            !on -> Phase.OFF
            waitLeft < 0 -> Phase.LOCKED
            waitLeft > 0 -> Phase.WAITING
            else -> Phase.OPEN
        }

    /** True whenever settings may not be weakened. */
    val isLocked get() = phase == Phase.LOCKED || phase == Phase.WAITING

    fun tick(now: Long): Lock {
        var passed = if (now >= lastSeen) now - lastSeen else now // clock went back = rebooted
        if (!on || waitLeft < 0) return copy(lastSeen = now)
        val wait = maxOf(0, waitLeft - passed)
        passed -= waitLeft - wait
        val open = openLeft - passed
        return if (open <= 0) relock(now) else copy(waitLeft = wait, openLeft = open, lastSeen = now)
    }

    fun turnOn(now: Long) = Lock(on = true, lastSeen = now)
    fun requestOff(now: Long): Lock =
        if (phase == Phase.LOCKED) copy(waitLeft = WAIT_MS, openLeft = OPEN_MS, lastSeen = now) else tick(now)
    fun relock(now: Long) = Lock(on = on, lastSeen = now)
    fun turnOff(now: Long): Lock = tick(now).let { if (it.phase == Phase.OPEN) Lock(lastSeen = now) else it }

    companion object {
        /** How long you wait after asking to turn protection off. */
        const val WAIT_MS = 30 * 60_000L
        /** How long you then have to do it before the lock closes again. */
        const val OPEN_MS = 10 * 60_000L
    }
}
