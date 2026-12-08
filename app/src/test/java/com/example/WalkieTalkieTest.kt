package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.bluetooth.ReassembledPacket
import com.example.walkietalkie.WalkieTalkieManager
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class WalkieTalkieTest {

    @Test
    fun incomingPttSignalUpdatesSpeakerDpAndPreventsTalkClash() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val manager = WalkieTalkieManager(
            context = context,
            getLocalDisplayName = { "Alex" },
            getLocalAvatarPath = { "/tmp/alex_dp.jpg" },
            resolvePeerAvatarPath = { addr, _ ->
                if (addr == "AA:BB:CC:DD:EE:01") "/tmp/maya_dp.jpg" else null
            },
            getPeerIp = { null },
            sendBlePttSignal = { _, _, _, _, _ -> true },
            onAlertEvent = { _, _ -> }
        )

        try {
            manager.handleIncomingPttSignal(
                peerAddress = "AA:BB:CC:DD:EE:01",
                packet = ReassembledPacket.PttSignalPacket(
                    channelId = "grp_trail",
                    action = "START",
                    speakerName = "Maya",
                    tcpPort = 8991,
                    hostIp = "192.168.49.1"
                )
            )

            val speakingState = manager.uiState.value
            assertTrue(speakingState.isReceiving)
            assertTrue(speakingState.isSomeoneSpeaking)
            assertEquals("Maya", speakingState.activeSpeakerName)
            assertEquals("/tmp/maya_dp.jpg", speakingState.activeSpeakerDp)

            // Trying to transmit while Maya is speaking triggers talk-clash protection
            manager.startTransmitting()
            assertFalse(manager.uiState.value.isTransmitting)
            assertNotNull(manager.uiState.value.talkClashWarning)

            // When STOP arrives, floor clears and speaker state resets
            manager.handleIncomingPttSignal(
                peerAddress = "AA:BB:CC:DD:EE:01",
                packet = ReassembledPacket.PttSignalPacket(
                    channelId = "grp_trail",
                    action = "STOP",
                    speakerName = "Maya",
                    tcpPort = 8991,
                    hostIp = "192.168.49.1"
                )
            )
            delay(50)
            val cleared = manager.uiState.value
            assertFalse(cleared.isReceiving)
            assertFalse(cleared.isSomeoneSpeaking)
            assertNull(cleared.activeSpeakerName)
            assertNull(cleared.activeSpeakerDp)
        } finally {
            manager.shutdown()
        }
    }

    @Test
    fun audioControlTogglesUpdateUiState() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val manager = WalkieTalkieManager(
            context = context,
            getLocalDisplayName = { "Alex" },
            getPeerIp = { null },
            sendBlePttSignal = { _, _, _, _, _ -> true },
            onAlertEvent = { _, _ -> }
        )
        try {
            assertTrue(manager.uiState.value.speakerphoneOn)
            assertFalse(manager.uiState.value.isMuted)
            assertTrue(manager.uiState.value.rogerBeepEnabled)

            manager.toggleSpeakerphone()
            manager.toggleMute()
            manager.toggleRogerBeep()

            assertFalse(manager.uiState.value.speakerphoneOn)
            assertTrue(manager.uiState.value.isMuted)
            assertFalse(manager.uiState.value.rogerBeepEnabled)
        } finally {
            manager.shutdown()
        }
    }
}
