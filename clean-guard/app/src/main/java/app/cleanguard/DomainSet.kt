package app.cleanguard

import java.io.DataInputStream
import java.io.InputStream
import java.nio.ByteBuffer

/** Sorted 64-bit hashes of blocked domains. A domain matches if it or any parent domain is listed. */
class DomainSet(private val hashes: LongArray) {
    fun contains(host: String, extra: Set<String> = emptySet()): Boolean {
        var d = host.lowercase().trim('.')
        while (true) {
            if (d in extra || hashes.binarySearch(hash(d)) >= 0) return true
            val dot = d.indexOf('.')
            if (dot < 0) return false
            d = d.substring(dot + 1)
        }
    }

    companion object {
        fun read(input: InputStream): DomainSet {
            val bytes = DataInputStream(input).use { it.readBytes() }
            return DomainSet(LongArray(bytes.size / 8).also { ByteBuffer.wrap(bytes).asLongBuffer().get(it) })
        }

        fun hash(s: String): Long {
            var h = -0x340d631b7bdddcdbL // FNV-1a 64-bit offset basis
            for (c in s) h = (h xor (c.code.toLong() and 0xff)) * 0x100000001b3L
            return h
        }
    }
}
