package com.pj.netwatch

import android.content.Intent
import android.net.ConnectivityManager
import android.net.VpnService
import android.os.ParcelFileDescriptor
import java.io.FileInputStream
import java.io.FileOutputStream
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.net.SocketTimeoutException
import java.util.Random
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors

/**
 * Local VPN (no remote server): captures device traffic of the chosen apps through a TUN
 * interface, relays it to the real network using protected sockets, and logs metadata/payload.
 */
class MonitorVpnService : VpnService() {

    companion object {
        const val ACTION_STOP = "com.pj.netwatch.STOP"
    }

    private var tun: ParcelFileDescriptor? = null
    private var tunOut: FileOutputStream? = null
    private val outLock = Any()
    @Volatile private var active = false
    private val tcpMap = ConcurrentHashMap<String, TcpConn>()
    private val udpMap = ConcurrentHashMap<String, UdpConn>()
    private val pool = Executors.newCachedThreadPool()
    private val rnd = Random()

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopVpn(); stopSelf(); return START_NOT_STICKY
        }
        if (!active) startVpn()
        return START_NOT_STICKY
    }

    override fun onRevoke() { stopVpn(); super.onRevoke() }
    override fun onDestroy() { stopVpn(); super.onDestroy() }

    private fun startVpn() {
        val b = Builder()
            .setSession("NetWatch")
            .addAddress("10.8.0.2", 32)
            .addRoute("0.0.0.0", 0)
            .addDnsServer("1.1.1.1")
            .setMtu(1400)
        val sel = LogStore.selected.value
        if (sel.isEmpty()) {
            try { b.addDisallowedApplication(packageName) } catch (e: Exception) { }
        } else {
            sel.forEach { try { b.addAllowedApplication(it) } catch (e: Exception) { } }
        }
        val pfd = b.establish() ?: return
        tun = pfd
        tunOut = FileOutputStream(pfd.fileDescriptor)
        active = true
        LogStore.running.value = true
        val input = FileInputStream(pfd.fileDescriptor)
        Thread { readLoop(input) }.apply { isDaemon = true }.start()
    }

    private fun stopVpn() {
        if (!active && tun == null) return
        active = false
        LogStore.running.value = false
        tcpMap.values.forEach { it.destroy() }
        udpMap.values.forEach { it.destroy() }
        tcpMap.clear(); udpMap.clear()
        try { tun?.close() } catch (e: Exception) { }
        tun = null; tunOut = null
    }

    private fun write(pkt: ByteArray) {
        synchronized(outLock) {
            try { tunOut?.write(pkt) } catch (e: Exception) { }
        }
    }

    private fun readLoop(input: FileInputStream) {
        val buf = ByteArray(32767)
        while (active) {
            val n = try { input.read(buf) } catch (e: Exception) { break }
            if (n <= 0) continue
            try { handle(buf, n) } catch (e: Exception) { }
        }
    }

    private fun handle(b: ByteArray, n: Int) {
        if ((b[0].toInt() shr 4) != 4) return
        val ihl = (b[0].toInt() and 0x0F) * 4
        val proto = Pkt.u8(b, 9)
        val src = b.copyOfRange(12, 16)
        val dst = b.copyOfRange(16, 20)
        when (proto) {
            6 -> handleTcp(b, n, ihl, src, dst)
            17 -> handleUdp(b, n, ihl, src, dst)
        }
    }

    // ------------------------------------------------------------------ logging

    inner class ConnInfo(val proto: Int, val src: ByteArray, val sp: Int, val dst: ByteArray, val dp: Int) {
        val ip: String = Pkt.ipStr(dst, 0)
        var pkg = "unknown"
        var app = "Unknown app"
        var host: String? = null
        var lastEntry: LogEntry? = null
        var lastSent = true

        fun resolve() {
            try {
                val cm = getSystemService(ConnectivityManager::class.java)
                val uid = cm.getConnectionOwnerUid(
                    proto,
                    InetSocketAddress(InetAddress.getByAddress(src), sp),
                    InetSocketAddress(InetAddress.getByAddress(dst), dp)
                )
                val names = packageManager.getPackagesForUid(uid)
                if (!names.isNullOrEmpty()) {
                    pkg = names[0]
                    app = try {
                        packageManager.getApplicationLabel(packageManager.getApplicationInfo(pkg, 0)).toString()
                    } catch (e: Exception) { pkg }
                }
            } catch (e: Exception) { }
        }
    }

    private fun log(info: ConnInfo, protoName: String, sent: Boolean, data: ByteArray) {
        val now = System.currentTimeMillis()
        val last = info.lastEntry
        if (last != null && info.lastSent == sent && now - last.lastUpdate < 1500) {
            LogStore.merge(last, data.size, if (data.isNotEmpty()) Analyzer.preview(data, 600) else null)
            return
        }
        val r = Analyzer.analyze(protoName, info.dp, data, sent)
        r.host?.let { info.host = it }
        val domain = info.host ?: LogStore.dnsCache[info.ip]
        val e = LogEntry(
            LogStore.nextId(), now, info.pkg, info.app, protoName, sent,
            info.ip, info.dp, domain, data.size.toLong(), r.summary, r.details, now
        )
        LogStore.add(e)
        info.lastEntry = e
        info.lastSent = sent
    }

    // ------------------------------------------------------------------ TCP

    private fun handleTcp(b: ByteArray, n: Int, ihl: Int, src: ByteArray, dst: ByteArray) {
        val sp = Pkt.u16(b, ihl)
        val dp = Pkt.u16(b, ihl + 2)
        val seq = Pkt.u32(b, ihl + 4)
        val ack = Pkt.u32(b, ihl + 8)
        val off = (Pkt.u8(b, ihl + 12) shr 4) * 4
        val flags = Pkt.u8(b, ihl + 13)
        val ps = ihl + off
        val payload = if (n > ps) b.copyOfRange(ps, n) else Pkt.EMPTY
        val key = "$sp>${Pkt.ipStr(dst, 0)}:$dp"
        var c = tcpMap[key]
        val syn = (flags and Pkt.SYN) != 0
        val isAck = (flags and Pkt.ACK) != 0
        if (syn && !isAck) {
            if (c == null) {
                c = TcpConn(key, src, sp, dst, dp, seq)
                tcpMap[key] = c
                pool.execute { c.connect() }
            }
            return
        }
        if (c == null) {
            if ((flags and Pkt.RST) == 0) {
                write(Pkt.buildTcp(dst, src, dp, sp, ack, (seq + payload.size) and Pkt.M, Pkt.RST or Pkt.ACK, Pkt.EMPTY))
            }
            return
        }
        c.onPacket(seq, flags, payload)
    }

    inner class TcpConn(
        val key: String, val src: ByteArray, val sp: Int,
        val dst: ByteArray, val dp: Int, clientIsn: Long
    ) {
        @Volatile var clientSeq = (clientIsn + 1) and Pkt.M
        @Volatile var serverSeq = rnd.nextInt().toLong() and Pkt.M
        @Volatile var socket: Socket? = null
        @Volatile var established = false
        @Volatile var clientFin = false
        @Volatile var serverFin = false
        @Volatile var closed = false
        val info = ConnInfo(6, src, sp, dst, dp)

        private fun send(flags: Int, payload: ByteArray, mss: Boolean = false) {
            write(Pkt.buildTcp(dst, src, dp, sp, serverSeq, clientSeq, flags, payload, mss))
        }

        fun connect() {
            info.resolve()
            try {
                val s = Socket()
                protect(s)
                s.tcpNoDelay = true
                s.connect(InetSocketAddress(InetAddress.getByAddress(dst), dp), 10000)
                socket = s
                synchronized(this) {
                    send(Pkt.SYN or Pkt.ACK, Pkt.EMPTY, true)
                    serverSeq = (serverSeq + 1) and Pkt.M
                    established = true
                }
                readServer(s)
            } catch (e: Exception) {
                if (!closed) {
                    synchronized(this) { send(Pkt.RST or Pkt.ACK, Pkt.EMPTY) }
                }
                destroy()
            }
        }

        private fun readServer(s: Socket) {
            val inp = s.getInputStream()
            val buf = ByteArray(1360)
            try {
                while (!closed) {
                    val n = inp.read(buf)
                    if (n < 0) break
                    val data = buf.copyOf(n)
                    synchronized(this) {
                        send(Pkt.PSH or Pkt.ACK, data)
                        serverSeq = (serverSeq + n) and Pkt.M
                    }
                    log(info, "TCP", false, data)
                }
                synchronized(this) {
                    if (!closed) {
                        send(Pkt.FIN or Pkt.ACK, Pkt.EMPTY)
                        serverSeq = (serverSeq + 1) and Pkt.M
                    }
                }
                serverFin = true
                checkDone()
            } catch (e: Exception) {
                if (!closed) synchronized(this) { send(Pkt.RST or Pkt.ACK, Pkt.EMPTY) }
                destroy()
            }
        }

        fun onPacket(seq: Long, flags: Int, payload: ByteArray) {
            if ((flags and Pkt.RST) != 0) { destroy(); return }
            if (!established) return
            synchronized(this) {
                if (payload.isNotEmpty()) {
                    if (seq == clientSeq) {
                        try {
                            val os = socket?.getOutputStream()
                            os?.write(payload)
                            os?.flush()
                        } catch (e: Exception) {
                            send(Pkt.RST or Pkt.ACK, Pkt.EMPTY)
                            destroy()
                            return
                        }
                        clientSeq = (clientSeq + payload.size) and Pkt.M
                        log(info, "TCP", true, payload)
                    }
                    send(Pkt.ACK, Pkt.EMPTY)
                }
                if ((flags and Pkt.FIN) != 0 && !clientFin && ((seq + payload.size) and Pkt.M) == clientSeq) {
                    clientFin = true
                    clientSeq = (clientSeq + 1) and Pkt.M
                    try { socket?.shutdownOutput() } catch (e: Exception) { }
                    send(Pkt.ACK, Pkt.EMPTY)
                }
            }
            checkDone()
        }

        private fun checkDone() { if (clientFin && serverFin) destroy() }

        fun destroy() {
            closed = true
            try { socket?.close() } catch (e: Exception) { }
            tcpMap.remove(key)
        }
    }

    // ------------------------------------------------------------------ UDP

    private fun handleUdp(b: ByteArray, n: Int, ihl: Int, src: ByteArray, dst: ByteArray) {
        val sp = Pkt.u16(b, ihl)
        val dp = Pkt.u16(b, ihl + 2)
        if (dp == 443 && LogStore.blockQuic.value) return // force TCP/TLS fallback so domains stay visible
        val ps = ihl + 8
        if (n <= ps) return
        val payload = b.copyOfRange(ps, n)
        val key = "$sp>${Pkt.ipStr(dst, 0)}:$dp"
        var c = udpMap[key]
        if (c == null) {
            c = UdpConn(key, src, sp, dst, dp)
            udpMap[key] = c
            c.info.resolve()
            val cc = c
            pool.execute { cc.receiveLoop() }
        }
        c.send(payload)
    }

    inner class UdpConn(val key: String, val src: ByteArray, val sp: Int, val dst: ByteArray, val dp: Int) {
        val info = ConnInfo(17, src, sp, dst, dp)
        private val sock = DatagramSocket().also { protect(it); it.soTimeout = 30000 }
        @Volatile var closed = false

        fun send(data: ByteArray) {
            try {
                sock.send(DatagramPacket(data, data.size, InetAddress.getByAddress(dst), dp))
                log(info, "UDP", true, data)
            } catch (e: Exception) { destroy() }
        }

        fun receiveLoop() {
            val buf = ByteArray(4096)
            while (!closed) {
                val p = DatagramPacket(buf, buf.size)
                try { sock.receive(p) } catch (e: SocketTimeoutException) { break } catch (e: Exception) { break }
                val data = buf.copyOf(p.length)
                write(Pkt.buildUdp(dst, src, dp, sp, data))
                log(info, "UDP", false, data)
            }
            destroy()
        }

        fun destroy() {
            closed = true
            try { sock.close() } catch (e: Exception) { }
            udpMap.remove(key)
        }
    }
}
