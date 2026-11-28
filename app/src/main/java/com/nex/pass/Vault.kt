package com.nex.pass

import android.content.Context
import java.io.File

/** Brankas di penyimpanan privat aplikasi: filesDir/vault.ltpv (format sama dengan versi Windows). */
object Vault {
    private var keys: Keys? = null
    private var salt: ByteArray = ByteArray(16)
    private var iter: Int = Crypto.ITER
    private var lastBak = 0L

    val unlocked: Boolean get() = keys != null

    fun file(ctx: Context) = File(ctx.filesDir, "vault.ltpv")
    fun exists(ctx: Context) = file(ctx).exists()

    /** Berat (PBKDF2) — jalankan di thread latar. */
    fun create(ctx: Context, pass: String): MutableList<Entry> {
        salt = Crypto.random(16)
        iter = Crypto.ITER
        keys?.wipe()
        keys = Crypto.deriveKeys(pass, salt, iter)
        val e = mutableListOf<Entry>()
        save(ctx, e)
        return e
    }

    class Opened(val entries: MutableList<Entry>?, val error: String)

    /** Berat (PBKDF2) — jalankan di thread latar. */
    fun open(ctx: Context, pass: String): Opened {
        val f = try {
            file(ctx).readBytes()
        } catch (e: Exception) {
            return Opened(null, "Tidak bisa membaca brankas: " + e.message)
        }
        val h = Crypto.header(f) ?: return Opened(null, "File brankas rusak / format tidak dikenal.")
        val k = try {
            Crypto.deriveKeys(pass, h.salt, h.iter)
        } catch (e: Exception) {
            return Opened(null, "Sandi master salah (atau file rusak).")
        }
        val plain = Crypto.open(f, k)
        if (plain == null) {
            k.wipe()
            return Opened(null, "Sandi master salah (atau file rusak).")
        }
        val list = try {
            Serial.read(plain)
        } catch (e: Exception) {
            k.wipe()
            return Opened(null, "Data rusak: " + e.message)
        } finally {
            plain.fill(0)
        }
        keys?.wipe()
        keys = k
        salt = h.salt
        iter = h.iter
        return Opened(list, "")
    }

    fun save(ctx: Context, entries: List<Entry>) {
        val k = keys ?: throw IllegalStateException("Brankas terkunci")
        val plain = Serial.write(entries)
        val data = Crypto.seal(plain, salt, iter, k)
        plain.fill(0)
        val path = file(ctx)
        val tmp = File(path.path + ".tmp")
        if (path.exists() && System.currentTimeMillis() - lastBak > 5 * 60_000L) {
            try {
                path.copyTo(File(path.path + ".bak"), overwrite = true)
                lastBak = System.currentTimeMillis()
            } catch (e: Exception) {
            }
        }
        tmp.writeBytes(data)
        if (!tmp.renameTo(path)) {
            path.delete()
            if (!tmp.renameTo(path)) throw java.io.IOException("Gagal menulis brankas")
        }
    }

    fun verify(pass: String): Boolean {
        val k = keys ?: return false
        return try {
            val n = Crypto.deriveKeys(pass, salt, iter)
            val ok = java.security.MessageDigest.isEqual(n.enc, k.enc) && java.security.MessageDigest.isEqual(n.mac, k.mac)
            n.wipe()
            ok
        } catch (e: Exception) {
            false
        }
    }

    fun changePassword(ctx: Context, newPass: String, entries: List<Entry>) {
        salt = Crypto.random(16)
        iter = Crypto.ITER
        keys?.wipe()
        keys = Crypto.deriveKeys(newPass, salt, iter)
        save(ctx, entries)
    }

    fun lock() {
        keys?.wipe()
        keys = null
    }
}

object Prefs {
    private const val N = "nexpass_settings"
    var autoLockMin = 1       // 0 = segera saat keluar, -1 = tidak pernah
    var clipSec = 20
    var blockCapture = true
    var favTop = true
    var bioEnabled = false

    fun load(ctx: Context) {
        val p = ctx.getSharedPreferences(N, Context.MODE_PRIVATE)
        autoLockMin = p.getInt("autolock", 1)
        clipSec = p.getInt("clipsec", 20)
        blockCapture = p.getBoolean("block", true)
        favTop = p.getBoolean("favtop", true)
        bioEnabled = p.getBoolean("bio", false)
    }

    fun save(ctx: Context) {
        ctx.getSharedPreferences(N, Context.MODE_PRIVATE).edit()
            .putInt("autolock", autoLockMin).putInt("clipsec", clipSec)
            .putBoolean("block", blockCapture).putBoolean("favtop", favTop)
            .putBoolean("bio", bioEnabled).apply()
    }

    fun raw(ctx: Context) = ctx.getSharedPreferences(N, Context.MODE_PRIVATE)
}
