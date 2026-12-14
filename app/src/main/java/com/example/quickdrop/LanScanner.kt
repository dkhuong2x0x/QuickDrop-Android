package com.example.quickdrop

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.net.HttpURLConnection
import java.net.InetSocketAddress
import java.net.Socket
import java.net.URL
import java.util.concurrent.atomic.AtomicInteger

object LanScanner {
    suspend fun scanSubnet(
        localIp: String,
        port: Int = 8080,
        onPeerFound: (PeerDevice) -> Unit,
        onProgress: (Float) -> Unit
    ) = withContext(Dispatchers.IO) {
        val parts = localIp.split(".")
        if (parts.size != 4) {
            withContext(Dispatchers.Main) { onProgress(1f) }
            return@withContext
        }

        val prefix = "${parts[0]}.${parts[1]}.${parts[2]}."
        val ownLastOctet = parts[3].toIntOrNull() ?: -1
        val semaphore = Semaphore(64)
        val completed = AtomicInteger(0)
        val total = 254

        coroutineScope {
            (1..total).map { hostOctet ->
                async(Dispatchers.IO) {
                    if (hostOctet != ownLastOctet) {
                        semaphore.withPermit {
                            val candidateIp = "$prefix$hostOctet"
                            val peer = probeQuickDropPeer(candidateIp, port)
                            if (peer != null) {
                                withContext(Dispatchers.Main) { onPeerFound(peer) }
                            }
                        }
                    }
                    val done = completed.incrementAndGet()
                    if (done % 4 == 0 || done == total) {
                        withContext(Dispatchers.Main) {
                            onProgress(done.toFloat() / total.toFloat())
                        }
                    }
                }
            }.awaitAll()
        }
    }

    private fun probeQuickDropPeer(ip: String, port: Int): PeerDevice? {
        val isPortOpen = runCatching {
            Socket().use { socket ->
                socket.connect(InetSocketAddress(ip, port), 220)
            }
            true
        }.getOrDefault(false)

        if (!isPortOpen) return null

        return runCatching {
            val conn = (URL("http://$ip:$port/ping").openConnection() as HttpURLConnection).apply {
                connectTimeout = 500
                readTimeout = 500
                requestMethod = "GET"
            }
            try {
                if (conn.responseCode == 200) {
                    val body = conn.inputStream.bufferedReader().use { it.readText() }.trim()
                    if (body.startsWith("QUICKDROP|")) {
                        val deviceName = body.removePrefix("QUICKDROP|").ifBlank { "QuickDrop ($ip)" }
                        PeerDevice(name = deviceName, host = ip, port = port)
                    } else {
                        null
                    }
                } else {
                    null
                }
            } finally {
                conn.disconnect()
            }
        }.getOrNull()
    }
}
