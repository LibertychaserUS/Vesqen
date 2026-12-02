package io.github.sumirenokai.vesqen.usb.session

import io.github.sumirenokai.vesqen.usb.control.UsbControlTransfer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class UsbLinkTest {
    @Test
    fun `GET_CONFIGURATION returns the unsigned configuration value`() {
        val control = UsbControlTransfer { requestType, request, value, index, buffer, length, _ ->
            assertEquals(listOf(0x80, 0x08, 0, 0, 1), listOf(requestType, request, value, index, length))
            buffer[0] = 0x87.toByte()
            1
        }
        assertEquals(0x87, control.readConfigurationValue())
    }

    @Test
    fun `GET_CONFIGURATION distinguishes an unconfigured device from a failed read`() {
        assertEquals(0, UsbControlTransfer { _, _, _, _, _, _, _ -> 1 }.readConfigurationValue())
        for (result in listOf(-1, 0)) {
            val control = UsbControlTransfer { _, _, _, _, _, _, _ -> result }
            assertNull(control.readConfigurationValue())
        }
    }
}
