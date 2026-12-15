package com.megaton

import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

object Api {
    fun chat(cfg: JSONObject, system: String, user: String, image: String?): String {
        val content: Any = if (image == null) user else JSONArray()
            .put(JSONObject().put("type", "text").put("text", user))
            .put(JSONObject().put("type", "image_url")
                .put("image_url", JSONObject().put("url", "data:image/jpeg;base64,$image")))
        val effort = cfg.optString("think", "off")
        val body = JSONObject()
            .put("model", cfg.getString("model"))
            .put("temperature", cfg.optDouble("temp", 0.2))
            .put("max_tokens", if (effort == "off") 1500 else 6000)
            .put("messages", JSONArray()
                .put(JSONObject().put("role", "system").put("content", system))
                .put(JSONObject().put("role", "user").put("content", content)))
        if (effort != "off") body.put("reasoning", JSONObject().put("effort", effort))
        val c = URL(cfg.getString("url")).openConnection() as HttpURLConnection
        try {
            c.requestMethod = "POST"
            c.doOutput = true
            c.connectTimeout = 30000
            c.readTimeout = 120000
            c.setRequestProperty("Authorization", "Bearer " + cfg.getString("key"))
            c.setRequestProperty("Content-Type", "application/json")
            c.setRequestProperty("X-Title", "Megaton")
            c.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
            val code = c.responseCode
            val stream = if (code < 300) c.inputStream else c.errorStream
            val res = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() } ?: ""
            if (code >= 300) throw Exception("API $code: ${res.take(300)}")
            val json = JSONObject(res)
            val err = json.optJSONObject("error")
            if (err != null) throw Exception("API: ${err.optString("message", err.toString()).take(300)}")
            return json.getJSONArray("choices").getJSONObject(0)
                .getJSONObject("message").optString("content", "")
        } finally {
            c.disconnect()
        }
    }

    fun parse(reply: String): JSONObject {
        val from = reply.indexOf('{')
        val to = reply.lastIndexOf('}')
        if (from < 0 || to < from) throw Exception("Model JSON vermedi: ${reply.take(150)}")
        return JSONObject(reply.substring(from, to + 1))
    }
}
// MEGATON_SON
