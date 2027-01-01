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

private val LIGHT_FILL = Color.rgb(230, 230, 230)
private val DARK_INK = Color.rgb(24, 24, 24)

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
    private val btnQueue = ImageButton(context)
    private val btnRepeat = ImageButton(context)
    private val seek = SeekBarGlass(context)
    private val timeRowV = LinearLayout(context)
    private val timeCur = TextView(context)
    private val timeTotal = TextView(context)
    private val btnPrev = ImageButton(context)
    private val btnNext = ImageButton(context)
    private val playPill = LinearLayout(context)
    private val playIc = ImageView(context)
    private val playLbl = TextView(context)

    private var lastArt: Bitmap? = null
    private var accent = CoverPalette.DEFAULT_ACCENT
    private var darkColor = 0xFF101418.toInt()
    private var preview = false
    private var insetTop = 0
    private var sheetOpen = false
    private var queueSig = ""

    /** Sıra kapağı açılıp kapanınca bildirir (saat gibi üstteki öğeler gizlenir). */
    var onQueueMode: ((Boolean) -> Unit)? = null

    private val sheet = FrameLayout(context)
    private val sArt = ImageView(context)
    private val sTitle = TextView(context)
    private val sArtist = TextView(context)
    private val sScroll = android.widget.ScrollView(context)
    private val sList = LinearLayout(context)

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

        buildSheet()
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

    /** Köşeleri tek tek ayarlanabilen düz dolgulu şekil (Material 3 bölünmüş düğme görünümü için). */
    private fun shape(color: Int, tl: Float, tr: Float, br: Float, bl: Float): GradientDrawable {
        val g = GradientDrawable()
        g.setColor(color)
        val f = floatArrayOf(tl, tl, tr, tr, br, br, bl, bl)
        for (n in f.indices) f[n] = context.dpf(f[n])
        g.cornerRadii = f
        return g
    }

    private fun iconBtn(b: ImageButton, res: Int, padDp: Float) {
        b.setImageResource(res)
        b.scaleType = ImageView.ScaleType.FIT_CENTER
        val p = context.dpi(padDp)
        b.setPadding(p, p, p, p)
    }

    private fun buildContent() {
        content.orientation = LinearLayout.VERTICAL

        // şarkı bilgisi solda; sağda bitişik iki düğme: sıra (üç çizgi) ve tekrar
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

        iconBtn(btnQueue, R.drawable.ic_lines, 14f)
        iconBtn(btnRepeat, R.drawable.ic_repeat, 14f)
        val bw = context.dpi(54f)
        val bh = context.dpi(52f)
        titleRow.addView(
            btnQueue,
            LinearLayout.LayoutParams(bw, bh).apply { leftMargin = context.dpi(12f) }
        )
        titleRow.addView(
            btnRepeat,
            LinearLayout.LayoutParams(bw, bh).apply { leftMargin = context.dpi(4f) }
        )
        content.addView(titleRow, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        // kalın süre çubuğu ve süreler
        seek.barDp = 8f
        seek.accent = Color.rgb(190, 190, 190)
        content.addView(
            seek,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = context.dpi(18f)
            }
        )
        val timeRow = timeRowV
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
        iconBtn(btnPrev, R.drawable.ic_skip_prev_o, 22f)
        iconBtn(btnNext, R.drawable.ic_skip_next_o, 22f)
        btnPrev.background = shape(Color.rgb(146, 146, 146), 36f, 36f, 36f, 36f)
        btnNext.background = shape(Color.rgb(146, 146, 146), 36f, 36f, 36f, 36f)
        btnPrev.setColorFilter(DARK_INK)
        btnNext.setColorFilter(DARK_INK)
        val hh = context.dpi(76f)

        playPill.orientation = LinearLayout.HORIZONTAL
        playPill.gravity = Gravity.CENTER
        playPill.background = shape(LIGHT_FILL, 30f, 30f, 30f, 30f)
        playIc.setColorFilter(DARK_INK)
        playLbl.setTextColor(DARK_INK)
        playLbl.textSize = 20f
        playPill.addView(playIc, LinearLayout.LayoutParams(context.dpi(30f), context.dpi(30f)))
        playPill.addView(
            playLbl,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                leftMargin = context.dpi(12f)
            }
        )

        controls.addView(btnPrev, LinearLayout.LayoutParams(0, hh, 0.36f))
        controls.addView(
            playPill,
            LinearLayout.LayoutParams(0, hh, 1f).apply {
                leftMargin = context.dpi(8f)
                rightMargin = context.dpi(8f)
            }
        )
        controls.addView(btnNext, LinearLayout.LayoutParams(0, hh, 0.36f))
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
        btnRepeat.setOnClickListener {
            Controls.tapRepeat(context)
            updateToggles()
        }
        btnQueue.setOnClickListener {
            if (queueItems() == null) {
                android.widget.Toast.makeText(context, "Bu uygulama sırayı paylaşmıyor", android.widget.Toast.LENGTH_SHORT).show()
            } else {
                setSheet(!sheetOpen)
            }
        }
        btnPrev.setOnClickListener { MediaRepo.controller?.transportControls?.skipToPrevious() }
        btnNext.setOnClickListener { MediaRepo.controller?.transportControls?.skipToNext() }
        playPill.setOnClickListener {
            val tc = MediaRepo.controller?.transportControls
            if (MediaRepo.info?.isPlaying == true) tc?.pause() else tc?.play()
        }

        addView(content, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM))
        content.addOnLayoutChangeListener { _, _, t, _, b, _, ot, _, ob ->
            if (b - t != ob - ot) updateSheetMargins()
        }
        setInsets(0, 0)
    }

    // ---- sıra kapağı ----

    private fun queueItems(): List<android.media.session.MediaSession.QueueItem>? {
        return try {
            MediaRepo.controller?.queue?.takeIf { it.isNotEmpty() }
        } catch (_: Exception) {
            null
        }
    }

    private fun buildSheet() {
        sheet.visibility = View.GONE
        sheet.setPadding(context.dpi(16f), context.dpi(16f), context.dpi(16f), context.dpi(6f))
        val box = LinearLayout(context)
        box.orientation = LinearLayout.VERTICAL

        val header = LinearLayout(context)
        header.orientation = LinearLayout.HORIZONTAL
        header.gravity = Gravity.CENTER_VERTICAL
        sArt.scaleType = ImageView.ScaleType.CENTER_CROP
        sArt.outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(view: View, outline: Outline) {
                outline.setRoundRect(0, 0, view.width, view.height, context.dpf(14f))
            }
        }
        sArt.clipToOutline = true
        header.addView(sArt, LinearLayout.LayoutParams(context.dpi(58f), context.dpi(58f)))
        val hc = LinearLayout(context)
        hc.orientation = LinearLayout.VERTICAL
        sTitle.setTextColor(Color.WHITE)
        sTitle.textSize = 19f
        sTitle.typeface = Typeface.DEFAULT_BOLD
        sTitle.setSingleLine(true)
        sTitle.ellipsize = TextUtils.TruncateAt.END
        sArtist.setTextColor(Color.argb(200, 255, 255, 255))
        sArtist.textSize = 14f
        sArtist.setSingleLine(true)
        sArtist.ellipsize = TextUtils.TruncateAt.END
        hc.addView(sTitle)
        hc.addView(sArtist)
        header.addView(
            hc,
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { leftMargin = context.dpi(14f) }
        )
        box.addView(header, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        sList.orientation = LinearLayout.VERTICAL
        sScroll.addView(sList, ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        sScroll.isVerticalScrollBarEnabled = false
        box.addView(
            sScroll,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f).apply { topMargin = context.dpi(10f) }
        )
        sheet.addView(box, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        addView(
            sheet,
            LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT).apply {
                leftMargin = context.dpi(14f)
                rightMargin = context.dpi(14f)
                topMargin = context.dpi(76f)
                bottomMargin = context.dpi(260f)
            }
        )
        applySheetBackground()
    }

    private fun applySheetBackground() {
        val g = GradientDrawable()
        g.cornerRadius = context.dpf(30f)
        g.setColor(withAlpha(mix(darkColor, Color.BLACK, 0.25f), 238))
        sheet.background = g
    }

    private fun updateSheetMargins() {
        val lp = sheet.layoutParams as? LayoutParams ?: return
        val top = insetTop + context.dpi(66f)
        val bottom = content.height + context.dpi(10f)
        if (lp.topMargin != top || lp.bottomMargin != bottom) {
            lp.topMargin = top
            lp.bottomMargin = bottom
            sheet.layoutParams = lp
        }
    }

    private fun setSheet(open: Boolean) {
        sheetOpen = open && queueItems() != null
        sheet.visibility = if (sheetOpen) View.VISIBLE else View.GONE
        if (sheetOpen) {
            queueSig = ""
            updateSheetMargins()
            fillQueue()
        }
        updateToggles()
        onQueueMode?.invoke(sheetOpen)
    }

    private fun fillQueue() {
        val q = queueItems()
        if (q == null) {
            if (sheetOpen) setSheet(false)
            return
        }
        val i = MediaRepo.info
        sTitle.text = i?.title ?: ""
        sArtist.text = i?.artist ?: ""
        val art = i?.art
        if (art != null) sArt.setImageBitmap(art) else sArt.setImageDrawable(placeholder())

        val active = MediaRepo.controller?.playbackState?.activeQueueItemId ?: -1L
        val sig = q.size.toString() + ":" + q.first().queueId + ":" + active
        if (sig == queueSig) return
        queueSig = sig

        sList.removeAllViews()
        var activeRow: View? = null
        for (item in q) {
            val isActive = item.queueId == active
            val row = LinearLayout(context)
            row.orientation = LinearLayout.HORIZONTAL
            row.gravity = Gravity.CENTER_VERTICAL
            row.setPadding(context.dpi(8f), context.dpi(7f), context.dpi(10f), context.dpi(7f))
            if (isActive) {
                val bg = GradientDrawable()
                bg.cornerRadius = context.dpf(22f)
                bg.setColor(Color.argb(46, 255, 255, 255))
                row.background = bg
            }

            val thumbBox = FrameLayout(context)
            val thumb = ImageView(context)
            thumb.scaleType = ImageView.ScaleType.CENTER_CROP
            thumb.outlineProvider = object : ViewOutlineProvider() {
                override fun getOutline(view: View, outline: Outline) {
                    outline.setRoundRect(0, 0, view.width, view.height, context.dpf(14f))
                }
            }
            thumb.clipToOutline = true
            thumb.setBackgroundColor(Color.argb(40, 255, 255, 255))
            val ic = CoverCache.getForItem(MediaRepo.info?.packageName ?: "", MediaRepo.controller?.queueTitle?.toString(), item)
            if (ic != null) thumb.setImageBitmap(ic)
            thumbBox.addView(thumb, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
            if (isActive) {
                val play = ImageView(context)
                play.setImageResource(R.drawable.ic_play)
                play.setColorFilter(Color.WHITE)
                val pp = context.dpi(15f)
                play.setPadding(pp, pp, pp, pp)
                thumbBox.addView(play, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
            }
            row.addView(thumbBox, LinearLayout.LayoutParams(context.dpi(54f), context.dpi(54f)))

            val col = LinearLayout(context)
            col.orientation = LinearLayout.VERTICAL
            val t = TextView(context)
            t.text = item.description.title ?: "?"
            t.setTextColor(if (isActive) accent else Color.WHITE)
            t.textSize = 16f
            t.typeface = Typeface.DEFAULT_BOLD
            t.setSingleLine(true)
            t.ellipsize = TextUtils.TruncateAt.END
            col.addView(t)
            val sub = item.description.subtitle
            if (!sub.isNullOrBlank()) {
                val st = TextView(context)
                st.text = sub
                st.setTextColor(Color.argb(185, 255, 255, 255))
                st.textSize = 13f
                st.setSingleLine(true)
                st.ellipsize = TextUtils.TruncateAt.END
                col.addView(st)
            }
            row.addView(
                col,
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { leftMargin = context.dpi(14f) }
            )
            row.setOnClickListener { MediaRepo.controller?.transportControls?.skipToQueueItem(item.queueId) }
            sList.addView(
                row,
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            )
            if (isActive) activeRow = row
        }
        val ar = activeRow
        if (ar != null) sScroll.post { sScroll.scrollTo(0, (ar.top - context.dpi(8f)).coerceAtLeast(0)) }
    }

    /** Durum / gezinme çubuğu boşlukları: arka plan tam ekran kalır, öğeler boşluk kadar içeri alınır. */
    fun setInsets(top: Int, bottom: Int) {
        insetTop = top
        updateSheetMargins()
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
        darkColor = dark
        applySheetBackground()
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

    /** Sıra düğmesi açıkken vurgu renginde; tekrar: kapalıyken sönük, liste ve tek şarkıda aktif ("1" işaretli). */
    private fun updateToggles() {
        Controls.sync()
        val round = 26f
        val small = 8f

        // desteklenmeyen düğmeler gizlenir (önizlemede hepsi görünür)
        val real = !preview && MediaRepo.controller != null
        val showQueue = !real || queueItems() != null
        val showRepeat = !real || Controls.repeatSupported()
        btnQueue.visibility = if (showQueue) View.VISIBLE else View.GONE
        btnRepeat.visibility = if (showRepeat) View.VISIBLE else View.GONE
        btnPrev.visibility = if (!real || Controls.canPrev()) View.VISIBLE else View.GONE
        btnNext.visibility = if (!real || Controls.canNext()) View.VISIBLE else View.GONE
        val hasDur = !real || (MediaRepo.info?.durationMs ?: 0L) > 0L
        seek.visibility = if (hasDur) View.VISIBLE else View.GONE
        timeRowV.visibility = if (hasDur) View.VISIBLE else View.GONE

        // tek düğme kalırsa tam yuvarlak, ikisi birlikteyse bitişik köşeler dar
        val both = showQueue && showRepeat
        val qr = if (both) small else round
        btnQueue.background = shape(if (sheetOpen) accent else LIGHT_FILL, round, qr, qr, round)
        btnQueue.setColorFilter(DARK_INK)

        val mode = Controls.repeat
        btnRepeat.setImageResource(if (mode == 2) R.drawable.ic_repeat_one else R.drawable.ic_repeat)
        val rl = if (both) small else round
        if (mode == 0) {
            btnRepeat.background = shape(Color.argb(80, 255, 255, 255), rl, round, round, rl)
            btnRepeat.setColorFilter(Color.argb(190, 255, 255, 255))
        } else {
            btnRepeat.background = shape(LIGHT_FILL, rl, round, round, rl)
            btnRepeat.setColorFilter(DARK_INK)
        }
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
        if (sheetOpen) fillQueue()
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
