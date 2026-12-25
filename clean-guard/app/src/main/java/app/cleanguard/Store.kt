package app.cleanguard

import android.content.Context
import android.content.SharedPreferences
import android.os.SystemClock

/** Everything the app remembers. Nothing leaves the phone. */
class Store private constructor(context: Context) {
    private val p: SharedPreferences = context.getSharedPreferences("clean_guard", Context.MODE_PRIVATE)

    @get:Synchronized
    var lock: Lock = Lock(p.getBoolean("on", false), p.getLong("waitLeft", -1), p.getLong("openLeft", 0), p.getLong("lastSeen", 0))
        private set

    /** Advance the lock clock and apply [change]. Saved at once so a restart can't lose it. */
    @Synchronized
    fun updateLock(change: Lock.(Long) -> Lock = { this }): Lock {
        val now = SystemClock.elapsedRealtime()
        val next = lock.tick(now).change(now)
        val sameState = next.on == lock.on && next.phase == lock.phase
        lock = next
        // Plain ticks are saved at most every 20 s, and only while a countdown is running.
        val saved = p.getLong("lastSeen", 0)
        if (!sameState || (next.waitLeft >= 0 && (now - saved > 20_000 || now < saved))) {
            p.edit().putBoolean("on", next.on).putLong("waitLeft", next.waitLeft)
                .putLong("openLeft", next.openLeft).putLong("lastSeen", next.lastSeen).commit()
        }
        return next
    }

    var strict: Boolean
        get() = p.getBoolean("strict", false)
        set(v) = p.edit().putBoolean("strict", v).apply()

    /** Extra sites and words the user typed in, one per line. */
    var extras: Set<String>
        get() = p.getStringSet("extras", emptySet())!!
        set(v) = p.edit().putStringSet("extras", v).apply()

    val extraSites get() = extras.filter { '.' in it && ' ' !in it }.toSet()
    val extraWords get() = extras.filterNot { '.' in it && ' ' !in it }
        .map { TextScorer.normalise(it).joinToString(" ") }.filter { it.isNotEmpty() }.toSet()

    companion object {
        @Volatile private var instance: Store? = null
        fun get(c: Context): Store = instance ?: synchronized(this) {
            instance ?: Store(c.applicationContext).also { instance = it }
        }

        @Volatile private var domains: DomainSet? = null
        fun domains(c: Context): DomainSet = domains ?: synchronized(this) {
            domains ?: DomainSet.read(c.assets.open("domains.bin")).also { domains = it }
        }
    }
}
