package dj.nidaa.tv

import android.content.Context
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/**
 * Mise à jour PAR INTERNET de l'écran autonome, uniquement quand l'utilisateur la demande
 * (réglages → « Mettre à jour par internet », box branchée quelques minutes sur un partage de connexion).
 *
 * 1. Données de la mosquée : RPC Supabase `screen_offline_bundle(mosque, k)` avec la clé reçue par clé USB.
 * 2. Écran : dernière version publiée sur Cloudflare (index.html + JS + CSS), adaptée au mode autonome
 *    et rangée dans filesDir/www (prioritaire sur l'écran intégré à l'APK, voir LocalSite).
 * En dehors de ce bouton, l'application ne se connecte jamais.
 */
object OnlineUpdate {
    const val SUPABASE_URL = "https://rwqkzlqjyupaaspdxlfl.supabase.co"
    // Clé publique « anon » (déjà présente dans l'écran web public) : ne donne accès qu'aux fonctions publiques.
    const val SUPABASE_ANON = "eyJhbGciOiJIUzI1NiIsInR5cCI6IkpXVCJ9.eyJpc3MiOiJzdXBhYmFzZSIsInJlZiI6InJ3cWt6bHFqeXVwYWFzcGR4bGZsIiwicm9sZSI6ImFub24iLCJpYXQiOjE3OTEwMTEyODksImV4cCI6MjEwNjU4NzI4OX0.xUlg--cgIJe8v_x7ZTsm6pDhFP96QXRhXRb0VIovw_o"
    const val SCREEN_URL = "https://nidaamosquee.med-souldan2.workers.dev/"

    private const val PREFS = "nidaa_online"

    // ---------------------------------------------------------------- clé de mise à jour (vient du fichier .nidaa)

    /** Mémorise la mosquée et sa clé à chaque import (clé USB ou internet). */
    fun rememberFrom(context: Context, nidaaJson: String) {
        try {
            val root = JSONObject(nidaaJson)
            val bundle = root.optJSONObject("bundle") ?: root
            val key = bundle.optString("offlineKey", "")
            val mosque = bundle.optJSONObject("mosque")?.optString("id", "") ?: ""
            if (mosque.isNotEmpty()) {
                val e = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString("mosque", mosque)
                if (key.length >= 32) e.putString("key", key)
                e.apply()
            }
        } catch (e: Exception) { }
    }

    fun hasKey(context: Context): Boolean {
        val p = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        return !p.getString("mosque", null).isNullOrEmpty() && !p.getString("key", null).isNullOrEmpty()
    }

    // ---------------------------------------------------------------- 1. données de la mosquée

    class Data(val nidaaJson: String, val serverTimeMs: Long)

    fun fetchData(context: Context): Data {
        val p = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val mosque = p.getString("mosque", null) ?: throw IllegalStateException("no_key")
        val key = p.getString("key", null) ?: throw IllegalStateException("no_key")
        val body = JSONObject().put("mosque", mosque).put("k", key).toString()
        val text = http("$SUPABASE_URL/rest/v1/rpc/screen_offline_bundle", body)
        val bundle = JSONObject(text)
        if (!bundle.has("mosque")) throw IllegalStateException("bad_bundle")
        val server = try {
            val f = java.text.SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss", java.util.Locale.US).apply { timeZone = java.util.TimeZone.getTimeZone("UTC") }
            f.parse(bundle.optString("serverTime").take(19))?.time ?: 0L
        } catch (e: Exception) { 0L }
        val wrapped = JSONObject()
            .put("format", "nidaa-screen").put("v", 1)
            .put("exportedAt", bundle.optString("generatedAt"))
            .put("source", "internet")
            .put("bundle", bundle)
        return Data(wrapped.toString(), server)
    }

    // ---------------------------------------------------------------- 2. version de l'écran

    fun localDir(context: Context) = File(context.filesDir, "www")

    fun hasDownloadedScreen(context: Context) = File(localDir(context), "index.html").isFile

    fun resetScreen(context: Context) { localDir(context).deleteRecursively() }

    /** Télécharge l'écran publié sur Cloudflare. Renvoie true si une nouvelle version a été installée. */
    fun updateScreen(context: Context): Boolean {
        var html = http(SCREEN_URL + "index.html", null)
        val js = Regex("/assets/(index-[A-Za-z0-9_-]+\\.js)").find(html)?.groupValues?.get(1) ?: throw IllegalStateException("bad_index")
        val css = Regex("/assets/(index-[A-Za-z0-9_-]+\\.css)").find(html)?.groupValues?.get(1)
        val cur = File(localDir(context), "assets/$js")
        if (cur.isFile) return false // déjà à jour
        if (!hasDownloadedScreen(context) && assetExists(context, "www/assets/$js")) return false // identique à l'APK

        var jsText = http(SCREEN_URL + "assets/" + js, null)
        // Contrôles : écran Nidaa complet et compatible clé USB
        if (jsText.length < 200_000 || !jsText.contains("__NIDAA_IMPORT")) throw IllegalStateException("bad_screen")
        jsText = jsText.replace("\"serviceWorker\"in navigator", "false")
        val cssText = css?.let { http(SCREEN_URL + "assets/" + it, null) }

        html = html.replace(Regex("<link rel=\"manifest\"[^>]*>"), "")
        if (!html.contains("/autonome.js")) {
            html = html.replace("<script src=\"/config.js\"></script>", "<script src=\"/config.js\"></script><script src=\"/autonome.js\"></script>")
        }

        val next = File(context.filesDir, "www-next")
        next.deleteRecursively()
        File(next, "assets").mkdirs()
        File(next, "assets/$js").writeText(jsText, Charsets.UTF_8)
        if (css != null && cssText != null) File(next, "assets/$css").writeText(cssText, Charsets.UTF_8)
        File(next, "index.html").writeText(html, Charsets.UTF_8)
        val dir = localDir(context)
        dir.deleteRecursively()
        if (!next.renameTo(dir)) throw IllegalStateException("write_failed")
        return true
    }

    private fun assetExists(context: Context, path: String): Boolean =
        try { context.assets.open(path).close(); true } catch (e: Exception) { false }

    // ---------------------------------------------------------------- HTTP

    private fun http(url: String, jsonBody: String?): String {
        val c = URL(url).openConnection() as HttpURLConnection
        try {
            c.connectTimeout = 15_000
            c.readTimeout = 45_000
            c.setRequestProperty("Cache-Control", "no-cache")
            if (url.startsWith(SUPABASE_URL)) {
                c.setRequestProperty("apikey", SUPABASE_ANON)
                c.setRequestProperty("Authorization", "Bearer $SUPABASE_ANON")
            }
            if (jsonBody != null) {
                c.requestMethod = "POST"
                c.doOutput = true
                c.setRequestProperty("Content-Type", "application/json")
                c.outputStream.use { it.write(jsonBody.toByteArray(Charsets.UTF_8)) }
            }
            val code = c.responseCode
            val stream = if (code in 200..299) c.inputStream else c.errorStream
            val text = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() } ?: ""
            if (code !in 200..299) {
                val msg = try { JSONObject(text).optString("message", "") } catch (e: Exception) { "" }
                throw IllegalStateException(if (code == 404 && url.contains("/rpc/")) "no_function" else if (msg.isNotEmpty()) msg else "HTTP $code")
            }
            return text
        } finally {
            c.disconnect()
        }
    }
}
