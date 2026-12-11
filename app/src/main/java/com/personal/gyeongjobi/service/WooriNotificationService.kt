package com.personal.gyeongjobi.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import android.content.pm.PackageManager
import androidx.core.content.ContextCompat
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import androidx.core.app.NotificationCompat
import com.personal.gyeongjobi.data.AppDatabase
import com.personal.gyeongjobi.data.BankNotificationPreferences
import com.personal.gyeongjobi.parser.AdditionalBank
import com.personal.gyeongjobi.parser.BankNotificationParser
import com.personal.gyeongjobi.data.ExpenseEntity
import com.personal.gyeongjobi.data.FilterPreferences
import com.personal.gyeongjobi.parser.ParseOutcome
import com.personal.gyeongjobi.parser.WooriNotificationParser
import com.personal.gyeongjobi.ui.MainActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.cancel
import kotlinx.coroutines.CancellationException

class WooriNotificationService : NotificationListenerService() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onListenerConnected() {
        super.onListenerConnected()
        NotificationConnection.setConnected(true)
        // Don't replay active notifications. Old payments must not become new candidates.
    }

    override fun onListenerDisconnected() {
        super.onListenerDisconnected()
        NotificationConnection.setConnected(false)
        NotificationConnection.requestIfNeeded(applicationContext)
    }

    override fun onDestroy() {
        NotificationConnection.setConnected(false)
        serviceScope.cancel()
        super.onDestroy()
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        super.onNotificationPosted(sbn)
        if (sbn == null) return

        val packageName = sbn.packageName ?: return
        val isWoori = packageName == WooriNotificationParser.WOORI_PACKAGE_NAME
        val additional = if (isWoori) null else {
            val bank = AdditionalBank.fromPackage(packageName) ?: return
            if (!BankNotificationPreferences(applicationContext).isEnabled(bank)) return
            bank
        }

        val notification = sbn.notification ?: return
        if (!isWoori && notification.flags and Notification.FLAG_GROUP_SUMMARY != 0) return
        val extras = notification.extras ?: return
        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty()
        val bigText = extras.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString()
        val normalText = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString()
        val body = if (!bigText.isNullOrBlank()) bigText else normalText.orEmpty()

        if (isWoori && !title.contains("입출금") && !body.contains("[출금]")) return

        val config = FilterPreferences(applicationContext).currentConfig()
        val outcome = if (additional == null) {
            WooriNotificationParser.parseNotification(title, body, config)
        } else {
            BankNotificationParser.parse(additional, title, body, sbn.postTime, config)
        }

        if (outcome is ParseOutcome.Matched) {
            serviceScope.launch {
                val dao = AppDatabase.getInstance(applicationContext).expenseDao()
                try {
                    val insertedId = dao.insertIgnore(outcome.entity)
                    if (insertedId != -1L) showDetectedNotification(outcome.entity)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: android.database.sqlite.SQLiteException) {
                    // Do not log a transaction or let one failed write terminate the listener.
                }
            }
        }
    }

    private fun showDetectedNotification(entity: ExpenseEntity) {
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (!manager.areNotificationsEnabled()) return
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(this, android.Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) return
        val channelId = "gyeongjobi_detect_channel"

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                channelId,
                "경조비 지출 감지 알림",
                NotificationManager.IMPORTANCE_DEFAULT
            ).apply {
                description = "출금 알림에서 경조비 후보가 감지되었을 때 알려줍니다."
            }
            manager.createNotificationChannel(channel)
        }

        val intent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val pendingIntent = PendingIntent.getActivity(
            this,
            entity.dedupKey.hashCode(),
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val notification = NotificationCompat.Builder(this, channelId)
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle("경조비 확인 대기")
            .setContentText("앱에서 새 후보를 확인하세요.")
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setAutoCancel(true)
            .setContentIntent(pendingIntent)
            .build()

        // Revocation between permission check and notify must not affect an existing DB entry.
        runCatching { manager.notify(entity.dedupKey.hashCode(), notification) }
    }
}
