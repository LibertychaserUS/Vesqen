package io.github.sumirenokai.vesqen.premium

import io.github.sumirenokai.vesqen.BuildConfig
import io.github.sumirenokai.vesqen.VesqenApplication
import io.github.sumirenokai.vesqen.playback.OFFICIAL_USB_ACTIVE
import io.github.sumirenokai.vesqen.playback.UsbOutputMode
import io.github.sumirenokai.vesqen.playback.UsbOutputPhase
import io.github.sumirenokai.vesqen.playback.UsbOutputStatus
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.util.ReflectionHelpers

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = VesqenApplication::class)
class TrialOnActiveOutputTest {
    @Test fun `official strict output starts the trial only when active`() =
        assertTrialStartsOnActive(OFFICIAL_USB_ACTIVE)

    @Test fun `own strict output starts the trial only when active`() =
        assertTrialStartsOnActive("direct_usb.active")

    private fun assertTrialStartsOnActive(activeDecision: String) {
        val application = RuntimeEnvironment.getApplication() as VesqenApplication
        // These host tests exercise trial timing for a user with no activation code.
        ReflectionHelpers.setField(application, "activationCodes\$delegate", lazyOf(null))
        val repository = application.usbOutputStateRepository
        val premiumAccess = application.premiumAccess
        val applying = UsbOutputStatus(
            mode = UsbOutputMode.STRICT_BIT_PERFECT,
            phase = UsbOutputPhase.APPLYING,
            generation = 1,
            decisionCode = "strict_usb.configuring",
        )

        repository.publish(applying)
        assertEquals(
            if (BuildConfig.PREMIUM_ENFORCED) PremiumState.TrialNotStarted else PremiumState.NotCharging,
            premiumAccess.state.value,
        )

        repository.publish(applying.copy(phase = UsbOutputPhase.ACTIVE, generation = 2, decisionCode = activeDecision))
        val state = premiumAccess.state.value
        if (BuildConfig.PREMIUM_ENFORCED) {
            check(state is PremiumState.Trial) { "Expected an active trial, got $state" }
            assertEquals(PremiumAccess.TrialDays, state.daysLeft)
        } else {
            assertEquals(PremiumState.NotCharging, state)
        }
    }
}
