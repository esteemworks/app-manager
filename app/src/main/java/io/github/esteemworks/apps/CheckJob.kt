package io.github.esteemworks.apps

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context

/**
 * Once a day, with a network: fetches the catalog and, when automatic updates are on, updates every app that
 * Android lets the manager update without a question (Android 12 and later, apps the manager installed). Anything
 * else waits on its tile as "Update" for the next visit. The manager updates itself last, since that ends it.
 */
class CheckJob : JobService() {
    override fun onStartJob(params: JobParameters): Boolean {
        Thread {
            run(this)
            jobFinished(params, false)
        }.start()
        return true
    }

    // The work goes on to its end; the next day's run comes anyway.
    override fun onStopJob(params: JobParameters) = false

    companion object {
        private const val ID = 1
        private const val DAY = 24 * 60 * 60 * 1000L

        /** Plans the daily check, once; the plan survives a restart of the device. */
        fun plan(context: Context) {
            val scheduler = context.getSystemService(JobScheduler::class.java) ?: return
            if (scheduler.getPendingJob(ID) != null) return
            // A device that refuses the plan (a missing permission, a vendor's limit) costs the daily check, never
            // the app: it then checks whenever it is opened.
            runCatching { schedule(scheduler, context) }
        }

        private fun schedule(scheduler: JobScheduler, context: Context) {
            scheduler.schedule(
                JobInfo.Builder(ID, ComponentName(context, CheckJob::class.java))
                    .setRequiredNetworkType(JobInfo.NETWORK_TYPE_UNMETERED)
                    .setPeriodic(DAY)
                    .setPersisted(true)
                    .build(),
            )
        }

        fun run(context: Context) {
            val catalog = CatalogStore.refresh(context) ?: return
            if (!Prefs(context).auto || android.os.Build.VERSION.SDK_INT < 31) return
            val due = Installed.entries(context, catalog, includeSelf = true)
                .filter { it.state == State.UPDATE_READY && it.silent }
                .sortedBy { it.app.id == Installed.SELF_ID }
            for (entry in due) Installer.installHere(context.applicationContext, entry)
        }
    }
}
