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
    private val commandMutex = Mutex() // Защита от одновременной отправки команд

    // Стандартный UUID последовательного порта (SPP) для всех Bluetooth ELM327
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

            // Инициализация ELM327 под шину CAN PSA (ISO 15765-4 CAN 11 bit ID, 500 kbaud)
            sendRawCommand("AT Z")      // Полный сброс адаптера
            sendRawCommand("AT E0")     // Отключить эхо
            sendRawCommand("AT L0")     // Отключить переносы строк
            sendRawCommand("AT S0")     // Отключить пробелы в ответах (упрощает парсинг HEX)
            sendRawCommand("AT H0")     // Скрыть заголовки по умолчанию
            sendRawCommand("AT SP 6")   // Протокол №6: CAN 11bit 500kb (штатный для DV6C)
            sendRawCommand("AT AT 1")   // Адаптивный тайминг

            Result.success(Unit)
        } catch (e: Exception) {
            disconnect()
            Result.failure(e)
        }
    }

    /**
     * Отправка любой команды в ELM327 и чтение ответа до символа готовности '>'
     */
    suspend fun sendCommand(cmd: String): String = commandMutex.withLock {
        sendRawCommand(cmd)
    }

    private suspend fun sendRawCommand(cmd: String): String = withContext(Dispatchers.IO) {
        val outStream = output ?: throw IllegalStateException("Адаптер не подключен")
        val inStream = input ?: throw IllegalStateException("Адаптер не подключен")

        // Очищаем входной буфер перед запросом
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
     * Переключение в стандартный режим OBD-II (функциональная адресация 7DF)
     */
    suspend fun setStandardObdMode() {
        sendCommand("AT SH 7DF")
        sendCommand("AT CRA") // Сброс жесткого фильтра приема
    }

    /**
     * Переключение в заводской режим PSA UDS для ЭБУ двигателя SID807 (DV6C)
     * Запрос на 6A8, ответ от ЭБУ двигателя на 688
     */
    suspend fun setPsaEcuUdsMode() {
        sendCommand("AT SH 6A8")
        sendCommand("AT CRA 688")
        sendCommand("AT FCSH 6A8")
        sendCommand("AT FCSD 300000") // Настройка Flow Control для длинных UDS-пакетов (ISO-TP)
        sendCommand("AT FCSM 1")
        sendCommand("1003")           // Открытие расширенной диагностической сессии UDS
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
