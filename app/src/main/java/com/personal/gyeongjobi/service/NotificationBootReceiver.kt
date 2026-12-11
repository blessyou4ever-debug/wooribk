package com.personal.gyeongjobi.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

class NotificationBootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == Intent.ACTION_BOOT_COMPLETED || intent.action == Intent.ACTION_MY_PACKAGE_REPLACED) {
            // Credential-unlocked boot only. Android must already have granted notification access.
            NotificationConnection.requestIfNeeded(context.applicationContext)
        }
    }
}
