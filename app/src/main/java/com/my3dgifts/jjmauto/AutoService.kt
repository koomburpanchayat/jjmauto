package com.my3dgifts.jjmauto

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.SharedPreferences
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.Rect
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.Button
import android.widget.LinearLayout
import android.widget.Toast
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs

class N(val node: AccessibilityNodeInfo, val text: String, val r: Rect)

class AutoService : AccessibilityService() {

    companion object {
        const val DEFAULT_MANUAL = "Kuttyammakulam\nValnaiyackunur\nThoppanur"
    }

    private val ui = Handler(Looper.getMainLooper())
    private lateinit var prefs: SharedPreferences
    private lateinit var startBtn: Button
    @Volatile private var running = false
    private var worker: Thread? = null

    override fun onAccessibilityEvent(e: AccessibilityEvent?) {}
    override fun onInterrupt() { running = false }

    override fun onServiceConnected() {
        prefs = getSharedPreferences("jjm", Context.MODE_PRIVATE)
        buildOverlay()
    }

    // ---------- overlay ----------
    private fun buildOverlay() {
        val wm = getSystemService(WINDOW_SERVICE) as WindowManager
        val box = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        startBtn = Button(this).apply {
            text = "▶"; textSize = 14f; minWidth = 0; minimumWidth = 0
            setOnClickListener { toggle(false) }
        }
        val dumpBtn = Button(this).apply {
            text = "🐞"; textSize = 14f; minWidth = 0; minimumWidth = 0
            setOnClickListener { dump() }
        }
        val contBtn = Button(this).apply {
            text = "⏭"; textSize = 14f; minWidth = 0; minimumWidth = 0
            setOnClickListener { toggle(true) }
        }
        box.addView(startBtn); box.addView(contBtn); box.addView(dumpBtn)
        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE, PixelFormat.TRANSLUCENT
        ).apply { gravity = Gravity.BOTTOM or Gravity.START; y = 160 }
        wm.addView(box, lp)
    }

    private fun say(s: String) { ui.post { Toast.makeText(this, s, Toast.LENGTH_LONG).show() } }

    private fun toggle(resume: Boolean) {
        if (running) { running = false; worker?.interrupt(); startBtn.text = "▶"; return }
        running = true; startBtn.text = "■"
        worker = Thread { runAll(resume) }.also {
            it.setUncaughtExceptionHandler { _, e ->
                running = false
                say("Crash: ${e.javaClass.simpleName} ${e.message}")
                ui.post { startBtn.text = "▶" }
            }
            it.start()
        }
    }

    private var doneSet: MutableSet<String> = HashSet()
    private val seenLocs = LinkedHashSet<String>()

    /** per spelling konjam maariyirundhaalum (1 letter) match */
    private fun similar(a: String, b: String): Boolean {
        if (a == b) return true
        if (a.length < 7 || b.length < 7 || abs(a.length - b.length) > 1) return false
        var i = 0; var j = 0; var diff = 0
        while (i < a.length && j < b.length) {
            if (a[i] == b[j]) { i++; j++ }
            else {
                diff++; if (diff > 1) return false
                if (a.length > b.length) i++ else if (b.length > a.length) j++ else { i++; j++ }
            }
        }
        diff += (a.length - i) + (b.length - j)
        return diff <= 1
    }

    // ---------- done list ----------
    private fun today() = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())
    private fun loadDone(): MutableSet<String> {
        if (prefs.getString("doneDate", "") != today()) {
            prefs.edit().remove("done").putString("doneDate", today()).apply()
        }
        return HashSet(prefs.getStringSet("done", emptySet()) ?: emptySet())
    }
    private fun saveDone(s: Set<String>) { prefs.edit().putStringSet("done", HashSet(s)).apply() }

    // ---------- helpers ----------
    private fun norm(s: String) = s.lowercase().replace(Regex("[^a-z0-9]"), "")
    /** speed setting: 0 slow, 1 normal (default), 2 fast */
    private fun spd(): Int = prefs.getInt("speed", 1)
    private fun swipeMs(): Long = when (spd()) { 0 -> 800L; 1 -> 650L; else -> 450L }
    private fun swipeFrac(): Float = when (spd()) { 0 -> 0.60f; 1 -> 0.55f; else -> 0.45f }

    private fun sleep(ms: Long) {
        val f = when (spd()) { 0 -> 1.0; 1 -> 0.8; else -> 0.55 }
        try { Thread.sleep((ms * f).toLong().coerceAtLeast(40L)) } catch (e: InterruptedException) { running = false }
    }

    private fun editDist(a: String, b: String): Int {
        val d = Array(a.length + 1) { IntArray(b.length + 1) }
        for (i in 0..a.length) d[i][0] = i
        for (j in 0..b.length) d[0][j] = j
        for (i in 1..a.length) for (j in 1..b.length) {
            val c = if (a[i - 1] == b[j - 1]) 0 else 1
            d[i][j] = minOf(d[i - 1][j] + 1, d[i][j - 1] + 1, d[i - 1][j - 1] + c)
        }
        return d[a.length][b.length]
    }

    /** manual list la irukkura ooru-a (spelling konjam vera irundhaalum) adaiyaalam kaana */
    private fun isManual(k: String, manual: Set<String>): Boolean = manual.any { m ->
        k == m || (k.length >= 7 && m.length >= 7 && (editDist(k, m) <= 2 || k.take(4) == m.take(4)))
    }

    private fun label(n: AccessibilityNodeInfo): String =
        (n.text?.toString() ?: n.contentDescription?.toString() ?: "").replace("\n", " ").trim()

    private fun nodes(): List<N> {
        val out = ArrayList<N>()
        fun walk(n: AccessibilityNodeInfo?, d: Int) {
            if (n == null || d > 60) return
            val t = label(n)
            if (t.isNotEmpty() && n.isVisibleToUser) {
                val r = Rect(); n.getBoundsInScreen(r); out.add(N(n, t, r))
            }
            for (i in 0 until n.childCount) walk(n.getChild(i), d + 1)
        }
        walk(rootInActiveWindow, 0)
        return out
    }

    private fun raw(): List<AccessibilityNodeInfo> {
        val out = ArrayList<AccessibilityNodeInfo>()
        fun walk(n: AccessibilityNodeInfo?, d: Int) {
            if (n == null || d > 60) return
            out.add(n)
            for (i in 0 until n.childCount) walk(n.getChild(i), d + 1)
        }
        walk(rootInActiveWindow, 0)
        return out
    }

    private fun has(l: List<N>, s: String) = l.any { it.text.contains(s, true) }

    private fun waitFor(timeout: Long, pred: (List<N>) -> Boolean): List<N>? {
        val end = System.currentTimeMillis() + timeout
        while (running && System.currentTimeMillis() < end) {
            val l = nodes()
            if (pred(l)) return l
            sleep(300)
        }
        return null
    }

    private fun tap(x0: Float, y0: Float, dur: Long = 60): Boolean {
        val dm = resources.displayMetrics
        val x = x0.coerceIn(2f, dm.widthPixels - 2f)
        val y = y0.coerceIn(2f, dm.heightPixels - 2f)
        val p = Path().apply { moveTo(x, y) }
        val g = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(p, 0, dur)).build()
        val ok = dispatchGesture(g, null, null)
        sleep(250)
        return ok
    }

    private fun click(n: N): Boolean {
        var c: AccessibilityNodeInfo? = n.node
        var i = 0
        while (c != null && i < 6) {
            if (c.isClickable && c.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return true
            c = c.parent; i++
        }
        return tap(n.r.centerX().toFloat(), n.r.centerY().toFloat())
    }

    private fun scroll(forward: Boolean): Boolean {
        val sc = raw().filter { it.isScrollable && it.isVisibleToUser }
        val t = sc.lastOrNull()
        if (t != null) {
            val a = if (forward) AccessibilityNodeInfo.ACTION_SCROLL_FORWARD else AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD
            if (t.performAction(a)) return true
        }
        val dm = resources.displayMetrics
        val x = dm.widthPixels / 2f
        val a = dm.heightPixels * 0.72f
        val b = dm.heightPixels * 0.35f
        val p = Path().apply { if (forward) { moveTo(x, a); lineTo(x, b) } else { moveTo(x, b); lineTo(x, a) } }
        val g = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(p, 0, 350)).build()
        val ok = dispatchGesture(g, null, null)
        sleep(500)
        return ok
    }

    /** dropdown popup kulla unmaiyana swipe gesture (accessibility scroll action popup la work aagala) */
    private fun scrollPopup(forward: Boolean, its: List<N>) {
        val dm = resources.displayMetrics
        val pr = popupRect()
        val top = pr?.top ?: (its.minOfOrNull { it.r.top } ?: 320)
        val bottom = pr?.bottom ?: (its.maxOfOrNull { it.r.bottom } ?: 1400)
        val h = (bottom - top).coerceAtLeast(400)
        val x = dm.widthPixels * 0.5f
        val ya = if (forward) bottom - h * 0.12f else top + h * 0.12f
        val yb = if (forward) ya - h * swipeFrac() else ya + h * swipeFrac()
        val y0 = ya.coerceIn(10f, dm.heightPixels - 10f)
        val y1 = yb.coerceIn(10f, dm.heightPixels - 10f)
        val p = Path().apply { moveTo(x, y0); lineTo(x, y1) }
        val g = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(p, 0, swipeMs())).build()
        dispatchGesture(g, null, null)
        sleep(1300)
    }

    /** list-ah sinna step (~30% screen) la scroll: card edge-la miss aagaadhu */
    private fun swipeList() {
        val dm = resources.displayMetrics
        val x = dm.widthPixels * 0.5f
        val y0 = dm.heightPixels * 0.70f
        val y1 = y0 - dm.heightPixels * 0.30f
        val p = Path().apply { moveTo(x, y0); lineTo(x, y1) }
        val g = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(p, 0, swipeMs() + 100)).build()
        dispatchGesture(g, null, null)
        sleep(1500)
    }

    private fun scrollTop() {
        var last = ""
        for (i in 0 until 15) {
            val sig = nodes().joinToString("|") { it.text }
            if (sig == last) break
            last = sig
            scroll(false); sleep(450)
        }
    }

    // ---------- main flow ----------
    private fun runAll(resume: Boolean) {
        try {
            val manual = (prefs.getString("manual", DEFAULT_MANUAL) ?: DEFAULT_MANUAL)
                .lines().map { norm(it) }.filter { it.isNotEmpty() }.toSet()
            val done = loadDone()
            doneSet = done
            var count = 0
            // habitation already select aagi irundha (▶ thattinaalum) adhula irundhu continue
            var first = resume || currentHabitation() != null
            var anchor: String? = null   // continue: indha habitation-ku APPURAM ulladhu mattum
            while (running) {
                val name: String?
                if (first) {
                    first = false
                    name = currentHabitation()
                    if (name == null) {
                        say("Select panna habitation kandupidikka mudiyala. Habitation select panna screen la 🐞 dump anuppunga"); break
                    }
                } else {
                    if (!goToEntry()) {
                        say("Home illa 'Select Habitation' screen la irundhu start pannunga"); break
                    }
                    name = pickHabitation(manual, done, anchor)
                    if (name == null) {
                        if (pickError != null) {
                            dump(true)
                            say("'$pickError' dropdown la select aagala (dump copy aachu, chat la paste pannunga)")
                        } else {
                            say("Mudinjuthu ✔  $count habitation local save. Ippo manual 3 pannitu Sync pannunga")
                        }
                        break
                    }
                }
                val nm: String = name ?: break
                anchor = norm(nm)
                ui.post { startBtn.text = "■ " + nm.take(5) }
                val r = process(nm)
                if (r == 0) {
                    dump(true)
                    say("$nm ku OHT kidaikala. Screen la paartha locations: ${seenLocs.take(12).joinToString(", ")}  (dump copy aachu, chat la paste pannunga)")
                    break
                }
                if (r < 0) {
                    dump(true)
                    say("$nm la error / stop  (dump copy aachu, chat la paste pannunga)")
                    break
                }
                done.add(norm(nm)); saveDone(done); count++
            }
        } catch (e: Throwable) {
            say("Error: ${e.javaClass.simpleName} ${e.message}")
        } finally {
            running = false
            ui.post { startBtn.text = "▶" }
        }
    }

    /** click panni, screen maarunatha check pannum; maarala na gesture tap try pannum */
    private fun clickUntil(finder: () -> N?, ok: (List<N>) -> Boolean, tries: Int = 3): Boolean {
        for (i in 0 until tries) {
            if (!running) return false
            val n = finder() ?: return ok(nodes())
            val cx = n.r.centerX().toFloat()
            val cy = n.r.centerY().toFloat()
            when (i) {
                0 -> click(n)
                1 -> tap(cx, cy)
                else -> tap(cx, cy, 180)
            }
            if (waitFor(2500, ok) != null) return true
        }
        return false
    }

    /** Ippo select aagi irukkura habitation per */
    private fun currentHabitation(): String? {
        var l = nodes()
        val onForm = l.any { it.text.equals("Daily water supply entry", true) && it.r.top < 320 }
        if (onForm && !has(l, "Is drinking water distributed")) { scrollTop(); l = nodes() }
        val isd = l.firstOrNull { it.text.contains("Is drinking water distributed", true) } ?: return null
        l.firstOrNull { it.text.startsWith("Select Habitation ", true) && it.text.length > 20 }?.let {
            return it.text.substring(18).trim()
        }
        val upd = l.firstOrNull { it.text.startsWith("Update daily", true) }
        val minTop = upd?.r?.bottom ?: 0
        val cands = l.filter {
            val k = norm(it.text)
            k.length > 2 && it.text.length > 3 && k !in stopWords &&
                it.r.top >= minTop - 5 && it.r.bottom <= isd.r.top + 5 &&
                !it.text.matches(Regex("\\d+")) &&
                !it.text.startsWith("Update daily", true) && !it.text.startsWith("Is drinking", true)
        }
        return cands.minByOrNull { it.r.top }?.text
    }

    /**
     * "Data has been saved on your phone successfully. Ok" popup. Dump la paartha padi dialog muzhuvadhum
     * oru clickable node (text: "...successfully. Ok", full screen). Adhanaala adhaiye ACTION_CLICK pannanum.
     */
    private fun dismissSavedPopup(): Boolean {
        fun gone() = waitFor(2000) { !has(it, "saved on your phone") } != null
        // 1) merged node-a (ilana adhoda parent) ACTION_CLICK
        for (i in 0 until 2) {
            val msg = nodes().firstOrNull { it.text.contains("saved on your phone", true) } ?: return true
            var c: AccessibilityNodeInfo? = msg.node
            var clicked = false
            var k = 0
            while (c != null && k < 6) {
                if (c.isClickable && c.performAction(AccessibilityNodeInfo.ACTION_CLICK)) { clicked = true; break }
                c = c.parent; k++
            }
            if (clicked && gone()) return true
        }
        // 2) "Ok" thani node-a irundha
        if (clickUntil({ nodes().firstOrNull { it.text.equals("Ok", true) } }, { !has(it, "saved on your phone") })) return true
        // 3) screen position: Ok button ~58% height, nadu
        val dm = resources.displayMetrics
        for (f in listOf(0.584f, 0.56f, 0.61f, 0.54f)) {
            if (!running) return false
            tap(dm.widthPixels / 2f, dm.heightPixels * f)
            if (gone()) return true
        }
        return false
    }

    /** Select Habitation screen ku poga: success popup Ok, home la "Daily water supply entry" card */
    private fun goToEntry(): Boolean {
        for (i in 0 until 14) {
            if (!running) return false
            val l = nodes()
            if (has(l, "saved on your phone")) {
                if (!dismissSavedPopup()) {
                    dump(true)
                    say("Ok popup click aagala (dump copy aachu, chat la paste pannunga)")
                    return false
                }
                sleep(1000); continue
            }
            if (has(l, "Select Habitation")) return true
            if (has(l, "Submit daily distribution reports") || has(l, "Our Services")) {
                val okCard = clickUntil(
                    {
                        val x = nodes()
                        x.firstOrNull { it.text.contains("Daily water supply entry", true) }
                            ?: x.firstOrNull { it.text.contains("Submit daily distribution reports", true) }
                    },
                    { has(it, "Select Habitation") }
                )
                if (okCard) return true
                scroll(true); sleep(600)
                continue
            }
            sleep(700)
        }
        return false
    }

    private val stopWords = setOf(
        "selecthabitation", "distributionentry", "dailywatersupplyentry",
        "yes", "no", "morning", "afternoon", "session", "watersource"
    )

    private var pickError: String? = null

    /** dropdown field la ippo select aagi irukkura per ("Select Habitation <name>") */
    private fun selectedName(l: List<N>): String? =
        l.firstOrNull { it.text.startsWith("Select Habitation ", true) && it.text.length > 20 }
            ?.text?.substring(18)?.trim()

    /** dropdown popup list-oda rect (page ScrollView thavira innoru scrollable irundha) */
    private fun popupRect(): Rect? {
        val sc = raw().filter { it.isScrollable && it.isVisibleToUser }
        if (sc.size < 2) return null
        val r = Rect(); sc.last().getBoundsInScreen(r)
        return r
    }

    /**
     * Dropdown la irundhu adutha habitation. anchor irundha, dropdown order la anchor-ku APPURAM ulla
     * habitation mattum edukkum (continue pannumbodhu mudhal-la irundhu thirumba start aagaadhu).
     */
    private fun pickHabitation(manual: Set<String>, done: Set<String>, anchor: String?): String? {
        pickError = null
        val trig = nodes().firstOrNull { it.text.startsWith("Select Habitation", true) } ?: return null
        click(trig); sleep(1000)

        val cardRe = Regex("(OHT|Sintex)/", RegexOption.IGNORE_CASE)
        fun items(): List<N> {
            val pr = popupRect()
            return nodes().filter {
                val k = norm(it.text)
                k.length > 3 && k !in stopWords && it.r.top >= 285 &&
                    !it.text.startsWith("Update daily", true) && !it.text.startsWith("Is drinking", true) &&
                    !it.text.startsWith("Select Habitation", true) &&
                    !cardRe.containsMatchIn(it.text) && !it.text.matches(Regex("\\d+")) &&
                    (pr == null || (it.r.centerX() in pr.left..pr.right && it.r.centerY() in pr.top..pr.bottom))
            }.sortedBy { it.r.top }
        }

        // popup list-a mela top ku kondu poga
        var prev = ""
        for (t in 0 until 6) {
            val cur = items().joinToString("|") { it.text }
            if (cur == prev) break
            prev = cur
            scrollPopup(false, items()); sleep(200)
        }

        var passed = anchor == null
        var last = ""
        var retried = false
        for (i in 0 until 40) {
            if (!running) return null
            val its = items()
            var pick: N? = null
            for (x in its) {
                val k = norm(x.text)
                if (!passed) { if (similar(k, anchor ?: "")) passed = true; continue }
                if (!done.any { similar(k, it) } && !isManual(k, manual)) { pick = x; break }
            }
            if (pick != null) {
                val t = pick.text
                var ok = false
                for (attempt in 0 until 3) {
                    val cx = pick.r.centerX().toFloat()
                    val cy = pick.r.centerY().toFloat()
                    when (attempt) {
                        0 -> click(pick)
                        1 -> tap(cx, cy)
                        else -> tap(cx, cy, 180)
                    }
                    // dropdown field la per maarinaal thaan select aachu
                    val w = waitFor(2500) { l ->
                        val sn = selectedName(l)
                        sn != null && similar(norm(sn), norm(t))
                    }
                    if (w != null) { ok = true; break }
                }
                if (!ok) { pickError = t; return null }
                sleep(500)
                return t
            }
            val sig = its.joinToString("|") { it.text }
            if (sig == last) {
                // swipe-kum list maaralaya? oru thadavai accessibility scroll action try, appuram mudivu
                if (!retried) { retried = true; scroll(true); sleep(800); continue }
                performGlobalAction(GLOBAL_ACTION_BACK); sleep(800)
                // anchor dropdown la kidaikala na anchor illaama thirumba try
                if (!passed) return pickHabitation(manual, done, null)
                return null
            }
            retried = false
            last = sig
            scrollPopup(true, its)
        }
        return null
    }

    private val ohtRe = Regex("OHT/[A-Za-z0-9/]+", RegexOption.IGNORE_CASE)

    private fun ohtMatches(l: List<N>, name: String): List<Pair<String, N>> {
        val nn = norm(name)
        val adds = l.filter { it.text.length <= 8 && it.text.contains("Add", true) }
        val res = ArrayList<Pair<String, N>>()
        val cardRe = Regex("(OHT|Sintex)/", RegexOption.IGNORE_CASE)
        val cardTops = l.filter { cardRe.containsMatchIn(it.text) }.map { it.r.top }.sorted()
        val detailTops = l.filter { it.text.contains("Water Supplied Details", true) }.map { it.r.top }
        for (id in l) {
            val m = ohtRe.find(id.text) ?: continue
            // already add aana card (Water Supplied Details kamikkum) skip
            val nextTop = cardTops.firstOrNull { it > id.r.top + 5 } ?: Int.MAX_VALUE
            if (detailTops.any { it > id.r.top && it < nextTop }) continue
            l.filter {
                it !== id && it.r.top > id.r.top && it.r.top - id.r.top < 170 &&
                    !cardRe.containsMatchIn(it.text) && !(it.text.length <= 8 && it.text.contains("Add", true)) &&
                    abs(it.r.left - id.r.left) < 24
            }.minByOrNull { it.r.top }?.let { seenLocs.add(it.text) }
            val locOk = similar(norm(id.text.substring(m.range.last + 1)), nn) ||
                l.any { it !== id && similar(norm(it.text), nn) && it.r.top >= id.r.top - 5 && it.r.top - id.r.top < 170 }
            if (!locOk) continue
            val add = adds.minByOrNull { abs(it.r.centerY() - id.r.centerY()) } ?: continue
            if (abs(add.r.centerY() - id.r.centerY()) > 220) continue
            // card full-a theriyanum: Add button screen kulla, app bar-ku keezha, bottom-ku mela
            val hMax = resources.displayMetrics.heightPixels - 200
            if (add.r.centerY() < 320 || add.r.centerY() > hMax || id.r.top < 285) continue
            res.add(Pair(m.value, add))
        }
        return res
    }

    /** returns number of OHT added (0 = none found), -1 = error */
    private fun process(name: String): Int {
        waitFor(8000) { has(it, "Is drinking water distributed") } ?: return -1
        seenLocs.clear()
        val yesOk = clickUntil(
            { nodes().firstOrNull { it.text.equals("Yes", true) } },
            { has(it, "Water source") }
        )
        if (!yesOk) return -1
        sleep(800)
        scrollTop()

        val added = HashSet<String>()
        // pass 0: sinna step swipe. pass 1 (onnum kidaikala na): full-page scroll
        for (pass in 0 until 2) {
            if (pass == 1) { if (added.isNotEmpty()) break; scrollTop() }
            var last = ""
            var stuck = 0
            for (iter in 0 until 120) {
                if (!running) return -1
                val l = nodes()
                val m = ohtMatches(l, name).firstOrNull { it.first !in added }
                if (m != null) {
                    added.add(m.first)
                    val mid = m.first
                    val opened = clickUntil(
                        { ohtMatches(nodes(), name).firstOrNull { it.first == mid }?.second },
                        { has(it, "Linked streets") }
                    )
                    if (!opened) return -1
                    sleep(800)
                    if (!handleDialog()) return -1
                    continue
                }
                if (l.isEmpty()) { sleep(700); continue }
                val sig = l.joinToString("|") { it.text }
                if (sig == last) { stuck++; if (stuck >= 4) break } else stuck = 0
                last = sig
                if (pass == 0) swipeList() else { scroll(true); sleep(800) }
            }
        }
        if (added.isEmpty()) return 0

        val subOk = clickUntil(
            { nodes().lastOrNull { it.text.equals("Submit", true) } },
            { has(it, "Save Locally") }
        )
        if (!subOk) return -1
        val saveOk = clickUntil(
            { nodes().firstOrNull { it.text.contains("Save Locally", true) } },
            { !has(it, "Save Locally") }
        )
        if (!saveOk) return -1
        // local save aanadhum udane done list la serkkum (stop aanaalum thirumba seyyaadhu)
        doneSet.add(norm(name)); saveDone(doneSet)
        sleep(1200)
        // "Data has been saved on your phone" -> Ok -> Home -> Daily water supply entry
        if (!goToEntry()) return -1
        return added.size
    }

    private fun handleDialog(): Boolean {
        waitFor(8000) { has(it, "Linked streets") } ?: return false
        sleep(500)
        nodes().firstOrNull { it.text.contains("more than 60", true) }?.let { click(it); sleep(500) }

        val sa = nodes().firstOrNull { it.text.equals("Select All", true) }
        if (sa != null) {
            click(sa); sleep(600)
            val boxes = raw().filter { it.isCheckable && it.isVisibleToUser }
            if (boxes.isNotEmpty() && boxes.none { it.isChecked }) {
                tap(sa.r.left - 25f, sa.r.centerY().toFloat()); sleep(500)
            }
        }

        // neraiya street irundha resource row keezha irukkum -> dialog scroll panni radio theriyura varaikum
        for (k in 0 until 8) {
            val lb = nodes().firstOrNull { it.text.contains("Linked Primary Water Resource", true) }
            if (lb != null && findRadio(lb) != null) break
            scroll(true); sleep(500)
        }
        for (attempt in 0 until 4) {
            if (!running) return false
            val lab = nodes().firstOrNull { it.text.contains("Linked Primary Water Resource", true) }
            if (lab != null) selectResource(lab, attempt)
            val sub = nodes().lastOrNull { it.text.equals("Submit", true) } ?: return false
            click(sub); sleep(1200)
            // dialog close aanaa success; illana "Select Primary Water Resource" warning -> adutha method
            if (waitFor(2500) { !has(it, "Linked streets") } != null) { sleep(500); return true }
        }
        return false
    }

    private fun findRadio(lab: N): AccessibilityNodeInfo? {
        val sw = resources.displayMetrics.widthPixels
        val subN = nodes().lastOrNull { it.text.equals("Submit", true) }
        var best: AccessibilityNodeInfo? = null
        var bestTop = Int.MAX_VALUE
        for (n in raw()) {
            if (!n.isClickable || !n.isVisibleToUser || label(n).isNotEmpty()) continue
            if ((n.className?.toString() ?: "").contains("ImageView")) continue
            val r = Rect(); n.getBoundsInScreen(r)
            if (r.top < lab.r.bottom) continue
            if (subN != null && r.bottom > subN.r.top) continue
            if (r.width() > sw * 0.2 || r.left < sw * 0.6) continue
            if (r.top < bestTop) { bestTop = r.top; best = n }
        }
        return best
    }

    /** attempt 0: node click, 1: radio center gesture, 2: row text gesture, 3: long gesture on radio */
    private fun selectResource(lab: N, attempt: Int) {
        val sw = resources.displayMetrics.widthPixels
        val radio = findRadio(lab)
        val rr = Rect()
        radio?.getBoundsInScreen(rr)
        val row = nodes().filter { it.r.top >= lab.r.bottom && it.text.contains("(") }
            .minByOrNull { it.r.top }
        val rx = if (radio != null) rr.centerX().toFloat() else (row?.r?.right ?: sw) - sw * 0.053f
        val ry = if (radio != null) rr.centerY().toFloat() else (row?.r?.top ?: lab.r.bottom + 100) + sw * 0.07f
        when (attempt) {
            0 -> if (radio == null || !radio.performAction(AccessibilityNodeInfo.ACTION_CLICK)) tap(rx, ry)
            1 -> tap(rx, ry)
            2 -> tap(((row?.r?.left ?: 100) + sw * 0.35f), ry)
            else -> tap(rx, ry, 180)
        }
        sleep(700)
    }

    // ---------- debug ----------
    private fun dump(quiet: Boolean = false) {
        val sb = StringBuilder()
        for (n in raw()) {
            val r = Rect(); n.getBoundsInScreen(r)
            sb.append("${n.className} | t='${n.text}' | d='${n.contentDescription}' | click=${n.isClickable} chk=${n.isCheckable}/${n.isChecked} scroll=${n.isScrollable} | $r\n")
        }
        val cm = getSystemService(CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText("dump", sb.toString()))
        if (!quiet) say("Screen dump clipboard la copy aachu")
    }
}
