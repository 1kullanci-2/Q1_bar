package com.glasspanel.media

import android.app.AlertDialog
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Outline
import android.net.Uri
import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import java.util.concurrent.Executors

/** Kapak önbelleği: kaydedilen kapakları tek tek değiştir veya sıfırla, hepsini temizle. */
class CoversActivity : AppCompatActivity() {

    private lateinit var listBox: LinearLayout
    private lateinit var info: TextView
    private val pool = Executors.newFixedThreadPool(3)
    private var pendingId: String? = null

    private val picker = registerForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        val id = pendingId
        pendingId = null
        if (uri != null && id != null) applyPicked(id, uri)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        CoverCache.init(this)

        val root = LinearLayout(this)
        root.orientation = LinearLayout.VERTICAL
        root.setPadding(dpi(20f), dpi(26f), dpi(20f), dpi(36f))

        val bar = LinearLayout(this)
        bar.orientation = LinearLayout.HORIZONTAL
        bar.addView(Ui.outlined(this, "‹  Geri") { finish() })
        root.addView(bar)

        root.addView(Ui.text(this, "Kapak önbelleği", 26f, bold = true), Ui.lp(this, 18f))
        root.addView(
            Ui.soft(
                this,
                "Çalan ve sıradaki şarkıların kapakları burada saklanır; internet yokken de görünür. " +
                    "Bir kapağı kendi resminle değiştirebilirsin. Aynı şarkının albümdeki ve tek başınaki (veya listedeki) " +
                    "hâli ayrı kayıtlardır, her biri ayrı düzenlenir. Değiştirdiğin kapak bir daha ezilmez."
            ),
            Ui.lp(this, 6f)
        )
        info = Ui.text(this, "", 14f, bold = true)
        root.addView(info, Ui.lp(this, 14f))
        root.addView(Ui.outlined(this, "Önbelleği temizle") { confirmClear() }, Ui.lp(this, 10f))

        listBox = LinearLayout(this)
        listBox.orientation = LinearLayout.VERTICAL
        root.addView(listBox, Ui.lp(this, 6f))

        val scroll = ScrollView(this)
        scroll.setBackgroundColor(getColor(R.color.bg))
        scroll.addView(root)
        setContentView(scroll)
        refresh()
    }

    private fun confirmClear() {
        AlertDialog.Builder(this)
            .setTitle("Önbellek temizlensin mi?")
            .setMessage("Kaydedilen tüm kapaklar, elle değiştirdiklerin de dahil silinir. Şarkılar tekrar çalınca yeniden kaydedilir.")
            .setPositiveButton("Temizle") { _, _ ->
                CoverCache.clearAll()
                MediaListenerService.instance?.reload()
                refresh()
            }
            .setNegativeButton("Vazgeç", null)
            .show()
    }

    private fun appLabel(pkg: String): String = try {
        packageManager.getApplicationLabel(packageManager.getApplicationInfo(pkg, 0)).toString()
    } catch (_: Exception) {
        pkg.substringAfterLast('.')
    }

    private fun refresh() {
        val all = CoverCache.list()
        val mb = CoverCache.sizeBytes() / 1024f / 1024f
        info.text = "${all.size} kapak · " + String.format(java.util.Locale.US, "%.1f", mb) + " MB"
        listBox.removeAllViews()
        if (all.isEmpty()) {
            listBox.addView(Ui.soft(this, "Henüz kaydedilmiş kapak yok. Müzik çalarken kapaklar burada birikir."), Ui.lp(this, 10f))
            return
        }
        for (e in all) listBox.addView(entryView(e))
    }

    private fun entryView(e: CoverCache.Entry): View {
        val holder = LinearLayout(this)
        holder.orientation = LinearLayout.VERTICAL
        val card = Ui.card(this, holder, 8f)

        val top = LinearLayout(this)
        top.orientation = LinearLayout.HORIZONTAL
        top.gravity = android.view.Gravity.CENTER_VERTICAL
        val iv = ImageView(this)
        iv.scaleType = ImageView.ScaleType.CENTER_CROP
        iv.setBackgroundColor(getColor(R.color.surface_var))
        iv.outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(view: View, outline: Outline) {
                outline.setRoundRect(0, 0, view.width, view.height, dpi(12f).toFloat())
            }
        }
        iv.clipToOutline = true
        top.addView(iv, LinearLayout.LayoutParams(dpi(64f), dpi(64f)))
        pool.execute {
            val b: Bitmap? = CoverCache.thumb(e.id, 160)
            runOnUiThread { if (!isDestroyed && b != null) iv.setImageBitmap(b) }
        }

        val col = LinearLayout(this)
        col.orientation = LinearLayout.VERTICAL
        val t = Ui.text(this, e.title.ifBlank { "(adsız)" }, 15f, bold = true)
        t.setSingleLine(true)
        t.ellipsize = android.text.TextUtils.TruncateAt.END
        col.addView(t)
        if (e.sub.isNotBlank()) {
            val s = Ui.soft(this, e.sub, 13f)
            s.setSingleLine(true)
            s.ellipsize = android.text.TextUtils.TruncateAt.END
            col.addView(s)
        }
        val where = buildString {
            append(appLabel(e.pkg))
            if (e.ctx.isNotBlank()) append(" · ").append(e.ctx)
            if (e.custom) append(" · elle değiştirildi")
        }
        val w = Ui.soft(this, where, 12f)
        w.setSingleLine(true)
        w.ellipsize = android.text.TextUtils.TruncateAt.END
        col.addView(w)
        val cp = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        cp.leftMargin = dpi(14f)
        top.addView(col, cp)
        card.addView(top)

        val btns = LinearLayout(this)
        btns.orientation = LinearLayout.HORIZONTAL
        btns.addView(Ui.filled(this, "Resmi değiştir") {
            pendingId = e.id
            picker.launch("image/*")
        })
        val sp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        sp.leftMargin = dpi(10f)
        btns.addView(Ui.outlined(this, "Sil") {
            CoverCache.reset(e.id)
            MediaListenerService.instance?.reload()
            refresh()
        }, sp)
        card.addView(btns, Ui.lp(this, 12f))
        return holder
    }

    private fun applyPicked(id: String, uri: Uri) {
        pool.execute {
            val bmp = try {
                val bo = BitmapFactory.Options()
                bo.inJustDecodeBounds = true
                contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bo) }
                var s = 1
                while (maxOf(bo.outWidth, bo.outHeight) / (s * 2) >= 1280) s *= 2
                val o = BitmapFactory.Options()
                o.inSampleSize = s
                contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, o) }
            } catch (_: Throwable) {
                null
            }
            val ok = bmp != null && CoverCache.setCustom(id, bmp)
            runOnUiThread {
                if (isDestroyed) return@runOnUiThread
                if (ok) {
                    MediaListenerService.instance?.reload()
                    refresh()
                } else {
                    Toast.makeText(this, "Resim okunamadı", Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    override fun onDestroy() {
        pool.shutdown()
        super.onDestroy()
    }
}
