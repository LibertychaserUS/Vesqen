package io.github.sumirenokai.vesqen.playback

import android.content.Context
import android.content.Intent
import android.hardware.usb.UsbConfiguration
import android.hardware.usb.UsbConstants
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbDeviceConnection
import android.hardware.usb.UsbInterface
import android.hardware.usb.UsbManager
import android.os.Looper
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import io.github.sumirenokai.vesqen.R
import io.github.sumirenokai.vesqen.ui.dialogAddsGenericAdvice
import io.github.sumirenokai.vesqen.ui.failureInterruptsUser
import io.github.sumirenokai.vesqen.ui.screens.directUsbFailureSpec
import java.util.concurrent.TimeUnit
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadow.api.Shadow
import org.robolectric.shadows.ShadowUsbManager
import org.robolectric.util.ReflectionHelpers

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], shadows = [RecoveryConnectionShadow::class, RecoveryUsbManagerShadow::class])
@androidx.annotation.OptIn(UnstableApi::class)
class LegacyUsbRecoveryTest {
    private val context = RuntimeEnvironment.getApplication()
    private val manager = context.getSystemService(UsbManager::class.java)
    private val prefs = context.getSharedPreferences("direct_usb_takeover", Context.MODE_PRIVATE)
    private val route = AndroidDirectUsbRoute(context, PreferencesTakeoverMarkerStore(context),
        DirectUsbVolumeControl(), PreferencesDirectUsbVolumeMemory(context))

    @After fun close() = route.close()

    @Test fun `legacy marker recovers the unique function even when a multi configuration query times out`() {
        attach(ConfigSpec(1, 1), ConfigSpec(2, 5))
        assertRestored()
        assertTrue(RecoveryConnectionShadow.configurationReads > 0)
    }

    @Test fun `legacy marker on a single configuration DAC never waits for GET_CONFIGURATION`() {
        attach(ConfigSpec(2, 1))
        assertRestored()
        assertEquals(0, RecoveryConnectionShadow.configurationReads)
    }

    @Test fun `the saved feature unit identifies a unique function in the reported active configuration`() {
        attach(ConfigSpec(1, 1, unit = 9), ConfigSpec(2, 1))
        RecoveryConnectionShadow.activeValue = 2
        assertRestored()
    }

    @Test fun `a volume only marker matches the only function with master volume`() {
        attach(ConfigSpec(1, 1, unit = null), ConfigSpec(2, 1))
        assertTrue(prefs.edit().remove("volume_unit_id").remove("control_interface").commit())
        RecoveryConnectionShadow.activeValue = 2
        assertRestored()
    }

    @Test fun `a failed query never lets a repeated vendor interface number be reclaimed`() {
        attach(ConfigSpec(1, 1), ConfigSpec(2, 2, vendor = true))
        assertNotNull(recover().failure)
        assertTrue(RecoveryConnectionShadow.operations.isEmpty())
        assertTrue(prefs.contains("volume_before"))
    }

    @Test fun `a different unconfigured or unrecognized configuration response never uses the legacy fallback`() {
        attach(ConfigSpec(1, 1), ConfigSpec(2, 5))
        for (value in listOf(2, 0, 99)) {
            RecoveryConnectionShadow.activeValue = value
            assertNotNull(recover().failure)
            assertTrue(RecoveryConnectionShadow.operations.isEmpty())
            assertTrue(prefs.contains("volume_before"))
        }
    }

    @Test fun `the last configuration check before claims can revoke the legacy fallback`() {
        attach(ConfigSpec(1, 1), ConfigSpec(2, 5))
        RecoveryConnectionShadow.activeAfterFirstRead = 2
        assertEquals("direct_usb.recovery_reconnect", recover().code)
        assertEquals(2, RecoveryConnectionShadow.configurationReads)
        assertTrue(RecoveryConnectionShadow.operations.isEmpty())
        assertTrue(prefs.contains("volume_before"))
    }

    @Test fun `if the uniquely numbered function is inactive no setting is changed and the marker survives`() {
        attach(ConfigSpec(1, 1), ConfigSpec(2, 5))
        RecoveryConnectionShadow.claimable = setOf(5, 6)
        val result = recover()
        assertEquals("direct_usb.recovery_reconnect", result.code)
        assertEquals("interface 1 reclaimed", result.cleanup?.firstFailure?.name)
        assertEquals(listOf("claim 1", "claim 2"), RecoveryConnectionShadow.operations)
        assertTrue(prefs.contains("volume_before"))
    }

    @Test fun `a marker with a saved configuration still requires confirmation on a multi configuration DAC`() {
        attach(ConfigSpec(1, 1), ConfigSpec(2, 5))
        assertTrue(prefs.edit().putInt("configuration_value", 1).commit())
        assertEquals("direct_usb.recovery_reconnect", recover().code)
        assertTrue(RecoveryConnectionShadow.operations.isEmpty())
        assertTrue(prefs.contains("volume_before"))
    }

    @Test fun `a saved configuration that cannot be confirmed asks the user to reconnect`() {
        attach(ConfigSpec(1, 1), ConfigSpec(2, 5))
        assertTrue(prefs.edit().putInt("configuration_value", 1).commit())
        RecoveryConnectionShadow.activeValue = null
        val unread = recover().code
        RecoveryConnectionShadow.activeValue = 2
        val other = recover().code
        assertEquals("direct_usb.recovery_reconnect", unread)
        assertEquals("direct_usb.recovery_reconnect", other)
        assertTrue(RecoveryConnectionShadow.operations.isEmpty())
        assertTrue(prefs.contains("volume_before"))
    }

    @Test fun `a configuration change before claiming interfaces asks for reconnection`() {
        attach(ConfigSpec(1, 1), ConfigSpec(2, 5))
        assertTrue(prefs.edit().putInt("configuration_value", 1).commit())
        RecoveryConnectionShadow.activeValue = 1
        RecoveryConnectionShadow.activeAfterFirstRead = 2
        assertEquals("direct_usb.recovery_reconnect", recover().code)
        assertTrue(RecoveryConnectionShadow.operations.isEmpty())
        assertTrue(prefs.contains("volume_before"))
    }

    @Test fun `an unreadable descriptor set gives a legacy marker an actionable reconnect reason`() {
        attach(ConfigSpec(1, 1), ConfigSpec(2, 5))
        RecoveryConnectionShadow.reset(byteArrayOf())
        assertEquals("direct_usb.recovery_reconnect", recover().code)
        assertTrue(RecoveryConnectionShadow.operations.isEmpty())
        assertTrue(prefs.contains("volume_before"))
        assertEquals(1, RecoveryConnectionShadow.closes)
    }

    @Test fun `ambiguous legacy marker survives repeated attempts until unplug then system playback is available`() {
        val device = attach(ConfigSpec(1, 1), ConfigSpec(2, 1))
        val before = prefs.all
        val player = ExoPlayer.Builder(context).build()
        val repository = UsbOutputStateRepository()
        val coordinator = UsbOutputCoordinator(context, repository, directRoute = route)
        try {
            coordinator.attachPlayer(player)
            await { repository.snapshot().phase == UsbOutputPhase.FAILED }
            val startup = repository.snapshot()
            assertEquals("direct_usb.recovery_reconnect", startup.decisionCode)
            assertEquals(R.string.usb_failure_direct_recovery_reconnect, directUsbFailureSpec(startup, "DAC", ", ")?.id)
            assertFalse(startup.failureInterruptsUser())
            coordinator.requestMode(UsbOutputMode.SYSTEM)
            await { repository.snapshot().phase == UsbOutputPhase.FAILED && repository.snapshot().generation > startup.generation }
            assertTrue(repository.snapshot().failureInterruptsUser())
            assertFalse(repository.snapshot().dialogAddsGenericAdvice())
            assertTrue(route.recoveryPending)
            assertEquals(before, prefs.all)
            assertTrue(RecoveryConnectionShadow.operations.isEmpty())
            assertEquals(2, RecoveryConnectionShadow.closes)

            shadowOf(manager).removeUsbDevice(device)
            notifyDetached(device)
            await { prefs.all.isEmpty() }
            coordinator.requestMode(UsbOutputMode.SYSTEM)
            await { repository.snapshot().phase == UsbOutputPhase.SYSTEM }
            assertEquals("system_audio_route", repository.snapshot().decisionCode)
            assertFalse(route.recoveryPending)
        } finally {
            coordinator.close()
            player.release()
        }
    }

    @Test fun `a failed enumeration or an unrelated detach cannot retire a legacy marker`() {
        val device = attach(ConfigSpec(1, 1), ConfigSpec(2, 1))
        val before = prefs.all
        val other = Shadow.newInstanceOf(UsbDevice::class.java)
        ReflectionHelpers.setField(other, "mName", "/dev/bus/usb/002/017")
        val hid = Shadow.newInstanceOf(UsbInterface::class.java)
        ReflectionHelpers.setField(hid, "mClass", UsbConstants.USB_CLASS_HID)
        val configuration = Shadow.newInstanceOf(UsbConfiguration::class.java)
        ReflectionHelpers.setField(configuration, "mId", 1)
        ReflectionHelpers.setField(configuration, "mInterfaces", arrayOf(hid))
        ReflectionHelpers.setField(other, "mConfigurations", arrayOf(configuration))
        shadowOf(manager).addOrUpdateUsbDevice(other, true)
        shadowOf(manager).removeUsbDevice(other)
        notifyDetached(other)
        assertNotNull(recover().failure)
        assertTrue(route.recoveryPending)
        shadowOf(manager).removeUsbDevice(device)
        RecoveryUsbManagerShadow.enumerationUnavailable = true
        try {
            notifyDetached(device)
            assertEquals("direct_usb.usb_transfer_failed", recover().code)
            assertTrue(route.recoveryPending)
            assertEquals(before, prefs.all)
        } finally {
            RecoveryUsbManagerShadow.enumerationUnavailable = false
        }
        assertFalse(route.recoveryPending)
        assertTrue(prefs.all.isEmpty())
    }

    private fun notifyDetached(device: UsbDevice) {
        context.sendBroadcast(Intent(UsbManager.ACTION_USB_DEVICE_DETACHED).setPackage(context.packageName)
            .putExtra(UsbManager.EXTRA_DEVICE, device))
        shadowOf(Looper.getMainLooper()).idle()
    }

    private fun recover(): DirectUsbRecoveryResult {
        var result: DirectUsbRecoveryResult? = null
        route.recover { result = it }
        await { result != null }
        return checkNotNull(result)
    }

    private fun await(condition: () -> Boolean) {
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10)
        while (!condition() && System.nanoTime() < deadline) {
            shadowOf(Looper.getMainLooper()).idle()
            if (!condition()) Thread.sleep(2)
        }
        assertTrue("USB recovery did not reach its expected state", condition())
    }

    private fun assertRestored() {
        val result = recover()
        assertNull(result.toString(), result.failure)
        assertEquals(listOf("claim 1", "claim 2", "alt 2:0", "write 769", "read 769",
            "release 2", "release 1"), RecoveryConnectionShadow.operations)
        assertEquals(-2560, RecoveryConnectionShadow.level)
        assertEquals(1, RecoveryConnectionShadow.closes)
        assertTrue(prefs.all.isEmpty())
    }

    private data class ConfigSpec(val id: Int, val control: Int, val unit: Int? = 3, val vendor: Boolean = false)

    private fun attach(vararg specs: ConfigSpec): UsbDevice {
        val raw = mutableListOf(18, 1, 0x10, 1, 0, 0, 0, 64, 0x34, 0x12, 0x78, 0x56, 0, 1, 0, 0, 0, specs.size)
        val configurations = specs.map { spec ->
            val stream = spec.control + 1
            val interfaces = if (spec.vendor) listOf(spec.control to 0) else listOf(spec.control to 1, stream to 2)
            val body = mutableListOf<Int>()
            val androidInterfaces = interfaces.map { (number, subclass) ->
                val usbClass = if (spec.vendor) 0xff else 1
                body += listOf(9, 4, number, 0, 0, usbClass, subclass, 0, 0)
                if (subclass == 1) {
                    body += listOf(9, 0x24, 1, 0, 1, if (spec.unit == null) 9 else 17, 0, 1, stream)
                    spec.unit?.let { body += listOf(8, 0x24, 6, it, 1, 1, 2, 0) }
                }
                Shadow.newInstanceOf(UsbInterface::class.java).also {
                    ReflectionHelpers.setField(it, "mId", number)
                    ReflectionHelpers.setField(it, "mClass", usbClass)
                    ReflectionHelpers.setField(it, "mSubclass", subclass)
                }
            }.toTypedArray()
            raw += listOf(9, 2, body.size + 9, 0, interfaces.size, spec.id, 0, 0x80, 50)
            raw += body
            Shadow.newInstanceOf(UsbConfiguration::class.java).also {
                ReflectionHelpers.setField(it, "mId", spec.id)
                ReflectionHelpers.setField(it, "mInterfaces", androidInterfaces)
            }
        }.toTypedArray()
        RecoveryConnectionShadow.reset(raw.map(Int::toByte).toByteArray())
        val device = Shadow.newInstanceOf(UsbDevice::class.java)
        ReflectionHelpers.setField(device, "mName", "/dev/bus/usb/001/002")
        ReflectionHelpers.setField(device, "mVendorId", 0x1234)
        ReflectionHelpers.setField(device, "mProductId", 0x5678)
        ReflectionHelpers.setField(device, "mConfigurations", configurations)
        shadowOf(manager).addOrUpdateUsbDevice(device, true)
        // Written by the old release. Deliberately bypass the current serializer.
        assertTrue(prefs.edit().putInt("device_id", device.deviceId).putInt("vendor_id", device.vendorId)
            .putInt("product_id", device.productId).putInt("control_interface", 1)
            .putInt("volume_unit_id", 3).putInt("volume_before", -2560).commit())
        return device
    }
}

@Implements(UsbManager::class)
class RecoveryUsbManagerShadow : ShadowUsbManager() {
    @Implementation override fun getDeviceList(): HashMap<String, UsbDevice> {
        check(!enumerationUnavailable) { "USB service unavailable" }
        return super.getDeviceList()
    }

    companion object { var enumerationUnavailable = false }
}

@Implements(UsbDeviceConnection::class)
class RecoveryConnectionShadow {
    @Implementation fun getRawDescriptors(): ByteArray = descriptors
    @Implementation fun close() { closes++ }
    @Implementation fun claimInterface(intf: UsbInterface, force: Boolean): Boolean {
        operations += "claim ${intf.id}"
        return claimable?.contains(intf.id) != false
    }
    @Implementation fun setInterface(intf: UsbInterface) = operations.add("alt ${intf.id}:${intf.alternateSetting}")
    @Implementation fun releaseInterface(intf: UsbInterface) = operations.add("release ${intf.id}")

    @Implementation
    fun controlTransfer(type: Int, request: Int, value: Int, index: Int, bytes: ByteArray, size: Int, timeout: Int): Int {
        if (type == 0x80 && request == 8) {
            configurationReads++
            val active = (if (configurationReads > 1) activeAfterFirstRead ?: activeValue else activeValue) ?: return -1
            bytes[0] = active.toByte()
            return 1
        }
        check(value == 0x200 && size == 2)
        when (type to request) {
            0x21 to 1 -> {
                operations += "write $index"
                level = (bytes[1].toInt() shl 8) or (bytes[0].toInt() and 255)
            }
            0xa1 to 0x81 -> {
                operations += "read $index"
                bytes[0] = level.toByte()
                bytes[1] = (level shr 8).toByte()
            }
            else -> error("Unexpected transfer $type/$request")
        }
        return size
    }

    companion object {
        private lateinit var descriptors: ByteArray
        val operations = mutableListOf<String>()
        var activeValue: Int? = null
        var activeAfterFirstRead: Int? = null
        var claimable: Set<Int>? = null
        var configurationReads = 0
        var closes = 0
        var level = 0

        fun reset(raw: ByteArray) {
            descriptors = raw
            operations.clear()
            activeValue = null
            activeAfterFirstRead = null
            claimable = null
            configurationReads = 0
            closes = 0
            level = 0
        }
    }
}
