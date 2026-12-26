package com.example.bankexpense.sms

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Telephony
import androidx.core.content.ContextCompat
import com.example.bankexpense.MainActivity
import com.example.bankexpense.data.AppRepository
import com.example.bankexpense.data.TransactionItem
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

class SmsReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Telephony.Sms.Intents.SMS_RECEIVED_ACTION) return
        val messages = Telephony.Sms.Intents.getMessagesFromIntent(intent) ?: return
        val appContext = context.applicationContext
        val repo = AppRepository.getInstance(appContext)
        val allowed = repo.getAllowedSendersSync()

        for (sms in messages) {
            val body = sms.messageBody ?: continue
            val sender = sms.originatingAddress ?: ""
            if (!SmsParser.isAllowedSender(sender, allowed)) continue

            val tx = SmsParser.parse(body, sender, sms.timestampMillis) ?: continue
            CoroutineScope(Dispatchers.IO).launch {
                if (repo.addTransactionFromSms(tx)) {
                    showNotification(appContext, tx)
                }
            }
        }
    }

    private fun showNotification(context: Context, tx: TransactionItem) {
        val channelId = "bank_tx_channel"
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                channelId,
                "معاملات البنك",
                NotificationManager.IMPORTANCE_HIGH
            ).apply { description = "إشعارات عند وصول معاملات جديدة" }
            nm.createNotificationChannel(channel)
        }

        val intent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val pendingIntent = PendingIntent.getActivity(
            context, 0, intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O)
            Notification.Builder(context, channelId)
        else
            @Suppress("DEPRECATION") Notification.Builder(context)

        val title = "عملية جديدة: ${tx.currency} ${tx.amount}"
        val body = "الرجاء فتح التطبيق لتكملة تصنيف المعاملة" +
                if (tx.merchant.isNotBlank()) " - ${tx.merchant}" else ""

        builder.setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(Notification.BigTextStyle().bigText(body))
            .setAutoCancel(true)
            .setContentIntent(pendingIntent)

        val notif = builder.build()
        try {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
                ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
            ) {
                nm.notify(tx.id.toInt(), notif)
            }
        } catch (_: SecurityException) {}
    }
}