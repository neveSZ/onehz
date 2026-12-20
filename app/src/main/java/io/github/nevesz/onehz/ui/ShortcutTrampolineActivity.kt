package io.github.nevesz.onehz.ui

import android.app.Activity
import android.content.Intent
import android.os.Bundle

/**
 * Invisible entry point for the static launcher shortcuts.
 *
 * Static shortcut intents always launch with `FLAG_ACTIVITY_NEW_TASK | FLAG_ACTIVITY_CLEAR_TASK`.
 * Because this activity declares an empty task affinity, that flag only clears its own empty task;
 * it then forwards the shortcut action to [MainActivity] with `SINGLE_TOP | CLEAR_TOP` so the
 * existing instance receives it through `onNewIntent()` and keeps its current page.
 */
class ShortcutTrampolineActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val action = intent?.action
        if (action == MainActivity.ACTION_PAUSE ||
            action == MainActivity.ACTION_ECONOMY ||
            action == MainActivity.ACTION_DIAGNOSTICS
        ) {
            startActivity(
                Intent(this, MainActivity::class.java)
                    .setAction(action)
                    .addFlags(
                        Intent.FLAG_ACTIVITY_NEW_TASK or
                            Intent.FLAG_ACTIVITY_SINGLE_TOP or
                            Intent.FLAG_ACTIVITY_CLEAR_TOP
                    )
            )
        }
        finish()
    }
}
