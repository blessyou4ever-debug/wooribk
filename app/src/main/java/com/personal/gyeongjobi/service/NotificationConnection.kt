package com.personal.gyeongjobi.service

import android.app.NotificationManager
import android.content.ComponentName
import android.content.Context
import android.os.Build
import android.os.SystemClock
import android.service.notification.NotificationListenerService
import androidx.core.app.NotificationManagerCompat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

object NotificationConnection {
    private val connectionState = MutableStateFlow(false)
    val connected = connectionState.asStateFlow()
    private var lastRequestAt: Long? = null

    fun setConnected(isConnected: Boolean) { connectionState.value = isConnected }

    private fun component(context: Context) = ComponentName(context, WooriNotificationService::class.java)

    fun hasAccess(context: Context): Boolean = runCatching {
        if (Build.VERSION.SDK_INT >= 27) {
            context.getSystemService(NotificationManager::class.java)
                ?.isNotificationListenerAccessGranted(component(context)) == true
        } else {
            context.packageName in NotificationManagerCompat.getEnabledListenerPackages(context)
        }
    }.getOrDefault(false)

    @Synchronized
    fun requestIfNeeded(context: Context): Boolean {
        val now = SystemClock.elapsedRealtime()
        if (!ListenerReconnectRules.shouldRequest(hasAccess(context), connected.value, lastRequestAt, now))
            return false
        lastRequestAt = now
        return runCatching {
            // Notification access remains under Android's control; never toggle the permission.
            NotificationListenerService.requestRebind(component(context))
        }.isSuccess
    }
}
