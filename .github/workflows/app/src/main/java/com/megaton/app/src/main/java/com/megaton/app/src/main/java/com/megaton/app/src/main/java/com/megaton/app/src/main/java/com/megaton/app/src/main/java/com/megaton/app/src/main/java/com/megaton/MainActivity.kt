package com.megaton

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebView
import org.json.JSONObject

class MainActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val web = WebView(this)
        web.settings.javaScriptEnabled = true
        web.webChromeClient = WebChromeClient()
        web.addJavascriptInterface(Bridge(), "Android")
        web.loadUrl("file:///android_asset/index.html")
        setContentView(web)
    }

    inner class Bridge {
        private val prefs get() = getSharedPreferences("cfg", Context.MODE_PRIVATE)

        @JavascriptInterface
        fun load(): String = prefs.getString("cfg", "{}") ?: "{}"

        @JavascriptInterface
        fun save(json: String) {
            prefs.edit().putString("cfg", json).apply()
        }

        @JavascriptInterface
        fun memory(): String = prefs.getString("memory", "") ?: ""

        @JavascriptInterface
        fun setMemory(text: String) {
            prefs.edit().putString("memory", text).apply()
        }

        @JavascriptInterface
        fun start(json: String): String {
            save(json)
            val s = AgentService.instance ?: return "Önce ekran iznini aç."
            s.startTask(JSONObject(json))
            return ""
        }

        @JavascriptInterface
        fun pause() {
            AgentService.instance?.togglePause()
        }

        @JavascriptInterface
        fun stop() {
            AgentService.instance?.stopTask()
        }

        @JavascriptInterface
        fun reply(text: String) {
            AgentService.reply = text
        }

        @JavascriptInterface
        fun test(json: String) {
            save(json)
            AgentService.log("🔌 Bağlantı deneniyor...")
            Thread {
                val msg = try {
                    "✅ Model cevap verdi: " +
                        Api.chat(JSONObject(json), "Kısa cevap ver.", "Merhaba de.", null).take(80)
                } catch (e: Exception) {
                    "❌ ${e.message}"
                }
                AgentService.log(msg)
            }.start()
        }

        @JavascriptInterface
        fun state(): String = JSONObject()
            .put("ready", AgentService.instance != null)
            .put("running", AgentService.running)
            .put("paused", AgentService.paused)
            .put("question", AgentService.question)
            .put("step", AgentService.step)
            .put("max", AgentService.maxSteps)
            .put("log", AgentService.logText())
            .toString()

        @JavascriptInterface
        fun openAccess() {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        }

        @JavascriptInterface
        fun copy(text: String) {
            runOnUiThread {
                val c = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                c.setPrimaryClip(ClipData.newPlainText("log", text))
            }
        }
    }
}
// MEGATON_SON
