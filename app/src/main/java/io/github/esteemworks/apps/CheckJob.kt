package io.github.esteemworks.apps

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.PowerManager

/**
 * Every 6 hours, with a network: fetches the catalog and, when automatic updates are on, updates every app that
 * Android lets the manager update without a question (Android 12 and later, apps the manager installed). Never the
 * app in front (tv/STYLESHEET.md, "Updates install on their own"): the manager cannot see which app that is without a
 * permission the user would have to grant, so it installs while the TV rests (screen off), and at once while the
 * manager itself is in front. An update that has to wait is tried again half an hour later. Anything Android will
 * only install with a question waits on its tile as "Update" for the next visit. The manager updates itself last,
 * since that ends it, and only while it is not in front.
 */
class CheckJob : JobService() {
    override fun onStartJob(params: JobParameters): Boolean {
        Thread {
            run(this, fetch = params.jobId == ID || stale(this))
            jobFinished(params, false)
        }.start()
        return true
    }

    // The work goes on to its end; the next run comes anyway.
    override fun onStopJob(params: JobParameters) = false

    companion object {
        private const val ID = 1
        private const val RETRY = 2
        private const val PERIOD = 6 * 60 * 60 * 1000L
        private const val WAIT = 30 * 60 * 1000L

        /**
         * Plans the check every 6 hours; the plan survives a restart of the device. Called when the manager opens,
         * after a restart and after its own update ([Planner]), so the check runs even if the manager is never opened.
         */
        fun plan(context: Context) {
            val scheduler = context.getSystemService(JobScheduler::class.java) ?: return
            // A plan from an older version (once a day) is replaced; the same plan is left as it is, so its next run
            // does not move further away with every start.
            if (scheduler.getPendingJob(ID)?.intervalMillis == PERIOD) return
            // A device that refuses the plan (a missing permission, a vendor's limit) costs the check in the
            // background, never the app: it then checks whenever it is opened.
            runCatching {
                scheduler.schedule(
                    JobInfo.Builder(ID, ComponentName(context, CheckJob::class.java))
                        .setRequiredNetworkType(JobInfo.NETWORK_TYPE_UNMETERED)
                        .setPeriodic(PERIOD)
                        .setPersisted(true)
                        .build(),
                )
            }
        }

        /** Tries the waiting updates again in half an hour, once; a plan already there stays. */
        private fun retry(context: Context) {
            val scheduler = context.getSystemService(JobScheduler::class.java) ?: return
            if (scheduler.getPendingJob(RETRY) != null) return
            runCatching {
                scheduler.schedule(
                    JobInfo.Builder(RETRY, ComponentName(context, CheckJob::class.java))
                        .setRequiredNetworkType(JobInfo.NETWORK_TYPE_UNMETERED)
                        .setMinimumLatency(WAIT)
                        .setPersisted(true)
                        .build(),
                )
            }
        }

        private fun stale(context: Context) = System.currentTimeMillis() - Prefs(context).lastCheck > PERIOD

        /** True while nobody watches: the screen is off (the TV switched off, or asleep). */
        fun resting(context: Context): Boolean =
            context.getSystemService(PowerManager::class.java)?.isInteractive == false

        /**
         * Fetches the catalog (when [fetch], else the one on the device) and installs what may go now. Returns
         * nothing; an update left waiting plans a retry.
         */
        fun run(context: Context, fetch: Boolean = true) {
            val catalog = (if (fetch) CatalogStore.refresh(context) else null) ?: CatalogStore.cached(context) ?: return
            if (!Prefs(context).auto || android.os.Build.VERSION.SDK_INT < 31) return
            val due = Installed.entries(context, catalog, includeSelf = true)
                .filter { it.state == State.UPDATE_READY && it.silent }
                .sortedBy { it.app.id == Installed.SELF_ID }
            var waits = false
            for (entry in due) {
                val self = entry.app.id == Installed.SELF_ID
                val now = if (self) !Installer.visible else resting(context) || Installer.visible
                if (now) Installer.installHere(context.applicationContext, entry) else waits = true
            }
            if (waits) retry(context)
        }
    }
}

/** Plans the check after a restart of the device and after the manager's own update. */
class Planner : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_MY_PACKAGE_REPLACED -> CheckJob.plan(context)
        }
    }
}
