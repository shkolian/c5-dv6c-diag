package com.example.dv6cdiag

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.content.Context
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme {
                Surface(modifier = Modifier.fillMaxSize()) {
                    Dv6cDiagnosticApp(context = this)
                }
            }
        }
    }
}

@SuppressLint("MissingPermission")
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun Dv6cDiagnosticApp(context: Context, vm: DiagViewModel = viewModel()) {
    val status by vm.status.collectAsState()
    val metrics by vm.metrics.collectAsState()
    val dtcs by vm.dtcList.collectAsState()
    val selectedEcu by vm.selectedEcu.collectAsState()
    val udsLog by vm.udsTerminalLog.collectAsState()

    var selectedTab by remember { mutableIntStateOf(0) }
    var showBtDialog by remember { mutableStateOf(false) }
    var pairedDevices by remember { mutableStateOf<List<BluetoothDevice>>(emptyList()) }
    var customUdsCmd by remember { mutableStateOf("22F190") }

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { perms ->
        if (perms.values.all { it }) {
            val btManager = context.getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager
            pairedDevices = btManager.adapter?.bondedDevices?.toList() ?: emptyList()
            showBtDialog = true
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("C5 X7 1.6 e-HDi (CAN2004)") },
                actions = {
                    Button(
                        onClick = {
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                                permissionLauncher.launch(
                                    arrayOf(
                                        Manifest.permission.BLUETOOTH_CONNECT,
                                        Manifest.permission.BLUETOOTH_SCAN
                                    )
                                )
                            } else {
                                val btManager = context.getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager
                                pairedDevices = btManager.adapter?.bondedDevices?.toList() ?: emptyList()
                                showBtDialog = true
                            }
                        },
                        modifier = Modifier.padding(end = 8.dp)
                    ) {
                        Text("ELM327")
                    }
                }
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .padding(padding)
                .fillMaxSize()
        ) {
            Surface(
                color = MaterialTheme.colorScheme.secondaryContainer,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    text = status,
                    modifier = Modifier.padding(12.dp),
                    style = MaterialTheme.typography.bodyMedium
                )
            }

            TabRow(selectedTabIndex = selectedTab) {
                Tab(
                    selected = selectedTab == 0,
                    onClick = { selectedTab = 0 },
                    text = { Text("Датчики") }
                )
                Tab(
                    selected = selectedTab == 1,
                    onClick = { selectedTab = 1 },
                    text = { Text("Ошибки") }
                )
                Tab(
                    selected = selectedTab == 2,
                    onClick = { selectedTab = 2 },
                    text = { Text("Блоки C5") }
                )
            }

            when (selectedTab) {
                0 -> LiveMetricsGrid(metrics)
                1 -> DtcScreen(
                    dtcs = dtcs,
                    onRead = { vm.readDtcs() },
                    onClear = { vm.clearDtcs() }
                )
                2 -> C5Can2004BlocksScreen(
                    selectedEcu = selectedEcu,
                    onSelectEcu = { vm.selectEcu(it) },
                    cmd = customUdsCmd,
                    onCmdChange = { customUdsCmd = it },
                    log = udsLog,
                    onSend = { vm.sendC5EcuQuery(customUdsCmd) },
                    onQuickSend = { quickHex ->
                        customUdsCmd = quickHex
                        vm.sendC5EcuQuery(quickHex)
                    }
                )
            }
        }
    }

    if (showBtDialog) {
        AlertDialog(
            onDismissRequest = { showBtDialog = false },
            title = { Text("Выберите ELM327 адаптер") },
            text = {
                if (pairedDevices.isEmpty()) {
                    Text("Нет сопряженных устройств. Сначала выполните сопряжение с ELM327 в настройках Bluetooth телефона (пин-код обычно 1234 или 0000).")
                } else {
                    LazyColumn {
                        items(pairedDevices) { dev ->
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        showBtDialog = false
                                        vm.connect(dev)
                                    }
                                    .padding(vertical = 10.dp)
                            ) {
                                Text(dev.name ?: "Без имени", fontWeight = FontWeight.Bold)
                                Text(dev.address, style = MaterialTheme.typography.bodySmall)
                            }
                            HorizontalDivider()
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showBtDialog = false }) {
                    Text("Закрыть")
                }
            }
        )
    }
}

@Composable
fun LiveMetricsGrid(m: Dv6cLiveMetrics) {
    val cards = listOf(
        Triple("Обороты ДВС", "${m.rpm}", "об/мин"),
        Triple("Давление в рампе", "%.1f".format(m.railPressureBar), "Бар (ХХ ~250)"),
        Triple("Температура ОЖ", "${m.coolantTempC}", "°C"),
        Triple("Наддув (MAP)", "%.2f".format(m.boostPressureBar), "Бар (абс.)"),
        Triple("Расход воздуха", "%.1f".format(m.mafGramsPerSec), "г/сек"),
        Triple("Клапан EGR", "%.0f".format(m.egrCommandedPct), "% открытия"),
        Triple("Темп. FAP / ОГ", "%.0f".format(m.dpfTempC), "°C"),
        Triple("Сеть e-HDi", "%.2f".format(m.batteryVoltageV), "Вольт")
    )

    LazyVerticalGrid(
        columns = GridCells.Fixed(2),
        contentPadding = PaddingValues(12.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        items(cards.size) { idx ->
            val (title, value, unit) = cards[idx]
            ElevatedCard(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(14.dp)) {
                    Text(title, style = MaterialTheme.typography.labelMedium)
                    Spacer(Modifier.height(6.dp))
                    Text(value, fontSize = 26.sp, fontWeight = FontWeight.Bold)
                    Text(unit, style = MaterialTheme.typography.bodySmall)
                }
            }
        }
    }
}

@Composable
fun DtcScreen(dtcs: List<String>, onRead: () -> Unit, onClear: () -> Unit) {
    Column(modifier = Modifier.padding(16.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Button(onClick = onRead, modifier = Modifier.weight(1f)) {
                Text("Прочитать ошибки")
            }
            OutlinedButton(onClick = onClear, modifier = Modifier.weight(1f)) {
                Text("Сбросить DTC")
            }
        }
        Spacer(Modifier.height(16.dp))
        if (dtcs.isEmpty()) {
            Text("Ошибки не обнаружены (или еще не считаны).")
        } else {
            LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(dtcs) { code ->
                    Card(modifier = Modifier.fillMaxWidth()) {
                        Column(modifier = Modifier.padding(14.dp)) {
                            Text(code, fontWeight = FontWeight.Bold, fontSize = 18.sp)
                            Text(getDv6cCommonDtcHint(code), style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun C5Can2004BlocksScreen(
    selectedEcu: C5Can2004Ecu,
    onSelectEcu: (C5Can2004Ecu) -> Unit,
    cmd: String,
    onCmdChange: (String) -> Unit,
log: String,
onSend: () -> Unit,
onQuickSend: (String) -> Unit
) {
var expanded by remember { mutableStateOf(false) }
Column(modifier = Modifier.padding(14.dp)) {
ExposedDropdownMenuBox(
expanded = expanded,
onExpandedChange = { expanded = !expanded }
) {
OutlinedTextField(
value = "${selectedEcu.title} [${selectedEcu.txHeader}:${selectedEcu.rxHeader}]",
onValueChange = {},
readOnly = true,
label = { Text("ЭБУ Citroën C5 X7 (CAN2004)") },
trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = expanded) },
modifier = Modifier
.menuAnchor()
.fillMaxWidth()
)
ExposedDropdownMenu(
expanded = expanded,
onDismissRequest = { expanded = false }
) {
C5Can2004Ecu.entries.forEach { ecu ->
DropdownMenuItem(
text = { Text("${ecu.title} (${ecu.txHeader}->${ecu.rxHeader})") },
onClick = {
onSelectEcu(ecu)
expanded = false
}
)
}
}
}
Spacer(Modifier.height(8.dp))
FlowRow(
horizontalArrangement = Arrangement.spacedBy(6.dp),
verticalArrangement = Arrangement.spacedBy(4.dp)
) {
selectedEcu.quickCommands.forEach { (label, hex) ->
AssistChip(
onClick = { onQuickSend(hex) },
label = { Text(label, fontSize = 12.sp) }
)
}
}
Spacer(Modifier.height(8.dp))
Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
OutlinedTextField(
value = cmd,
onValueChange = onCmdChange,
label = { Text("HEX запрос (21xx / 22xxxx)") },
modifier = Modifier.weight(1f),
singleLine = true
)
Button(onClick = onSend, modifier = Modifier.padding(top = 8.dp)) {
Text("Запрос")
}
}
Spacer(Modifier.height(10.dp))
Surface(
tonalElevation = 2.dp,
modifier = Modifier.fillMaxSize()
) {
LazyColumn(modifier = Modifier.padding(10.dp)) {
item {
Text(
text = log,
fontFamily = FontFamily.Monospace,
fontSize = 12.sp
)
}
}
}
}
}
fun getDv6cCommonDtcHint(code: String): String = when (code.substringBefore("-")) {
"P1351" -> "Цепь реле предварительного подогрева / свечи накала (типичная ошибка DV6)"
"P0401", "P0402", "P0409", "P1461", "P1462" -> "Клапан EGR DV6C (заклинивание, износ дорожек или сбой обучения)"
"P1445" -> "Достигнут расчетный предел накопления золы в сажевом фильтре (FAP)"
"P1434", "P1435" -> "Насос присадки Eolys (ADDGO3) / мультиплексная связь с бачком присадки"
"P2452", "P2453", "P1490", "P242F" -> "Датчик дифференциального давления FAP или забитый сажевый фильтр"
"P0299", "P2562", "P2563" -> "Недодув турбины / датчик положения геометрии актуатора Garrett GTC1244VZ"
"P0087", "P0093" -> "Низкое давление в топливной рампе Continental (регулятор давления, фильтр или форсунки)"
"P0263", "P0266", "P0269", "P0272" -> "Отклонение баланса / коррекции пьезофорсунки цилиндра 1/2/3/4"
"P1A9C", "U1134", "U1318" -> "Система Stop & Start (e-HDi): блок суперконденсатора (DMTC) или реверсивный генератор"
else -> "Код неисправности ЭБУ PSA (CAN2004)"
}
