package net.vash.ft8cbdroid.usb

import android.content.Context
import android.hardware.usb.UsbManager
import com.hoho.android.usbserial.driver.UsbSerialPort
import com.hoho.android.usbserial.driver.UsbSerialProber
import java.io.IOException
import net.vash.ft8cbdroid.core.*
import net.vash.ft8cbdroid.core.profile.*

class AndroidSerialConnector(context: Context) : SerialConnector {
    private val manager = context.applicationContext.getSystemService(UsbManager::class.java)

    override fun open(config: UsbRadioConfig): SerialPort {
        val usb = manager ?: throw IOException("USB host unavailable")
        val device = usb.deviceList[config.path]?.takeIf {
            it.deviceId == config.deviceId && it.vendorId == config.vendorId && it.productId == config.productId
        } ?: throw IOException("Device replaced")
        if (!usb.hasPermission(device)) throw SecurityException()
        val port = UsbSerialProber.getDefaultProber().probeDevice(device)?.ports?.getOrNull(config.port)
            ?: throw IOException("Port unavailable")
        val connection = usb.openDevice(device) ?: throw IOException("Device busy")
        val handle = object : SerialPort {
            override fun read(buffer: ByteArray, timeoutMs: Int) = port.read(buffer, timeoutMs)
            override fun write(bytes: ByteArray, timeoutMs: Int) = port.write(bytes, timeoutMs)
            override fun close() {
                try {
                    if (port.isOpen) port.close()
                } finally {
                    connection.close()
                }
            }
        }
        try {
            port.open(connection)
            port.applySettings(config.settings)
            if (!usb.hasPermission(device)) throw SecurityException()
            return handle
        } catch (e: Exception) {
            runCatching { handle.close() }
            throw e
        }
    }
}

internal fun UsbSerialPort.applySettings(settings: SerialSettings) {
    val parity = when (settings.parity) {
        SerialParity.NONE -> UsbSerialPort.PARITY_NONE
        SerialParity.ODD -> UsbSerialPort.PARITY_ODD
        SerialParity.EVEN -> UsbSerialPort.PARITY_EVEN
    }
    val flow = when (settings.flow) {
        SerialFlow.NONE -> UsbSerialPort.FlowControl.NONE
        SerialFlow.RTS_CTS -> UsbSerialPort.FlowControl.RTS_CTS
        SerialFlow.XON_XOFF -> UsbSerialPort.FlowControl.XON_XOFF
    }
    setParameters(settings.baud, settings.dataBits, settings.stopBits, parity)
    if (flow !in supportedFlowControl) throw UnsupportedOperationException()
    flowControl = flow
}
