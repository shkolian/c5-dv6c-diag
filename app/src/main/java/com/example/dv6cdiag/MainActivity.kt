package com.example.dv6cdiag

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import android.os.Bundle
import android.widget.Toast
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
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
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
    var customUdsCmd by remember { mutableStateOf("2180") }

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

            val tabTitles = listOf("Датчики", "Ошибки (Все)", "Блоки C5")
            TabRow(selectedTabIndex = selectedTab) {
                tabTitles.forEachIndexed { index, title ->
                    Tab(
                        selected = selectedTab == index,
                        onClick = {
                            selectedTab = index
                            vm.onTabSelected(index)
                        },
                        text = { Text(title) }
                    )
                }
            }

            when (selectedTab) {
                0 -> LiveMetricsGrid(metrics)
                1 -> DtcScreen(
                    dtcs = dtcs,
                    onRead = { vm.readDtcs() },
                    onClear = { vm.clearDtcs() }
                )
                2 -> C5Can2004BlocksScreen(
                    context = context,
                    selectedEcu = selectedEcu,
                    onSelectEcu = { ecu ->
                        vm.selectEcu(ecu)
                        customUdsCmd = ecu.quickCommands.firstOrNull()?.second ?: "2180"
                    },
                    onScanAll = { vm.scanAllCanIsBlocks() },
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
                Text("Опросить все блоки")
            }
            OutlinedButton(onClick = onClear, modifier = Modifier.weight(1f)) {
                Text("Сбросить DTC")
            }
        }
        Spacer(Modifier.height(16.dp))
        if (dtcs.isEmpty()) {
            Text("Ошибки не обнаружены (или еще не считаны). Нажмите «Опросить все блоки» при включенном зажигании.")
        } else {
            LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(dtcs) { code ->
                    Card(modifier = Modifier.fillMaxWidth()) {
                        Column(modifier = Modifier.padding(14.dp)) {
                            Text(code, fontWeight = FontWeight.Bold, fontSize = 16.sp)
Spacer(Modifier.height(4.dp))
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
context: Context,
selectedEcu: C5Can2004Ecu,
onSelectEcu: (C5Can2004Ecu) -> Unit,
onScanAll: () -> Unit,
cmd: String,
onCmdChange: (String) -> Unit,
log: String,
onSend: () -> Unit,
onQuickSend: (String) -> Unit
) {
var expanded by remember { mutableStateOf(false) }
Column(modifier = Modifier.padding(14.dp)) {
OutlinedButton(
onClick = onScanAll,
modifier = Modifier.fillMaxWidth()
) {
Text("Сканировать все блоки шины CAN IS (пины 6-14)")
}
Spacer(Modifier.height(8.dp))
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
Row(
horizontalArrangement = Arrangement.spacedBy(8.dp),
verticalAlignment = Alignment.CenterVertically
) {
OutlinedTextField(
value = cmd,
onValueChange = onCmdChange,
label = { Text("HEX запрос (21xx / 22xxxx)") },
modifier = Modifier.weight(1f),
singleLine = true
)
Button(onClick = onSend, modifier = Modifier.padding(top = 6.dp)) {
Text("Запрос")
}
}
Spacer(Modifier.height(8.dp))
Row(
modifier = Modifier.fillMaxWidth(),
horizontalArrangement = Arrangement.SpaceBetween,
verticalAlignment = Alignment.CenterVertically
) {
Text("Лог обмена ISO-TP:", style = MaterialTheme.typography.labelMedium)
TextButton(
onClick = {
val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
clipboard.setPrimaryClip(ClipData.newPlainText("C5_DIAG_LOG", log))
Toast.makeText(context, "Лог скопирован в буфер обмена", Toast.LENGTH_SHORT).show()
}
) {
Text("Копировать лог")
}
}
Surface(
tonalElevation = 2.dp,
modifier = Modifier.fillMaxSize()
) {
SelectionContainer {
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
}
fun getDv6cCommonDtcHint(rawEntry: String): String {
// Очищаем название блока "[Робот EGS6...] P1755 (ст.60)" -> "P1755"
val cleanCode = rawEntry
.substringAfter("] ", rawEntry)
.substringBefore("-")
.substringBefore(" ")
.trim()
return when (cleanCode) {
// Двигатель DV6C (SID807)
"P1351" -> "ДВС DV6C: цепь реле предварительного подогрева / свечи накала (типичная ошибка DV6)"
"P0401", "P0402", "P0409", "P1461", "P1462" -> "ДВС DV6C: клапан EGR (заклинивание, износ дорожек или сбой обучения)"
"P1445" -> "ДВС DV6C: достигнут расчетный предел накопления золы в сажевом фильтре (FAP)"
"P1434", "P1435" -> "Система FAP: насос присадки Eolys (ADDGO3) / мультиплексная связь с бачком присадки"
"P2452", "P2453", "P1490", "P242F" -> "Система FAP: датчик дифференциального давления или забитый сажевый фильтр"
"P0299", "P2562", "P2563" -> "Турбина Garrett GTC1244VZ: недодув или датчик положения геометрии актуатора"
"P0087", "P0093" -> "Топливная система Continental: низкое давление в рампе (регулятор, фильтр или форсунки)"
"P0263", "P0266", "P0269", "P0272" -> "Пьезофорсунки Siemens/Continental: отклонение баланса / коррекции цилиндра 1/2/3/4"
"P1A9C", "U1134", "U1318" -> "Система Stop & Start (e-HDi): суперконденсатор (DMTC), реверсивный генератор или LIN-связь"
// Робот EGS6 (CFC300P)
"P1755" -> "Робот EGS6: ошибка контроля положения актуатора сцепления (тугой ход выжимного / износ сцепления)"
"P1800" -> "Робот EGS6: незавершенное или неудачное обучение коробки передач / точки схватывания"
"P0868", "P1739", "P1727", "P1728" -> "Робот EGS6: низкое гидравлическое давление в гидроприводе (насос, гидроаккумулятор или утечка масла Tutela CS Speed)"
"P0925", "P1732", "P1733", "P1734" -> "Робот EGS6: ошибка актуатора или датчика выбора/включения передач"
"P0715", "P1711" -> "Робот EGS6: датчик частоты вращения первичного вала КПП"
// Шасси / ESP / Электроручник / CAN IS
"U1208" -> "Шина CAN IS (ESP / EGS6 / FSE): недостоверные данные крутящего момента от ЭБУ двигателя SID807"
"U1213" -> "Шина CAN IS: недостоверные данные скорости от блока ABS/ESP"
"U1218" -> "Шина CAN IS: ошибка данных от блока BSI"
"C1555", "C155A", "C154E" -> "Электроручник FSE: ошибка калибровки натяжения тросов или блокировки механизмов"
else -> "Код неисправности ЭБУ PSA (платформа CAN2004)"
}
}
