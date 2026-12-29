import io.github.currencortex.music.core.links.MusicWebLink

private fun open(text: String) = MusicWebLink.parse(MusicWebLink.findSharedLink(text) ?: text.trim())

/** Links pasted together with their share text must open like the bare link. */
internal fun sharedLinkCheck() {
    // The app's own "分享" button copies "title · link".
    check(open("我的歌单 · https://music.163.com/playlist?id=123") == MusicWebLink.Page("lib/ncmplaylist/123"))
    check(open("某专辑 · https://music.163.com/album?id=45") == MusicWebLink.Page("lib/album/45"))
    check(open("分享歌单《x》https://music.163.com/m/playlist?id=123&creatorId=9 (来自@网易云音乐)") ==
        MusicWebLink.Page("lib/ncmplaylist/123"))
    check((open("看看这个帖子：https://music.20110208.xyz/app/#/post/7。") as MusicWebLink.Post).id == 7L)
    check((open("流声音乐 https://music.20110208.xyz/ https://music.20110208.xyz/app/#/post/7") as MusicWebLink.Post).id == 7L)

    // Bare links and songs behave as before; a song still wins over another page in the same text.
    check(open("  https://music.163.com/playlist?id=123 ") == MusicWebLink.Page("lib/ncmplaylist/123"))
    check(open("https://music.20110208.xyz/") == MusicWebLink.Home)
    check(open("《歌》 · 歌手 https://music.163.com/song?id=6") == MusicWebLink.Song(6))
    check(open("https://music.163.com/playlist?id=123 https://music.163.com/song?id=6") == MusicWebLink.Song(6))
    check(MusicWebLink.findCopiedSong("我的歌单 · https://music.163.com/playlist?id=123") == null)
    check(open("https://example.com/playlist?id=123") == null)
    check(open("没有链接") == null)
    println("PASS SharedLinkCheck")
}
