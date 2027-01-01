package com.glasspanel.media

import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.ScrollView
import android.widget.TextClock
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import com.google.android.material.button.MaterialButton
import com.google.android.material.materialswitch.MaterialSwitch
import com.google.android.material.progressindicator.LinearProgressIndicator
import com.google.android.material.radiobutton.MaterialRadioButton
import com.google.android.material.slider.Slider
import java.io.File

class MainActivity : AppCompatActivity() {

    private lateinit var banner: TextView
    private lateinit var runPill: TextView
    private lateinit var notifStatus: TextView
    private lateinit var overlayStatus: TextView
    private lateinit var batteryStatus: TextView
    private lateinit var panel: MediaPanel
    private lateinit var previewWrap: FrameLayout
    private lateinit var previewTime: TextClock
    private lateinit var previewDate: TextClock
    private lateinit var sizeLabel: TextView
    private lateinit var coverInfo: TextView
    private var previewAccent = CoverPalette.DEFAULT_ACCENT

    // güncelleme kartı
    private lateinit var updTitle: TextView
    private lateinit var updInfo: TextView
    private lateinit var updProgress: LinearProgressIndicator
    private lateinit var updBtn: MaterialButton
    private var pendingRelease: Updater.Release? = null
    private var pendingApk: File? = null
    private var busy = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        CoverCache.init(this)

        InstallCounter.register(this)
        if (!Prefs.setupDone(this)) {
            startActivity(Intent(this, SetupActivity::class.java))
        }

        val root = LinearLayout(this)
        root.orientation = LinearLayout.VERTICAL
        root.setPadding(dpi(18f), dpi(28f), dpi(18f), dpi(36f))

        val titleRow = LinearLayout(this)
        titleRow.orientation = LinearLayout.HORIZONTAL
        titleRow.gravity = Gravity.CENTER_VERTICAL
        titleRow.addView(Ui.text(this, "Medya Paneli", 30f, bold = true), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        runPill = TextView(this)
        titleRow.addView(runPill, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        root.addView(titleRow)
        root.addView(
            Ui.soft(this, "Çalan müziği kilit ekranında ve ana ekranda şık bir panelle gösterir.", 14f),
            Ui.lp(this, 4f)
        )

        // Uygulamayı komple aç / kapat
        val power = Ui.card(this, root, 16f)
        val powerSwitch = MaterialSwitch(this)
        powerSwitch.text = "Medya Paneli çalışsın"
        powerSwitch.setTextColor(getColor(R.color.ink))
        powerSwitch.textSize = 16f
        powerSwitch.typeface = android.graphics.Typeface.DEFAULT_BOLD
        powerSwitch.isChecked = Prefs.enabled(this)
        powerSwitch.setOnCheckedChangeListener { _, v ->
            AppState.setEnabled(this, v)
            refreshStatus()
        }
        power.addView(powerSwitch)
        power.addView(
            Ui.soft(this, "Kapatınca arka plan bildirimi kalkar; panel ve widget, tekrar açana kadar çalışmaz."),
            Ui.lp(this, 2f)
        )

        // Hakkında (en üstte)
        val about = Ui.card(this, root, 12f)
        about.addView(Ui.row(this, "Hakkında", "Sürüm ${BuildConfig.VERSION_NAME} · yapımcı ve proje", null) {
            startActivity(Intent(this, AboutActivity::class.java))
        })

        // Durum şeridi
        banner = Ui.text(this, "", 14f, bold = true)
        banner.setPadding(dpi(16f), dpi(14f), dpi(16f), dpi(14f))
        root.addView(banner, Ui.lp(this, 14f))

        // ---- Güncelleme ----
        val upd = Ui.card(this, root, 12f)
        updTitle = Ui.text(this, "Güncelleme", 16f, bold = true)
        updInfo = Ui.soft(this, "Sürüm ${BuildConfig.VERSION_NAME}")
        updProgress = LinearProgressIndicator(this)
        updProgress.max = 100
        updProgress.trackThickness = dpi(6f)
        updProgress.trackCornerRadius = dpi(3f)
        updProgress.setIndicatorColor(getColor(R.color.green_ok))
        updProgress.trackColor = getColor(R.color.surface_var)
        updProgress.visibility = View.GONE
        updBtn = Ui.filled(this, "Güncellemeyi denetle") { onUpdateButton() }
        upd.addView(updTitle)
        upd.addView(updInfo, Ui.lp(this, 2f))
        upd.addView(updProgress, Ui.lp(this, 12f))
        upd.addView(updBtn, Ui.lp(this, 14f))

        // Önizleme
        previewWrap = FrameLayout(this)
        buildPreview()
        root.addView(Ui.section(this, "ÖNİZLEME"), Ui.lp(this, 24f))
        root.addView(previewWrap, Ui.lp(this, 10f))

        // ---- Kilit ekranı ----
        root.addView(Ui.section(this, "KİLİT EKRANI"), Ui.lp(this, 24f))
        val lock = Ui.card(this, root, 8f)
        lock.addView(switchRow("Müzik çalınca paneli otomatik aç", Prefs.lockPanel(this)) { Prefs.setLockPanel(this, it) })
        lock.addView(switchRow("Sadece müzik çalarken göster", Prefs.onlyWhilePlaying(this)) { Prefs.setOnlyWhilePlaying(this, it) })
        lock.addView(Ui.text(this, "Panel stili", 15f, bold = true), Ui.lp(this, 14f))
        val styleGroup = RadioGroup(this)
        styleGroup.orientation = RadioGroup.VERTICAL
        val styleNames = listOf("İki kartlı (kapak ve kontroller ayrı)", "Tam ekran kapak")
        val styleRadios = ArrayList<RadioButton>()
        for (n in styleNames) {
            val rb = MaterialRadioButton(this)
            rb.id = View.generateViewId()
            rb.text = n
            rb.setTextColor(getColor(R.color.ink))
            rb.textSize = 15f
            styleGroup.addView(rb)
            styleRadios.add(rb)
        }
        styleGroup.check(styleRadios[Prefs.panelStyle(this).coerceIn(0, 1)].id)
        styleGroup.setOnCheckedChangeListener { _, id ->
            val idx = styleRadios.indexOfFirst { it.id == id }
            if (idx >= 0) {
                Prefs.setPanelStyle(this, idx)
                buildPreview()
            }
        }
        lock.addView(styleGroup, Ui.lp(this, 2f))

        // ---- Saat ----
        root.addView(Ui.section(this, "SAAT"), Ui.lp(this, 24f))
        val clock = Ui.card(this, root, 8f)

        previewTime = TextClock(this)
        previewTime.setTextColor(Color.WHITE)
        previewTime.includeFontPadding = false
        previewTime.letterSpacing = -0.02f
        previewDate = TextClock(this)
        previewDate.format24Hour = "EEEE, d MMMM"
        previewDate.format12Hour = "EEEE, d MMMM"
        previewDate.textSize = 16f
        previewDate.letterSpacing = 0.06f
        val clockBox = LinearLayout(this)
        clockBox.orientation = LinearLayout.VERTICAL
        clockBox.gravity = Gravity.CENTER
        clockBox.addView(
            previewTime,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        )
        clockBox.addView(
            previewDate,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        )
        val clockBg = GradientDrawable()
        clockBg.cornerRadius = dpf(16f)
        clockBg.setColor(Color.parseColor("#22301B"))
        clockBox.background = clockBg
        clockBox.setPadding(dpi(12f), dpi(18f), dpi(12f), dpi(18f))
        clock.addView(clockBox, Ui.lp(this))

        clock.addView(Ui.text(this, "Yazı tipi", 15f, bold = true), Ui.lp(this, 16f))
        val fontGroup = RadioGroup(this)
        fontGroup.orientation = RadioGroup.VERTICAL
        val radios = ArrayList<RadioButton>()
        for (idx in ClockStyle.FONT_NAMES.indices) {
            val r = MaterialRadioButton(this)
            r.id = View.generateViewId()
            r.text = ClockStyle.FONT_NAMES[idx] + "   ·   12:45"
            r.setTextColor(getColor(R.color.ink))
            r.textSize = 17f
            r.typeface = ClockStyle.dateFont(this, idx)
            fontGroup.addView(r)
            radios.add(r)
        }
        fontGroup.check(radios[Prefs.clockFont(this).coerceIn(0, radios.size - 1)].id)
        fontGroup.setOnCheckedChangeListener { _, id ->
            val idx = radios.indexOfFirst { it.id == id }
            if (idx >= 0) {
                Prefs.setClockFont(this, idx)
                applyClockPreview()
            }
        }
        clock.addView(fontGroup, Ui.lp(this, 4f))

        sizeLabel = Ui.text(this, "", 15f, bold = true)
        clock.addView(sizeLabel, Ui.lp(this, 14f))
        val slider = Slider(this)
        slider.valueFrom = 70f
        slider.valueTo = 130f
        slider.stepSize = 1f
        slider.value = Prefs.clockSize(this).coerceIn(70, 130).toFloat()
        slider.addOnChangeListener { _, v, fromUser ->
            if (fromUser) {
                Prefs.setClockSize(this, v.toInt())
                applyClockPreview()
            }
        }
        clock.addView(slider, Ui.lp(this, 2f))

        clock.addView(switchRow("Tarihi göster", Prefs.showDate(this)) {
            Prefs.setShowDate(this, it)
            applyClockPreview()
        })
        clock.addView(switchRow("24 saatlik gösterim", Prefs.clock24(this)) {
            Prefs.setClock24(this, it)
            applyClockPreview()
        })

        // ---- Widget ----
        root.addView(Ui.section(this, "WİDGET"), Ui.lp(this, 24f))
        val widget = Ui.card(this, root, 8f)
        widget.addView(Ui.text(this, "Ana ekran widget'ı", 16f, bold = true))
        widget.addView(
            Ui.soft(
                this,
                "Ana ekranda boş bir yere uzun bas, Widget'lar'dan Medya Paneli'ni seç. " +
                    "Tek satırlık ince widget: kapak, şarkı, sanatçı, süre çubuğu ve önceki / oynat-durdur / sonraki. " +
                    "Widget yana doğru genişletilince karıştır ve tekrar düğmeleri de görünür. " +
                    "Dokununca çalan müzik uygulaması açılır."
            ),
            Ui.lp(this, 4f)
        )

        // ---- Kapak önbelleği ----
        root.addView(Ui.section(this, "KAPAK ÖNBELLEĞİ"), Ui.lp(this, 24f))
        val covers = Ui.card(this, root, 8f)
        coverInfo = Ui.soft(this, "")
        covers.addView(
            Ui.soft(
                this,
                "Çalan ve sıradaki şarkıların kapakları cihaza kaydedilir; internet yokken de görünür."
            )
        )
        covers.addView(coverInfo, Ui.lp(this, 6f))
        covers.addView(Ui.filled(this, "Kapakları düzenle") {
            startActivity(Intent(this, CoversActivity::class.java))
        }, Ui.lp(this, 12f))
        covers.addView(Ui.outlined(this, "Önbelleği temizle") {
            android.app.AlertDialog.Builder(this)
                .setTitle("Önbellek temizlensin mi?")
                .setMessage("Kaydedilen tüm kapaklar, elle değiştirdiklerin de dahil silinir.")
                .setPositiveButton("Temizle") { _, _ ->
                    CoverCache.clearAll()
                    MediaListenerService.instance?.reload()
                    refreshCoverInfo()
                }
                .setNegativeButton("Vazgeç", null)
                .show()
        }, Ui.lp(this, 8f))
        refreshCoverInfo()

        // ---- Kurulum ----
        root.addView(Ui.section(this, "KURULUM"), Ui.lp(this, 26f))
        val setup = Ui.card(this, root, 8f)
        notifStatus = TextView(this)
        overlayStatus = TextView(this)
        batteryStatus = TextView(this)
        setup.addView(
            Ui.row(this, "Bildirim erişimi", "Şarkı, kapak ve süreyi okumak için gerekli", notifStatus) {
                Perms.openNotificationAccess(this)
            }
        )
        setup.addView(Ui.divider(this))
        setup.addView(
            Ui.row(this, "Diğer uygulamaların üstünde göster", "Panelin kilit ekranında kendiliğinden açılması için", overlayStatus) {
                Perms.openOverlay(this)
            }
        )
        setup.addView(Ui.divider(this))
        setup.addView(
            Ui.row(this, "Pil kısıtlaması yok", "Telefon uygulamayı arka planda kapatmasın. Huawei: Ayarlar > Pil > Uygulama başlatma > Medya Paneli > Otomatik yönet kapalı; Otomatik başlat, İkincil başlat, Arka planda çalış açık", batteryStatus) {
                Perms.openBattery(this)
            }
        )
        setup.addView(Ui.divider(this))
        setup.addView(
            Ui.row(this, "Kurulum sihirbazı", "İzinleri adım adım yeniden gözden geçir", null) {
                startActivity(Intent(this, SetupActivity::class.java))
            }
        )

        val scroll = ScrollView(this)
        scroll.setBackgroundColor(getColor(R.color.bg))
        scroll.addView(root)
        setContentView(scroll)

        applyClockPreview()

        // her açılışta güncelleme denetimi ve profil/depo adresi yoklaması
        checkUpdate(manual = false)
        Net.async({ Profile.refresh(applicationContext) }) { }
    }

    /** Seçili panel stiline göre önizlemeyi yeniden kurar. */
    private fun buildPreview() {
        previewWrap.removeAllViews()
        val w = minOf(resources.displayMetrics.widthPixels - dpi(36f), dpi(380f))
        val p: MediaPanel
        if (Prefs.panelStyle(this) == 1) {
            val fp = FullPanelView(this)
            fp.setPreview(true)
            previewWrap.addView(fp, FrameLayout.LayoutParams(w, dpi(500f), Gravity.CENTER_HORIZONTAL))
            p = fp
        } else {
            val pv = PanelView(this)
            pv.maxCoverDp = 230f
            previewWrap.addView(pv, FrameLayout.LayoutParams(w, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER_HORIZONTAL))
            p = pv
        }
        p.onPalette = { a ->
            previewAccent = a
            applyClockPreview()
        }
        panel = p
        p.render()
    }

    private fun switchRow(label: String, checked: Boolean, onChange: (Boolean) -> Unit): MaterialSwitch {
        val s = MaterialSwitch(this)
        s.text = label
        s.setTextColor(getColor(R.color.ink))
        s.textSize = 15f
        s.isChecked = checked
        s.setOnCheckedChangeListener { _, v -> onChange(v) }
        s.layoutParams = Ui.lp(this, 6f)
        return s
    }

    private fun applyClockPreview() {
        if (!::previewTime.isInitialized || !::previewDate.isInitialized || !::sizeLabel.isInitialized) return
        ClockStyle.apply(this, previewTime, previewDate, 52f, previewAccent)
        sizeLabel.text = "Saat boyutu: %" + Prefs.clockSize(this)
    }

    // ---- güncelleme ----

    private fun onUpdateButton() {
        if (busy) return
        val r = pendingRelease
        if (r == null) checkUpdate(manual = true) else downloadAndInstall(r)
    }

    private fun checkUpdate(manual: Boolean) {
        if (busy) return
        busy = true
        if (manual) {
            updInfo.text = "Denetleniyor…"
            updBtn.isEnabled = false
        }
        Net.async({ Updater.check() }) { res ->
            busy = false
            updBtn.isEnabled = true
            Prefs.setLastUpdateCheck(this, System.currentTimeMillis())
            res.onSuccess { r ->
                pendingRelease = r
                if (r != null) {
                    updTitle.text = "Yeni sürüm var"
                    updInfo.text = "${r.name} hazır (${"%.1f".format(r.size / 1048576.0)} MB). Ayarların ve izinlerin korunur."
                    updBtn.text = "İndir ve kur"
                } else {
                    updTitle.text = "Güncelleme"
                    updInfo.text = "Sürüm ${BuildConfig.VERSION_NAME}" + if (manual) " · en güncel sürümdesin" else ""
                    updBtn.text = "Güncellemeyi denetle"
                }
            }
            res.onFailure {
                if (manual) updInfo.text = "Denetlenemedi. İnternet bağlantını kontrol et (depo herkese açık olmalı)."
                else updInfo.text = "Sürüm ${BuildConfig.VERSION_NAME}"
            }
        }
    }

    private fun downloadAndInstall(r: Updater.Release) {
        busy = true
        updBtn.isEnabled = false
        updProgress.visibility = View.VISIBLE
        updProgress.setProgressCompat(0, false)
        updInfo.text = "İndiriliyor…"
        Net.async({
            Updater.download(applicationContext, r) { p -> runOnUiThread { updProgress.setProgressCompat(p, true) } }
        }) { res ->
            busy = false
            updBtn.isEnabled = true
            updProgress.visibility = View.GONE
            res.onSuccess { apk ->
                updInfo.text = "İndirildi. Kurulum ekranı açılıyor…"
                tryInstall(apk)
            }
            res.onFailure { updInfo.text = "İndirilemedi: ${it.message ?: "bilinmeyen hata"}" }
        }
    }

    private fun tryInstall(apk: File) {
        if (Updater.canInstall(this)) {
            pendingApk = null
            Updater.install(this, apk)
        } else {
            pendingApk = apk
            Toast.makeText(this, "Önce bu uygulamaya kurulum izni ver, sonra geri dön", Toast.LENGTH_LONG).show()
            Updater.openInstallPermission(this)
        }
    }

    /** İzin durumları, başlık hapı ve uyarı şeridini günceller. */
    private fun refreshStatus() {
        val notifOn = Perms.notificationAccess(this)
        val overlayOn = Perms.overlay(this)
        val batteryOk = Perms.battery(this)

        Ui.setPill(notifStatus, notifOn)
        Ui.setPill(overlayStatus, overlayOn)
        Ui.setPill(batteryStatus, batteryOk, "Tamam", "Kısıtlı")

        val missing = ArrayList<String>()
        if (!notifOn) missing.add("bildirim erişimi")
        if (!overlayOn) missing.add("üstünde göster izni")
        val ok = missing.isEmpty()
        val enabled = Prefs.enabled(this)
        if (!enabled) {
            Ui.setPill(runPill, false, "", "Kapalı")
        } else {
            Ui.setPill(runPill, ok, "Çalışıyor", "Kurulum eksik")
        }
        if (ok || !enabled) {
            banner.visibility = View.GONE
        } else {
            banner.visibility = View.VISIBLE
            banner.text = "Eksik izin: " + missing.joinToString(", ") + ". Aşağıdaki Kurulum bölümünden verilebilir."
            val tint = getColor(R.color.amber)
            banner.setTextColor(tint)
            val bg = GradientDrawable()
            bg.cornerRadius = dpf(18f)
            bg.setColor(com.glasspanel.media.withAlpha(tint, 30))
            bg.setStroke(dpi(1f), com.glasspanel.media.withAlpha(tint, 90))
            banner.background = bg
        }
    }

    private fun refreshCoverInfo() {
        val mb = CoverCache.sizeBytes() / 1024f / 1024f
        coverInfo.text = "${CoverCache.count()} kapak · " + String.format(java.util.Locale.US, "%.1f", mb) + " MB"
    }

    override fun onResume() {
        super.onResume()
        refreshStatus()
        refreshCoverInfo()

        if (Perms.notificationAccess(this) && Prefs.enabled(this)) {
            // dinleyiciyi ve arka plan servisini canlandır
            KeepAliveService.start(this)
            KeepAliveService.rebind(this)
        }
        panel.render()

        // kurulum izni verilip dönüldüyse indirilmiş APK'yı kur
        val apk = pendingApk
        if (apk != null && Updater.canInstall(this)) {
            pendingApk = null
            Updater.install(this, apk)
        }
    }
}
