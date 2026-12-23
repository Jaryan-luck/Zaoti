package com.jaryan.zaoti.ui

import android.content.Context
import android.content.Intent
import android.widget.Toast
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CenterAlignedTopAppBar
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Snackbar
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.net.toUri
import com.jaryan.zaoti.BalanceState
import com.jaryan.zaoti.BillMonthState
import com.jaryan.zaoti.UiState
import com.jaryan.zaoti.ValveController
import com.jaryan.zaoti.api.Bill
import com.jaryan.zaoti.ble.NearbyDevice
import kotlinx.coroutines.delay
import java.time.Instant
import java.time.YearMonth
import java.time.ZoneId
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ValveScreen(controller: ValveController) {
    val state by controller.state.collectAsState()
    val devices by controller.devices.collectAsState()
    val scanning by controller.scanning.collectAsState()
    val deviceNames by controller.deviceNames.collectAsState()
    val bills by controller.bills.collectAsState()
    val balance by controller.balance.collectAsState()

    var phone by rememberSaveable { mutableStateOf("") }
    var code by rememberSaveable { mutableStateOf("") }

    val snackbarHostState = remember { SnackbarHostState() }
    val phoneFocusRequester = remember { FocusRequester() }
    var focusLoginTick by remember { mutableStateOf(0) }

    LaunchedEffect(state.valveOpen) {
        if (state.valveOpen) {
            snackbarHostState.showSnackbar(
                message = "阀门已打开，请用水结束后点「关阀」",
                duration = SnackbarDuration.Long
            )
        }
    }

    Scaffold(
        containerColor = Color.Transparent,
        topBar = {
            CenterAlignedTopAppBar(
                title = { Text("澡替", style = MaterialTheme.typography.titleLarge) },
                colors = TopAppBarDefaults.centerAlignedTopAppBarColors(
                    containerColor = Color.Transparent,
                    titleContentColor = MaterialTheme.colorScheme.primary
                )
            )
        },
        snackbarHost = {
            SnackbarHost(snackbarHostState) { data ->
                Snackbar(
                    snackbarData = data,
                    containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                    contentColor = MaterialTheme.colorScheme.onSurface,
                    actionColor = MaterialTheme.colorScheme.primary,
                    dismissActionContentColor = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    ) { insets ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(insets),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            if (state.busy) {
                item(key = "busy") {
                    LinearProgressIndicator(
                        Modifier.fillMaxWidth(),
                        color = MaterialTheme.colorScheme.secondary
                    )
                }
            }

            if (state.session == null) {
                item(key = "login-banner") {
                    Surface(
                        color = MaterialTheme.colorScheme.secondaryContainer,
                        contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            Modifier.padding(start = 16.dp, end = 8.dp, top = 8.dp, bottom = 8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                "未登录：请先登录账号，登录后才能开阀、关阀和查看账单",
                                style = MaterialTheme.typography.bodyMedium,
                                modifier = Modifier.weight(1f)
                            )
                            TextButton(onClick = { focusLoginTick++ }) {
                                Text(
                                    "去登录",
                                    color = MaterialTheme.colorScheme.onSecondaryContainer
                                )
                            }
                        }
                    }
                }
            }

            item(key = "devices") {
                DeviceSection(
                    devices = devices,
                    deviceNames = deviceNames,
                    scanning = scanning,
                    connectedMac = state.deviceMac,
                    busy = state.busy,
                    loginReady = state.session != null,
                    onScanToggle = {
                        if (scanning) controller.stopScan() else controller.startScan()
                    },
                    onConnect = { controller.connect(it) }
                )
            }

            item(key = "control") {
                ControlSection(
                    state = state,
                    connectedName = deviceNames[state.deviceMac] ?: state.deviceName,
                    onQuery = { controller.query() },
                    onOpen = { controller.openValve() },
                    onClose = { controller.closeValve() },
                    onDisconnect = { controller.disconnect() }
                )
            }

            item(key = "account") {
                AccountSection(
                    state = state,
                    phone = phone,
                    code = code,
                    onPhoneChange = { phone = it },
                    onCodeChange = { code = it },
                    onSendSms = { controller.sendSms(phone) },
                    onLogin = { controller.login(phone, code) },
                    onLogout = { controller.logout() },
                    phoneFocusRequester = phoneFocusRequester,
                    focusLoginTick = focusLoginTick
                )
            }

            item(key = "balance") {
                BalanceSection(
                    state = balance,
                    loggedIn = state.session != null,
                    onRefresh = { controller.loadBalances() }
                )
            }

            item(key = "bills") {
                BillsSection(
                    state = bills,
                    loggedIn = state.session != null,
                    onLoad = { controller.loadBills(it) }
                )
            }

            item(key = "log") {
                LogSection(state.log)
            }
        }
    }
}

@Composable
private fun DeviceSection(
    devices: List<NearbyDevice>,
    deviceNames: Map<String, String>,
    scanning: Boolean,
    connectedMac: String,
    busy: Boolean,
    loginReady: Boolean,
    onScanToggle: () -> Unit,
    onConnect: (NearbyDevice) -> Unit
) {
    Card(Modifier.fillMaxWidth()) {
        Column(
            Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "附近设备",
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.weight(1f)
                )
                if (scanning) {
                    CircularProgressIndicator(
                        Modifier.size(18.dp),
                        color = MaterialTheme.colorScheme.secondary,
                        strokeWidth = 2.dp
                    )
                    Spacer(Modifier.width(8.dp))
                }
                TextButton(onClick = onScanToggle) {
                    Text(if (scanning) "停止" else "重新扫描")
                }
            }

            if (devices.isEmpty()) {
                Text(
                    if (scanning) "正在搜索广播的水控设备…"
                    else "没有发现水控设备。确认设备已上电、蓝牙已开启，再点「重新扫描」。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            devices.forEach { device ->
                HorizontalDivider()
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            deviceNames[device.mac] ?: device.name,
                            style = MaterialTheme.typography.bodyMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            buildString {
                                if (deviceNames[device.mac] != null) {
                                    append(device.name).append(" · ")
                                }
                                append(device.mac).append("   RSSI ").append(device.rssi)
                            },
                            style = MaterialTheme.typography.bodySmall,
                            fontFamily = FontFamily.Monospace,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    if (device.mac == connectedMac) {
                        Text("已连接", color = MaterialTheme.colorScheme.primary)
                    } else {
                        Button(enabled = !busy && loginReady, onClick = { onConnect(device) }) {
                            Text("连接")
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ControlSection(
    state: UiState,
    connectedName: String,
    onQuery: () -> Unit,
    onOpen: () -> Unit,
    onClose: () -> Unit,
    onDisconnect: () -> Unit
) {
    Card(Modifier.fillMaxWidth()) {
        Column(
            Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                if (state.connected) connectedName else "未连接设备",
                style = MaterialTheme.typography.titleMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            if (state.deviceMac.isNotEmpty()) {
                Text(
                    state.deviceMac,
                    style = MaterialTheme.typography.bodySmall,
                    fontFamily = FontFamily.Monospace,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Text(state.status, style = MaterialTheme.typography.bodyMedium)

            if (state.valveOpen) {
                Surface(
                    color = MaterialTheme.colorScheme.secondaryContainer,
                    contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        "阀门已打开，请用水结束后点「关阀」",
                        Modifier.padding(12.dp),
                        style = MaterialTheme.typography.bodyMedium
                    )
                }
            }

            ValveButton(
                valveOpen = state.valveOpen,
                busy = state.busy,
                enabled = state.connected && !state.busy && state.session != null,
                onClick = { if (state.valveOpen) onClose() else onOpen() }
            )

            Row(
                horizontalArrangement = Arrangement.Center,
                modifier = Modifier.fillMaxWidth()
            ) {
                TextButton(
                    enabled = !state.busy && state.connected && !state.valveOpen &&
                        state.session != null,
                    onClick = onQuery
                ) { Text("刷新状态") }
                TextButton(
                    enabled = !state.busy && state.connected && !state.valveOpen,
                    onClick = onDisconnect
                ) { Text("断开") }
            }

            val hint = when {
                state.session == null -> "请先登录账号后再操作"
                !state.connected -> "先在上方连接水控设备"
                state.valveOpen -> "用水结束后点「关阀」"
                else -> ""
            }
            if (hint.isNotEmpty()) {
                Text(
                    hint,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}
@Composable
private fun ValveButton(
    valveOpen: Boolean,
    busy: Boolean,
    enabled: Boolean,
    onClick: () -> Unit
) {
    val container = MaterialTheme.colorScheme.primary
    val content = MaterialTheme.colorScheme.onPrimary
    val ring = if (valveOpen) {
        Modifier.border(2.dp, MaterialTheme.colorScheme.secondary, CircleShape)
    } else {
        Modifier
    }

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
        contentAlignment = Alignment.Center
    ) {
        Box(
            modifier = Modifier
                .size(144.dp)
                .then(ring),
            contentAlignment = Alignment.Center
        ) {
            if (busy) {
                CircularProgressIndicator(
                    modifier = Modifier.fillMaxSize(),
                    strokeWidth = 3.dp,
                    color = MaterialTheme.colorScheme.secondary
                )
            }
            Surface(
                onClick = onClick,
                enabled = enabled,
                shape = CircleShape,
                color = container,
                contentColor = content,
                shadowElevation = if (enabled) 2.dp else 0.dp,
                modifier = Modifier.size(120.dp)
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center
                ) {
                    Text(
                        if (valveOpen) "关阀" else "开阀",
                        style = MaterialTheme.typography.titleLarge
                    )
                    Text(
                        if (valveOpen) "使用中 · 请关阀" else "点此开阀",
                        style = MaterialTheme.typography.labelSmall
                    )
                }
            }
        }
    }
}

@Composable
private fun AccountSection(
    state: UiState,
    phone: String,
    code: String,
    onPhoneChange: (String) -> Unit,
    onCodeChange: (String) -> Unit,
    onSendSms: () -> Unit,
    onLogin: () -> Unit,
    onLogout: () -> Unit,
    phoneFocusRequester: FocusRequester,
    focusLoginTick: Int
) {
    Card(Modifier.fillMaxWidth()) {
        Column(
            Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text("账号", style = MaterialTheme.typography.titleMedium)

            val session = state.session
            if (session == null) {
                LaunchedEffect(focusLoginTick) {
                    if (focusLoginTick > 0) phoneFocusRequester.requestFocus()
                }

                var now by remember { mutableStateOf(System.currentTimeMillis()) }
                LaunchedEffect(state.smsCooldownUntil) {
                    while (true) {
                        now = System.currentTimeMillis()
                        if (now >= state.smsCooldownUntil) break
                        delay(1000)
                    }
                }
                val remainSec =
                    ((state.smsCooldownUntil - now + 999) / 1000).coerceAtLeast(0L)

                OutlinedTextField(
                    value = phone,
                    onValueChange = { onPhoneChange(it.filter(Char::isDigit).take(11)) },
                    label = { Text("手机号") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone),
                    modifier = Modifier
                        .fillMaxWidth()
                        .focusRequester(phoneFocusRequester)
                )
                OutlinedTextField(
                    value = code,
                    onValueChange = { onCodeChange(it.filter(Char::isDigit).take(8)) },
                    label = { Text("验证码") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.fillMaxWidth()
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        onClick = onSendSms,
                        enabled = !state.busy && remainSec == 0L,
                        modifier = Modifier.weight(1f)
                    ) {
                        Text(if (remainSec > 0) "${remainSec}s 后重发" else "发验证码")
                    }
                    Button(
                        onClick = onLogin,
                        enabled = !state.busy,
                        modifier = Modifier.weight(1f)
                    ) { Text("登录") }
                }
                Text(
                    "登录会挤掉其它设备上的同账号会话",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (remainSec > 0) {
                    Text(
                        "验证码已发送，${remainSec}s 内有效",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
            } else {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        "已登录 ${maskPhone(session.telephone)}",
                        modifier = Modifier.weight(1f)
                    )
                    TextButton(onClick = onLogout) { Text("退出") }
                }
            }
        }
    }
}

@Composable
private fun BalanceSection(
    state: BalanceState,
    loggedIn: Boolean,
    onRefresh: () -> Unit
) {
    val context = LocalContext.current
    Card(Modifier.fillMaxWidth()) {
        Column(
            Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "余额",
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.weight(1f)
                )
                TextButton(enabled = loggedIn && !state.loading, onClick = onRefresh) {
                    Text("刷新")
                }
            }

            if (!loggedIn) {
                Text(
                    "登录后可查看一卡通与趣智校园余额",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            } else {
                Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    BalanceItem("一卡通", state.campus, Modifier.weight(1f))
                    BalanceItem("趣智校园", state.wallet, Modifier.weight(1f))
                }
                if (state.loading) {
                    LinearProgressIndicator(
                        Modifier.fillMaxWidth(),
                        color = MaterialTheme.colorScheme.secondary
                    )
                }
                if (state.error.isNotEmpty()) {
                    Text(
                        state.error,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error
                    )
                }
            }

            HorizontalDivider()
            OutlinedButton(
                onClick = { openAlipay(context) },
                modifier = Modifier.fillMaxWidth()
            ) { Text("支付宝充值") }
            Text(
                "打开「趣智校园」支付宝小程序充值",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun BalanceItem(label: String, value: String?, modifier: Modifier = Modifier) {
    val text = value?.let { v ->
        v.toDoubleOrNull()?.let { "¥" + money(it) } ?: "¥$v"
    } ?: "—"
    Column(modifier) {
        Text(
            label,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Text(
            text,
            style = MaterialTheme.typography.headlineSmall,
            fontFamily = FontFamily.Monospace,
            color = MaterialTheme.colorScheme.primary
        )
    }
}

@Composable
private fun BillsSection(
    state: BillMonthState,
    loggedIn: Boolean,
    onLoad: (String) -> Unit
) {
    val currentMonth = remember { YearMonth.now().toString() }
    var month by rememberSaveable { mutableStateOf(currentMonth) }
    var expanded by rememberSaveable { mutableStateOf(false) }

    LaunchedEffect(month, loggedIn) {
        if (loggedIn && state.month != month) onLoad(month)
    }

    Card(Modifier.fillMaxWidth()) {
        Column(
            Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "账单",
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.weight(1f)
                )
                TextButton(enabled = !state.loading, onClick = { onLoad(month) }) {
                    Text("刷新")
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                TextButton(
                    enabled = !state.loading,
                    onClick = { month = YearMonth.parse(month).minusMonths(1).toString() }
                ) { Text("‹") }
                Text(
                    month,
                    style = MaterialTheme.typography.bodyMedium,
                    fontFamily = FontFamily.Monospace,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.weight(1f)
                )
                TextButton(
                    enabled = !state.loading && month < currentMonth,
                    onClick = { month = YearMonth.parse(month).plusMonths(1).toString() }
                ) { Text("›") }
            }

            when {
                !loggedIn -> Text(
                    "登录后可查看账单、消费趋势和月消费",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                state.loading -> Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    CircularProgressIndicator(
                        Modifier.size(16.dp),
                        color = MaterialTheme.colorScheme.secondary,
                        strokeWidth = 2.dp
                    )
                    Text("读取账单…", style = MaterialTheme.typography.bodySmall)
                }

                state.error.isNotEmpty() -> Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        state.error,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.weight(1f)
                    )
                    TextButton(onClick = { onLoad(month) }) { Text("重试") }
                }

                state.loaded -> {
                    Row(verticalAlignment = Alignment.Bottom) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                "月消费",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Text(
                                "¥${money(state.total)}",
                                style = MaterialTheme.typography.headlineSmall,
                                fontFamily = FontFamily.Monospace,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
                        Text(
                            "${state.bills.size} 笔",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }

                    if (state.bills.isNotEmpty()) {
                        DailyTrend(state.bills, month)
                        HorizontalDivider()
                        val shown = if (expanded) state.bills else state.bills.take(8)
                        shown.forEach { BillRow(it) }
                        if (state.bills.size > 8) {
                            TextButton(onClick = { expanded = !expanded }) {
                                Text(if (expanded) "收起" else "显示全部 ${state.bills.size} 笔")
                            }
                        }
                    } else {
                        Text(
                            "本月没有消费记录",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                else -> TextButton(onClick = { onLoad(month) }) { Text("加载账单") }
            }
        }
    }
}

@Composable
private fun DailyTrend(bills: List<Bill>, month: String) {
    val days = remember(month) {
        runCatching { YearMonth.parse(month).lengthOfMonth() }.getOrDefault(31)
    }
    val zone = remember { ZoneId.systemDefault() }
    val totals = remember(bills, days) {
        val arr = DoubleArray(days + 1)
        bills.forEach { bill ->
            if (bill.epochMs > 0) {
                val day = Instant.ofEpochMilli(bill.epochMs).atZone(zone).dayOfMonth
                if (day in 1..days) arr[day] += bill.money
            }
        }
        arr
    }
    val peak = remember(totals) { totals.drop(1).maxOrNull() ?: 0.0 }
    val barColor = MaterialTheme.colorScheme.primary
    val peakColor = MaterialTheme.colorScheme.secondary

    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(
            "每日消费",
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Canvas(Modifier.fillMaxWidth().height(64.dp)) {
            val slot = size.width / days
            val barWidth = (slot * 0.6f).coerceAtLeast(1f)
            for (day in 1..days) {
                val ratio = if (peak > 0) totals[day] / peak else 0.0
                val h = (ratio * (size.height - 2f)).toFloat()
                if (h <= 0f) continue
                drawRoundRect(
                    color = if (totals[day] >= peak) peakColor else barColor,
                    topLeft = Offset((day - 1) * slot + (slot - barWidth) / 2, size.height - h),
                    size = Size(barWidth, h),
                    cornerRadius = CornerRadius(barWidth / 2, barWidth / 2)
                )
            }
        }
        Row {
            Text("1 日", style = MaterialTheme.typography.labelSmall)
            Spacer(Modifier.weight(1f))
            if (peak > 0) {
                Text(
                    "峰值 ¥${money(peak)}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Spacer(Modifier.weight(1f))
            Text("$days 日", style = MaterialTheme.typography.labelSmall)
        }
    }
}

@Composable
private fun BillRow(bill: Bill) {
    Row(
        Modifier.fillMaxWidth().padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                bill.description.ifBlank { "用水消费" },
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                shortDate(bill.date),
                style = MaterialTheme.typography.bodySmall,
                fontFamily = FontFamily.Monospace,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Text(
            "¥${money(bill.money)}",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.primary
        )
    }
}

@Composable
private fun LogSection(log: List<String>) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text("运行日志", style = MaterialTheme.typography.titleSmall)
        Spacer(Modifier.height(2.dp))
        Text(
            text = log.takeLast(40).joinToString("\n").ifEmpty { "（等待操作）" },
            style = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 11.sp),
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

private const val ALIPAY_MINI =
    "alipays://platformapi/startapp?appId=2018090661238647&page=pages%2Frecharge%2Frecharge"

private fun openAlipay(context: Context) {
    val uri = ALIPAY_MINI.toUri()
    val targeted = Intent(Intent.ACTION_VIEW, uri).setPackage("com.eg.android.AlipayGphone")
    val opened = runCatching { context.startActivity(targeted) }.isSuccess ||
        runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, uri)) }.isSuccess
    if (!opened) {
        Toast.makeText(context, "无法打开支付宝，请在支付宝搜索「趣智校园」", Toast.LENGTH_LONG).show()
    }
}

private fun maskPhone(phone: String): String =
    if (phone.length == 11) phone.replaceRange(3, 7, "****") else phone

private fun money(value: Double): String = String.format(Locale.CHINA, "%.2f", value)

private fun shortDate(raw: String): String {
    val v = raw.trim()
    if (v.length >= 16 && v.getOrNull(4) == '-') return v.substring(5, 16)
    if (v.length == 14 && v.all(Char::isDigit)) {
        return "${v.substring(4, 6)}-${v.substring(6, 8)} " +
            "${v.substring(8, 10)}:${v.substring(10, 12)}"
    }
    return v
}
