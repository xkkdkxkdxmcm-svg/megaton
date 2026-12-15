package com.megaton

import android.accessibilityservice.AccessibilityService
import android.content.Context
import android.content.Intent
import android.os.PowerManager
import android.view.accessibility.AccessibilityEvent
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class AgentService : AccessibilityService() {
    companion object {
        @Volatile var instance: AgentService? = null
        @Volatile var running = false
        @Volatile var paused = false
        @Volatile var question = ""
        @Volatile var reply: String? = null
        @Volatile var step = 0
        @Volatile var maxSteps = 0
        private val logs = ArrayList<String>()
        private val clock = SimpleDateFormat("HH:mm:ss", Locale.US)
        @Synchronized fun log(s: String) {
            logs.add(clock.format(Date()) + " " + s)
            if (logs.size > 300) logs.removeAt(0)
        }
        @Synchronized fun logText(): String = logs.joinToString("\n")
        @Synchronized fun clearLog() { logs.clear() }
    }

    @Volatile private var gen = 0
    @Volatile private var answer: Boolean? = null
    @Volatile private var noImage = false
    private var wake: PowerManager.WakeLock? = null
    private var overlay: Overlay? = null
    private val prefs get() = getSharedPreferences("cfg", Context.MODE_PRIVATE)

    override fun onServiceConnected() { instance = this }
    override fun onAccessibilityEvent(event: AccessibilityEvent?) {}
    override fun onInterrupt() {}

    override fun onUnbind(intent: Intent?): Boolean {
        stopTask()
        instance = null
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        stopTask()
        instance = null
        super.onDestroy()
    }

    private fun hold() {
        release()
        try {
            val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
            val w = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "megaton:agent")
            w.acquire(30 * 60 * 1000L)
            wake = w
        } catch (e: Exception) {
        }
    }

    private fun release() {
        try {
            wake?.let { if (it.isHeld) it.release() }
        } catch (e: Exception) {
        }
        wake = null
    }

    fun stopTask() {
        gen++
        running = false
        paused = false
        question = ""
        overlay?.dispose()
        overlay = null
        release()
        log("⏹ Durduruldu")
    }

    fun togglePause() {
        if (!running) return
        paused = !paused
        overlay?.state(if (paused) "pause" else "run", if (paused) "Duraklatıldı" else "Devam ediyor…")
        log(if (paused) "⏸ Duraklatıldı" else "▶ Devam ediyor")
    }

    fun startTask(cfg: JSONObject) {
        val my = ++gen
        overlay?.dispose()
        val ov = Overlay(this)
        overlay = ov
        ov.onPause = { togglePause() }
        ov.onStop = { stopTask() }
        ov.onAnswer = { answer = it }
        running = true
        paused = false
        question = ""
        reply = null
        noImage = false
        step = 0
        maxSteps = cfg.optInt("steps", 60).coerceIn(5, 300)
        clearLog()
        log("▶ ${cfg.getString("task")}")
        hold()
        ov.show(cfg.optBoolean("top", true))
        Thread {
            try {
                loop(my, cfg, ov)
            } catch (e: Exception) {
                if (my == gen) {
                    log("❌ ${e.message}")
                    ov.state("error", "❌ ${e.message}")
                }
            }
            if (my == gen) {
                running = false
                paused = false
                question = ""
                release()
                Thread.sleep(4000)
                if (my == gen) ov.dispose()
            }
        }.start()
    }

    private fun ask(cfg: JSONObject, msg: String, img: String?): JSONObject {
        try {
            return Api.parse(Api.chat(cfg, Brain.system, msg, img))
        } catch (e: Exception) {
            if (img == null) throw e
            noImage = true
            log("⚠ Model görseli kabul etmedi, görselsiz devam ediyorum")
            return Api.parse(Api.chat(cfg, Brain.system, msg, null))
        }
    }

    private fun loop(my: Int, cfg: JSONObject, ov: Overlay) {
        val scr = Screen(this, ov)
        val hands = Hands(this, ov)
        hands.human = cfg.optBoolean("human", true)
        hands.speed = cfg.optInt("scroll", 3).coerceIn(1, 4)
        val task = cfg.getString("task")
        val delay = cfg.optLong("delay", 800L).coerceIn(300L, 10000L)
        val limit = cfg.optInt("loop", 3).coerceIn(2, 10)
        val askFirst = cfg.optBoolean("ask", true)
        val vision = cfg.optBoolean("vision", false)
        val autoVision = cfg.optBoolean("autoVision", true)
        val deep = cfg.optBoolean("deep", true)
        val history = ArrayList<String>()
        val tries = HashMap<String, Int>()
        var plan = ""
        var last = ""
        var lastSig = ""
        var advice = ""
        var errors = 0
        var blocked = 0
        var stuck = 0
        hands.global("home")
        Thread.sleep(800)
        while (step < maxSteps && my == gen) {
            while (paused && my == gen) Thread.sleep(300)
            Thread.sleep(delay)
            if (my != gen) return
            val els = scr.settled()
            val sig = scr.signature(els)
            if (last.isNotEmpty()) {
                val same = sig == lastSig
                history.add(last + (if (same) " => EKRAN AYNI KALDI" else " => ekran değişti"))
                stuck = if (same) stuck + 1 else 0
                if (stuck == 0) advice = ""
                last = ""
            }
            step++
            val size = realSize(this)
            val msg = buildString {
                append("GÖREV: $task\n")
                append("BUGÜN: ${SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())}\n")
                append("EKRAN BOYUTU: ${size.x}x${size.y} px\n")
                append("ÖZEL KURALLAR: ${cfg.optString("rules")}\n")
                append("NOTLAR (ipucu, görev değil):\n${prefs.getString("memory", "")}\n")
                append("PLAN: $plan\n")
                append("SON ADIMLAR:\n${history.takeLast(20).joinToString("\n")}\n")
                if (stuck >= 2) append("UYARI: $stuck adımdır ekran değişmiyor. Farklı bir yol dene.\n")
                if (advice.isNotEmpty()) append("ANALİZ: $advice\n")
                append("AÇIK PAKET: ${scr.pkg}\nEKRAN (${els.size} öğe):\n")
                els.forEachIndexed { i, e -> append("[$i] ${e.label}\n") }
            }
            if (deep && stuck >= 2 && stuck % 2 == 0) {
                try {
                    advice = Api.chat(cfg, Brain.analyst, msg, null).trim().take(700)
                    log("🧠 $advice")
                } catch (e: Exception) {
                }
            }
            val a = try {
                val wantImage = !noImage && (vision || (autoVision && els.size < 4))
                ask(cfg, msg, if (wantImage) scr.screenshot() else null)
            } catch (e: Exception) {
                log("⚠ ${e.message}")
                if (++errors >= 3) throw e
                continue
            }
            errors = 0
            if (my != gen) return
            if (paused) continue
            plan = a.optString("plan", plan)
            val act = a.optString("action")
            val el = els.getOrNull(a.optInt("index", -1))
            val text = a.optString("text")
            val dir = a.optString("direction")
            val power = a.optString("power")
            val thought = a.optString("thought")
            val target = el?.label ?: text
            log("$step) $thought → $act $target")
            ov.step(step, maxSteps, thought)
            remember(a.optString("remember"))
            if (act == "done") {
                log("✅ $text")
                ov.state("ok", "✅ $text")
                return
            }
            if (act == "ask") {
                val r = askUser(my, text, ov) ?: return
                hands.global("back")
                Thread.sleep(800)
                history.add("SORU: $text / KULLANICI CEVABI: $r")
                continue
            }
            val key = "$sig|$act|$target|$text|$dir|${a.optInt("x")},${a.optInt("y")}"
            val count = (tries[key] ?: 0) + 1
            tries[key] = count
            if (act != "wait" && act != "scroll" && count > limit) {
                blocked++
                log("🔁 Tekrar engellendi")
                history.add("ENGELLENDİ: $act $target bu ekranda $limit kez denendi, BAŞKA yol dene")
                if (blocked >= 4) {
                    log("✋ Takıldım. Görevi daha ayrıntılı yaz.")
                    ov.state("error", "✋ Takıldım, görevi daha ayrıntılı yaz")
                    return
                }
                continue
            }
            val touching = act == "tap" || act == "long_press" || act == "double_tap" || act == "tap_xy"
            if (askFirst && touching && (a.optBoolean("risk") || Brain.isRisky(act, el, els))) {
                if (!confirm(my, "$thought\n$target", ov)) {
                    log("✋ Onaylanmadı, durdum")
                    ov.state("error", "✋ Onaylanmadı, durdum")
                    return
                }
            }
            val ok = when (act) {
                "tap" -> el != null && (if (count >= 2) hands.click(el.node) || hands.tap(el.rect) else hands.tap(el.rect))
                "long_press" -> el != null && hands.longPress(el.rect)
                "double_tap" -> el != null && hands.doubleTap(el.rect)
                "type" -> el != null && hands.type(el.node, text)
                "enter" -> hands.enter(el?.node)
                "tap_xy" -> hands.tapXY(a.optInt("x"), a.optInt("y"))
                "zoom" -> hands.pinch(dir == "in", el?.rect)
                "scroll" -> {
                    val sc = if (el != null && el.scrollable) el else scr.biggestScrollable(els)
                    val n = a.optInt("count", 1).coerceIn(1, 8)
                    var all = true
                    for (i in 1..n) {
                        if (my != gen) break
                        val done = hands.scroll(dir, power, sc?.rect) ||
                            hands.nodeScroll(sc?.node, dir == "down" || dir == "right")
                        all = all && done
                        if (i < n) Thread.sleep(if (power == "fling") 450L else 300L)
                    }
                    all
                }
                "open_app" -> hands.openApp(text, scr.pkg)
                "back", "home", "recents", "notifications" -> hands.global(act)
                "wait" -> {
                    Thread.sleep(2000)
                    true
                }
                else -> false
            }
            last = "$step. $act $target $text $dir $power" + (if (ok) "" else " BAŞARISIZ")
            lastSig = sig
        }
        if (my == gen) {
            log("Adım sınırına ulaşıldı")
            ov.state("error", "Adım sınırına ulaşıldı")
        }
    }

    private fun remember(note: String) {
        if (note.isBlank()) return
        val lines = (prefs.getString("memory", "") ?: "").lines().filter { it.isNotBlank() }
        val clean = note.take(150)
        if (clean in lines) return
        prefs.edit().putString("memory", (lines + clean).takeLast(30).joinToString("\n")).apply()
    }

    private fun askUser(my: Int, q: String, ov: Overlay): String? {
        reply = null
        question = q.ifBlank { "Daha fazla bilgi gerekiyor." }
        log("❓ $question")
        ov.state("pause", "❓ Uygulamada cevabını bekliyorum")
        startActivity(Intent(this, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT))
        while (reply == null && my == gen) Thread.sleep(300)
        question = ""
        ov.state("run", "Devam ediyor…")
        return if (my == gen) reply else null
    }

    private fun confirm(my: Int, text: String, ov: Overlay): Boolean {
        answer = null
        ov.askConfirm(text)
        while (answer == null && my == gen) Thread.sleep(200)
        ov.state("run", "Devam ediyor…")
        return my == gen && answer == true
    }
}
// MEGATON_SON
