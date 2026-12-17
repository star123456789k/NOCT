package com.prism.music.playback

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import com.prism.music.custom.CustomAppIconHelper
import com.prism.music.custom.CustomAppIconPreset

// Android Auto shows a media app with its media service's own icon, not the launcher's, and services have no aliases:
// one service per active app icon preset (NOCT Obsidian default, plus optional YT Music).
class PlaybackServiceYtm : PlaybackService()

object PlaybackServices {
    /** The playback service class running in this process, if one is. */
    @Volatile var running: Class<out PlaybackService>? = null
    /** Whether the currently running PlaybackService created its AudioSink with lossless float output enabled. */
    val startedWithLossless = kotlinx.coroutines.flow.MutableStateFlow<Boolean?>(null)
    /** Debug builds only, for the in-app tests: hands the running service a player error, as if the player had one. */
    @Volatile var failForTest: ((androidx.media3.common.PlaybackException) -> Unit)? = null
    /** Debug builds only, for the in-app tests: Prism swiped away from Recents (#274). */
    @Volatile var taskRemovedForTest: (() -> Unit)? = null
    /** Debug builds only, for the in-app tests: the running service's own player, for what it reports (GaplessAppTest). */
    @Volatile var playerForTest: androidx.media3.exoplayer.ExoPlayer? = null
    /** Debug builds only, for the in-app tests: the running service's skip-blend (SkipBlendTest: no second player left). */
    @Volatile var skipFadeForTest: SkipFade? = null
    /** Debug builds only, for the in-app tests: the running service's crossfade engine (AutomixAppTest: its moves). */
    @Volatile var mixForTest: MixEngine? = null

    fun classFor(preset: CustomAppIconPreset): Class<out PlaybackService> = when (preset) {
        CustomAppIconPreset.NOCT_OBSIDIAN -> PlaybackService::class.java
        CustomAppIconPreset.YTM -> PlaybackServiceYtm::class.java
    }

    /**
     * The service to connect to: the one running, or (none running) the one for the current app icon preset,
     * enabled now and the other disabled. Never switched while one runs: disabling a running service's component
     * stops it, music and all, so a new icon reaches Android Auto the next time playback starts from scratch.
     */
    fun target(context: Context): Class<out PlaybackService> {
        running?.let { return it }
        val want = classFor(CustomAppIconHelper.getCurrentPreset(context))
        runCatching {
            val pm = context.packageManager
            val wantCn = ComponentName(context, want)
            val wantDefaultEnabled = want == PlaybackService::class.java
            if (CustomAppIconHelper.needsComponentStateChange(pm.getComponentEnabledSetting(wantCn), wantEnabled = true, defaultEnabledInManifest = wantDefaultEnabled)) {
                pm.setComponentEnabledSetting(wantCn, PackageManager.COMPONENT_ENABLED_STATE_ENABLED, PackageManager.DONT_KILL_APP)
            }
            CustomAppIconPreset.entries.map { classFor(it) }.filter { it != want }.forEach { cls ->
                val cn = ComponentName(context, cls)
                val otherDefaultEnabled = cls == PlaybackService::class.java
                if (CustomAppIconHelper.needsComponentStateChange(pm.getComponentEnabledSetting(cn), wantEnabled = false, defaultEnabledInManifest = otherDefaultEnabled)) {
                    pm.setComponentEnabledSetting(cn, PackageManager.COMPONENT_ENABLED_STATE_DISABLED, PackageManager.DONT_KILL_APP)
                }
            }
        }
        return want
    }
}
