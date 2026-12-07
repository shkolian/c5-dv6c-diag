package com.example.dv6cdiag

import android.bluetooth.BluetoothDevice
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

class DiagViewModel : ViewModel() {
    private val elm = Elm327Manager()
    private var pollingJob: Job? = null
    private var keepAliveJob: Job? = null
    private var activeCustomEcu: C5Can2004Ecu? = null

    private val _status = MutableStateFlow("Не подключено (Citroën C5 X7 CAN2004)")
    val status: StateFlow<String> = _status

    private val _metrics = MutableStateFlow(Dv6cLiveMetrics())
    val metrics: StateFlow<Dv6cLiveMetrics> = _metrics

    private val _dtcList = MutableStateFlow<List<String>>(emptyList())
    val dtcList: StateFlow<List<String>> = _dtcList

    private val _selectedEcu = MutableStateFlow(C5Can2004Ecu.CFC300P_GEARBOX)
    val selectedEcu: StateFlow<C5Can2004Ecu> = _selectedEcu

    private val _udsTerminalLog = MutableStateFlow(
        "Готов к диагностике шины CAN IS (пины 6-14).\nВключите зажигание (не обязательно заводить ДВС).\n"
    )
    val udsTerminalLog: StateFlow<String> = _udsTerminalLog

    fun onTabSelected(tabIndex: Int) {
        viewModelScope.launch {
            if (!elm.isConnected) return@launch
            if (tabIndex == 0) {
                // Возвращаемся на вкладку "Датчики" -> гасим KWP/UDS сессию и запускаем OBD опрос ДВС
                stopKeepAlive()
                activeCustomEcu = null
                _status.value = "Опрос датчиков ДВС (OBD-II)"
                startLivePolling()
            } else if (tabIndex == 2) {
                // Перешли в "Блоки C5" -> останавливаем OBD опрос, чтобы он не сбивал заголовки 6A9/6AD!
                stopPollingSafely()
                _status.value = "Режим прямой диагностики блоков C5 X7 (CAN IS)"
            }
        }
    }

    fun selectEcu(ecu: C5Can2004Ecu) {
        _selectedEcu.value = ecu
        activeCustomEcu = null
        _udsTerminalLog.value += "\n--- Выбран: ${ecu.title} [${ecu.txHeader}->${ecu.rxHeader}] ---\n"
        if (!ecu.onPins6And14) {
            _udsTerminalLog.value += "ВНИМАНИЕ: Этот блок сидит на пинах 3-8 (CAN DIAG)! Без переходника ответа не будет.\n"
        }
    }

    fun connect(device: BluetoothDevice) {
        viewModelScope.launch {
            _status.value = "Подключение к ${device.name ?: device.address}..."
            val res = elm.connectAndInit(device)
            if (res.isSuccess) {
                _status.value = "Подключен (${res.getOrNull()}) — шина CAN IS 500 kbps"
                startLivePolling()
            } else {
                _status.value = "Ошибка подключения: ${res.exceptionOrNull()?.message}"
            }
        }
    }

    private suspend fun stopPollingSafely() {
        pollingJob?.cancelAndJoin()
        pollingJob = null
    }

    private suspend fun stopKeepAlive() {
        keepAliveJob?.cancelAndJoin()
        keepAliveJob = null
    }

    private fun startKeepAlive(ecu: C5Can2004Ecu) {
        keepAliveJob?.cancel()
        keepAliveJob = viewModelScope.launch {
            val testerPresent = if (ecu.protocol == DiagProtocol.KWP_CAN2004) "3E" else "3E00"
            while (isActive && elm.isConnected && activeCustomEcu == ecu) {
                delay(2000) // Поддерживаем сессию PSA каждые 2 сек, иначе блок закроет её через 3 сек!
                try {
                    elm.sendCommand(testerPresent, timeoutMs = 800)
                } catch (_: Exception) {
                    break
                }
            }
        }
    }

    private fun startLivePolling() {
        if (pollingJob?.isActive == true) return
        pollingJob = viewModelScope.launch {
            elm.setStandardObdMode()
            while (isActive && elm.isConnected) {
                try {
                    val rpm = Dv6cParser.parseRpm(elm.sendCommand("010C"))
                    val coolant = Dv6cParser.parseCoolant(elm.sendCommand("0105"))
                    val rail = Dv6cParser.parseRailPressureBar(elm.sendCommand("0123"))
                    val map = Dv6cParser.parseMapBar(elm.sendCommand("010B"))
                    val maf = Dv6cParser.parseMaf(elm.sendCommand("0110"))
                    val egr = Dv6cParser.parseEgr(elm.sendCommand("012C"))
                    val egt = Dv6cParser.parseEgtTemp(elm.sendCommand("013C"))
                    val volt = Dv6cParser.parseVoltage(elm.sendCommand("0142"))

                    _metrics.value = Dv6cLiveMetrics(
                        rpm = rpm,
                        coolantTempC = coolant,
                        railPressureBar = rail,
                        boostPressureBar = map,
                        mafGramsPerSec = maf,
                        dpfTempC = egt,
                        batteryVoltageV = volt,
                        egrCommandedPct = egr
                    )
                } catch (e: Exception) {
                    _status.value = "Связь прервана: ${e.message}"
                    break
                }
                delay(200)
            }
        }
    }

    /**
     * Сканирование всех блоков шины CAN IS (пины 6-14) одной кнопкой
     */
    fun scanAllCanIsBlocks() {
        viewModelScope.launch {
            if (!elm.isConnected) {
                _udsTerminalLog.value += "Сначала подключитесь к ELM327!\n"
                return@launch
            }
            stopPollingSafely()
            stopKeepAlive()
            activeCustomEcu = null

            _status.value = "Сканирование блоков C5 X7 на пинах 6-14..."
            _udsTerminalLog.value += "\n=== СКАНИРОВАНИЕ ШИНЫ CAN IS (ПИНЫ 6-14) ===\n"
            try {
                val results = elm.scanAvailableCanIsEcus()
                results.forEach { (ecu, info) ->
                    _udsTerminalLog.value += "• ${ecu.title} [${ecu.txHeader}->${ecu.rxHeader}]:\n  $info\n"
                }
                _status.value = "Сканирование завершено"
            } catch (e: Exception) {
                _udsTerminalLog.value += "Ошибка сканирования: ${e.message}\n"
            }
        }
    }

    /**
     * Отправка команды в выбранный ЭБУ с удержанием сессии (без сброса в 7DF!)
     */
    fun sendC5EcuQuery(hexCommand: String) {
        viewModelScope.launch {
            if (!elm.isConnected) {
                _udsTerminalLog.value += "Ошибка: ELM327 не подключен.\n"
                return@launch
            }
            stopPollingSafely()
            val ecu = _selectedEcu.value

            try {
                // Если мы еще не переключились на этот ЭБУ — настраиваем заголовки и открываем сессию
                if (activeCustomEcu != ecu) {
                    stopKeepAlive()
                    val sessionResp = elm.selectC5Ecu(ecu)
                    activeCustomEcu = ecu
                    _udsTerminalLog.value += "[Инициализация ${ecu.txHeader}->${ecu.rxHeader}]: $sessionResp\n"
                    startKeepAlive(ecu)
                }

                val cleanCmd = hexCommand.trim().replace(" ", "").uppercase()
                val raw = elm.sendCommand(cleanCmd)
                _udsTerminalLog.value += "> $cleanCmd\n< $raw\n"
            } catch (e: Exception) {
                _udsTerminalLog.value += "Ошибка: ${e.message}\n"
            }
        }
    }

    /**
     * Чтение ошибок сразу по всем основным блокам шины CAN IS (ДВС, Робот EGS6, ESP, Ручник, Stop&Start)
     */
    fun readDtcs() {
        viewModelScope.launch {
            if (!elm.isConnected) return@launch
            val wasPolling = pollingJob?.isActive == true
            stopPollingSafely()
            stopKeepAlive()
            activeCustomEcu = null

            _status.value = "Чтение ошибок со всех блоков CAN IS..."
            val found = mutableListOf<String>()

            // 1. Стандартный OBD2
            elm.setStandardObdMode()
            Dv6cParser.parseDtcCodes(elm.sendCommand("03")).forEach {
                found.add("[OBD2] $it")
            }

            // 2. Заводской опрос всех блоков на пинах 6-14
            for (ecu in C5Can2004Ecu.entries.filter { it.onPins6And14 }) {
                elm.selectC5Ecu(ecu)
                if (ecu.protocol == DiagProtocol.UDS_CAN2004) {
                    val raw = elm.sendCommand("1902FF")
                    parsePsaUdsDtc1902(raw).forEach { found.add("[${ecu.title}] $it") }
                } else {
                    val raw17 = elm.sendCommand("17FF00")
                    val kwpDtcs = parsePsaKwpDtc(raw17).ifEmpty {
                        parsePsaKwpDtc(elm.sendCommand("1800FF00"))
                    }
                    kwpDtcs.forEach { found.add("[${ecu.title}] $it") }
                }
            }

            _dtcList.value = found.distinct()
            _status.value = "Найдено ошибок: ${_dtcList.value.size}"

            if (wasPolling) startLivePolling()
        }
    }

    fun clearDtcs() {
        viewModelScope.launch {
            if (!elm.isConnected) return@launch
            val wasPolling = pollingJob?.isActive == true
            stopPollingSafely()
            stopKeepAlive()
            activeCustomEcu = null

            elm.setStandardObdMode()
            elm.sendCommand("04")

            // Очистка ошибок в двигателе (UDS 14FFFFFF) и КПП EGS6 / ESP / FSE (KWP 14FF00)
            for (ecu in C5Can2004Ecu.entries.filter { it.onPins6And14 }) {
                elm.selectC5Ecu(ecu)
                val clearCmd = if (ecu.protocol == DiagProtocol.UDS_CAN2004) "14FFFFFF" else "14FF00"
                elm.sendCommand(clearCmd)
            }

            _dtcList.value = emptyList()
            _status.value = "Команда сброса DTC отправлена во все блоки CAN IS"
if (wasPolling) startLivePolling()
}
}
// Парсер UDS 59 02 [Mask] [DTC_Hi] [DTC_Mid] [FaultType] [Status]
private fun parsePsaUdsDtc1902(raw: String): List {
val clean = stripIsoTpNoise(raw)
val idx = clean.indexOf("5902")
if (idx == -1 || clean.length < idx + 6) return emptyList()
val data = clean.substring(idx + 6)
val result = mutableListOf()
data.chunked(8).forEach { entry ->
if (entry.length == 8) {
val code = decodeTwoByteDtc(entry.substring(0, 4)) ?: return@forEach
val subType = entry.substring(4, 6)
if (code != "P0000") result.add("$code-$subType")
}
}
return result
}
// Парсер KWP2000 PSA: ответ 57 [Count] [DTC_Hi] [DTC_Lo] [Status] или 58 [Count] ...
private fun parsePsaKwpDtc(raw: String): List {
val clean = stripIsoTpNoise(raw)
val idx = when {
clean.contains("57") -> clean.indexOf("57")
clean.contains("58") -> clean.indexOf("58")
else -> -1
}
if (idx == -1 || clean.length < idx + 4) return emptyList()
val count = clean.substring(idx + 2, idx + 4).toIntOrNull(16) ?: return emptyList()
if (count == 0) return emptyList()
val data = clean.substring(idx + 4)
val result = mutableListOf()
// Каждая ошибка KWP2000 занимает 3 байта (6 HEX символов): 2 байта DTC + 1 байт статуса
data.chunked(6).take(count).forEach { entry ->
if (entry.length == 6) {
val code = decodeTwoByteDtc(entry.substring(0, 4)) ?: return@forEach
val status = entry.substring(4, 6)
if (code != "P0000") result.add("$code (ст.$status)")
}
}
return result
}
private fun decodeTwoByteDtc(fourHex: String): String? {
if (fourHex.length != 4) return null
val b1 = fourHex.substring(0, 2).toIntOrNull(16) ?: return null
val prefix = when ((b1 shr 6) and 0x03) {
0 -> "P"
1 -> "C"
2 -> "B"
else -> "U"
}
val d2 = (b1 shr 4) and 0x03
val rest = (b1 and 0x0F).toString(16).uppercase() + fourHex.substring(2, 4)
return "$prefix$d2$rest"
}
// Удаляет префиксы номеров строк мультифрейма ELM327 ("0:", "1:", байт длины), если CAF/AL вернул их
private fun stripIsoTpNoise(raw: String): String {
val tokens = raw.uppercase().split(" ")
.filter { !it.endsWith(":") && it != "NODATA" }
return tokens.joinToString("").replace(Regex("[^0-9A-F]"), "")
}
override fun onCleared() {
pollingJob?.cancel()
keepAliveJob?.cancel()
elm.disconnect()
super.onCleared()
}
}
