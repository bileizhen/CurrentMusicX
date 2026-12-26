package io.github.currencortex.music.data.bilibili

import org.junit.Assert.assertEquals
import org.junit.Test

class BiliSearchTextTest {
    @Test fun decodesEntitiesOutsideAndInsideHighlights() {
        assertEquals("Simon & Garfunkel - Mrs. Robinson",
            biliSearchText("""<em class="keyword">Simon &amp; Garfunkel</em> - Mrs. Robinson"""))
        assertEquals("Don't Stop \"Live\"", biliSearchText("Don&#39;t Stop &quot;Live&quot;"))
    }

    @Test fun keepsEscapedAngleBracketsAsText() {
        assertEquals("I <3 U <Live>", biliSearchText("I &lt;3 U &lt;Live&gt;"))
    }

    @Test fun decodesOnlyOnce() {
        assertEquals("&lt;", biliSearchText("&amp;lt;"))
    }

    @Test fun plainTitlesAndHighlightsAreUnchanged() {
        assertEquals("【洛天依】原创曲 R&B", biliSearchText(""" 【<em class="keyword">洛天依</em>】原创曲 R&B """))
    }
}
