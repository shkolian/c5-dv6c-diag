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

    private val _status = MutableStateFlow("Не подключено")
    val status: StateFlow<String> = _status

    private val _metrics = MutableStateFlow(Dv6cLiveMetrics())
    val metrics: StateFlow<Dv6cLiveMetrics> = _metrics

    private val _dtcList = MutableStateFlow<List<String>>(emptyList())
    val dtcList: StateFlow<List<String>> = _dtcList

    private val _udsTerminalLog = MutableStateFlow("Терминал PSA UDS (6A8 -> 688) готов.\n")
    val udsTerminalLog: StateFlow<String> = _udsTerminalLog

    fun connect(device: BluetoothDevice) {
        viewModelScope.launch {
            _status.value = "Подключение к ${device.name ?: device.address}..."
            val res = elm.connectAndInit(device)
            if (res.isSuccess) {
                _status.value = "Подключено (CAN 500kbps) — опрос DV6C активен"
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
                    _status.value = "Потеряна связь: ${e.message}"
                    break
                }
                delay(250) // Пауза между циклами опроса
            }
        }
    }

    fun readDtcs() {
        viewModelScope.launch {
            val wasPolling = pollingJob?.isActive == true
            pollingJob?.cancel()
            elm.setStandardObdMode()
            val resp = elm.sendCommand("03")
            _dtcList.value = Dv6cParser.parseDtcCodes(resp)
            if (wasPolling) startLivePolling()
        }
    }

    fun clearDtcs() {
        viewModelScope.launch {
            val wasPolling = pollingJob?.isActive == true
            pollingJob?.cancel()
            elm.setStandardObdMode()
            elm.sendCommand("04") // Сброс ошибок ЭБУ двигателя
            _dtcList.value = emptyList()
            if (wasPolling) startLivePolling()
        }
    }

    /**
     * Отправка заводского UDS-запроса (например, 22 D4 34 или 22 F1 90 для чтения VIN из SID807)
     */
    fun sendPsaUdsQuery(hexCommand: String) {
        viewModelScope.launch {
            val wasPolling = pollingJob?.isActive == true
            pollingJob?.cancel()
            try {
                elm.setPsaEcuUdsMode()
                val raw = elm.sendCommand(hexCommand.trim())
                _udsTerminalLog.value += "> $hexCommand\n< $raw\n"
                elm.setStandardObdMode()
            } catch (e: Exception) {
                _udsTerminalLog.value += "Ошибка: ${e.message}\n"
            }
            if (wasPolling) startLivePolling()
        }
    }

    override fun onCleared() {
        pollingJob?.cancel()
        elm.disconnect()
        super.onCleared()
    }
}
