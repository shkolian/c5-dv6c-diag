package com.example.dv6cdiag

enum class DiagProtocol {
    UDS_CAN2004, // Сессия 10 03, чтение 22 XX XX, ошибки 19 02 FF (SID807, CFC300P)
    KWP_CAN2004  // Сессия 10 C0, чтение 21 XX, ошибки 17 FF 00 (BSI CAN2004, старые периферийные блоки)
}

enum class C5Can2004Ecu(
    val title: String,
    val txHeader: String,
    val rxHeader: String,
    val protocol: DiagProtocol,
    val quickCommands: List<Pair<String, String>> // Название кнопки -> HEX команда
) {
    SID807_ENGINE(
        title = "Двигатель DV6C (HDI_SID807)",
        txHeader = "6A8",
        rxHeader = "688",
        protocol = DiagProtocol.UDS_CAN2004,
        quickCommands = listOf(
            "Чтение VIN" to "22F190",
            "Ошибки UDS (все статусы)" to "1902FF",
            "Версия калибровки софта" to "22F181",
            "Тест KWP зоны 80 (CAN2004)" to "2180"
        )
    ),
    CFC300P_GEARBOX(
        title = "Робот 6-ст EGS6 (CFC300P)",
        txHeader = "6A9",
        rxHeader = "689",
        protocol = DiagProtocol.KWP_CAN2004,
        quickCommands = listOf(
            "Ошибки КПП (KWP)" to "17FF00",
            "Ошибки КПП (UDS)" to "1902FF",
            "Идентификация ЭБУ (2180)" to "2180",
            "Параметры сцепления/давления (21C0)" to "21C0"
        )
    ),
    DMTC_EHDI(
        title = "Суперконденсатор e-HDi (DMTC)",
        txHeader = "6BC",
        rxHeader = "69C",
        protocol = DiagProtocol.KWP_CAN2004,
        quickCommands = listOf(
            "Ошибки Stop&Start (KWP)" to "17FF00",
            "Ошибки Stop&Start (UDS)" to "1902FF",
            "Статус конденсатора (2180)" to "2180"
        )
    ),
    FSE_HANDBRAKE(
        title = "Электроручник C5 X7 (FSE)",
        txHeader = "6B3",
        rxHeader = "693",
        protocol = DiagProtocol.KWP_CAN2004,
        quickCommands = listOf(
            "Ошибки ручника (KWP)" to "17FF00",
            "Паспорт блока (2180)" to "2180"
        )
    ),
    ADDGO_EOLYS(
        title = "Насос присадки Eolys (ADDGO3)",
        txHeader = "775",
        rxHeader = "675",
        protocol = DiagProtocol.KWP_CAN2004,
        quickCommands = listOf(
            "Ошибки насоса Eolys" to "17FF00",
            "Состояние присадки (2180)" to "2180"
        )
    ),
    BSI_CAN2004(
        title = "Блок салона BSI (CAN2004)",
        txHeader = "752",
        rxHeader = "652",
        protocol = DiagProtocol.KWP_CAN2004,
        quickCommands = listOf(
            "Идентификация BSI (2180)" to "2180",
            "Чтение VIN из BSI (2181)" to "2181",
            "Ошибки BSI (KWP)" to "17FF00"
        )
    )
}
