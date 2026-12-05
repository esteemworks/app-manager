package io.github.esteemworks.apps

import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.os.Build as Os
import java.security.MessageDigest

/** Where an app of the catalog stands on this device. */
enum class State {
    /** Not on the device; the catalog has a build for it. */
    NOT_INSTALLED,

    /** Installed, signed with the family's key, as new as the release or newer. */
    UP_TO_DATE,

    /** Installed, signed with the family's key, and the release is newer. */
    UPDATE_READY,

    /** Installed under the family's package, but signed with another key: from another source. Updates cannot go on top. */
    OTHER_SOURCE,

    /** Not installed under the family's package, but under an older one the release replaces. */
    OLD_ID,

    /** In the catalog, but no build fits this device. */
    NOT_FOR_THIS_DEVICE,

    /**
     * Not installed for this user, but still on the TV, signed with another key: for another user, often one the TV
     * keeps out of sight, or kept by Android after an uninstall. Android allows one key per app on a TV, so it is
     * removed for every user first, with Android's own question, and then installed.
     */
    HIDDEN_COPY,
}

/** One app of the catalog together with what is on the device. */
class Entry(
    val app: CatalogApp,
    /** The release that counts: the pre-release where it is newer and pre-releases are on, else the stable one. */
    val release: Release?,
    val build: Build?,
    val state: State,
    /** The installed package, under the family's id or the old one; null when none. */
    val installed: PackageInfo?,
    /** True when Android lets this manager update the app without a question: it installed it, or it is the manager. */
    val silent: Boolean,
    /** An old id of the app still installed beside the family's own, after a move; null when none. */
    val leftover: PackageInfo?,
    /** The package of a [State.HIDDEN_COPY], which is removed for every user before the install. */
    val hiddenPackage: String? = null,
) {
    val installedVersion: String? get() = installed?.versionName
    val packageName: String? get() = build?.packageName ?: installed?.packageName
}

object Installed {
    /** Reads what is on the device for every app of the catalog. The manager itself is left out of the list. */
    fun entries(context: Context, catalog: Catalog?, includeSelf: Boolean = false): List<Entry> {
        catalog ?: return emptyList()
        return catalog.apps.filter { includeSelf || it.id != SELF_ID }.map { entry(context, it) }
    }

    const val SELF_ID = "app-manager"

    fun entry(context: Context, app: CatalogApp): Entry {
        val prefs = Prefs(context)
        val pre = app.prerelease?.takeIf { prefs.prereleases }
        // A pre-release only counts when a build of it fits; otherwise the stable release stays in charge.
        val preBuild = Device.fit(context, pre)
        val release = if (preBuild != null) pre else app.stable ?: pre
        val build = preBuild ?: Device.fit(context, release)
        val pm = context.packageManager
        // What is installed is read from every build the catalog knows, the pre-release's included even with
        // pre-releases off: an app installed from one must not drop out of the list.
        val everyBuild = listOfNotNull(app.stable, app.prerelease).flatMap { it.builds }
        val packages = (listOfNotNull(build?.packageName) + everyBuild.map { it.packageName }).distinct()
        val oldIds = (build?.replaces.orEmpty() + everyBuild.flatMap { it.replaces }).distinct() - packages.toSet()
        val own = packages.firstNotNullOfOrNull { info(pm, it) }
        val old = oldIds.firstNotNullOfOrNull { info(pm, it) }
        // A copy for another user is invisible to the plain lookup. Found on a TCL whose second user, which the TV
        // does not show, had a debug build: the install failed with Android's INSTALL_FAILED_UPDATE_INCOMPATIBLE.
        val hidden = if (own == null && build != null) packages.firstNotNullOfOrNull { hiddenCopy(pm, it) } else null
        val state = when {
            own != null && build != null && build.certificateSha256 !in certs(own) -> State.OTHER_SOURCE
            own != null && build != null && own.longVersionCode < build.versionCode -> State.UPDATE_READY
            own != null -> State.UP_TO_DATE
            build == null -> State.NOT_FOR_THIS_DEVICE
            hidden != null && build.certificateSha256 !in certs(hidden) -> State.HIDDEN_COPY
            old != null -> State.OLD_ID
            else -> State.NOT_INSTALLED
        }
        // Android 12 and later update without a question what the manager installed, and the manager itself.
        val silent = own != null && (own.packageName == context.packageName || installerOfRecord(context, own.packageName))
        return Entry(app, release, build, state, own ?: old, silent, if (own != null) old else null,
            if (state == State.HIDDEN_COPY) hidden?.packageName else null)
    }

    @Suppress("DEPRECATION")
    private fun info(pm: PackageManager, pkg: String): PackageInfo? = try {
        pm.getPackageInfo(pkg, PackageManager.GET_SIGNING_CERTIFICATES)
    } catch (e: PackageManager.NameNotFoundException) {
        null
    }

    /** The package when it is on the TV but not installed for this user (for another user, or kept by Android). */
    @Suppress("DEPRECATION")
    private fun hiddenCopy(pm: PackageManager, pkg: String): PackageInfo? = try {
        pm.getPackageInfo(pkg, PackageManager.GET_SIGNING_CERTIFICATES or PackageManager.MATCH_UNINSTALLED_PACKAGES)
            .takeIf { (it.applicationInfo?.flags ?: 0) and ApplicationInfo.FLAG_INSTALLED == 0 }
    } catch (e: PackageManager.NameNotFoundException) {
        null
    }

    /**
     * SHA-256 of the certificates the package is signed with, the past ones of a rotated key included. For an APK
     * file on Android 9 and 10 only the older field is filled; it is read when the newer one is empty.
     */
    @Suppress("DEPRECATION")
    fun certs(info: PackageInfo): Set<String> {
        val signing = info.signingInfo
        val signers = when {
            signing == null -> info.signatures
            signing.hasMultipleSigners() -> signing.apkContentsSigners
            else -> signing.signingCertificateHistory
        }
        return signers.orEmpty().map { sha256(it.toByteArray()) }.toSet()
    }
    fun sha256(bytes: ByteArray): String = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    /** Whether this manager installed the package; only then may Android 12 and later update it without asking. */
    fun installerOfRecord(context: Context, pkg: String): Boolean = try {
        val pm = context.packageManager
        val by = if (Os.VERSION.SDK_INT >= 30) {
            val source = pm.getInstallSourceInfo(pkg)
            if (Os.VERSION.SDK_INT >= 34) source.updateOwnerPackageName ?: source.installingPackageName
            else source.installingPackageName
        } else {
            @Suppress("DEPRECATION") pm.getInstallerPackageName(pkg)
        }
        by == context.packageName
    } catch (e: Exception) {
        false
    }
}
