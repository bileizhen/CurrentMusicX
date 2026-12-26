package io.github.currencortex.music.data.effects

import android.content.Context
import io.github.currencortex.music.core.media.KugouEngineLibraries
import io.github.currencortex.music.core.media.KugouNativeEngine
import io.github.currencortex.music.core.media.KugouOriginalPreset
import io.github.currencortex.music.core.network.ApiException
import io.github.currencortex.music.core.network.ErrorKind
import io.github.currencortex.music.data.kugou.KugouMusicRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import okhttp3.CookieJar
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import kotlin.math.max

internal data class KugouEffectEntitlement(
    val allowed: Boolean,
    val message: String? = null,
    val expiresAtMs: Long? = null,
    /** The check itself did not complete, so this is no verdict on the account's membership. */
    val unverified: Boolean = false,
)

/** Finds [rawId] in the first lookup that has it; a miss only counts when every lookup answered. */
internal suspend fun findSavedOnlineEffect(
    rawId: String,
    lookups: List<suspend () -> List<KugouOnlineSoundEffect>>,
): KugouOnlineSoundEffect? {
    var failure: Exception? = null
    for (lookup in lookups) {
        try {
            lookup().firstOrNull { it.id == rawId }?.let { return it }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            failure = failure ?: error
        }
    }
    failure?.let { throw it }
    return null
}

/**
 * Fetches official Kugou sound-effect catalogs, checks live Kugou account VIP/SVIP entitlement,
 * and downloads + caches preset artifacts (`.vpf`, `.irs`, `ViPERCreativeCore` `.xml`/`.zip`, DTS libs).
 */
internal class KugouSoundEffectsRepository(
    private val context: Context,
    private val kugou: KugouMusicRepository,
    baseHttpClient: OkHttpClient,
    private val nowMs: () -> Long = System::currentTimeMillis,
) {
    private val presetHttpClient: OkHttpClient = baseHttpClient.newBuilder()
        .cookieJar(CookieJar.NO_COOKIES)
        .followRedirects(false)
        .followSslRedirects(false)
        .build()

    private val json = Json { ignoreUnknownKeys = true }

    @Volatile
    private var cachedOnlineEffects: Map<String, KugouOnlineSoundEffect> = emptyMap()

    @Volatile
    private var cachedOfficialIcons: Map<String, String> = emptyMap()

    fun findOnlineByChoiceId(choiceId: String): KugouOnlineSoundEffect? {
        val rawId = choiceId.removePrefix("online:")
        return cachedOnlineEffects[rawId]
    }

    /** Null means the effect is gone; throws when the catalog could not be read. */
    suspend fun resolveSaved(saved: io.github.currencortex.music.data.settings.SavedKugouSoundEffect): KugouEffectChoice? {
        KugouSoundEffect.byId(saved.effectId)?.let { return KugouEffectChoice.BuiltIn(it) }
        if (!saved.effectId.startsWith("online:")) return null
        findOnlineByChoiceId(saved.effectId)?.let { return KugouEffectChoice.Online(it) }
        val rawId = saved.effectId.removePrefix("online:")
        val found = findSavedOnlineEffect(
            rawId,
            listOf({ search(saved.name, page = 1, pageSize = 20) }, { vipSoundList() }, { dtsList() }),
        )
        return found?.let(KugouEffectChoice::Online)
    }

    suspend fun verifyEntitlement(privilege: Int): KugouEffectEntitlement {
        if (privilege <= 0) return KugouEffectEntitlement(allowed = true)
        val account = kugou.state.value
        if (!account.loggedIn) {
            return KugouEffectEntitlement(
                allowed = false,
                message = "请先在“设置 → 账号”登录酷狗音乐账号后使用会员音效",
            )
        }
        val vip = try {
            kugou.vipInfo()
        } catch (e: ApiException) {
            return KugouEffectEntitlement(
                allowed = false,
                message = if (e.kind == ErrorKind.Unauthorized) {
                    "酷狗音乐登录状态已失效，请重新登录"
                } else {
                    e.userMessage ?: "酷狗会员权益校验失败，请稍后重试"
                },
                unverified = e.kind != ErrorKind.Unauthorized,
            )
        }
        val expiresAtMs = parseExpireMs(vip.expireTime)
        val expired = expiresAtMs != null && expiresAtMs <= nowMs()
        if (expired) {
            return KugouEffectEntitlement(
                allowed = false,
                message = "当前酷狗账号会员已过期，无法启用付费音效",
            )
        }
        val entitled = when {
            privilege >= 2 -> vip.isVip && vip.vipType == SVIP_TYPE
            else -> vip.isVip
        }
        if (!entitled) {
            return KugouEffectEntitlement(
                allowed = false,
                message = if (privilege >= 2) {
                    "此音效需要有效的酷狗音乐超级 VIP (SVIP) 权益"
                } else {
                    "此音效需要有效的酷狗音乐 VIP 会员权益"
                },
            )
        }
        return KugouEffectEntitlement(
            allowed = true,
            expiresAtMs = expiresAtMs,
        )
    }

    suspend fun vipSoundList(page: Int = 1, pageSize: Int = 30): List<KugouOnlineSoundEffect> {
        val root = kugou.signedGatewayGet(
            path = "ocean/v5/sound/vip_sound_list",
            params = mapOf(
                "page" to page.toString(),
                "pagesize" to pageSize.toString(),
                "ver" to "2",
            ),
            check = false,
        )
        return parseAndCacheOnlineEffects(root)
    }

    suspend fun dtsList(): List<KugouOnlineSoundEffect> {
        val root = kugou.signedGatewayGet(
            path = "ocean/v5/sound/dts_list",
            check = false,
        )
        return parseAndCacheOnlineEffects(root)
    }

    suspend fun fetchOfficialIcons(): Map<String, String> {
        val collected = LinkedHashMap<String, String>(cachedOfficialIcons)
        val acct = kugou.state.value
        runCatching {
            kugou.signedGatewayGet(
                path = "ocean/v5/sound_index/index",
                params = mapOf(
                    "userid" to acct.userId.toString(),
                    "vip_type" to if (acct.loggedIn) "1" else "0",
                ),
                check = false,
            )
        }.getOrNull()?.let { collectIconsFromElement(it, collected) }

        runCatching {
            kugou.signedGatewayGet(
                path = "ocean/v5/sound/dts_list",
                check = false,
            )
        }.getOrNull()?.let { collectIconsFromElement(it, collected) }

        if (collected.isNotEmpty()) {
            synchronized(this) {
                val merged = LinkedHashMap(cachedOfficialIcons)
                merged.putAll(collected)
                cachedOfficialIcons = merged
            }
        }
        return cachedOfficialIcons
    }

    private fun collectIconsFromElement(element: JsonElement?, out: MutableMap<String, String>) {
        when (element) {
            is JsonObject -> {
                val eqId = element.str("eq_id").uppercase()
                val officialData = element["official_data"] as? JsonObject
                if (eqId.isNotEmpty()) {
                    val icon = officialData?.str("index_icon", "v24_icon", "icon_url")
                        ?.takeIf { it.isNotBlank() }
                        ?: element.str("index_icon", "v24_icon", "icon_url").takeIf { it.isNotBlank() }
                    icon?.let(::validateKugouAssetUrl)?.let { out[eqId] = it }
                }
                val dtsData = (element["dts_data"] as? JsonObject)
                    ?: element.takeIf { it.str("sound_id").uppercase().matches(Regex("C[4-7]")) }
                if (dtsData != null) {
                    val code = dtsData.str("sound_id").uppercase()
                    val icon = dtsData.str("index_icon", "v24_icon", "icon_url")
                    icon.takeIf { it.isNotBlank() }?.let(::validateKugouAssetUrl)?.let {
                        if (code.isNotEmpty()) out[code] = it
                    }
                }
                for (child in element.values) {
                    collectIconsFromElement(child, out)
                }
            }
            is JsonArray -> {
                for (child in element) {
                    collectIconsFromElement(child, out)
                }
            }
            else -> Unit
        }
    }

    suspend fun virtualClassifies(): List<KugouVirtualClassify> {
        val root = kugou.signedGatewayGet(
            path = "ocean/v6/sound_virtual/classify",
            params = mapOf("plat" to "0"),
            check = false,
        )
        val data = root.objOrSelf()
        val array = data.arrayOrEmpty("info", "lists", "classify", "list")
        return array.mapNotNull { elem ->
            val obj = elem as? JsonObject ?: return@mapNotNull null
            val id = obj.str("id", "classify", "classify_id")
            val name = obj.str("name", "classify_name", "title")
            if (id.isBlank() || name.isBlank()) null else KugouVirtualClassify(id = id, name = name)
        }
    }

    suspend fun virtualSoundList(classifyId: String, page: Int = 1, pageSize: Int = 30): List<KugouOnlineSoundEffect> {
        val root = kugou.signedGatewayGet(
            path = "ocean/v6/sound_virtual/sound_list",
            params = mapOf(
                "classify" to classifyId,
                "page" to page.toString(),
                "pagesize" to pageSize.toString(),
                "plat" to "0",
            ),
            check = false,
        )
        return parseAndCacheOnlineEffects(root)
    }

    suspend fun search(keyword: String, page: Int = 1, pageSize: Int = 20): List<KugouOnlineSoundEffect> {
        val q = keyword.trim()
        if (q.isEmpty()) return emptyList()
        val root = kugou.signedMobileGet(
            path = "api/v5/sound/search",
            params = mapOf(
                "keyword" to q,
                "sound_ver" to "2",
                "earphone_vip" to "1",
                "super_vip" to "1",
                "page" to page.toString(),
                "pagesize" to pageSize.toString(),
                "api_ver" to "1",
                "plat" to "0",
            ),
            check = false,
        )
        return parseAndCacheOnlineEffects(root)
    }

    suspend fun prepareChoice(choice: KugouEffectChoice, speaker: Boolean): KugouOriginalPreset = when (choice) {
        is KugouEffectChoice.BuiltIn -> prepareBuiltIn(choice.effect, speaker)
        is KugouEffectChoice.Online -> prepareOnline(choice.effect, speaker)
    }

    private suspend fun prepareBuiltIn(effect: KugouSoundEffect, speaker: Boolean): KugouOriginalPreset {
        if (effect.liyinPlus) {
            val paths = KugouEngineLibraries.ensureThreeDLiyinPlusReady(context, presetHttpClient) { filename ->
                limitQueryDownloadUrl(filename)
            }
            return KugouOriginalPreset(
                id = effect.id,
                displayName = effect.displayName,
                privilege = effect.privilege,
                effect = effect,
                speaker = speaker,
                liyinPlusModelPath = paths.modelPath,
                liyinPlusMnnPath = paths.mnnSoPath,
                liyinPlusSAudioPath = paths.sAudioPath,
            )
        }

        if (effect.blackDiamond) {
            val irsFile = KugouNativeEngine.blackDiamondIrsFile(speaker)
                ?: throw IllegalStateException("未找到黑钻蝰蛇脉冲响应文件，请重新安装酷狗音效包")
            return KugouOriginalPreset(
                id = effect.id,
                displayName = effect.displayName,
                privilege = effect.privilege,
                effect = effect,
                speaker = speaker,
                v4aIrsPath = irsFile.absolutePath,
            )
        }

        if (effect.dtsCode != null) {
            val mode = KugouSoundEffect.dtsModeForCode(effect.dtsCode)
                ?: throw IllegalStateException("不支持的 DTS 模式: ${effect.dtsCode}")
            KugouEngineLibraries.ensureDtsReady(context, presetHttpClient) { filename ->
                limitQueryDownloadUrl(filename)
            }
            val license = KugouEngineLibraries.dtsLicenseBytes()
                ?: throw IllegalStateException("DTS 授权文件读取失败")
            return KugouOriginalPreset(
                id = effect.id,
                displayName = effect.displayName,
                privilege = effect.privilege,
                effect = effect,
                speaker = speaker,
                dtsMode = mode,
                dtsLicense = license,
            )
        }

        val query = effect.creativeCoreQuery
        if (query != null) {
            val matched = resolveCreativeCoreOnline(query)
            if (matched != null) {
                val prepared = runCatching { prepareOnline(matched, speaker) }.getOrNull()
                if (prepared != null) {
                    return prepared.copy(
                        id = effect.id,
                        displayName = effect.displayName,
                        privilege = effect.privilege,
                    )
                }
            }
            val fallbackName = effect.creativeCoreFallbackVpf
            if (fallbackName == "3d_spatial_lower.vpf") {
                val vpfBytes = KugouNativeEngine.spatial3dLowerVpfBytes()
                    ?: throw IllegalStateException("未找到 ${effect.displayName} 的本地回退配置")
                val commands = KugouVpfParser.parseCommands(vpfBytes, preferFreestyle = speaker)
                return KugouOriginalPreset(
                    id = effect.id,
                    displayName = effect.displayName,
                    privilege = effect.privilege,
                    effect = effect,
                    speaker = speaker,
                    vpfCommands = commands,
                )
            }
            throw IllegalStateException("未能获取 ${effect.displayName} 的官方原生配置脚本，请检查网络或重新下载")
        }

        val commands = if (effect.useSpeakerVpf && speaker) {
            val raw = KugouNativeEngine.speakerVpfBytes()
                ?: throw IllegalStateException("未找到酷狗外放增强配置文件")
            KugouVpfParser.parseFreestyleCommands(raw)
        } else {
            intArrayOf()
        }
        return KugouOriginalPreset(
            id = effect.id,
            displayName = effect.displayName,
            privilege = effect.privilege,
            effect = effect,
            speaker = speaker,
            vpfCommands = commands,
        )
    }

    private suspend fun prepareOnline(item: KugouOnlineSoundEffect, speaker: Boolean): KugouOriginalPreset {
        val xmlBytes = downloadFirst(listOfNotNull(item.xmlUrl, item.xmlFallbackUrl), "xml")
        if (xmlBytes != null) {
            val material = KugouCreativeCoreParser.parseXmlOrZip(xmlBytes)
            return KugouOriginalPreset(
                id = item.choiceId,
                displayName = item.name,
                privilege = item.privilege,
                speaker = speaker,
                creativeCore = material,
            )
        }

        val dtsCode = item.dtsCode
        if (dtsCode != null && item.vpfUrl.isNullOrBlank() && item.soundUrl.isNullOrBlank()) {
            val mode = KugouSoundEffect.dtsModeForCode(dtsCode)
                ?: throw IllegalStateException("不支持的 DTS 模式: $dtsCode")
            KugouEngineLibraries.ensureDtsReady(context, presetHttpClient) { filename ->
                limitQueryDownloadUrl(filename)
            }
            val license = KugouEngineLibraries.dtsLicenseBytes()
                ?: throw IllegalStateException("DTS 授权文件读取失败")
            return KugouOriginalPreset(
                id = item.choiceId,
                displayName = item.name,
                privilege = item.privilege,
                speaker = speaker,
                dtsMode = mode,
                dtsLicense = license,
            )
        }

        val vpfBytes = downloadFirst(listOfNotNull(item.vpfUrl, item.vpfFallbackUrl), "vpf")
        val irsFile = downloadFirstFile(listOfNotNull(item.soundUrl, item.soundFallbackUrl), "irs")
        val commands = vpfBytes?.let { KugouVpfParser.parseCommands(it, preferFreestyle = speaker) } ?: intArrayOf()
        if (commands.isEmpty() && irsFile == null) {
            throw IllegalStateException("该云端音效依赖的格式或独立 AI 模型暂不支持，请选择带 VPF/IRS/XML 管线的音效")
        }
        return KugouOriginalPreset(
            id = item.choiceId,
            displayName = item.name,
            privilege = item.privilege,
            speaker = speaker,
            vpfCommands = commands,
            v4aIrsPath = irsFile?.absolutePath,
        )
    }

    private suspend fun resolveCreativeCoreOnline(query: String): KugouOnlineSoundEffect? {
        val candidates = ArrayList<KugouOnlineSoundEffect>()
        runCatching { vipSoundList(page = 1, pageSize = 30) }.getOrNull()?.let(candidates::addAll)
        val exact = candidates.firstOrNull {
            (!it.xmlUrl.isNullOrBlank() || !it.xmlFallbackUrl.isNullOrBlank()) &&
                it.name.equals(query, ignoreCase = true)
        } ?: candidates.firstOrNull {
            (!it.xmlUrl.isNullOrBlank() || !it.xmlFallbackUrl.isNullOrBlank()) &&
                it.name.contains(query, ignoreCase = true)
        }
        if (exact != null) return exact

        val searched = runCatching { search(query, page = 1, pageSize = 20) }.getOrNull().orEmpty()
        return searched.firstOrNull {
            (!it.xmlUrl.isNullOrBlank() || !it.xmlFallbackUrl.isNullOrBlank()) &&
                it.name.contains(query, ignoreCase = true)
        }
    }

    private suspend fun limitQueryDownloadUrl(filename: String): List<String> = withContext(Dispatchers.IO) {
        val bucket = "bizcommon"
        val pid = "20335"
        val trackerKey = "4255a3b7b7fd1e4c2d375bfb6adf27f96b370768"
        val sign = md5Hex(bucket + filename + pid + trackerKey)
        val root = kugou.signedTrackerGet(
            path = "v1/limit_query_url",
            params = mapOf(
                "bucket" to bucket,
                "filename" to filename,
                "sign" to sign,
                "pid" to pid,
                "serverid" to "65535",
                "is_hash" to "0",
                "biz_level" to "1",
                "instant_req" to "1",
                "s_dep" to "0",
                "page_id" to "547735225",
                "try_num" to "0",
            ),
            check = false,
        )
        val data = root["data"] as? JsonObject
        val candidates = listOfNotNull(
            data?.str("url")?.ifBlank { null },
            data?.str("backup_url")?.ifBlank { null },
            root.str("url").ifBlank { null },
        ).mapNotNull(::validateKugouAssetUrl).distinct()
        if (candidates.isEmpty()) {
            val err = root.str("error_msg", "error", "msg").ifBlank { "地址解析失败" }
            throw IOException("官方组件下载地址解析失败 ($err)")
        }
        candidates
    }

    private suspend fun downloadFirst(urls: List<String>, ext: String): ByteArray? =
        downloadFirstFile(urls, ext)?.let { file ->
            withContext(Dispatchers.IO) { file.readBytes() }
        }

    private suspend fun downloadFirstFile(urls: List<String>, ext: String): File? = withContext(Dispatchers.IO) {
        val dir = context.getDir("kugou-presets", Context.MODE_PRIVATE).apply { mkdirs() }
        for (raw in urls) {
            val safeUrl = validateKugouAssetUrl(raw) ?: continue
            val target = File(dir, "${sha256Hex(safeUrl)}.$ext")
            if (target.isFile && target.length() > 0L) return@withContext target
            val temp = File(dir, "${target.name}.tmp")
            val ok = runCatching {
                val request = Request.Builder().url(safeUrl).get().build()
                presetHttpClient.newCall(request).execute().use { response ->
                    if (!response.isSuccessful) error("HTTP ${response.code}")
                    val len = response.body?.contentLength() ?: -1L
                    if (len > MAX_PRESET_BYTES) error("预设文件过大")
                    val body = response.body ?: error("空响应体")
                    var total = 0L
                    body.byteStream().use { input ->
                        temp.outputStream().use { out ->
                            val buf = ByteArray(8192)
                            while (true) {
                                val n = input.read(buf)
                                if (n < 0) break
                                total += n
                                if (total > MAX_PRESET_BYTES) error("预设文件超出 16 MB 限制")
                                out.write(buf, 0, n)
                            }
                        }
                    }
                    if (total == 0L) error("预设文件为空")
                }
                if (target.exists()) target.delete()
                check(temp.renameTo(target)) { "保存预设文件失败" }
            }.isSuccess
            if (!ok) temp.delete() else return@withContext target
        }
        null
    }

    private fun parseAndCacheOnlineEffects(root: JsonObject): List<KugouOnlineSoundEffect> {
        val data = root.objOrSelf()
        val array = data.arrayOrEmpty("info", "lists", "list", "sound_list")
        val items = array.mapNotNull { elem ->
            val outer = elem as? JsonObject ?: return@mapNotNull null
            parseOnlineEffect(outer)
        }
        if (items.isNotEmpty()) {
            synchronized(this) {
                val updated = LinkedHashMap(cachedOnlineEffects)
                for (item in items) updated[item.id] = item
                cachedOnlineEffects = updated
            }
        }
        return items
    }

    private fun parseOnlineEffect(outer: JsonObject): KugouOnlineSoundEffect? {
        val inner = (outer["sound"] as? JsonObject) ?: outer
        val id = inner.str("id", "sound_id").ifBlank { outer.str("id", "sound_id") }
        val name = inner.str("name", "sound_name", "title").ifBlank { outer.str("name", "sound_name", "title") }
        if (id.isBlank() || name.isBlank()) return null

        val subtitle = inner.str("subtitle", "brief", "short_desc")
            .ifBlank { outer.str("subtitle", "brief", "short_desc") }
        val description = inner.str("desc", "description", "intro")
            .ifBlank { outer.str("desc", "description", "intro") }
            .ifBlank { subtitle.ifBlank { "酷狗官方云端音效" } }
        val ver = inner.numInt("ver").takeIf { it > 0 } ?: outer.numInt("ver").takeIf { it > 0 } ?: 2
        val privilege = max(inner.numInt("privilege"), outer.numInt("privilege"))

        val vpf = inner.str("vpf").takeIf { it.isNotBlank() } ?: outer.str("vpf").takeIf { it.isNotBlank() }
        val vpfBk = inner.str("vpf_bk").takeIf { it.isNotBlank() } ?: outer.str("vpf_bk").takeIf { it.isNotBlank() }
        val sound = inner.str("sound").takeIf { it.isNotBlank() }
        val soundBk = inner.str("sound_bk").takeIf { it.isNotBlank() }
        val xml = inner.str("xml").takeIf { it.isNotBlank() } ?: outer.str("xml").takeIf { it.isNotBlank() }
        val xmlBk = inner.str("xml_bk").takeIf { it.isNotBlank() } ?: outer.str("xml_bk").takeIf { it.isNotBlank() }
        val activeImage = inner.str("index_icon", "v24_icon", "icon_url", "active_image", "img", "image")
            .takeIf { it.isNotBlank() }
            ?: outer.str("index_icon", "v24_icon", "icon_url", "active_image", "img", "image")
                .takeIf { it.isNotBlank() }
        val author = outer.str("author_name", "nickname").ifBlank { inner.str("author_name", "nickname") }
            .takeIf { it.isNotBlank() }
        val useCount = max(outer.numLong("use_count", "hot", "use_num"), inner.numLong("use_count", "hot", "use_num"))

        val item = KugouOnlineSoundEffect(
            id = id,
            name = name,
            subtitle = subtitle,
            description = description,
            ver = ver,
            privilege = privilege,
            vpfUrl = vpf?.let(::validateKugouAssetUrl),
            vpfFallbackUrl = vpfBk?.let(::validateKugouAssetUrl),
            soundUrl = sound?.let(::validateKugouAssetUrl),
            soundFallbackUrl = soundBk?.let(::validateKugouAssetUrl),
            xmlUrl = xml?.let(::validateKugouAssetUrl),
            xmlFallbackUrl = xmlBk?.let(::validateKugouAssetUrl),
            activeImageUrl = activeImage?.let(::validateKugouAssetUrl),
            authorName = author,
            useCount = useCount,
        )
        val hasSupportedPayload = item.vpfUrl != null || item.vpfFallbackUrl != null ||
            item.soundUrl != null || item.soundFallbackUrl != null ||
            item.xmlUrl != null || item.xmlFallbackUrl != null ||
            item.dtsCode != null
        return item.takeIf { hasSupportedPayload }
    }

    private companion object {
        const val SVIP_TYPE = 6
        const val MAX_PRESET_BYTES = 16L * 1024L * 1024L

        fun validateKugouAssetUrl(raw: String): String? {
            val trimmed = raw.trim()
            if (trimmed.isEmpty()) return null
            val parsed = trimmed.toHttpUrlOrNull() ?: return null
            val host = parsed.host.lowercase()
            val allowedHost = host == "kugou.com" || host.endsWith(".kugou.com") ||
                host == "kgimg.com" || host.endsWith(".kgimg.com")
            if (!allowedHost) return null
            return if (parsed.scheme.equals("https", ignoreCase = true)) {
                parsed.toString()
            } else {
                parsed.newBuilder().scheme("https").build().toString()
            }
        }

        fun parseExpireMs(raw: String): Long? {
            val text = raw.trim()
            if (text.isEmpty()) return null
            text.toLongOrNull()?.let { n ->
                if (n <= 0L) return null
                return if (n < 10_000_000_000L) n * 1000L else n
            }
            for (pattern in listOf("yyyy-MM-dd HH:mm:ss", "yyyy-MM-dd HH:mm", "yyyy-MM-dd")) {
                val parsed = runCatching {
                    java.text.SimpleDateFormat(pattern, java.util.Locale.ROOT).apply {
                        timeZone = java.util.TimeZone.getTimeZone("Asia/Shanghai")
                        isLenient = false
                    }.parse(text)?.time
                }.getOrNull()
                if (parsed != null) return if (pattern == "yyyy-MM-dd") parsed + 86_399_000L else parsed
            }
            return null
        }

        fun md5Hex(text: String): String =
            MessageDigest.getInstance("MD5").digest(text.toByteArray(Charsets.UTF_8))
                .joinToString("") { "%02x".format(it) }

        fun sha256Hex(text: String): String =
            MessageDigest.getInstance("SHA-256").digest(text.toByteArray(Charsets.UTF_8))
                .joinToString("") { "%02x".format(it) }

        fun JsonObject.objOrSelf(): JsonObject = (this["data"] as? JsonObject) ?: this

        fun JsonObject.arrayOrEmpty(vararg keys: String): JsonArray {
            for (k in keys) {
                val v = this[k]
                if (v is JsonArray) return v
            }
            return JsonArray(emptyList())
        }

        fun JsonObject.str(vararg keys: String): String {
            for (k in keys) {
                val p = this[k] as? JsonPrimitive ?: continue
                val s = p.contentOrNull?.trim()
                if (!s.isNullOrEmpty()) return s
            }
            return ""
        }

        fun JsonObject.numInt(vararg keys: String): Int = numLong(*keys).toInt()

        fun JsonObject.numLong(vararg keys: String): Long {
            for (k in keys) {
                val p = this[k] as? JsonPrimitive ?: continue
                val n = p.contentOrNull?.toLongOrNull()
                if (n != null) return n
            }
            return 0L
        }
    }
}
