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

    private const val ACCEPT_TIMEOUT_MS = 12_000
    private const val IO_TIMEOUT_MS = 18_000
    private const val CONNECT_TIMEOUT_MS = 2_800
    private const val MAX_FRAME_BYTES = 16 * 1024 * 1024

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val activeServerJobs = ConcurrentHashMap<String, Job>()
    private val activeSockets = ConcurrentHashMap<String, ServerSocket>()

    fun findLocalIpv4Address(): String? {
        return runCatching {
            val interfaces = NetworkInterface.getNetworkInterfaces() ?: return null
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
            candidates.minByOrNull { it.first }?.second
        }.getOrNull()
    }

    fun startReceiverServer(
        transferId: String,
        onFrameReceived: (ByteArray) -> Boolean
    ): ReceiverEndpoint? {
        stopReceiverServer(transferId)
        val localIp = findLocalIpv4Address() ?: return null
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
        DebugLogger.log("Socket", "Listening for fast local transfer on $localIp:$port")
        return ReceiverEndpoint(localIp, port, server)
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
        runCatching {
            Socket().use { socket ->
                socket.connect(InetSocketAddress(host, port), CONNECT_TIMEOUT_MS)
                socket.soTimeout = IO_TIMEOUT_MS
                val output = DataOutputStream(socket.getOutputStream())
                val input = DataInputStream(socket.getInputStream())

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
                DebugLogger.log("Socket", "Fast local transfer sent ${frame.size / 1024} KB (ack=$ackOk)")
                ackOk
            }
        }.onFailure {
            DebugLogger.log("Socket", "Local socket unreachable ($host:$port), using BLE fallback: ${it.message}")
        }.getOrDefault(false)
    }
}
