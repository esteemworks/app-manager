package io.github.esteemworks.apps

import android.app.Activity
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build as Os
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/** What is happening to one app right now. */
sealed class Progress {
    class Downloading(val percent: Int) : Progress()
    object Installing : Progress()
    /** Android shows its own question; the manager waits for the answer. */
    object Waiting : Progress()
    object Removing : Progress()
    class Failed(val message: String) : Progress()
}

/**
 * Installs, updates and removes the family's apps through Android's installer. A download is checked twice
 * before Android sees it: its SHA-256 against the catalog, and its package name and signing certificate against
 * the release. Only then does it go into an installer session, which on Android 12 and later asks no question
 * for an app this manager installed itself.
 */
object Installer {
    private val main = Handler(Looper.getMainLooper())
    private val running = HashMap<String, Progress>()
    private val listeners = ArrayList<() -> Unit>()

    /** True while the manager's screen is in front: only then may Android's questions be put to the user. */
    @Volatile var visible = false

    fun progress(id: String): Progress? = synchronized(running) { running[id] }

    fun busy(id: String) = progress(id).let { it != null && it !is Progress.Failed }

    fun listen(listener: () -> Unit) { listeners += listener }
    fun unlisten(listener: () -> Unit) { listeners -= listener }

    private fun set(id: String, p: Progress?) {
        synchronized(running) { if (p == null) running.remove(id) else running[id] = p }
        main.post { listeners.toList().forEach { it() } }
    }

    /** Whether Android lets the manager install apps. If not, the device's page to allow it is opened. */
    fun mayInstall(context: Context) = context.packageManager.canRequestPackageInstalls()

    fun openInstallPermission(activity: Activity) {
        try {
            activity.startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${activity.packageName}")))
        } catch (e: Exception) {
            // Some TVs leave this page out; the setup sheet says where else to find it.
            try { activity.startActivity(Intent(Settings.ACTION_SECURITY_SETTINGS)) } catch (_: Exception) {}
        }
    }

    /** Downloads, checks and installs the entry's build on a thread of its own. Returns at once. */
    fun install(context: Context, entry: Entry) {
        val app = context.applicationContext
        val id = entry.app.id
        if (busy(id)) return
        set(id, Progress.Downloading(0))
        Thread { installHere(app, entry) }.start()
    }

    /** The same as [install], on the calling thread: for the daily check, which must not end before the work. */
    fun installHere(context: Context, entry: Entry) {
        val id = entry.app.id
        set(id, Progress.Downloading(0))
        val problem = try {
            installNow(context, entry)
        } catch (e: Exception) {
            context.getString(R.string.failed_download)
        }
        if (problem != null) set(id, Progress.Failed(problem))
    }

    /** The work of [install]; returns what went wrong in words for the user, or null when Android took it. */
    private fun installNow(context: Context, entry: Entry): String? {
        val id = entry.app.id
        val build = entry.build ?: return context.getString(R.string.failed_no_build)
        val file = Device.file(build) ?: return context.getString(R.string.failed_no_build)
        val apk = File(context.cacheDir, "$id.apk")
        apk.delete()
        download(file.url, apk, file.size) { set(id, Progress.Downloading(it)) }
        set(id, Progress.Installing)
        if (sha256(apk) != file.sha256) { apk.delete(); return context.getString(R.string.failed_hash) }

        @Suppress("DEPRECATION")
        val archive = context.packageManager.getPackageArchiveInfo(apk.path, PackageManager.GET_SIGNING_CERTIFICATES)
        if (archive == null || archive.packageName != build.packageName) { apk.delete(); return context.getString(R.string.failed_package) }
        archive.applicationInfo?.let { it.sourceDir = apk.path; it.publicSourceDir = apk.path }
        if (build.certificateSha256 !in Installed.certs(archive)) { apk.delete(); return context.getString(R.string.failed_key) }

        val installer = context.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
            setAppPackageName(build.packageName)
            setSize(apk.length())
            setInstallReason(PackageManager.INSTALL_REASON_USER)
            if (Os.VERSION.SDK_INT >= 31) setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
            // Android 14: the manager becomes the app's update owner, so no other store updates it unasked.
            if (Os.VERSION.SDK_INT >= 34) setRequestUpdateOwnership(true)
        }
        val session = installer.createSession(params)
        installer.openSession(session).use { s ->
            apk.inputStream().use { input ->
                s.openWrite("base.apk", 0, apk.length()).use { out ->
                    input.copyTo(out, 64 * 1024)
                    s.fsync(out)
                }
            }
            val old = if (entry.state == State.OLD_ID) entry.installed?.packageName else null
            s.commit(status(context, session, id, KIND_INSTALL, old).intentSender)
        }
        apk.delete()
        return null
    }

    /** Asks Android to remove the package; Android asks the user every time. */
    fun uninstall(context: Context, id: String, pkg: String) {
        set(id, Progress.Removing)
        context.packageManager.packageInstaller.uninstall(pkg, status(context, pkg.hashCode(), id, KIND_UNINSTALL, null).intentSender)
    }

    /**
     * For an app from another source: removes it, and installs the family's build once Android reports it gone.
     * Its settings go with it; the app's page says so before.
     */
    fun reinstall(context: Context, entry: Entry) {
        val pkg = entry.installed?.packageName ?: return install(context, entry)
        Prefs(context).reinstall = entry.app.id
        uninstall(context, entry.app.id, pkg)
    }

    fun open(context: Context, pkg: String): Boolean {
        val pm = context.packageManager
        val intent = pm.getLeanbackLaunchIntentForPackage(pkg) ?: pm.getLaunchIntentForPackage(pkg) ?: return false
        return try { context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); true } catch (e: Exception) { false }
    }

    private const val KIND_INSTALL = "install"
    private const val KIND_UNINSTALL = "uninstall"
    private const val EXTRA_ID = "id"
    private const val EXTRA_KIND = "kind"
    private const val EXTRA_OLD = "old"

    private fun status(context: Context, code: Int, id: String, kind: String, old: String?): PendingIntent {
        val intent = Intent(context, InstallStatus::class.java)
            .setAction("io.github.esteemworks.apps.STATUS.$kind.$id")
            .putExtra(EXTRA_ID, id).putExtra(EXTRA_KIND, kind).putExtra(EXTRA_OLD, old)
        // Mutable: Android writes its answer into the intent.
        val flags = PendingIntent.FLAG_UPDATE_CURRENT or (if (Os.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0)
        return PendingIntent.getBroadcast(context, code, intent, flags)
    }

    /** Android's answer to an installation or a removal. */
    internal fun answer(context: Context, intent: Intent) {
        val id = intent.getStringExtra(EXTRA_ID) ?: return
        val kind = intent.getStringExtra(EXTRA_KIND)
        when (intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                @Suppress("DEPRECATION")
                val confirm = intent.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)
                if (confirm != null && visible) {
                    set(id, Progress.Waiting)
                    context.startActivity(confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                } else {
                    // In the background Android may not show its question; the app's tile says "Update" instead.
                    set(id, null)
                }
            }
            PackageInstaller.STATUS_SUCCESS -> {
                set(id, null)
                val prefs = Prefs(context)
                if (kind == KIND_UNINSTALL && prefs.reinstall == id) {
                    prefs.reinstall = null
                    val app = CatalogStore.cached(context)?.apps?.firstOrNull { it.id == id } ?: return
                    install(context, Installed.entry(context, app))
                }
                // Moved to the family's id: the old app goes, with a question from Android, while the user is here.
                val old = intent.getStringExtra(EXTRA_OLD)
                if (kind == KIND_INSTALL && old != null && visible) uninstall(context, id, old)
            }
            PackageInstaller.STATUS_FAILURE_ABORTED -> {
                if (kind == KIND_UNINSTALL) Prefs(context).reinstall = null
                set(id, null)
            }
            else -> {
                if (kind == KIND_UNINSTALL) Prefs(context).reinstall = null
                val said = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE)
                set(id, Progress.Failed(context.getString(R.string.failed_android, said ?: "")))
            }
        }
    }

    /** Fetches [address] into [into], following GitHub's redirect to its storage, and reports whole percents. */
    private fun download(address: String, into: File, size: Long, percent: (Int) -> Unit) {
        var url = URL(address)
        repeat(6) {
            val c = url.openConnection() as HttpURLConnection
            c.connectTimeout = 15_000
            c.readTimeout = 30_000
            c.instanceFollowRedirects = false
            c.setRequestProperty("User-Agent", "EsteemWorks/${BuildConfig.VERSION_NAME}")
            try {
                when (c.responseCode) {
                    in 300..399 -> url = URL(url, c.getHeaderField("Location"))
                    200 -> {
                        val total = if (size > 0) size else c.contentLengthLong
                        var done = 0L
                        var shown = -1
                        c.inputStream.use { input ->
                            into.outputStream().use { out ->
                                val buffer = ByteArray(64 * 1024)
                                while (true) {
                                    val n = input.read(buffer)
                                    if (n < 0) break
                                    out.write(buffer, 0, n)
                                    done += n
                                    val p = if (total > 0) (done * 100 / total).toInt().coerceIn(0, 100) else 0
                                    if (p != shown) { shown = p; percent(p) }
                                }
                            }
                        }
                        return
                    }
                    else -> error("HTTP ${c.responseCode}")
                }
            } finally {
                c.disconnect()
            }
        }
        error("Too many redirects")
    }

    private fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val n = input.read(buffer)
                if (n < 0) break
                digest.update(buffer, 0, n)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }
}

class InstallStatus : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) = Installer.answer(context, intent)
}
