// SPDX-License-Identifier: GPL-3.0-only
// Car ticket-guard implementation adapted from GSQZ/qishui-music-api@0.2.2, MIT.
package io.github.currencortex.music.data.qishui

import android.util.Base64
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import java.math.BigInteger
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.SecureRandom
import java.security.Signature
import java.security.spec.ECGenParameterSpec
import java.security.spec.PKCS8EncodedKeySpec

object QishuiProtocol {
    const val USER_AGENT = "LunaOpenSDK/1.0.10"
    const val PREFIX = "api/luna/v1/platform/"
    const val CLIENT_KEY = "aw4bbxfujo741d09"
    const val TOKEN_BASE = "https://open.qishui.com/"
    const val PLATFORM_BASE = "https://open.douyin.com/"
    const val APP_BASE = "https://api.qishui.com/"
    val MEDIA_ID = Regex("[0-9]{1,30}")
    val ACCOUNT_ID = Regex("[^\\s\\u0000-\\u001f\\u007f]{1,512}")

    val common = linkedMapOf(
        "aid" to "765213", "app_id" to "765213", "app_name" to "byte_autoservice_lite",
        "version_code" to "100010", "version_name" to "1.0.10", "channel" to "bydSong",
        "sdk_aid" to "753999", "caller_name" to "luna_open_sdk", "sdk_version_code" to "100000100",
        "sdk_version_name" to "0.0.1", "sdk_channel" to "Test", "vehicle_type" to "BYD",
        "device_brand" to "BYD", "device_type" to "BYD", "device_platform" to "android",
        "resolution" to "1920x1080", "os_version" to "13", "ac" to "wifi",
    )

    data class Guard(val privateKey: String, val csr: String)
    data class ServerGuard(val ticket: String, val tsSign: String, val cert: String)

    fun createDeviceId(random: SecureRandom = SecureRandom()): String =
        BigInteger(64, random).mod(BigInteger("8000000000000000000"))
            .add(BigInteger("1000000000000000000")).toString()

    fun createGuard(): Guard {
        val generator = KeyPairGenerator.getInstance("EC").apply { initialize(ECGenParameterSpec("secp256r1")) }
        val pair = generator.generateKeyPair()
        val subject = sequence(
            set(sequence(oid(byteArrayOf(0x55, 0x04, 0x03)), utf8("bd-ticket-guard"))),
            set(sequence(oid(byteArrayOf(0x55, 0x04, 0x0b)), utf8(""))),
            set(sequence(oid(byteArrayOf(0x55, 0x04, 0x0a)), utf8(""))),
        )
        val info = sequence(integer(byteArrayOf(0)), subject, pair.public.encoded, tagged(0xa0))
        val algorithm = sequence(oid(hex("2a8648ce3d040302")))
        val signature = Signature.getInstance("SHA256withECDSA").run {
            initSign(pair.private)
            update(info)
            sign()
        }
        val request = sequence(info, algorithm, tagged(0x03, byteArrayOf(0), signature))
        val encoded = Base64.encodeToString(request, Base64.NO_WRAP)
        val pem = "-----BEGIN CERTIFICATE REQUEST-----\n" +
            encoded.chunked(64).joinToString("\n") + "\n-----END CERTIFICATE REQUEST-----\n"
        return Guard(Base64.encodeToString(pair.private.encoded, Base64.NO_WRAP),
            Base64.encodeToString(pem.toByteArray(Charsets.UTF_8), Base64.NO_WRAP))
    }

    fun guardHeaders(
        credentials: QishuiCredentials,
        path: String,
        signedTarget: String = signedPath(path),
        mobileToken: Boolean = false,
    ): Map<String, String> {
        require(credentials.guardKey.isNotBlank() && credentials.ticket.isNotBlank() &&
            credentials.guardCert.isNotBlank() && credentials.guardTsSign.isNotBlank())
        val keyBytes = decodeBase64(credentials.guardKey)
        val key = KeyFactory.getInstance("EC").generatePrivate(PKCS8EncodedKeySpec(keyBytes))
        val timestamp = System.currentTimeMillis() / 1000
        val content = "ticket=${credentials.ticket}&path=$signedTarget&timestamp=$timestamp"
        val signature = Signature.getInstance("SHA256withECDSA").run {
            initSign(key)
            update(content.toByteArray(Charsets.UTF_8))
            sign()
        }
        val data = buildJsonObject {
            put("ts_sign", credentials.guardTsSign)
            put("req_content", "ticket,path,timestamp")
            put("req_sign", encodeBase64(signature))
            put("timestamp", timestamp)
        }
        return linkedMapOf<String, String>().apply {
            put("access-token", credentials.ticket)
            if (mobileToken) put("x-tt-token", credentials.ticket)
            put("bd-ticket-guard-version", "1")
            put("bd-ticket-guard-client-cert", credentials.guardCert)
            put("bd-ticket-guard-client-data", encodeBase64(data.toString().toByteArray()))
        }
    }

    internal fun encodeBase64(value: ByteArray): String = Base64.encodeToString(value, Base64.NO_WRAP)
    internal fun decodeBase64(value: String): ByteArray = Base64.decode(value, Base64.DEFAULT)

    internal fun signedPath(path: String): String =
        "/${PREFIX.trim('/')}/${path.trimStart('/')}"

    fun readServerGuard(raw: String?): ServerGuard {
        require(!raw.isNullOrBlank() && raw.length <= 65_536)
        val data = Json.parseToJsonElement(Base64.decode(raw, Base64.DEFAULT).toString(Charsets.UTF_8)).jsonObject
        val ticket = data["ticket"]?.jsonPrimitive?.contentOrNull.orEmpty()
        val tsSign = data["ts_sign"]?.jsonPrimitive?.contentOrNull.orEmpty()
        val cert = data["client_cert"]?.jsonPrimitive?.contentOrNull.orEmpty()
        require(ticket.isNotBlank() && tsSign.isNotBlank() && cert.isNotBlank())
        return ServerGuard(ticket, tsSign,
            if (cert.contains("-----BEGIN")) Base64.encodeToString(cert.toByteArray(), Base64.NO_WRAP) else cert)
    }

    fun expiry(raw: Long?): Long {
        val value = raw ?: 0L
        val result = when {
            value > 1_000_000_000_000L -> value
            value > 1_000_000_000L -> value * 1000
            value > 0L -> System.currentTimeMillis() + value * 1000
            else -> System.currentTimeMillis() + 6 * 60 * 60 * 1000
        }
        require(result > System.currentTimeMillis())
        return result
    }

    private fun sequence(vararg values: ByteArray) = der(0x30, *values)
    private fun set(value: ByteArray) = der(0x31, value)
    private fun integer(value: ByteArray) = der(0x02, value)
    private fun oid(value: ByteArray) = der(0x06, value)
    private fun utf8(value: String) = der(0x0c, value.toByteArray(Charsets.UTF_8))
    private fun tagged(tag: Int, vararg values: ByteArray) = der(tag, *values)
    private fun der(tag: Int, vararg values: ByteArray): ByteArray {
        val value = values.fold(ByteArray(0)) { acc, item -> acc + item }
        val length = when {
            value.size < 128 -> byteArrayOf(value.size.toByte())
            value.size < 256 -> byteArrayOf(0x81.toByte(), value.size.toByte())
            else -> byteArrayOf(0x82.toByte(), (value.size shr 8).toByte(), value.size.toByte())
        }
        return byteArrayOf(tag.toByte()) + length + value
    }
    private fun hex(value: String) = value.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
}
