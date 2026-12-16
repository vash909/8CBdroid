package net.vash.ft8cbdroid.usb

import com.hoho.android.usbserial.driver.UsbSerialPort
import com.hoho.android.usbserial.driver.UsbSerialPort.FlowControl
import java.lang.reflect.Proxy
import java.util.EnumSet
import net.vash.ft8cbdroid.core.profile.*
import org.junit.Assert.*
import org.junit.Test

class SerialSettingsTest {
    private val calls = mutableListOf<List<Any?>>()
    private val supported = EnumSet.allOf(FlowControl::class.java)
    private val port = Proxy.newProxyInstance(UsbSerialPort::class.java.classLoader,
        arrayOf(UsbSerialPort::class.java)) { _, method, args ->
        when (method.name) {
            "getSupportedFlowControl" -> supported
            "setParameters", "setFlowControl" -> { calls.add(args!!.toList()); null }
            else -> error("Unexpected driver call: ${method.name}")
        }
    } as UsbSerialPort

    @Test fun passesExactParametersToDriverWithoutDataOrLineCommands() {
        for ((parity, code) in listOf(SerialParity.NONE to 0, SerialParity.ODD to 1, SerialParity.EVEN to 2)) {
            for (flow in SerialFlow.entries) {
                calls.clear()
                port.applySettings(SerialSettings(57600, 7, 2, parity, flow))
                assertEquals(listOf(listOf(57600, 7, 2, code), listOf(FlowControl.valueOf(flow.name))), calls)
            }
        }
    }

    @Test fun noSilentFallbackWhenDriverLacksSelectedFlowControl() {
        supported.remove(FlowControl.XON_XOFF)
        assertThrows(UnsupportedOperationException::class.java) {
            port.applySettings(SerialSettings(flow = SerialFlow.XON_XOFF))
        }
        assertFalse(calls.any { it.size == 1 })
    }
}
