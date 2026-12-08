package io.github.esteemworks.apps

import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.graphics.Outline
import android.net.Uri
import android.os.Bundle
import android.text.format.DateFormat
import android.text.format.DateUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import io.github.esteemworks.tv.ReadingPane

/**
 * The manager's one screen: the family's apps on this device and those that could be, each with its page as a
 * sheet from the right, and the settings as another sheet. After the design "EsteemWorks App-Manager für TV",
 * second version of 05.12.2026: a tool, not a showpiece. One fixed accent, a background that stands still, no
 * clock, no wordmark in the header.
 */
class AppsActivity : Activity() {
    private lateinit var root: FrameLayout
    private lateinit var content: FrameLayout
    private lateinit var status: TextView
    private lateinit var panel: LinearLayout
    private lateinit var layer: FrameLayout
    private lateinit var sheet: LinearLayout
    /** The open sheet's head: its title and line stand fixed above the list (tv/STYLESHEET.md, "The head stays"). */
    private lateinit var head: LinearLayout

    private var catalog: Catalog? = null
    private var entries: List<Entry> = emptyList()
    private var signature = ""
    private var checking = false
    private var offline = false

    /** What the open sheet shows: an app's id, [SETTINGS], [SETUP], or null when none is open. */
    private var open: String? = null
    private var focusedTile: String? = null
    /** The open page of text, when the sheet is one (an app's notes). */
    private var pane: ReadingPane? = null

    /** The app whose installation waits for Android's permission to install, and whether it was a reinstall. */
    private var waiting: String? = null
    private var waitingReinstall = false

    /** The page another app asked for, until the catalog has it. */
    private var asked: String? = null

    /** Texts that follow a running installation without building the screen again. */
    private val follow = ArrayList<() -> Unit>()
    private val sheetFollow = ArrayList<() -> Unit>()
    private val changed: (Boolean) -> Unit = { final -> if (final) onChange() else follow() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        S.k = resources.displayMetrics.widthPixels / 1920f
        root = FrameLayout(this)
        root.addView(Backdrop(this))
        content = FrameLayout(this)
        root.addView(content, FrameLayout.LayoutParams(-1, -1))
        layer = FrameLayout(this).apply {
            visibility = View.GONE
            // Touch: a tap beside the sheet closes it and never reaches the tiles underneath.
            isClickable = true
            setOnClickListener { closeSheet() }
        }
        root.addView(layer, FrameLayout.LayoutParams(-1, -1))
        setContentView(root)
        buildFrame()
        CheckJob.plan(this)
        catalog = CatalogStore.cached(this)
        read()
        render()
        refresh()
        intent?.let(::fromIntent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        fromIntent(intent)
    }

    /** The family's apps open the manager on their own page (STANDARD section 10). */
    private fun fromIntent(intent: Intent) {
        val id = intent.getStringExtra(EXTRA_APP) ?: return
        // On the first start the catalog may not be there yet; then the page opens once it is.
        if (entries.any { it.app.id == id }) showApp(id) else asked = id
    }

    override fun onResume() {
        super.onResume()
        Installer.visible = true
        Installer.listen(changed)
        // Apps may have come and gone while the manager was away, by its hand or another.
        onChange()
        // Back from the recent apps after a while, the list may be old: a release out since then shows at once
        // instead of at the next check in the background (seen on the Chromecast with Laterna 32.87.3).
        if (System.currentTimeMillis() - Prefs(this).lastCheck > STALE) refresh()
        waiting?.let { id ->
            if (Installer.mayInstall(this)) {
                waiting = null
                val entry = find(id) ?: return@let
                start(entry, waitingReinstall)
                if (id == Installed.SELF_ID) showSettings() else showApp(id)
            }
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        @Suppress("DEPRECATION") super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == Installer.REQUEST_REMOVE) Installer.removed(this)
    }

    override fun onPause() {
        Installer.visible = false
        Installer.unlisten(changed)
        super.onPause()
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        val now = open
        if (now == DEVICE) backToSettings()
        else if (now != null && now.startsWith(NOTES)) backToApp(now.removePrefix(NOTES))
        else if (now != null) closeSheet() else @Suppress("DEPRECATION") super.onBackPressed()
    }

    // The data

    /** An app of the catalog with what is on the device, the manager itself included. */
    private fun find(id: String): Entry? = entries.firstOrNull { it.app.id == id }
        ?: catalog?.apps?.firstOrNull { it.id == id }?.let { Installed.entry(this, it) }

    private fun read() {
        entries = Installed.entries(this, catalog)
        signature = entries.joinToString("|") { "${it.app.id}:${it.state}:${it.release?.version}:${it.installedVersion}" }
    }

    private fun refresh() {
        if (checking) return
        checking = true
        bindStatus()
        Thread {
            val fresh = CatalogStore.refresh(this)
            runOnUiThread {
                checking = false
                offline = fresh == null
                if (fresh != null) catalog = fresh
                signature = ""
                onChange()
                updateOthers()
                asked?.let { id -> if (entries.any { it.app.id == id }) { asked = null; showApp(id) } }
            }
        }.start()
    }

    /**
     * While the manager is in front no other app is, so the updates Android allows without a question go at once
     * (tv/STYLESHEET.md, "Updates install on their own"). The manager's own waits for the background or its row.
     */
    private fun updateOthers() {
        if (!Prefs(this).auto || android.os.Build.VERSION.SDK_INT < 31 || !Installer.mayInstall(this)) return
        entries.filter { it.state == State.UPDATE_READY && it.silent && !Installer.busy(it.app.id) }
            .forEach { Installer.install(this, it) }
    }

    private fun onChange() {
        if (isFinishing) return
        val before = signature
        read()
        if (before != signature) {
            render()
            reopen()
        } else {
            follow()
        }
    }

    /** Only the texts that follow a running installation; nothing is read from the device. */
    private fun follow() {
        if (isFinishing) return
        follow.forEach { it() }
        sheetFollow.forEach { it() }
    }

    // The frame: title, status line and the two tools

    private fun buildFrame() {
        val head = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(label(context, getString(R.string.title), 96, Look.TEXT, 800))
            status = label(context, "", 28, Look.TEXT_SOFT, 500).apply { setPadding(0, S.px(14), 0, 0) }
            addView(status)
        }
        content.addView(head, FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.START).apply {
            leftMargin = S.px(96); topMargin = S.px(52)
        })
        val tools = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            addView(tool(getString(R.string.check_updates)) { refresh() })
            addView(tool(getString(R.string.settings)) { showSettings() }, LinearLayout.LayoutParams(-2, -2).apply { leftMargin = S.px(16) })
        }
        content.addView(tools, FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.END).apply {
            rightMargin = S.px(96); topMargin = S.px(76)
        })
        val glass = Glass(this, S.f(36f))
        // The shelf fades 24 at the top and 48 at the bottom of the glass (tv/STYLESHEET.md, Edge fades); the fade
        // keeps the focused tile clear of the edge, so a small margin is enough.
        val scroll = KeepScroll(this, S.px(8), top = S.px(24), bottom = S.px(48)).apply { isFillViewport = true }
        panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(S.px(40), S.px(32), S.px(40), S.px(32))
        }
        scroll.addView(panel)
        glass.addView(scroll, FrameLayout.LayoutParams(-1, -1))
        content.addView(glass, FrameLayout.LayoutParams(-1, -1).apply {
            leftMargin = S.px(72); rightMargin = S.px(72); topMargin = S.px(256); bottomMargin = S.px(64)
        })
    }

    private fun tool(text: String, action: () -> Unit) = label(this, text, 26, Look.TEXT, 600).apply {
        gravity = Gravity.CENTER
        minHeight = S.px(64)
        setPadding(S.px(30), 0, S.px(30), 0)
        // A rectangle with rounded corners, never a pill (tv/STYLESHEET.md, Rules): a third of its 64 at most.
        focusLook(Look.LAYER, S.f(20f))
        setOnClickListener { action() }
    }

    private fun bindStatus() {
        // The manager's own update counts too: it sits under Settings, and the line must not say all is up to date
        // while it waits there (seen on the Chromecast with 0.1.0).
        val self = if (find(Installed.SELF_ID)?.state == State.UPDATE_READY) 1 else 0
        val updates = entries.count { it.state == State.UPDATE_READY } + self
        val last = Prefs(this).lastCheck
        status.text = when {
            checking -> getString(R.string.status_checking)
            offline && last > 0 -> getString(R.string.status_offline, `when`(last))
            last == 0L -> getString(R.string.status_never)
            else -> getString(
                R.string.status_line,
                when (updates) {
                    0 -> getString(R.string.status_none)
                    1 -> getString(R.string.status_one)
                    else -> getString(R.string.status_many, updates)
                },
                `when`(last),
            )
        }
    }

    private fun `when`(millis: Long): String {
        val time = DateFormat.getTimeFormat(this).format(millis)
        return if (DateUtils.isToday(millis)) getString(R.string.today, time)
        else DateFormat.getMediumDateFormat(this).format(millis) + " " + time
    }

    // The panel: on this device, and available

    private fun render() {
        follow.clear()
        panel.removeAllViews()
        bindStatus()
        follow += { bindStatus() }
        val tv = Device.ANDROID_TV in Device.tags(this)
        val installed = entries.filter { it.installed != null }
        val available = entries.filter { it.installed == null && it.state != State.NOT_FOR_THIS_DEVICE }
        if (entries.isEmpty()) {
            panel.addView(label(this, getString(R.string.empty_catalog), 30, Look.TEXT_SOFT, 500), wrap().apply { topMargin = S.px(12) })
            return
        }
        section(getString(if (tv) R.string.on_this_tv else R.string.on_this_device), installed, R.string.empty_installed)
        section(getString(R.string.available), available, R.string.empty_available, top = 40)
        val focus = focusedTile?.let { id -> panel.findViewWithTag<View>("tile:$id") }
        if (open == null) (focus ?: panel.findViewWithTag<View>("tile:${(installed + available).firstOrNull()?.app?.id}"))?.requestFocus()
    }

    private fun wrap() = LinearLayout.LayoutParams(-2, -2)

    private fun TextView.oneLine() {
        maxLines = 1
        ellipsize = android.text.TextUtils.TruncateAt.END
    }

    private fun section(title: String, list: List<Entry>, empty: Int, top: Int = 0) {
        panel.addView(label(this, title, 30, Look.TEXT_SOFT, 700), wrap().apply { topMargin = S.px(top); leftMargin = S.px(12) })
        if (list.isEmpty()) {
            panel.addView(label(this, getString(empty), 26, Look.TEXT_FAINT, 500), wrap().apply { topMargin = S.px(20); leftMargin = S.px(12) })
            return
        }
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        list.forEach { row.addView(tile(it), wrap().apply { rightMargin = S.px(16) }) }
        val scroll = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            // A row longer than the glass fades 48 at the side where more lies (tv/STYLESHEET.md, Edge fades).
            isHorizontalFadingEdgeEnabled = true
            setFadingEdgeLength(S.px(48))
            clipToPadding = false
            addView(row)
        }
        panel.addView(scroll, LinearLayout.LayoutParams(-1, -2).apply { topMargin = S.px(16) })
    }

    private fun tile(entry: Entry): View {
        val id = entry.app.id
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            tag = "tile:$id"
            setPadding(S.px(14), S.px(14), S.px(14), S.px(18))
            focusLook(Color.TRANSPARENT, S.f(26f), Color.TRANSPARENT) { if (it) focusedTile = id }
            setOnClickListener { showApp(id) }
        }
        val picture = FrameLayout(this)
        picture.addView(banner(entry, 320), FrameLayout.LayoutParams(S.px(320), S.px(180)))
        if (entry.state == State.UPDATE_READY || entry.release === entry.app.prerelease) {
            val text = getString(if (entry.state == State.UPDATE_READY) R.string.badge_update else R.string.badge_pre)
            val badge = label(this, text, 24, Look.TEXT, 700).apply {
                background = plate(Look.TONE, S.f(10f))
                setPadding(S.px(14), S.px(6), S.px(14), S.px(6))
            }
            picture.addView(badge, FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.END).apply { topMargin = S.px(10); rightMargin = S.px(10) })
        }
        box.addView(picture)
        // Name and state keep to the banner's width: a long message must not widen the tile.
        box.addView(label(this, entry.app.name.get(), 28, Look.TEXT, 700).apply { oneLine() }, LinearLayout.LayoutParams(S.px(320), -2).apply { topMargin = S.px(16) })
        val line = label(this, "", 22, Look.TEXT_SOFT, 500).apply { oneLine() }
        box.addView(line, LinearLayout.LayoutParams(S.px(320), -2).apply { topMargin = S.px(8) })
        val bind = {
            line.text = progressText(id) ?: stateText(entry)
            line.setTextColor(if (entry.state == State.UPDATE_READY || Installer.progress(id) != null) Look.MARK else Look.TEXT_SOFT)
        }
        bind()
        follow += bind
        return box
    }

    /** The app's banner: its own once installed, from its release before, or its name on the accent. */
    private fun banner(entry: Entry, width: Int): ImageView {
        val view = ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            outlineProvider = object : ViewOutlineProvider() {
                override fun getOutline(view: View, outline: Outline) = outline.setRoundRect(0, 0, view.width, view.height, S.f(18f * width / 320f))
            }
            clipToOutline = true
        }
        val own = entry.installed?.let { packageManager.getApplicationBanner(it.applicationInfo!!) }
        if (own != null) {
            view.setImageDrawable(own)
        } else {
            view.setImageDrawable(NameBanner(entry.app.name.get(), Fonts.text(this, 800)))
            val url = entry.build?.banner
            if (url != null) Banners.load(this, "${entry.app.id}-${entry.build.versionCode}", url) { view.setImageBitmap(it) }
        }
        return view
    }

    private fun stateText(entry: Entry): String = when (entry.state) {
        State.UP_TO_DATE -> getString(R.string.state_up_to_date)
        // Where Android will ask, the tile says so, so an update that does not come on its own is not a riddle.
        State.UPDATE_READY -> getString(if (entry.silent) R.string.state_update else R.string.state_update_ask, entry.release?.version)
        State.NOT_INSTALLED, State.HIDDEN_COPY -> getString(R.string.state_version, entry.release?.version)
        State.OTHER_SOURCE -> getString(R.string.state_other)
        State.OLD_ID -> getString(R.string.state_old)
        State.NOT_FOR_THIS_DEVICE -> getString(R.string.state_not_here)
    }

    private fun progressText(id: String): String? = when (val p = Installer.progress(id)) {
        is Progress.Downloading -> getString(R.string.progress_download, p.percent)
        Progress.Installing -> getString(R.string.progress_install)
        Progress.Waiting -> getString(R.string.progress_wait)
        Progress.Removing -> getString(R.string.progress_remove)
        is Progress.Failed -> p.message
        null -> null
    }

    // The sheet from the right

    /**
     * A sheet with a fixed head and a list under it. With [reading] the list is text one reads: it lies in a reading
     * pane (kit piece, tv/STYLESHEET.md, "Reading pane"), which the remote reads to its end step by step.
     */
    private fun openSheet(what: String, reading: Boolean = false): LinearLayout {
        sheetFollow.clear()
        layer.removeAllViews()
        layer.setBackgroundColor(alpha(Color.BLACK, 0.55f))
        val glass = Glass(this, S.f(36f), sheen = true).apply { isClickable = true }
        head = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(S.px(56), S.px(56), S.px(56), S.px(8))
        }
        val scroll: ScrollView
        val scrollParams = LinearLayout.LayoutParams(-1, 0, 1f)
        if (reading) {
            // The pane's plate stands 28 inside the glass, its text in line with the head's and clear of the track
            // (22 in, 4 wide) at its end.
            scroll = ReadingPane(this).scale(S.f(1f))
            scrollParams.setMargins(S.px(28), S.px(8), S.px(28), S.px(28))
            sheet = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(S.px(28), S.px(28), S.px(56), S.px(28))
            }
        } else {
            // Sheets fade 56 at both ends, the top one full after 24 of scrolling (tv/STYLESHEET.md, Edge fades): 40
            // left half a line of text readable under the fixed head (seen on the Chromecast).
            scroll = KeepScroll(this, S.px(8), top = S.px(56), bottom = S.px(56))
            sheet = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(S.px(56), S.px(16), S.px(56), S.px(56))
            }
        }
        pane = scroll as? ReadingPane
        scroll.addView(sheet)
        glass.addView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(head, LinearLayout.LayoutParams(-1, -2))
            addView(scroll, scrollParams)
        }, FrameLayout.LayoutParams(-1, -1))
        layer.addView(glass, FrameLayout.LayoutParams(S.px(880), -1, Gravity.END).apply {
            topMargin = S.px(24); bottomMargin = S.px(24); rightMargin = S.px(24)
        })
        layer.visibility = View.VISIBLE
        content.descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS
        open = what
        return sheet
    }

    private fun closeSheet() {
        open = null
        sheetFollow.clear()
        pane = null
        layer.visibility = View.GONE
        layer.removeAllViews()
        content.descendantFocusability = ViewGroup.FOCUS_AFTER_DESCENDANTS
        (focusedTile?.let { content.findViewWithTag<View>("tile:$it") } ?: panel.getChildAt(1))?.requestFocus()
    }

    /** Builds the open sheet again after a change, with the focus on the row it was on. */
    private fun reopen() {
        val what = open ?: return
        val focusedRow = sheet.findFocus()?.tag as? String
        when {
            what == SETTINGS -> showSettings()
            what == DEVICE -> showDevice()
            what == SETUP -> return
            // The text stays where it was read to.
            what.startsWith(NOTES) -> {
                val id = what.removePrefix(NOTES)
                if (entries.any { it.app.id == id }) showNotes(id, pane?.scrollY ?: 0, pane?.hasFocus() == true) else closeSheet()
            }
            else -> if (entries.any { it.app.id == what }) showApp(what) else closeSheet()
        }
        focusedRow?.let { sheet.findViewWithTag<View>(it)?.requestFocus() }
    }

    private fun heading(title: String, line: String?) {
        head.addView(label(this, title, 52, Look.TEXT, 800))
        if (!line.isNullOrBlank()) head.addView(label(this, line, 26, Look.TEXT_SOFT, 500).apply { setLineSpacing(0f, 1.2f) }, wrap().apply { topMargin = S.px(14) })
    }

    /** What to know before acting, plain under the title: a card around it looked like a row the remote could reach. */
    private fun hint(text: String) {
        sheet.addView(label(this, text, 26, Look.TEXT_SOFT, 500).apply {
            setLineSpacing(0f, 1.25f)
        }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = S.px(20) })
    }

    /**
     * Readouts after every control (tv/STYLESHEET.md, Readouts): plain text on the glass, a label and its value, no card
     * or plate, so nothing looks reachable that the remote skips. The list shows them once the last control has the focus.
     */
    private fun facts(title: String, lines: List<Pair<String, String>>) {
        if (lines.isEmpty()) return
        sheet.addView(label(this, title, 24, Look.TEXT_SOFT, 700), wrap().apply { topMargin = S.px(40); leftMargin = S.px(28) })
        lines.forEach { (name, value) ->
            sheet.addView(LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                // The label stands at the value's first line, also when the value runs to two.
                gravity = Gravity.TOP
                minimumHeight = S.px(56)
                setPadding(S.px(28), S.px(12), S.px(28), S.px(8))
                addView(label(context, name, 24, Look.TEXT_SOFT, 500), LinearLayout.LayoutParams(S.px(250), -2).apply { topMargin = S.px(3) })
                addView(label(context, value, 28, Look.TEXT, 500).apply { setLineSpacing(0f, 1.2f) }, LinearLayout.LayoutParams(0, -2, 1f))
            }, LinearLayout.LayoutParams(-1, -2))
        }
    }

    /** A row of a sheet, at least 88 px high: what it does on the left, a detail on the right. */
    private fun row(
        key: String, title: () -> String, detail: () -> String? = { null }, top: Int = 12,
        note: String? = null, action: () -> Unit,
    ): View {
        val name = label(this, "", 30, Look.TEXT, 600)
        val more = label(this, "", 24, Look.TEXT_SOFT, 500).apply { gravity = Gravity.END; maxWidth = S.px(420) }
        val view = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            tag = "row:$key"
            minimumHeight = S.px(88)
            setPadding(S.px(28), S.px(16), S.px(28), S.px(16))
            if (note == null) {
                addView(name, LinearLayout.LayoutParams(0, -2, 1f))
            } else {
                addView(LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                    addView(name)
                    addView(label(context, note, 22, Look.TEXT_SOFT, 500), wrap().apply { topMargin = S.px(8) })
                }, LinearLayout.LayoutParams(0, -2, 1f))
            }
            addView(more, LinearLayout.LayoutParams(-2, -2).apply { leftMargin = S.px(20) })
            focusLook(Look.LAYER, S.f(22f))
            setOnClickListener { action() }
        }
        val bind = {
            name.text = title()
            val d = detail()
            more.text = d.orEmpty()
            more.visibility = if (d.isNullOrEmpty()) View.GONE else View.VISIBLE
        }
        bind()
        sheetFollow += bind
        sheet.addView(view, LinearLayout.LayoutParams(-1, -2).apply { topMargin = S.px(top) })
        return view
    }

    // An app's page

    private fun showApp(id: String) {
        val entry = entries.firstOrNull { it.app.id == id } ?: return
        focusedTile = id
        openSheet(id)
        sheet.addView(banner(entry, 384), LinearLayout.LayoutParams(S.px(384), S.px(216)).apply { bottomMargin = S.px(32) })
        heading(entry.app.name.get(), entry.app.summary.get())
        when (entry.state) {
            State.OTHER_SOURCE -> hint(getString(R.string.hint_other))
            State.OLD_ID -> hint(getString(R.string.hint_old))
            State.NOT_FOR_THIS_DEVICE -> hint(getString(R.string.hint_not_here, Device.describe(this)))
            State.HIDDEN_COPY -> hint(getString(R.string.hint_hidden))
            State.UPDATE_READY -> if (!entry.silent && android.os.Build.VERSION.SDK_INT >= 31) hint(getString(R.string.hint_ask))
            else -> Unit
        }
        val pkg = entry.installed?.packageName
        var top = 32
        val primary: Int? = when (entry.state) {
            State.NOT_INSTALLED, State.HIDDEN_COPY -> R.string.action_install
            State.UPDATE_READY -> R.string.action_update
            State.OTHER_SOURCE -> R.string.action_reinstall
            State.OLD_ID -> R.string.action_move
            else -> null
        }
        if (primary != null) {
            val size = entry.build?.let { Device.file(it)?.size } ?: 0L
            row("primary", {
                progressText(id) ?: getString(primary, entry.release?.version)
            }, {
                when {
                    Installer.progress(id) != null -> null
                    entry.state == State.UPDATE_READY -> getString(R.string.detail_installed, entry.installedVersion)
                    size > 0 -> getString(R.string.detail_size, entry.release?.version, ((size + 999_999) / 1_000_000).toInt())
                    else -> entry.release?.version
                }
            }, top) {
                if (Installer.busy(id)) { Installer.askAgain(this, id); return@row }
                start(entry, reinstall = entry.state == State.OTHER_SOURCE || entry.state == State.HIDDEN_COPY)
            }
            top = 12
        }
        if (pkg != null) {
            row("open", { getString(R.string.action_open) }, {
                if (primary == null) entry.installedVersion?.let { getString(R.string.detail_installed, it) } else null
            }, top) { Installer.open(this, pkg) }
            top = 12
            row("uninstall", { getString(R.string.action_uninstall) }) {
                if (Installer.busy(id)) Installer.askAgain(this, id) else Installer.uninstall(this, id, pkg)
            }
        }
        // After a move to the family's id: the old app, should it still be there.
        entry.leftover?.let { old ->
            row("leftover", { getString(R.string.action_remove_old) }, { old.versionName?.let { getString(R.string.detail_installed, it) } }) {
                if (Installer.busy(id)) Installer.askAgain(this, id) else Installer.uninstall(this, id, old.packageName)
            }
        }
        row("source", { getString(R.string.action_source) }, { entry.app.sourceUrl.removePrefix("https://") }, top) { browse(entry.app.sourceUrl) }
        // The notes are a page of their own: in the list they made it a page of text the remote could not read to
        // its end (Leon, 08.12.2026).
        row("notes", { getString(R.string.action_notes) }, { entry.release?.released?.ifBlank { null } }) { showNotes(id) }
        facts(getString(R.string.facts_title), listOfNotNull(
            entry.installedVersion?.let { getString(R.string.fact_installed) to it },
            entry.release?.version?.let {
                getString(R.string.fact_newest) to if (entry.release === entry.app.prerelease) getString(R.string.fact_pre, it) else it
            },
            getString(R.string.fact_device) to Device.describe(this),
        ))
        (sheet.findViewWithTag<View>("row:primary") ?: sheet.findViewWithTag("row:open") ?: sheet.findViewWithTag("row:notes"))?.requestFocus()
    }

    /**
     * What's new in an app's release, a page of text: the reading pane takes the focus while the text is longer than
     * its window and the remote reads it to its end; Back leads to the app's page.
     */
    private fun showNotes(id: String, at: Int = 0, focus: Boolean = true) {
        val entry = find(id) ?: return
        focusedTile = id
        openSheet(NOTES + id, reading = true)
        val release = entry.release
        heading(getString(R.string.action_notes), listOfNotNull(entry.app.name.get(), release?.version, release?.released?.ifBlank { null }).joinToString(" · "))
        val notes = release?.notes?.get()?.ifBlank { null } ?: getString(R.string.no_notes)
        sheet.addView(label(this, notes, 26, Look.TEXT, 500).apply { setLineSpacing(0f, 1.35f) }, LinearLayout.LayoutParams(-1, -2))
        val reader = pane ?: return
        reader.addOnLayoutChangeListener(object : View.OnLayoutChangeListener {
            override fun onLayoutChange(v: View, l: Int, t: Int, r: Int, b: Int, ol: Int, ot: Int, orr: Int, ob: Int) {
                reader.removeOnLayoutChangeListener(this)
                reader.post {
                    if (at > 0) reader.scrollTo(0, at)
                    if (focus && reader.canScroll()) {
                        reader.isFocusable = true
                        reader.requestFocus()
                    }
                }
            }
        })
    }

    /** Back from an app's notes lands on the row they were opened from. */
    private fun backToApp(id: String) {
        if (find(id) == null) { closeSheet(); return }
        showApp(id)
        sheet.findViewWithTag<View>("row:notes")?.requestFocus()
    }

    /** Installs, or asks for Android's permission first with the setup sheet. */
    private fun start(entry: Entry, reinstall: Boolean = false) {
        if (!Installer.mayInstall(this)) {
            waiting = entry.app.id
            waitingReinstall = reinstall
            showSetup()
            return
        }
        if (reinstall) Installer.reinstall(this, entry) else Installer.install(this, entry)
    }

    private fun browse(url: String) {
        try {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (e: Exception) {
            // Most TVs have no browser; the address stands on the row.
        }
    }

    // Setup: Android's permission to install

    private fun showSetup() {
        openSheet(SETUP)
        heading(getString(R.string.setup_title), getString(R.string.setup_text))
        row("open", { getString(R.string.setup_open) }, top = 40) { Installer.openInstallPermission(this) }
        row("later", { getString(R.string.setup_later) }) { waiting = null; closeSheet() }
        sheet.findViewWithTag<View>("row:open")?.requestFocus()
    }

    // Settings

    private fun showSettings() {
        val prefs = Prefs(this)
        openSheet(SETTINGS)
        heading(getString(R.string.settings), null)
        val self = catalog?.apps?.firstOrNull { it.id == Installed.SELF_ID }?.let { Installed.entry(this, it) }
        // The own update is a control and comes first while it waits; once up to date it is a readout at the end.
        val selfReady = self?.state == State.UPDATE_READY || Installer.progress(Installed.SELF_ID) != null
        if (selfReady && self != null) {
            row("self", { getString(R.string.settings_self, BuildConfig.VERSION_NAME) }, {
                progressText(Installed.SELF_ID) ?: getString(R.string.action_update, self.release?.version)
            }, 40) { start(self) }
        }
        row("auto", { getString(R.string.settings_auto) }, { onOff(prefs.auto) }, if (selfReady) 12 else 40, note = getString(R.string.settings_auto_detail)) {
            prefs.auto = !prefs.auto
            sheetFollow.forEach { it() }
        }
        row("pre", { getString(R.string.settings_pre) }, { onOff(prefs.prereleases) }, note = getString(R.string.settings_pre_detail)) {
            prefs.prereleases = !prefs.prereleases
            signature = ""
            onChange()
        }
        // More than two values: a page of choices, never a row that steps through them (tv/STYLESHEET.md, "No setting cycles").
        row("device", { getString(R.string.settings_device) }, { deviceName(prefs.deviceTags) }) { showDevice() }
        row("catalog", { getString(R.string.settings_catalog) }, {
            if (checking) getString(R.string.status_checking)
            else prefs.lastCheck.takeIf { it > 0 }?.let { getString(R.string.status_checked, `when`(it)) } ?: getString(R.string.status_never)
        }) { refresh() }
        row("source", { getString(R.string.action_source) }, { "github.com/esteemworks/app-manager" }) { browse("https://github.com/esteemworks/app-manager") }
        facts(getString(R.string.settings_about), listOf(
            getString(R.string.fact_version) to if (selfReady) BuildConfig.VERSION_NAME else getString(R.string.fact_current, BuildConfig.VERSION_NAME),
            getString(R.string.settings_privacy) to getString(R.string.settings_privacy_detail),
        ))
        (sheet.findViewWithTag<View>("row:self") ?: sheet.findViewWithTag("row:auto"))?.requestFocus()
    }

    private fun onOff(on: Boolean) = getString(if (on) R.string.on else R.string.off)

    /** The kinds of device to choose from, every one named, the one in use checked and focused. */
    private fun showDevice() {
        val prefs = Prefs(this)
        openSheet(DEVICE)
        heading(getString(R.string.settings_device), getString(R.string.device_choice_line))
        DEVICES.forEachIndexed { i, tags ->
            row("device:$i", { deviceName(tags) }, { if (tags == prefs.deviceTags) "✓" else null }, if (i == 0) 32 else 12) {
                prefs.deviceTags = tags
                backToSettings()
                signature = ""
                onChange()
            }
        }
        sheet.findViewWithTag<View>("row:device:${DEVICES.indexOf(prefs.deviceTags).coerceAtLeast(0)}")?.requestFocus()
    }

    /** Back from a page of Settings lands on the row it was opened from. */
    private fun backToSettings() {
        showSettings()
        sheet.findViewWithTag<View>("row:device")?.requestFocus()
    }

    private fun deviceName(tags: Set<String>?): String {
        fun name(t: Set<String>) = when {
            Device.GOOGLE_TV in t -> "Google TV"
            Device.FIRE_TV in t -> "Fire TV"
            Device.ANDROID_TV in t -> "Android TV"
            Device.AUTOMOTIVE in t -> "Android Automotive"
            Device.TABLET in t -> "Tablet"
            else -> "Phone"
        }
        return if (tags == null) getString(R.string.device_detected, name(Device.detected(this))) else name(tags)
    }

    companion object {
        /** Sent with io.github.esteemworks.action.APP: the catalog id of the app whose page to show. */
        const val EXTRA_APP = "io.github.esteemworks.extra.APP"
        private const val SETTINGS = "\u0000settings"
        private const val SETUP = "\u0000setup"
        private const val DEVICE = "\u0000device"
        /** Followed by the app's id: that app's notes. */
        private const val NOTES = "\u0000notes:"

        /** How old the list of apps may be when the manager comes back to the front before it asks again. */
        private const val STALE = 15 * 60 * 1000L

        /** What the device can be set to by hand, in the order the row steps through; null is "as detected". */
        private val DEVICES: List<Set<String>?> = listOf(
            null,
            setOf(Device.ANDROID_TV),
            setOf(Device.ANDROID_TV, Device.GOOGLE_TV),
            setOf(Device.ANDROID_TV, Device.FIRE_TV),
            setOf(Device.PHONE),
            setOf(Device.TABLET),
            setOf(Device.AUTOMOTIVE),
        )
    }
}
