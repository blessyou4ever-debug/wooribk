package com.personal.gyeongjobi.service

internal object ListenerReconnectRules {
    fun shouldRequest(hasAccess: Boolean, connected: Boolean, lastRequestAt: Long?, now: Long): Boolean =
        hasAccess && !connected && (lastRequestAt == null || now - lastRequestAt !in 0L until 15_000L)
}
