package com.nuvio.tv.core.trial

/** Ordinary subtitles Off remains compatible with independently enabled forced tracks. */
object TrialSubtitlePolicy {
    fun forcedOnlyWhenOff(trial: Boolean, preferred: String, useForced: Boolean): Boolean =
        trial && preferred.equals("none", ignoreCase = true) && useForced

    fun keepSelectedForced(trial: Boolean, preferred: String, useForced: Boolean, selectedForced: Boolean): Boolean =
        forcedOnlyWhenOff(trial, preferred, useForced) && selectedForced
}
