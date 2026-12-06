package io.github.nevesz.onehz.shizuku

import android.content.ComponentName
import android.os.IBinder
import android.os.SystemClock
import android.util.Log
import io.github.nevesz.onehz.core.ForegroundTaskSelector
import java.lang.reflect.Method

/**
 * Reads the focused task and any pinned (PiP) task through the hidden ActivityTaskManager binder.
 *
 * The UserService runs as shell, so the privileged task APIs are reachable without adding any
 * permission to the app. Method names are resolved at runtime because their overloads differ
 * across Android versions. Any failure returns null so the caller can fall back to the activity
 * dump.
 */
internal class TaskManagerForegroundResolver {

    data class TaskSnapshot(
        val topPackage: String?,
        val pipPackage: String?
    )

    internal data class TaskEntry(
        val packageName: String?,
        val displayId: Int?,
        val userId: Int?,
        val windowingMode: Int?,
        val visible: Boolean?,
        val focused: Boolean?
    )

    private enum class Kind { SINGLE, LIST }

    private data class BoundCall(
        val iface: Any,
        val method: Method,
        val kind: Kind,
        val args: Array<Any?>
    )

    private data class Api(
        val focused: BoundCall?,
        val list: BoundCall?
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
            resolved.focused?.let { call ->
                val entries = invokeEntries(call)
                extractSnapshot(entries).topPackage?.let { return it }
            }
            resolved.list?.let { call ->
                val entries = invokeEntries(call)
                extractSnapshot(entries).topPackage
            }
        } catch (t: Throwable) {
            Log.w(TAG, "topPackage binder failed: ${t.javaClass.simpleName}: ${t.message}")
            disableForNow()
            null
        }
    }

    /**
     * Reads foreground and pinned/PiP tasks in one ActivityTaskManager Binder call.
     * Returns null when the structured API is unavailable so the caller falls back to dumpsys.
     */
    fun snapshot(): TaskSnapshot? {
        val resolved = api ?: resolve() ?: return null
        val listCall = resolved.list
        return try {
            if (listCall != null) {
                val entries = invokeEntries(listCall)
                val fromList = extractSnapshot(entries)
                if (fromList.topPackage != null || resolved.focused == null) {
                    return fromList
                }
                val focusedPkg = extractSnapshot(invokeEntries(resolved.focused)).topPackage
                return fromList.copy(topPackage = focusedPkg)
            }
            // If only getFocusedRootTaskInfo is available, we cannot reliably see a separate
            // pinned PiP task; let the caller decide whether to fall back.
            null
        } catch (t: Throwable) {
            Log.w(TAG, "snapshot binder failed: ${t.javaClass.simpleName}: ${t.message}")
            disableForNow()
            null
        }
    }

    private fun invokeEntries(call: BoundCall): List<TaskEntry> {
        val result = call.method.invoke(call.iface, *call.args)
        val tasks = if (call.kind == Kind.SINGLE) {
            listOfNotNull(result)
        } else {
            (result as? List<*>)?.filterNotNull().orEmpty()
        }
        return tasks.map(::toEntry)
    }

    private fun toEntry(task: Any): TaskEntry {
        val top = (readField(task, "topActivity") as? ComponentName)
            ?: (readField(task, "realActivity") as? ComponentName)
            ?: (readField(task, "baseActivity") as? ComponentName)
        val displayId = readField(task, "displayId") as? Int
        val userId = readField(task, "userId") as? Int
        val visible = (readField(task, "isVisible") as? Boolean)
            ?: (readField(task, "visible") as? Boolean)
        val focused = readField(task, "isFocused") as? Boolean
        val windowingMode = readWindowingMode(task)
        return TaskEntry(
            packageName = top?.packageName,
            displayId = displayId,
            userId = userId,
            windowingMode = windowingMode,
            visible = visible,
            focused = focused
        )
    }

    private fun readWindowingMode(task: Any): Int? {
        val config = readField(task, "configuration") ?: return null
        val windowConfig = readField(config, "windowConfiguration") ?: return null
        return runCatching {
            windowConfig.javaClass.getMethod("getWindowingMode").invoke(windowConfig) as? Int
        }.getOrNull()
    }

    private fun resolve(): Api? {
        val now = SystemClock.elapsedRealtime()
        if (now < nextAttemptAt) return null
        return try {
            val iface = resolveServiceInterface() ?: run {
                disableForNow()
                return null
            }
            val focused = findFirstCall(iface, focusedCandidates())
            val list = findFirstCall(iface, listCandidates())
            if (focused == null && list == null) {
                disableForNow()
                return null
            }
            val resolved = Api(focused = focused, list = list)
            api = resolved
            resolved
        } catch (t: Throwable) {
            Log.w(TAG, "ActivityTaskManager resolve failed: ${t.javaClass.simpleName}: ${t.message}")
            disableForNow()
            null
        }
    }

    /**
     * `ActivityTaskManager.getService()` already returns the `IActivityTaskManager` proxy.
     * Fall back to `ServiceManager.getService("activity_task")` if that helper is absent.
     */
    private fun resolveServiceInterface(): Any? {
        val direct = runCatching {
            val raw = Class.forName("android.app.ActivityTaskManager")
                .getMethod("getService")
                .invoke(null) ?: return@runCatching null
            if (raw is IBinder) {
                Class.forName("android.app.IActivityTaskManager\$Stub")
                    .getMethod("asInterface", IBinder::class.java)
                    .invoke(null, raw)
            } else {
                raw
            }
        }.getOrNull()
        if (direct != null) return direct

        return runCatching {
            val binder = Class.forName("android.os.ServiceManager")
                .getMethod("getService", String::class.java)
                .invoke(null, "activity_task") as? IBinder ?: return@runCatching null
            Class.forName("android.app.IActivityTaskManager\$Stub")
                .getMethod("asInterface", IBinder::class.java)
                .invoke(null, binder)
        }.getOrNull()
    }

    private fun findFirstCall(iface: Any, candidates: List<Candidate>): BoundCall? {
        for (candidate in candidates) {
            val method = runCatching {
                iface.javaClass.getMethod(candidate.name, *parameterTypes(candidate.args))
            }.getOrNull() ?: continue
            return BoundCall(iface, method, candidate.kind, candidate.args)
        }
        return null
    }

    private fun focusedCandidates(): List<Candidate> = listOf(
        Candidate("getFocusedRootTaskInfo", emptyArray(), Kind.SINGLE)
    )

    private fun listCandidates(): List<Candidate> = listOf(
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
                return field.get(target)
            }
            current = current.superclass
        }
        return null
    }

    private fun disableForNow() {
        api = null
        nextAttemptAt = SystemClock.elapsedRealtime() + RETRY_COOLDOWN_MS
    }

    internal companion object {
        const val TAG = "OneHzTaskResolver"
        const val DEFAULT_DISPLAY = 0
        const val MAX_TASKS = 8
        const val RETRY_COOLDOWN_MS = 30_000L
        const val WINDOWING_MODE_PINNED = 2

        internal fun extractSnapshot(entries: List<TaskEntry>): TaskSnapshot {
            var pipPackage: String? = null
            var focusedPackage: String? = null
            var visiblePackage: String? = null
            var fallbackPackage: String? = null

            for (entry in entries) {
                val selected = ForegroundTaskSelector.select(
                    packageName = entry.packageName,
                    displayId = entry.displayId,
                    userId = entry.userId
                ) ?: continue

                if (entry.windowingMode == WINDOWING_MODE_PINNED) {
                    if (pipPackage == null && entry.visible != false) {
                        pipPackage = selected
                    }
                    continue
                }

                if (entry.focused == true && focusedPackage == null) {
                    focusedPackage = selected
                }
                if (entry.visible != false && visiblePackage == null) {
                    visiblePackage = selected
                }
                if (fallbackPackage == null) {
                    fallbackPackage = selected
                }
            }

            return TaskSnapshot(
                topPackage = focusedPackage ?: visiblePackage ?: fallbackPackage,
                pipPackage = pipPackage
            )
        }
    }
}
