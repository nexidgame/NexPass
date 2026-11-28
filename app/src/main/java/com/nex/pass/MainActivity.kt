package com.nex.pass

import android.app.Activity
import android.app.Dialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.PersistableBundle
import android.os.SystemClock
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.WindowManager
import android.view.inputmethod.InputMethodManager
import android.widget.BaseAdapter
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.ProgressBar
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class MainActivity : Activity() {

    companion object {
        const val RC_IMPORT = 11
        const val RC_ADOPT = 12
        const val RC_EXPORT = 13
        const val MATCH = ViewGroup.LayoutParams.MATCH_PARENT
        const val WRAP = ViewGroup.LayoutParams.WRAP_CONTENT
    }

    private lateinit var pal: Pal
    private lateinit var frame: FrameLayout
    private val ui = Handler(Looper.getMainLooper())

    private var entries: MutableList<Entry>? = null
    private var shown: List<Entry> = emptyList()
    private var cur: Entry? = null
    private var curAcc: Account? = null
    private var curIsNew = false
    private var favOnly = false
    private var query = ""
    private var dirty = false
    private var loading = false
    private var creating = false
    private var screen = 0 // 0 kunci, 1 daftar, 2 edit

    private var insetTop = 0
    private var insetBottom = 0
    private val hooks = mutableListOf<(Int, Int) -> Unit>()
    private val dialogs = mutableListOf<Dialog>()

    private var lastInteract = 0L
    private var bgAt = 0L
    private var externalOp = false
    private var busyView: View? = null
    private var pendingExport: ByteArray? = null
    private var lastCopied = ""
    private var clipTask: Runnable? = null
    private var saveTask: Runnable? = null
    private var filterTask: Runnable? = null
    private var autoBioFirst = true

    // daftar
    private var adapter: EntryAdapter? = null
    private var listCount: TextView? = null
    private var listEmpty: TextView? = null
    private var headCount: TextView? = null
    private var tabAll: TextView? = null
    private var tabFav: TextView? = null

    // edit
    private var eTitle: TextView? = null
    private var eSite: EditText? = null
    private var eUrl: EditText? = null
    private var eUser: EditText? = null
    private var ePass: EditText? = null
    private var eNote: EditText? = null
    private var eStrBar: StrengthBar? = null
    private var eStrLbl: TextView? = null
    private var eChips: LinearLayout? = null
    private var eFav: ImageButton? = null
    private var eInfo: TextView? = null
    private var ePassVisible = false

    private val ticker = object : Runnable {
        override fun run() {
            checkIdle()
            ui.postDelayed(this, 5000)
        }
    }

    // ------------------------------------------------------------------ siklus hidup
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Prefs.load(this)
        Vault.lock()
        pal = Pal(isDark())
        window.setDecorFitsSystemWindows(false)
        window.isNavigationBarContrastEnforced = false
        applySecure()
        frame = FrameLayout(this)
        frame.setBackgroundColor(pal.bg)
        frame.importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS
        setContentView(frame)
        frame.setOnApplyWindowInsetsListener { _, ins ->
            val sb = ins.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
            val ime = ins.getInsets(WindowInsets.Type.ime())
            insetTop = sb.top
            insetBottom = maxOf(sb.bottom, ime.bottom)
            for (h in hooks.toList()) h(insetTop, insetBottom)
            WindowInsets.CONSUMED
        }
        creating = !Vault.exists(this)
        lastInteract = SystemClock.elapsedRealtime()
        showLock("", false)
        ui.postDelayed(ticker, 5000)
    }

    private fun isDark(): Boolean =
        (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        val d = isDark()
        if (d != pal.dark) {
            pal = Pal(d)
            frame.setBackgroundColor(pal.bg)
            when (screen) {
                1 -> showList()
                2 -> showEdit()
                else -> showLock("", false)
            }
        }
    }

    override fun onUserInteraction() {
        super.onUserInteraction()
        lastInteract = SystemClock.elapsedRealtime()
    }

    override fun onStop() {
        super.onStop()
        bgAt = SystemClock.elapsedRealtime()
        saveNow()
        if (entries != null && !externalOp && Prefs.autoLockMin == 0) lockVault("Dikunci (aplikasi ditutup)", false)
    }

    override fun onStart() {
        super.onStart()
        val ext = externalOp
        externalOp = false
        if (entries != null && !ext && Prefs.autoLockMin > 0 &&
            SystemClock.elapsedRealtime() - bgAt >= Prefs.autoLockMin * 60_000L
        ) lockVault("Dikunci otomatis (tidak aktif)", false)
    }

    override fun onDestroy() {
        ui.removeCallbacks(ticker)
        saveNow()
        clearClip()
        Vault.lock()
        for (d in dialogs.toList()) d.dismiss()
        super.onDestroy()
    }

    private fun checkIdle() {
        if (entries != null && Prefs.autoLockMin > 0 &&
            SystemClock.elapsedRealtime() - lastInteract >= Prefs.autoLockMin * 60_000L
        ) lockVault("Dikunci otomatis (tidak aktif)", false)
    }

    @Suppress("DEPRECATION", "OVERRIDE_DEPRECATION")
    override fun onBackPressed() {
        when (screen) {
            2 -> leaveEdit()
            1 -> {
                if (query.isNotEmpty()) {
                    query = ""
                    showList()
                } else super.onBackPressed()
            }
            else -> super.onBackPressed()
        }
    }

    private fun applySecure() {
        if (Prefs.blockCapture) window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        else window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
    }

    // ------------------------------------------------------------------ util UI
    private fun dp(v: Int) = this.run { (v * resources.displayMetrics.density + 0.5f).toInt() }
    private fun dpf(v: Int) = dp(v).toFloat()
    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_SHORT).show()
    private fun lp(w: Int, h: Int) = LinearLayout.LayoutParams(w, h)

    private fun onInsets(f: (Int, Int) -> Unit) {
        hooks.add(f)
        f(insetTop, insetBottom)
    }

    private fun setScreen(v: View, headerScreen: Boolean) {
        frame.removeAllViews()
        busyView = null
        frame.addView(v, FrameLayout.LayoutParams(MATCH, MATCH))
        val c = window.insetsController
        if (c != null) {
            c.setSystemBarsAppearance(
                if (!headerScreen && !pal.dark) WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS else 0,
                WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS
            )
            c.setSystemBarsAppearance(
                if (!pal.dark) WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS else 0,
                WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
            )
        }
    }

    private fun tv(text: String, sp: Float, color: Int, bold: Boolean = false): TextView {
        val t = TextView(this)
        t.text = text
        t.textSize = sp
        t.setTextColor(color)
        if (bold) t.setTypeface(null, Typeface.BOLD)
        return t
    }

    private fun circleRipple(): RippleDrawable =
        RippleDrawable(ColorStateList.valueOf(pal.ripple), null, oval(Color.WHITE))

    private fun iconBtn(res: Int, tint: Int, size: Int = 44): ImageButton {
        val b = ImageButton(this)
        b.setImageResource(res)
        b.imageTintList = ColorStateList.valueOf(tint)
        b.background = circleRipple()
        b.scaleType = ImageView.ScaleType.CENTER
        b.layoutParams = LinearLayout.LayoutParams(dp(size), dp(size))
        return b
    }

    private fun pbtn(text: String, filled: Boolean = true): Button {
        val b = Button(this)
        b.text = text
        b.isAllCaps = false
        b.textSize = 15f
        b.setTypeface(null, Typeface.BOLD)
        b.stateListAnimator = null
        b.setTextColor(if (filled) Color.WHITE else pal.primary)
        b.background = ripple(pal.ripple, roundRect(if (filled) pal.primary else pal.chip, dpf(14)))
        b.minHeight = dp(50)
        b.minimumHeight = dp(50)
        b.setPadding(dp(18), 0, dp(18), 0)
        return b
    }

    private fun tbtn(text: String, color: Int, onClick: () -> Unit): Button {
        val b = Button(this)
        b.text = text
        b.isAllCaps = false
        b.textSize = 15f
        b.setTypeface(null, Typeface.BOLD)
        b.stateListAnimator = null
        b.setTextColor(color)
        b.background = ripple(pal.ripple, ColorDrawable(Color.TRANSPARENT))
        b.minWidth = dp(64)
        b.minimumWidth = dp(64)
        b.setOnClickListener { onClick() }
        return b
    }

    private fun rawField(hint: String, secret: Boolean = false, multi: Boolean = false): EditText {
        val e = EditText(this)
        e.hint = hint
        e.setHintTextColor(pal.sub)
        e.setTextColor(pal.text)
        e.textSize = 15.5f
        e.setBackgroundColor(Color.TRANSPARENT)
        e.importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO
        e.highlightColor = (pal.primary and 0x00FFFFFF) or 0x55000000
        var t = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        if (secret) t = t or InputType.TYPE_TEXT_VARIATION_PASSWORD
        if (multi) {
            t = t or InputType.TYPE_TEXT_FLAG_MULTI_LINE
            e.minLines = 3
            e.gravity = Gravity.TOP or Gravity.START
        }
        e.inputType = t
        return e
    }

    private fun field(hint: String, secret: Boolean = false, multi: Boolean = false): EditText {
        val e = rawField(hint, secret, multi)
        e.background = roundRect(pal.field, dpf(12))
        e.setPadding(dp(14), dp(12), dp(14), dp(12))
        return e
    }

    private fun setSecret(e: EditText, secret: Boolean) {
        val s = maxOf(e.selectionStart, 0)
        e.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS or
            (if (secret) InputType.TYPE_TEXT_VARIATION_PASSWORD else InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD)
        e.setSelection(minOf(s, e.text.length))
    }

    /** Baris field dengan ikon di kanan, di dalam kotak membulat. */
    private fun rowField(e: EditText, vararg icons: ImageButton): LinearLayout {
        val row = LinearLayout(this)
        row.orientation = LinearLayout.HORIZONTAL
        row.gravity = Gravity.CENTER_VERTICAL
        row.background = roundRect(pal.field, dpf(12))
        row.setPadding(dp(14), dp(2), dp(4), dp(2))
        row.addView(e, LinearLayout.LayoutParams(0, WRAP, 1f))
        for (i in icons) row.addView(i)
        return row
    }

    private fun passRow(hint: String): Pair<View, EditText> {
        val e = rawField(hint, true)
        val eye = iconBtn(R.drawable.ic_eye, pal.sub, 40)
        var vis = false
        eye.setOnClickListener {
            vis = !vis
            setSecret(e, !vis)
            eye.setImageResource(if (vis) R.drawable.ic_eye_off else R.drawable.ic_eye)
        }
        return Pair(rowField(e, eye), e)
    }

    private fun label(text: String): TextView {
        val t = tv(text, 11.5f, pal.sub, true)
        t.letterSpacing = 0.06f
        t.setPadding(dp(2), dp(14), 0, dp(6))
        return t
    }

    private fun card(): LinearLayout {
        val c = LinearLayout(this)
        c.orientation = LinearLayout.VERTICAL
        c.background = roundRect(pal.card, dpf(20), pal.line, dp(1))
        c.setPadding(dp(16), dp(4), dp(16), dp(16))
        return c
    }

    private fun hideKb() {
        val f = currentFocus ?: return
        (getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager).hideSoftInputFromWindow(f.windowToken, 0)
    }

    private fun headerBg(): GradientDrawable {
        val g = GradientDrawable(GradientDrawable.Orientation.TL_BR, intArrayOf(pal.headerA, pal.headerB))
        val r = dpf(26)
        g.cornerRadii = floatArrayOf(0f, 0f, 0f, 0f, r, r, r, r)
        return g
    }

    private fun fmt(t: Long): String =
        if (t <= 0) "-" else SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).format(Date(ticksToMs(t)))

    private fun avatarColor(s: String): Int {
        var h = 0
        for (c in s.lowercase()) h = h * 31 + c.code
        val hue = ((h % 360) + 360) % 360
        return Color.HSVToColor(floatArrayOf(hue.toFloat(), 0.62f, if (pal.dark) 0.80f else 0.78f))
    }

    private fun <T> bg(job: () -> T, done: (Result<T>) -> Unit) {
        busy(true)
        Thread {
            val r = runCatching(job)
            runOnUiThread {
                busy(false)
                if (!isDestroyed) done(r)
            }
        }.start()
    }

    private fun busy(on: Boolean) {
        if (on) {
            if (busyView?.parent != null) return
            val o = FrameLayout(this)
            o.setBackgroundColor(0x99000000.toInt())
            o.isClickable = true
            val box = LinearLayout(this)
            box.orientation = LinearLayout.HORIZONTAL
            box.gravity = Gravity.CENTER_VERTICAL
            box.background = roundRect(pal.card, dpf(18))
            box.setPadding(dp(22), dp(18), dp(26), dp(18))
            val pb = ProgressBar(this)
            pb.indeterminateTintList = ColorStateList.valueOf(pal.primary)
            box.addView(pb, lp(dp(32), dp(32)))
            val t = tv("Memproses…", 15f, pal.text)
            t.setPadding(dp(16), 0, 0, 0)
            box.addView(t)
            o.addView(box, FrameLayout.LayoutParams(WRAP, WRAP, Gravity.CENTER))
            frame.addView(o, FrameLayout.LayoutParams(MATCH, MATCH))
            busyView = o
        } else {
            busyView?.let { frame.removeView(it) }
            busyView = null
        }
    }

    // ------------------------------------------------------------------ layar kunci
    private fun showLock(msg: String, info: Boolean) {
        screen = 0
        hooks.clear()
        val root = ScrollView(this)
        root.setBackgroundColor(pal.bg)
        root.isFillViewport = true
        val col = LinearLayout(this)
        col.orientation = LinearLayout.VERTICAL
        col.gravity = Gravity.CENTER_HORIZONTAL
        root.addView(col, ViewGroup.LayoutParams(MATCH, WRAP))
        onInsets { t, b -> col.setPadding(dp(28), t + dp(24), dp(28), b + dp(24)) }

        col.addView(View(this), lp(1, 0).also { it.weight = 1f })

        val logo = FrameLayout(this)
        val lg = GradientDrawable(GradientDrawable.Orientation.TL_BR, intArrayOf(pal.headerA, pal.headerB))
        lg.shape = GradientDrawable.OVAL
        logo.background = lg
        val li = ImageView(this)
        li.setImageResource(R.drawable.ic_lock)
        li.imageTintList = ColorStateList.valueOf(Color.WHITE)
        logo.addView(li, FrameLayout.LayoutParams(dp(42), dp(42), Gravity.CENTER))
        col.addView(logo, lp(dp(88), dp(88)))

        val title = tv("Nex Pass Vault", 26f, pal.text, true)
        title.gravity = Gravity.CENTER
        col.addView(title, lp(WRAP, WRAP).also { it.topMargin = dp(18) })
        val sub = tv(
            if (creating) "Buat sandi master (min. 8 karakter). Sandi ini tidak bisa dipulihkan — catat di tempat aman."
            else "Masukkan sandi master untuk membuka brankas.", 14f, pal.sub
        )
        sub.gravity = Gravity.CENTER
        col.addView(sub, lp(MATCH, WRAP).also { it.topMargin = dp(8); it.bottomMargin = dp(22) })

        val (r1, p1) = passRow("Sandi master")
        col.addView(r1, lp(MATCH, WRAP))
        var p2: EditText? = null
        if (creating) {
            val (r2, e2) = passRow("Ulangi sandi master")
            p2 = e2
            col.addView(r2, lp(MATCH, WRAP).also { it.topMargin = dp(10) })
            val sbar = StrengthBar(this)
            sbar.trackColor = pal.field
            col.addView(sbar, lp(MATCH, dp(6)).also { it.topMargin = dp(12) })
            val slbl = tv("", 12f, pal.sub)
            col.addView(slbl, lp(MATCH, WRAP).also { it.topMargin = dp(4) })
            p1.addTextChangedListener(watch { s ->
                val b = Strength.bits(s)
                sbar.set(b)
                slbl.text = Strength.label(b)
            })
        }

        val err = tv(msg, 13.5f, if (info) pal.primary else pal.danger)
        err.gravity = Gravity.CENTER
        col.addView(err, lp(MATCH, WRAP).also { it.topMargin = dp(12) })

        val btn = pbtn(if (creating) "Buat brankas" else "Buka")
        col.addView(btn, lp(MATCH, WRAP).also { it.topMargin = dp(14) })
        btn.setOnClickListener {
            hideKb()
            tryUnlock(p1.text.toString(), p2?.text?.toString(), err)
        }
        p1.imeOptions = android.view.inputmethod.EditorInfo.IME_ACTION_DONE
        if (!creating) {
            p1.setOnEditorActionListener { _, _, _ -> btn.performClick(); true }
        }

        if (creating) {
            val adopt = pbtn("Impor brankas dari PC (.ltpv / .ltp)", false)
            col.addView(adopt, lp(MATCH, WRAP).also { it.topMargin = dp(10) })
            adopt.setOnClickListener { pickFile(RC_ADOPT) }
        } else if (Prefs.bioEnabled && Bio.available(this)) {
            val bio = pbtn("Buka dengan biometrik", false)
            col.addView(bio, lp(MATCH, WRAP).also { it.topMargin = dp(10) })
            bio.setOnClickListener { startBio(err) }
            if (autoBioFirst && msg.isEmpty()) {
                autoBioFirst = false
                root.post { startBio(err) }
            }
        }

        col.addView(View(this), lp(1, 0).also { it.weight = 1f })
        setScreen(root, false)
    }

    private fun watch(f: (String) -> Unit) = object : TextWatcher {
        override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
        override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
        override fun afterTextChanged(s: Editable?) {
            f(s?.toString() ?: "")
        }
    }

    private fun startBio(err: TextView) {
        Bio.unlock(this, { pass -> tryUnlock(pass, null, err) }, { m -> if (m.isNotEmpty()) err.text = m })
    }

    private fun tryUnlock(pw: String, pw2: String?, err: TextView) {
        err.text = ""
        err.setTextColor(pal.danger)
        if (pw.isEmpty()) {
            err.text = "Masukkan sandi master."
            return
        }
        if (creating) {
            if (pw.length < 8) {
                err.text = "Sandi master minimal 8 karakter."
                return
            }
            if (pw != pw2) {
                err.text = "Kedua sandi tidak sama."
                return
            }
        }
        val wasCreating = creating
        bg({
            if (wasCreating) Vault.Opened(Vault.create(this, pw), "") else Vault.open(this, pw)
        }) { r ->
            r.onSuccess { o ->
                val l = o.entries
                if (l == null) err.text = o.error
                else {
                    entries = l
                    creating = false
                    dirty = false
                    lastInteract = SystemClock.elapsedRealtime()
                    favOnly = false
                    query = ""
                    showList()
                }
            }.onFailure { err.text = "Gagal: " + it.message }
        }
    }

    private fun lockVault(msg: String, autoBio: Boolean) {
        saveNow()
        for (d in dialogs.toList()) d.dismiss()
        entries = null
        cur = null
        curAcc = null
        dirty = false
        Vault.lock()
        clearClip()
        hideKb()
        autoBioFirst = autoBio
        creating = false
        showLock(msg, false)
    }

    // ------------------------------------------------------------------ area daftar/edit & dialog (bagian 2 & 3)

    // ------------------------------------------------------------------ penyimpanan
    private fun touch() {
        cur?.modified = nowTicks()
        dirty = true
        saveTask?.let { ui.removeCallbacks(it) }
        val r = Runnable { saveNow() }
        saveTask = r
        ui.postDelayed(r, 1200)
    }

    private fun saveNow() {
        saveTask?.let { ui.removeCallbacks(it) }
        val l = entries ?: return
        if (!dirty || !Vault.unlocked) return
        try {
            Vault.save(this, l)
            dirty = false
        } catch (e: Exception) {
            toast("Gagal menyimpan: " + e.message)
        }
    }

    // ------------------------------------------------------------------ clipboard
    private fun copy(text: String, what: String) {
        if (text.isEmpty()) {
            toast("Kosong, tidak ada yang disalin.")
            return
        }
        val cm = getSystemService(ClipboardManager::class.java)
        val clip = ClipData.newPlainText("nexpass", text)
        val ex = PersistableBundle()
        ex.putBoolean("android.content.extra.IS_SENSITIVE", true)
        clip.description.extras = ex
        cm.setPrimaryClip(clip)
        lastCopied = text
        clipTask?.let { ui.removeCallbacks(it) }
        val r = Runnable { clearClip() }
        clipTask = r
        ui.postDelayed(r, Prefs.clipSec * 1000L)
        toast("Disalin: $what (dihapus dalam ${Prefs.clipSec} dtk)")
    }

    private fun clearClip() {
        if (lastCopied.isEmpty()) return
        try {
            val cm = getSystemService(ClipboardManager::class.java)
            val c = cm.primaryClip?.getItemAt(0)?.text?.toString()
            if (c == null || c == lastCopied) cm.clearPrimaryClip()
        } catch (e: Exception) {
        }
        lastCopied = ""
    }

    // ------------------------------------------------------------------ daftar
    private inner class Row {
        val root = FrameLayout(this@MainActivity)
        val av = TextView(this@MainActivity)
        val name = tv("", 16f, pal.text, true)
        val sub = tv("", 13f, pal.sub)
        val star = ImageView(this@MainActivity)
        val cp = iconBtn(R.drawable.ic_copy, pal.primary, 40)

        init {
            val c = LinearLayout(this@MainActivity)
            c.orientation = LinearLayout.HORIZONTAL
            c.gravity = Gravity.CENTER_VERTICAL
            c.background = ripple(pal.ripple, roundRect(pal.card, dpf(18), pal.line, dp(1)))
            c.setPadding(dp(12), dp(10), dp(6), dp(10))
            av.gravity = Gravity.CENTER
            av.textSize = 18f
            av.setTextColor(Color.WHITE)
            av.setTypeface(null, Typeface.BOLD)
            av.background = oval(Color.GRAY)
            c.addView(av, lp(dp(46), dp(46)))
            val tcol = LinearLayout(this@MainActivity)
            tcol.orientation = LinearLayout.VERTICAL
            name.setSingleLine(true)
            name.ellipsize = android.text.TextUtils.TruncateAt.END
            sub.setSingleLine(true)
            sub.ellipsize = android.text.TextUtils.TruncateAt.END
            tcol.addView(name)
            tcol.addView(sub)
            c.addView(tcol, LinearLayout.LayoutParams(0, WRAP, 1f).also { it.leftMargin = dp(12); it.rightMargin = dp(6) })
            star.setImageResource(R.drawable.ic_star)
            star.imageTintList = ColorStateList.valueOf(pal.gold)
            c.addView(star, lp(dp(20), dp(20)))
            cp.isFocusable = false
            c.addView(cp)
            root.setPadding(dp(14), dp(5), dp(14), dp(5))
            root.addView(c, FrameLayout.LayoutParams(MATCH, WRAP))
        }

        fun bind(e: Entry) {
            val n = if (e.site.isNotEmpty()) e.site else "(tanpa nama)"
            av.text = n.substring(0, 1).uppercase()
            (av.background as GradientDrawable).setColor(avatarColor(n))
            name.text = n
            var s = if (e.firstUser.isNotEmpty()) e.firstUser else "(tanpa username)"
            if (e.accounts.size > 1) s += "   +" + (e.accounts.size - 1) + " akun"
            sub.text = s
            star.visibility = if (e.fav) View.VISIBLE else View.GONE
            cp.setOnClickListener {
                copy(if (e.accounts.isNotEmpty()) e.accounts[0].pass else "", "sandi")
            }
        }
    }

    private inner class EntryAdapter : BaseAdapter() {
        override fun getCount() = shown.size
        override fun getItem(position: Int): Any = shown[position]
        override fun getItemId(position: Int) = position.toLong()
        override fun getView(position: Int, convertView: View?, parent: ViewGroup?): View {
            val h: Row
            val v: View
            if (convertView == null) {
                h = Row()
                v = h.root
                v.tag = h
            } else {
                v = convertView
                h = convertView.tag as Row
            }
            h.bind(shown[position])
            return v
        }
    }

    private fun match(e: Entry, q: String): Boolean {
        if (e.site.lowercase().contains(q) || e.url.lowercase().contains(q) || e.note.lowercase().contains(q)) return true
        return e.accounts.any { it.user.lowercase().contains(q) }
    }

    private fun refreshList() {
        val all = entries ?: return
        val q = query.trim().lowercase()
        var src: List<Entry> = all
        if (favOnly) src = src.filter { it.fav }
        if (q.isNotEmpty()) src = src.filter { match(it, q) }
        shown = src.sortedWith(Comparator { a, b ->
            if (Prefs.favTop && a.fav != b.fav) (if (a.fav) -1 else 1)
            else a.site.compareTo(b.site, ignoreCase = true)
        })
        adapter?.notifyDataSetChanged()
        listCount?.text = "${shown.size} dari ${all.size} entri"
        headCount?.text = "${all.size} entri tersimpan"
        listEmpty?.visibility = if (shown.isEmpty()) View.VISIBLE else View.GONE
        listEmpty?.text = if (all.isEmpty()) "Belum ada entri.\nKetuk + untuk menambah, atau impor dari menu ⋮" else "Tidak ada hasil."
        styleTab(tabAll, !favOnly)
        styleTab(tabFav, favOnly)
    }

    private fun styleTab(t: TextView?, on: Boolean) {
        t ?: return
        t.background = roundRect(if (on) pal.primary else pal.chip, dpf(20))
        t.setTextColor(if (on) Color.WHITE else pal.primary)
    }

    private fun showList() {
        screen = 1
        hooks.clear()
        if (entries == null) {
            showLock("", false)
            return
        }
        val root = FrameLayout(this)
        root.setBackgroundColor(pal.bg)
        val col = LinearLayout(this)
        col.orientation = LinearLayout.VERTICAL
        root.addView(col, FrameLayout.LayoutParams(MATCH, MATCH))

        // header
        val head = LinearLayout(this)
        head.orientation = LinearLayout.VERTICAL
        head.background = headerBg()
        onInsets { t, _ -> head.setPadding(dp(18), t + dp(10), dp(10), dp(18)) }
        val top = LinearLayout(this)
        top.orientation = LinearLayout.HORIZONTAL
        top.gravity = Gravity.CENTER_VERTICAL
        val tcol = LinearLayout(this)
        tcol.orientation = LinearLayout.VERTICAL
        tcol.addView(tv("Nex Pass Vault", 22f, Color.WHITE, true))
        val hc = tv("", 12.5f, 0xCCFFFFFF.toInt())
        headCount = hc
        tcol.addView(hc)
        top.addView(tcol, LinearLayout.LayoutParams(0, WRAP, 1f))
        val bLock = iconBtn(R.drawable.ic_lock, Color.WHITE)
        bLock.setOnClickListener { lockVault("Brankas dikunci.", false) }
        val bMore = iconBtn(R.drawable.ic_more, Color.WHITE)
        bMore.setOnClickListener { showMenu() }
        top.addView(bLock)
        top.addView(bMore)
        head.addView(top, lp(MATCH, WRAP))

        val sbox = LinearLayout(this)
        sbox.orientation = LinearLayout.HORIZONTAL
        sbox.gravity = Gravity.CENTER_VERTICAL
        sbox.background = roundRect(0x2EFFFFFF, dpf(16))
        sbox.setPadding(dp(14), 0, dp(8), 0)
        val si = ImageView(this)
        si.setImageResource(R.drawable.ic_search)
        si.imageTintList = ColorStateList.valueOf(Color.WHITE)
        sbox.addView(si, lp(dp(20), dp(20)))
        val se = rawField("Cari situs / username / catatan")
        se.setHintTextColor(0xB3FFFFFF.toInt())
        se.setTextColor(Color.WHITE)
        se.textSize = 15f
        se.setText(query)
        se.setPadding(dp(10), dp(12), dp(8), dp(12))
        se.addTextChangedListener(watch { s ->
            filterTask?.let { ui.removeCallbacks(it) }
            val r = Runnable {
                query = s
                refreshList()
            }
            filterTask = r
            ui.postDelayed(r, 130)
        })
        sbox.addView(se, LinearLayout.LayoutParams(0, WRAP, 1f))
        head.addView(sbox, lp(MATCH, WRAP).also { it.topMargin = dp(14); it.rightMargin = dp(8) })
        col.addView(head, lp(MATCH, WRAP))

        // tab
        val tabs = LinearLayout(this)
        tabs.orientation = LinearLayout.HORIZONTAL
        tabs.gravity = Gravity.CENTER_VERTICAL
        tabs.setPadding(dp(16), dp(12), dp(16), dp(4))
        fun mkTab(text: String, fav: Boolean): TextView {
            val t = tv(text, 14f, pal.primary, true)
            t.setPadding(dp(18), dp(8), dp(18), dp(8))
            t.setOnClickListener {
                favOnly = fav
                refreshList()
            }
            return t
        }
        val ta = mkTab("Semua", false)
        val tf = mkTab("Favorit", true)
        tabAll = ta
        tabFav = tf
        tabs.addView(ta)
        tabs.addView(tf, lp(WRAP, WRAP).also { it.leftMargin = dp(8) })
        val lc = tv("", 12.5f, pal.sub)
        lc.gravity = Gravity.END
        listCount = lc
        tabs.addView(lc, LinearLayout.LayoutParams(0, WRAP, 1f))
        col.addView(tabs, lp(MATCH, WRAP))

        // daftar
        val lv = ListView(this)
        lv.divider = null
        lv.dividerHeight = 0
        lv.selector = ColorDrawable(Color.TRANSPARENT)
        lv.clipToPadding = false
        lv.overScrollMode = View.OVER_SCROLL_NEVER
        onInsets { _, b -> lv.setPadding(0, dp(4), 0, b + dp(96)) }
        adapter = EntryAdapter()
        lv.adapter = adapter
        lv.setOnItemClickListener { _, _, pos, _ ->
            if (pos < shown.size) openEdit(shown[pos], false)
        }
        lv.setOnItemLongClickListener { _, _, pos, _ ->
            if (pos < shown.size) showEntryMenu(shown[pos])
            true
        }
        val lw = FrameLayout(this)
        lw.addView(lv, FrameLayout.LayoutParams(MATCH, MATCH))
        val em = tv("", 15f, pal.sub)
        em.gravity = Gravity.CENTER
        em.setPadding(dp(40), 0, dp(40), dp(60))
        listEmpty = em
        lw.addView(em, FrameLayout.LayoutParams(MATCH, MATCH))
        col.addView(lw, LinearLayout.LayoutParams(MATCH, 0, 1f))

        // FAB
        val fab = ImageButton(this)
        fab.setImageResource(R.drawable.ic_add)
        fab.imageTintList = ColorStateList.valueOf(Color.WHITE)
        fab.scaleType = ImageView.ScaleType.CENTER
        fab.background = RippleDrawable(ColorStateList.valueOf(0x44FFFFFF), oval(pal.primary), null)
        fab.elevation = dpf(6)
        fab.setOnClickListener { newEntry() }
        val fl = FrameLayout.LayoutParams(dp(60), dp(60), Gravity.END or Gravity.BOTTOM)
        root.addView(fab, fl)
        onInsets { _, b ->
            fl.setMargins(0, 0, dp(20), b + dp(20))
            fab.layoutParams = fl
        }

        setScreen(root, true)
        refreshList()
    }

    private fun newEntry() {
        val l = entries ?: return
        val e = Entry()
        e.created = nowTicks()
        e.modified = e.created
        e.accounts.add(Account("", "", e.created))
        l.add(e)
        dirty = true
        openEdit(e, true)
    }

    private fun openEdit(e: Entry, isNew: Boolean) {
        cur = e
        curAcc = e.accounts[0]
        curIsNew = isNew
        ePassVisible = false
        showEdit()
        if (isNew) eSite?.requestFocus()
    }

    // ------------------------------------------------------------------ edit
    private fun showEdit() {
        val e = cur ?: return showList()
        screen = 2
        hooks.clear()
        val root = LinearLayout(this)
        root.orientation = LinearLayout.VERTICAL
        root.setBackgroundColor(pal.bg)

        val head = LinearLayout(this)
        head.orientation = LinearLayout.HORIZONTAL
        head.gravity = Gravity.CENTER_VERTICAL
        head.background = headerBg()
        onInsets { t, _ -> head.setPadding(dp(8), t + dp(8), dp(8), dp(16)) }
        val back = iconBtn(R.drawable.ic_back, Color.WHITE)
        back.setOnClickListener { leaveEdit() }
        head.addView(back)
        val title = tv("", 19f, Color.WHITE, true)
        title.setSingleLine(true)
        title.ellipsize = android.text.TextUtils.TruncateAt.END
        eTitle = title
        head.addView(title, LinearLayout.LayoutParams(0, WRAP, 1f).also { it.leftMargin = dp(6) })
        val fav = iconBtn(if (e.fav) R.drawable.ic_star else R.drawable.ic_star_o, if (e.fav) pal.gold else Color.WHITE)
        eFav = fav
        fav.setOnClickListener {
            e.fav = !e.fav
            fav.setImageResource(if (e.fav) R.drawable.ic_star else R.drawable.ic_star_o)
            fav.imageTintList = ColorStateList.valueOf(if (e.fav) pal.gold else Color.WHITE)
            touch()
        }
        head.addView(fav)
        val del = iconBtn(R.drawable.ic_delete, Color.WHITE)
        del.setOnClickListener { confirmDeleteEntry() }
        head.addView(del)
        root.addView(head, lp(MATCH, WRAP))

        val sv = ScrollView(this)
        sv.isFillViewport = false
        val body = LinearLayout(this)
        body.orientation = LinearLayout.VERTICAL
        onInsets { _, b -> body.setPadding(dp(16), dp(14), dp(16), b + dp(24)) }
        sv.addView(body, ViewGroup.LayoutParams(MATCH, WRAP))
        root.addView(sv, LinearLayout.LayoutParams(MATCH, 0, 1f))

        // kartu situs
        val c1 = card()
        c1.addView(label("SITUS (ketik bebas)"))
        val site = field("mis. Google, Instagram, Bank…")
        eSite = site
        c1.addView(site, lp(MATCH, WRAP))
        c1.addView(label("URL / ALAMAT (opsional)"))
        val url = rawField("https://…")
        url.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        eUrl = url
        val open = iconBtn(R.drawable.ic_open, pal.primary, 40)
        open.setOnClickListener { openUrl() }
        c1.addView(rowField(url, open), lp(MATCH, WRAP))
        body.addView(c1, lp(MATCH, WRAP))

        // kartu akun
        val c2 = card()
        c2.addView(label("AKUN"))
        val hs = HorizontalScrollView(this)
        hs.isHorizontalScrollBarEnabled = false
        val chips = LinearLayout(this)
        chips.orientation = LinearLayout.HORIZONTAL
        eChips = chips
        hs.addView(chips)
        c2.addView(hs, lp(MATCH, WRAP))

        c2.addView(label("USERNAME / EMAIL"))
        val user = rawField("username atau email")
        user.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        eUser = user
        val cu = iconBtn(R.drawable.ic_copy, pal.primary, 40)
        cu.setOnClickListener { copy(user.text.toString(), "username") }
        c2.addView(rowField(user, cu), lp(MATCH, WRAP))

        c2.addView(label("SANDI"))
        val pass = rawField("sandi", true)
        pass.typeface = Typeface.MONOSPACE
        ePass = pass
        val eye = iconBtn(R.drawable.ic_eye, pal.sub, 40)
        eye.setOnClickListener {
            ePassVisible = !ePassVisible
            setSecret(pass, !ePassVisible)
            eye.setImageResource(if (ePassVisible) R.drawable.ic_eye_off else R.drawable.ic_eye)
        }
        val cpp = iconBtn(R.drawable.ic_copy, pal.primary, 40)
        cpp.setOnClickListener { copy(pass.text.toString(), "sandi") }
        val gen = iconBtn(R.drawable.ic_refresh, pal.primary, 40)
        gen.setOnClickListener { showGenerator() }
        c2.addView(rowField(pass, eye, cpp, gen), lp(MATCH, WRAP))
        val sb = StrengthBar(this)
        sb.trackColor = pal.field
        eStrBar = sb
        c2.addView(sb, lp(MATCH, dp(6)).also { it.topMargin = dp(10) })
        val sl = tv("", 12f, pal.sub)
        eStrLbl = sl
        c2.addView(sl, lp(MATCH, WRAP).also { it.topMargin = dp(4) })

        val delAcc = pbtn("Hapus akun ini", false)
        delAcc.setTextColor(pal.danger)
        delAcc.setOnClickListener { deleteAccount() }
        c2.addView(delAcc, lp(MATCH, WRAP).also { it.topMargin = dp(12) })
        body.addView(c2, lp(MATCH, WRAP).also { it.topMargin = dp(12) })

        // kartu catatan
        val c3 = card()
        c3.addView(label("CATATAN"))
        val note = field("catatan (opsional)", false, true)
        eNote = note
        c3.addView(note, lp(MATCH, WRAP))
        body.addView(c3, lp(MATCH, WRAP).also { it.topMargin = dp(12) })

        val info = tv("", 11.5f, pal.sub)
        info.gravity = Gravity.CENTER
        eInfo = info
        body.addView(info, lp(MATCH, WRAP).also { it.topMargin = dp(14) })

        val save = pbtn("Simpan")
        save.setOnClickListener { leaveEdit() }
        body.addView(save, lp(MATCH, WRAP).also { it.topMargin = dp(14) })

        // isi data
        loading = true
        site.setText(e.site)
        url.setText(e.url)
        note.setText(e.note)
        loading = false
        updateTitle()
        rebuildChips()
        loadAccount()
        updateInfo()

        site.addTextChangedListener(watch { s ->
            if (loading) return@watch
            e.site = s
            updateTitle()
            touch()
        })
        url.addTextChangedListener(watch { s ->
            if (loading) return@watch
            e.url = s
            touch()
        })
        note.addTextChangedListener(watch { s ->
            if (loading) return@watch
            e.note = s
            touch()
        })
        user.addTextChangedListener(watch { s ->
            if (loading) return@watch
            val a = curAcc ?: return@watch
            a.user = s
            a.modified = nowTicks()
            touch()
            rebuildChips()
        })
        pass.addTextChangedListener(watch { s ->
            if (loading) return@watch
            val a = curAcc ?: return@watch
            a.pass = s
            a.modified = nowTicks()
            touch()
            updateStrength()
        })

        setScreen(root, true)
    }

    private fun updateTitle() {
        val e = cur ?: return
        eTitle?.text = if (e.site.isNotBlank()) e.site else "Entri baru"
    }

    private fun updateInfo() {
        val e = cur ?: return
        eInfo?.text = "Dibuat ${fmt(e.created)}  •  Diubah ${fmt(e.modified)}  •  ID ${e.shortId}"
    }

    private fun accLabel(a: Account, i: Int) = if (a.user.isNotEmpty()) a.user else "Akun ${i + 1}"

    private fun rebuildChips() {
        val e = cur ?: return
        val row = eChips ?: return
        row.removeAllViews()
        for ((i, a) in e.accounts.withIndex()) {
            val on = a === curAcc
            val c = tv(accLabel(a, i), 13.5f, if (on) Color.WHITE else pal.primary, true)
            c.setSingleLine(true)
            c.maxWidth = dp(200)
            c.ellipsize = android.text.TextUtils.TruncateAt.END
            c.setPadding(dp(14), dp(8), dp(14), dp(8))
            c.background = roundRect(if (on) pal.primary else pal.chip, dpf(18))
            c.setOnClickListener {
                curAcc = a
                rebuildChips()
                loadAccount()
            }
            row.addView(c, lp(WRAP, WRAP).also { it.rightMargin = dp(8) })
        }
        val add = tv("+ Akun", 13.5f, pal.primary, true)
        add.setPadding(dp(14), dp(8), dp(14), dp(8))
        add.background = roundRect(Color.TRANSPARENT, dpf(18), pal.primary, dp(1))
        add.setOnClickListener { addAccount() }
        row.addView(add)
    }

    private fun loadAccount() {
        val a = curAcc ?: return
        loading = true
        eUser?.setText(a.user)
        ePass?.setText(a.pass)
        loading = false
        ePassVisible = false
        ePass?.let { setSecret(it, true) }
        updateStrength()
    }

    private fun updateStrength() {
        val a = curAcc ?: return
        val b = Strength.bits(a.pass)
        eStrBar?.set(b)
        var s = Strength.label(b)
        if (s.isNotEmpty()) s += "  (~${b.toInt()} bit)"
        val all = entries
        if (all != null && a.pass.isNotEmpty()) {
            var same = 0
            for (en in all) for (ac in en.accounts) if (ac !== a && ac.pass == a.pass) same++
            if (same > 0) s += "  •  sandi sama dipakai di $same akun lain"
        }
        eStrLbl?.text = s
    }

    private fun addAccount() {
        val e = cur ?: return
        val a = Account("", "", nowTicks())
        e.accounts.add(a)
        curAcc = a
        touch()
        rebuildChips()
        loadAccount()
        eUser?.requestFocus()
    }

    private fun deleteAccount() {
        val e = cur ?: return
        val a = curAcc ?: return
        if (e.accounts.size <= 1) {
            confirm("Kosongkan akun?", "Ini satu-satunya akun. Kosongkan username & sandi?", "Kosongkan", true) {
                a.user = ""
                a.pass = ""
                touch()
                rebuildChips()
                loadAccount()
            }
            return
        }
        confirm("Hapus akun?", "Hapus akun '${accLabel(a, e.accounts.indexOf(a))}'?", "Hapus", true) {
            val i = e.accounts.indexOf(a)
            e.accounts.removeAt(i)
            curAcc = e.accounts[maxOf(0, i - 1)]
            touch()
            rebuildChips()
            loadAccount()
        }
    }

    private fun confirmDeleteEntry() {
        val e = cur ?: return
        confirm("Hapus entri?", "Hapus '${if (e.site.isNotEmpty()) e.site else "(tanpa nama)"}' beserta semua akunnya? Tindakan ini tidak bisa dibatalkan.", "Hapus", true) {
            entries?.remove(e)
            dirty = true
            saveNow()
            cur = null
            curAcc = null
            hideKb()
            showList()
        }
    }

    private fun leaveEdit() {
        val e = cur
        if (e != null && curIsNew && e.site.isBlank() && e.url.isBlank() && e.note.isBlank() &&
            e.accounts.all { it.user.isBlank() && it.pass.isEmpty() }
        ) {
            entries?.remove(e)
            dirty = true
        }
        saveNow()
        cur = null
        curAcc = null
        hideKb()
        showList()
    }

    private fun openUrl() {
        val e = cur ?: return
        var u = e.url.trim()
        if (u.isEmpty()) {
            toast("URL kosong.")
            return
        }
        if (!u.contains("://")) u = "https://$u"
        try {
            externalOp = true
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(u)))
        } catch (ex: Exception) {
            externalOp = false
            toast("Tidak bisa membuka URL.")
        }
    }

    // ------------------------------------------------------------------ bagian 3: dialog, impor/ekspor

    private fun showDialog(
        title: String, content: View?, ok: String? = null, cancel: String? = "Batal",
        danger: Boolean = false, onOk: ((Dialog) -> Unit)? = null
    ): Dialog {
        val d = Dialog(this)
        d.requestWindowFeature(Window.FEATURE_NO_TITLE)
        val sv = ScrollView(this)
        val card = LinearLayout(this)
        card.orientation = LinearLayout.VERTICAL
        card.background = roundRect(pal.card, dpf(24))
        card.setPadding(dp(22), dp(22), dp(16), dp(12))
        card.addView(tv(title, 19f, pal.text, true))
        if (content != null) card.addView(content, lp(MATCH, WRAP).also { it.topMargin = dp(14); it.rightMargin = dp(6) })
        val btns = LinearLayout(this)
        btns.orientation = LinearLayout.HORIZONTAL
        btns.gravity = Gravity.END
        if (cancel != null) btns.addView(tbtn(cancel, pal.sub) { d.dismiss() })
        if (ok != null) btns.addView(tbtn(ok, if (danger) pal.danger else pal.primary) { onOk?.invoke(d) })
        card.addView(btns, lp(MATCH, WRAP).also { it.topMargin = dp(10) })
        sv.addView(card, ViewGroup.LayoutParams(MATCH, WRAP))
        d.setContentView(sv)
        val w = d.window
        if (w != null) {
            w.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            if (Prefs.blockCapture) w.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
            w.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        }
        dialogs.add(d)
        d.setOnDismissListener { dialogs.remove(d) }
        d.show()
        d.window?.setLayout(minOf((resources.displayMetrics.widthPixels * 0.92).toInt(), dp(440)), WindowManager.LayoutParams.WRAP_CONTENT)
        return d
    }

    private fun confirm(title: String, msg: String, ok: String, danger: Boolean, action: () -> Unit) {
        showDialog(title, tv(msg, 14.5f, pal.sub), ok, "Batal", danger) { d ->
            d.dismiss()
            action()
        }
    }

    private fun menuItem(text: String, color: Int, onClick: () -> Unit): TextView {
        val t = tv(text, 15.5f, color)
        t.setPadding(dp(8), dp(14), dp(8), dp(14))
        t.background = ripple(pal.ripple, ColorDrawable(Color.TRANSPARENT))
        t.setOnClickListener { onClick() }
        return t
    }

    private fun showMenu() {
        val col = LinearLayout(this)
        col.orientation = LinearLayout.VERTICAL
        var dlg: Dialog? = null
        fun add(text: String, color: Int = pal.text, a: () -> Unit) {
            col.addView(menuItem(text, color) {
                dlg?.dismiss()
                a()
            })
        }
        add("Impor data (CSV / .ltp / .ltpv)") { pickFile(RC_IMPORT) }
        add("Ekspor data") { showExport() }
        add("Ganti sandi master") { showChangeMaster() }
        add("Pengaturan") { showSettings() }
        if (Prefs.bioEnabled) add("Matikan buka dengan biometrik") {
            Bio.clear(this)
            toast("Biometrik dimatikan.")
        }
        else add("Aktifkan buka dengan biometrik") { enableBio() }
        add("Tentang & keamanan") { showAbout() }
        add("Kunci sekarang", pal.danger) { lockVault("Brankas dikunci.", false) }
        dlg = showDialog("Menu", col, null, "Tutup")
    }

    private fun showEntryMenu(e: Entry) {
        val col = LinearLayout(this)
        col.orientation = LinearLayout.VERTICAL
        var dlg: Dialog? = null
        fun add(text: String, color: Int = pal.text, a: () -> Unit) {
            col.addView(menuItem(text, color) {
                dlg?.dismiss()
                a()
            })
        }
        val a0 = if (e.accounts.isNotEmpty()) e.accounts[0] else Account()
        add("Salin username") { copy(a0.user, "username") }
        add("Salin sandi") { copy(a0.pass, "sandi") }
        add(if (e.fav) "Hapus dari favorit" else "Jadikan favorit") {
            e.fav = !e.fav
            e.modified = nowTicks()
            dirty = true
            saveNow()
            refreshList()
        }
        add("Buka / ubah") { openEdit(e, false) }
        add("Hapus entri…", pal.danger) {
            cur = e
            confirmDeleteEntry()
        }
        dlg = showDialog(if (e.site.isNotEmpty()) e.site else "(tanpa nama)", col, null, "Tutup")
    }

    private fun askPass(title: String, msg: String, onOk: (String) -> Unit) {
        val col = LinearLayout(this)
        col.orientation = LinearLayout.VERTICAL
        col.addView(tv(msg, 14f, pal.sub))
        val (row, e) = passRow("Sandi")
        col.addView(row, lp(MATCH, WRAP).also { it.topMargin = dp(12) })
        showDialog(title, col, "OK") { d ->
            val s = e.text.toString()
            if (s.isEmpty()) return@showDialog
            d.dismiss()
            onOk(s)
        }
    }

    private fun tintCheck(c: CheckBox) {
        c.setTextColor(pal.text)
        c.buttonTintList = ColorStateList.valueOf(pal.primary)
    }

    private fun showGenerator() {
        if (curAcc == null) return
        val col = LinearLayout(this)
        col.orientation = LinearLayout.VERTICAL
        val out = tv("", 17f, pal.text, true)
        out.typeface = Typeface.MONOSPACE
        out.setPadding(dp(14), dp(12), dp(14), dp(12))
        out.background = roundRect(pal.field, dpf(12))
        col.addView(out, lp(MATCH, WRAP))
        val bar = StrengthBar(this)
        bar.trackColor = pal.field
        col.addView(bar, lp(MATCH, dp(6)).also { it.topMargin = dp(10) })
        val lbl = tv("", 12f, pal.sub)
        col.addView(lbl, lp(MATCH, WRAP).also { it.topMargin = dp(4) })
        val lenLbl = tv("Panjang: 20", 14f, pal.text)
        col.addView(lenLbl, lp(MATCH, WRAP).also { it.topMargin = dp(12) })
        val sk = SeekBar(this)
        sk.max = 56
        sk.progress = 12
        sk.progressTintList = ColorStateList.valueOf(pal.primary)
        sk.thumbTintList = ColorStateList.valueOf(pal.primary)
        col.addView(sk, lp(MATCH, WRAP))
        fun mk(text: String, on: Boolean): CheckBox {
            val c = CheckBox(this)
            c.text = text
            c.isChecked = on
            tintCheck(c)
            col.addView(c)
            return c
        }
        val cUp = mk("Huruf besar (A-Z)", true)
        val cLo = mk("Huruf kecil (a-z)", true)
        val cDg = mk("Angka (0-9)", true)
        val cSy = mk("Simbol (!@#…)", true)
        val cAmb = mk("Hindari karakter mirip (O 0 l 1 I)", false)
        fun regen() {
            val len = 8 + sk.progress
            lenLbl.text = "Panjang: $len"
            val p = Gen.make(len, cUp.isChecked, cLo.isChecked, cDg.isChecked, cSy.isChecked, cAmb.isChecked)
            out.text = p
            val b = Strength.bits(p)
            bar.set(b)
            lbl.text = Strength.label(b) + "  (~${b.toInt()} bit)"
        }
        sk.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(s: SeekBar?, p: Int, u: Boolean) {
                regen()
            }

            override fun onStartTrackingTouch(s: SeekBar?) {}
            override fun onStopTrackingTouch(s: SeekBar?) {}
        })
        for (c in listOf(cUp, cLo, cDg, cSy, cAmb)) c.setOnCheckedChangeListener { _, _ -> regen() }
        val again = pbtn("Buat ulang", false)
        again.setOnClickListener { regen() }
        col.addView(again, lp(MATCH, WRAP).also { it.topMargin = dp(8) })
        regen()
        showDialog("Buat sandi acak", col, "Pakai sandi ini") { d ->
            ePass?.setText(out.text)
            d.dismiss()
        }
    }

    private fun showSettings() {
        val col = LinearLayout(this)
        col.orientation = LinearLayout.VERTICAL
        val lockOpts = intArrayOf(0, 1, 5, 15, 30, -1)
        val clipOpts = intArrayOf(10, 20, 30, 60)
        fun lockText(v: Int) = when (v) {
            0 -> "Segera"
            -1 -> "Tidak pernah"
            else -> "$v menit"
        }
        fun optRow(title: String, text: () -> String, next: () -> Unit) {
            val row = LinearLayout(this)
            row.orientation = LinearLayout.HORIZONTAL
            row.gravity = Gravity.CENTER_VERTICAL
            row.setPadding(0, dp(6), 0, dp(6))
            row.addView(tv(title, 14.5f, pal.text), LinearLayout.LayoutParams(0, WRAP, 1f))
            val v = tv(text(), 13.5f, pal.primary, true)
            v.setPadding(dp(14), dp(8), dp(14), dp(8))
            v.background = roundRect(pal.chip, dpf(16))
            v.setOnClickListener {
                next()
                Prefs.save(this)
                v.text = text()
            }
            row.addView(v)
            col.addView(row)
        }
        fun swRow(title: String, on: Boolean, change: (Boolean) -> Unit) {
            val row = LinearLayout(this)
            row.orientation = LinearLayout.HORIZONTAL
            row.gravity = Gravity.CENTER_VERTICAL
            row.setPadding(0, dp(6), 0, dp(6))
            row.addView(tv(title, 14.5f, pal.text), LinearLayout.LayoutParams(0, WRAP, 1f))
            val sw = Switch(this)
            sw.isChecked = on
            val states = arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf())
            sw.thumbTintList = ColorStateList(states, intArrayOf(pal.primary, pal.sub))
            sw.trackTintList = ColorStateList(states, intArrayOf((pal.primary and 0x00FFFFFF) or 0x66000000, pal.line))
            sw.setOnCheckedChangeListener { _, b ->
                change(b)
                Prefs.save(this)
            }
            row.addView(sw)
            col.addView(row)
        }
        optRow("Kunci otomatis", { lockText(Prefs.autoLockMin) }) {
            val i = lockOpts.indexOf(Prefs.autoLockMin)
            Prefs.autoLockMin = lockOpts[(i + 1) % lockOpts.size]
        }
        optRow("Hapus clipboard setelah", { "${Prefs.clipSec} dtk" }) {
            val i = clipOpts.indexOf(Prefs.clipSec)
            Prefs.clipSec = clipOpts[(i + 1) % clipOpts.size]
        }
        swRow("Blokir tangkapan layar", Prefs.blockCapture) {
            Prefs.blockCapture = it
            applySecure()
        }
        swRow("Favorit di urutan atas", Prefs.favTop) {
            Prefs.favTop = it
            refreshList()
        }
        showDialog("Pengaturan", col, null, "Tutup")
    }

    private fun showAbout() {
        val msg = "Nex Pass Vault 1.0.0\n\n" +
            "• Brankas: AES-256-CBC + HMAC-SHA256, kunci dari sandi master via PBKDF2-HMAC-SHA256 (200.000 iterasi).\n" +
            "• Format file sama dengan PassVault Portable (Windows): vault.ltpv / ekspor .ltp bisa dipakai bolak-balik.\n" +
            "• Data hanya di penyimpanan privat aplikasi, tidak ada izin internet.\n" +
            "• Sandi master TIDAK bisa dipulihkan. Simpan cadangan lewat Ekspor terenkripsi.\n" +
            "• Clipboard dihapus otomatis, brankas terkunci otomatis."
        val t = tv(msg, 14f, pal.sub)
        showDialog("Tentang & keamanan", t, null, "Tutup")
    }

    private fun enableBio() {
        if (!Bio.available(this)) {
            toast("Biometrik kuat belum tersedia / belum didaftarkan di perangkat.")
            return
        }
        askPass("Aktifkan biometrik", "Masukkan sandi master untuk dikaitkan dengan biometrik:") { pw ->
            bg({ Vault.verify(pw) }) { r ->
                if (r.getOrNull() == true) {
                    Bio.enroll(this, pw) { ok, m ->
                        toast(if (ok) "Biometrik aktif." else if (m.isEmpty()) "Dibatalkan." else "Gagal: $m")
                    }
                } else toast("Sandi master salah.")
            }
        }
    }

    private fun showChangeMaster() {
        val l = entries ?: return
        val col = LinearLayout(this)
        col.orientation = LinearLayout.VERTICAL
        val (r1, o) = passRow("Sandi master saat ini")
        val (r2, n1) = passRow("Sandi master baru (min. 8)")
        val (r3, n2) = passRow("Ulangi sandi baru")
        col.addView(r1, lp(MATCH, WRAP))
        col.addView(r2, lp(MATCH, WRAP).also { it.topMargin = dp(10) })
        col.addView(r3, lp(MATCH, WRAP).also { it.topMargin = dp(10) })
        showDialog("Ganti sandi master", col, "Ganti") { d ->
            val ns = n1.text.toString()
            if (ns.length < 8) {
                toast("Sandi baru minimal 8 karakter.")
                return@showDialog
            }
            if (ns != n2.text.toString()) {
                toast("Sandi baru tidak sama.")
                return@showDialog
            }
            val os = o.text.toString()
            d.dismiss()
            bg({
                if (!Vault.verify(os)) false else {
                    Vault.changePassword(this, ns, l)
                    true
                }
            }) { r ->
                if (r.getOrNull() == true) {
                    dirty = false
                    Bio.clear(this)
                    toast("Sandi master diganti.")
                } else toast("Sandi master saat ini salah.")
            }
        }
    }

    // ------------------------------------------------------------------ impor / ekspor
    private fun pickFile(rc: Int) {
        externalOp = true
        val i = Intent(Intent.ACTION_OPEN_DOCUMENT)
        i.addCategory(Intent.CATEGORY_OPENABLE)
        i.type = "*/*"
        try {
            @Suppress("DEPRECATION")
            startActivityForResult(i, rc)
        } catch (e: Exception) {
            externalOp = false
            toast("Tidak ada pemilih file di perangkat ini.")
        }
    }

    private fun launchCreate(name: String, enc: Boolean) {
        externalOp = true
        val i = Intent(Intent.ACTION_CREATE_DOCUMENT)
        i.addCategory(Intent.CATEGORY_OPENABLE)
        i.type = if (enc) "application/octet-stream" else "text/csv"
        i.putExtra(Intent.EXTRA_TITLE, name)
        try {
            @Suppress("DEPRECATION")
            startActivityForResult(i, RC_EXPORT)
        } catch (e: Exception) {
            externalOp = false
            toast("Tidak bisa membuat file di perangkat ini.")
        }
    }

    @Suppress("DEPRECATION", "OVERRIDE_DEPRECATION")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        externalOp = false
        val uri = data?.data
        if (resultCode != RESULT_OK || uri == null) {
            pendingExport?.fill(0)
            pendingExport = null
            return
        }
        when (requestCode) {
            RC_IMPORT -> importUri(uri)
            RC_ADOPT -> adoptUri(uri)
            RC_EXPORT -> writeExport(uri)
        }
    }

    private fun readUri(uri: Uri): ByteArray? = try {
        contentResolver.openInputStream(uri)?.use { it.readBytes() }
    } catch (e: Exception) {
        null
    }

    private fun adoptUri(uri: Uri) {
        val raw = readUri(uri)
        if (raw == null || Crypto.header(raw) == null) {
            toast("File bukan brankas PassVault yang valid.")
            return
        }
        try {
            val f = Vault.file(this)
            f.writeBytes(raw)
            creating = false
            showLock("Brankas diimpor. Masukkan sandi master milik file tersebut.", true)
        } catch (e: Exception) {
            toast("Gagal menyalin brankas: " + e.message)
        }
    }

    private fun importUri(uri: Uri) {
        if (entries == null) return
        val raw = readUri(uri)
        if (raw == null || raw.isEmpty()) {
            toast("Gagal membaca file.")
            return
        }
        val h = Crypto.header(raw)
        if (h != null) {
            askPass("Impor terenkripsi", "Masukkan sandi untuk file ini (.ltp / .ltpv):") { pw ->
                bg({
                    val k = Crypto.deriveKeys(pw, h.salt, h.iter)
                    val p = Crypto.open(raw, k)
                    k.wipe()
                    if (p == null) null else {
                        val r = Serial.read(p)
                        p.fill(0)
                        r
                    }
                }) { r ->
                    r.onSuccess { l ->
                        if (l == null) toast("Sandi salah (atau file rusak).")
                        else if (l.isEmpty()) toast("Tidak ada entri di file.")
                        else mergeEntries(l)
                    }.onFailure { toast("Gagal membaca: " + it.message) }
                }
            }
            return
        }
        val text = String(raw, Charsets.UTF_8).removePrefix("\uFEFF")
        val inc = try {
            Csv.toEntries(Csv.parse(text))
        } catch (e: Exception) {
            null
        }
        if (inc == null) toast("Kolom CSV tidak dikenali. Butuh kolom username/password (mis. name,url,username,password).")
        else if (inc.isEmpty()) toast("Tidak ada entri di file.")
        else mergeEntries(inc)
    }

    private fun mergeEntries(incoming: List<Entry>) {
        val l = entries ?: return
        val map = HashMap<String, Entry>()
        for (e in l) {
            val k = e.site.lowercase() + "|" + e.url.lowercase()
            if (!map.containsKey(k)) map[k] = e
        }
        var added = 0
        var skipped = 0
        for (inc in incoming) {
            val k = inc.site.lowercase() + "|" + inc.url.lowercase()
            val ex = map[k]
            if (ex == null) {
                l.add(inc)
                map[k] = inc
                added += inc.accounts.size
                continue
            }
            for (a in inc.accounts) {
                if (ex.accounts.any { it.user == a.user && it.pass == a.pass }) {
                    skipped++
                    continue
                }
                ex.accounts.add(a)
                added++
            }
            if (inc.fav) ex.fav = true
            if (ex.note.isEmpty()) ex.note = inc.note
        }
        dirty = true
        saveNow()
        refreshList()
        showDialog("Impor selesai", tv("$added akun ditambahkan, $skipped dilewati (duplikat).", 14.5f, pal.text), null, "Tutup")
    }

    private fun makeExport(src: List<Entry>, enc: Boolean, pw: String): ByteArray {
        if (enc) {
            val plain = Serial.write(src)
            val salt = Crypto.random(16)
            val k = Crypto.deriveKeys(pw, salt, Crypto.ITER)
            val f = Crypto.seal(plain, salt, Crypto.ITER, k)
            plain.fill(0)
            k.wipe()
            return f
        }
        val sb = StringBuilder("name,url,username,password,note,favorite\r\n")
        for (e in src) for (a in e.accounts) {
            sb.append(Csv.esc(e.site)).append(',').append(Csv.esc(e.url)).append(',').append(Csv.esc(a.user)).append(',')
                .append(Csv.esc(a.pass)).append(',').append(Csv.esc(e.note)).append(',').append(if (e.fav) "1" else "0").append("\r\n")
        }
        return byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte()) + sb.toString().toByteArray(Charsets.UTF_8)
    }

    private fun showExport() {
        val l = entries ?: return
        saveNow()
        val col = LinearLayout(this)
        col.orientation = LinearLayout.VERTICAL
        val rg = RadioGroup(this)
        val rbE = RadioButton(this)
        rbE.text = "Terenkripsi (.ltp) — disarankan"
        rbE.id = View.generateViewId()
        rbE.isChecked = true
        val rbC = RadioButton(this)
        rbC.text = "CSV teks biasa (TIDAK terenkripsi)"
        rbC.id = View.generateViewId()
        for (r in listOf(rbE, rbC)) {
            r.setTextColor(pal.text)
            r.buttonTintList = ColorStateList.valueOf(pal.primary)
            rg.addView(r)
        }
        col.addView(rg, lp(MATCH, WRAP))
        val info = tv("Dienkripsi AES-256 dengan sandi ekspor (boleh beda dari sandi master). Bisa diimpor ke PassVault Windows maupun Android.", 12.5f, pal.sub)
        col.addView(info, lp(MATCH, WRAP).also { it.topMargin = dp(6) })
        val (r1, p1) = passRow("Sandi ekspor (min. 8)")
        val (r2, p2) = passRow("Ulangi sandi ekspor")
        col.addView(r1, lp(MATCH, WRAP).also { it.topMargin = dp(10) })
        col.addView(r2, lp(MATCH, WRAP).also { it.topMargin = dp(10) })
        val warn = tv("Semua sandi akan terbaca langsung di file CSV. Hapus file segera setelah dipakai.", 12.5f, pal.danger)
        warn.visibility = View.GONE
        col.addView(warn, lp(MATCH, WRAP).also { it.topMargin = dp(8) })
        val cf = CheckBox(this)
        cf.text = "Hanya entri favorit"
        tintCheck(cf)
        col.addView(cf, lp(MATCH, WRAP).also { it.topMargin = dp(8) })
        rg.setOnCheckedChangeListener { _, id ->
            val enc = id == rbE.id
            info.visibility = if (enc) View.VISIBLE else View.GONE
            r1.visibility = if (enc) View.VISIBLE else View.GONE
            r2.visibility = if (enc) View.VISIBLE else View.GONE
            warn.visibility = if (enc) View.GONE else View.VISIBLE
        }
        showDialog("Ekspor data", col, "Ekspor") { d ->
            val enc = rbE.isChecked
            val src = if (cf.isChecked) l.filter { it.fav } else l.toList()
            if (src.isEmpty()) {
                toast("Tidak ada entri untuk diekspor.")
                return@showDialog
            }
            val pw = p1.text.toString()
            if (enc) {
                if (pw.length < 8) {
                    toast("Sandi ekspor minimal 8 karakter.")
                    return@showDialog
                }
                if (pw != p2.text.toString()) {
                    toast("Kedua sandi tidak sama.")
                    return@showDialog
                }
            }
            d.dismiss()
            bg({ makeExport(src, enc, pw) }) { r ->
                r.onSuccess { bytes ->
                    pendingExport = bytes
                    val stamp = SimpleDateFormat("yyyyMMdd_HHmm", Locale.US).format(Date())
                    launchCreate("passvault_" + stamp + (if (enc) ".ltp" else ".csv"), enc)
                }.onFailure { toast("Gagal ekspor: " + it.message) }
            }
        }
    }

    private fun writeExport(uri: Uri) {
        val b = pendingExport
        pendingExport = null
        if (b == null) return
        try {
            contentResolver.openOutputStream(uri, "wt")?.use { it.write(b) }
            toast("Ekspor selesai.")
        } catch (e: Exception) {
            toast("Gagal menulis file: " + e.message)
        }
        b.fill(0)
    }
}
