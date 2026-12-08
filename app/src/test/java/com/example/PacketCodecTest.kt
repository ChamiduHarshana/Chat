package com.example

import com.example.bluetooth.BluetoothConstants
import com.example.bluetooth.ChunkReassembler
import com.example.bluetooth.PacketCodec
import com.example.bluetooth.ReassembledPacket
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PacketCodecTest {

    @Test
    fun chunkAndReassembleLongUnicodeMessageAtMinimumBleMtu() {
        val original = "Hello from BlueChat! 🔵 This message is way longer than 20 bytes and contains multi-byte emojis 🚀✨ to verify zero truncation across MTU 23 chunks."
        val msgId = PacketCodec.nextMessageId()
        val frames = PacketCodec.encodeText(
            msgId = msgId,
            text = original,
            maxPacketBytes = BluetoothConstants.MIN_PAYLOAD_SIZE
        )

        assertTrue("Expected multiple chunks at 20-byte MTU", frames.size > 5)
        assertTrue(frames.all { it.size <= BluetoothConstants.MIN_PAYLOAD_SIZE })

        val reassembler = ChunkReassembler()
        var output: ReassembledPacket? = null
        for (frame in frames) {
            output = reassembler.onFrameReceived("AA:BB:CC:DD:EE:FF", frame)
        }

        assertTrue(output is ReassembledPacket.TextMessage)
        val textPacket = output as ReassembledPacket.TextMessage
        assertEquals(msgId, textPacket.msgId)
        assertEquals(original, textPacket.text)
    }

    @Test
    fun encodeAndDecodeHelloPrivacyAckAndP2pFrames() {
        val reassembler = ChunkReassembler()

        // Hidden phone number omits phone string on wire
        val hiddenHelloFrames = PacketCodec.encodeHello(
            displayName = "Camp Leader 📡",
            age = "29",
            phoneNumber = "+15550199",
            hidePhoneNumber = true,
            maxPacketBytes = 20
        )
        var hiddenHello: ReassembledPacket? = null
        for (frame in hiddenHelloFrames) {
            hiddenHello = reassembler.onFrameReceived("11:22:33:44:55:66", frame)
        }
        assertTrue(hiddenHello is ReassembledPacket.Hello)
        val parsedHidden = hiddenHello as ReassembledPacket.Hello
        assertEquals("Camp Leader 📡", parsedHidden.displayName)
        assertEquals("29", parsedHidden.age)
        assertNull(parsedHidden.phoneNumber)

        // Visible phone number preserves phone string on wire
        val visibleHelloFrames = PacketCodec.encodeHello(
            displayName = "Alex",
            age = "24",
            phoneNumber = "+15551234",
            hidePhoneNumber = false,
            maxPacketBytes = 64
        )
        var visibleHello: ReassembledPacket? = null
        for (frame in visibleHelloFrames) {
            visibleHello = reassembler.onFrameReceived("11:22:33:44:55:66", frame)
        }
        assertEquals(
            ReassembledPacket.Hello(displayName = "Alex", age = "24", phoneNumber = "+15551234"),
            visibleHello
        )

        val ackFrame = PacketCodec.encodeAck(4242)
        val ackPacket = reassembler.onFrameReceived("11:22:33:44:55:66", ackFrame)
        assertEquals(ReassembledPacket.Ack(4242), ackPacket)

        val p2pFrames = PacketCodec.encodeP2pSignal("P2P_PULL|8989", maxPacketBytes = 20)
        var p2pPacket: ReassembledPacket? = null
        for (frame in p2pFrames) {
            p2pPacket = reassembler.onFrameReceived("11:22:33:44:55:66", frame)
        }
        assertEquals(ReassembledPacket.P2pSignal("P2P_PULL|8989"), p2pPacket)
    }

    @Test
    fun chunkAndReassembleGroupTextMessage() {
        val reassembler = ChunkReassembler()
        val msgId = PacketCodec.nextMessageId()
        val frames = PacketCodec.encodeGroupText(
            msgId = msgId,
            groupId = "grp_trail01",
            groupName = "Trail Team",
            senderName = "Maya",
            memberAddressesCsv = "AA:BB:CC:DD:EE:01,AA:BB:CC:DD:EE:02",
            memberNamesCsv = "Maya,Sam",
            text = "Meet at the north ridge camp in 15 mins!",
            maxPacketBytes = BluetoothConstants.MIN_PAYLOAD_SIZE
        )

        var output: ReassembledPacket? = null
        for (frame in frames) {
            output = reassembler.onFrameReceived("AA:BB:CC:DD:EE:01", frame)
        }

        assertTrue(output is ReassembledPacket.GroupTextMessage)
        val groupPacket = output as ReassembledPacket.GroupTextMessage
        assertEquals(msgId, groupPacket.msgId)
        assertEquals("grp_trail01", groupPacket.groupId)
        assertEquals("Trail Team", groupPacket.groupName)
        assertEquals("Maya", groupPacket.senderName)
        assertEquals(listOf("AA:BB:CC:DD:EE:01", "AA:BB:CC:DD:EE:02"), groupPacket.memberAddresses)
        assertEquals(listOf("Maya", "Sam"), groupPacket.memberNames)
        assertEquals("Meet at the north ridge camp in 15 mins!", groupPacket.text)
    }

    @Test
    fun chunkAndReassembleDropOfferAndResponse() {
        val reassembler = ChunkReassembler()

        // Privacy enabled: sender phone number omitted on wire
        val hiddenOfferFrames = PacketCodec.encodeDropOffer(
            offerId = "offer-1234",
            senderName = "Taylor",
            senderPhone = "+15559876",
            hidePhoneNumber = true,
            fileCount = 3,
            totalSizeBytes = 24_500_000L,
            primaryFileName = "IMG_2026_01.jpg",
            primaryMimeType = "image/jpeg",
            avatarBase64 = "AVATAR_B64",
            thumbnailBase64 = "THUMB_B64",
            maxPacketBytes = BluetoothConstants.MIN_PAYLOAD_SIZE
        )
        var parsedHiddenOffer: ReassembledPacket? = null
        for (frame in hiddenOfferFrames) {
            parsedHiddenOffer = reassembler.onFrameReceived("AA:11:22:33:44:55", frame)
        }
        assertTrue(parsedHiddenOffer is ReassembledPacket.DropOffer)
        val hiddenOffer = parsedHiddenOffer as ReassembledPacket.DropOffer
        assertEquals("offer-1234", hiddenOffer.offerId)
        assertEquals("Taylor", hiddenOffer.senderName)
        assertNull(hiddenOffer.senderPhone)
        assertEquals(3, hiddenOffer.fileCount)
        assertEquals(24_500_000L, hiddenOffer.totalSizeBytes)
        assertEquals("IMG_2026_01.jpg", hiddenOffer.primaryFileName)
        assertEquals("image/jpeg", hiddenOffer.primaryMimeType)
        assertEquals("AVATAR_B64", hiddenOffer.avatarBase64)
        assertEquals("THUMB_B64", hiddenOffer.thumbnailBase64)

        // Privacy disabled: sender phone number shared on wire
        val visibleOfferFrames = PacketCodec.encodeDropOffer(
            offerId = "offer-5678",
            senderName = "Jordan",
            senderPhone = "+15554321",
            hidePhoneNumber = false,
            fileCount = 1,
            totalSizeBytes = 1024L,
            primaryFileName = "notes.pdf",
            primaryMimeType = "application/pdf",
            maxPacketBytes = 64
        )
        var parsedVisibleOffer: ReassembledPacket? = null
        for (frame in visibleOfferFrames) {
            parsedVisibleOffer = reassembler.onFrameReceived("BB:11:22:33:44:55", frame)
        }
        assertTrue(parsedVisibleOffer is ReassembledPacket.DropOffer)
        assertEquals("+15554321", (parsedVisibleOffer as ReassembledPacket.DropOffer).senderPhone)

        // Accept and Decline responses
        val acceptFrames = PacketCodec.encodeDropResponse("offer-1234", accepted = true, maxPacketBytes = 20)
        var acceptOut: ReassembledPacket? = null
        for (f in acceptFrames) acceptOut = reassembler.onFrameReceived("AA:11:22:33:44:55", f)
        assertEquals(ReassembledPacket.DropResponse("offer-1234", accepted = true), acceptOut)

        val declineFrames = PacketCodec.encodeDropResponse("offer-5678", accepted = false, maxPacketBytes = 20)
        var declineOut: ReassembledPacket? = null
        for (f in declineFrames) declineOut = reassembler.onFrameReceived("BB:11:22:33:44:55", f)
        assertEquals(ReassembledPacket.DropResponse("offer-5678", accepted = false), declineOut)
    }

    @Test
    fun formatsReadableByteSizesAcrossUnits() {
        assertEquals("0 B", com.example.transfer.formatReadableByteSize(0L))
        assertEquals("512 B", com.example.transfer.formatReadableByteSize(512L))
        assertEquals("1.5 KB", com.example.transfer.formatReadableByteSize(1536L))
        assertEquals("2.50 MB", com.example.transfer.formatReadableByteSize(2_621_440L))
        assertEquals("1.50 GB", com.example.transfer.formatReadableByteSize(1_610_612_736L))
    }

    @Test
    fun chunkAndReassembleMeshSosReactionPttAndCallSignals() {
        val reassembler = ChunkReassembler()

        // Mesh Relay
        val meshFrames = PacketCodec.encodeMeshRelay(
            packetId = "mesh_abc123",
            originAddress = "11:22:33:44:55:66",
            originName = "Ranger One",
            targetAddress = "ALL",
            hopCount = 1,
            maxHops = 4,
            payloadText = "Trail bridge closed ahead!",
            maxPacketBytes = BluetoothConstants.MIN_PAYLOAD_SIZE
        )
        var meshOut: ReassembledPacket? = null
        for (f in meshFrames) meshOut = reassembler.onFrameReceived("AA:BB:CC:DD:EE:01", f)
        assertEquals(
            ReassembledPacket.MeshRelay(
                packetId = "mesh_abc123",
                originAddress = "11:22:33:44:55:66",
                originName = "Ranger One",
                targetAddress = "ALL",
                hopCount = 1,
                maxHops = 4,
                payloadText = "Trail bridge closed ahead!"
            ),
            meshOut
        )

        // SOS Alert
        val sosFrames = PacketCodec.encodeSosAlert(
            alertId = "sos_9911",
            senderName = "Hiker Sam",
            note = "Low battery, north canyon",
            hopCount = 0,
            maxHops = 5,
            maxPacketBytes = BluetoothConstants.MIN_PAYLOAD_SIZE
        )
        var sosOut: ReassembledPacket? = null
        for (f in sosFrames) sosOut = reassembler.onFrameReceived("AA:BB:CC:DD:EE:02", f)
        assertEquals(
            ReassembledPacket.SosAlert(
                alertId = "sos_9911",
                senderName = "Hiker Sam",
                note = "Low battery, north canyon",
                hopCount = 0,
                maxHops = 5
            ),
            sosOut
        )

        // Reaction
        val reactFrames = PacketCodec.encodeReaction(
            wireMessageId = 777,
            groupId = "grp_trail01",
            reaction = "🔥",
            maxPacketBytes = BluetoothConstants.MIN_PAYLOAD_SIZE
        )
        var reactOut: ReassembledPacket? = null
        for (f in reactFrames) reactOut = reassembler.onFrameReceived("AA:BB:CC:DD:EE:03", f)
        assertEquals(
            ReassembledPacket.ReactionEvent(
                wireMessageId = 777,
                groupId = "grp_trail01",
                reaction = "🔥"
            ),
            reactOut
        )

        // Walkie-Talkie PTT Signal
        val pttFrames = PacketCodec.encodePttSignal(
            channelId = "open_nearby",
            speakerName = "Maya",
            action = "PTT_START",
            hostIp = "192.168.49.1",
            port = 8991,
            maxPacketBytes = BluetoothConstants.MIN_PAYLOAD_SIZE
        )
        var pttOut: ReassembledPacket? = null
        for (f in pttFrames) pttOut = reassembler.onFrameReceived("AA:BB:CC:DD:EE:04", f)
        assertEquals(
            ReassembledPacket.PttSignal(
                channelId = "open_nearby",
                speakerName = "Maya",
                action = "PTT_START",
                hostIp = "192.168.49.1",
                port = 8991
            ),
            pttOut
        )

        // Video Call Signal
        val callFrames = PacketCodec.encodeCallSignal(
            callId = "call_1234",
            callerName = "Jordan",
            action = "INVITE",
            hostIp = "192.168.49.22",
            port = 8993,
            videoEnabled = true,
            maxPacketBytes = BluetoothConstants.MIN_PAYLOAD_SIZE
        )
        var callOut: ReassembledPacket? = null
        for (f in callFrames) callOut = reassembler.onFrameReceived("AA:BB:CC:DD:EE:05", f)
        assertEquals(
            ReassembledPacket.CallSignal(
                callId = "call_1234",
                callerName = "Jordan",
                action = "INVITE",
                hostIp = "192.168.49.22",
                port = 8993,
                videoEnabled = true
            ),
            callOut
        )
    }
}
