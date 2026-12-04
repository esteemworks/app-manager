package io.github.esteemworks.apps

import android.app.Activity
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.os.Bundle
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import kotlin.math.roundToInt

/**
 * The manager's one screen so far: the frame of the design (Claude Design, "EsteemWorks App-Manager für TV",
 * second version of 05.12.2026). A tool, not a showpiece: one fixed accent, a background that stands still,
 * no clock, no wordmark in the header.
 */
class AppsActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        S.k = resources.displayMetrics.widthPixels / 1920f
        val root = FrameLayout(this)
        root.addView(Backdrop(this))
        val head = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(text(getString(R.string.title), 96, Look.TEXT, 800))
            addView(text("", 28, Look.TEXT_SOFT, 500).apply { setPadding(0, S.px(14), 0, 0) })
        }
        root.addView(head, FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.START).apply {
            leftMargin = S.px(96); topMargin = S.px(52)
        })
        setContentView(root)
    }

    private fun text(value: String, size: Int, color: Int, weight: Int) = TextView(this).apply {
        text = value
        setTextColor(color)
        setTextSize(TypedValue.COMPLEX_UNIT_PX, S.f(size.toFloat()))
        typeface = Fonts.text(this@AppsActivity, weight)
        includeFontPadding = false
    }
}

/** Scale from the 1920 x 1080 design to the screen. */
object S {
    var k = 1f
    fun px(v: Int): Int = (v * k).roundToInt()
    fun f(v: Float): Float = v * k
}

/** Ember, pulled a breath towards the evening tint as tv/STYLESHEET.md does. Fixed: the tool has no look settings. */
object Look {
    const val TEXT = Color.WHITE
    val TEXT_SOFT = Color.rgb(200, 200, 200)
    val TONE = Color.rgb(218, 83, 21)
    val FOCUS_END = Color.rgb(233, 152, 115)
    val FILL = Color.rgb(170, 65, 16)
}

object Fonts {
    private val made = HashMap<Int, Typeface>()
    fun text(context: Context, weight: Int): Typeface = made.getOrPut(weight) {
        Typeface.Builder(context.assets, "fonts/BricolageGrotesque.ttf")
            .setFontVariationSettings("'wght' $weight, 'opsz' 48")
            .build() ?: Typeface.DEFAULT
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

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat(); val h = height.toFloat()
        paint.shader = LinearGradient(0f, 0f, 0f, h, Color.rgb(22, 21, 26), Color.rgb(15, 15, 18), Shader.TileMode.CLAMP)
        canvas.drawRect(0f, 0f, w, h, paint)
        val r = 0.75f * maxOf(w, h)
        paint.shader = RadialGradient(0.92f * w, -0.05f * h, r, alpha(Look.TONE, 0.20f), alpha(Look.TONE, 0f), Shader.TileMode.CLAMP)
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

fun alpha(color: Int, share: Float): Int = (color and 0x00FFFFFF) or ((255 * share).roundToInt().coerceIn(0, 255) shl 24)
