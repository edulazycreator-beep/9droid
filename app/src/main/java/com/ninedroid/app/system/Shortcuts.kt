package com.ninedroid.app.system

import android.annotation.SuppressLint
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.Context
import android.content.Intent
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import android.widget.RemoteViews
import com.ninedroid.app.MainActivity
import com.ninedroid.app.R

private fun launchIntent(context: Context, action: String): Intent =
    Intent(context, MainActivity::class.java).apply {
        this.action = action
        flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
    }

private fun launchPending(context: Context, action: String, requestCode: Int): PendingIntent =
    PendingIntent.getActivity(
        context,
        requestCode,
        launchIntent(context, action),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
    )

/** Quick Settings tile: buka chat baru dari panel notifikasi. */
class ChatTileService : TileService() {

    override fun onStartListening() {
        super.onStartListening()
        qsTile?.apply {
            state = Tile.STATE_INACTIVE
            label = getString(R.string.tile_label)
            updateTile()
        }
    }

    @SuppressLint("StartActivityAndCollapseDeprecated")
    override fun onClick() {
        super.onClick()
        if (Build.VERSION.SDK_INT >= 34) {
            startActivityAndCollapse(launchPending(this, MainActivity.ACTION_NEW_CHAT, 30))
        } else {
            @Suppress("DEPRECATION")
            startActivityAndCollapse(launchIntent(this, MainActivity.ACTION_NEW_CHAT))
        }
    }
}

/** Widget layar utama: kolom "Tanya 9droid" + tombol suara. */
class QuickChatWidget : AppWidgetProvider() {

    override fun onUpdate(context: Context, manager: AppWidgetManager, appWidgetIds: IntArray) {
        appWidgetIds.forEach { id ->
            val views = RemoteViews(context.packageName, R.layout.widget_quick_chat).apply {
                setOnClickPendingIntent(R.id.widget_ask, launchPending(context, MainActivity.ACTION_NEW_CHAT, 40))
                setOnClickPendingIntent(R.id.widget_mic, launchPending(context, MainActivity.ACTION_VOICE, 41))
            }
            manager.updateAppWidget(id, views)
        }
    }
}
