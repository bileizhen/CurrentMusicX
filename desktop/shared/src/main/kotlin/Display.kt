package io.github.currencortex.music.data.settings
data class LyricsDisplayOptions(val centered:Boolean=false,val blur:Boolean=true,val stagger:Boolean=true,val appleMusic:AppleMusicLyricsOptions=AppleMusicLyricsOptions(),val effect:Int=0,val wordAnimation:Boolean=true,val fontWeight:Int=500,val glow:Boolean=true,val wordLift:Boolean=true)
enum class LyricsWeight {NORMAL,ALL,CURRENT}
object LyricsTypography {
    const val DEFAULT_SIZE = 30f
    const val MIN_SIZE = 22f
    const val MAX_SIZE = 40f
    fun normalize(value: Float) = if (value.isFinite()) value.coerceIn(MIN_SIZE, MAX_SIZE) else DEFAULT_SIZE
}
