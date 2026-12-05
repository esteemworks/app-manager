package io.github.esteemworks.apps

import android.content.Context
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
    /** True when Android lets this manager update the app without a question: it installed it itself. */
    val silent: Boolean,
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
        // Without a fitting build, the family's packages of any build of the release still say what is installed.
        val packages = (build?.let { listOf(it) } ?: release?.builds.orEmpty()).map { it.packageName }.distinct()
        val own = packages.firstNotNullOfOrNull { info(pm, it) }
        val old = if (own == null) (build?.replaces ?: release?.builds?.flatMap { it.replaces }.orEmpty())
            .firstNotNullOfOrNull { info(pm, it) } else null
        val installed = own ?: old
        val state = when {
            own != null && build != null && build.certificateSha256 !in certs(own) -> State.OTHER_SOURCE
            own != null && build != null && own.longVersionCode < build.versionCode -> State.UPDATE_READY
            own != null -> State.UP_TO_DATE
            build == null -> State.NOT_FOR_THIS_DEVICE
            old != null -> State.OLD_ID
            else -> State.NOT_INSTALLED
        }
        return Entry(app, release, build, state, installed, own != null && installerOfRecord(context, own.packageName))
    }

    @Suppress("DEPRECATION")
    private fun info(pm: PackageManager, pkg: String): PackageInfo? = try {
        pm.getPackageInfo(pkg, PackageManager.GET_SIGNING_CERTIFICATES)
    } catch (e: PackageManager.NameNotFoundException) {
        null
    }

    /** SHA-256 of the certificates the package is signed with, the past ones of a rotated key included. */
    fun certs(info: PackageInfo): Set<String> {
        val signing = info.signingInfo ?: return emptySet()
        val signers = if (signing.hasMultipleSigners()) signing.apkContentsSigners else signing.signingCertificateHistory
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
