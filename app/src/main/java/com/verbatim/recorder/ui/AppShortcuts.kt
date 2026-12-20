package com.verbatim.recorder.ui

import com.verbatim.recorder.S
import android.content.Context
import android.content.Intent
import androidx.core.content.pm.ShortcutInfoCompat
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.core.graphics.drawable.IconCompat
import com.verbatim.recorder.Graph
import com.verbatim.recorder.R

/** Long-press the app icon: Record (static), Library, and your latest recording. */
object AppShortcuts {
    fun update(context: Context) {
        runCatching {
            val list = mutableListOf(
                ShortcutInfoCompat.Builder(context, "library")
                    .setShortLabel(S(R.string.library))
                    .setLongLabel(S(R.string.open_library))
                    .setIcon(IconCompat.createWithResource(context, R.mipmap.ic_launcher))
                    .setIntent(Intent(context, MainActivity::class.java).setAction(MainActivity.ACTION_OPEN_LIBRARY))
                    .setRank(1)
                    .build()
            )
            Graph.library.items.value.filter { it.trashedAt == null && !it.isPrivate }.maxByOrNull { it.createdAt }?.let { r ->
                list += ShortcutInfoCompat.Builder(context, "latest")
                    .setShortLabel(r.title.take(24))
                    .setLongLabel(S(R.string.play) + r.title.take(40))
                    .setIcon(IconCompat.createWithResource(context, R.mipmap.ic_launcher))
                    .setIntent(
                        Intent(context, MainActivity::class.java)
                            .setAction(MainActivity.ACTION_OPEN_RECORDING)
                            .putExtra(MainActivity.EXTRA_RECORDING_ID, r.id)
                    )
                    .setRank(2)
                    .build()
            }
            ShortcutManagerCompat.setDynamicShortcuts(context, list)
        }
    }
}
