package io.github.esteemworks.apps

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale

/** A text in English and, where the release gives one, German. */
class Words(private val en: String, private val de: String?) {
    fun get(): String = if (de != null && Locale.getDefault().language == "de") de else en

    companion object {
        fun of(json: JSONObject?, fallback: String = ""): Words =
            if (json == null) Words(fallback, null)
            else Words(json.optString("en", fallback), json.optString("de").ifBlank { null })
    }
}

class ApkFile(val abi: String, val url: String, val sha256: String, val size: Long)

/** One installable Android package of a release (STANDARD section 11, catalog/README.md). */
class Build(
    val tags: List<String>,
    val packageName: String,
    val versionCode: Long,
    val minSdk: Int,
    val certificateSha256: String,
    val replaces: List<String>,
    val banner: String?,
    val files: List<ApkFile>,
)

class Release(val version: String, val released: String, val page: String, val notes: Words?, val builds: List<Build>)

class CatalogApp(
    val id: String,
    val name: Words,
    val summary: Words,
    val repository: String,
    val stable: Release?,
    val prerelease: Release?,
) {
    val sourceUrl get() = "https://github.com/$repository"
}

class Catalog(val generated: String, val apps: List<CatalogApp>) {
    companion object {
        const val URL = "https://esteemworks.github.io/catalog/android.json"
        private const val SCHEMA = 1

        /** Reads android.json; whatever it does not know it skips, so a newer catalog never breaks this app. */
        fun parse(text: String): Catalog {
            val root = JSONObject(text)
            require(root.optInt("schema") == SCHEMA) { "catalog schema ${root.optInt("schema")}" }
            val apps = ArrayList<CatalogApp>()
            val list = root.optJSONArray("apps") ?: JSONArray()
            for (i in 0 until list.length()) {
                val a = list.optJSONObject(i) ?: continue
                val releases = a.optJSONObject("releases") ?: continue
                val id = a.optString("id")
                if (id.isBlank()) continue
                apps += CatalogApp(
                    id = id,
                    name = Words.of(a.optJSONObject("name"), id),
                    summary = Words.of(a.optJSONObject("summary")),
                    repository = a.optString("repository"),
                    stable = releases.optJSONObject("stable")?.let(::release),
                    prerelease = releases.optJSONObject("prerelease")?.let(::release),
                )
            }
            return Catalog(root.optString("generated"), apps)
        }

        private fun release(r: JSONObject): Release {
            val builds = ArrayList<Build>()
            val list = r.optJSONArray("builds") ?: JSONArray()
            for (i in 0 until list.length()) {
                val b = list.optJSONObject(i) ?: continue
                val files = ArrayList<ApkFile>()
                val fl = b.optJSONArray("files") ?: JSONArray()
                for (j in 0 until fl.length()) {
                    val f = fl.optJSONObject(j) ?: continue
                    files += ApkFile(f.optString("abi", "universal"), f.optString("url"), f.optString("sha256").lowercase(), f.optLong("size"))
                }
                builds += Build(
                    tags = strings(b.optJSONArray("tags")),
                    packageName = b.optString("package"),
                    versionCode = b.optLong("versionCode"),
                    minSdk = b.optInt("minSdk", 21),
                    certificateSha256 = b.optString("certificateSha256").lowercase(),
                    replaces = strings(b.optJSONArray("replaces")),
                    banner = b.optString("banner").ifBlank { null },
                    files = files,
                )
            }
            return Release(
                r.optString("version"), r.optString("released"), r.optString("page"),
                r.optJSONObject("notes")?.let { Words.of(it) }, builds,
            )
        }

        private fun strings(a: JSONArray?): List<String> =
            if (a == null) emptyList() else (0 until a.length()).mapNotNull { a.optString(it).ifBlank { null } }
    }
}

/**
 * Fetches the catalog and keeps the last good copy, so the list shows at once and also without a network.
 * Sends nothing but the request itself: no identifier, no cookie (PRIVACY.md).
 */
object CatalogStore {
    private fun file(context: Context) = File(context.filesDir, "android.json")

    fun cached(context: Context): Catalog? = runCatching { Catalog.parse(file(context).readText()) }.getOrNull()
        ?: sample(context)

    /** Network; call off the main thread. Returns the fresh catalog, or null with the cached one left as it was. */
    fun refresh(context: Context): Catalog? {
        // GitHub Pages keeps the catalog for 10 minutes in its cache: a release would wait that long after a check.
        // A changing query asks the server itself; it carries nothing but the time.
        val text = runCatching { get(Catalog.URL + "?at=" + System.currentTimeMillis() / 1000) }.getOrNull()
        val catalog = text?.let { runCatching { Catalog.parse(it) }.getOrNull() } ?: return sample(context)
        file(context).writeText(text)
        Prefs(context).lastCheck = System.currentTimeMillis()
        return catalog
    }

    /** Debug builds only: a catalog shipped in the APK, until the real one is published. */
    private fun sample(context: Context): Catalog? {
        if (!BuildConfig.DEBUG) return null
        return runCatching {
            Catalog.parse(context.assets.open("catalog-sample.json").bufferedReader().use { it.readText() })
        }.getOrNull()
    }

    fun get(url: String): String {
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 15000
        c.readTimeout = 20000
        c.setRequestProperty("User-Agent", "EsteemWorks/${BuildConfig.VERSION_NAME}")
        c.useCaches = false
        try {
            if (c.responseCode != 200) error("HTTP ${c.responseCode}")
            return c.inputStream.bufferedReader().use { it.readText() }
        } finally {
            c.disconnect()
        }
    }
}
