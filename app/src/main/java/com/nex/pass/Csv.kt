package com.nex.pass

import java.net.URI

object Csv {
    fun parse(text: String): List<Array<String>> {
        val rows = mutableListOf<Array<String>>()
        var row = mutableListOf<String>()
        val sb = StringBuilder()
        var q = false
        val n = text.length
        val nl = text.indexOf('\n')
        val first = if (nl > 0) text.substring(0, nl) else text
        val delim = if (first.count { it == ';' } > first.count { it == ',' }) ';' else ','
        var i = 0
        while (i < n) {
            val c = text[i]
            if (q) {
                if (c == '"') {
                    if (i + 1 < n && text[i + 1] == '"') {
                        sb.append('"')
                        i++
                    } else q = false
                } else sb.append(c)
            } else if (c == '"') q = true
            else if (c == delim) {
                row.add(sb.toString()); sb.setLength(0)
            } else if (c == '\r') {
            } else if (c == '\n') {
                row.add(sb.toString()); sb.setLength(0)
                if (!(row.size == 1 && row[0].isEmpty())) rows.add(row.toTypedArray())
                row = mutableListOf()
            } else sb.append(c)
            i++
        }
        if (sb.isNotEmpty() || row.isNotEmpty()) {
            row.add(sb.toString())
            rows.add(row.toTypedArray())
        }
        return rows
    }

    fun esc(s: String?): String {
        if (s == null) return ""
        if (s.any { it == ',' || it == '"' || it == '\n' || it == '\r' || it == ';' }) return "\"" + s.replace("\"", "\"\"") + "\""
        return s
    }

    private fun idx(h: List<String>, vararg names: String): Int {
        for (n in names) {
            val i = h.indexOf(n)
            if (i >= 0) return i
        }
        return -1
    }

    private fun get(r: Array<String>, i: Int): String = if (i >= 0 && i < r.size) r[i] else ""

    private fun hostOf(url: String): String {
        return try {
            val u = if (url.contains("://")) url else "https://$url"
            val h = URI(u).host ?: return url
            if (h.startsWith("www.")) h.substring(4) else h
        } catch (e: Exception) {
            url
        }
    }

    /** null jika kolom tidak dikenali */
    fun toEntries(rows: List<Array<String>>): MutableList<Entry>? {
        if (rows.size < 2) return mutableListOf()
        val h = rows[0].map { it.trim().lowercase().trimStart('\uFEFF') }
        val iSite = idx(h, "name", "title", "site", "account")
        val iUrl = idx(h, "url", "login_uri", "website", "hostname", "web site", "uri")
        val iUser = idx(h, "username", "login_username", "user", "login", "email", "user name")
        val iPass = idx(h, "password", "login_password", "pass")
        val iNote = idx(h, "note", "notes", "extra", "comments")
        val iFav = idx(h, "favorite", "fav")
        if (iPass < 0 && iUser < 0) return null
        val map = HashMap<String, Entry>()
        val res = mutableListOf<Entry>()
        val now = nowTicks()
        for (r in 1 until rows.size) {
            val row = rows[r]
            val url = get(row, iUrl).trim()
            var site = get(row, iSite).trim()
            if (site.isEmpty()) site = if (url.isNotEmpty()) hostOf(url) else "(tanpa nama)"
            val user = get(row, iUser).trim()
            val pass = get(row, iPass)
            if (user.isEmpty() && pass.isEmpty()) continue
            val key = site.lowercase() + "|" + url.lowercase()
            var e = map[key]
            if (e == null) {
                e = Entry()
                e.site = site
                e.url = url
                e.note = get(row, iNote)
                val fv = get(row, iFav).trim().lowercase()
                e.fav = fv == "1" || fv == "true" || fv == "yes" || fv == "ya"
                e.created = now
                e.modified = now
                map[key] = e
                res.add(e)
            }
            e.accounts.add(Account(user, pass, now))
        }
        return res
    }
}
