package com.solosystem.app.ui

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.RenderEffect
import android.graphics.Shader
import android.os.Build
import android.os.SystemClock
import android.provider.Settings
import android.view.View
import android.view.animation.LinearInterpolator
import androidx.core.graphics.ColorUtils
import com.solosystem.app.theme.AppThemeId
import com.solosystem.app.theme.AppThemeTokens
import com.solosystem.app.theme.ThemeCatalog
import kotlin.math.PI
import kotlin.math.sin
import kotlin.random.Random

/**
 * Hardware-accelerated atmospheric backdrop supporting all three themes:
 * - Pure Glass: clean architectural frost wash with ultra-subtle light mist.
 * - Galaxy Glass: layered deep blue, violet, and subtle cyan ambient lighting orbs.
 * - Midnight Galaxy: almost-black navy sky with subtle nebula glow and restrained twinkling stars.
 *
 * Uses native Android 12+ (API 31+) RenderEffect blur for ambient orb softness when enabled,
 * with zero-overhead RadialGradient fallback for API 24-30 and low-end devices.
 */
class GlassBackdropView(context: Context) : View(context) {

    private data class Star(
        val xFraction: Float,
        val yFraction: Float,
        val radiusDp: Float,
        val baseAlpha: Int,
        val phase: Float,
        val isAccent: Boolean
    )

    private var tokens: AppThemeTokens = ThemeCatalog.midnightGalaxy
    private var ambientEnabled: Boolean = true
    private var twinklePhase: Float = 0f

    private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val orbPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val starPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val density = resources.displayMetrics.density

    private var bgShader: LinearGradient? = null
    private var orb1Shader: RadialGradient? = null
    private var orb2Shader: RadialGradient? = null
    private var orb3Shader: RadialGradient? = null
    private var cachedWidth = 0
    private var cachedHeight = 0

    // Deterministic, restrained starfield concentrated in the upper and peripheral regions
    private val stars: List<Star> = run {
        val rng = Random(4207)
        val list = ArrayList<Star>(44)
        for (i in 0 until 44) {
            val x = rng.nextFloat()
            // Bias stars toward upper 62% of viewport so lower cards stay calm and uncluttered
            val rawY = rng.nextFloat()
            val y = if (i < 32) rawY * 0.56f else 0.56f + rawY * 0.42f
            val radius = 0.65f + rng.nextFloat() * 0.95f
            val alpha = 34 + rng.nextInt(88) // Subtle: ~13% to ~48% opacity
            val phase = rng.nextFloat() * (2f * PI.toFloat())
            val isAccent = i % 5 == 0
            list.add(Star(x, y, radius, alpha, phase, isAccent))
        }
        list
    }

    private var twinkleAnimator: ValueAnimator? = null
    private var lastInvalidateMs = 0L

    init {
        isClickable = false
        isFocusable = false
    }

    fun applyTheme(newTokens: AppThemeTokens, effectsEnabled: Boolean) {
        tokens = newTokens
        ambientEnabled = effectsEnabled
        rebuildShaders(width, height)
        updateBlurEffect()
        syncAnimationState()
        invalidate()
    }

    fun pauseEffects() {
        twinkleAnimator?.pause()
    }

    fun resumeEffects() {
        syncAnimationState()
    }

    private fun isSystemAnimatorEnabled(): Boolean {
        return try {
            val scale = Settings.Global.getFloat(
                context.contentResolver,
                Settings.Global.ANIMATOR_DURATION_SCALE,
                1f
            )
            scale > 0f
        } catch (_: Exception) {
            true
        }
    }

    private fun updateBlurEffect() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            // Subtle native Gaussian softening for Pure Glass & Galaxy Glass backdrop layers;
            // keep Midnight Galaxy unblurred so micro-stars stay razor-crisp.
            if (ambientEnabled && tokens.id != AppThemeId.MIDNIGHT_GALAXY) {
                val radius = if (tokens.id == AppThemeId.PURE_GLASS) 18f else 24f
                setRenderEffect(RenderEffect.createBlurEffect(radius, radius, Shader.TileMode.CLAMP))
            } else {
                setRenderEffect(null)
            }
        }
    }

    private fun syncAnimationState() {
        val shouldAnimate = isAttachedToWindow &&
            ambientEnabled &&
            tokens.hasStars &&
            isSystemAnimatorEnabled()

        if (shouldAnimate) {
            val existing = twinkleAnimator
            if (existing == null) {
                twinkleAnimator = ValueAnimator.ofFloat(0f, (2f * PI).toFloat()).apply {
                    duration = 7200L
                    repeatCount = ValueAnimator.INFINITE
                    interpolator = LinearInterpolator()
                    addUpdateListener { anim ->
                        twinklePhase = anim.animatedValue as Float
                        // The twinkle is a very slow (7.2 s) cycle: ~30 fps is visually identical to 60 fps
                        // but halves the full-screen redraws (CPU/GPU/battery).
                        val now = SystemClock.uptimeMillis()
                        if (now - lastInvalidateMs >= 32L) {
                            lastInvalidateMs = now
                            invalidate()
                        }
                    }
                    start()
                }
            } else if (existing.isPaused) {
                existing.resume()
            } else if (!existing.isRunning) {
                existing.start()
            }
        } else {
            twinkleAnimator?.cancel()
            twinkleAnimator = null
            twinklePhase = 0f
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        syncAnimationState()
    }

    override fun onDetachedFromWindow() {
        twinkleAnimator?.cancel()
        twinkleAnimator = null
        super.onDetachedFromWindow()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        rebuildShaders(w, h)
    }

    private fun rebuildShaders(w: Int, h: Int) {
        if (w <= 0 || h <= 0) return
        cachedWidth = w
        cachedHeight = h

        bgShader = LinearGradient(
            0f, 0f, w * 0.25f, h.toFloat(),
            intArrayOf(tokens.bgGradientTop, tokens.bgGradientMid, tokens.bgGradientBottom),
            floatArrayOf(0f, 0.52f, 1f),
            Shader.TileMode.CLAMP
        )

        val orb1Radius = w * 0.68f
        orb1Shader = RadialGradient(
            w * 0.85f, h * 0.12f, orb1Radius,
            intArrayOf(tokens.orbPrimary, Color.TRANSPARENT),
            floatArrayOf(0f, 1f),
            Shader.TileMode.CLAMP
        )

        val orb2Radius = w * 0.72f
        orb2Shader = RadialGradient(
            w * 0.12f, h * 0.42f, orb2Radius,
            intArrayOf(tokens.orbSecondary, Color.TRANSPARENT),
            floatArrayOf(0f, 1f),
            Shader.TileMode.CLAMP
        )

        val orb3Radius = w * 0.62f
        orb3Shader = RadialGradient(
            w * 0.78f, h * 0.84f, orb3Radius,
            intArrayOf(tokens.orbTertiary, Color.TRANSPARENT),
            floatArrayOf(0f, 1f),
            Shader.TileMode.CLAMP
        )
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        if (cachedWidth != width || cachedHeight != height) {
            rebuildShaders(width, height)
        }

        // 1. Base atmospheric gradient
        bgPaint.shader = bgShader
        canvas.drawRect(0f, 0f, w, h, bgPaint)

        // 2. Soft ambient lighting orbs
        if (ambientEnabled && tokens.hasAmbientOrbs) {
            orbPaint.shader = orb1Shader
            canvas.drawCircle(w * 0.85f, h * 0.12f, w * 0.68f, orbPaint)

            orbPaint.shader = orb2Shader
            canvas.drawCircle(w * 0.12f, h * 0.42f, w * 0.72f, orbPaint)

            orbPaint.shader = orb3Shader
            canvas.drawCircle(w * 0.78f, h * 0.84f, w * 0.62f, orbPaint)
        }

        // 3. Subtle starfield (Midnight Galaxy only)
        if (tokens.hasStars) {
            for (star in stars) {
                val factor = if (ambientEnabled) {
                    0.72f + 0.28f * sin(twinklePhase + star.phase)
                } else {
                    0.85f
                }
                val alpha = (star.baseAlpha * factor).toInt().coerceIn(18, 145)
                val baseColor = if (star.isAccent) tokens.starAccent else tokens.starPrimary
                starPaint.color = ColorUtils.setAlphaComponent(baseColor, alpha)
                val cx = star.xFraction * w
                val cy = star.yFraction * h
                val r = star.radiusDp * density
                canvas.drawCircle(cx, cy, r, starPaint)
            }
        }
    }
}
