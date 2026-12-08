package com.example

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.bluetooth.ReassembledPacket
import com.example.data.db.BlueChatDatabase
import com.example.data.entity.SosAlertEntity
import com.example.data.entity.TransferDirection
import com.example.data.entity.TransferState
import com.example.data.repository.ChatRepository
import com.example.mesh.MeshRelayManager
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class MeshRelayTest {

    private lateinit var db: BlueChatDatabase
    private lateinit var repository: ChatRepository

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(context, BlueChatDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        repository = ChatRepository(
            peerDao = db.peerDao(),
            messageDao = db.messageDao(),
            groupDao = db.groupDao(),
            featureDao = db.featureDao()
        )
    }

    @After
    fun tearDown() {
        db.close()
    }

    @Test
    fun meshSeenCacheIsBoundedAndSuppressesDuplicates() {
        val manager = MeshRelayManager(
            repository = repository,
            getLocalDisplayName = { "NodeA" },
            sendBleMeshRelay = { _, _, _, _, _, _, _ -> true },
            sendBleSosAlert = { _, _, _, _, _, _ -> true },
            onAlertEvent = { _, _, _ -> }
        )

        repeat(600) { idx ->
            assertTrue(manager.markSeenIfNew("pkt_$idx"))
        }
        assertEquals(MeshRelayManager.MAX_SEEN_IDS, manager.seenCacheSize())
        assertFalse(manager.markSeenIfNew("pkt_599"))
        assertTrue(manager.markSeenIfNew("pkt_0")) // evicted after LRU overflow
    }

    @Test
    fun meshRelayForwardsBelowMaxHopsAndStopsAtMaxHops() = runBlocking {
        val relayedHops = mutableListOf<Int>()
        val alerts = mutableListOf<String>()
        val firstRelayDone = kotlinx.coroutines.CompletableDeferred<Unit>()
        val manager = MeshRelayManager(
            repository = repository,
            getLocalDisplayName = { "NodeB" },
            sendBleMeshRelay = { _, _, _, _, hop, _, _ ->
                relayedHops.add(hop)
                firstRelayDone.complete(Unit)
                true
            },
            sendBleSosAlert = { _, _, _, _, _, _ -> true },
            onAlertEvent = { title, _, _ -> alerts.add(title) }
        )

        // Hop 2 of 4 should deliver locally (BROADCAST) and relay as hop 3
        manager.handleIncomingMeshRelay(
            peerAddress = "11:22:33:44:55:66",
            packet = ReassembledPacket.MeshRelayPacket(
                packetId = "pkt_hop2",
                originAddress = "AA:BB:CC:DD:EE:01",
                originName = "Alice",
                targetAddress = "BROADCAST",
                hopCount = 2,
                maxHops = 4,
                body = "Trail clear"
            )
        )
        kotlinx.coroutines.withTimeout(3000L) {
            firstRelayDone.await()
        }
        assertEquals(listOf(3), relayedHops)
        assertEquals(1, alerts.size)

        // Duplicate pkt_hop2 must be suppressed
        manager.handleIncomingMeshRelay(
            peerAddress = "11:22:33:44:55:66",
            packet = ReassembledPacket.MeshRelayPacket(
                packetId = "pkt_hop2",
                originAddress = "AA:BB:CC:DD:EE:01",
                originName = "Alice",
                targetAddress = "BROADCAST",
                hopCount = 2,
                maxHops = 4,
                body = "Trail clear"
            )
        )
        delay(200)
        assertEquals(listOf(3), relayedHops)

        // Hop 4 of 4 must NOT relay beyond TTL
        manager.handleIncomingMeshRelay(
            peerAddress = "11:22:33:44:55:66",
            packet = ReassembledPacket.MeshRelayPacket(
                packetId = "pkt_max",
                originAddress = "AA:BB:CC:DD:EE:02",
                originName = "Bob",
                targetAddress = "RemoteNode",
                hopCount = 4,
                maxHops = 4,
                body = "End of hops"
            )
        )
        delay(250)
        assertEquals(listOf(3), relayedHops)
    }

    @Test
    fun roomPersistsSosAlertsTransferHistoryAndDrafts() = runBlocking {
        repository.saveSosAlert(
            SosAlertEntity(
                alertId = "sos_1",
                originAddress = "11:22:33:44:55:00",
                originName = "Chris",
                note = "Lost signal on South Ridge",
                hopCount = 2,
                isAcknowledged = false,
                isSentByMe = false
            )
        )
        assertEquals(1, repository.sosAlerts.first().size)
        assertFalse(repository.sosAlerts.first().first().isAcknowledged)

        repository.acknowledgeSos("sos_1")
        assertTrue(repository.sosAlerts.first().first().isAcknowledged)

        repository.logTransferHistory(
            peerAddress = "AA:11:22:33:44:55",
            peerName = "Dana",
            fileName = "map.pdf",
            fileSizeBytes = 204800L,
            mimeType = "application/pdf",
            localUri = "content://downloads/map.pdf",
            direction = TransferDirection.RECEIVED,
            status = TransferState.COMPLETED,
            speedMbps = 4.2f
        )
        val history = repository.transferHistory.first()
        assertEquals(1, history.size)
        assertEquals("map.pdf", history.first().fileName)

        repository.saveDraft("chat_AA:11:22:33:44:55", "See you at dusk")
        assertEquals("See you at dusk", repository.observeDraft("chat_AA:11:22:33:44:55").first())
        repository.saveDraft("chat_AA:11:22:33:44:55", "")
        assertEquals("", repository.observeDraft("chat_AA:11:22:33:44:55").first())
    }
}
