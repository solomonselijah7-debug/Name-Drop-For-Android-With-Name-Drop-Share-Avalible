package com.example.ble

import com.example.data.DebugLogger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.DataInputStream
import java.io.DataOutputStream
import java.net.Inet4Address
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.ConcurrentHashMap

/**
 * Fast local TCP socket data path over shared Wi-Fi / Hotspot / Wi-Fi Direct subnet.
 * Reuses the exact length-prefixed frame format from [BleChunkProtocol] with SHA-256 verification,
 * and falls back seamlessly to BLE GATT if devices are not on the same local IPv4 network.
 */
object LocalSocketTransferHelper {

    data class ReceiverEndpoint(
        val host: String,
        val port: Int,
        val serverSocket: ServerSocket
    )

    private const val ACCEPT_TIMEOUT_MS = 18_000
    private const val IO_TIMEOUT_MS = 22_000
    private const val CONNECT_TIMEOUT_MS = 1_800
    private const val MAX_FRAME_BYTES = 16 * 1024 * 1024

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val activeServerJobs = ConcurrentHashMap<String, Job>()
    private val activeSockets = ConcurrentHashMap<String, ServerSocket>()

    fun findLocalIpv4Addresses(): List<String> {
        return runCatching {
            val interfaces = NetworkInterface.getNetworkInterfaces() ?: return emptyList()
            val candidates = mutableListOf<Pair<Int, String>>()
            while (interfaces.hasMoreElements()) {
                val iface = interfaces.nextElement()
                if (!iface.isUp || iface.isLoopback || iface.isVirtual) continue
                val name = iface.name.lowercase()
                val priority = when {
                    name.startsWith("wlan") -> 1
                    name.startsWith("ap") || name.startsWith("swlan") -> 2
                    name.startsWith("p2p") -> 3
                    else -> 4
                }
                val addrs = iface.inetAddresses
                while (addrs.hasMoreElements()) {
                    val addr = addrs.nextElement()
                    if (addr is Inet4Address && !addr.isLoopbackAddress && addr.isSiteLocalAddress) {
                        addr.hostAddress?.let { ip -> candidates.add(priority to ip) }
                    }
                }
            }
            candidates.sortedBy { it.first }.map { it.second }.distinct().take(3)
        }.getOrDefault(emptyList())
    }

    fun findLocalIpv4Address(): String? = findLocalIpv4Addresses().firstOrNull()

    fun startReceiverServer(
        transferId: String,
        onFrameReceived: suspend (ByteArray) -> Boolean
    ): ReceiverEndpoint? {
        stopReceiverServer(transferId)
        val localIps = findLocalIpv4Addresses()
        if (localIps.isEmpty()) return null
        val hostList = localIps.joinToString(",")
        val server = runCatching {
            ServerSocket(0).apply {
                soTimeout = ACCEPT_TIMEOUT_MS
            }
        }.getOrNull() ?: return null

        val port = server.localPort
        activeSockets[transferId] = server
        val job = scope.launch {
            try {
                server.accept().use { client ->
                    client.soTimeout = IO_TIMEOUT_MS
                    val input = DataInputStream(client.getInputStream())
                    val output = DataOutputStream(client.getOutputStream())
                    val frameLen = input.readInt()
                    if (frameLen in 8..MAX_FRAME_BYTES) {
                        val buffer = ByteArray(frameLen)
                        input.readFully(buffer)
                        val verified = onFrameReceived(buffer)
                        output.writeBoolean(verified)
                        output.flush()
                        DebugLogger.log(
                            "Socket",
                            "Fast local transfer received ${frameLen / 1024} KB (verified=$verified)"
                        )
                    } else {
                        output.writeBoolean(false)
                        output.flush()
                    }
                }
            } catch (e: Exception) {
                DebugLogger.log("Socket", "Local socket receiver closed ($transferId): ${e.message}")
            } finally {
                activeSockets.remove(transferId)
                activeServerJobs.remove(transferId)
                runCatching { server.close() }
            }
        }
        activeServerJobs[transferId] = job
        DebugLogger.log("Socket", "Listening for fast local transfer on $hostList:$port")
        return ReceiverEndpoint(hostList, port, server)
    }

    fun stopReceiverServer(transferId: String) {
        activeServerJobs.remove(transferId)?.cancel()
        activeSockets.remove(transferId)?.let { runCatching { it.close() } }
    }

    suspend fun sendFrameOverSocket(
        host: String,
        port: Int,
        frame: ByteArray,
        onProgress: (Float) -> Unit
    ): Boolean = withContext(Dispatchers.IO) {
        if (host.isBlank() || port <= 0) return@withContext false
        val candidates = host.split(',').map { it.trim() }.filter { it.isNotEmpty() }
        for (candidateHost in candidates) {
            val ok = runCatching {
                Socket().use { socket ->
                    socket.connect(InetSocketAddress(candidateHost, port), CONNECT_TIMEOUT_MS)
                    socket.soTimeout = IO_TIMEOUT_MS
                    val output = DataOutputStream(socket.getOutputStream())
                    val input = DataOutputStream(socket.getOutputStream()).let {
                        DataInputStream(socket.getInputStream())
                    }

                    output.writeInt(frame.size)
                    val chunkSize = 16 * 1024
                    var offset = 0
                    while (offset < frame.size) {
                        val count = minOf(chunkSize, frame.size - offset)
                        output.write(frame, offset, count)
                        offset += count
                        onProgress((offset.toFloat() / frame.size.toFloat()).coerceIn(0.08f, 0.96f))
                    }
                    output.flush()
                    val ackOk = input.readBoolean()
                    DebugLogger.log("Socket", "Fast local transfer sent ${frame.size / 1024} KB to $candidateHost (ack=$ackOk)")
                    ackOk
                }
            }.onFailure {
                DebugLogger.log("Socket", "Local socket unreachable ($candidateHost:$port): ${it.message}")
            }.getOrDefault(false)
            if (ok) return@withContext true
        }
        false
    }
}
