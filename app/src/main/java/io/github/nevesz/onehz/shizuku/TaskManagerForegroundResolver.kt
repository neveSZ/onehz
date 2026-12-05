package io.github.nevesz.onehz.shizuku

import android.content.ComponentName
import android.os.IBinder
import android.os.SystemClock
import io.github.nevesz.onehz.core.ForegroundTaskSelector
import java.lang.reflect.Method

/**
 * Reads the focused task through the hidden ActivityTaskManager binder.
 *
 * The UserService runs as shell, so the privileged task APIs are reachable without adding any
 * permission to the app. Method names are resolved at runtime because their overloads differ
 * across Android versions. Any failure returns null so the caller can fall back to the activity
 * dump.
 */
internal class TaskManagerForegroundResolver {

    private enum class Kind { SINGLE, LIST }

    private data class Api(
        val iface: Any,
        val method: Method,
        val kind: Kind,
        val args: Array<Any?>
    )

    private data class Candidate(
        val name: String,
        val args: Array<Any?>,
        val kind: Kind
    )

    @Volatile
    private var api: Api? = null

    @Volatile
    private var nextAttemptAt = 0L

    fun topPackage(): String? {
        val resolved = api ?: resolve() ?: return null
        return try {
            val result = resolved.method.invoke(resolved.iface, *resolved.args)
            val tasks = if (resolved.kind == Kind.SINGLE) {
                listOf(result)
            } else {
                result as? List<*> ?: emptyList()
            }
            for (task in tasks) {
                if (task == null) continue
                val top = readField(task, "topActivity") as? ComponentName
                val selected = ForegroundTaskSelector.select(
                    packageName = top?.packageName,
                    displayId = readField(task, "displayId") as? Int,
                    userId = readField(task, "userId") as? Int
                )
                if (selected != null) return selected
            }
            null
        } catch (t: Throwable) {
            disableForNow()
            null
        }
    }

    private fun resolve(): Api? {
        val now = SystemClock.elapsedRealtime()
        if (now < nextAttemptAt) return null
        return try {
            val managerClass = Class.forName("android.app.ActivityTaskManager")
            val stubClass = Class.forName("android.app.IActivityTaskManager\$Stub")
            val asInterface = stubClass.getMethod("asInterface", IBinder::class.java)
            val binder = managerClass.getMethod("getService").invoke(null) as? IBinder ?: run {
                disableForNow()
                return null
            }
            val iface = asInterface.invoke(null, binder) ?: run {
                disableForNow()
                return null
            }
            for (candidate in candidates()) {
                val method = runCatching {
                    iface.javaClass.getMethod(candidate.name, *parameterTypes(candidate.args))
                }.getOrNull() ?: continue
                val resolved = Api(iface, method, candidate.kind, candidate.args)
                api = resolved
                return resolved
            }
            disableForNow()
            null
        } catch (t: Throwable) {
            disableForNow()
            null
        }
    }

    private fun candidates(): List<Candidate> = listOf(
        Candidate("getFocusedRootTaskInfo", emptyArray(), Kind.SINGLE),
        Candidate("getAllRootTaskInfosOnDisplay", arrayOf(DEFAULT_DISPLAY), Kind.LIST),
        Candidate("getTasks", arrayOf(MAX_TASKS, false, false, DEFAULT_DISPLAY), Kind.LIST),
        Candidate("getTasks", arrayOf(MAX_TASKS, false, false), Kind.LIST)
    )

    private fun parameterTypes(args: Array<Any?>): Array<Class<*>> =
        Array(args.size) { index ->
            when (val value = args[index]) {
                is Int -> java.lang.Integer.TYPE
                is Boolean -> java.lang.Boolean.TYPE
                else -> value?.javaClass ?: Any::class.java
            }
        }

    private fun readField(target: Any, name: String): Any? {
        var current: Class<*>? = target.javaClass
        while (current != null) {
            val field = runCatching { current.getDeclaredField(name) }.getOrNull()
            if (field != null) {
                field.isAccessible = true
                return runCatching { field.get(target) }.getOrNull()
            }
            current = current.superclass
        }
        return null
    }

    private fun disableForNow() {
        api = null
        nextAttemptAt = SystemClock.elapsedRealtime() + RETRY_COOLDOWN_MS
    }

    private companion object {
        const val DEFAULT_DISPLAY = 0
        const val MAX_TASKS = 1
        const val RETRY_COOLDOWN_MS = 30_000L
    }
}
