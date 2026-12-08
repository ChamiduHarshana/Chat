package com.example.bluetooth

import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

/**
 * Binary packet framing codec for BlueChat.
 *
 * Frame layout (6-byte header + payload):
 * [0] MAGIC = 0xBC
 * [1] TYPE  = 0x01 (HELLO), 0x02 (TEXT_CHUNK), 0x03 (ACK), 0x04 (P2P_SIGNAL), 0x05 (GROUP_TEXT)
 * [2] MSG_ID_HI
 * [3] MSG_ID_LO
 * [4] CHUNK_INDEX (0-based)
 * [5] TOTAL_CHUNKS (1..255)
 * [6..] UTF-8 payload bytes
 */
object PacketCodec {
    private const val MAGIC: Byte = 0xBC.toByte()
    const val HEADER_SIZE = 6

    const val TYPE_HELLO: Byte = 0x01
    const val TYPE_TEXT: Byte = 0x02
    const val TYPE_ACK: Byte = 0x03
    const val TYPE_P2P_SIGNAL: Byte = 0x04
    const val TYPE_GROUP_TEXT: Byte = 0x05
    const val TYPE_DROP_OFFER: Byte = 0x06
    const val TYPE_DROP_RESPONSE: Byte = 0x07
    const val TYPE_MESH_RELAY: Byte = 0x08
    const val TYPE_SOS_ALERT: Byte = 0x09
    const val TYPE_REACTION: Byte = 0x0A
    const val TYPE_PTT_SIGNAL: Byte = 0x0B
    const val TYPE_CALL_SIGNAL: Byte = 0x0C

    private val messageIdCounter = AtomicInteger(1)

    fun nextMessageId(): Int {
        val next = messageIdCounter.getAndIncrement() and 0xFFFF
        return if (next == 0) 1 else next
    }

    /**
     * Encodes user identity respecting the Hide Phone Number privacy toggle.
     * Wire format: name \u001F age \u001F phoneOrEmpty
     */
    fun encodeHello(
        displayName: String,
        age: String = "",
        phoneNumber: String = "",
        hidePhoneNumber: Boolean = true,
        maxPacketBytes: Int
    ): List<ByteArray> {
        val safeName = displayName.trim().ifBlank { "BlueChat User" }
        val safeAge = age.trim()
        val sharedPhone = if (hidePhoneNumber) "" else phoneNumber.trim()
        val payloadStr = "$safeName\u001F$safeAge\u001F$sharedPhone"
        return encodePayload(TYPE_HELLO, nextMessageId(), payloadStr.toByteArray(Charsets.UTF_8), maxPacketBytes)
    }

    fun encodeText(msgId: Int, text: String, maxPacketBytes: Int): List<ByteArray> {
        return encodePayload(TYPE_TEXT, msgId, text.toByteArray(Charsets.UTF_8), maxPacketBytes)
    }

    fun encodeP2pSignal(signal: String, maxPacketBytes: Int): List<ByteArray> {
        return encodePayload(TYPE_P2P_SIGNAL, nextMessageId(), signal.toByteArray(Charsets.UTF_8), maxPacketBytes)
    }

    fun encodeGroupText(
        msgId: Int,
        groupId: String,
        groupName: String,
        senderName: String,
        memberAddressesCsv: String,
        memberNamesCsv: String,
        text: String,
        maxPacketBytes: Int
    ): List<ByteArray> {
        val payloadStr = listOf(
            groupId,
            groupName,
            senderName,
            memberAddressesCsv,
            memberNamesCsv,
            text
        ).joinToString("\u001F")
        return encodePayload(TYPE_GROUP_TEXT, msgId, payloadStr.toByteArray(Charsets.UTF_8), maxPacketBytes)
    }

    fun encodeDropOffer(
        offerId: String,
        senderName: String,
        senderPhone: String,
        hidePhoneNumber: Boolean,
        fileCount: Int,
        totalSizeBytes: Long,
        primaryFileName: String,
        primaryMimeType: String,
        avatarBase64: String = "",
        thumbnailBase64: String = "",
        maxPacketBytes: Int
    ): List<ByteArray> {
        val sharedPhone = if (hidePhoneNumber) "" else senderPhone.trim()
        val payloadStr = listOf(
            offerId,
            senderName.trim().ifBlank { "BlueChat Peer" },
            sharedPhone,
            fileCount.toString(),
            totalSizeBytes.toString(),
            primaryFileName,
            primaryMimeType,
            avatarBase64,
            thumbnailBase64
        ).joinToString("\u001F")
        return encodePayload(TYPE_DROP_OFFER, nextMessageId(), payloadStr.toByteArray(Charsets.UTF_8), maxPacketBytes)
    }

    fun encodeDropResponse(
        offerId: String,
        accepted: Boolean,
        maxPacketBytes: Int
    ): List<ByteArray> {
        val flag = if (accepted) "ACCEPT" else "DECLINE"
        val payloadStr = "$offerId\u001F$flag"
        return encodePayload(TYPE_DROP_RESPONSE, nextMessageId(), payloadStr.toByteArray(Charsets.UTF_8), maxPacketBytes)
    }

    fun encodeMeshRelay(
        packetId: String,
        originAddress: String,
        originName: String,
        targetAddress: String,
        hopCount: Int,
        maxHops: Int,
        payloadText: String,
        maxPacketBytes: Int
    ): List<ByteArray> {
        val payloadStr = listOf(
            packetId,
            originAddress,
            originName,
            targetAddress,
            hopCount.toString(),
            maxHops.toString(),
            payloadText
        ).joinToString("\u001F")
        return encodePayload(TYPE_MESH_RELAY, nextMessageId(), payloadStr.toByteArray(Charsets.UTF_8), maxPacketBytes)
    }

    fun encodeSosAlert(
        alertId: String,
        senderName: String,
        note: String,
        hopCount: Int,
        maxHops: Int,
        maxPacketBytes: Int
    ): List<ByteArray> {
        val payloadStr = listOf(
            alertId,
            senderName,
            note,
            hopCount.toString(),
            maxHops.toString()
        ).joinToString("\u001F")
        return encodePayload(TYPE_SOS_ALERT, nextMessageId(), payloadStr.toByteArray(Charsets.UTF_8), maxPacketBytes)
    }

    fun encodeReaction(
        wireMessageId: Int,
        groupId: String?,
        reaction: String?,
        maxPacketBytes: Int
    ): List<ByteArray> {
        val payloadStr = listOf(
            wireMessageId.toString(),
            groupId.orEmpty(),
            reaction.orEmpty()
        ).joinToString("\u001F")
        return encodePayload(TYPE_REACTION, nextMessageId(), payloadStr.toByteArray(Charsets.UTF_8), maxPacketBytes)
    }

    fun encodePttSignal(
        channelId: String,
        speakerName: String,
        action: String,
        hostIp: String = "",
        port: Int = 0,
        maxPacketBytes: Int
    ): List<ByteArray> {
        val payloadStr = listOf(channelId, speakerName, action, hostIp, port.toString()).joinToString("\u001F")
        return encodePayload(TYPE_PTT_SIGNAL, nextMessageId(), payloadStr.toByteArray(Charsets.UTF_8), maxPacketBytes)
    }

    fun encodeCallSignal(
        callId: String,
        callerName: String,
        action: String,
        hostIp: String = "",
        port: Int = 0,
        videoEnabled: Boolean = true,
        maxPacketBytes: Int
    ): List<ByteArray> {
        val payloadStr = listOf(
            callId,
            callerName,
            action,
            hostIp,
            port.toString(),
            if (videoEnabled) "1" else "0"
        ).joinToString("\u001F")
        return encodePayload(TYPE_CALL_SIGNAL, nextMessageId(), payloadStr.toByteArray(Charsets.UTF_8), maxPacketBytes)
    }

    fun encodeAck(msgId: Int): ByteArray {
        return byteArrayOf(
            MAGIC,
            TYPE_ACK,
            ((msgId ushr 8) and 0xFF).toByte(),
            (msgId and 0xFF).toByte(),
            0,
            1
        )
    }

    fun encodeMeshRelay(
        packetId: String,
        originAddress: String,
        originName: String,
        targetAddress: String,
        hopCount: Int,
        maxHops: Int,
        body: String,
        maxPacketBytes: Int
    ): List<ByteArray> {
        val payloadStr = listOf(
            packetId,
            originAddress,
            originName,
            targetAddress,
            hopCount.toString(),
            maxHops.toString(),
            body
        ).joinToString("\u001F")
        return encodePayload(TYPE_MESH_RELAY, nextMessageId(), payloadStr.toByteArray(Charsets.UTF_8), maxPacketBytes)
    }

    fun encodeSosAlert(
        alertId: String,
        originAddress: String,
        originName: String,
        hopCount: Int,
        maxHops: Int,
        note: String,
        maxPacketBytes: Int
    ): List<ByteArray> {
        val payloadStr = listOf(
            alertId,
            originAddress,
            originName,
            hopCount.toString(),
            maxHops.toString(),
            note
        ).joinToString("\u001F")
        return encodePayload(TYPE_SOS_ALERT, nextMessageId(), payloadStr.toByteArray(Charsets.UTF_8), maxPacketBytes)
    }

    fun encodeReaction(
        wireMessageId: Int,
        reaction: String,
        groupId: String = "",
        maxPacketBytes: Int
    ): List<ByteArray> {
        val payloadStr = listOf(wireMessageId.toString(), reaction, groupId).joinToString("\u001F")
        return encodePayload(TYPE_REACTION, nextMessageId(), payloadStr.toByteArray(Charsets.UTF_8), maxPacketBytes)
    }

    fun encodePttSignal(
        channelId: String,
        action: String,
        speakerName: String,
        tcpPort: Int,
        hostIp: String,
        maxPacketBytes: Int
    ): List<ByteArray> {
        val payloadStr = listOf(channelId, action, speakerName, tcpPort.toString(), hostIp).joinToString("\u001F")
        return encodePayload(TYPE_PTT_SIGNAL, nextMessageId(), payloadStr.toByteArray(Charsets.UTF_8), maxPacketBytes)
    }

    fun encodeCallSignal(
        callId: String,
        action: String,
        callerName: String,
        videoEnabled: Boolean,
        tcpPort: Int,
        hostIp: String,
        maxPacketBytes: Int
    ): List<ByteArray> {
        val payloadStr = listOf(
            callId,
            action,
            callerName,
            if (videoEnabled) "1" else "0",
            tcpPort.toString(),
            hostIp
        ).joinToString("\u001F")
        return encodePayload(TYPE_CALL_SIGNAL, nextMessageId(), payloadStr.toByteArray(Charsets.UTF_8), maxPacketBytes)
    }

    private fun encodePayload(
        type: Byte,
        msgId: Int,
        payload: ByteArray,
        maxPacketBytes: Int
    ): List<ByteArray> {
        val safePacketLimit = maxPacketBytes.coerceAtLeast(BluetoothConstants.MIN_PAYLOAD_SIZE)
        val chunkPayloadCapacity = (safePacketLimit - HEADER_SIZE).coerceAtLeast(14)

        if (payload.isEmpty()) {
            return listOf(
                byteArrayOf(
                    MAGIC,
                    type,
                    ((msgId ushr 8) and 0xFF).toByte(),
                    (msgId and 0xFF).toByte(),
                    0,
                    1
                )
            )
        }

        val totalChunks = ((payload.size + chunkPayloadCapacity - 1) / chunkPayloadCapacity)
            .coerceIn(1, 255)

        val frames = ArrayList<ByteArray>(totalChunks)
        for (index in 0 until totalChunks) {
            val start = index * chunkPayloadCapacity
            val end = minOf(start + chunkPayloadCapacity, payload.size)
            val sliceLen = end - start
            val frame = ByteArray(HEADER_SIZE + sliceLen)
            frame[0] = MAGIC
            frame[1] = type
            frame[2] = ((msgId ushr 8) and 0xFF).toByte()
            frame[3] = (msgId and 0xFF).toByte()
            frame[4] = index.toByte()
            frame[5] = totalChunks.toByte()
            System.arraycopy(payload, start, frame, HEADER_SIZE, sliceLen)
            frames.add(frame)
        }
        return frames
    }

    data class DecodedFrame(
        val type: Byte,
        val msgId: Int,
        val chunkIndex: Int,
        val totalChunks: Int,
        val payload: ByteArray
    )

    fun decode(bytes: ByteArray): DecodedFrame? {
        if (bytes.size < HEADER_SIZE || bytes[0] != MAGIC) return null
        val type = bytes[1]
        val msgId = ((bytes[2].toInt() and 0xFF) shl 8) or (bytes[3].toInt() and 0xFF)
        val chunkIndex = bytes[4].toInt() and 0xFF
        val totalChunks = bytes[5].toInt() and 0xFF
        if (totalChunks == 0 || chunkIndex >= totalChunks) return null
        val payload = bytes.copyOfRange(HEADER_SIZE, bytes.size)
        return DecodedFrame(type, msgId, chunkIndex, totalChunks, payload)
    }
}

sealed interface ReassembledPacket {
    data class Hello(
        val displayName: String,
        val age: String? = null,
        val phoneNumber: String? = null
    ) : ReassembledPacket

    data class TextMessage(val msgId: Int, val text: String) : ReassembledPacket
    data class Ack(val msgId: Int) : ReassembledPacket
    data class P2pSignal(val signal: String) : ReassembledPacket
    data class GroupTextMessage(
        val msgId: Int,
        val groupId: String,
        val groupName: String,
        val senderName: String,
        val memberAddresses: List<String>,
        val memberNames: List<String>,
        val text: String
    ) : ReassembledPacket

    data class DropOffer(
        val offerId: String,
        val senderName: String,
        val senderPhone: String?,
        val fileCount: Int,
        val totalSizeBytes: Long,
        val primaryFileName: String,
        val primaryMimeType: String,
        val avatarBase64: String,
        val thumbnailBase64: String
    ) : ReassembledPacket

    data class DropResponse(
        val offerId: String,
        val accepted: Boolean
    ) : ReassembledPacket

    data class MeshRelay(
        val packetId: String,
        val originAddress: String,
        val originName: String,
        val targetAddress: String,
        val hopCount: Int,
        val maxHops: Int,
        val payloadText: String
    ) : ReassembledPacket

    data class SosAlert(
        val alertId: String,
        val senderName: String,
        val note: String,
        val hopCount: Int,
        val maxHops: Int
    ) : ReassembledPacket

    data class ReactionEvent(
        val wireMessageId: Int,
        val groupId: String?,
        val reaction: String?
    ) : ReassembledPacket

    data class PttSignal(
        val channelId: String,
        val speakerName: String,
        val action: String,
        val hostIp: String,
        val port: Int
    ) : ReassembledPacket

    data class CallSignal(
        val callId: String,
        val callerName: String,
        val action: String,
        val hostIp: String,
        val port: Int,
        val videoEnabled: Boolean
    ) : ReassembledPacket
}

class ChunkReassembler {
    private data class AssemblyKey(val peerAddress: String, val type: Byte, val msgId: Int)
    private data class AssemblyBuffer(
        val totalChunks: Int,
        val chunks: MutableMap<Int, ByteArray> = mutableMapOf(),
        val createdAt: Long = System.currentTimeMillis()
    )

    private val buffers = ConcurrentHashMap<AssemblyKey, AssemblyBuffer>()

    fun onFrameReceived(peerAddress: String, rawBytes: ByteArray): ReassembledPacket? {
        cleanupStale()
        val frame = PacketCodec.decode(rawBytes)
        if (frame == null) {
            val plainText = rawBytes.toString(Charsets.UTF_8).trim()
            return if (plainText.isNotEmpty()) {
                ReassembledPacket.TextMessage(msgId = 0, text = plainText)
            } else {
                null
            }
        }

        if (frame.type == PacketCodec.TYPE_ACK) {
            return ReassembledPacket.Ack(frame.msgId)
        }

        val fullPayloadText = if (frame.totalChunks == 1) {
            frame.payload.toString(Charsets.UTF_8)
        } else {
            val key = AssemblyKey(peerAddress, frame.type, frame.msgId)
            val buffer = buffers.getOrPut(key) { AssemblyBuffer(frame.totalChunks) }
            synchronized(buffer) {
                buffer.chunks[frame.chunkIndex] = frame.payload
                if (buffer.chunks.size < buffer.totalChunks) {
                    return null
                }
                buffers.remove(key)
                val totalSize = (0 until buffer.totalChunks).sumOf { buffer.chunks[it]?.size ?: 0 }
                val merged = ByteArray(totalSize)
                var offset = 0
                for (i in 0 until buffer.totalChunks) {
                    val part = buffer.chunks[i] ?: continue
                    System.arraycopy(part, 0, merged, offset, part.size)
                    offset += part.size
                }
                merged.toString(Charsets.UTF_8)
            }
        }

        return when (frame.type) {
            PacketCodec.TYPE_HELLO -> parseHello(fullPayloadText)
            PacketCodec.TYPE_TEXT -> ReassembledPacket.TextMessage(frame.msgId, fullPayloadText)
            PacketCodec.TYPE_P2P_SIGNAL -> ReassembledPacket.P2pSignal(fullPayloadText)
            PacketCodec.TYPE_GROUP_TEXT -> parseGroupText(frame.msgId, fullPayloadText)
            PacketCodec.TYPE_DROP_OFFER -> parseDropOffer(fullPayloadText)
            PacketCodec.TYPE_DROP_RESPONSE -> parseDropResponse(fullPayloadText)
            PacketCodec.TYPE_MESH_RELAY -> parseMeshRelay(fullPayloadText)
            PacketCodec.TYPE_SOS_ALERT -> parseSosAlert(fullPayloadText)
            PacketCodec.TYPE_REACTION -> parseReaction(fullPayloadText)
            PacketCodec.TYPE_PTT_SIGNAL -> parsePttSignal(fullPayloadText)
            PacketCodec.TYPE_CALL_SIGNAL -> parseCallSignal(fullPayloadText)
            else -> null
        }
    }

    private fun parseHello(raw: String): ReassembledPacket.Hello {
        val parts = raw.split('\u001F')
        val name = parts.getOrNull(0)?.trim().orEmpty().ifBlank { "BlueChat Peer" }
        val age = parts.getOrNull(1)?.trim()?.takeIf { it.isNotBlank() }
        val phone = parts.getOrNull(2)?.trim()?.takeIf { it.isNotBlank() }
        return ReassembledPacket.Hello(displayName = name, age = age, phoneNumber = phone)
    }

    private fun parseGroupText(msgId: Int, raw: String): ReassembledPacket.GroupTextMessage? {
        val parts = raw.split('\u001F', limit = 6)
        if (parts.size < 6) return null
        val addrs = parts[3].split(',').map { it.trim() }.filter { it.isNotBlank() }
        val names = parts[4].split(',').map { it.trim() }.filter { it.isNotBlank() }
        return ReassembledPacket.GroupTextMessage(
            msgId = msgId,
            groupId = parts[0],
            groupName = parts[1],
            senderName = parts[2],
            memberAddresses = addrs,
            memberNames = names,
            text = parts[5]
        )
    }

    private fun parseDropOffer(raw: String): ReassembledPacket.DropOffer? {
        val parts = raw.split('\u001F', limit = 9)
        if (parts.size < 7) return null
        return ReassembledPacket.DropOffer(
            offerId = parts[0],
            senderName = parts[1].ifBlank { "BlueChat Peer" },
            senderPhone = parts[2].trim().takeIf { it.isNotBlank() },
            fileCount = parts[3].toIntOrNull()?.coerceAtLeast(1) ?: 1,
            totalSizeBytes = parts[4].toLongOrNull()?.coerceAtLeast(0L) ?: 0L,
            primaryFileName = parts[5].ifBlank { "Shared File" },
            primaryMimeType = parts[6].ifBlank { "*/*" },
            avatarBase64 = parts.getOrNull(7).orEmpty(),
            thumbnailBase64 = parts.getOrNull(8).orEmpty()
        )
    }

    private fun parseDropResponse(raw: String): ReassembledPacket.DropResponse? {
        val parts = raw.split('\u001F', limit = 2)
        if (parts.size < 2) return null
        return ReassembledPacket.DropResponse(
            offerId = parts[0],
            accepted = parts[1] == "ACCEPT"
        )
    }

    private fun parseMeshRelay(raw: String): ReassembledPacket.MeshRelay? {
        val parts = raw.split('\u001F', limit = 7)
        if (parts.size < 7) return null
        return ReassembledPacket.MeshRelay(
            packetId = parts[0],
            originAddress = parts[1],
            originName = parts[2].ifBlank { "Mesh Node" },
            targetAddress = parts[3],
            hopCount = parts[4].toIntOrNull() ?: 0,
            maxHops = parts[5].toIntOrNull() ?: 4,
            payloadText = parts[6]
        )
    }

    private fun parseSosAlert(raw: String): ReassembledPacket.SosAlert? {
        val parts = raw.split('\u001F', limit = 5)
        if (parts.size < 5) return null
        return ReassembledPacket.SosAlert(
            alertId = parts[0],
            senderName = parts[1].ifBlank { "Nearby User" },
            note = parts[2],
            hopCount = parts[3].toIntOrNull() ?: 0,
            maxHops = parts[4].toIntOrNull() ?: 5
        )
    }

    private fun parseReaction(raw: String): ReassembledPacket.ReactionEvent? {
        val parts = raw.split('\u001F', limit = 3)
        if (parts.size < 3) return null
        val wireId = parts[0].toIntOrNull() ?: return null
        return ReassembledPacket.ReactionEvent(
            wireMessageId = wireId,
            groupId = parts[1].takeIf { it.isNotBlank() },
            reaction = parts[2].takeIf { it.isNotBlank() }
        )
    }

    private fun parsePttSignal(raw: String): ReassembledPacket.PttSignal? {
        val parts = raw.split('\u001F', limit = 5)
        if (parts.size < 5) return null
        return ReassembledPacket.PttSignal(
            channelId = parts[0],
            speakerName = parts[1].ifBlank { "Peer" },
            action = parts[2],
            hostIp = parts[3],
            port = parts[4].toIntOrNull() ?: 0
        )
    }

    private fun parseCallSignal(raw: String): ReassembledPacket.CallSignal? {
        val parts = raw.split('\u001F', limit = 6)
        if (parts.size < 6) return null
        return ReassembledPacket.CallSignal(
            callId = parts[0],
            callerName = parts[1].ifBlank { "Peer" },
            action = parts[2],
            hostIp = parts[3],
            port = parts[4].toIntOrNull() ?: 0,
            videoEnabled = parts[5] == "1"
        )
    }

    fun clear() {
        buffers.clear()
    }

    private fun cleanupStale() {
        val cutoff = System.currentTimeMillis() - 30_000L
        val iterator = buffers.entries.iterator()
        while (iterator.hasNext()) {
            if (iterator.next().value.createdAt < cutoff) {
                iterator.remove()
            }
        }
    }
}
