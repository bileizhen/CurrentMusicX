import io.github.currencortex.music.data.bilibili.biliSearchText

/** Search titles and names arrive as highlighted HTML and must be shown as plain text. */
internal fun biliSearchTextCheck() {
    fun expect(raw: String, shown: String) =
        biliSearchText(raw).let { check(it == shown) { "$raw -> $it" } }

    expect("""<em class="keyword">Simon &amp; Garfunkel</em> - Mrs. Robinson""", "Simon & Garfunkel - Mrs. Robinson")
    expect("Don&#39;t Stop &quot;Live&quot;", "Don't Stop \"Live\"")
    // Escaped angle brackets are text, not tags, and entities are decoded only once.
    expect("I &lt;3 U &lt;Live&gt;", "I <3 U <Live>")
    expect("&amp;lt;", "&lt;")
    // Plain titles and highlights are unchanged.
    expect(""" 【<em class="keyword">洛天依</em>】原创曲 R&B """, "【洛天依】原创曲 R&B")
    println("PASS BiliSearchTextCheck")
}
