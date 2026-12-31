package com.glasspanel.media

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView

/**
 * Tam ekran panel: kapak ekranı kaplar, altı koyuya karışır. Sol üstte çalan uygulamanın simgesi (dokununca uygulama açılır),
 * üstte ince beyaz bir çubuk (basılı tutup aşağı çekince panel kapanır). Altta şarkı, süre çubuğu ve büyük düğmeler.
 */
class FullPanelView(context: Context) : FrameLayout(context), MediaPanel {

    override var onPalette: ((Int) -> Unit)? = null
    override var onOpenApp: (() -> Unit)? = null
    override var onClose: (() -> Unit)? = null

    /** Panel parmakla aşağı çekilirken kaydırma miktarını bildirir (saat gibi üstteki öğeler birlikte kayar). */
    var onDragY: ((Float) -> Unit)? = null

    private class Scrim(ctx: Context) : View(ctx) {
        var color: Int = 0xFF101418.toInt()
        private val p = Paint()

        override fun onDraw(canvas: Canvas) {
            val w = width.toFloat()
            val h = height.toFloat()
            // alt: kapaktan koyuya geçiş
            p.shader = LinearGradient(
                0f, h * 0.30f, 0f, h,
                intArrayOf(withAlpha(color, 0), withAlpha(color, 175), color),
                floatArrayOf(0f, 0.55f, 1f),
                Shader.TileMode.CLAMP
            )
            canvas.drawRect(0f, 0f, w, h, p)
            // üst: durum çubuğu okunaklı olsun
            p.shader = LinearGradient(
                0f, 0f, 0f, h * 0.16f,
                Color.argb(120, 0, 0, 0), Color.argb(0, 0, 0, 0),
                Shader.TileMode.CLAMP
            )
            canvas.drawRect(0f, 0f, w, h * 0.16f, p)
        }
    }

    private val cover = ImageView(context)
    private val scrim = Scrim(context)
    private val topBar = FrameLayout(context)
    private val handleHit = FrameLayout(context)
    private val appBtn = ImageView(context)
    private val content = LinearLayout(context)

    private val title = TextView(context)
    private val artist = TextView(context)
    private val btnShuffle = ImageButton(context)
    private val btnRepeat = ImageButton(context)
    private val seek = SeekBarGlass(context)
    private val timeCur = TextView(context)
    private val timeTotal = TextView(context)
    private val btnPrev = ImageButton(context)
    private val btnNext = ImageButton(context)
    private val playPill = LinearLayout(context)
    private val playIc = ImageView(context)
    private val playLbl = TextView(context)

    private var lastArt: Bitmap? = null
    private var accent = CoverPalette.DEFAULT_ACCENT
    private var preview = false

    private val listener: () -> Unit = { render() }
    private val ticker = object : Runnable {
        override fun run() {
            tick()
            postDelayed(this, 500)
        }
    }

    init {
        setBackgroundColor(0xFF101418.toInt())
        isClickable = true

        cover.scaleType = ImageView.ScaleType.CENTER_CROP
        addView(cover, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0))
        addView(scrim, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0))

        buildTop()
        buildContent()
    }

    private fun buildTop() {
        // ince beyaz çubuk: basılı tutup aşağı çekince panel kapanır
        val handle = View(context)
        val hb = GradientDrawable()
        hb.cornerRadius = context.dpf(3f)
        hb.setColor(Color.argb(235, 255, 255, 255))
        handle.background = hb
        handleHit.addView(handle, LayoutParams(context.dpi(46f), context.dpi(4f), Gravity.CENTER))
        handleHit.setOnTouchListener(dragListener())
        topBar.addView(handleHit, LayoutParams(context.dpi(140f), context.dpi(44f), Gravity.TOP or Gravity.CENTER_HORIZONTAL))

        // çalan uygulamanın simgesi
        appBtn.scaleType = ImageView.ScaleType.FIT_CENTER
        appBtn.outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(view: View, outline: Outline) {
                outline.setRoundRect(0, 0, view.width, view.height, context.dpf(12f))
            }
        }
        appBtn.clipToOutline = true
        appBtn.elevation = context.dpf(6f)
        appBtn.visibility = View.GONE
        appBtn.setOnClickListener { onOpenApp?.invoke() }
        topBar.addView(
            appBtn,
            LayoutParams(context.dpi(42f), context.dpi(42f), Gravity.TOP or Gravity.START).apply {
                leftMargin = context.dpi(20f)
                topMargin = context.dpi(1f)
            }
        )
        addView(topBar, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP))
        setInsets(0, 0)
    }

    private fun dragListener(): OnTouchListener {
        var startY = 0f
        return OnTouchListener { _, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    startY = e.rawY
                    parent?.requestDisallowInterceptTouchEvent(true)
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dy = (e.rawY - startY).coerceAtLeast(0f)
                    translationY = dy
                    onDragY?.invoke(dy)
                    true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    val dy = translationY
                    if (e.actionMasked == MotionEvent.ACTION_UP && dy > context.dpf(120f)) {
                        animate().translationY(height.toFloat()).setDuration(180)
                            .setUpdateListener { onDragY?.invoke(translationY) }
                            .withEndAction { onClose?.invoke() }
                            .start()
                    } else {
                        animate().translationY(0f).setDuration(160)
                            .setUpdateListener { onDragY?.invoke(translationY) }
                            .start()
                    }
                    true
                }
                else -> false
            }
        }
    }

    private fun circle(b: ImageButton, res: Int, padDp: Float) {
        b.setImageResource(res)
        b.scaleType = ImageView.ScaleType.FIT_CENTER
        val p = context.dpi(padDp)
        b.setPadding(p, p, p, p)
        val bg = GradientDrawable()
        bg.shape = GradientDrawable.OVAL
        bg.setColor(Color.argb(105, 190, 190, 190))
        b.background = bg
    }

    private fun buildContent() {
        content.orientation = LinearLayout.VERTICAL

        // şarkı bilgisi solda, karıştır / tekrar sağda
        val titleRow = LinearLayout(context)
        titleRow.orientation = LinearLayout.HORIZONTAL
        titleRow.gravity = Gravity.CENTER_VERTICAL
        val col = LinearLayout(context)
        col.orientation = LinearLayout.VERTICAL
        title.setTextColor(Color.WHITE)
        title.textSize = 30f
        title.typeface = Typeface.DEFAULT_BOLD
        title.setSingleLine(true)
        title.ellipsize = TextUtils.TruncateAt.MARQUEE
        title.marqueeRepeatLimit = -1
        title.isSelected = true
        artist.setTextColor(Color.argb(235, 255, 255, 255))
        artist.textSize = 19f
        artist.setSingleLine(true)
        artist.ellipsize = TextUtils.TruncateAt.END
        col.addView(title)
        col.addView(artist, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            topMargin = context.dpi(2f)
        })
        titleRow.addView(col, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))

        circle(btnShuffle, R.drawable.ic_shuffle, 11f)
        circle(btnRepeat, R.drawable.ic_repeat, 11f)
        val cb = context.dpi(46f)
        titleRow.addView(
            btnShuffle,
            LinearLayout.LayoutParams(cb, cb).apply { leftMargin = context.dpi(12f) }
        )
        titleRow.addView(
            btnRepeat,
            LinearLayout.LayoutParams(cb, cb).apply { leftMargin = context.dpi(8f) }
        )
        content.addView(titleRow, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        // kalın süre çubuğu ve süreler
        seek.barDp = 8f
        content.addView(
            seek,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = context.dpi(18f)
            }
        )
        val timeRow = LinearLayout(context)
        timeRow.orientation = LinearLayout.HORIZONTAL
        timeRow.setPadding(context.dpi(4f), 0, context.dpi(4f), 0)
        for (t in listOf(timeCur, timeTotal)) {
            t.setTextColor(Color.argb(235, 255, 255, 255))
            t.textSize = 15f
        }
        timeTotal.gravity = Gravity.END
        timeRow.addView(timeCur, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        timeRow.addView(timeTotal, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        content.addView(timeRow, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        // önceki / oynat-durdur (geniş hap) / sonraki
        val controls = LinearLayout(context)
        controls.orientation = LinearLayout.HORIZONTAL
        controls.gravity = Gravity.CENTER_VERTICAL
        circle(btnPrev, R.drawable.ic_prev, 28f)
        circle(btnNext, R.drawable.ic_next, 28f)
        btnPrev.setColorFilter(Color.WHITE)
        btnNext.setColorFilter(Color.WHITE)
        val big = context.dpi(78f)

        playPill.orientation = LinearLayout.HORIZONTAL
        playPill.gravity = Gravity.CENTER
        val pb = GradientDrawable()
        pb.cornerRadius = context.dpf(39f)
        pb.setColor(Color.rgb(232, 232, 232))
        playPill.background = pb
        playIc.setColorFilter(Color.rgb(24, 24, 24))
        playLbl.setTextColor(Color.rgb(24, 24, 24))
        playLbl.textSize = 20f
        playPill.addView(playIc, LinearLayout.LayoutParams(context.dpi(30f), context.dpi(30f)))
        playPill.addView(
            playLbl,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                leftMargin = context.dpi(12f)
            }
        )

        controls.addView(btnPrev, LinearLayout.LayoutParams(big, big))
        controls.addView(
            playPill,
            LinearLayout.LayoutParams(0, big, 1f).apply {
                leftMargin = context.dpi(12f)
                rightMargin = context.dpi(12f)
            }
        )
        controls.addView(btnNext, LinearLayout.LayoutParams(big, big))
        content.addView(
            controls,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = context.dpi(14f)
            }
        )

        seek.onDrag = { f ->
            val i = MediaRepo.info
            if (i != null && i.durationMs > 0) timeCur.text = formatTime((f * i.durationMs).toLong())
        }
        seek.onSeek = { f ->
            val i = MediaRepo.info
            if (i != null && i.durationMs > 0) {
                MediaRepo.controller?.transportControls?.seekTo((f * i.durationMs).toLong())
            }
        }
        btnShuffle.setOnClickListener {
            Controls.tapShuffle(context)
            updateToggles()
        }
        btnRepeat.setOnClickListener {
            Controls.tapRepeat(context)
            updateToggles()
        }
        btnPrev.setOnClickListener { MediaRepo.controller?.transportControls?.skipToPrevious() }
        btnNext.setOnClickListener { MediaRepo.controller?.transportControls?.skipToNext() }
        playPill.setOnClickListener {
            val tc = MediaRepo.controller?.transportControls
            if (MediaRepo.info?.isPlaying == true) tc?.pause() else tc?.play()
        }

        addView(content, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM))
        setInsets(0, 0)
    }

    /** Durum / gezinme çubuğu boşlukları: arka plan tam ekran kalır, öğeler boşluk kadar içeri alınır. */
    fun setInsets(top: Int, bottom: Int) {
        topBar.setPadding(0, top + context.dpi(10f), 0, 0)
        content.setPadding(context.dpi(24f), 0, context.dpi(24f), bottom + context.dpi(26f))
    }

    /** Ana ekrandaki önizleme: yuvarlak köşe, kapatma çubuğu yok. */
    fun setPreview(on: Boolean) {
        preview = on
        handleHit.visibility = if (on) View.GONE else View.VISIBLE
        if (on) {
            outlineProvider = object : ViewOutlineProvider() {
                override fun getOutline(view: View, outline: Outline) {
                    outline.setRoundRect(0, 0, view.width, view.height, context.dpf(28f))
                }
            }
            clipToOutline = true
            setInsets(context.dpi(6f), 0)
        }
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        val ch = (h * 0.74f).toInt()
        for (v in listOf<View>(cover, scrim)) {
            val lp = v.layoutParams
            if (lp.height != ch) {
                lp.height = ch
                v.layoutParams = lp
            }
        }
    }

    private fun mix(a: Int, b: Int, t: Float): Int = Color.rgb(
        (Color.red(a) * (1 - t) + Color.red(b) * t).toInt(),
        (Color.green(a) * (1 - t) + Color.green(b) * t).toInt(),
        (Color.blue(a) * (1 - t) + Color.blue(b) * t).toInt()
    )

    private fun applyPalette(b: Bitmap?) {
        val base = CoverPalette.base(b)
        accent = CoverPalette.accent(b)
        val dark = mix(base, Color.BLACK, 0.5f)
        setBackgroundColor(dark)
        scrim.color = dark
        scrim.invalidate()
        updateToggles()
        onPalette?.invoke(accent)
    }

    private fun placeholder() = GradientDrawable(
        GradientDrawable.Orientation.TL_BR,
        intArrayOf(0xFF4F6B3A.toInt(), 0xFF22301B.toInt())
    )

    private fun updateToggles() {
        Controls.sync()
        val off = Color.argb(215, 255, 255, 255)
        btnShuffle.setColorFilter(if (Controls.shuffle) accent else off)
        btnRepeat.setImageResource(if (Controls.repeat == 2) R.drawable.ic_repeat_one else R.drawable.ic_repeat)
        btnRepeat.setColorFilter(if (Controls.repeat == 0) off else accent)
    }

    override fun render() {
        val i = MediaRepo.info
        if (i == null) {
            title.text = "Çalan bir şey yok"
            artist.text = "Bir müzik uygulamasında şarkı başlat"
            appBtn.visibility = View.GONE
            cover.setImageDrawable(placeholder())
            if (lastArt != null) {
                lastArt = null
                applyPalette(null)
            }
            playIc.setImageResource(R.drawable.ic_play)
            playLbl.text = "Oynat"
            timeCur.text = "0:00"
            timeTotal.text = "--:--"
            seek.fraction = 0f
            return
        }

        title.text = i.title.ifBlank { "Bilinmeyen parça" }
        artist.text = i.artist.ifBlank { i.appName }
        artist.visibility = View.VISIBLE

        if (i.appIcon != null) {
            appBtn.setImageBitmap(i.appIcon)
            appBtn.visibility = View.VISIBLE
        } else {
            appBtn.visibility = View.GONE
        }

        val bmp = i.art
        if (bmp != null && bmp.width > 0 && bmp.height > 0) {
            cover.setImageBitmap(bmp)
            if (bmp !== lastArt) {
                lastArt = bmp
                applyPalette(bmp)
            }
        } else {
            cover.setImageDrawable(placeholder())
            if (lastArt != null) {
                lastArt = null
                applyPalette(null)
            }
        }

        playIc.setImageResource(if (i.isPlaying) R.drawable.ic_pause else R.drawable.ic_play)
        playLbl.text = if (i.isPlaying) "Duraklat" else "Oynat"
        updateToggles()
        tick()
    }

    private fun tick() {
        val i = MediaRepo.info ?: return
        val pos = i.currentPosition()
        timeCur.text = formatTime(pos)
        timeTotal.text = if (i.durationMs > 0) formatTime(i.durationMs) else "--:--"
        seek.fraction = if (i.durationMs > 0) pos.toFloat() / i.durationMs else 0f
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        MediaRepo.addListener(listener)
        render()
        applyPalette(lastArt)
        post(ticker)
    }

    override fun onDetachedFromWindow() {
        MediaRepo.removeListener(listener)
        removeCallbacks(ticker)
        super.onDetachedFromWindow()
    }
}
