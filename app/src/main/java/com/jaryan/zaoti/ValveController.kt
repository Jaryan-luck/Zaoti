package com.jaryan.zaoti

import android.content.Context
import com.jaryan.zaoti.api.Bill
import com.jaryan.zaoti.api.KlcxkjCrypto
import com.jaryan.zaoti.api.QzxyApi
import com.jaryan.zaoti.api.Session
import com.jaryan.zaoti.api.UploadResult
import com.jaryan.zaoti.ble.BleConnectResult
import com.jaryan.zaoti.ble.BleController
import com.jaryan.zaoti.ble.BleFrame
import com.jaryan.zaoti.ble.BleScanner
import com.jaryan.zaoti.ble.DeviceQueryState
import com.jaryan.zaoti.ble.NearbyDevice
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.time.YearMonth
import java.util.Date
import java.util.Locale

data class UiState(
    val connected: Boolean = false,
    val valveOpen: Boolean = false,
    val busy: Boolean = false,
    val status: String = "未连接",
    val deviceName: String = "",
    val deviceMac: String = "",
    val session: Session? = null,
    val smsCooldownUntil: Long = 0L,
    val log: List<String> = emptyList()
)

data class BillMonthState(
    val month: String = "",
    val bills: List<Bill> = emptyList(),
    val loading: Boolean = false,
    val loaded: Boolean = false,
    val error: String = ""
) {
    val total: Double get() = bills.sumOf { it.money }
}

data class BalanceState(
    val campus: String? = null,
    val wallet: String? = null,
    val loading: Boolean = false,
    val loaded: Boolean = false,
    val error: String = ""
)

class ValveController(context: Context) {

    private val appContext = context.applicationContext
    private val ble = BleController(appContext)
    private val scanner = BleScanner(appContext)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private val _state = MutableStateFlow(UiState())
    val state: StateFlow<UiState> = _state.asStateFlow()

    val devices: StateFlow<List<NearbyDevice>> = scanner.devices
    val scanning: StateFlow<Boolean> = scanner.scanning

    private val nameCache = mutableMapOf<String, String>()
    private val nameQueried = mutableSetOf<String>()
    private val _deviceNames = MutableStateFlow<Map<String, String>>(emptyMap())
    val deviceNames: StateFlow<Map<String, String>> = _deviceNames.asStateFlow()

    private val _bills = MutableStateFlow(BillMonthState())
    val bills: StateFlow<BillMonthState> = _bills.asStateFlow()
    private var billJob: Job? = null

    private val _balance = MutableStateFlow(BalanceState())
    val balance: StateFlow<BalanceState> = _balance.asStateFlow()
    private var balanceJob: Job? = null

    private data class PendingOrder(
        val orderNo: String,
        val consumeDate: String,
        val mac: String,
        val snCode: String = ""
    )

    private var pendingOrder: PendingOrder? = null
    private val pendingPrefs =
        appContext.getSharedPreferences("pending_order", Context.MODE_PRIVATE)

    private fun setPending(p: PendingOrder?) {
        pendingOrder = p
        pendingPrefs.edit().apply {
            if (p == null) {
                clear()
            } else {
                putString("orderNo", p.orderNo)
                    .putString("consumeDate", p.consumeDate)
                    .putString("mac", p.mac)
                    .putString("snCode", p.snCode)
            }
        }.apply()
    }

    private fun restorePending(): PendingOrder? {
        val consumeDate = pendingPrefs.getString("consumeDate", "").orEmpty()
        if (consumeDate.isEmpty()) return null
        return PendingOrder(
            orderNo = pendingPrefs.getString("orderNo", "").orEmpty(),
            consumeDate = consumeDate,
            mac = pendingPrefs.getString("mac", "").orEmpty(),
            snCode = pendingPrefs.getString("snCode", "").orEmpty()
        )
    }

    init {
        pendingOrder = restorePending()
        scope.launch {
            scanner.devices.collect { resolveNames(it) }
        }
    }

    private fun log(msg: String) {
        val ts = SimpleDateFormat("HH:mm:ss", Locale.US).format(Date())
        _state.update { s -> s.copy(log = (s.log + "$ts  $msg").takeLast(200)) }
    }

    private fun setStatus(s: String) = _state.update { it.copy(status = s) }

    private fun applyDeviceState(st: DeviceQueryState) {
        setStatus(describe(st))
        if (st.state == 1) _state.update { it.copy(valveOpen = true) }
    }

    private fun resolveNames(devices: List<NearbyDevice>) {
        val session = _state.value.session ?: return
        devices.forEach { device ->
            if (!nameQueried.add(device.mac)) return@forEach
            scope.launch {
                val info = withContext(Dispatchers.IO) {
                    runCatching { QzxyApi.deviceInfo(session, device.mac) }.getOrNull()
                }
                val name = info?.optString("deviceName")?.takeIf { it.isNotBlank() }
                    ?: return@launch
                nameCache[device.mac] = name
                _deviceNames.value = nameCache.toMap()
                if (_state.value.deviceMac == device.mac) {
                    _state.update { it.copy(deviceName = name) }
                }
                log("设备名：$name")
            }
        }
    }

    private fun runOp(block: suspend () -> Unit) {
        scope.launch {
            if (_state.value.busy) return@launch
            _state.update { it.copy(busy = true) }
            try {
                block()
            } catch (t: Throwable) {
                log("异常：${t.javaClass.simpleName}: ${t.message ?: ""}")
            } finally {
                _state.update { it.copy(busy = false) }
            }
        }
    }

    fun startScan() {
        if (!scanner.isBluetoothOn) {
            setStatus("蓝牙未开启")
            log("蓝牙未开启，无法扫描")
            return
        }
        log("搜索广播设备…")
        scanner.start()
    }

    fun stopScan() = scanner.stop()

    fun connect(device: NearbyDevice) = runOp {
        scanner.stop()
        log("连接 ${device.name}（${device.mac}）…")
        when (val r = ble.connect(device.mac)) {
            BleConnectResult.Ready -> {
                _state.update {
                    it.copy(
                        connected = true,
                        valveOpen = false,
                        deviceName = nameCache[device.mac] ?: device.name,
                        deviceMac = device.mac
                    )
                }
                setStatus("已连接")
                log("已连接，通知已开启")
                resolveNames(listOf(device))
                val st = ble.query()
                if (st == null) {
                    log("状态查询失败")
                } else {
                    applyDeviceState(st)
                    recoverPending(_state.value.session, st, device.mac)
                }
            }
            BleConnectResult.NoService -> {
                _state.update { it.copy(connected = false) }
                setStatus("不是水控设备")
                log("没有 FF00/FF01/FF02 服务")
            }
            is BleConnectResult.Failed -> {
                _state.update { it.copy(connected = false) }
                setStatus("连接失败")
                log(r.reason)
            }
        }
    }

    fun disconnect() = runOp {
        ble.disconnect()
        _state.update {
            it.copy(connected = false, valveOpen = false, deviceName = "", deviceMac = "")
        }
        setStatus("未连接")
        log("已断开")
    }

    fun query() = runOp {
        val st = ble.query()
        if (st == null) log("状态查询失败") else applyDeviceState(st)
    }

    fun sendSms(telephone: String) = runOp {
        if (telephone.length != 11) {
            log("手机号要 11 位")
            return@runOp
        }
        log("发送验证码到 $telephone …")
        val err = withContext(Dispatchers.IO) {
            runCatching { QzxyApi.sendSmsCode(telephone) }.getOrElse { it.message ?: "网络异常" }
        }
        if (err.isEmpty()) {
            _state.update { it.copy(smsCooldownUntil = System.currentTimeMillis() + 60_000L) }
            log("验证码已发送，60 秒内有效")
        } else {
            _state.update { it.copy(smsCooldownUntil = 0L) }
            log("发码失败：$err")
        }
    }

    fun login(telephone: String, smsCode: String) = runOp {
        if (telephone.length != 11) {
            log("手机号要 11 位")
            return@runOp
        }
        if (smsCode.isBlank()) {
            log("先填验证码")
            return@runOp
        }
        log("登录 $telephone …")
        val s = withContext(Dispatchers.IO) { QzxyApi.loginBySms(telephone, smsCode) }
        if (s == null) {
            log("登录失败（验证码错误或已过期）")
            return@runOp
        }
        _state.update { it.copy(session = s) }
        log("登录成功")
        nameQueried.clear()
        resolveNames(scanner.devices.value)
        loadBills(YearMonth.now().toString())
        loadBalances()
        if (pendingOrder != null) log("发现未完成订单，连接设备后可结算或作废")
    }

    fun logout() {
        billJob?.cancel()
        _bills.value = BillMonthState()
        balanceJob?.cancel()
        _balance.value = BalanceState()
        _state.update { it.copy(session = null) }
        log("已退出账号")
    }

    fun loadBalances() {
        val session = _state.value.session
        if (session == null) {
            log("先登录再查余额")
            return
        }
        balanceJob?.cancel()
        _balance.value = _balance.value.copy(loading = true, error = "")
        balanceJob = scope.launch {
            val pair = withContext(Dispatchers.IO) {
                val campus = runCatching { QzxyApi.campusBalance(session) }.getOrNull()
                val wallet = runCatching { QzxyApi.walletBalance(session) }.getOrNull()
                campus to wallet
            }
            _balance.value = BalanceState(
                campus = pair.first,
                wallet = pair.second,
                loading = false,
                loaded = true,
                error = if (pair.first == null && pair.second == null) "余额获取失败" else ""
            )
        }
    }

    fun loadBills(month: String) {
        val session = _state.value.session
        if (session == null) {
            log("先登录再查账单")
            return
        }
        billJob?.cancel()
        _bills.value = BillMonthState(month = month, loading = true)
        billJob = scope.launch {
            val list = withContext(Dispatchers.IO) {
                runCatching { QzxyApi.billList(session, month) }.getOrNull()
            }
            _bills.value = if (list == null) {
                BillMonthState(month = month, loaded = true, error = "账单获取失败")
            } else {
                BillMonthState(month = month, bills = list, loaded = true)
            }
        }
    }

    fun refreshBills() {
        val month = _bills.value.month
        if (month.isNotEmpty()) loadBills(month)
    }

    fun openValve() = runOp {
        val session = _state.value.session
        if (session == null) {
            log("先登录账号再开阀")
            return@runOp
        }
        val mac = _state.value.deviceMac
        if (!_state.value.connected || mac.isEmpty()) {
            log("先连接水控设备")
            return@runOp
        }
        val st = ble.query()
        if (st == null) {
            log("读不到设备状态")
            return@runOp
        }
        if (st.state != 0) {
            log("设备不空闲（state=${st.state}），先关阀或等自动关停")
            return@runOp
        }
        val pending = pendingOrder
        if (pending != null && (pending.mac.isEmpty() || pending.mac == mac)) {
            log("上一笔订单还没结算，先点「关阀」完成结算")
            return@runOp
        }
        val info = withContext(Dispatchers.IO) { QzxyApi.deviceInfo(session, mac) }
        if (info == null) {
            log("设备信息获取失败（会话过期？）")
            return@runOp
        }
        val deviceId = info.optString("deviceId")
        val bigTypeId = info.optString("bigTypeId")
        val smallTypeId = info.optString("smallTypeId")
        val snCode = info.optString("snCode")

        val active = withContext(Dispatchers.IO) {
            runCatching { QzxyApi.activeOrder(session, snCode) }.getOrNull()
        }
        if (active != null && active.orderNo.isNotBlank() && active.state != 0) {
            log("设备上已有进行中的订单（${active.orderNo}），先点「关阀」结算")
            return@runOp
        }

        val rate = withContext(Dispatchers.IO) {
            QzxyApi.rateOrder(
                session = session,
                mac = mac,
                deviceId = deviceId,
                macType = macType(st.devType, st.a1),
                bigTypeId = bigTypeId,
                smallTypeId = smallTypeId,
                protocolType = st.protocolType,
                randomNumber = st.randomNumber
            )
        }
        if (rate == null) {
            log("申请费率包失败")
            return@runOp
        }
        setPending(PendingOrder(rate.orderNo, rate.consumeDate, mac, snCode))

        val bytes = BleFrame.fromHex(rate.downData)
        if (bytes == null) {
            log("费率包不是合法 hex")
            return@runOp
        }
        val ok = ble.writeRate(bytes)
        if (ok) {
            _state.update { it.copy(valveOpen = true) }
            val no = rate.orderNo.takeIf { it.isNotEmpty() }?.let { "（订单 $it）" }.orEmpty()
            log("0x21 已接受，阀门应已打开$no")
            val confirmed = withContext(Dispatchers.IO) {
                runCatching { QzxyApi.downRateResult(session, snCode) }.getOrNull()
            }
            if (confirmed != null) {
                if (pendingOrder?.orderNo.isNullOrBlank() && confirmed.orderNo.isNotBlank()) {
                    pendingOrder?.let { setPending(it.copy(orderNo = confirmed.orderNo)) }
                }
                log("服务端确认：state=${confirmed.state} 预扣=${confirmed.preDeductMoney}")
            }
        } else {
            log("0x21 被设备拒绝")
        }
        delay(800)
        ble.query()?.let { applyDeviceState(it) }
    }

    fun closeValve() = runOp {
        if (!_state.value.connected) {
            log("先连接水控设备")
            return@runOp
        }
        val session = _state.value.session
        val closed = ble.closeValve()
        if (!closed) {
            log("0x22 未获确认")
            if (session != null && reportFail(session, "关阀未确认")) setPending(null)
            ble.query()?.let { setStatus(describe(it)) }
            return@runOp
        }
        log("0x22 已关阀")
        _state.update { it.copy(valveOpen = false) }
        if (session == null) {
            log("未登录，跳过结算（设备记录留给下次连接）")
            ble.query()?.let { setStatus(describe(it)) }
            return@runOp
        }
        settleAfterClose(session)
    }

    private suspend fun settleAfterClose(session: Session) {
        ble.disconnect()
        _state.update { it.copy(connected = false) }
        delay(600)
        var reconnected = false
        repeat(2) {
            if (!reconnected) {
                reconnected = ble.connect(_state.value.deviceMac) is BleConnectResult.Ready
                if (!reconnected) delay(500)
            }
        }
        if (!reconnected) {
            log("结算待完成：重连失败，下次连接后再试")
            return
        }
        _state.update { it.copy(connected = true) }
        log("已重连，开始结算")

        var st: DeviceQueryState? = null
        for (i in 1..3) {
            st = ble.query(4_000)
            if (st != null) break
            if (i < 3) delay(600)
        }
        var polls = 0
        while (st != null && st.state == 1 && polls < 4) {
            polls++
            delay(600)
            st = ble.query(4_000) ?: st
        }
        val state = st
        if (state == null) {
            log("结算待完成：读不到设备状态")
            return
        }
        setStatus(describe(state))
        if (state.state == 0) {
            val pending = pendingOrder
            if (pending == null) {
                log("设备已空闲，无需结算")
            } else {
                val amount = withContext(Dispatchers.IO) {
                    runCatching { QzxyApi.consumeResult(session, pending.snCode, pending.orderNo) }
                        .getOrNull()
                }
                if (amount != null && amount > 0) {
                    log("服务端已记账 ¥${String.format(Locale.CHINA, "%.2f", amount)}，保留订单")
                    setPending(null)
                } else if (reportFail(session, "设备无消费记录")) {
                    setPending(null)
                }
            }
            return
        }
        log("设备有遗留记录（state=${state.state}），采集结算…")
        if (settleRecord(session, state)) {
            val p = pendingOrder
            if (p != null) {
                val amount = withContext(Dispatchers.IO) {
                    runCatching { QzxyApi.consumeResult(session, p.snCode, p.orderNo) }.getOrNull()
                }
                if (amount != null) {
                    log("服务端结算金额 ¥${String.format(Locale.CHINA, "%.2f", amount)}")
                }
            }
            setPending(null)
        } else if (reportFail(session, "结算未完成")) {
            setPending(null)
        }
        delay(300)
        ble.query()?.let { setStatus(describe(it)) }
        loadBalances()
        delay(1200)
        refreshBills()
    }

    private suspend fun settleRecord(session: Session, state: DeviceQueryState): Boolean {
        val payload = ble.collect()
        if (payload == null || payload.size < CONSUMPTION_MIN_BYTES ||
            (payload[0].toInt() and 0xFF) != ACK_OK
        ) {
            log("0x85 采集失败或数据无效（${payload?.size ?: 0}B）")
            return false
        }
        val xfData = BleFrame.toHex(payload).lowercase()
        val upload = withContext(Dispatchers.IO) {
            runCatching {
                QzxyApi.uploadBluetoothData(
                    session = session,
                    protocolType = state.protocolType,
                    randomNumber = state.randomNumber,
                    xfData = xfData
                )
            }.getOrElse { UploadResult(false, message = it.message ?: "网络异常") }
        }
        if (!upload.accepted) {
            log("结算上传失败：${upload.message}")
            return false
        }
        val money = upload.upMoney
            ?.let { "，金额 ¥" + String.format(Locale.CHINA, "%.2f", it) }
            .orEmpty()
        log("结算上传成功$money")

        val plain = KlcxkjCrypto.decryptByAes(upload.clData)
        val dataHex = plain
            ?.let { if ('-' in it) it.substringAfter("-") else it }
            ?.takeIf { it.isNotBlank() }
        val back = dataHex?.let { BleFrame.fromHex(it) }
        when {
            back == null || back.isEmpty() -> log("写回数据无效（服务端已记账）")
            !ble.writeBack(back) -> log("0x86 写回应答未确认（服务端已记账）")
            else -> log("0x86 已写回，设备记录已清")
        }
        return true
    }

    private suspend fun recoverPending(session: Session?, st: DeviceQueryState, mac: String) {
        val p = pendingOrder ?: return
        if (p.mac.isNotEmpty() && p.mac != mac) return
        if (st.state == 0) {
            if (session == null) {
                log("有一笔未完成订单，登录后可作废")
            } else {
                val amount = withContext(Dispatchers.IO) {
                    runCatching { QzxyApi.consumeResult(session, p.snCode, p.orderNo) }.getOrNull()
                }
                if (amount != null && amount > 0) {
                    log("服务端已记账 ¥${String.format(Locale.CHINA, "%.2f", amount)}，保留订单")
                    setPending(null)
                } else if (reportFail(session, "设备空闲")) {
                    setPending(null)
                }
            }
        } else {
            log("设备有未结算记录（state=${st.state}），点「关阀」完成结算")
        }
    }

    private suspend fun reportFail(session: Session, reason: String): Boolean {
        val consumeDate = pendingOrder?.consumeDate.orEmpty()
        if (consumeDate.isEmpty()) {
            log("跳过失败上报：没有 consumeDate（$reason）")
            return false
        }
        val ok = withContext(Dispatchers.IO) {
            runCatching { QzxyApi.failBluetoothOrder(session, consumeDate) }.getOrDefault(false)
        }
        log(if (ok) "已上报失败订单（$reason）" else "失败订单上报未成功（$reason）")
        return ok
    }

    companion object {
        private const val CONSUMPTION_MIN_BYTES = 42
        private const val ACK_OK = 0x80

        fun describe(st: DeviceQueryState): String =
            "state=${st.state} · 协议=${st.protocolType.ifEmpty { "-" }} · " +
                "随机数=${st.randomNumber} · 类型=${st.devType}/${st.a1}"

        fun macType(devType: Int, a1: Int): String =
            String.format("%02x%02x", devType and 0xFF, a1 and 0xFF)
    }
}
