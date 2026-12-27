import kotlinx.coroutines.*
import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/** A cancelled update check finishes its blocking request late and must not overwrite the newer check. */
internal fun updateCheckOrderCheck() {
    // A failure of the replaced request must stay as silent as a normal end.
    for (failsLate in listOf(false, true)) {
        val main = Executors.newSingleThreadExecutor().asCoroutineDispatcher()
        val root = SupervisorJob()
        val stableStarted = CountDownLatch(1)
        val releaseStable = CountDownLatch(1)
        val ciStarted = CountDownLatch(1)
        val releaseCi = CountDownLatch(1)
        try {
            runBlocking {
                withTimeout(30_000) {
                    withContext(main) {
                        val library = Library(CoroutineScope(root + main))
                        val updater = DesktopUpdater(library) { channel, _, _ ->
                            if (channel == DesktopUpdateChannel.STABLE) {
                                stableStarted.countDown()
                                releaseStable.await(20, TimeUnit.SECONDS)
                                if (failsLate) throw IOException("late")
                            } else {
                                ciStarted.countDown()
                                releaseCi.await(20, TimeUnit.SECONDS)
                            }
                            null
                        }
                        library.opt.updateChannel = DesktopUpdateChannel.STABLE
                        updater.check()
                        val stable = root.children.toList()
                        withContext(Dispatchers.IO) { stableStarted.await() }

                        // The user switches channel while the first request is still blocked.
                        library.opt.updateChannel = DesktopUpdateChannel.CI
                        updater.check()
                        withContext(Dispatchers.IO) { ciStarted.await() }
                        releaseStable.countDown()
                        stable.filter { it.isCancelled }.also { check(it.isNotEmpty()) }.joinAll()
                        check(updater.checking) { "the replaced check marked the newer one as finished" }
                        check(updater.status == "正在检查 CI 预发布版本…" && updater.error == null) { updater.status }

                        releaseCi.countDown()
                        while (updater.checking) delay(5)
                        check(updater.status == "暂未找到本系统的 CI 安装包" && updater.error == null) { updater.status }

                        // Cancelling by hand still says so.
                        updater.check()
                        updater.cancel()
                        check(!updater.checking && updater.status == "已取消检查")
                    }
                }
            }
        } finally {
            releaseStable.countDown()
            releaseCi.countDown()
            root.cancel()
            main.close()
        }
    }
    println("PASS UpdateCheckOrderCheck")
}
