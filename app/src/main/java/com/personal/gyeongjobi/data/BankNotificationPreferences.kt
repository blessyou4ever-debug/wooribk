package com.personal.gyeongjobi.data

import android.content.Context
import com.personal.gyeongjobi.parser.AdditionalBank

/** Additional sources are explicitly opted in per bank; Woori's setting is unchanged. */
class BankNotificationPreferences(context: Context) {
    private val preferences = context.applicationContext.getSharedPreferences(
        "gyeongjobi_notification_sources", Context.MODE_PRIVATE
    )

    fun isEnabled(bank: AdditionalBank): Boolean = preferences.getBoolean(bank.packageName, false)

    fun setEnabled(bank: AdditionalBank, enabled: Boolean) {
        preferences.edit().putBoolean(bank.packageName, enabled).apply()
    }
}
