package io.github.currencortex.music.core.logging

import kotlinx.coroutines.CancellationException

/** First-party operation labels only. Never persist throwable messages, input values, or script output. */
internal object DiagnosticEvents {
    @Volatile private var sink: LogSink? = null
    fun install(logger: LogSink) { sink = logger }

    fun info(tag: String, operation: String) { sink?.info(tag, operation) }

    fun failure(tag: String, operation: String, error: Throwable) {
        if (error !is CancellationException) sink?.warn(tag, "$operation failed: ${error.javaClass.simpleName}")
    }

    suspend fun <T> track(tag: String, operation: String, block: suspend () -> T): T {
        info(tag, "$operation started")
        return try { block().also { info(tag, "$operation succeeded") } }
        catch (e: CancellationException) { throw e }
        catch (e: Exception) { failure(tag, operation, e); throw e }
    }
}
