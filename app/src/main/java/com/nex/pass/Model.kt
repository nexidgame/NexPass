package com.nex.pass

import java.io.ByteArrayOutputStream

const val TICKS_EPOCH = 621355968000000000L

/** Waktu disimpan sebagai .NET ticks (UTC) agar kompatibel dengan versi Windows. */
fun nowTicks(): Long = System.currentTimeMillis() * 10000L + TICKS_EPOCH
fun ticksToMs(t: Long): Long = (t - TICKS_EPOCH) / 10000L

class Account(var user: String = "", var pass: String = "", var modified: Long = 0L)

class Entry(
    var id: ByteArray = Crypto.random(16),
    var site: String = "",
    var url: String = "",
    var note: String = "",
    var fav: Boolean = false,
    var created: Long = 0L,
    var modified: Long = 0L,
    val accounts: MutableList<Account> = mutableListOf()
) {
    val firstUser: String get() = if (accounts.isNotEmpty()) accounts[0].user else ""
    val shortId: String get() = id.take(4).joinToString("") { "%02x".format(it) }
}

object Serial {
    private fun ByteArrayOutputStream.i32(v: Int) {
        for (k in 0..3) write((v ushr (8 * k)) and 0xFF)
    }

    private fun ByteArrayOutputStream.i64(v: Long) {
        for (k in 0..7) write(((v ushr (8 * k)) and 0xFF).toInt())
    }

    // .NET BinaryWriter.Write(string): panjang 7-bit + UTF-8
    private fun ByteArrayOutputStream.str(s: String) {
        val b = s.toByteArray(Charsets.UTF_8)
        var n = b.size
        while (n >= 0x80) {
            write((n and 0x7F) or 0x80)
            n = n ushr 7
        }
        write(n)
        write(b)
    }

    fun write(list: List<Entry>): ByteArray {
        val o = ByteArrayOutputStream()
        o.i32(1)
        o.i32(list.size)
        for (e in list) {
            o.write(e.id)
            o.str(e.site)
            o.str(e.url)
            o.str(e.note)
            o.write(if (e.fav) 1 else 0)
            o.i64(e.created)
            o.i64(e.modified)
            o.i32(e.accounts.size)
            for (a in e.accounts) {
                o.str(a.user)
                o.str(a.pass)
                o.i64(a.modified)
            }
        }
        return o.toByteArray()
    }

    private class Rd(val b: ByteArray) {
        var p = 0
        fun need(n: Int) {
            if (n < 0 || p + n > b.size) throw IllegalArgumentException("data terpotong")
        }

        fun u8(): Int {
            need(1)
            return b[p++].toInt() and 0xFF
        }

        fun i32(): Int {
            need(4)
            val v = Crypto.readLe32(b, p)
            p += 4
            return v
        }

        fun i64(): Long {
            need(8)
            var v = 0L
            for (k in 0..7) v = v or ((b[p + k].toLong() and 0xFF) shl (8 * k))
            p += 8
            return v
        }

        fun bytes(n: Int): ByteArray {
            need(n)
            val r = b.copyOfRange(p, p + n)
            p += n
            return r
        }

        fun str(): String {
            var n = 0
            var shift = 0
            while (true) {
                val c = u8()
                n = n or ((c and 0x7F) shl shift)
                if (c and 0x80 == 0) break
                shift += 7
                if (shift > 28) throw IllegalArgumentException("panjang string tidak valid")
            }
            return String(bytes(n), Charsets.UTF_8)
        }
    }

    fun read(data: ByteArray): MutableList<Entry> {
        val r = Rd(data)
        val ver = r.i32()
        if (ver != 1) throw IllegalArgumentException("versi data tidak dikenal")
        val n = r.i32()
        if (n < 0 || n > 5_000_000) throw IllegalArgumentException("jumlah entri tidak valid")
        val res = mutableListOf<Entry>()
        for (i in 0 until n) {
            val e = Entry(id = r.bytes(16))
            e.site = r.str()
            e.url = r.str()
            e.note = r.str()
            e.fav = r.u8() != 0
            e.created = r.i64()
            e.modified = r.i64()
            val ac = r.i32()
            if (ac < 0 || ac > 100_000) throw IllegalArgumentException("jumlah akun tidak valid")
            for (k in 0 until ac) {
                val a = Account()
                a.user = r.str()
                a.pass = r.str()
                a.modified = r.i64()
                e.accounts.add(a)
            }
            if (e.accounts.isEmpty()) e.accounts.add(Account())
            res.add(e)
        }
        return res
    }
}
