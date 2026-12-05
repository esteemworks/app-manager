package io.github.esteemworks.apps

import android.content.Context

/** The few things the manager keeps between starts. Nothing about the user; nothing leaves the device. */
class Prefs(context: Context) {
    private val p = context.applicationContext.getSharedPreferences("manager", Context.MODE_PRIVATE)

    /** Install updates of apps this manager installed, without a question, once a day. On by default. */
    var auto: Boolean
        get() = p.getBoolean("auto", true)
        set(v) = p.edit().putBoolean("auto", v).apply()

    /** Offer pre-releases where one is newer than the stable release. Off by default. */
    var prereleases: Boolean
        get() = p.getBoolean("pre", false)
        set(v) = p.edit().putBoolean("pre", v).apply()

    /** When the catalog was last fetched, in milliseconds; 0 for never. */
    var lastCheck: Long
        get() = p.getLong("lastCheck", 0)
        set(v) = p.edit().putLong("lastCheck", v).apply()

    /** The device's tags as set by hand under Settings; null for "as the device says". */
    var deviceTags: Set<String>?
        get() = p.getString("device", null)?.split(',')?.filter { it.isNotBlank() }?.toSet()?.ifEmpty { null }
        set(v) = p.edit().putString("device", v?.joinToString(",")).apply()

    /**
     * The catalog id of an app that is being reinstalled: it was uninstalled to make room for the family's own
     * build, and is installed as soon as Android reports the removal.
     */
    var reinstall: String?
        get() = p.getString("reinstall", null)
        set(v) = p.edit().putString("reinstall", v).apply()
}
