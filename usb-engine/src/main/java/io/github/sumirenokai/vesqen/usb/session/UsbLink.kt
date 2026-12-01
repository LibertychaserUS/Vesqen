package io.github.sumirenokai.vesqen.usb.session

import android.hardware.usb.UsbConfiguration
import android.hardware.usb.UsbConstants
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbDeviceConnection
import android.hardware.usb.UsbInterface
import io.github.sumirenokai.vesqen.usb.control.UsbControlTransfer
import io.github.sumirenokai.vesqen.usb.descriptor.UsbAudioTopology

/** The opened device as a session uses it: [AndroidUsbLink] on a phone, a fake in tests. */
interface UsbLink {
    /** Lent to the native stream, so [close] must wait until the stream is destroyed. */
    val fileDescriptor: Int
    val permissionGranted: Boolean get() = true
    val connected: Boolean get() = true
    val configurationValue: Int? get() = null
    val control: UsbControlTransfer

    fun isConfigurationActive(): Boolean = true

    /** Claims the interface's alternate setting 0, taking it from the kernel driver. */
    fun claim(interfaceNumber: Int): Boolean

    /** Gives the interface back. Android then asks the kernel to bind its driver again. */
    fun release(interfaceNumber: Int): Boolean

    fun selectAlternate(interfaceNumber: Int, alternateSetting: Int): Boolean

    fun close()
}

class AndroidUsbLink(
    private val device: UsbDevice,
    private val connection: UsbDeviceConnection,
    private val configuration: UsbConfiguration,
    private val permission: () -> Boolean = { true },
    private val connectionPresent: () -> Boolean = { true },
    private val legacyRecoveryFallback: UsbConfiguration? = null,
) : UsbLink {
    override val permissionGranted: Boolean get() = permission()
    override val connected: Boolean get() = connectionPresent()
    override val fileDescriptor: Int get() = connection.fileDescriptor
    override val configurationValue: Int get() = configuration.id

    override val control = UsbControlTransfer { requestType, request, value, index, buffer, length, timeoutMs ->
        connection.controlTransfer(requestType, request, value, index, buffer, length, timeoutMs)
    }

    override fun isConfigurationActive(): Boolean =
        device.activeUsbConfiguration(connection, legacyRecoveryFallback)?.id == configurationValue

    override fun claim(interfaceNumber: Int): Boolean =
        interfaceWith(interfaceNumber, alternate = 0)?.let { connection.claimInterface(it, true) } ?: false

    override fun release(interfaceNumber: Int): Boolean =
        interfaceWith(interfaceNumber, alternate = 0)?.let(connection::releaseInterface) ?: false

    override fun selectAlternate(interfaceNumber: Int, alternateSetting: Int): Boolean =
        interfaceWith(interfaceNumber, alternateSetting)?.let(connection::setInterface) ?: false

    override fun close() = connection.close()

    private fun interfaceWith(number: Int, alternate: Int): UsbInterface? =
        configuration.interfaceWith(number, alternate)
}

/** The single-configuration path has no ambiguous interface numbers and needs no extra transfer. */
fun UsbDevice.activeUsbConfiguration(
    connection: UsbDeviceConnection,
    legacyRecoveryFallback: UsbConfiguration? = null,
): UsbConfiguration? {
    if (configurationCount == 0) return null
    if (configurationCount == 1) return getConfiguration(0)
    val control = UsbControlTransfer(connection::controlTransfer)
    val active = control.readConfigurationValue() ?: return legacyRecoveryFallback
    if (active == 0) return null
    return (0 until configurationCount).map(::getConfiguration).singleOrNull { it.id == active }
}

/** A failed query gives us no configuration identity. Claims and UAC requests address interface numbers on
 * the current configuration, so every number recovery would touch must belong exclusively to the saved function. */
fun UsbDevice.legacyRecoveryFallback(topology: UsbAudioTopology, marker: TakeoverMarker): UsbConfiguration? {
    if (configurationCount < 2 || marker.configurationValue != null) return null
    val configurations = (0 until configurationCount).map(::getConfiguration)
    if (configurations.map { it.id }.sorted() != topology.configurations.map { it.value }.sorted()) return null
    val parsed = topology.configurations.singleOrNull { it.functions.any(marker::matchesAudioFunction) } ?: return null
    val function = parsed.functions.singleOrNull(marker::matchesAudioFunction) ?: return null
    val candidate = configurations.singleOrNull { it.id == parsed.value } ?: return null
    val numbers = function.streamingInterfaces.map { it.interfaceNumber }.toSet() + function.controlInterface
    if (numbers.any { candidate.interfaceWith(it, 0) == null }) return null
    for (other in configurations) {
        if (other !== candidate && (0 until other.interfaceCount).any { other.getInterface(it).id in numbers }) return null
    }
    return candidate
}

fun UsbConfiguration.interfaceWith(number: Int, alternate: Int): UsbInterface? =
    (0 until interfaceCount).map(::getInterface).firstOrNull { it.id == number && it.alternateSetting == alternate }

internal fun UsbControlTransfer.readConfigurationValue(): Int? {
    val value = ByteArray(1)
    val count = transfer(UsbConstants.USB_DIR_IN or UsbConstants.USB_TYPE_STANDARD, GET_CONFIGURATION, 0, 0, value, 1, CONFIGURATION_TIMEOUT_MS)
    // Zero is an explicit "unconfigured" response, distinct from a transfer timeout.
    return if (count == value.size) value[0].toInt() and 0xff else null
}

private const val GET_CONFIGURATION = 0x08
private const val CONFIGURATION_TIMEOUT_MS = 500
