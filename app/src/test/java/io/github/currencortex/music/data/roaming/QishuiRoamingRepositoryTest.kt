package io.github.currencortex.music.data.roaming

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class QishuiRoamingRepositoryTest {
    @Test
    fun `explore maps to the fresh provider preference`() {
        assertEquals("familiar", qishuiRoamingPreference("FAMILIAR"))
        assertEquals("fresh", qishuiRoamingPreference("EXPLORE"))
        assertNull(qishuiRoamingPreference("DEFAULT"))
    }
}
