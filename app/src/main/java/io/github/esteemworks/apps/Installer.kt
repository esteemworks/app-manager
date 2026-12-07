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
import android.os.StatFs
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
    /** Android's open questions, per app: asked again when the user comes back to the row without answering. */
    private val questions = HashMap<String, Intent>()
    private val listeners = ArrayList<(Boolean) -> Unit>()

    /** True while the manager's screen is in front: only then may Android's questions be put to the user. */
    @Volatile var visible = false

    fun progress(id: String): Progress? = synchronized(running) { running[id] }

    fun busy(id: String) = progress(id).let { it != null && it !is Progress.Failed }

    /** A listener hears every change; its argument is true when what is installed may have changed. */
    fun listen(listener: (Boolean) -> Unit) { listeners += listener }
    fun unlisten(listener: (Boolean) -> Unit) { listeners -= listener }

    private fun set(id: String, p: Progress?) {
        synchronized(running) { if (p == null) running.remove(id) else running[id] = p }
        val final = p == null || p is Progress.Failed
        main.post { listeners.toList().forEach { it(final) } }
    }

    /** Claims the app for one piece of work; false when another is running. One step, so two cannot both win. */
    private fun begin(id: String, p: Progress): Boolean {
        synchronized(running) {
            val now = running[id]
            if (now != null && now !is Progress.Failed) return false
            running[id] = p
        }
        main.post { listeners.toList().forEach { it(false) } }
        return true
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

    /**
     * Puts Android's open question for the app again, when it was left without an answer (with Home, say).
     * False when there is none.
     */
    fun askAgain(context: Context, id: String): Boolean {
        val question = synchronized(running) { questions[id] } ?: return false
        return try { context.startActivity(Intent(question).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); true } catch (e: Exception) { false }
    }

    /** Downloads, checks and installs the entry's build on a thread of its own. Returns at once. */
    fun install(context: Context, entry: Entry) {
        val app = context.applicationContext
        if (!begin(entry.app.id, Progress.Downloading(0))) return
        Thread { work(app, entry) }.start()
    }

    /** The same as [install], on the calling thread: for the check in the background, which must not end before the work. */
    fun installHere(context: Context, entry: Entry) {
        if (begin(entry.app.id, Progress.Downloading(0))) work(context, entry)
    }

    private fun work(context: Context, entry: Entry) {
        val problem = try {
            installNow(context, entry)
        } catch (e: Exception) {
            context.getString(R.string.failed_download)
        }
        if (problem != null) set(entry.app.id, Progress.Failed(problem))
    }

    /** The work of [install]; returns what went wrong in words for the user, or null when Android took it. */
    private fun installNow(context: Context, entry: Entry): String? {
        val id = entry.app.id
        val build = entry.build ?: return context.getString(R.string.failed_no_build)
        val file = Device.file(build) ?: return context.getString(R.string.failed_no_build)
        // The download, Android's copy of it and the installed app each take about the file's size: a TV with less
        // free room fails late and with Android's words, so it is said here, before anything is loaded.
        if (file.size > 0) {
            val free = StatFs(context.cacheDir.path).availableBytes
            val need = file.size * 3
            if (free < need) return context.getString(R.string.failed_space, mb(need), mb(free))
        }
        // A file of its own per run, so no other run can write into it.
        val apk = File(context.cacheDir, "$id-${System.nanoTime()}.apk")
        try {
            download(file.url, apk, file.size) { set(id, Progress.Downloading(it)) }
            set(id, Progress.Installing)
            if (sha256(apk) != file.sha256) return context.getString(R.string.failed_hash)

            // Android 9 and 10 read the certificates of an archive only with GET_SIGNATURES; later ones with either.
            @Suppress("DEPRECATION")
            val archive = context.packageManager.getPackageArchiveInfo(
                apk.path, PackageManager.GET_SIGNING_CERTIFICATES or PackageManager.GET_SIGNATURES,
            )
            if (archive == null || archive.packageName != build.packageName) return context.getString(R.string.failed_package)
            if (build.certificateSha256 !in Installed.certs(archive)) return context.getString(R.string.failed_key)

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
            try {
                installer.openSession(session).use { s ->
                    apk.inputStream().use { input ->
                        s.openWrite("base.apk", 0, apk.length()).use { out ->
                            input.copyTo(out, 64 * 1024)
                            s.fsync(out)
                        }
                    }
                    s.commit(status(context, session, id, KIND_INSTALL).intentSender)
                }
            } catch (e: Exception) {
                runCatching { installer.abandonSession(session) }
                return context.getString(R.string.failed_android, "")
            }
            return null
        } finally {
            apk.delete()
        }
    }

    /** Asks Android to remove the package; Android asks the user every time. */
    fun uninstall(context: Context, id: String, pkg: String) = remove(context, id, pkg, KIND_UNINSTALL)

    /**
     * For an app from another source or a hidden copy: removes it for every user on the TV, with Android's own
     * question, and installs the family's build once it is gone. Android allows one key per app on a TV, so a copy
     * left for another user (one the TV does not show, say) would block the install; this user cannot reach it, but
     * Android's uninstaller can. Its settings go with it; the app's page says so before.
     */
    fun reinstall(activity: Activity, entry: Entry) {
        val pkg = entry.installed?.packageName ?: entry.hiddenPackage ?: return install(activity, entry)
        val id = entry.app.id
        if (!begin(id, Progress.Removing)) return
        removing = id
        try {
            @Suppress("DEPRECATION")
            activity.startActivityForResult(
                Intent(Intent.ACTION_UNINSTALL_PACKAGE, Uri.parse("package:$pkg"))
                    .putExtra(EXTRA_ALL_USERS, true)
                    .putExtra(Intent.EXTRA_RETURN_RESULT, true),
                REQUEST_REMOVE,
            )
        } catch (e: Exception) {
            // A TV without Android's uninstaller page: removed for this user, as before.
            removing = null
            done(id, null)
            remove(activity, id, pkg, KIND_REINSTALL)
        }
    }

    /**
     * Back from Android's uninstaller: installs the family's build if the copy is gone. What is on the device
     * decides, not the answer's code, which TVs fill in differently.
     */
    fun removed(context: Context) {
        val id = removing ?: return
        removing = null
        done(id, null)
        val app = CatalogStore.cached(context)?.apps?.firstOrNull { it.id == id } ?: return
        val entry = Installed.entry(context, app)
        if (entry.state == State.NOT_INSTALLED) install(context, entry)
    }

    /** The app whose removal for every user is under way in Android's uninstaller; null when none. */
    @Volatile private var removing: String? = null
    const val REQUEST_REMOVE = 41
    /** Intent.EXTRA_UNINSTALL_ALL_USERS, which the SDK keeps hidden; Android's uninstaller reads it. */
    private const val EXTRA_ALL_USERS = "android.intent.extra.UNINSTALL_ALL_USERS"

    private fun remove(context: Context, id: String, pkg: String, kind: String) {
        if (!begin(id, Progress.Removing)) return
        try {
            context.packageManager.packageInstaller.uninstall(pkg, status(context, pkg.hashCode(), id, kind).intentSender)
        } catch (e: Exception) {
            set(id, Progress.Failed(context.getString(R.string.failed_android, "")))
        }
    }

    fun open(context: Context, pkg: String): Boolean {
        val pm = context.packageManager
        val intent = pm.getLeanbackLaunchIntentForPackage(pkg) ?: pm.getLaunchIntentForPackage(pkg) ?: return false
        return try { context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); true } catch (e: Exception) { false }
    }

    private const val KIND_INSTALL = "install"
    private const val KIND_UNINSTALL = "uninstall"
    private const val KIND_REINSTALL = "reinstall"
    private const val EXTRA_ID = "id"
    private const val EXTRA_KIND = "kind"

    private fun status(context: Context, code: Int, id: String, kind: String): PendingIntent {
        val intent = Intent(context, InstallStatus::class.java)
            .setAction("io.github.esteemworks.apps.STATUS.$kind.$id")
            .putExtra(EXTRA_ID, id).putExtra(EXTRA_KIND, kind)
        // Mutable: Android writes its answer into the intent.
        val flags = PendingIntent.FLAG_UPDATE_CURRENT or (if (Os.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0)
        return PendingIntent.getBroadcast(context, code, intent, flags)
    }

    private fun done(id: String, p: Progress?) {
        synchronized(running) { questions.remove(id) }
        set(id, p)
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
                    synchronized(running) { questions[id] = confirm }
                    set(id, Progress.Waiting)
                    context.startActivity(Intent(confirm).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                } else {
                    // In the background Android may not show its question: the session is given up, and the tile
                    // says "Update" until the next visit.
                    val session = intent.getIntExtra(PackageInstaller.EXTRA_SESSION_ID, -1)
                    if (session >= 0) runCatching { context.packageManager.packageInstaller.abandonSession(session) }
                    done(id, null)
                }
            }
            PackageInstaller.STATUS_SUCCESS -> {
                done(id, null)
                if (kind == KIND_REINSTALL) {
                    val app = CatalogStore.cached(context)?.apps?.firstOrNull { it.id == id } ?: return
                    install(context, Installed.entry(context, app))
                }
            }
            PackageInstaller.STATUS_FAILURE_ABORTED -> done(id, null)
            // Another copy with another key is on the TV, often in another profile: said in words, not in Android's.
            PackageInstaller.STATUS_FAILURE_CONFLICT -> done(id, Progress.Failed(context.getString(R.string.failed_conflict)))
            else -> {
                val said = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE)
                done(id, Progress.Failed(context.getString(R.string.failed_android, said ?: "")))
            }
        }
    }

    /** Fetches [address] into [into], following GitHub's redirect to its storage, and reports whole percents. */
    private fun mb(bytes: Long) = ((bytes + 999_999) / 1_000_000).toInt()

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
