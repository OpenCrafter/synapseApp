package com.synapse.social.studioasinc.shared.core.util

import com.synapse.social.studioasinc.shared.util.TimeProvider

actual fun getCurrentTimeMillis(): Long = System.currentTimeMillis()

actual fun getCurrentIsoTime(): String = TimeProvider.nowInstant().toString()
