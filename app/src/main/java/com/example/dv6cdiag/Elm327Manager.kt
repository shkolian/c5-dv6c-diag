package com.example.dv6cdiag

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothSocket
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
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
    suspend fun connectAndInit(device: BluetoothDevice): Result<String> = withContext(Dispatchers.IO) {
        try {
            disconnect()
            val btSocket = device.createRfcommSocketToServiceRecord(sppUuid)
            btSocket.connect()
            socket = btSocket
            input = btSocket.inputStream
            output = btSocket.outputStream

            // Полный сброс PIC18F25K80 требует паузы ~900 мс, иначе AT E0 теряется!
            val chipVersion = sendRawCommand("AT Z", timeoutMs = 2500)
            delay(900)

            sendRawCommand("AT E0")     // Выключить эхо
            sendRawCommand("AT L0")     // Выключить переводы строк
            sendRawCommand("AT S0")     // Без пробелов
            sendRawCommand("AT H0")     // Скрыть CAN заголовки (чистый ISO-TP payload)
            sendRawCommand("AT AL")     // Разрешить длинные сообщения (>7 байт)
            sendRawCommand("AT SP 6")   // ISO 15765-4 CAN (11 bit ID, 500 kbaud) — шина CAN IS
            sendRawCommand("AT CAF1")   // Автоформатирование PCI байтов ISO-TP
            sendRawCommand("AT CFC1")   // ОБЯЗАТЕЛЬНО: включить аппаратный CAN Flow Control!
            sendRawCommand("AT ST 64")  // Таймаут ожидания ответа ~400 мс (блоки КПП/ESP отвечают медленнее ДВС)
            sendRawCommand("AT AT 1")   // Адаптивный тайминг

            Result.success(chipVersion.ifBlank { "ELM327 PIC18F25K80" })
        } catch (e: Exception) {
            disconnect()
            Result.failure(e)
        }
    }

    suspend fun sendCommand(cmd: String, timeoutMs: Long = 3000): String = commandMutex.withLock {
        sendRawCommand(cmd, timeoutMs)
    }

    private suspend fun sendRawCommand(cmd: String, timeoutMs: Long = 3000): String = withContext(Dispatchers.IO) {
        val outStream = output ?: throw IllegalStateException("Адаптер не подключен")
        val inStream = input ?: throw IllegalStateException("Адаптер не подключен")

        // Очистка входного буфера перед новым запросом
        while (inStream.available() > 0) {
            inStream.read()
        }

        outStream.write("$cmd\r".toByteArray(Charsets.US_ASCII))
        outStream.flush()

        val response = StringBuilder()
        val startTime = System.currentTimeMillis()

        while (System.currentTimeMillis() - startTime < timeoutMs) {
            val avail = inStream.available()
            if (avail > 0) {
                val ch = inStream.read().toChar()
                if (ch == '>') break
                response.append(ch)
            } else {
                delay(5) // Не грузим CPU и даём Bluetooth-стеку собрать пакеты
            }
        }

        // Сохраняем разделение строк через пробел, убирая служебный мусор ELM327
        response.toString()
            .replace("\r", " ")
            .replace("\n", " ")
            .replace("SEARCHING...", "")
            .replace(Regex("\\s+"), " ")
            .trim()
    }

    /**
     * Возврат к стандартному OBD-II только для вкладки живых датчиков ДВС
     */
    suspend fun setStandardObdMode() = commandMutex.withLock {
        sendRawCommand("AT FCSM 0")
        sendRawCommand("AT CRA")     // Сброс фильтра приема (AT AR)
        sendRawCommand("AT SH 7DF")
    }

    /**
     * Настройка CAN-пары PSA (TX -> RX) и открытие диагностической сессии под конкретный блок C5 X7
     */
    suspend fun selectC5Ecu(ecu: C5Can2004Ecu): String = commandMutex.withLock {
        // 1. Сначала сбрасываем старый фильтр и режим Flow Control
        sendRawCommand("AT FCSM 0")
        sendRawCommand("AT CRA")

        // 2. Задаем целевой блок PSA (например 6A9 -> 689 для робота CFC300P)
        sendRawCommand("AT SH ${ecu.txHeader}")
        sendRawCommand("AT CRA ${ecu.rxHeader}")

        // 3. Настраиваем Flow Control для мультифреймовых ответов (2180, 17FF00, 1902FF)
        sendRawCommand("AT CFC1")
        sendRawCommand("AT FCSH ${ecu.txHeader}")
        sendRawCommand("AT FCSD 30000A") // ContinueToSend, BS=0, STmin=10ms
        sendRawCommand("AT FCSM 1")

        // 4. Каскадное открытие сессии (KWP 10C0 -> KWP 81 -> UDS 1003)
        openPsaSessionRaw(ecu.protocol)
    }

    private suspend fun openPsaSessionRaw(preferred: DiagProtocol): String {
        val attempts = if (preferred == DiagProtocol.KWP_CAN2004) {
            listOf("10C0", "81", "1081", "1003")
        } else {
            listOf("1003", "1001", "10C0", "81")
        }

        var lastResp = "NO DATA"
        for (cmd in attempts) {
            val resp = sendRawCommand(cmd, timeoutMs = 1500)
            lastResp = "$cmd -> $resp"
            val clean = resp.replace(" ", "").uppercase()

            // Положительные ответы старта сессии: 50.. (для 10xx) или C1.. (для 81)
            if (clean.startsWith("50") || clean.contains("50C0") || clean.contains("5003") ||
                clean.contains("5001") || clean.startsWith("C1")
            ) {
                return "OK ($cmd: $resp)"
            }

            // Если блок ответил 7F 10 78 (ResponsePending) — он живой!
            if (clean.contains("7F1078")) {
                delay(300)
                return "OK ($cmd: $resp)"
            }
        }
        return "Нет подтверждения сессии ($lastResp)"
    }

    /**
     * Быстрый скан всех блоков C5 X7 на шине CAN IS (пины 6-14)
     */
    suspend fun scanAvailableCanIsEcus(): List<Pair<C5Can2004Ecu, String>> {
        val results = mutableListOf<Pair<C5Can2004Ecu, String>>()
        for (ecu in C5Can2004Ecu.entries.filter { it.onPins6And14 }) {
            val session = selectC5Ecu(ecu)
            // Пробуем контрольный запрос идентификации, даже если блок работает без явной сессии
            val probeCmd = if (ecu.protocol == DiagProtocol.UDS_CAN2004) "22F190" else "2180"
            val probeResp = sendCommand(probeCmd, timeoutMs = 1200)
            val alive = !session.contains("NO DATA") ||
                (!probeResp.contains("NO DATA") && !probeResp.contains("ERROR") && probeResp.isNotBlank())

            val info = if (alive) {
                "ОТВЕТИЛ | $session | $probeCmd: ${probeResp.take(40)}"
            } else {
                "НЕ ОТВЕЧАЕТ (NO DATA)"
            }
            results.add(ecu to info)
        }
        return results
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
