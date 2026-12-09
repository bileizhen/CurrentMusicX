// SPDX-License-Identifier: GPL-3.0-only
package io.github.currencortex.music.core.media

import android.net.Uri
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.TransferListener
import io.github.currencortex.music.data.qishui.QishuiCencMp4Decryptor
import java.io.EOFException
import java.io.IOException

/**
 * Transparently decrypts Qishui CENC-AES-CTR MP4 streams on read while preserving exact byte
 * offsets, so ExoPlayer range requests, seeking, and SimpleCache caching see plaintext MP4/M4A/FLAC.
 */
@UnstableApi
class QishuiCencDataSource(
    private val upstreamFactory: DataSource.Factory,
    private val keyProvider: (String) -> ByteArray?,
    private val planCache: PlanCache = sharedPlanCache,
) : DataSource {
    class Factory(
        private val upstreamFactory: DataSource.Factory,
        private val keyProvider: (String) -> ByteArray?,
    ) : DataSource.Factory {
        private val planCache = PlanCache()
        override fun createDataSource(): DataSource =
            QishuiCencDataSource(upstreamFactory, keyProvider, planCache)
    }

    class PlanCache(private val maxEntries: Int = 16) {
        private data class Entry(val plan: QishuiCencMp4Decryptor.Mp4CencPlan?)
        private val lock = Any()
        private val entries = object : LinkedHashMap<String, Entry>(16, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Entry>?): Boolean =
                size > maxEntries
        }

        fun get(url: String, load: () -> QishuiCencMp4Decryptor.Mp4CencPlan?): QishuiCencMp4Decryptor.Mp4CencPlan? {
            synchronized(lock) {
                entries[url]?.let { return it.plan }
            }
            val loaded = load()
            synchronized(lock) {
                entries[url] = Entry(loaded)
            }
            return loaded
        }
    }

    private val listeners = mutableListOf<TransferListener>()
    private var delegate: DataSource? = null
    private var activeKey: ByteArray? = null
    private var activePlan: QishuiCencMp4Decryptor.Mp4CencPlan? = null
    private var currentPos: Long = 0L

    override fun addTransferListener(transferListener: TransferListener) {
        listeners += transferListener
        delegate?.addTransferListener(transferListener)
    }

    override fun open(dataSpec: DataSpec): Long {
        val url = dataSpec.uri.toString()
        val key = keyProvider(url)
        activeKey = key
        activePlan = if (key != null) {
            planCache.get(url) { loadPlan(dataSpec.uri) }
        } else null

        val ds = upstreamFactory.createDataSource()
        listeners.forEach(ds::addTransferListener)
        delegate = ds
        currentPos = dataSpec.position
        return ds.open(dataSpec)
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        val ds = delegate ?: throw IOException("DataSource is not open")
        val count = ds.read(buffer, offset, length)
        if (count > 0) {
            val plan = activePlan
            val key = activeKey
            if (plan != null && key != null) {
                plan.decryptRange(currentPos, buffer, offset, count, key)
            }
            currentPos += count
        }
        return count
    }

    override fun getUri(): Uri? = delegate?.uri

    override fun getResponseHeaders(): Map<String, List<String>> = delegate?.responseHeaders.orEmpty()

    override fun close() {
        try {
            delegate?.close()
        } finally {
            delegate = null
            activeKey = null
            activePlan = null
        }
    }

    private fun loadPlan(uri: Uri): QishuiCencMp4Decryptor.Mp4CencPlan? {
        val probe = upstreamFactory.createDataSource()
        try {
            val probeBuf = ByteArray(INITIAL_PROBE_BYTES)
            val probeLen = readAvailable(probe, uri, 0L, probeBuf, 0, probeBuf.size)
            if (probeLen < 16) return null

            var pos = 0L
            var boxCount = 0
            while (boxCount++ < MAX_TOP_BOXES) {
                val box = if (pos + 16L <= probeLen) {
                    QishuiCencMp4Decryptor.nextTopBox(probeBuf, pos.toInt(), probeLen)
                } else {
                    val hdr = ByteArray(16)
                    val got = readAvailable(probe, uri, pos, hdr, 0, hdr.size)
                    if (got < 8) return null
                    QishuiCencMp4Decryptor.nextTopBox(hdr, 0, got)
                } ?: return null

                if (box.type == "moov") {
                    if (box.size <= 8L || box.size > QishuiCencMp4Decryptor.MAX_MOOV_BYTES) return null
                    val moovSize = box.size.toInt()
                    val moovBytes = ByteArray(moovSize)
                    var filled = 0
                    if (pos < probeLen) {
                        val availableInProbe = minOf(moovSize, (probeLen - pos).toInt())
                        System.arraycopy(probeBuf, pos.toInt(), moovBytes, 0, availableInProbe)
                        filled = availableInProbe
                    }
                    if (filled < moovSize) {
                        readFully(probe, uri, pos + filled, moovBytes, filled, moovSize - filled)
                    }
                    return QishuiCencMp4Decryptor.parseMoov(moovBytes, pos)
                }
                if (box.size <= 0L) return null
                pos += box.size
            }
            return null
        } finally {
            runCatching { probe.close() }
        }
    }

    private fun readAvailable(
        ds: DataSource,
        uri: Uri,
        position: Long,
        out: ByteArray,
        offset: Int,
        length: Int,
    ): Int {
        val spec = DataSpec.Builder().setUri(uri).setPosition(position).setLength(length.toLong()).build()
        try {
            ds.open(spec)
            var total = 0
            while (total < length) {
                val n = ds.read(out, offset + total, length - total)
                if (n == C.RESULT_END_OF_INPUT || n < 0) break
                total += n
            }
            return total
        } finally {
            runCatching { ds.close() }
        }
    }

    private fun readFully(
        ds: DataSource,
        uri: Uri,
        position: Long,
        out: ByteArray,
        offset: Int,
        length: Int,
    ) {
        val got = readAvailable(ds, uri, position, out, offset, length)
        if (got < length) throw EOFException("Unexpected EOF reading MP4 box at $position (got $got of $length)")
    }

    companion object {
        private const val INITIAL_PROBE_BYTES = 64 * 1024
        private const val MAX_TOP_BOXES = 64
        private val sharedPlanCache = PlanCache()
    }
}
