package io.github.deserthouse.opticon.hook

import android.graphics.drawable.Icon
import java.lang.reflect.Method
import java.util.WeakHashMap

/** Resolve the row layout once at registration. Optimized SystemUI builds can inline either
 * getter, leaving just its backing field (e.g. mEntryAdapter on Android 17 CE2A.260420.019). */
internal class NotificationRowReader(rowClass: Class<*>) {
    private class Accessor(val type: Class<*>, val read: (Any) -> Any?)

    private fun accessor(owner: Class<*>, getter: String, field: String): Accessor? {
        try {
            val method = owner.getMethod(getter)
            return Accessor(method.returnType) { method.invoke(it) }
        } catch (_: NoSuchMethodException) {
            val member = try {
                owner.getDeclaredField(field).apply { isAccessible = true }
            } catch (_: NoSuchFieldException) {
                return null
            }
            return Accessor(member.type, member::get)
        }
    }

    private val entry = accessor(rowClass, "getEntryAdapter", "mEntryAdapter")
        ?: accessor(rowClass, "getEntry", "mEntry")
        ?: error("missing notification entry on ${rowClass.name}")
    private val sbn = accessor(entry.type, "getSbn", "mSbn")
        ?: error("missing status bar notification on ${entry.type.name}")

    fun read(row: Any): Any? = entry.read(row)?.let(sbn.read)
}

/**
 * Small-icon callbacks share the same attribution rules. A notification key can survive many
 * updates, so remember the owner only for the actual Notification object seen in the entry.
 * N = Notification, I = Icon. Tests supply payloads without an Android runtime.
 */
internal class SmallIconHook<N : Any, I : Any>(
    private val modulePackage: String,
    private val enabled: () -> Boolean,
    private val readIcon: (N) -> I?,
    private val resolve: (String, I?) -> I?,
    private val writeIcon: (N, I?) -> Unit,
    private val captureOriginal: (String, I?) -> Unit,
    private val warn: (String) -> Unit,
    private val note: (String) -> Unit,
) {
    companion object {
        /** Don't register bundle or other overloads that do not describe one notification. */
        fun targets(manager: Class<*>, name: String, entryClass: Class<*>): List<Method> =
            manager.declaredMethods.filter { method ->
                method.name == name && method.parameterTypes.count { entryClass.isAssignableFrom(it) } == 1
            }
    }

    // An entry is bound on the UI thread, builder recovery can run on a worker. Don't hold a
    // lock across icon loading. Keep no reference back to the notification or the entry.
    // Each publication gets a distinct identity, even if the owner and artwork are unchanged.
    private class Binding<I>(val owner: String, val original: I?, val written: I?, val fromEntry: Boolean)
    private val bindings = WeakHashMap<N, Binding<I>>()

    private fun eligible(pkg: String?) = !pkg.isNullOrBlank() && pkg != modulePackage

    /** Called before IconManager. Some ROMs add arguments, e.g. (entry, usingCache) on 17. */
    fun onEntry(
        creating: Boolean,
        args: List<*>,
        entryClass: Class<*>,
        posted: (Any) -> Pair<String, N>?,
    ) {
        val site = if (creating) "createIcons" else "updateIcons"
        try {
            if (!enabled()) return
            val entry = args.singleOrNull(entryClass::isInstance) ?: return
            val (pkg, n) = posted(entry) ?: return
            val bound = synchronized(bindings) {
                val current = readIcon(n)
                val prior = bindings[n]?.takeIf { current != null && current === it.written }
                val original = if (prior != null) prior.original else current
                // Builder recovery can run first. Clear conflicting artwork even if the
                // actual sender is excluded, has no rule, or fails during resolution.
                if (prior != null && prior.owner != pkg) writeIcon(n, original)
                Binding(pkg, original, prior?.takeIf { it.owner == pkg }?.written, true)
                    .also { bindings[n] = it }
            }
            if (!eligible(pkg)) return
            if (creating) captureOriginal(pkg, bound.original)
            replace(site, pkg, n, bound, bound.written ?: bound.original, bound.original)
        } catch (e: Throwable) {
            warn("$site replace: ${e.message}")
        }
    }

    /** Called after recoverBuilder. The resource package identifies the artwork, not the sender. */
    fun onRecovered(n: N, applicationPackage: (N, String) -> String?) {
        try {
            if (!enabled()) return
            val (binding, current) = synchronized(bindings) { bindings[n] to readIcon(n) }
            if (current != null && current === binding?.written) return
            // Only a fallback. Never turn arbitrary text from an extra into an icon path.
            val pkg = binding?.takeIf { it.fromEntry }?.owner ?: applicationPackage(n, "android.appInfo")
                ?.takeIf { it == "android" || IconFileName.isAppPackage(it) } ?: return
            if (!eligible(pkg)) return
            replace("recoverBuilder", pkg, n, binding, current, current)
        } catch (e: Throwable) {
            warn("recoverBuilder hook: ${e.message}")
        }
    }

    private fun replace(site: String, pkg: String, n: N, observed: Binding<I>?, current: I?, original: I?) {
        val replacement = resolve(pkg, original)
        if (replacement == null && current === original) return
        synchronized(bindings) {
            // Resolution may block. A newer entry (even a miss) or a framework write wins.
            if (bindings[n] !== observed || readIcon(n) !== current) return
            val next = replacement ?: original
            if (next !== current) writeIcon(n, next)
            bindings[n] = Binding(pkg, original, replacement, observed?.fromEntry == true)
        }
        if (replacement != null) note("$site: $pkg -> setSmallIcon replaced")
    }

    /** Last resort for a prebuilt RemoteViews action in an attached notification row. */
    fun onView(
        icon: I,
        type: Int,
        viewId: Int,
        resourcePackage: () -> String?,
        rowPackage: () -> String?,
    ): I? {
        if (type != Icon.TYPE_RESOURCE || viewId != android.R.id.icon) return null
        if (!enabled()) return null
        val pkg = resourcePackage() ?: return null
        if (!eligible(pkg) || pkg == "android" || rowPackage() != pkg) return null
        return resolve(pkg, icon)
    }
}
