package com.example.dv6cdiag

import android.bluetooth.BluetoothDevice
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

class DiagViewModel : ViewModel() {
    private val elm = Elm327Manager()
    private var pollingJob: Job? = null

    private val _status = MutableStateFlow("Не подключено (Citroën C5 X7 CAN2004)")
    val status: StateFlow<String> = _status

    private val _metrics = MutableStateFlow(Dv6cLiveMetrics())
    val metrics: StateFlow<Dv6cLiveMetrics> = _metrics

    private val _dtcList = MutableStateFlow<List<String>>(emptyList())
    val dtcList: StateFlow<List<String>> = _dtcList

    private val _selectedEcu = MutableStateFlow(C5Can2004Ecu.SID807_ENGINE)
    val selectedEcu: StateFlow<C5Can2004Ecu> = _selectedEcu

    private val _udsTerminalLog = MutableStateFlow("Готов к диагностике блоков C5 X7 (CAN2004).\n")
    val udsTerminalLog: StateFlow<String> = _udsTerminalLog

    fun selectEcu(ecu: C5Can2004Ecu) {
        _selectedEcu.value = ecu
        _udsTerminalLog.value += "\n--- Выбран блок: ${ecu.title} (${ecu.txHeader}->${ecu.rxHeader}) ---\n"
    }

    fun connect(device: BluetoothDevice) {
        viewModelScope.launch {
            _status.value = "Подключение к ${device.name ?: device.address}..."
            val res = elm.connectAndInit(device)
            if (res.isSuccess) {
                _status.value = "C5 X7 CAN2004 подключен — опрос HDI_SID807"
                startLivePolling()
            } else {
                _status.value = "Ошибка подключения: ${res.exceptionOrNull()?.message}"
            }
        }
    }

    private fun startLivePolling() {
        pollingJob?.cancel()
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
                delay(250)
            }
        }
    }

    /**
     * Чтение ошибок двигателя сразу двумя способами: OBD Mode 03 + заводской UDS 19 02 FF блока SID807
     */
    fun readDtcs() {
        viewModelScope.launch {
            val wasPolling = pollingJob?.isActive == true
            pollingJob?.cancel()

            val found = mutableListOf<String>()
            // 1. Стандартный OBD2
            elm.setStandardObdMode()
            found.addAll(Dv6cParser.parseDtcCodes(elm.sendCommand("03")))

            // 2. Заводской опрос SID807 (видит ошибки свечей накала, Eolys и Stop&Start, скрытые от OBD2!)
            elm.selectC5Ecu(C5Can2004Ecu.SID807_ENGINE)
            val udsDtcRaw = elm.sendCommand("1902FF")
            found.addAll(parsePsaUdsDtc1902(udsDtcRaw))

            elm.setStandardObdMode()
            _dtcList.value = found.distinct()

            if (wasPolling) startLivePolling()
        }
    }

    fun clearDtcs() {
        viewModelScope.launch {
            val wasPolling = pollingJob?.isActive == true
            pollingJob?.cancel()

            // Сброс и по OBD2 (04), и заводской командой очистки UDS (14 FF FF FF)
            elm.setStandardObdMode()
            elm.sendCommand("04")
            elm.selectC5Ecu(C5Can2004Ecu.SID807_ENGINE)
            elm.sendCommand("14FFFFFF")
            elm.setStandardObdMode()

            _dtcList.value = emptyList()
            if (wasPolling) startLivePolling()
        }
    }

    fun sendC5EcuQuery(hexCommand: String) {
        viewModelScope.launch {
            val wasPolling = pollingJob?.isActive == true
            pollingJob?.cancel()
            val ecu = _selectedEcu.value
            try {
                val sessionResp = elm.selectC5Ecu(ecu)
                val raw = elm.sendCommand(hexCommand.trim())
                _udsTerminalLog.value += "[Сессия: $sessionResp] > $hexCommand\n< $raw\n"
                elm.setStandardObdMode()
            } catch (e: Exception) {
                _udsTerminalLog.value += "Ошибка: ${e.message}\n"
            }
            if (wasPolling) startLivePolling()
        }
    }

    // Парсер заводского ответа UDS 59 02 [Mask] [DTC_Hi] [DTC_Mid] [DTC_FaultType] [Status]
    private fun parsePsaUdsDtc1902(raw: String): List<String> {
        val clean = raw.uppercase().replace(Regex("[^0-9A-F]"), "")
        val idx = clean.indexOf("5902")
        if (idx == -1 || clean.length < idx + 6) return emptyList()

        // Пропускаем "5902" + 1 байт маски статуса (2 символа) = 6 символов
        val data = clean.substring(idx + 6)
        val result = mutableListOf<String>()

        // Каждая ошибка в UDS 19 02 занимает 4 байта (8 HEX-символов): 2 байта код + 1 байт подтип + 1 байт статус
        data.chunked(8).forEach { entry ->
            if (entry.length == 8) {
                val b1 = entry.substring(0, 2).toIntOrNull(16) ?: return@forEach
                val prefix = when ((b1 shr 6) and 0x03) {
                    0 -> "P"
                    1 -> "C"
                    2 -> "B"
                    else -> "U"
                }
                val d2 = (b1 shr 4) and 0x03
                val rest = (b1 and 0x0F).toString(16).uppercase() + entry.substring(2, 4)
                val subType = entry.substring(4, 6)
                result.add("$prefix$d2$rest-$subType")
            }
        }
        return result
    }

    override fun onCleared() {
        pollingJob?.cancel()
        elm.disconnect()
        super.onCleared()
    }
}
