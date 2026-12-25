package dj.nidaa.tv

import android.content.Context
import android.net.Uri
import android.webkit.WebResourceResponse
import androidx.webkit.WebViewAssetLoader
import java.io.ByteArrayInputStream
import java.io.IOException
import java.io.InputStream

/**
 * Version AUTONOME : l'écran web Nidaa est intégré dans l'APK (dossier assets/www).
 * Il est servi à l'adresse https://appassets.androidplatform.net/ sans jamais toucher internet.
 * Toute autre adresse (Supabase, météo, etc.) est refusée : les données arrivent uniquement par clé USB.
 */
object LocalSite {
    const val HOST = "appassets.androidplatform.net"
    const val URL = "https://$HOST/"

    fun loader(context: Context): WebViewAssetLoader =
        WebViewAssetLoader.Builder()
            .setDomain(HOST)
            .addPathHandler("/", SiteHandler(context.applicationContext))
            .build()

    /** Réponse vide renvoyée pour tout ce qui n'est pas l'écran intégré. */
    fun blocked(): WebResourceResponse =
        WebResourceResponse("text/plain", "utf-8", 403, "Hors ligne", mapOf("Access-Control-Allow-Origin" to "*"), ByteArrayInputStream(ByteArray(0)))

    fun isLocal(uri: Uri): Boolean = uri.host.equals(HOST, ignoreCase = true)

    private class SiteHandler(private val context: Context) : WebViewAssetLoader.PathHandler {
        override fun handle(path: String): WebResourceResponse? {
            var p = path.substringBefore('?').substringBefore('#').trimStart('/')
            if (p.isEmpty()) p = "index.html"
            // Pas de service worker dans la version autonome : tout est déjà dans l'APK.
            if (p == "sw.js" || p.startsWith("workbox-")) return notFound()
            val stream = open(p)
            if (stream == null) {
                // Route de l'application (ex. /pair) : on renvoie la page ; un fichier manquant : 404.
                val last = p.substringAfterLast('/')
                return if (last.contains('.')) notFound() else page("index.html")
            }
            return respond(p, stream)
        }

        /** Écran téléchargé par « Mettre à jour par internet » (filesDir/www) en priorité, sinon celui de l'APK. */
        private fun open(p: String): InputStream? {
            if (!p.contains("..")) {
                val f = java.io.File(OnlineUpdate.localDir(context), p)
                if (f.isFile) return try { java.io.FileInputStream(f) } catch (e: IOException) { null }
            }
            return try { context.assets.open("www/$p") } catch (e: IOException) { null }
        }

        private fun page(p: String): WebResourceResponse? = open(p)?.let { respond(p, it) }

        private fun respond(p: String, stream: InputStream): WebResourceResponse {
            val mime = mimeOf(p)
            val text = mime.startsWith("text/") || mime.contains("javascript") || mime.contains("json") || mime.contains("svg")
            val r = WebResourceResponse(mime, if (text) "utf-8" else null, stream)
            r.responseHeaders = mapOf("Cache-Control" to "no-cache", "Access-Control-Allow-Origin" to "*")
            return r
        }

        private fun notFound(): WebResourceResponse =
            WebResourceResponse("text/plain", "utf-8", 404, "Not Found", emptyMap(), ByteArrayInputStream(ByteArray(0)))

        private fun mimeOf(p: String): String = when (p.substringAfterLast('.', "").lowercase()) {
            "html" -> "text/html"
            "js", "mjs" -> "application/javascript"
            "css" -> "text/css"
            "json", "webmanifest" -> "application/json"
            "svg" -> "image/svg+xml"
            "png" -> "image/png"
            "jpg", "jpeg" -> "image/jpeg"
            "webp" -> "image/webp"
            "woff2" -> "font/woff2"
            "woff" -> "font/woff"
            "ttf" -> "font/ttf"
            "mp3" -> "audio/mpeg"
            "wav" -> "audio/wav"
            "ogg" -> "audio/ogg"
            else -> "application/octet-stream"
        }
    }
}
