package app.cleanguard

import org.junit.Assert.*
import org.junit.Test
import java.io.File

class LockTest {
    private val min = 60_000L

    @Test fun cannotTurnOffWithoutWaiting() {
        val l = Lock().turnOn(0)
        assertTrue(l.turnOff(1000).on)
        assertTrue(l.requestOff(0).turnOff(29 * min).on)
    }

    @Test fun canTurnOffAfterThirtyMinutes() {
        val l = Lock().turnOn(0).requestOff(0)
        assertEquals(Lock.Phase.WAITING, l.tick(30 * min - 1).phase)
        assertEquals(Lock.Phase.OPEN, l.tick(30 * min).phase)
        assertFalse(l.turnOff(31 * min).on)
    }

    @Test fun locksAgainIfTheWindowIsMissed() {
        val l = Lock().turnOn(0).requestOff(0)
        assertEquals(Lock.Phase.OPEN, l.tick(39 * min).phase)
        assertEquals(Lock.Phase.LOCKED, l.tick(40 * min).phase)
        assertTrue(l.turnOff(41 * min).on)
    }

    @Test fun rebootKeepsProgressButNeverShortensTheWait() {
        val l = Lock().turnOn(100 * min).requestOff(100 * min).tick(110 * min) // 20 left
        val rebooted = l.tick(2 * min)
        assertEquals(Lock.Phase.WAITING, rebooted.phase)
        assertEquals(18 * min, rebooted.waitLeft)
    }

    @Test fun askingAgainDoesNotRestartOrSkip() {
        val l = Lock().turnOn(0).requestOff(0).requestOff(10 * min)
        assertEquals(20 * min, l.waitLeft)
    }

    @Test fun cancelRelocks() =
        assertEquals(Lock.Phase.LOCKED, Lock().turnOn(0).requestOff(0).relock(5).phase)
}

class SitesTest {
    private val set = DomainSet.read(File("src/main/assets/domains.bin").inputStream())

    @Test fun blocksAdultSitesAndSubdomains() {
        for (h in listOf("pornhub.com", "www.pornhub.com", "de.xvideos.com", "XHAMSTER.com", "xnxx.com."))
            assertTrue(h, set.contains(h))
    }

    @Test fun leavesNormalSitesAlone() {
        for (h in listOf("google.com", "www.reddit.com", "x.com", "instagram.com", "wikipedia.org", "bbc.co.uk",
            "essex.ac.uk", "whatsapp.net", "youtube.com", "com", ""))
            assertFalse(h, set.contains(h))
    }

    @Test fun customSites() = assertTrue(set.contains("old.example.com", setOf("example.com")))

    @Test fun safeSearch() {
        assertEquals("forcesafesearch.google.com", SitePolicy.safeSearch("www.google.co.uk"))
        assertEquals("forcesafesearch.google.com", SitePolicy.safeSearch("www.google.com.ng"))
        assertNull(SitePolicy.safeSearch("mail.google.com"))
        assertNull(SitePolicy.safeSearch("www.google.evil.com"))
    }

    @Test fun hosts() {
        assertEquals("a.example.com", SitePolicy.hostOf("https://a.example.com:8080/x?y=b.com"))
        assertEquals("example.com", SitePolicy.hostOf("example.com/path"))
        assertNull(SitePolicy.hostOf("how to cook rice"))
        assertTrue(SitePolicy.isDnsBypass("mozilla.cloudflare-dns.com"))
    }
}

class DnsTest {
    private fun packet(payload: ByteArray): ByteArray {
        val h = byteArrayOf(0x45, 0, 0, 0, 0, 0, 0, 0, 64, 17, 0, 0, 10, 111, 1, 1, 10, 111, 1, 2)
        val len = payload.size + 8
        return h + byteArrayOf(0x30, 0x39, 0, 53, (len shr 8).toByte(), len.toByte(), 0, 0) + payload
    }

    @Test fun roundTrip() {
        val p = packet(Dns.buildQuery(0x1234, "www.example.com", Dns.TYPE_A))
        val udp = Dns.parseUdp(p, p.size)!!
        val q = Dns.parseQuery(udp.payload)!!
        assertEquals("www.example.com", q.name)
        assertEquals(53, udp.dstPort)

        val nx = Dns.nxdomain(q)
        assertEquals(3, nx[3].toInt() and 0xf)
        assertEquals(0x12, nx[0].toInt())

        val body = Dns.answer(q, listOf(byteArrayOf(1, 2, 3, 4)))
        assertArrayEquals(byteArrayOf(1, 2, 3, 4), Dns.addresses(body, Dns.TYPE_A).single())

        val reply = Dns.buildReply(udp, body)
        assertEquals(0, Dns.checksum(reply, 0, 20, 0))
        var pseudo = 17L + reply.size - 20
        for (i in 12 until 20 step 2) pseudo += ((reply[i].toInt() and 0xff) shl 8) or (reply[i + 1].toInt() and 0xff)
        assertEquals(0, Dns.checksum(reply, 20, reply.size, pseudo))
        assertEquals(12345, Dns.parseUdp(reply, reply.size)!!.dstPort)
        assertArrayEquals(byteArrayOf(10, 111, 1, 1), reply.copyOfRange(16, 20))
    }

    @Test fun junkNeverCrashes() {
        val r = java.util.Random(1)
        repeat(20_000) {
            val b = ByteArray(r.nextInt(80)).also(r::nextBytes)
            if (b.isNotEmpty()) b[0] = 0x45
            Dns.parseUdp(b, b.size)
            Dns.parseQuery(b)
            Dns.addresses(b, 1)
        }
    }
}

class TextTest {
    private val s = TextScorer(File("src/main/assets/terms.txt").readLines().asSequence())
    private fun covered(vararg t: String) = s.score(t.toList()) >= TextScorer.SCREEN_LIMIT

    @Test fun coversExplicitScreens() {
        assertTrue(covered("Free porn videos"))
        assertTrue(covered("NSFW", "horny and naked tonight"))
        assertTrue(covered("my OnlyFans", "nudes"))
    }

    @Test fun leavesOrdinaryScreens() {
        assertFalse(covered("Sussex and Essex county news", "Dick Van Dyke turns 101"))
        assertFalse(covered("The government plans age checks for porn sites", "Read more"))
        assertFalse(covered("How I quit porn", "Porn addiction recovery and therapy", "nude", "sex"))
        assertFalse(covered("Same sex marriage bill", "Sexy new phone design", "naked eye"))
    }

    @Test fun searches() {
        assertTrue(s.isExplicitQuery("google.com/search?q=free+porn"))
        assertTrue(s.isExplicitQuery("reddit.com/r/nsfw"))
        assertFalse(s.isExplicitQuery("how to quit porn"))
        assertFalse(s.isExplicitQuery("100% wool"))
        assertFalse(s.isExplicitQuery("sex education netflix"))
    }

    @Test fun askingForHelpIsNeverCutOffMidSentence() {
        val q = "porn addiction help"
        for (n in 1..q.length) assertFalse(s.isExplicitQuery(q.take(n), limit = TextScorer.TYPING_LIMIT))
        assertFalse(s.isExplicitQuery(q))
    }

    @Test fun customWords() = assertTrue(s.isExplicitQuery("some badword here", setOf("badword")))
}
