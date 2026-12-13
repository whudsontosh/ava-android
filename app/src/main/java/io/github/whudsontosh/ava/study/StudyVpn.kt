package io.github.whudsontosh.ava.study

import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.VpnService
import android.os.ParcelFileDescriptor
import android.util.Log
import java.io.FileInputStream
import java.io.FileOutputStream
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.InetAddress
import java.util.concurrent.Executors

/**
 * Blocks sites during study mode by answering this device's name lookups (DNS). It is a "VPN" only in Android's
 * sense: nothing leaves the device through it except lookups, which go on to the network's own DNS server; the
 * names on the blocklist (and their subdomains) get "no such site". All other traffic goes the normal way.
 */
class StudyVpn : VpnService() {
    private var tun: ParcelFileDescriptor? = null
    private var reader: Thread? = null
    private val pool = Executors.newFixedThreadPool(4)
    @Volatile private var alive = false
    private val upstream: InetAddress by lazy { upstreamDns() }
    private var lastSeen = 0L to ""

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == STOP) { close(); stopSelf(); return START_NOT_STICKY }
        if (tun == null) open()
        return START_STICKY
    }

    private fun open() {
        try {
            tun = Builder()
                .setSession("Ava study mode")
                .addAddress(ADDR, 32)
                .addDnsServer(DNS)
                .addRoute(DNS, 32)
                .setBlocking(true)
                .setMtu(1500)
                .establish()
        } catch (e: Exception) { Log.w("Ava", "study vpn", e) }
        val fd = tun ?: return
        alive = true; running = true
        reader = Thread({ readLoop(fd) }, "ava-dns").apply { isDaemon = true; start() }
    }

    private fun readLoop(fd: ParcelFileDescriptor) {
        val input = FileInputStream(fd.fileDescriptor)
        val output = FileOutputStream(fd.fileDescriptor)
        val buf = ByteArray(32767)
        while (alive) {
            val n = try { input.read(buf) } catch (e: Exception) { break }
            if (n <= 0) continue
            val pkt = buf.copyOf(n)
            val q = Dns.parseQuery(pkt) ?: continue
            val blocked = Study.blockedSite(q.name)
            if (blocked != null && Study.locked()) {
                val t = System.currentTimeMillis()
                if (lastSeen.second != blocked || t - lastSeen.first > 30_000) { lastSeen = t to blocked; Study.attempt(blocked) }
                write(output, Dns.reply(pkt, q, Dns.nxdomain(q.dns)))
            } else pool.execute {
                try {
                    DatagramSocket().use { s ->
                        protect(s)
                        s.soTimeout = 5000
                        s.send(DatagramPacket(q.dns, q.dns.size, upstream, 53))
                        val r = ByteArray(4096); val p = DatagramPacket(r, r.size)
                        s.receive(p)
                        write(output, Dns.reply(pkt, q, r.copyOf(p.length)))
                    }
                } catch (_: Exception) { /* the app asks again */ }
            }
        }
    }

    private fun write(out: FileOutputStream, b: ByteArray) { synchronized(out) { try { out.write(b) } catch (_: Exception) {} } }

    /** The DNS server of the network this device is on (before our "VPN"), or a public one. */
    private fun upstreamDns(): InetAddress {
        try {
            val cm = getSystemService(ConnectivityManager::class.java)
            for (n in cm.allNetworks) {
                val caps = cm.getNetworkCapabilities(n) ?: continue
                if (caps.hasTransport(android.net.NetworkCapabilities.TRANSPORT_VPN)) continue
                cm.getLinkProperties(n)?.dnsServers?.firstOrNull { it is Inet4Address }?.let { return it }
            }
        } catch (_: Exception) {}
        return InetAddress.getByName("1.1.1.1")
    }

    private fun close() {
        alive = false; running = false
        try { tun?.close() } catch (_: Exception) {}
        tun = null
        reader?.interrupt(); reader = null
    }

    override fun onRevoke() { close(); super.onRevoke() }
    override fun onDestroy() { close(); pool.shutdownNow(); super.onDestroy() }

    companion object {
        private const val ADDR = "10.111.222.1"
        private const val DNS = "10.111.222.53"
        private const val STOP = "stop"
        @Volatile var running = false
        fun start(ctx: Context) { try { ctx.startService(Intent(ctx, StudyVpn::class.java)) } catch (e: Exception) { Log.w("Ava", "vpn start", e) } }
        fun stop(ctx: Context) { if (running) try { ctx.startService(Intent(ctx, StudyVpn::class.java).setAction(STOP)) } catch (_: Exception) { running = false } }
    }
}

/** Just enough IPv4, UDP and DNS to answer lookups. */
object Dns {
    class Query(val name: String, val dns: ByteArray, val ihl: Int)

    /** An IPv4 UDP packet to port 53 holding a DNS query, or null. */
    fun parseQuery(p: ByteArray): Query? {
        if (p.size < 28 || (p[0].toInt() shr 4) != 4 || p[9].toInt() != 17) return null
        val ihl = (p[0].toInt() and 0x0f) * 4
        if (p.size < ihl + 8 + 12) return null
        val dport = ((p[ihl + 2].toInt() and 0xff) shl 8) or (p[ihl + 3].toInt() and 0xff)
        if (dport != 53) return null
        val dns = p.copyOfRange(ihl + 8, p.size)
        val name = qname(dns) ?: return null
        return Query(name, dns, ihl)
    }

    fun qname(d: ByteArray): String? {
        var i = 12; val sb = StringBuilder()
        while (i < d.size) {
            val len = d[i].toInt() and 0xff
            if (len == 0) return sb.toString().lowercase()
            if (len > 63 || i + 1 + len > d.size) return null
            if (sb.isNotEmpty()) sb.append('.')
            sb.append(String(d, i + 1, len, Charsets.US_ASCII)); i += 1 + len
        }
        return null
    }

    /** "No such name" for the question asked. */
    fun nxdomain(q: ByteArray): ByteArray {
        // The header and question only: QR=1, opcode and RD copied, RA=1, RCODE=3; no answers.
        var end = 12
        while (end < q.size && q[end].toInt() != 0) end += 1 + (q[end].toInt() and 0xff)
        end = minOf(q.size, end + 1 + 4)
        val r = q.copyOf(end)
        r[2] = (0x80 or (q[2].toInt() and 0x79)).toByte()
        r[3] = 0x83.toByte()
        r[4] = 0; r[5] = 1
        for (k in 6..11) r[k] = 0
        return r
    }

    /** Wraps a DNS reply in IPv4 and UDP, back to whoever asked. */
    fun reply(req: ByteArray, q: Query, dns: ByteArray): ByteArray {
        val ihl = 20
        val total = ihl + 8 + dns.size
        val out = ByteArray(total)
        out[0] = 0x45; out[1] = 0
        out[2] = (total shr 8).toByte(); out[3] = total.toByte()
        out[4] = 0; out[5] = 0; out[6] = 0x40; out[7] = 0 // don't fragment
        out[8] = 64; out[9] = 17
        System.arraycopy(req, 16, out, 12, 4) // from: the DNS address they asked
        System.arraycopy(req, 12, out, 16, 4) // to: them
        var sum = 0
        for (k in 0 until ihl step 2) sum += ((out[k].toInt() and 0xff) shl 8) or (out[k + 1].toInt() and 0xff)
        while (sum shr 16 != 0) sum = (sum and 0xffff) + (sum shr 16)
        val ck = sum.inv() and 0xffff
        out[10] = (ck shr 8).toByte(); out[11] = ck.toByte()
        // UDP: ports swapped, no checksum (allowed for IPv4).
        out[ihl] = req[q.ihl + 2]; out[ihl + 1] = req[q.ihl + 3]
        out[ihl + 2] = req[q.ihl]; out[ihl + 3] = req[q.ihl + 1]
        val ulen = 8 + dns.size
        out[ihl + 4] = (ulen shr 8).toByte(); out[ihl + 5] = ulen.toByte()
        out[ihl + 6] = 0; out[ihl + 7] = 0
        System.arraycopy(dns, 0, out, ihl + 8, dns.size)
        return out
    }
}
