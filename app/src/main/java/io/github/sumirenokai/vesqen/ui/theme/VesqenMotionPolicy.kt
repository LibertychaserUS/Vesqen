package io.github.sumirenokai.vesqen.ui.theme

import android.animation.ValueAnimator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.MotionDurationScale

@Immutable
data class VesqenMotionPolicy(
    val reduceMotion: Boolean,
) {
    val stateChangeMillis: Int
        get() = if (reduceMotion) VesqenMotion.ReducedMotionMillis else VesqenMotion.StateChangeMillis

    val modeChangeMillis: Int
        get() = if (reduceMotion) VesqenMotion.ReducedMotionMillis else VesqenMotion.ModeChangeMillis

    val playerExpandMillis: Int
        get() = if (reduceMotion) VesqenMotion.ReducedMotionMillis else VesqenMotion.PlayerExpandMillis

    val playerCollapseMillis: Int
        get() = if (reduceMotion) VesqenMotion.ReducedMotionMillis else VesqenMotion.PlayerCollapseMillis

    val playerHandoffDelayMillis: Int
        get() = if (reduceMotion) 0 else VesqenMotion.PlayerHandoffDelayMillis

    val playerReturnRevealDelayMillis: Int
        get() = if (reduceMotion) 0 else VesqenMotion.PlayerReturnRevealDelayMillis

    val trackChangeMillis: Int
        get() = if (reduceMotion) VesqenMotion.ReducedMotionMillis else VesqenMotion.TrackChangeMillis

    /** Reduced motion switches the album colour directly (B §7). */
    val albumTintMillis: Int
        get() = if (reduceMotion) 0 else VesqenMotion.AlbumTintMillis

    val coverChangeMillis: Int
        get() = if (reduceMotion) VesqenMotion.ReducedMotionMillis else VesqenMotion.CoverChangeMillis

    val notesExpandMillis: Int
        get() = if (reduceMotion) VesqenMotion.ReducedMotionMillis else VesqenMotion.NotesExpandMillis

    val notesContentMillis: Int
        get() = if (reduceMotion) VesqenMotion.ReducedMotionMillis else VesqenMotion.NotesContentMillis
}

/**
 * Follow the window recomposer's animator scale so this policy agrees with other Compose
 * animations in the same window. A scope without a scale falls back to Android's animator
 * switch. A zero scale selects the product's reduced-motion timings.
 */
@Composable
fun rememberVesqenMotionPolicy(): VesqenMotionPolicy {
    // The window recomposer observes Android's animator scale for all Compose animations.
    val scale = rememberCoroutineScope().coroutineContext[MotionDurationScale]?.scaleFactor
    val reduceMotion = scale?.let { it == 0f } ?: !ValueAnimator.areAnimatorsEnabled()
    return remember(reduceMotion) { VesqenMotionPolicy(reduceMotion) }
}
