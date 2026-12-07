package com.example.dv6cdiag

enum class DiagProtocol {
    UDS_CAN2004, // Сессия 10 03, чтение 22 XX XX, ошибки 19 02 FF
    KWP_CAN2004  // Сессия 10 C0 (или 81), чтение 21 XX, ошибки 17 FF 00 / 18 00 FF 00
}

enum class C5Can2004Ecu(
    val title: String,
    val txHeader: String,
    val rxHeader: String,
    val protocol: DiagProtocol,
    val onPins6And14: Boolean = true,
    val quickCommands: List<Pair<String, String>>
) {
    SID807_ENGINE(
        title = "Двигатель 1.6 e-HDi (SID807)",
        txHeader = "6A8",
        rxHeader = "688",
        protocol = DiagProtocol.UDS_CAN2004,
        quickCommands = listOf(
            "VIN (22F190)" to "22F190",
            "Ошибки UDS (1902FF)" to "1902FF",
            "Калибровка (22F181)" to "22F181",
            "Паспорт PSA (22F080)" to "22F080"
        )
    ),
    CFC300P_GEARBOX(
        title = "Робот EGS6 (CFC300P)",
        txHeader = "6A9",
        rxHeader = "689",
        protocol = DiagProtocol.KWP_CAN2004,
        quickCommands = listOf(
            "Паспорт КПП (2180)" to "2180",
            "Ошибки KWP (17FF00)" to "17FF00",
            "Ошибки KWP альт. (1800FF00)" to "1800FF00",
            "Давление и сцепление (21C0)" to "21C0",
            "Передачи / актуаторы (21C1)" to "21C1",
            "Сброс ошибок КПП (14FF00)" to "14FF00"
        )
    ),
    GEARBOX_SELECTOR(
        title = "Селектор робота EGS6 (COMELEC)",
        txHeader = "6AA",
        rxHeader = "68A",
        protocol = DiagProtocol.KWP_CAN2004,
        quickCommands = listOf(
            "Паспорт селектора (2180)" to "2180",
            "Ошибки селектора (17FF00)" to "17FF00",
            "Положение рычага (21C0)" to "21C0"
        )
    ),
    ESP81_ABS(
        title = "Тормоза ABS / ESP (ESP81)",
        txHeader = "6AD",
        rxHeader = "68D",
        protocol = DiagProtocol.KWP_CAN2004,
        quickCommands = listOf(
            "Паспорт ESP (2180)" to "2180",
            "Ошибки ESP KWP (17FF00)" to "17FF00",
            "Ошибки ESP UDS (1902FF)" to "1902FF",
            "Скорости колес (21C0)" to "21C0"
        )
    ),
    FSE_HANDBRAKE(
        title = "Электроручник (FSE)",
        txHeader = "6B3",
        rxHeader = "693",
        protocol = DiagProtocol.KWP_CAN2004,
        quickCommands = listOf(
            "Паспорт ручника (2180)" to "2180",
            "Ошибки ручника (17FF00)" to "17FF00",
            "Статус тросов/наклона (21C0)" to "21C0"
        )
    ),
    GEP_STEERING(
        title = "Электрогидроусилитель руля (GEP)",
        txHeader = "6B5",
        rxHeader = "695",
        protocol = DiagProtocol.KWP_CAN2004,
        quickCommands = listOf(
            "Паспорт ЭГУР (2180)" to "2180",
            "Ошибки ЭГУР (17FF00)" to "17FF00"
        )
    ),
    SUSPENSION_H3P(
        title = "Гидроподвеска Hydractive 3+ (CSS)",
        txHeader = "6B0",
        rxHeader = "690",
        protocol = DiagProtocol.KWP_CAN2004,
        quickCommands = listOf(
            "Паспорт подвески (2180)" to "2180",
            "Ошибки подвески (17FF00)" to "17FF00",
            "Датчики высоты (21C0)" to "21C0"
        )
    ),
    DMTC_EHDI(
        title = "Суперконденсатор e-HDi (DMTC)",
        txHeader = "6BC",
        rxHeader = "69C",
        protocol = DiagProtocol.KWP_CAN2004,
        quickCommands = listOf(
            "Паспорт DMTC (2180)" to "2180",
            "Ошибки Stop&Start (17FF00)" to "17FF00",
            "Напряжение конденсатора (21C0)" to "21C0"
        )
    ),
    BECB_BATTERY(
        title = "Блок заряда АКБ (BECB_GEN2)",
        txHeader = "6C4",
        rxHeader = "604",
        protocol = DiagProtocol.UDS_CAN2004,
        quickCommands = listOf(
            "Ошибки UDS (1902FF)" to "1902FF",
            "Ошибки KWP (17FF00)" to "17FF00",
            "Паспорт KWP (2180)" to "2180"
        )
    ),
    BSI_CAN2004(
        title = "BSI [НУЖЕН ПЕРЕХОДНИК 3-8]",
        txHeader = "752",
        rxHeader = "652",
        protocol = DiagProtocol.KWP_CAN2004,
        onPins6And14 = false,
        quickCommands = listOf(
            "Паспорт BSI (2180)" to "2180",
            "VIN из BSI (2181)" to "2181",
            "Ошибки BSI (17FF00)" to "17FF00"
        )
    )
}
