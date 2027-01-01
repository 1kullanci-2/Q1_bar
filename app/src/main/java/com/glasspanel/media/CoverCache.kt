package com.glasspanel.media

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadata
import android.media.session.MediaSession
import android.net.Uri
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.Executors

/**
 * Kapak önbelleği (her müzik uygulaması için genel).
 *
 * - Çalan şarkının ve sıradaki tüm şarkıların kapakları diske kaydedilir; internet yokken de görünür.
 * - Bir kapak kaydedildikten sonra uygulamanın verdiği resim onu ezmez (önce önbellek).
 * - Uygulamanın "kapak yok" diye verdiği ortak yer tutucu resimler tanınır ve kaydedilmez:
 *   aynı görüntü birbirinden farklı üç sanatçıda çıkarsa yer tutucu sayılır.
 * - Anahtar bağlama göre ayrılır: aynı şarkının albümdeki ve tek başınaki (veya çalma listesindeki)
 *   kapağı ayrı kaydedilebilir. Bağlam = sıra başlığı (queueTitle).
 * - Kullanıcı bir kapağı elle değiştirebilir; elle değiştirilenler hiçbir zaman ezilmez/silinmez.
 */
object CoverCache {
    private const val MAX_ENTRIES = 500
    private const val MAX_SIDE = 640
    private const val BAD_AFTER = 3

    class Entry(
        val id: String,
        val pkg: String,
        val title: String,
        val sub: String,
        val ctx: String,
        var custom: Boolean,
        var fp: String,
        var ts: Long
    )

    private val io = Executors.newSingleThreadExecutor()
    private val entries = LinkedHashMap<String, Entry>()
    private val alias = HashMap<String, String>()
    private val fpSubs = HashMap<String, MutableSet<String>>()
    private val badFp = HashSet<String>()
    private val mem = object : LinkedHashMap<String, Bitmap>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Bitmap>?) = size > 48
    }
    private val busy = HashSet<String>()
    private var dir: File? = null
    private var appCtx: Context? = null

    @Synchronized
    fun init(ctx: Context) {
        if (dir != null) return
        appCtx = ctx.applicationContext
        val d = File(ctx.applicationContext.filesDir, "covers")
        d.mkdirs()
        dir = d
        loadIndex()
    }

    // ---- anahtarlar ----

    private fun n(s: String?) = s?.trim()?.lowercase().orEmpty()
    private fun md5(s: String) = MessageDigest.getInstance("MD5").digest(s.toByteArray()).joinToString("") { "%02x".format(it) }
    private fun tKey(pkg: String, title: String?, sub: String?, ctx: String?) = md5("$pkg#t:${n(title)}|${n(sub)}|${n(ctx)}")
    private fun iKey(pkg: String, id: String?, ctx: String?) = md5("$pkg#i:${id?.trim()}|${n(ctx)}")

    /** Arama sırası: önce bağlamlı anahtarlar, sonra bağlamsız. */
    private fun candidates(pkg: String, id: String?, title: String?, sub: String?, ctx: String?): List<String> {
        val out = ArrayList<String>()
        if (n(ctx).isNotEmpty()) {
            if (n(title).isNotEmpty()) out.add(tKey(pkg, title, sub, ctx))
            if (!id.isNullOrBlank()) out.add(iKey(pkg, id, ctx))
        }
        if (n(title).isNotEmpty()) out.add(tKey(pkg, title, sub, ""))
        if (!id.isNullOrBlank()) out.add(iKey(pkg, id, ""))
        return out
    }

    private fun file(id: String) = dir?.let { File(it, "$id.jpg") }

    @Synchronized
    private fun resolve(pkg: String, id: String?, title: String?, sub: String?, ctx: String?): Entry? {
        for (k in candidates(pkg, id, title, sub, ctx)) {
            val eid = alias[k] ?: continue
            val e = entries[eid] ?: continue
            return e
        }
        // son çare: aynı şarkının başka bağlamdaki kaydı
        if (n(title).isNotEmpty()) {
            var best: Entry? = null
            for (e in entries.values) {
                if (e.pkg == pkg && n(e.title) == n(title) && n(e.sub) == n(sub)) {
                    if (best == null || e.ts > best.ts) best = e
                }
            }
            return best
        }
        return null
    }

    // ---- okuma ----

    @Synchronized
    private fun decode(e: Entry, maxSide: Int): Bitmap? {
        val ck = e.id + "@" + maxSide
        mem[ck]?.let { return it }
        val f = file(e.id) ?: return null
        if (!f.exists()) return null
        val bmp = try {
            val bo = BitmapFactory.Options()
            bo.inJustDecodeBounds = true
            BitmapFactory.decodeFile(f.path, bo)
            var s = 1
            while (maxOf(bo.outWidth, bo.outHeight) / (s * 2) >= maxSide) s *= 2
            val o = BitmapFactory.Options()
            o.inSampleSize = s
            BitmapFactory.decodeFile(f.path, o)
        } catch (_: Throwable) {
            null
        }
        if (bmp != null) mem[ck] = bmp
        return bmp
    }

    fun get(pkg: String, id: String?, title: String?, sub: String?, ctx: String?, maxSide: Int = MAX_SIDE): Bitmap? {
        val e = resolve(pkg, id, title, sub, ctx) ?: return null
        return decode(e, maxSide)
    }

    fun getForMetadata(pkg: String, md: MediaMetadata, ctx: String?): Bitmap? =
        get(pkg, md.getString(MediaMetadata.METADATA_KEY_MEDIA_ID), titleOf(md), subOf(md), ctx)

    fun getForItem(pkg: String, ctx: String?, item: MediaSession.QueueItem): Bitmap? {
        val d = item.description
        val c = get(pkg, d.mediaId, d.title?.toString(), d.subtitle?.toString(), ctx, 360)
        if (c != null) return c
        val live = d.iconBitmap
        return if (live != null && !isPlaceholder(live)) live else null
    }

    private fun titleOf(md: MediaMetadata) =
        md.getString(MediaMetadata.METADATA_KEY_TITLE) ?: md.getString(MediaMetadata.METADATA_KEY_DISPLAY_TITLE)

    private fun subOf(md: MediaMetadata) =
        md.getString(MediaMetadata.METADATA_KEY_ARTIST) ?: md.getString(MediaMetadata.METADATA_KEY_DISPLAY_SUBTITLE)

    // ---- yer tutucu tanıma ----

    /** 8x8 küçültülmüş görüntünün parmak izi. */
    private fun fingerprint(b: Bitmap): String {
        val s = Bitmap.createScaledBitmap(b, 8, 8, true)
        val sb = StringBuilder()
        for (y in 0 until 8) for (x in 0 until 8) {
            val p = s.getPixel(x, y)
            sb.append(((p shr 16) and 0xFF) shr 5).append(((p shr 8) and 0xFF) shr 5).append((p and 0xFF) shr 5)
        }
        if (s !== b) s.recycle()
        return md5(sb.toString())
    }

    /** Bu resim daha önce yer tutucu olarak tanındı mı? */
    fun isPlaceholder(b: Bitmap): Boolean {
        return try {
            val fp = fingerprint(b)
            synchronized(this) { badFp.contains(fp) }
        } catch (_: Throwable) {
            false
        }
    }

    // ---- kaydetme ----

    private fun scaled(b: Bitmap): Bitmap {
        val m = maxOf(b.width, b.height)
        if (m <= MAX_SIDE) return b
        val f = MAX_SIDE.toFloat() / m
        return Bitmap.createScaledBitmap(b, (b.width * f).toInt().coerceAtLeast(1), (b.height * f).toInt().coerceAtLeast(1), true)
    }

    private fun jpeg(b: Bitmap): ByteArray {
        val bo = ByteArrayOutputStream()
        b.compress(Bitmap.CompressFormat.JPEG, 88, bo)
        return bo.toByteArray()
    }

    fun saveForMetadata(pkg: String, md: MediaMetadata, ctx: String?, bmp: Bitmap) {
        val id = md.getString(MediaMetadata.METADATA_KEY_MEDIA_ID)
        val t = titleOf(md)
        val s = subOf(md)
        io.execute { save(pkg, id, t, s, ctx, bmp) }
    }

    @Synchronized
    private fun save(pkg: String, mediaId: String?, title: String?, sub: String?, ctx: String?, bmp: Bitmap) {
        if (dir == null) return
        val tk = n(title)
        if (tk.isEmpty() && mediaId.isNullOrBlank()) return
        val fp = try {
            fingerprint(bmp)
        } catch (_: Throwable) {
            return
        }
        if (badFp.contains(fp)) return
        if (tk.isNotEmpty()) {
            val subs = fpSubs.getOrPut(fp) { HashSet() }
            subs.add(n(sub))
            if (subs.size >= BAD_AFTER) {
                markBad(fp)
                return
            }
        }
        val c = n(ctx)
        val primary = if (tk.isNotEmpty()) tKey(pkg, title, sub, c) else iKey(pkg, mediaId, c)
        val existing = alias[primary]?.let { entries[it] }
        if (existing != null) {
            // önce önbellek: kayıtlı kapak ezilmez
            existing.ts = System.currentTimeMillis()
            if (!mediaId.isNullOrBlank() && tk.isNotEmpty()) alias.putIfAbsent(iKey(pkg, mediaId, c), existing.id)
            return
        }
        val e = Entry(primary, pkg, title?.trim().orEmpty(), sub?.trim().orEmpty(), c, false, fp, System.currentTimeMillis())
        try {
            file(e.id)?.writeBytes(jpeg(scaled(bmp)))
        } catch (_: Exception) {
            return
        }
        entries[e.id] = e
        alias[primary] = e.id
        if (!mediaId.isNullOrBlank() && tk.isNotEmpty()) alias.putIfAbsent(iKey(pkg, mediaId, c), e.id)
        trim()
        saveIndex()
    }

    @Synchronized
    private fun markBad(fp: String) {
        badFp.add(fp)
        val del = entries.values.filter { !it.custom && it.fp == fp }
        for (e in del) removeEntry(e.id)
        saveIndex()
    }

    private fun trim() {
        if (entries.size <= MAX_ENTRIES) return
        val old = entries.values.filter { !it.custom }.sortedBy { it.ts }.take(entries.size - MAX_ENTRIES)
        for (e in old) removeEntry(e.id)
    }

    private fun removeEntry(id: String) {
        entries.remove(id)
        alias.values.removeAll { it == id }
        file(id)?.delete()
        mem.keys.removeAll { it.startsWith("$id@") }
    }

    // ---- sıra ön yüklemesi ----

    /** Sıradaki tüm şarkıların kapaklarını arka planda diske indirir/kaydeder. */
    fun prefetch(pkg: String, ctx: String?, queue: List<MediaSession.QueueItem>) {
        val app = appCtx ?: return
        for (item in queue) {
            val d = item.description
            val title = d.title?.toString()
            val sub = d.subtitle?.toString()
            if (resolve(pkg, d.mediaId, title, sub, ctx)?.let { n(it.ctx) == n(ctx) || it.custom } == true) continue
            val key = candidates(pkg, d.mediaId, title, sub, ctx).firstOrNull() ?: continue
            val bmpNow = d.iconBitmap
            val uri = d.iconUri
            synchronized(busy) {
                if (!busy.add(key)) return@synchronized
                io.execute {
                    try {
                        val b = bmpNow ?: if (uri != null) load(app, uri) else null
                        if (b != null) save(pkg, d.mediaId, title, sub, ctx, b)
                    } catch (_: Throwable) {
                    } finally {
                        synchronized(busy) { busy.remove(key) }
                    }
                }
            }
        }
    }

    private fun load(ctx: Context, uri: Uri): Bitmap? {
        return when (uri.scheme) {
            "content", "file" -> ctx.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it) }
            "http", "https" -> Net.getBitmap(uri.toString())
            else -> null
        }
    }

    // ---- uygulama içi yönetim ----

    @Synchronized
    fun list(): List<Entry> = entries.values.sortedByDescending { it.ts }

    @Synchronized
    fun count() = entries.size

    @Synchronized
    fun sizeBytes(): Long = dir?.listFiles()?.sumOf { it.length() } ?: 0L

    fun thumb(id: String, maxSide: Int = 160): Bitmap? {
        val e = synchronized(this) { entries[id] } ?: return null
        return decode(e, maxSide)
    }

    /** Kullanıcı seçtiği resmi bu kaydın kapağı yapar; bir daha ezilmez. */
    @Synchronized
    fun setCustom(id: String, bmp: Bitmap): Boolean {
        val e = entries[id] ?: return false
        return try {
            file(id)?.writeBytes(jpeg(scaled(bmp)))
            e.custom = true
            e.ts = System.currentTimeMillis()
            mem.keys.removeAll { it.startsWith("$id@") }
            saveIndex()
            true
        } catch (_: Exception) {
            false
        }
    }

    @Synchronized
    fun reset(id: String) {
        removeEntry(id)
        saveIndex()
    }

    @Synchronized
    fun clearAll() {
        dir?.listFiles()?.forEach { if (it.name.endsWith(".jpg")) it.delete() }
        entries.clear()
        alias.clear()
        fpSubs.clear()
        mem.clear()
        saveIndex()
    }

    // ---- dizin dosyası ----

    private fun indexFile() = dir?.let { File(it, "index.json") }

    private fun saveIndex() {
        try {
            val o = JSONObject()
            val arr = JSONArray()
            for (e in entries.values) {
                arr.put(
                    JSONObject().put("id", e.id).put("pkg", e.pkg).put("title", e.title).put("sub", e.sub)
                        .put("ctx", e.ctx).put("custom", e.custom).put("fp", e.fp).put("ts", e.ts)
                )
            }
            o.put("entries", arr)
            val al = JSONObject()
            for ((k, v) in alias) al.put(k, v)
            o.put("alias", al)
            val fs = JSONObject()
            for ((k, v) in fpSubs) fs.put(k, JSONArray(v.toList()))
            o.put("fpSubs", fs)
            o.put("bad", JSONArray(badFp.toList()))
            indexFile()?.writeText(o.toString())
        } catch (_: Exception) {
        }
    }

    private fun loadIndex() {
        try {
            val f = indexFile() ?: return
            if (!f.exists()) return
            val o = JSONObject(f.readText())
            val arr = o.optJSONArray("entries") ?: JSONArray()
            for (i in 0 until arr.length()) {
                val j = arr.getJSONObject(i)
                val e = Entry(
                    j.getString("id"), j.getString("pkg"), j.optString("title"), j.optString("sub"),
                    j.optString("ctx"), j.optBoolean("custom"), j.optString("fp"), j.optLong("ts")
                )
                if (file(e.id)?.exists() == true) entries[e.id] = e
            }
            val al = o.optJSONObject("alias")
            if (al != null) {
                for (k in al.keys()) {
                    val v = al.getString(k)
                    if (entries.containsKey(v)) alias[k] = v
                }
            }
            val fs = o.optJSONObject("fpSubs")
            if (fs != null) {
                for (k in fs.keys()) {
                    val a = fs.getJSONArray(k)
                    val set = HashSet<String>()
                    for (i in 0 until a.length()) set.add(a.getString(i))
                    fpSubs[k] = set
                }
            }
            val bad = o.optJSONArray("bad")
            if (bad != null) for (i in 0 until bad.length()) badFp.add(bad.getString(i))
        } catch (_: Exception) {
        }
    }
}
