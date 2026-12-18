package com.myintplus.handler

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.net.InetAddress
import java.net.UnknownHostException

class SpeedTestEngineTest {

    @Test
    fun `computeMedianLatencyMs discards first warmup sample and computes median`() {
        assertNull(SpeedTestEngine.computeMedianLatencyMs(emptyList()))
        assertEquals(42L, SpeedTestEngine.computeMedianLatencyMs(listOf(42L)))
        assertEquals(58L, SpeedTestEngine.computeMedianLatencyMs(listOf(280L, 62L, 48L, 54L, 70L)))
        assertEquals(50L, SpeedTestEngine.computeMedianLatencyMs(listOf(190L, 40L, 60L, 50L)))
    }

    @Test
    fun `computeMbps applies exact megabits per second formula`() {
        assertEquals(0.0, SpeedTestEngine.computeMbps(0L, 1_000_000_000L), 0.0001)
        assertEquals(0.0, SpeedTestEngine.computeMbps(1_000_000L, 0L), 0.0001)
        // 12,500,000 bytes in 2.0 seconds = 100,000,000 bits / 2s = 50.0 Mbps
        assertEquals(50.0, SpeedTestEngine.computeMbps(12_500_000L, 2_000_000_000L), 0.0001)
        // 6,075,000 bytes in 1.0 second = 48.6 Mbps
        assertEquals(48.6, SpeedTestEngine.computeMbps(6_075_000L, 1_000_000_000L), 0.0001)
    }

    @Test
    fun `Turkish number formatting outputs comma decimal and em dash when null`() {
        assertEquals("—", SpeedTestEngine.formatSpeedMbpsTr(null))
        assertEquals("48,6", SpeedTestEngine.formatSpeedMbpsTr(48.64))
        assertEquals("19,2", SpeedTestEngine.formatSpeedMbpsTr(19.2))
        assertEquals("0,0", SpeedTestEngine.formatSpeedMbpsTr(0.0))

        assertEquals("—", SpeedTestEngine.formatPingMsTr(null))
        assertEquals("54", SpeedTestEngine.formatPingMsTr(54L))
    }

    @Test
    fun `SpeedTestProgress isRunning reflects active measurement phases only`() {
        assertFalse(SpeedTestProgress(phase = SpeedTestPhase.IDLE).isRunning)
        assertTrue(SpeedTestProgress(phase = SpeedTestPhase.PING).isRunning)
        assertTrue(SpeedTestProgress(phase = SpeedTestPhase.DOWNLOAD).isRunning)
        assertTrue(SpeedTestProgress(phase = SpeedTestPhase.UPLOAD).isRunning)
        assertFalse(SpeedTestProgress(phase = SpeedTestPhase.COMPLETED).isRunning)
        val errorState = SpeedTestProgress(
            phase = SpeedTestPhase.ERROR,
            errorMessage = SpeedTestEngine.TIMEOUT_ERROR_MESSAGE,
        )
        assertFalse(errorState.isRunning)
        assertEquals(SpeedTestEngine.TIMEOUT_ERROR_MESSAGE, errorState.errorMessage)
    }

    @Test
    fun `resolveHostWithTimeout aborts stalled DNS lookups and returns prompt ones`() {
        val loopback = InetAddress.getByAddress(byteArrayOf(127, 0, 0, 1))
        val resolved = SpeedTestEngine.resolveHostWithTimeout(
            hostname = "fast.example.com",
            timeoutMs = 500L,
            lookup = { listOf(loopback) },
        )
        assertEquals(listOf(loopback), resolved)

        val startMs = System.currentTimeMillis()
        assertThrows(UnknownHostException::class.java) {
            SpeedTestEngine.resolveHostWithTimeout(
                hostname = "stalled.example.com",
                timeoutMs = 120L,
                lookup = {
                    Thread.sleep(600L)
                    listOf(loopback)
                },
            )
        }
        val elapsedMs = System.currentTimeMillis() - startMs
        assertTrue(elapsedMs < 500L, "DNS timeout should fail fast instead of hanging (took ${elapsedMs}ms)")
    }
}
