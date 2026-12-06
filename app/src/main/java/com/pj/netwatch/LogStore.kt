package com.pj.netwatch

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong
import kotlin.concurrent.thread

class LogEntry(
    val id: Long,
    val time: Long,
    val pkg: String,
    val appName: String,
    val proto: String,
    val sent: Boolean,
    val remoteIp: String,
    val remotePort: Int,
    var domain: String?,
    var bytes: Long,
    var summary: String,
    var details: String,
    var lastUpdate: Long
)

object LogStore {
    private val lock = Any()
    private val list = ArrayDeque<LogEntry>()
    private val ids = AtomicLong()
    @Volatile private var dirty = false
    private var prefs: SharedPreferences? = null

    val tick = MutableStateFlow(0L)
    val running = MutableStateFlow(false)
    val selected = MutableStateFlow<Set<String>>(emptySet())
    val blockQuic = MutableStateFlow(true)
    val dnsCache = ConcurrentHashMap<String, String>()

    fun init(ctx: Context) {
        if (prefs != null) return
        val p = ctx.getSharedPreferences("netwatch", Context.MODE_PRIVATE)
        prefs = p
        selected.value = p.getStringSet("sel", emptySet())?.toSet() ?: emptySet()
        blockQuic.value = p.getBoolean("quic", true)
        thread(isDaemon = true) {
            while (true) {
                Thread.sleep(500)
                if (dirty) {
                    dirty = false
                    tick.value = tick.value + 1
                }
            }
        }
    }

    fun setSelected(s: Set<String>) {
        selected.value = s
        prefs?.edit()?.putStringSet("sel", s)?.apply()
    }

    fun setBlockQuic(b: Boolean) {
        blockQuic.value = b
        prefs?.edit()?.putBoolean("quic", b)?.apply()
    }

    fun nextId() = ids.incrementAndGet()

    fun add(e: LogEntry) {
        synchronized(lock) {
            list.addLast(e)
            if (list.size > 3000) list.removeFirst()
        }
        dirty = true
    }

    fun merge(e: LogEntry, n: Int, preview: String?) {
        synchronized(lock) {
            e.bytes += n
            e.lastUpdate = System.currentTimeMillis()
            if (preview != null && e.details.length < 4000) e.details += "\n" + preview
        }
        dirty = true
    }

    fun snapshot(): List<LogEntry> = synchronized(lock) { list.toList() }

    fun clear() {
        synchronized(lock) { list.clear() }
        dirty = true
    }

    fun toCsv(): String {
        fun q(s: String) = "\"" + s.replace("\"", "\"\"").replace("\n", " ") + "\""
        val sb = StringBuilder("time,app,package,protocol,direction,remote_ip,port,domain,bytes,summary\n")
        val f = java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss", java.util.Locale.US)
        for (e in snapshot()) {
            sb.append(f.format(java.util.Date(e.time))).append(',')
                .append(q(e.appName)).append(',').append(q(e.pkg)).append(',')
                .append(e.proto).append(',').append(if (e.sent) "SENT" else "RECEIVED").append(',')
                .append(e.remoteIp).append(',').append(e.remotePort).append(',')
                .append(q(e.domain ?: "")).append(',').append(e.bytes).append(',')
                .append(q(e.summary)).append('\n')
        }
        return sb.toString()
    }
}
