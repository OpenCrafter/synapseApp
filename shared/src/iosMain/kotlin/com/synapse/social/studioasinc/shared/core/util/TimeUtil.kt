package com.synapse.social.studioasinc.shared.core.util

import com.synapse.social.studioasinc.shared.util.TimeProvider

actual fun getCurrentTimeMillis(): Long {
    return (NSDate().timeIntervalSince1970 * 1000).toLong()
}

actual fun getCurrentIsoTime(): String = TimeProvider.nowInstant().toString()
