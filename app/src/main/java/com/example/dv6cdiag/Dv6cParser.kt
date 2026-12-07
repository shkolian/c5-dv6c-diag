package com.example.dv6cdiag

data class Dv6cLiveMetrics(
    val rpm: Int = 0,
    val coolantTempC: Int = 0,
    val railPressureBar: Double = 0.0,     // Давление топлива в рампе (норма на ХХ ~230-280 бар)
    val boostPressureBar: Double = 0.0,    // Абсолютное давление во впуске (MAP)
    val mafGramsPerSec: Double = 0.0,      // Расход воздуха (ДМРВ)
    val dpfTempC: Double = 0.0,            // Температура выхлопа / FAP (EGT Bank 1 Sensor 1)
    val batteryVoltageV: Double = 0.0,     // Напряжение (важно для системы e-HDi Stop&Start)
    val egrCommandedPct: Double = 0.0      // Заданное открытие клапана EGR (%)
)

object Dv6cParser {

    // Вспомогательная функция извлечения чистых байтов после заголовка ответа (например, "410C...")
    private fun extractBytes(hexResponse: String, expectedPrefix: String): List<Int>? {
        val clean = hexResponse.uppercase().replace(" ", "")
        val idx = clean.indexOf(expectedPrefix.uppercase())
        if (idx == -1) return null
        val dataPart = clean.substring(idx + expectedPrefix.length)
        if (dataPart.length < 2) return null

        return dataPart.chunked(2)
            .filter { it.length == 2 && it.all { ch -> ch.isDigit() || ch in 'A'..'F' } }
            .map { it.toInt(16) }
    }

    // 010C: Обороты двигателя = ((A * 256) + B) / 4
    fun parseRpm(resp: String): Int {
        val b = extractBytes(resp, "410C") ?: return 0
        return if (b.size >= 2) ((b[0] * 256) + b[1]) / 4 else 0
    }

    // 0105: Температура ОЖ = A - 40
    fun parseCoolant(resp: String): Int {
        val b = extractBytes(resp, "4105") ?: return 0
        return if (b.isNotEmpty()) b[0] - 40 else 0
    }

    // 0123: Давление в топливной рампе Common Rail = ((A * 256) + B) * 10 кПа -> переводим в Бар (/ 100)
    fun parseRailPressureBar(resp: String): Double {
        val b = extractBytes(resp, "4123") ?: return 0.0
        return if (b.size >= 2) (((b[0] * 256) + b[1]) * 10.0) / 100.0 else 0.0
    }

    // 010B: Давление наддува (MAP) в кПа -> переводим в Бар (/ 100)
    fun parseMapBar(resp: String): Double {
        val b = extractBytes(resp, "410B") ?: return 0.0
        return if (b.isNotEmpty()) b[0] / 100.0 else 0.0
    }

    // 0110: Массовый расход воздуха (MAF) = ((A * 256) + B) / 100 г/сек
    fun parseMaf(resp: String): Double {
        val b = extractBytes(resp, "4110") ?: return 0.0
        return if (b.size >= 2) ((b[0] * 256) + b[1]) / 100.0 else 0.0
    }

    // 012C: Управление клапаном EGR (%) = A * 100 / 255
    fun parseEgr(resp: String): Double {
        val b = extractBytes(resp, "412C") ?: return 0.0
        return if (b.isNotEmpty()) (b[0] * 100.0) / 255.0 else 0.0
    }

    // 0178 (или 013C): Температура ОГ перед сажевым фильтром FAP = (((A * 256) + B) / 10) - 40
    fun parseEgtTemp(resp3C: String): Double {
        val b = extractBytes(resp3C, "413C") ?: return 0.0
        return if (b.size >= 2) (((b[0] * 256) + b[1]) / 10.0) - 40.0 else 0.0
    }

    // 0142: Напряжение модуля управления (аккумулятор / суперконденсатор e-HDi) = ((A * 256) + B) / 1000
    fun parseVoltage(resp: String): Double {
        val b = extractBytes(resp, "4142") ?: return 0.0
        return if (b.size >= 2) ((b[0] * 256) + b[1]) / 1000.0 else 0.0
    }

    /**
     * Расшифровка ответов Mode 03 (чтение кодов ошибок DTC)
     */
    fun parseDtcCodes(rawResp: String): List<String> {
        val clean = rawResp.uppercase().replace(" ", "")
        if (clean.contains("NODATA") || !clean.contains("43")) return emptyList()

        val idx = clean.indexOf("43")
        // В CAN ISO 15765 после "43" идет байт количества ошибок (например, 43 02 04 01 13 51)
        val payload = clean.substring(idx + 4)
        val codes = mutableListOf<String>()

        payload.chunked(4).forEach { chunk ->
            if (chunk.length == 4 && chunk != "0000") {
                val b1 = chunk.substring(0, 2).toIntOrNull(16) ?: return@forEach
                val prefix = when ((b1 shr 6) and 0x03) {
                    0 -> "P" // Powertrain (Двигатель / КПП)
                    1 -> "C" // Chassis (ABS / ESP)
                    2 -> "B" // Body (BSI)
                    else -> "U" // Network (CAN-шина)
                }
                val secondDigit = (b1 shr 4) and 0x03
                val rest = (b1 and 0x0F).toString(16).uppercase() + chunk.substring(2)
                codes.add("$prefix$secondDigit$rest")
            }
        }
        return codes.distinct()
    }
}
