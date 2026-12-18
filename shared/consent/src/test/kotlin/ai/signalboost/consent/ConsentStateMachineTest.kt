package ai.signalboost.consent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ConsentStateMachineTest {

    @Test
    fun `crowd telemetry and cloud sync default OFF while local diagnostics default ON`() {
        val sm = ConsentStateMachine()
        assertTrue(sm.isGranted(ConsentPurpose.LOCAL_DIAGNOSTICS))
        assertFalse(sm.isGranted(ConsentPurpose.CROWD_TELEMETRY))
        assertFalse(sm.isGranted(ConsentPurpose.CLOUD_HISTORY_SYNC))
        assertFalse(sm.isGranted(ConsentPurpose.AI_EXTERNAL_EXPLANATION))
        assertFalse(sm.isGranted(ConsentPurpose.OPTIONAL_ANALYTICS))
    }

    @Test
    fun `granting and withdrawing consent records policy version and withdrawal timestamp`() {
        val sm = ConsentStateMachine()
        val granted = sm.update(ConsentPurpose.CROWD_TELEMETRY, true, "privacy-1.1.0", "2026-12-18T12:00:00Z")
        assertTrue(granted.granted)
        assertEquals("privacy-1.1.0", granted.policyVersion)

        val withdrawn = sm.update(ConsentPurpose.CROWD_TELEMETRY, false, "privacy-1.1.0", "2026-12-18T12:05:00Z")
        assertFalse(withdrawn.granted)
        assertNotNull(withdrawn.withdrawnAtIso)
        assertEquals("2026-12-18T12:05:00Z", withdrawn.withdrawnAtIso)
    }
}
