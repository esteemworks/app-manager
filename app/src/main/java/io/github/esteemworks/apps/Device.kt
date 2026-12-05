package io.github.esteemworks.apps

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build as Os

/**
 * What kind of device this is, in the fixed tags of STANDARD section 11. The manager offers only builds whose tags
 * meet these. A device that says nothing about itself (a stick that does not report as a TV) is set by hand under
 * Settings; that choice wins.
 */
object Device {
    const val ANDROID_TV = "android-tv"
    const val GOOGLE_TV = "google-tv"
    const val FIRE_TV = "fire-tv"
    const val AUTOMOTIVE = "android-automotive"
    const val PHONE = "android-phone"
    const val TABLET = "android-tablet"

    /** What the device says about itself. */
    fun detected(context: Context): Set<String> {
        val pm = context.packageManager
        val tags = HashSet<String>()
        val tv = pm.hasSystemFeature(PackageManager.FEATURE_LEANBACK)
        if (tv) tags += ANDROID_TV
        // Google TV: its own home screen (launcherx) is on every Google TV set, the Chromecast with Google TV included,
        // which reports no feature of its own. com.google.android.tv.installed does not count: a plain Android TV with
        // the old home screen (a Grundig, Android 11) reports it too. A set with neither counts as Android TV only,
        // which offers at worst too little, never what does not fit.
        if (tv && (GOOGLE_TV_FEATURES.any { pm.hasSystemFeature(it) } || installed(pm, GOOGLE_TV_HOME))) tags += GOOGLE_TV
        if (pm.hasSystemFeature("amazon.hardware.fire_tv")) { tags += FIRE_TV; tags += ANDROID_TV }
        if (pm.hasSystemFeature(PackageManager.FEATURE_AUTOMOTIVE)) tags += AUTOMOTIVE
        if (tags.isEmpty()) {
            val tablet = context.resources.configuration.smallestScreenWidthDp >= 600
            tags += if (tablet) TABLET else PHONE
        }
        return tags
    }

    private val GOOGLE_TV_FEATURES = listOf(
        "com.google.android.feature.GOOGLE_EXPERIENCE_TV",
    )

    /** Google TV's own home screen: there on every Google TV set, the Chromecast with Google TV included. */
    private const val GOOGLE_TV_HOME = "com.google.android.apps.tv.launcherx"

    private fun installed(pm: PackageManager, pkg: String) = try {
        pm.getPackageInfo(pkg, 0); true
    } catch (e: PackageManager.NameNotFoundException) {
        false
    }

    /** The tags that count: the hand-set choice if there is one, else what the device says. */
    fun tags(context: Context): Set<String> = Prefs(context).deviceTags ?: detected(context)

    /** The first build of a release that fits this device, or null. */
    fun fit(context: Context, release: Release?): Build? {
        release ?: return null
        val tags = tags(context)
        return release.builds.firstOrNull { b ->
            b.tags.any { it in tags } && b.minSdk <= Os.VERSION.SDK_INT && file(b) != null
        }
    }

    /** The file for this device's processor: the first ABI it supports that the build has, else a universal one. */
    fun file(build: Build): ApkFile? {
        for (abi in Os.SUPPORTED_ABIS) build.files.firstOrNull { it.abi == abi }?.let { return it }
        return build.files.firstOrNull { it.abi == "universal" }
    }

    /** "Android TV 12, 32 bit", as the app page says it. */
    fun describe(context: Context): String {
        val kind = when {
            GOOGLE_TV in tags(context) -> "Google TV"
            ANDROID_TV in tags(context) -> "Android TV"
            AUTOMOTIVE in tags(context) -> "Android Automotive"
            else -> "Android"
        }
        val bits = if (Os.SUPPORTED_64_BIT_ABIS.isNotEmpty()) 64 else 32
        return context.getString(R.string.device_line, kind, Os.VERSION.RELEASE, bits)
    }
}
