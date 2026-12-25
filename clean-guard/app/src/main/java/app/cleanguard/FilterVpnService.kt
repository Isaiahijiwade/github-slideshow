package app.cleanguard

import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.ConnectivityManager
import android.net.VpnService
import android.os.Build
import android.os.ParcelFileDescriptor
import android.system.ErrnoException
import android.system.Os
import android.system.OsConstants
import android.system.StructPollfd
import android.util.Log
import java.io.FileDescriptor
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.SynchronousQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit

/**
 * A VPN that never leaves the phone. Only website *lookups* (DNS) go through it; the traffic itself
 * takes its normal route. Adult lookups get "no such site"; the rest are answered by a family-safe
 * DNS server, which catches adult sites that are too new for our own list.
 */
class FilterVpnService : VpnService() {
    private var tun: ParcelFileDescriptor? = null
    private val pool = ThreadPoolExecutor(2, 64, 20, TimeUnit.SECONDS, SynchronousQueue())
    @Volatile private var upstream = 0
    /** Closing the write end wakes the reader, which would otherwise hold the VPN open. */
    private var stopSignal: FileDescriptor? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // Android itself starts this service when "Always-on VPN" is set, so there is no intent to check.
        if (Build.VERSION.SDK_INT >= 34)
            startForeground(Notices.RUNNING, Notices.running(this), ServiceInfo.FOREGROUND_SERVICE_TYPE_SYSTEM_EXEMPTED)
        else startForeground(Notices.RUNNING, Notices.running(this))
        if (!Store.get(this).updateLock().on) { stop(); return START_NOT_STICKY }
        if (tun == null) connect()
        return START_STICKY
    }

    private fun connect() {
        val b = Builder().setSession(getString(R.string.app_name)).setMtu(1500)
            .addAddress(OUR_ADDRESS, 32).addDnsServer(OUR_DNS).addRoute(OUR_DNS, 32)
            .allowFamily(OsConstants.AF_INET).allowFamily(OsConstants.AF_INET6).setMetered(false)
        // Apps with a public DNS server hard-coded are routed here too. Plain lookups get filtered,
        // encrypted ones get no answer, so the app falls back to the phone's own (filtered) DNS.
        for (ip in PUBLIC_DNS) b.addRoute(ip, 32)
        try {
            b.addAddress("fd6c:6561:6e67::1", 128)
            for (ip in PUBLIC_DNS_V6) b.addRoute(ip, 128)
        } catch (e: IllegalArgumentException) {
            Log.w(TAG, "no IPv6 here", e)
        }
        val fd = try { b.establish() } catch (e: Exception) { Log.e(TAG, "establish failed", e); null }
        if (fd == null) { stop(); return }
        val pipe = Os.pipe()
        tun = fd
        stopSignal = pipe[1]
        running = true
        Notices.clearProblem(this)
        Thread({ pump(fd, pipe[0]) }, "dns-pump").start()
    }

    private fun pump(fd: ParcelFileDescriptor, stopped: FileDescriptor) {
        val domains = Store.domains(this)
        val input = FileInputStream(fd.fileDescriptor)
        val output = FileOutputStream(fd.fileDescriptor)
        val buf = ByteArray(32767)
        try {
            val waitFor = arrayOf(fd.fileDescriptor, stopped).map { f ->
                StructPollfd().apply { this.fd = f; events = OsConstants.POLLIN.toShort() }
            }.toTypedArray()
            while (tun === fd) {
                Os.poll(waitFor, -1)
                if (waitFor[1].revents.toInt() != 0) break
                val n = input.read(buf)
                if (n <= 0) continue
                val udp = Dns.parseUdp(buf, n) ?: continue
                if (udp.dstPort != 53) continue
                val q = Dns.parseQuery(udp.payload) ?: continue
                try {
                    pool.execute {
                        val packet = Dns.buildReply(udp, resolve(q, domains))
                        try { synchronized(output) { output.write(packet) } } catch (e: IOException) { Log.w(TAG, "reply lost", e) }
                    }
                } catch (e: RejectedExecutionException) {
                    // Too busy: drop it. The app asks again.
                }
            }
        } catch (e: IOException) {
            if (tun === fd) Log.e(TAG, "VPN read failed", e)
        } catch (e: ErrnoException) {
            if (tun === fd) Log.e(TAG, "VPN wait failed", e)
        }
        if (tun === fd) stop()
        try { fd.close() } catch (e: IOException) { Log.w(TAG, "close", e) }
        Os.close(stopped)
    }

    private fun resolve(q: Dns.Query, domains: DomainSet): ByteArray {
        val name = q.name
        if (SitePolicy.isDnsBypass(name) || domains.contains(name, Store.get(this).extraSites)) return Dns.nxdomain(q)
        val safe = SitePolicy.safeSearch(name) ?: return forward(q.payload) ?: Dns.servfail(q)
        if (q.type != Dns.TYPE_A && q.type != Dns.TYPE_AAAA) return Dns.answer(q, emptyList())
        val id = ((q.payload[0].toInt() and 0xff) shl 8) or (q.payload[1].toInt() and 0xff)
        val r = forward(Dns.buildQuery(id, safe, q.type)) ?: return Dns.servfail(q)
        return Dns.answer(q, Dns.addresses(r, q.type))
    }

    /** Ask the family-safe servers, starting with whichever worked last. Never falls back to an unfiltered one. */
    private fun forward(query: ByteArray): ByteArray? {
        val first = upstream
        for (k in UPSTREAMS.indices) {
            val i = (first + k) % UPSTREAMS.size
            try {
                DatagramSocket().use { s ->
                    if (!protect(s)) return null
                    s.soTimeout = 1500
                    s.connect(InetAddress.getByName(UPSTREAMS[i]), 53)
                    s.send(DatagramPacket(query, query.size))
                    val r = DatagramPacket(ByteArray(4096), 4096)
                    s.receive(r)
                    if (r.length >= 12 && r.data[0] == query[0] && r.data[1] == query[1]) {
                        upstream = i
                        return r.data.copyOf(r.length)
                    }
                }
            } catch (e: IOException) {
                // Try the next server.
            }
        }
        return null
    }

    @Synchronized
    private fun stop() {
        running = false
        tun = null // the reader thread closes it
        stopSignal?.let { Os.close(it) }
        stopSignal = null
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    /** Another VPN app took over, or this one was switched off in Settings. */
    override fun onRevoke() {
        stop()
        if (Store.get(this).updateLock().on) Notices.problem(this, R.string.problem_vpn)
    }

    override fun onDestroy() {
        stop()
        pool.shutdownNow()
        super.onDestroy()
    }

    companion object {
        private const val TAG = "CleanGuard"
        private const val OUR_ADDRESS = "10.111.222.1"
        private const val OUR_DNS = "10.111.222.2"
        private val UPSTREAMS = listOf("1.1.1.3", "185.228.168.168", "1.0.0.3", "2606:4700:4700::1113")
        private val PUBLIC_DNS = listOf("8.8.8.8", "8.8.4.4", "1.1.1.1", "1.0.0.1", "1.1.1.2", "1.0.0.2", "9.9.9.9",
            "149.112.112.112", "208.67.222.222", "208.67.220.220", "94.140.14.14", "94.140.15.15",
            "94.140.14.140", "94.140.14.141")
        private val PUBLIC_DNS_V6 = listOf("2001:4860:4860::8888", "2001:4860:4860::8844",
            "2606:4700:4700::1111", "2606:4700:4700::1001", "2620:fe::fe", "2620:fe::9")

        @Volatile var running = false
            private set

        /** Start the filter if it should be on. Returns false if Android needs the user's permission first. */
        fun ensure(c: Context): Boolean {
            if (running) return true
            if (prepare(c) != null) return false
            return try {
                c.startForegroundService(Intent(c, FilterVpnService::class.java)); true
            } catch (e: IllegalStateException) { // Android refused a start from the background; the guard retries
                Log.w(TAG, "start refused", e); false
            }
        }

        /** Called after the lock is switched off: the service sees that and shuts itself down. */
        fun refresh(c: Context) { if (running) c.startForegroundService(Intent(c, FilterVpnService::class.java)) }

        /** A manually chosen Private DNS server would skip the filter. */
        fun privateDnsBypass(c: Context): Boolean {
            val cm = c.getSystemService(ConnectivityManager::class.java)
            val name = cm.getLinkProperties(cm.activeNetwork)?.privateDnsServerName ?: return false
            return name !in setOf("family.cloudflare-dns.com", "family-filter-dns.cleanbrowsing.org",
                "adult-filter-dns.cleanbrowsing.org", "family.adguard-dns.com")
        }
    }
}
