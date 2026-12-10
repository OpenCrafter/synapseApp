package com.synapse.social.studioasinc.shared.core.util

import com.synapse.social.studioasinc.shared.util.TimeProvider

actual fun getCurrentTimeMillis(): Long = Clock.System.now().toEpochMilliseconds()
actual fun getCurrentIsoTime(): String = TimeProvider.nowInstant().toString()
