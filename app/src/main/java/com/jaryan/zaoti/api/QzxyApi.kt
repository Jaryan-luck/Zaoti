package com.jaryan.zaoti.api

import org.json.JSONObject
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.security.MessageDigest
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter

data class Session(
    val loginCode: String = "",
    val userId: String = "",
    val accountId: String = "",
    val projectId: String = "",
    val telephone: String = ""
)

data class RateOrderResult(
    val downData: String,
    val orderNo: String = "",
    val consumeDate: String = ""
)

data class UploadResult(
    val accepted: Boolean,
    val clData: String = "",
    val upMoney: Double? = null,
    val message: String = ""
)

data class Bill(
    val orderId: String,
    val orderNo: String,
    val date: String,
    val epochMs: Long,
    val money: Double,
    val description: String
)

data class ServerOrder(
    val orderNo: String = "",
    val state: Int = -1,
    val preDeductMoney: Double = 0.0
)

object QzxyApi {

    const val BASE = "https://v3-api.china-qzxy.cn"

    private const val CONFIG_KEYS =
        "module_list,advertise_type,question_list,service_phone_list," +
            "banner_list_app,activity_list_app,aliCard_popup_config"

    fun authFields(s: Session, bleCompat: Boolean): Map<String, String> = mapOf(
        "loginCode" to s.loginCode,
        "userId" to s.userId,
        "accountId" to s.accountId,
        "projectId" to s.projectId,
        "telephone" to s.telephone,
        "telPhone" to s.telephone,
        "phoneSystem" to if (bleCompat) "ios" else "android",
        "version" to if (bleCompat) "6.5.34" else "6.5.28"
    )

    private fun encode(v: String): String = URLEncoder.encode(v, "UTF-8")

    private fun query(params: Map<String, String>): String =
        params.entries.joinToString("&") { "${encode(it.key)}=${encode(it.value)}" }

    private fun rawOf(params: Map<String, String?>): String =
        params.keys.sorted().joinToString("") { k -> k + (params[k] ?: "") }

    private fun readAll(stream: InputStream?): String =
        stream?.bufferedReader()?.use { it.readText() } ?: ""

    private fun open(method: String, path: String, projectId: String, body: String? = null): String {
        val conn = (URL(BASE + path).openConnection() as HttpURLConnection).apply {
            requestMethod = method
            connectTimeout = 15_000
            readTimeout = 20_000
            if (projectId.isNotEmpty() && projectId != "0") {
                setRequestProperty("Config-Project", projectId)
                setRequestProperty("Config-Keys", CONFIG_KEYS)
            }
            setRequestProperty("User-Agent", "okhttp/4.12.0")
            if (body != null) {
                doOutput = true
                setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
            }
        }
        if (body != null) {
            conn.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
        }
        val code = conn.responseCode
        val text = if (code in 200..299) readAll(conn.inputStream) else readAll(conn.errorStream)
        conn.disconnect()
        return text
    }

    fun get(path: String, params: Map<String, String>, projectId: String): String =
        open("GET", path + "?" + query(params), projectId)

    fun post(path: String, params: Map<String, String>, projectId: String): String =
        open("POST", path, projectId, query(params))

    fun deviceInfo(session: Session, mac: String): JSONObject? {
        val json = get(
            "/device/info/mac",
            authFields(session, false) + mapOf("macAddress" to mac),
            session.projectId
        )
        val obj = JSONObject(json)
        return if (obj.optBoolean("success")) obj.optJSONObject("data") else null
    }

    fun rateOrder(
        session: Session,
        mac: String,
        deviceId: String,
        macType: String,
        bigTypeId: String,
        smallTypeId: String,
        protocolType: String,
        randomNumber: String,
        xfModel: String = "0"
    ): RateOrderResult? {
        val signature = KlcxkjSigner.signParams(
            session.loginCode,
            rawOf(
                mapOf(
                    "telephone" to session.telephone,
                    "deviceId" to deviceId,
                    "xfModel" to xfModel,
                    "randomNumber" to randomNumber.lowercase()
                )
            )
        ) ?: return null

        val json = post(
            "/order/downRate/bluetooth/rateOrder",
            mapOf(
                "deviceId" to deviceId,
                "macAddress" to mac.replace(":", "").uppercase(),
                "macType" to macType,
                "bigTypeId" to bigTypeId,
                "smallTypeId" to smallTypeId,
                "protocolType" to protocolType,
                "randomNumber" to randomNumber.lowercase(),
                "xfModel" to xfModel,
                "signature" to signature
            ) + authFields(session, true),
            session.projectId
        )

        val obj = JSONObject(json)
        if (!obj.optBoolean("success")) return null
        val d = obj.optJSONObject("data") ?: return null
        val down = d.optString("downData")
        if (down.isEmpty()) return null
        return RateOrderResult(
            downData = down,
            orderNo = d.optString("orderNo").ifEmpty { d.optString("liquidOrderNo") },
            consumeDate = d.optString("consumeDate")
        )
    }

    fun uploadBluetoothData(
        session: Session,
        protocolType: String,
        randomNumber: String,
        xfData: String
    ): UploadResult {
        val xf = xfData.lowercase()
        val signature = KlcxkjSigner.signParams(
            session.loginCode,
            rawOf(
                mapOf(
                    "loginCode" to session.loginCode,
                    "telephone" to session.telephone,
                    "xfData" to xf
                )
            )
        ) ?: return UploadResult(false, message = "签名失败")

        val json = post(
            "/order/upload/bluetooth/data",
            mapOf(
                "protocolType" to protocolType,
                "randomNumber" to randomNumber.lowercase(),
                "xfData" to xf,
                "signature" to signature
            ) + authFields(session, true),
            session.projectId
        )
        val obj = JSONObject(json)
        val code = obj.optInt("errorCode", 0)
        val data = obj.optJSONObject("data")
        val accepted = obj.optBoolean("success") || code in setOf(0, 206, 209)
        val ok = accepted && (data != null || code == 206 || code == 209)
        return UploadResult(
            accepted = ok,
            clData = data?.optString("clData").orEmpty(),
            // 服务端金额字段单位是厘（0.03 元 = 30），统一换算成元
            upMoney = (
                data?.optString("upMoney")?.toDoubleOrNull()
                    ?: data?.optString("consumeMoney")?.toDoubleOrNull()
                )?.div(1000.0),
            message = obj.optString("errorMessage").ifEmpty { if (ok) "" else "上传被拒（$code）" }
        )
    }

    fun failBluetoothOrder(session: Session, consumeDate: String): Boolean {
        if (consumeDate.isBlank()) return false
        val signature = KlcxkjSigner.signParams(
            session.loginCode,
            rawOf(
                mapOf(
                    "consumeDate" to consumeDate,
                    "loginCode" to session.loginCode,
                    "telephone" to session.telephone
                )
            )
        ) ?: return false
        val json = post(
            "/order/upload/bluetooth/fail",
            mapOf("consumeDate" to consumeDate, "signature" to signature) +
                authFields(session, true),
            session.projectId
        )
        return runCatching { JSONObject(json).optBoolean("success") }.getOrDefault(false)
    }

    // 服务端对账
    fun activeOrder(session: Session, snCode: String): ServerOrder? {
        if (snCode.isBlank()) return null
        val json = post(
            "/order/tcpDevice/query/rateOrder/using",
            mapOf("xfModel" to "0", "snCode" to snCode) + authFields(session, false),
            session.projectId
        )
        val obj = JSONObject(json)
        if (!obj.optBoolean("success")) return null
        val d = obj.optJSONObject("data") ?: return null
        val no = d.optString("orderNo")
        if (no.isBlank() || no == "0") return null
        return ServerOrder(orderNo = no, state = d.optInt("state", -1))
    }

    fun downRateResult(session: Session, snCode: String): ServerOrder? {
        if (snCode.isBlank()) return null
        val json = post(
            "/order/tcpDevice/query/downRateResult",
            mapOf("snCode" to snCode) + authFields(session, false),
            session.projectId
        )
        val obj = JSONObject(json)
        if (!obj.optBoolean("success")) return null
        val d = obj.optJSONObject("data") ?: return null
        return ServerOrder(
            orderNo = d.optString("orderNo"),
            state = d.optInt("state", -1),
            // 单位厘
            preDeductMoney = d.optDouble("preDeductMoney", 0.0) / 1000.0
        )
    }

    fun consumeResult(session: Session, snCode: String, orderNo: String): Double? {
        if (snCode.isBlank() || orderNo.isBlank()) return null
        val json = post(
            "/order/consumeOrder/result/query",
            mapOf("snCode" to snCode, "orderNo" to orderNo) + authFields(session, false),
            session.projectId
        )
        val obj = JSONObject(json)
        if (!obj.optBoolean("success")) return null
        val d = obj.optJSONObject("data") ?: return null
        val raw = d.optString("consumeMoney").toDoubleOrNull()
            ?: d.optString("consumeMoneyStr").toDoubleOrNull()
            ?: return null
        return raw / 1000.0
    }

    fun billList(session: Session, month: String): List<Bill>? {
        val json = get(
            "/order/query/account/bill/list",
            authFields(session, false) + mapOf(
                "month" to month,
                "billRequestType" to "2"
            ),
            session.projectId
        )
        val obj = JSONObject(json)
        if (!obj.optBoolean("success")) return null
        val arr = obj.optJSONArray("data") ?: return emptyList()

        val out = mutableListOf<Bill>()
        for (i in 0 until arr.length()) {
            val row = arr.optJSONObject(i) ?: continue
            val nonConsumption = listOf(
                "rechargeBillDTO", "refundBillDTO", "monthCardBillDTO", "laundryBillDTO"
            )
            if (nonConsumption.any { row.has(it) && !row.isNull(it) }) continue

            val dto = row.optJSONObject("consumeBillDTO") ?: continue
            val date = listOf("consumeDate", "dealDate", "createTime")
                .map { dto.optString(it) }
                .firstOrNull { it.isNotBlank() } ?: continue

            val ordinary = dto.optString("consumeMoney").toDoubleOrNull() ?: 0.0
            val third = dto.optString("thirdTradeMoney").toDoubleOrNull() ?: 0.0
            val money = if (ordinary == 0.0 && third > 0) third else ordinary

            val rawDesc = dto.optString("description")
                .ifBlank { dto.optString("deviceDescription") }
            out += Bill(
                orderId = dto.optString("orderId"),
                orderNo = dto.optString("orderNo"),
                date = date,
                epochMs = parseBillDate(date),
                money = money,
                description = rawDesc.substringAfter(":").ifBlank { rawDesc }
            )
        }
        return out
            .distinctBy { it.orderNo.ifBlank { it.orderId } + it.date }
            .sortedWith(compareByDescending<Bill> { it.epochMs }.thenByDescending { it.date })
    }

    private fun parseBillDate(value: String): Long {
        val v = value.trim()
        if (v.isEmpty()) return 0
        val zone = ZoneId.systemDefault()
        if (v.length == 14 && v.all(Char::isDigit)) {
            return runCatching {
                LocalDateTime.of(
                    v.substring(0, 4).toInt(), v.substring(4, 6).toInt(),
                    v.substring(6, 8).toInt(), v.substring(8, 10).toInt(),
                    v.substring(10, 12).toInt(), v.substring(12, 14).toInt()
                ).atZone(zone).toInstant().toEpochMilli()
            }.getOrDefault(0)
        }
        val patterns = listOf(
            "uuuu-MM-dd HH:mm:ss",
            "uuuu-MM-dd'T'HH:mm:ss",
            "uuuu-MM-dd HH:mm:ss.SSS",
            "uuuu-MM-dd HH:mm",
            "uuuu-MM-dd"
        )
        for (p in patterns) {
            runCatching {
                return LocalDateTime.parse(v, DateTimeFormatter.ofPattern(p))
                    .atZone(zone).toInstant().toEpochMilli()
            }
        }
        return 0
    }

    private fun md5Hex(s: String): String =
        MessageDigest.getInstance("MD5").digest(s.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }

    fun smsSecret(telephone: String): String {
        require(telephone.length == 11) { "需要 11 位手机号" }
        return md5Hex(telephone.take(3) + telephone.takeLast(4) + "klcx")
    }

    fun sendSmsCode(telephone: String): String {
        val json = get(
            "/user/verification/code/get",
            mapOf(
                "telephone" to telephone,
                "secret" to smsSecret(telephone),
                "typeId" to "3",
                "platform" to "1"
            ),
            "0"
        )
        val obj = JSONObject(json)
        return if (obj.optBoolean("success")) "" else obj.optString("errorMessage")
    }

    fun loginBySms(telephone: String, smsCode: String): Session? {
        val json = post(
            "/user/registerAndLogin",
            mapOf(
                "telephone" to telephone,
                "smsCode" to smsCode,
                "type" to "5",
                "phoneSystem" to "android",
                "version" to "6.5.28"
            ),
            "0"
        )
        val obj = JSONObject(json)
        if (!obj.optBoolean("success")) return null
        val d = obj.optJSONObject("data") ?: return null
        val acc = d.optJSONObject("userAccount")
        return Session(
            loginCode = d.optString("loginCode"),
            userId = d.optString("userId"),
            accountId = acc?.optString("accountId").orEmpty(),
            projectId = acc?.optString("projectId").orEmpty(),
            telephone = d.optString("telephone")
        )
    }

    fun walletBalance(session: Session): String? {
        val json = get("/account/wallet", authFields(session, false), session.projectId)
        val obj = JSONObject(json)
        if (!obj.optBoolean("success")) return null
        val d = obj.optJSONObject("data") ?: return null
        /** money 元 accountRealMoney 厘 **/
        d.optString("money").takeIf { it.isNotBlank() }?.let { return it }
        val raw = d.optDouble("accountRealMoney", Double.NaN)
        return if (raw.isFinite()) {
            String.format(java.util.Locale.US, "%.3f", raw / 1000.0)
        } else null
    }

    fun campusBalance(session: Session): String? {
        val json = get("/settlement/campus/userInfo", authFields(session, false), session.projectId)
        val obj = JSONObject(json)
        if (!obj.optBoolean("success")) return null
        val d = obj.optJSONObject("data") ?: return null
        if (d.optInt("signStatus", -1) == 0) return null
        return d.optString("amount").takeIf { it.isNotBlank() }
    }
}
