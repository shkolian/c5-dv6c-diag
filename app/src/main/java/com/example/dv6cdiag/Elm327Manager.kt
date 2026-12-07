package com.example.dv6cdiag

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothSocket
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.InputStream
import java.io.OutputStream
import java.util.UUID

class Elm327Manager {
    private var socket: BluetoothSocket? = null
    private var input: InputStream? = null
    private var output: OutputStream? = null
    private val commandMutex = Mutex()

    private val sppUuid: UUID = UUID.fromString("00001101-0000-1000-8000-00805F9B34FB")

    val isConnected: Boolean
        get() = socket?.isConnected == true

    @SuppressLint("MissingPermission")
    suspend fun connectAndInit(device: BluetoothDevice): Result<Unit> = withContext(Dispatchers.IO) {
        try {
            disconnect()
            val btSocket = device.createRfcommSocketToServiceRecord(sppUuid)
            btSocket.connect()
            socket = btSocket
            input = btSocket.inputStream
            output = btSocket.outputStream

            // Инициализация под Citroen C5 X7 (CAN2004, шина CAN IS 500 kbps, 11-bit)
            sendRawCommand("AT Z")
            sendRawCommand("AT E0")
            sendRawCommand("AT L0")
            sendRawCommand("AT S0")
            sendRawCommand("AT H0")
            sendRawCommand("AT CAF1")   // Автоформатирование ISO-TP включено
            sendRawCommand("AT SP 6")   // ISO 15765-4 CAN (11 bit ID, 500 kbaud)
            sendRawCommand("AT ST 32")  // Таймаут ожидания ответа ~200 мс (оптимально для CAN2004)
            sendRawCommand("AT AT 1")

            Result.success(Unit)
        } catch (e: Exception) {
            disconnect()
            Result.failure(e)
        }
    }

    suspend fun sendCommand(cmd: String): String = commandMutex.withLock {
        sendRawCommand(cmd)
    }

    private suspend fun sendRawCommand(cmd: String): String = withContext(Dispatchers.IO) {
        val outStream = output ?: throw IllegalStateException("Адаптер не подключен")
        val inStream = input ?: throw IllegalStateException("Адаптер не подключен")

        while (inStream.available() > 0) {
            inStream.read()
        }

        outStream.write("$cmd\r".toByteArray(Charsets.US_ASCII))
        outStream.flush()

        val response = StringBuilder()
        val startTime = System.currentTimeMillis()

        while (System.currentTimeMillis() - startTime < 3500) {
            if (inStream.available() > 0) {
                val ch = inStream.read().toChar()
                if (ch == '>') break
                response.append(ch)
            }
        }

        response.toString()
            .replace("\r", "")
            .replace("\n", "")
            .replace("SEARCHING...", "")
            .trim()
    }

    /**
     * Возврат к стандартному OBD-II для быстрого чтения базовых датчиков ДВС
     */
    suspend fun setStandardObdMode() {
        sendCommand("AT FCSM 0") // Возврат стандартного Flow Control
        sendCommand("AT SH 7DF")
        sendCommand("AT CRA")
    }

    /**
     * Переключение на любой заводской блок Citroen C5 X7 (CAN2004) с автовыбором сессии KWP / UDS
     */
    suspend fun selectC5Ecu(ecu: C5Can2004Ecu): String {
        sendCommand("AT SH ${ecu.txHeader}")
        sendCommand("AT CRA ${ecu.rxHeader}")
        // Настройка аппаратного Flow Control для приема многострочных ответов PSA (21xx / 22xxxx / 1902FF)
        sendCommand("AT FCSH ${ecu.txHeader}")
        sendCommand("AT FCSD 30000A") // BS=0, задержка STmin=10 мс (CAN2004 не любит 0 мс, может терять фреймы!)
        sendCommand("AT FCSM 1")

        // Открываем сессию в зависимости от типа блока CAN2004
        return if (ecu.protocol == DiagProtocol.KWP_CAN2004) {
            val kwpResp = sendCommand("10C0")
            // Если блок на переходном годе 2010 уже отвечает по UDS (вернул ошибку 7F 10), пробуем 10 03
            if (kwpResp.contains("7F10")) sendCommand("1003") else kwpResp
        } else {
            val udsResp = sendCommand("1003")
            if (udsResp.contains("7F10")) sendCommand("10C0") else udsResp
        }
    }

    fun disconnect() {
        try {
            input?.close()
            output?.close()
            socket?.close()
        } catch (_: Exception) {}
        socket = null
    }
}
