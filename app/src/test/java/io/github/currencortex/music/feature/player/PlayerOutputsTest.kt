package io.github.currencortex.music.feature.player

import io.github.currencortex.music.data.settings.AudioOutputMode
import org.junit.Assert.*
import org.junit.Test

class PlayerOutputsTest {
    private val speaker = PlayerOutput(2, "s", "扬声器", OutputKind.SPEAKER, "", false)
    private val buds = PlayerOutput(8, "b", "Buds", OutputKind.HEADPHONES, "")
    private val devices = listOf(speaker, buds)
    private val outputs = PlayerOutputs(devices, speaker, "", null, true)

    @Test fun measuredWinsOverPreferenceAndConnectedDevices() {
        assertEquals(speaker, currentOutput(devices, 2, 8, "b"))
        assertEquals(buds, currentOutput(devices, null, 8, ""))
        assertEquals(speaker, currentOutput(listOf(speaker), 8, 8, "b"))
        assertNull(currentOutput(devices, null, null, ""))
    }

    @Test fun pausedPlaybackPrefersConnectedSelectionOverSystemPolicy() {
        assertEquals(speaker, currentOutput(devices, null, 8, "s"))
        assertEquals(buds, currentOutput(devices, null, 2, "b"))
        assertEquals(buds, currentOutput(devices, null, 8, "disconnected"))
        assertEquals(buds, currentOutput(devices, 8, 2, "s"))
    }

    @Test fun oboeUsesActualBackendAndGuardsAndroidEightBeforeFirstReport() {
        val oboe = AudioOutputMode.OBOE
        assertNotNull(outputRestriction(oboe, null, 26))
        assertNotNull(outputRestriction(oboe, "OpenSL ES", 26))
        assertNotNull(outputRestriction(oboe, "OpenSL ES", 34))
        assertNull(outputRestriction(oboe, "AudioTrack", 26))
        assertNull(outputRestriction(oboe, "AAudio", 34))
        assertNull(outputRestriction(AudioOutputMode.AUDIO_TRACK, "OpenSL ES", 26))
        assertNotNull(outputRestriction(AudioOutputMode.BIT_PERFECT, null, 34))
    }

    @Test fun noticeOnlyOnFirstVisitAndNewConnections() {
        assertEquals(speaker, connectedNotice(null, outputs))
        assertNull(connectedNotice(setOf(8), outputs))
        assertNull(connectedNotice(setOf(8), outputs.copy(devices = listOf(speaker))))
        assertEquals(buds, connectedNotice(emptySet(), outputs))
        assertNull(connectedNotice(setOf(8), outputs.copy(current = buds)))
    }

    @Test fun ambiguousBluetoothNamesStayGeneric() {
        assertEquals(OutputKind.HEADPHONES, bluetoothKind("AirPods Pro"))
        assertEquals(OutputKind.BOX, bluetoothKind("小米蓝牙音箱"))
        assertEquals(OutputKind.BLUETOOTH, bluetoothKind("客厅"))
    }

    @Test fun routeSwitchDoesNotRequireANewConnection() {
        assertEquals(buds, routeNotice(setOf(8), 2, outputs.copy(current = buds)))
        assertEquals(speaker, routeNotice(setOf(8), 8, outputs))
        assertNull(routeNotice(setOf(8), 2, outputs.copy(preferred = "b")))
        assertNull(routeNotice(setOf(8), 8, outputs.copy(measured = false)))
        assertEquals(buds, routeNotice(setOf(8), 2, outputs.copy(current = buds, preferred = "b", measured = false)))
        assertNull(routeNotice(setOf(8), 8, outputs.copy(current = buds)))
    }

    @Test fun distinguishHeadphonesSpeakersAndAmbiguousBrands() {
        assertEquals(OutputKind.HEADPHONES, bluetoothKind("Bose QuietComfort Ultra"))
        assertEquals(OutputKind.HEADPHONES, bluetoothKind("Sony WF‑1000XM5"))
        assertEquals(OutputKind.HEADPHONES, bluetoothKind("OpenFit Air"))
        assertEquals(OutputKind.BOX, bluetoothKind("JBL Go 4"))
        assertEquals(OutputKind.BOX, bluetoothKind("Beats Pill"))
        assertEquals(OutputKind.BLUETOOTH, bluetoothKind("Bose"))
        assertEquals(OutputKind.BLUETOOTH, bluetoothKind("Boomerang"))
    }

    @Test fun sessionSuppressesReopenAndPauseButAllowsReturnToSpeaker() {
        val history = OutputNoticeHistory()
        val ports = setOf(8)
        assertEquals(speaker, history.update(ports, outputs))
        assertNull(history.update(ports, outputs))
        assertEquals(buds, history.update(ports, outputs.copy(current = buds)))
        assertNull(history.update(ports, outputs.copy(measured = false)))
        assertNull(history.update(ports, outputs.copy(current = buds)))
        assertEquals(speaker, history.update(emptySet(), outputs.copy(devices = listOf(speaker))))
    }
}
