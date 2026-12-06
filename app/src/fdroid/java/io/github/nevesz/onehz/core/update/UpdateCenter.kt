package io.github.nevesz.onehz.core.update

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * No-op update controller for the F-Droid flavor.
 *
 * Updates are managed exclusively by the F-Droid client, so this flavor ships without
 * network code or the `INTERNET` permission.
 */
object UpdateCenter {
    private val _state = MutableStateFlow(UpdateState())
    val state: StateFlow<UpdateState> = _state.asStateFlow()

    fun init(context: Context) = Unit
    fun maybeCheckOnOpen(context: Context) = Unit
    fun checkNow(context: Context) = Unit
    fun setEnabled(context: Context, enabled: Boolean) = Unit
    fun setInterval(context: Context, interval: UpdateInterval) = Unit
    fun setChannel(context: Context, channel: UpdateChannel) = Unit
    fun dismiss(context: Context, tag: String) = Unit
}
