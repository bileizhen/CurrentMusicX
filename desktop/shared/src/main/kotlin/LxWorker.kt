package io.github.currencortex.music.data.lx

import java.io.*
import kotlinx.coroutines.*
import org.graalvm.polyglot.Context

private fun DataInputStream.message():String {
    val length=readInt()
    require(length in 0..(24*1024*1024))
    return ByteArray(length).also{readFully(it)}.toString(Charsets.UTF_8)
}
private fun DataOutputStream.message(text:String){
    val bytes=text.toByteArray()
    writeInt(bytes.size)
    write(bytes)
    flush()
}

// No Java objects, filesystem, or network APIs in the script scope. The parent
// enforces deadlines outside the interpreter, including for blocked JS calls.
internal class LxWorker:Closeable {
    private val process=ProcessBuilder(
        File(System.getProperty("java.home"),if(File.separatorChar.code==92)"bin/java.exe" else "bin/java").absolutePath,
        "-Xmx128m","-XX:+ExitOnOutOfMemoryError","-cp",System.getProperty("java.class.path"),
        "io.github.currencortex.music.data.lx.LxWorkerKt"
    ).redirectError(ProcessBuilder.Redirect.DISCARD).start()
    private val input=DataInputStream(process.inputStream)
    private val output=DataOutputStream(process.outputStream)
    suspend fun evaluate(code:String):String=coroutineScope {
        val watcher=launch(start=CoroutineStart.UNDISPATCHED){
            try{awaitCancellation()}finally{if(!this@coroutineScope.isActive)close()}
        }
        try{withContext(Dispatchers.IO){output.message(code);input.message()}}
        finally{watcher.cancel()}
    }
    override fun close(){process.destroyForcibly()}
}

fun main(){
    val input=DataInputStream(System.`in`)
    val output=DataOutputStream(System.out)
    Context.newBuilder("js").allowAllAccess(false).allowHostClassLookup{false}
        .option("engine.WarnInterpreterOnly","false")
        .out(OutputStream.nullOutputStream()).err(OutputStream.nullOutputStream())
        .build().use{cx->
            while(true){
                val result=cx.eval("js",input.message())
                output.message(if(result.isString) result.asString() else "")
            }
        }
}
