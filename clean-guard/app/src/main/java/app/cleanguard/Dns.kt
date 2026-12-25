package app.cleanguard

import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer

/** Just enough IPv4/UDP/DNS to answer or forward lookups that arrive on the VPN interface. */
object Dns {
    const val TYPE_A = 1
    const val TYPE_CNAME = 5
    const val TYPE_AAAA = 28

    /** [end] is the offset just past the first question in [payload]. */
    class Query(val payload: ByteArray, val name: String, val type: Int, val end: Int)

    /** A UDP packet; [header] is its original IP header, used to address the reply. */
    class Udp(val header: ByteArray, val srcPort: Int, val dstPort: Int, val payload: ByteArray)

    private fun ByteArray.u8(i: Int) = this[i].toInt() and 0xff
    private fun ByteArray.u16(i: Int) = (u8(i) shl 8) or u8(i + 1)

    fun parseUdp(p: ByteArray, len: Int): Udp? {
        if (len < 28 || p.u8(0) shr 4 != 4 || p.u8(9) != 17) return null
        val ihl = (p.u8(0) and 0xf) * 4
        if (ihl < 20 || len < ihl + 8) return null
        if (p.u16(6) and 0x3fff != 0) return null // fragment
        val udpLen = p.u16(ihl + 4)
        if (udpLen < 8 || ihl + udpLen > len) return null
        return Udp(p.copyOf(ihl), p.u16(ihl), p.u16(ihl + 2), p.copyOfRange(ihl + 8, ihl + udpLen))
    }

    fun parseQuery(d: ByteArray): Query? {
        if (d.size < 17 || d.u8(2) and 0x80 != 0 || d.u16(4) != 1) return null
        val sb = StringBuilder()
        var i = 12
        while (true) {
            if (i >= d.size) return null
            val n = d.u8(i++)
            if (n == 0) break
            if (n > 63 || i + n > d.size) return null
            if (sb.isNotEmpty()) sb.append('.')
            repeat(n) { sb.append(d.u8(i++).toChar()) }
        }
        if (i + 4 > d.size) return null
        return Query(d, sb.toString().lowercase(), d.u16(i), i + 4)
    }

    /** Wrap [payload] as the answer to [q], swapping addresses and ports. */
    fun buildReply(q: Udp, payload: ByteArray): ByteArray {
        val total = 28 + payload.size
        val out = ByteBuffer.allocate(total)
        out.put(0x45).put(0).putShort(total.toShort()).putInt(0x00004000)
        out.put(64).put(17).putShort(0).put(q.header, 16, 4).put(q.header, 12, 4)
        out.putShort(q.dstPort.toShort()).putShort(q.srcPort.toShort()).putShort((8 + payload.size).toShort()).putShort(0)
        out.put(payload)
        val a = out.array()
        val ipSum = checksum(a, 0, 20, 0)
        a[10] = (ipSum shr 8).toByte(); a[11] = ipSum.toByte()
        var pseudo = 17L + 8 + payload.size
        for (i in 12 until 20 step 2) pseudo += a.u16(i)
        val udpSum = checksum(a, 20, total, pseudo).let { if (it == 0) 0xffff else it }
        a[26] = (udpSum shr 8).toByte(); a[27] = udpSum.toByte()
        return a
    }

    fun checksum(a: ByteArray, from: Int, to: Int, start: Long): Int {
        var s = start
        var i = from
        while (i < to) { s += if (i + 1 < to) a.u16(i) else a.u8(i) shl 8; i += 2 }
        while (s shr 16 != 0L) s = (s and 0xffff) + (s shr 16)
        return (s.toInt() xor 0xffff) and 0xffff
    }

    private fun header(q: Query, rcode: Int, answers: Int): ByteArray {
        val h = q.payload.copyOf(q.end)
        h[2] = (0x80 or (q.payload.u8(2) and 0x79)).toByte() // response, keep opcode and RD
        h[3] = (0x80 or rcode).toByte()
        for (i in 6..11) h[i] = 0
        h[7] = answers.toByte()
        return h
    }

    fun nxdomain(q: Query) = header(q, 3, 0)
    fun servfail(q: Query) = header(q, 2, 0)

    /** Answer [q] with raw A/AAAA [addresses]. */
    fun answer(q: Query, addresses: List<ByteArray>): ByteArray {
        val out = ByteArrayOutputStream()
        val list = addresses.take(16)
        out.write(header(q, 0, list.size))
        for (a in list) {
            val rr = ByteBuffer.allocate(12 + a.size)
            rr.putShort(0xc00c.toShort()).putShort(q.type.toShort()).putShort(1).putInt(300).putShort(a.size.toShort()).put(a)
            out.write(rr.array())
        }
        return out.toByteArray()
    }

    fun buildQuery(id: Int, name: String, type: Int): ByteArray {
        val out = ByteArrayOutputStream()
        out.write(byteArrayOf((id shr 8).toByte(), id.toByte(), 1, 0, 0, 1, 0, 0, 0, 0, 0, 0))
        for (label in name.split('.')) { out.write(label.length); out.write(label.toByteArray()) }
        out.write(byteArrayOf(0, 0, type.toByte(), 0, 1))
        return out.toByteArray()
    }

    /** The addresses of the wanted [type] in a DNS response. */
    fun addresses(r: ByteArray, type: Int): List<ByteArray> = try {
        fun skipName(start: Int): Int {
            var i = start
            while (true) {
                val n = r.u8(i)
                if (n == 0) return i + 1
                if (n and 0xc0 == 0xc0) return i + 2
                i += n + 1
            }
        }
        var i = 12
        repeat(r.u16(4)) { i = skipName(i) + 4 }
        buildList {
            repeat(r.u16(6)) {
                i = skipName(i)
                val len = r.u16(i + 8)
                if (r.u16(i) == type) add(r.copyOfRange(i + 10, i + 10 + len))
                i += 10 + len
            }
        }
    } catch (e: IndexOutOfBoundsException) {
        emptyList()
    }
}
