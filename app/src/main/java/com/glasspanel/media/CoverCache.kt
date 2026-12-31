package com.glasspanel.media

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadata
import android.media.session.MediaSession
import android.net.Uri
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.Executors

/**
 * Kapak önbelleği: çalan şarkının ve sıradaki tüm şarkıların kapakları diske kaydedilir,
 * böylece internet yokken de kapaklar görünür. Anahtar: uygulama + (mediaId veya başlık|sanatçı).
 */
object CoverCache {
    private const val MAX_FILES = 400
    private const val MAX_SIDE = 640

    private val io = Executors.newSingleThreadExecutor()
    private val mem = object : LinkedHashMap<String, Bitmap>(16, 0.75f, true) {
        override fun removeEldestEntry(e: MutableMap.MutableEntry<String, Bitmap>?) = size > 24
    }
    private val busy = HashSet<String>()
    private var dir: File? = null
    private var appCtx: Context? = null

    fun init(ctx: Context) {
        if (dir != null) return
        appCtx = ctx.applicationContext
        dir = File(ctx.applicationContext.filesDir, "covers").also { it.mkdirs() }
    }

    private fun hash(s: String): String {
        val d = MessageDigest.getInstance("MD5").digest(s.toByteArray())
        return d.joinToString("") { "%02x".format(it) }
    }

    private fun idKey(pkg: String, id: String?) = if (id.isNullOrBlank()) null else "$pkg#id:$id"
    private fun textKey(pkg: String, title: String?, sub: String?): String? {
        val t = title?.trim()?.lowercase().orEmpty()
        if (t.isEmpty()) return null
        return "$pkg#t:$t|${sub?.trim()?.lowercase().orEmpty()}"
    }

    private fun keysFor(pkg: String, id: String?, title: String?, sub: String?) =
        listOfNotNull(idKey(pkg, id), textKey(pkg, title, sub))

    private fun file(key: String) = dir?.let { File(it, hash(key) + ".jpg") }

    @Synchronized
    private fun readAny(keys: List<String>): Bitmap? {
        for (k in keys) {
            mem[k]?.let { return it }
            val f = file(k) ?: continue
            if (!f.exists()) continue
            val b = try {
                BitmapFactory.decodeFile(f.path)
            } catch (_: Throwable) {
                null
            }
            if (b != null) {
                mem[k] = b
                f.setLastModified(System.currentTimeMillis())
                return b
            }
        }
        return null
    }

    private fun scaled(b: Bitmap): Bitmap {
        val m = maxOf(b.width, b.height)
        if (m <= MAX_SIDE) return b
        val f = MAX_SIDE.toFloat() / m
        return Bitmap.createScaledBitmap(b, (b.width * f).toInt().coerceAtLeast(1), (b.height * f).toInt().coerceAtLeast(1), true)
    }

    @Synchronized
    private fun write(keys: List<String>, bmp: Bitmap) {
        val d = dir ?: return
        val s = scaled(bmp)
        var bytes: ByteArray? = null
        for (k in keys) {
            val f = file(k) ?: continue
            if (f.exists()) continue
            if (bytes == null) {
                val bo = java.io.ByteArrayOutputStream()
                s.compress(Bitmap.CompressFormat.JPEG, 88, bo)
                bytes = bo.toByteArray()
            }
            try {
                f.writeBytes(bytes)
            } catch (_: Exception) {
            }
            mem[k] = s
        }
        val all = d.listFiles() ?: return
        if (all.size > MAX_FILES) {
            all.sortedBy { it.lastModified() }.take(all.size - MAX_FILES).forEach { it.delete() }
        }
    }

    // ---- çalan şarkı ----

    fun keysForMetadata(pkg: String, md: MediaMetadata): List<String> = keysFor(
        pkg,
        md.getString(MediaMetadata.METADATA_KEY_MEDIA_ID),
        md.getString(MediaMetadata.METADATA_KEY_TITLE) ?: md.getString(MediaMetadata.METADATA_KEY_DISPLAY_TITLE),
        md.getString(MediaMetadata.METADATA_KEY_ARTIST) ?: md.getString(MediaMetadata.METADATA_KEY_DISPLAY_SUBTITLE)
    )

    fun getForMetadata(pkg: String, md: MediaMetadata): Bitmap? = readAny(keysForMetadata(pkg, md))

    fun saveForMetadata(pkg: String, md: MediaMetadata, bmp: Bitmap) {
        val keys = keysForMetadata(pkg, md)
        if (keys.isEmpty()) return
        val copy = bmp
        io.execute { write(keys, copy) }
    }

    // ---- sıra ----

    fun keysForItem(pkg: String, item: MediaSession.QueueItem): List<String> {
        val d = item.description
        return keysFor(pkg, d.mediaId, d.title?.toString(), d.subtitle?.toString())
    }

    /** Sıra satırı için kapak: önce uygulamanın verdiği bitmap, yoksa diskteki kopya. */
    fun getForItem(pkg: String, item: MediaSession.QueueItem): Bitmap? =
        item.description.iconBitmap ?: readAny(keysForItem(pkg, item))

    /** Sıradaki tüm şarkıların kapaklarını arka planda diske indirir/kaydeder. */
    fun prefetch(pkg: String, queue: List<MediaSession.QueueItem>) {
        val ctx = appCtx ?: return
        for (item in queue) {
            val keys = keysForItem(pkg, item)
            if (keys.isEmpty()) continue
            val main = keys.first()
            val f = file(main)
            if (f != null && f.exists() && keys.all { file(it)?.exists() == true }) continue
            val bmpNow = item.description.iconBitmap
            val uri = item.description.iconUri
            synchronized(busy) {
                if (!busy.add(main)) return@synchronized
                io.execute {
                    try {
                        val b = bmpNow ?: if (uri != null) load(ctx, uri) else null
                        if (b != null) write(keys, b)
                    } catch (_: Throwable) {
                    } finally {
                        synchronized(busy) { busy.remove(main) }
                    }
                }
            }
        }
    }

    private fun load(ctx: Context, uri: Uri): Bitmap? {
        val s = uri.scheme ?: return null
        return when (s) {
            "content", "file" -> ctx.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it) }
            "http", "https" -> Net.getBitmap(uri.toString())
            else -> null
        }
    }
}
