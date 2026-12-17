package com.sorastone.game

import org.json.JSONObject
import java.io.InputStream
import java.io.OutputStream
import java.net.Inet4Address
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket

/**
 * Local Wi-Fi chess link: ONE TCP connection between two phones on the same network.
 * Line-delimited JSON, max 4 KB per line. Nothing leaves the local network; there is no server.
 * Callbacks arrive on worker threads (the caller must hop to the UI thread).
 * The host accepts exactly one peer and only after the 4-digit pairing token matches
 * (5 wrong tries shut the host down).
 */
/** Anything chess can send moves through: a direct Wi-Fi link or a room hub. */
interface ChessLink {
    fun send(o: JSONObject)
    fun close()
}

class ChessNet(private val onMsg: (JSONObject) -> Unit, private val onState: (String) -> Unit) : ChessLink {
    @Volatile private var server: ServerSocket? = null
    @Volatile private var sock: Socket? = null
    @Volatile private var out: OutputStream? = null
    @Volatile private var closed = false

    fun host(token: String) {
        closed = false
        Thread {
            try {
                val ss = ServerSocket(PORT)
                server = ss
                var fails = 0
                while (!closed && fails < 5) {
                    val s = ss.accept()
                    s.tcpNoDelay = true
                    s.soTimeout = 8000
                    val first = readLine(s.getInputStream())
                    val ok = try { JSONObject(first ?: "").let { it.optString("t") == "hello" && it.optString("token") == token && it.optInt("v") == VERSION } } catch (e: Exception) { false }
                    if (!ok) { fails++; try { s.close() } catch (e: Exception) {}; continue }
                    s.soTimeout = 0
                    try { ss.close() } catch (e: Exception) {}
                    attach(s)
                    onState("connected")
                    loop(s)
                    return@Thread
                }
                if (!closed) onState("failed")
            } catch (e: Exception) {
                if (!closed) onState("failed")
            }
        }.start()
    }

    fun join(ip: String, token: String, name: String) {
        closed = false
        Thread {
            try {
                val s = Socket()
                s.connect(InetSocketAddress(ip, PORT), 5000)
                s.tcpNoDelay = true
                attach(s)
                send(JSONObject().put("t", "hello").put("token", token).put("name", name).put("v", VERSION))
                onState("connected")
                loop(s)
            } catch (e: Exception) {
                if (!closed) onState("failed")
            }
        }.start()
    }

    private fun attach(s: Socket) { sock = s; out = s.getOutputStream() }

    private fun loop(s: Socket) {
        try {
            val ins = s.getInputStream()
            while (!closed) {
                val line = readLine(ins) ?: break
                try { onMsg(JSONObject(line)) } catch (e: Exception) { /* ignore malformed */ }
            }
        } catch (e: Exception) { /* connection lost */ }
        if (!closed) onState("lost")
    }

    @Synchronized override fun send(o: JSONObject) {
        val os = out ?: return
        try { os.write((o.toString() + "\n").toByteArray(Charsets.UTF_8)); os.flush() } catch (e: Exception) { if (!closed) onState("lost") }
    }

    override fun close() {
        closed = true
        try { server?.close() } catch (e: Exception) {}
        try { sock?.close() } catch (e: Exception) {}
        server = null; sock = null; out = null
    }

    private fun readLine(ins: InputStream): String? {
        val bo = java.io.ByteArrayOutputStream()
        while (true) {
            val b = ins.read()
            if (b < 0) return if (bo.size() == 0) null else bo.toString("UTF-8")
            if (b == '\n'.code) return bo.toString("UTF-8")
            if (bo.size() >= 4096) throw java.io.IOException("line too long")
            bo.write(b)
        }
    }

    companion object {
        const val PORT = 48123
        const val VERSION = 1

        /** The phone's private Wi-Fi/hotspot IPv4 address, or null when not on a local network. */
        fun localIp(): String? {
            try {
                var best: String? = null
                val en = NetworkInterface.getNetworkInterfaces() ?: return null
                while (en.hasMoreElements()) {
                    val ni = en.nextElement()
                    if (!ni.isUp || ni.isLoopback) continue
                    val ad = ni.inetAddresses
                    while (ad.hasMoreElements()) {
                        val a = ad.nextElement()
                        if (a is Inet4Address && a.isSiteLocalAddress) {
                            if (ni.name.startsWith("wlan") || ni.name.startsWith("ap")) return a.hostAddress
                            if (best == null) best = a.hostAddress
                        }
                    }
                }
                return best
            } catch (e: Exception) { return null }
        }
    }
}
