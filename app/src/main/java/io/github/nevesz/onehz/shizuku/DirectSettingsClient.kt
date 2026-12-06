package io.github.nevesz.onehz.shizuku

import android.content.AttributionSource
import android.os.Binder
import android.os.Bundle
import android.os.DeadObjectException
import android.os.IBinder
import android.os.Process
import android.os.SystemClock
import android.util.Log
import java.lang.reflect.InvocationTargetException
import java.lang.reflect.Method
import java.util.concurrent.atomic.AtomicInteger

/**
 * In-process Binder client for Android's SettingsProvider (`content://settings`).
 *
 * Runs inside the privileged Shizuku UserService (UID 2000 shell or UID 0 root) so settings
 * reads, writes and deletes execute as a direct Binder RPC instead of forking `/system/bin/settings`
 * (`sh` + `cmd`). Any failure returns [CallResult.Unavailable] so the caller can fall back to
 * `/system/bin/cmd settings`.
 */
internal class DirectSettingsClient {

    sealed class CallResult {
        data class Ok(val value: String?) : CallResult()
        data object Unavailable : CallResult()
    }

    private data class Handle(
        val provider: Any,
        val callMethod: Method,
        val attribution: AttributionSource
    )

    private val token = Binder()
    private val lock = Any()
    private val directOps = AtomicInteger(0)

    @Volatile
    private var handle: Handle? = null

    @Volatile
    private var retryAfterMs = 0L

    val directCount: Int
        get() = directOps.get()

    val isActive: Boolean
        get() = handle != null

    fun get(namespace: String, key: String): CallResult {
        val extras = Bundle(1).apply { putInt(CALL_METHOD_USER_KEY, USER_SYSTEM) }
        return invoke("GET_$namespace", key, extras)
    }

    fun put(namespace: String, key: String, value: String): CallResult {
        val extras = Bundle(2).apply {
            putString(EXTRA_VALUE, value)
            putInt(CALL_METHOD_USER_KEY, USER_SYSTEM)
        }
        return invoke("PUT_$namespace", key, extras)
    }

    fun delete(namespace: String, key: String): CallResult {
        val extras = Bundle(1).apply { putInt(CALL_METHOD_USER_KEY, USER_SYSTEM) }
        return invoke("DELETE_$namespace", key, extras)
    }

    fun release() {
        val current = synchronized(lock) {
            val prev = handle
            handle = null
            prev
        } ?: return
        runCatching {
            val am = resolveActivityManager() ?: return@runCatching
            val method = am.javaClass.methods.firstOrNull {
                it.name == "removeContentProviderExternalAsUser" && it.parameterTypes.size == 3
            } ?: am.javaClass.methods.firstOrNull {
                it.name == "removeContentProviderExternal" && it.parameterTypes.size == 2
            } ?: return@runCatching
            when (method.parameterTypes.size) {
                3 -> method.invoke(am, AUTHORITY, token, USER_SYSTEM)
                2 -> method.invoke(am, AUTHORITY, token)
            }
        }
        // Keep current referenced only until release completes.
        current.hashCode()
    }

    private fun invoke(methodName: String, key: String, extras: Bundle): CallResult {
        val first = acquire() ?: return CallResult.Unavailable
        return when (val outcome = execute(first, methodName, key, extras)) {
            is ExecuteOutcome.Success -> {
                directOps.incrementAndGet()
                CallResult.Ok(outcome.value)
            }
            ExecuteOutcome.Dead -> {
                invalidate(first)
                val refreshed = acquire() ?: return CallResult.Unavailable
                when (val retry = execute(refreshed, methodName, key, extras)) {
                    is ExecuteOutcome.Success -> {
                        directOps.incrementAndGet()
                        CallResult.Ok(retry.value)
                    }
                    else -> {
                        disableTemporarily(refreshed)
                        CallResult.Unavailable
                    }
                }
            }
            ExecuteOutcome.Failed -> {
                disableTemporarily(first)
                CallResult.Unavailable
            }
        }
    }

    private sealed class ExecuteOutcome {
        data class Success(val value: String?) : ExecuteOutcome()
        data object Dead : ExecuteOutcome()
        data object Failed : ExecuteOutcome()
    }

    private fun execute(
        current: Handle,
        methodName: String,
        key: String,
        extras: Bundle
    ): ExecuteOutcome = try {
        val result = current.callMethod.invoke(
            current.provider,
            current.attribution,
            AUTHORITY,
            methodName,
            key,
            extras
        ) as? Bundle
        ExecuteOutcome.Success(result?.getString(EXTRA_VALUE))
    } catch (e: InvocationTargetException) {
        val cause = e.targetException ?: e
        if (cause is DeadObjectException) {
            ExecuteOutcome.Dead
        } else {
            Log.w(TAG, "direct settings $methodName($key) failed: ${cause.javaClass.simpleName}: ${cause.message}")
            ExecuteOutcome.Failed
        }
    } catch (t: Throwable) {
        Log.w(TAG, "direct settings $methodName($key) error: ${t.javaClass.simpleName}: ${t.message}")
        ExecuteOutcome.Failed
    }

    private fun acquire(): Handle? {
        handle?.let { return it }
        if (SystemClock.elapsedRealtime() < retryAfterMs) return null
        return synchronized(lock) {
            handle?.let { return@synchronized it }
            if (SystemClock.elapsedRealtime() < retryAfterMs) return@synchronized null
            val resolved = resolveHandle()
            if (resolved != null) {
                handle = resolved
            } else {
                retryAfterMs = SystemClock.elapsedRealtime() + RETRY_COOLDOWN_MS
            }
            resolved
        }
    }

    private fun invalidate(expected: Handle) {
        synchronized(lock) {
            if (handle === expected) handle = null
        }
    }

    private fun disableTemporarily(expected: Handle) {
        synchronized(lock) {
            if (handle === expected) handle = null
            retryAfterMs = SystemClock.elapsedRealtime() + RETRY_COOLDOWN_MS
        }
    }

    private fun resolveHandle(): Handle? = try {
        val am = resolveActivityManager() ?: return null
        val holder = acquireHolder(am) ?: return null
        val provider = readField(holder, "provider") ?: return null
        val callMethod = provider.javaClass.getMethod(
            "call",
            AttributionSource::class.java,
            String::class.java,
            String::class.java,
            String::class.java,
            Bundle::class.java
        )
        val uid = Process.myUid()
        val pkg = if (uid == Process.ROOT_UID) "root" else "com.android.shell"
        val attribution = AttributionSource.Builder(uid)
            .setPackageName(pkg)
            .build()
        Handle(provider, callMethod, attribution)
    } catch (t: Throwable) {
        Log.w(TAG, "direct settings unavailable, falling back to cmd: ${t.javaClass.simpleName}: ${t.message}")
        null
    }

    private fun resolveActivityManager(): Any? {
        val direct = runCatching {
            Class.forName("android.app.ActivityManager")
                .getMethod("getService")
                .invoke(null)
        }.getOrNull()
        if (direct != null) return direct
        return runCatching {
            val binder = Class.forName("android.os.ServiceManager")
                .getMethod("getService", String::class.java)
                .invoke(null, "activity") as? IBinder ?: return@runCatching null
            Class.forName("android.app.IActivityManager\$Stub")
                .getMethod("asInterface", IBinder::class.java)
                .invoke(null, binder)
        }.getOrNull()
    }

    private fun acquireHolder(am: Any): Any? {
        val fourArg = runCatching {
            am.javaClass.getMethod(
                "getContentProviderExternal",
                String::class.java,
                java.lang.Integer.TYPE,
                IBinder::class.java,
                String::class.java
            )
        }.getOrNull()
        if (fourArg != null) {
            return fourArg.invoke(am, AUTHORITY, USER_SYSTEM, token, CALLER_TAG)
        }
        val threeArg = runCatching {
            am.javaClass.getMethod(
                "getContentProviderExternal",
                String::class.java,
                java.lang.Integer.TYPE,
                IBinder::class.java
            )
        }.getOrNull() ?: return null
        return threeArg.invoke(am, AUTHORITY, USER_SYSTEM, token)
    }

    private fun readField(target: Any, name: String): Any? {
        var current: Class<*>? = target.javaClass
        while (current != null) {
            val field = runCatching { current.getDeclaredField(name) }.getOrNull()
            if (field != null) {
                field.isAccessible = true
                return field.get(target)
            }
            current = current.superclass
        }
        return null
    }

    private companion object {
        const val TAG = "OneHzSettings"
        const val AUTHORITY = "settings"
        const val CALLER_TAG = "*cmd*"
        const val EXTRA_VALUE = "value"
        const val CALL_METHOD_USER_KEY = "_user"
        const val USER_SYSTEM = 0
        const val RETRY_COOLDOWN_MS = 30_000L
    }
}
