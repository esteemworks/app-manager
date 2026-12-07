package io.github.esteemworks.apps

import android.animation.ObjectAnimator
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.RadialGradient
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.SweepGradient
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.os.Handler
import android.os.Looper
import android.util.TypedValue
import android.view.View
import android.view.animation.DecelerateInterpolator
import android.widget.FrameLayout
import android.widget.ScrollView
import android.widget.TextView
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import kotlin.math.roundToInt

/** Scale from the 1920 x 1080 design to the screen. */
object S {
    var k = 1f
    fun px(v: Int): Int = (v * k).roundToInt()
    fun f(v: Float): Float = v * k
}

/**
 * Ember, pulled a breath towards the evening tint as tv/STYLESHEET.md does. Fixed: a tool has no look settings
 * (STANDARD section 10, "The family on the TV").
 */
object Look {
    const val TEXT = Color.WHITE
    val TEXT_SOFT = Color.rgb(200, 200, 200)
    val TEXT_FAINT = Color.rgb(150, 150, 156)
    val TONE = Color.rgb(218, 83, 21)
    /** The focus edge's light end is white, as in tv/STYLESHEET.md; only its lower right runs into Ember. */
    const val FOCUS = Color.WHITE
    val FOCUS_END = Color.rgb(233, 152, 115)
    /** Ember lightened for text that marks something waiting (an update, an install under way). */
    val MARK = Color.rgb(235, 160, 126)
    val FILL = Color.rgb(170, 65, 16)
    val GLOW = Color.argb(158, 226, 121, 72)
    const val GLASS_TINT = 0xA81A1A1E.toInt()
    const val GLASS_LINE = 0x24FFFFFF
    const val LAYER = 0x14FFFFFF
    const val LAYER_LINE = 0x1AFFFFFF
    const val FOCUS_FILL = 0x2EFFFFFF
    const val FOCUS_FILL_END = 0x14FFFFFF
}

object Fonts {
    private val made = HashMap<Int, Typeface>()
    fun text(context: Context, weight: Int): Typeface = made.getOrPut(weight) {
        Typeface.Builder(context.assets, "fonts/BricolageGrotesque.ttf")
            .setFontVariationSettings("'wght' $weight, 'opsz' 48")
            .build() ?: Typeface.DEFAULT
    }
}

fun alpha(color: Int, share: Float): Int = (color and 0x00FFFFFF) or ((255 * share).roundToInt().coerceIn(0, 255) shl 24)

fun mix(a: Int, b: Int, t: Float): Int = Color.argb(
    (Color.alpha(a) + (Color.alpha(b) - Color.alpha(a)) * t).roundToInt(),
    (Color.red(a) + (Color.red(b) - Color.red(a)) * t).roundToInt(),
    (Color.green(a) + (Color.green(b) - Color.green(a)) * t).roundToInt(),
    (Color.blue(a) + (Color.blue(b) - Color.blue(a)) * t).roundToInt(),
)

/**
 * A vertical list that scrolls a focused child fully into view with room to spare: without it the focus plate of the
 * last tile stops at the glass edge, where the rounded corner cuts it (seen on a Grundig, Android 11).
 *
 * Content never ends at a cut (tv/STYLESHEET.md): what runs past the list's [top] or [bottom] edge fades into the
 * glass, the top one growing to its full length over the first 24 of scrolling, each only while something lies past
 * it. A long list shows where one is with a thin track at the glass's inner end edge while it moves (Scroll track).
 */
class KeepScroll(
    context: Context,
    private val margin: Int,
    private val top: Int = 0,
    private val bottom: Int = 0,
) : ScrollView(context) {
    private val track = Paint(Paint.ANTI_ALIAS_FLAG)
    private val bar = RectF()
    private var shown = 0f
    private var fade: ValueAnimator? = null
    private val hide = Runnable {
        fade = ValueAnimator.ofFloat(shown, 0f).apply {
            duration = 300
            interpolator = DecelerateInterpolator()
            addUpdateListener { shown = it.animatedValue as Float; invalidate() }
            start()
        }
    }

    init {
        isVerticalScrollBarEnabled = false
        if (top > 0 || bottom > 0) {
            isVerticalFadingEdgeEnabled = true
            setFadingEdgeLength(maxOf(top, bottom))
        }
    }

    private fun past(): Int = ((getChildAt(0)?.bottom ?: 0) - scrollY - height).coerceAtLeast(0)

    override fun getTopFadingEdgeStrength(): Float {
        if (top == 0 || scrollY <= 0) return 0f
        return (scrollY / S.f(24f)).coerceAtMost(1f) * top / verticalFadingEdgeLength
    }

    override fun getBottomFadingEdgeStrength(): Float {
        val left = past()
        if (bottom == 0 || left <= 0) return 0f
        return (left / S.f(24f)).coerceAtMost(1f) * bottom / verticalFadingEdgeLength
    }

    override fun onScrollChanged(l: Int, t: Int, oldl: Int, oldt: Int) {
        super.onScrollChanged(l, t, oldl, oldt)
        if (t == oldt) return
        fade?.cancel()
        shown = 1f
        removeCallbacks(hide)
        postDelayed(hide, 1000)
    }

    override fun draw(canvas: Canvas) {
        super.draw(canvas)
        val content = getChildAt(0)?.height ?: return
        if (shown <= 0f || content <= height) return
        // 4 wide, 22 in from the glass's inner end edge, from 44 below the list's top to clear of its lower fade.
        val w = S.f(4f)
        val x = width - S.f(22f) - w
        val from = scrollY + S.f(44f)
        val to = scrollY + height - maxOf(bottom.toFloat(), S.f(24f))
        if (to - from < S.f(96f)) return
        val r = w / 2
        track.color = Color.argb((0x1F * shown).roundToInt(), 255, 255, 255)
        bar.set(x, from, x + w, to)
        canvas.drawRoundRect(bar, r, r, track)
        val span = to - from
        val grip = (span * height / content).coerceAtLeast(S.f(48f))
        val at = from + (span - grip) * scrollY / (content - height).coerceAtLeast(1)
        track.color = Color.argb((0x8C * shown).roundToInt(), 255, 255, 255)
        bar.set(x, at, x + w, at + grip)
        canvas.drawRoundRect(bar, r, r, track)
    }

    /**
     * With the focus on the last control the list shows its end, so the readouts after it are seen
     * (tv/STYLESHEET.md, "Controls first, readouts after"); the focused control itself stays on the screen.
     */
    override fun requestChildFocus(child: View, focused: View) {
        super.requestChildFocus(child, focused)
        val all = ArrayList<View>()
        getChildAt(0)?.addFocusables(all, View.FOCUS_DOWN)
        if (all.isEmpty() || all.last() !== focused) return
        post {
            val content = getChildAt(0) ?: return@post
            val box = Rect()
            focused.getDrawingRect(box)
            offsetDescendantRectToMyCoords(focused, box)
            val end = (content.height - height).coerceAtLeast(0)
            smoothScrollTo(0, minOf(end, (box.top - margin).coerceAtLeast(0)).coerceAtLeast(scrollY))
        }
    }

    override fun computeScrollDeltaToGetChildRectOnScreen(rect: Rect): Int =
        super.computeScrollDeltaToGetChildRectOnScreen(Rect(rect.left, rect.top - margin, rect.right, rect.bottom + margin))
}

fun label(context: Context, value: String, size: Int, color: Int = Look.TEXT, weight: Int = 500) = TextView(context).apply {
    text = value
    setTextColor(color)
    setTextSize(TypedValue.COMPLEX_UNIT_PX, S.f(size.toFloat()))
    typeface = Fonts.text(context, weight)
    includeFontPadding = false
}

fun plate(color: Int, radius: Float, line: Int = Color.TRANSPARENT, linePx: Int = 0) = GradientDrawable().apply {
    setColor(color)
    cornerRadius = radius
    if (linePx > 0) setStroke(linePx, line)
}

/** The edge of light: white-warm at the upper left, into the accent at the lower right, as in Andito. */
fun glassEdge(left: Float, top: Float, right: Float, bottom: Float): Shader {
    val corner = (kotlin.math.atan2(bottom - top, right - left) / (2 * Math.PI)).toFloat().coerceIn(0.03f, 0.22f)
    val faint = alpha(Look.FOCUS, 0.38f)
    val side = alpha(mix(Look.FOCUS, Look.FOCUS_END, 0.5f), 0.55f)
    return SweepGradient(
        (left + right) / 2, (top + bottom) / 2,
        intArrayOf(side, Look.FOCUS_END, faint, faint, Look.FOCUS, alpha(Look.FOCUS, 0.62f), side),
        floatArrayOf(0f, corner, 0.27f, 0.5f - corner, 0.5f + corner, 1f - corner, 1f),
    )
}

/** The focus: a plate lit from above with an edge of light, the same as on Andito's rows. */
class FocusPlate(private val radius: Float) : Drawable() {
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val edge = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = S.f(3f) }
    private var shown = 255

    override fun onBoundsChange(bounds: Rect) {
        fill.shader = LinearGradient(0f, bounds.top.toFloat(), 0f, bounds.bottom.toFloat(), Look.FOCUS_FILL, Look.FOCUS_FILL_END, Shader.TileMode.CLAMP)
        edge.shader = glassEdge(bounds.left.toFloat(), bounds.top.toFloat(), bounds.right.toFloat(), bounds.bottom.toFloat())
    }

    override fun draw(canvas: Canvas) {
        if (shown == 0) return
        val half = edge.strokeWidth / 2
        val b = bounds
        fill.alpha = shown
        edge.alpha = shown
        canvas.drawRoundRect(b.left.toFloat(), b.top.toFloat(), b.right.toFloat(), b.bottom.toFloat(), radius, radius, fill)
        canvas.drawRoundRect(b.left + half, b.top + half, b.right - half, b.bottom - half, radius - half, radius - half, edge)
    }

    override fun setAlpha(alpha: Int) { shown = alpha; invalidateSelf() }
    override fun getAlpha() = shown
    override fun setColorFilter(filter: ColorFilter?) = Unit
    @Deprecated("Deprecated in Java")
    override fun getOpacity() = PixelFormat.TRANSLUCENT
}

/** A plain look, and over it the focus, which fades in when it arrives and out a little faster. */
fun View.focusLook(color: Int, radius: Float, line: Int = Look.LAYER_LINE, onFocus: ((Boolean) -> Unit)? = null) {
    val ring = FocusPlate(radius).apply { alpha = 0 }
    background = LayerDrawable(arrayOf(plate(color, radius, line, S.px(2)), ring))
    isFocusable = true
    isClickable = true
    var fade: ObjectAnimator? = null
    setOnFocusChangeListener { _, has ->
        fade?.cancel()
        fade = ObjectAnimator.ofInt(ring, "alpha", ring.alpha, if (has) 255 else 0).apply {
            duration = if (has) 140 else 100
            start()
        }
        onFocus?.invoke(has)
    }
}

/**
 * Glass over a background that never moves: a tint and a light edge, no live blur. The TV's graphics chip pays
 * for every layer that covers the screen; this costs one rounded rectangle.
 */
class Glass(context: Context, private val radius: Float, private val sheen: Boolean = false) : FrameLayout(context) {
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Look.GLASS_TINT }
    private val light = Paint(Paint.ANTI_ALIAS_FLAG)
    private val edge = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = S.f(2f); color = Look.GLASS_LINE }
    private val box = RectF()

    init { setWillNotDraw(false) }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        light.shader = if (sheen) LinearGradient(0f, 0f, 0f, h * 0.4f, 0x10FFFFFF, 0, Shader.TileMode.CLAMP) else null
    }

    override fun onDraw(canvas: Canvas) {
        box.set(0f, 0f, width.toFloat(), height.toFloat())
        canvas.drawRoundRect(box, radius, radius, fill)
        if (sheen) canvas.drawRoundRect(box, radius, radius, light)
        val h = edge.strokeWidth / 2
        box.inset(h, h)
        canvas.drawRoundRect(box, radius - h, radius - h, edge)
    }
}

/**
 * Quiet and still: a dark base, a faint glow of the accent from the top right, and a grid of empty app tiles
 * that fades out before it reaches the content. Drawn once; nothing moves.
 */
class Backdrop(context: Context) : View(context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val tile = RectF()
    private var base: Shader? = null
    private var glow: Shader? = null

    override fun onSizeChanged(width: Int, height: Int, oldw: Int, oldh: Int) {
        val w = width.toFloat(); val h = height.toFloat()
        base = LinearGradient(0f, 0f, 0f, h, Color.rgb(22, 21, 26), Color.rgb(15, 15, 18), Shader.TileMode.CLAMP)
        glow = RadialGradient(0.92f * w, -0.05f * h, 0.75f * maxOf(w, h), alpha(Look.TONE, 0.20f), alpha(Look.TONE, 0f), Shader.TileMode.CLAMP)
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat(); val h = height.toFloat()
        paint.shader = base
        canvas.drawRect(0f, 0f, w, h, paint)
        paint.shader = glow
        canvas.drawRect(0f, 0f, w, h, paint)
        paint.shader = null

        // Grid of 132 px cells with 108 px tiles, as in the design; each tile's strength falls off with its
        // distance from the top right corner.
        val cell = S.f(132f); val size = S.f(108f); val inset = S.f(12f)
        val reach = 0.95f * maxOf(w, h)
        line.strokeWidth = S.f(2f)
        var y = S.f(-22f)
        while (y < h) {
            var x = S.f(30f)
            while (x < w) {
                val cx = x + cell / 2; val cy = y + cell / 2
                val d = Math.hypot((cx - 0.9f * w).toDouble(), cy.toDouble()).toFloat() / reach
                val fade = when {
                    d >= 1f -> 0f
                    d <= 0.55f -> 1f - d / 0.55f * 0.65f
                    else -> 0.35f * (1f - (d - 0.55f) / 0.45f)
                }
                if (fade > 0.01f) {
                    line.color = alpha(Color.WHITE, 0.07f * fade)
                    tile.set(x + inset, y + inset, x + inset + size, y + inset + size)
                    canvas.drawRoundRect(tile, S.f(26f), S.f(26f), line)
                }
                x += cell
            }
            y += cell
        }
    }
}

/** A banner for an app that brings none: the accent's fill with the app's name on it. */
class NameBanner(private val name: String, private val typeface: Typeface) : Drawable() {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val words = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; textAlign = Paint.Align.CENTER }

    override fun draw(canvas: Canvas) {
        val b = bounds
        paint.shader = LinearGradient(b.left.toFloat(), b.top.toFloat(), b.right.toFloat(), b.bottom.toFloat(), Look.TONE, Look.FILL, Shader.TileMode.CLAMP)
        canvas.drawRect(b, paint)
        words.typeface = typeface
        // As large as a quarter of the height allows, and never wider than the banner with a margin.
        words.textSize = b.height() * 0.24f
        val wide = words.measureText(name)
        if (wide > b.width() * 0.84f) words.textSize *= b.width() * 0.84f / wide
        canvas.drawText(name, b.exactCenterX(), b.exactCenterY() - (words.ascent() + words.descent()) / 2, words)
    }

    override fun setAlpha(alpha: Int) = Unit
    override fun setColorFilter(filter: ColorFilter?) = Unit
    @Deprecated("Deprecated in Java")
    override fun getOpacity() = PixelFormat.OPAQUE
}

/**
 * Banners of apps that are not installed yet, from their release. Kept in the cache folder under the release's
 * version, so each is fetched once.
 */
object Banners {
    private val main = Handler(Looper.getMainLooper())
    private val memory = HashMap<String, Bitmap>()

    fun load(context: Context, key: String, url: String, done: (Bitmap) -> Unit) {
        memory[key]?.let { return done(it) }
        val app = context.applicationContext
        Thread {
            val bitmap = try {
                val dir = File(app.cacheDir, "banners").apply { mkdirs() }
                val file = File(dir, key.replace(Regex("[^a-zA-Z0-9._-]"), "_") + ".png")
                if (!file.exists()) fetch(url, file)
                BitmapFactory.decodeFile(file.path)
            } catch (e: Exception) {
                null
            }
            if (bitmap != null) main.post { memory[key] = bitmap; done(bitmap) }
        }.start()
    }

    private fun fetch(address: String, into: File) {
        var url = URL(address)
        repeat(6) {
            val c = url.openConnection() as HttpURLConnection
            c.instanceFollowRedirects = false
            c.connectTimeout = 15_000
            c.readTimeout = 20_000
            c.setRequestProperty("User-Agent", "EsteemWorks/${BuildConfig.VERSION_NAME}")
            try {
                when (c.responseCode) {
                    in 300..399 -> url = URL(url, c.getHeaderField("Location"))
                    200 -> {
                        val part = File(into.path + ".part")
                        c.inputStream.use { i -> part.outputStream().use { i.copyTo(it) } }
                        part.renameTo(into)
                        return
                    }
                    else -> error("HTTP ${c.responseCode}")
                }
            } finally {
                c.disconnect()
            }
        }
    }
}
