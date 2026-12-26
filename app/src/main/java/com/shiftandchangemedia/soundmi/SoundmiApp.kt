package com.shiftandchangemedia.soundmi

import android.app.Application
import androidx.media3.exoplayer.ExoPlayer
import com.shiftandchangemedia.soundmi.data.AppPrefs
import com.shiftandchangemedia.soundmi.player.AudioEqualizerManager

class SoundmiApp : Application() {
    lateinit var prefs: AppPrefs
        private set

    val equalizerManager = AudioEqualizerManager()

    @Volatile
    var activePlayer: ExoPlayer? = null

    override fun onCreate() {
        super.onCreate()
        prefs = AppPrefs(this)
    }
}
