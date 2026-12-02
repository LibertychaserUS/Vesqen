package io.github.sumirenokai.vesqen.playback

import android.app.PendingIntent
import android.content.Intent
import android.hardware.usb.UsbConstants
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import android.os.Looper
import androidx.media3.common.util.UnstableApi
import org.junit.After
import org.junit.Assert.assertEquals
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
@Config(sdk = [35], shadows = [PermissionRequestUsbManagerShadow::class])
@androidx.annotation.OptIn(UnstableApi::class)
class DirectUsbPermissionDeliveryTest {
    private val context = RuntimeEnvironment.getApplication()
    private val manager = Shadow.extract<PermissionRequestUsbManagerShadow>(context.getSystemService(UsbManager::class.java))
    private val route = AndroidDirectUsbRoute(context, PreferencesTakeoverMarkerStore(context),
        DirectUsbVolumeControl(), PreferencesDirectUsbVolumeMemory(context))

    @After fun close() = route.close()

    @Test fun `a stale denial cannot consume a later permission request for the same device`() {
        verifyStaleDenial(switchDevice = false)
    }

    @Test fun `a stale denial cannot consume a later permission request for a different device`() {
        verifyStaleDenial(switchDevice = true)
    }

    @Test fun `a reply without EXTRA_DEVICE still settles the current request`() {
        attach("/dev/bus/usb/001/002", 1)
        val replies = mutableListOf<Boolean>()
        route.requestPermission(forRecovery = false) { replies += it }
        val (_, target) = manager.requests.single()
        target.send(context, 0, Intent().putExtra(UsbManager.EXTRA_PERMISSION_GRANTED, false))
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(listOf(false), replies)
    }

    @Test fun `a granted reply for a different DAC ends the request as denied`() {
        attach("/dev/bus/usb/001/002", 1)
        val replies = mutableListOf<Boolean>()
        route.requestPermission(forRecovery = false) { replies += it }
        val (_, target) = manager.requests.single()
        val different = attach("/dev/bus/usb/001/003", 2)

        deliver(different to target, granted = true)
        assertEquals(listOf(false), replies)
    }

    private fun verifyStaleDenial(switchDevice: Boolean) {
        val first = attach("/dev/bus/usb/001/002", 1)
        route.requestPermission(forRecovery = false) {}
        route.release()
        val current = if (switchDevice) {
            manager.removeUsbDevice(first)
            attach("/dev/bus/usb/001/003", 2)
        } else first
        val replies = mutableListOf<Boolean>()
        route.requestPermission(forRecovery = false) { replies += it }
        assertEquals(listOf(first, current), manager.requests.map { it.first })

        val (oldRequest, currentRequest) = manager.requests
        try {
            deliver(oldRequest, granted = false)
        } catch (_: PendingIntent.CanceledException) {
            // Android may discard a request that the route explicitly canceled.
        }
        assertEquals("An obsolete denial reached the new request", emptyList<Boolean>(), replies)
        deliver(currentRequest, granted = true)
        assertEquals(listOf(true), replies)
    }

    private fun attach(name: String, productId: Int): UsbDevice =
        Shadow.newInstanceOf(UsbDevice::class.java).also { device ->
            ReflectionHelpers.setField(device, "mName", name)
            ReflectionHelpers.setField(device, "mClass", UsbConstants.USB_CLASS_AUDIO)
            ReflectionHelpers.setField(device, "mProductId", productId)
            manager.addOrUpdateUsbDevice(device, false)
        }

    private fun deliver(request: Pair<UsbDevice, PendingIntent>, granted: Boolean) {
        val (device, target) = request
        target.send(context, 0, Intent()
            .putExtra(UsbManager.EXTRA_DEVICE, device)
            .putExtra(UsbManager.EXTRA_PERMISSION_GRANTED, granted))
        shadowOf(Looper.getMainLooper()).idle()
    }
}

@Implements(UsbManager::class)
class PermissionRequestUsbManagerShadow : ShadowUsbManager() {
    val requests = mutableListOf<Pair<UsbDevice, PendingIntent>>()

    @Implementation
    fun requestPermission(device: UsbDevice, target: PendingIntent) {
        requests += device to target
    }
}
