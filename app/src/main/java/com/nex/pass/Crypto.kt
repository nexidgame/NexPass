package com.nex.pass

import java.io.ByteArrayOutputStream
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

class Keys(val enc: ByteArray, val mac: ByteArray) {
    fun wipe() {
        enc.fill(0)
        mac.fill(0)
    }
}

/** Format identik dengan PassVault Portable (Windows): "LTPV" | ver(1) | iter | salt16 | iv16 | ctLen | ct | mac32 */
object Crypto {
    private const val MAGIC = "LTPV"
    const val ITER = 200_000
    private val rng = SecureRandom()

    fun random(n: Int): ByteArray = ByteArray(n).also { rng.nextBytes(it) }

    /** PBKDF2-HMAC-SHA256, 32 byte (sama dengan implementasi C#). */
    fun pbkdf2(password: String, salt: ByteArray, iter: Int): ByteArray {
        val pw = password.toByteArray(Charsets.UTF_8)
        require(pw.isNotEmpty()) { "Sandi kosong" }
        try {
            val mac = Mac.getInstance("HmacSHA256")
            mac.init(SecretKeySpec(pw, "HmacSHA256"))
            var u = mac.doFinal(salt + byteArrayOf(0, 0, 0, 1))
            val t = u.clone()
            for (i in 1 until iter) {
                u = mac.doFinal(u)
                for (k in 0 until 32) t[k] = (t[k].toInt() xor u[k].toInt()).toByte()
            }
            return t
        } finally {
            pw.fill(0)
        }
    }

    fun deriveKeys(password: String, salt: ByteArray, iter: Int): Keys {
        val master = pbkdf2(password, salt, iter)
        try {
            val mac = Mac.getInstance("HmacSHA256")
            mac.init(SecretKeySpec(master, "HmacSHA256"))
            val enc = mac.doFinal("PV-enc".toByteArray(Charsets.US_ASCII))
            val mk = mac.doFinal("PV-mac".toByteArray(Charsets.US_ASCII))
            return Keys(enc, mk)
        } finally {
            master.fill(0)
        }
    }

    private fun hmac(key: ByteArray, data: ByteArray, off: Int, len: Int): ByteArray {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(key, "HmacSHA256"))
        mac.update(data, off, len)
        return mac.doFinal()
    }

    private fun le32(o: ByteArrayOutputStream, v: Int) {
        for (k in 0..3) o.write((v ushr (8 * k)) and 0xFF)
    }

    fun seal(plain: ByteArray, salt: ByteArray, iter: Int, keys: Keys): ByteArray {
        val iv = random(16)
        val c = Cipher.getInstance("AES/CBC/PKCS5Padding")
        c.init(Cipher.ENCRYPT_MODE, SecretKeySpec(keys.enc, "AES"), IvParameterSpec(iv))
        val ct = c.doFinal(plain)
        val o = ByteArrayOutputStream()
        o.write(MAGIC.toByteArray(Charsets.US_ASCII))
        o.write(1)
        le32(o, iter)
        o.write(salt)
        o.write(iv)
        le32(o, ct.size)
        o.write(ct)
        val body = o.toByteArray()
        val mac = hmac(keys.mac, body, 0, body.size)
        return body + mac
    }

    class Header(val iter: Int, val salt: ByteArray)

    fun header(f: ByteArray?): Header? {
        if (f == null || f.size < 4 + 1 + 4 + 16 + 16 + 4 + 32) return null
        if (String(f, 0, 4, Charsets.US_ASCII) != MAGIC || f[4].toInt() != 1) return null
        val iter = readLe32(f, 5)
        if (iter < 1000 || iter > 50_000_000) return null
        return Header(iter, f.copyOfRange(9, 25))
    }

    fun readLe32(b: ByteArray, p: Int): Int =
        (b[p].toInt() and 0xFF) or ((b[p + 1].toInt() and 0xFF) shl 8) or
            ((b[p + 2].toInt() and 0xFF) shl 16) or ((b[p + 3].toInt() and 0xFF) shl 24)

    /** null jika MAC salah (sandi salah / file rusak) */
    fun open(f: ByteArray, keys: Keys): ByteArray? {
        val macPos = f.size - 32
        val mac = hmac(keys.mac, f, 0, macPos)
        if (!MessageDigest.isEqual(mac, f.copyOfRange(macPos, f.size))) return null
        val iv = f.copyOfRange(25, 41)
        val ctLen = readLe32(f, 41)
        if (ctLen <= 0 || 45 + ctLen > macPos) return null
        return try {
            val c = Cipher.getInstance("AES/CBC/PKCS5Padding")
            c.init(Cipher.DECRYPT_MODE, SecretKeySpec(keys.enc, "AES"), IvParameterSpec(iv))
            c.doFinal(f, 45, ctLen)
        } catch (e: Exception) {
            null
        }
    }
}
