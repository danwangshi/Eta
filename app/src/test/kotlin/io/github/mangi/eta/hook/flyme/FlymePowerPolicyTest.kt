package io.github.mangi.eta.hook.flyme

import io.github.mangi.eta.config.PowerAssistantTarget
import io.github.mangi.eta.core.ModuleConfig
import io.github.mangi.eta.hook.system.assistantBindingFor
import io.github.mangi.eta.hook.system.rewriteManagedAssistantSettingIfOverwritten
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FlymePowerPolicyTest {
    @Test
    fun `only power_long_press entrance is treated as power key assistant`() {
        assertTrue(FlymePowerPolicy.isPowerAssistantEntrance("power_long_press"))
        assertFalse(FlymePowerPolicy.isPowerAssistantEntrance("home_long_press"))
        assertFalse(FlymePowerPolicy.isPowerAssistantEntrance("headset_long_press"))
        assertFalse(FlymePowerPolicy.isPowerAssistantEntrance("power_long_press_global_actions"))
        assertFalse(FlymePowerPolicy.isPowerAssistantEntrance(null))
    }

    @Test
    fun `dispatch gate suppresses only within dedup window`() {
        val gate = FlymePowerDispatchGate(dedupWindowMs = 1_000L)
        assertFalse(gate.shouldSuppressDuplicate(5_000L))
        gate.markLaunched(5_000L)
        assertTrue(gate.shouldSuppressDuplicate(5_500L))
        assertFalse(gate.shouldSuppressDuplicate(6_001L))
        gate.reset()
        assertFalse(gate.shouldSuppressDuplicate(5_100L))
    }

    @Test
    fun `assistant guard also protects against aicy overwrite when auto config enabled`() {
        val etaShort = requireNotNull(assistantBindingFor(PowerAssistantTarget.ETA)).shortComponentName
        assertEquals(
            etaShort,
            rewriteManagedAssistantSettingIfOverwritten(
                autoConfigEnabled = true,
                target = PowerAssistantTarget.ETA,
                key = ModuleConfig.SECURE_VOICE_INTERACTION_SERVICE,
                value = "com.meizu.voiceassistant/com.meizu.voiceassistant.interaction.AicyInteractionService",
            ),
        )
        assertNull(
            rewriteManagedAssistantSettingIfOverwritten(
                autoConfigEnabled = false,
                target = PowerAssistantTarget.ETA,
                key = ModuleConfig.SECURE_VOICE_INTERACTION_SERVICE,
                value = "com.meizu.voiceassistant/.AicyService",
            ),
        )
    }
}
