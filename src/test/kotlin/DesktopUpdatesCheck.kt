import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import java.util.Properties

fun main() {
    // 0. Startup initialization: Library must initialize Options before TabletModel / DesktopUpdater
    val startupJob = Job()
    try {
        val library = Library(CoroutineScope(startupJob))
        check(library.desk.updates.checkedChannel == library.opt.updateChannel)
        check(library.desk.updates.bannerRelease == null)
    } finally {
        startupJob.cancel()
    }

    queueStoreCheck()
    updateCheckOrderCheck()
    kugouMvDetailCheck()
    kugouDetailCacheCheck()
    lrcOffsetCheck()
    kugouSongDurationCheck()
    qishuiCallTimeoutCheck()
    yrcParenthesesCheck()
    lrcWordTimingCheck()
    kugouVipSyncCheck()
    qqLogoutPersistenceCheck()

    // 1. Build info parsing & default channel selection
    val stableBuild = DesktopBuildInfo.parse(Properties(), "1.6.31")
    check(stableBuild.channel == DesktopUpdateChannel.STABLE && stableBuild.defaultChannel == DesktopUpdateChannel.STABLE && stableBuild.ciBuild == 0)

    val ciProps = Properties().apply {
        setProperty("channel", "ci")
        setProperty("ciBuild", "371")
        setProperty("commit", "1cf62c60cc25b0651d740b560088b465b2405fca")
    }
    val ciBuild = DesktopBuildInfo.parse(ciProps, "1.6.31")
    check(ciBuild.channel == DesktopUpdateChannel.CI && ciBuild.defaultChannel == DesktopUpdateChannel.CI)
    check(ciBuild.ciBuild == 371 && ciBuild.commit == "1cf62c60cc25b0651d740b560088b465b2405fca")
    check(ciBuild.displayLabel() == "1.6.31 · CI #371 (1cf62c6)")

    sharedLinkCheck()
    biliSearchTextCheck()
    markdownFenceCheck()

    // 2. Parse unified 3-platform releases (CI + Stable)
    val macSha = "a".repeat(64)
    val winSha = "b".repeat(64)
    val macCommit1 = "1".repeat(40)
    val macCommit2 = "2".repeat(40)
    val winCommit1 = "3".repeat(40)
    val sampleJson = """
    [
      {
        "tag_name": "v1.3.8-ci.372",
        "name": "CurrentMusic CI #372",
        "draft": false,
        "prerelease": true,
        "html_url": "https://github.com/bileizhen/CurrentMusicX/releases/tag/v1.3.8-ci.372",
        "published_at": "2026-12-20T16:00:00Z",
        "body": "<!-- desktop-commits: macos=$macCommit2 windows=$winCommit1 -->\n## 更新说明\n- 修复桌面端更新",
        "assets": [
          {
            "name": "CurrentMusic-Android-v1.3.8-ci.372.apk",
            "size": 50000000,
            "browser_download_url": "https://github.com/bileizhen/CurrentMusicX/releases/download/v1.3.8-ci.372/CurrentMusic-Android-v1.3.8-ci.372.apk",
            "digest": "sha256:${"c".repeat(64)}"
          },
          {
            "name": "CurrentMusic-1.6.31-arm64.dmg",
            "size": 162466915,
            "browser_download_url": "https://github.com/bileizhen/CurrentMusicX/releases/download/v1.3.8-ci.372/CurrentMusic-1.6.31-arm64.dmg",
            "digest": "sha256:$macSha"
          },
          {
            "name": "CurrentMusic-1.6.31-Windows-x64-Setup.exe",
            "size": 197898240,
            "browser_download_url": "https://github.com/bileizhen/CurrentMusicX/releases/download/v1.3.8-ci.372/CurrentMusic-1.6.31-Windows-x64-Setup.exe",
            "digest": "sha256:$winSha"
          }
        ]
      },
      {
        "tag_name": "v1.3.9",
        "name": "CurrentMusic v1.3.9",
        "draft": false,
        "prerelease": false,
        "html_url": "https://github.com/bileizhen/CurrentMusicX/releases/tag/v1.3.9",
        "published_at": "2026-12-21T10:00:00Z",
        "body": "<!-- hidden -->\n## 正式版更新",
        "assets": [
          {
            "name": "CurrentMusic-1.6.32-arm64.dmg",
            "size": 163000000,
            "browser_download_url": "https://github.com/bileizhen/CurrentMusicX/releases/download/v1.3.9/CurrentMusic-1.6.32-arm64.dmg",
            "digest": "sha256:$macSha"
          }
        ]
      }
    ]
    """.trimIndent()

    val arr = Json.parseToJsonElement(sampleJson).jsonArray
    val macCi = desktopRelease(arr, windows = false, channel = DesktopUpdateChannel.CI)
    check(macCi != null && macCi.version == "1.6.31" && macCi.ciBuild == 372 && macCi.desktopCommit == macCommit2)
    check(!macCi.notes.contains("<!--") && macCi.notes.contains("修复桌面端更新"))

    val winCi = desktopRelease(arr, windows = true, channel = DesktopUpdateChannel.CI)
    check(winCi != null && winCi.name == "CurrentMusic-1.6.31-Windows-x64-Setup.exe" && winCi.desktopCommit == winCommit1)

    val macStable = desktopRelease(arr, windows = false, channel = DesktopUpdateChannel.STABLE)
    check(macStable != null && macStable.version == "1.6.32" && !macStable.prerelease && macStable.ciBuild == 0)

    // 3. Version / CI build / commit comparison
    val runningMac371 = DesktopBuildInfo("1.6.31", DesktopUpdateChannel.CI, 371, macCommit1)
    check(isNewerDesktopRelease(macCi, runningMac371, DesktopUpdateChannel.CI))

    // Android-only CI bump where desktop commit stayed identical should NOT nag desktop users
    val runningWin371SameCommit = DesktopBuildInfo("1.6.31", DesktopUpdateChannel.CI, 371, winCommit1)
    check(!isNewerDesktopRelease(winCi, runningWin371SameCommit, DesktopUpdateChannel.CI))

    // Already on same or newer CI build
    val runningMac372 = DesktopBuildInfo("1.6.31", DesktopUpdateChannel.CI, 372, macCommit2)
    check(!isNewerDesktopRelease(macCi, runningMac372, DesktopUpdateChannel.CI))

    // Stable channel detects newer version
    check(isNewerDesktopRelease(macStable, stableBuild, DesktopUpdateChannel.STABLE))
    check(!isNewerDesktopRelease(macStable.copy(version = "1.6.31"), stableBuild, DesktopUpdateChannel.STABLE))
    // Switching from CI 1.6.31 to Stable 1.6.31 is allowed
    check(isNewerDesktopRelease(macStable.copy(version = "1.6.31"), runningMac371, DesktopUpdateChannel.STABLE))

    // 4. Mirror fallback ordering & HTTPS URL security
    val ghOrder = DesktopUpdateSource.GITHUB.fallbacks()
    check(ghOrder.first() == DesktopUpdateSource.GITHUB && ghOrder.size == DesktopUpdateSource.entries.size)
    val mirrorOrder = DesktopUpdateSource.GH_PROXY.fallbacks()
    check(mirrorOrder.first() == DesktopUpdateSource.GH_PROXY && mirrorOrder.last() == DesktopUpdateSource.GITHUB)
    check(DesktopUpdateSource.GH_PROXY.downloadUrl(macCi) == "https://gh-proxy.com/${macCi.url}")
    check(runCatching { DesktopUpdateSource.GITHUB.downloadUrl(macCi.copy(url = "https://evil.example/${macCi.name}")) }.isFailure)

    unreadableFolderImportCheck()

    println("PASS DesktopUpdatesCheck (all updater checks passed)")
}
