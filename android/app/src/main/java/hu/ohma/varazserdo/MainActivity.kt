package hu.ohma.varazserdo

import android.annotation.SuppressLint
import android.content.Intent
import android.content.res.AssetFileDescriptor
import android.content.res.Configuration
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.webkit.JavascriptInterface
import android.webkit.MimeTypeMap
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import android.app.Activity
import android.widget.FrameLayout
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import java.io.FileInputStream
import java.io.FileNotFoundException
import java.io.InputStream
import java.nio.ByteBuffer

/**
 * A Varázserdő Kalandjai játék: a weboldal teljes egészében az appban van (offline is megy),
 * a „Mesemondó-zug” könyvei innen nyílnak teljes képernyős olvasóban hangoskönyvvel.
 */
class MainActivity : Activity() {
    private lateinit var web: WebView

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val night = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
        val bg = if (night) Color.parseColor("#141a13") else Color.parseColor("#eef0e2")

        WindowCompat.setDecorFitsSystemWindows(window, false)
        WindowCompat.getInsetsController(window, window.decorView).isAppearanceLightStatusBars = !night
        WindowCompat.getInsetsController(window, window.decorView).isAppearanceLightNavigationBars = !night

        val root = FrameLayout(this).apply { setBackgroundColor(bg) }
        web = WebView(this).apply {
            setBackgroundColor(bg)
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.mediaPlaybackRequiresUserGesture = false
            settings.allowFileAccess = false
            settings.allowContentAccess = false
            settings.setSupportZoom(false)
            addJavascriptInterface(Bridge(), "OhmaApp")
            webViewClient = AppClient()
        }
        root.addView(web, FrameLayout.LayoutParams(-1, -1))
        setContentView(root)

        // a rendszersávok és a kamera-kivágás alatt ne csússzon a tartalom
        ViewCompat.setOnApplyWindowInsetsListener(root) { v, insets ->
            val b = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            v.setPadding(b.left, b.top, b.right, b.bottom)
            WindowInsetsCompat.CONSUMED
        }

        if (savedInstanceState != null) web.restoreState(savedInstanceState) else web.loadUrl(START_URL)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        web.saveState(outState)
    }

    override fun onResume() {
        super.onResume()
        web.onResume()
    }

    override fun onPause() {
        web.onPause()
        super.onPause()
    }

    override fun onDestroy() {
        web.destroy()
        super.onDestroy()
    }

    inner class Bridge {
        /** A lapozható könyv megnyitása teljes képernyőn, a kötet hangoskönyvével. */
        @JavascriptInterface
        fun openReader(url: String, volume: Int, autoplay: Boolean) {
            if (!(url.startsWith("https://") || url.startsWith("http://"))) return
            runOnUiThread {
                startActivity(
                    Intent(this@MainActivity, ReaderActivity::class.java)
                        .putExtra(ReaderActivity.EXTRA_URL, url)
                        .putExtra(ReaderActivity.EXTRA_VOLUME, volume.coerceIn(1, Book.VOLUMES))
                        .putExtra(ReaderActivity.EXTRA_AUTOPLAY, autoplay)
                )
            }
        }
    }

    private inner class AppClient : WebViewClient() {
        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
            val u = request.url
            if (u.host == HOST) return false
            // minden külső link (pl. Google Drive PDF) a böngészőben nyílik
            try {
                startActivity(Intent(Intent.ACTION_VIEW, u))
            } catch (_: Exception) {
            }
            return true
        }

        override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
            val u = request.url
            if (u.host != HOST) return null
            var name = Uri.decode(u.path ?: "/").trimStart('/')
            if (name.isEmpty()) name = "index.html"
            return serve(name, request.requestHeaders["Range"])
        }
    }

    /** A saját „szerver”: az assets mappából szolgál ki mindent, az mp3-akat tekerhetően (Range). */
    private fun serve(name: String, range: String?): WebResourceResponse {
        val mime = mimeOf(name)
        try {
            if (name.endsWith(".mp3")) {
                val afd = assets.openFd(name)
                val total = afd.length
                var start = 0L
                var end = total - 1
                var partial = false
                val m = range?.let { Regex("bytes=(\\d*)-(\\d*)").matchEntire(it.trim()) }
                if (m != null) {
                    val a = m.groupValues[1]
                    val b = m.groupValues[2]
                    if (a.isNotEmpty()) {
                        start = a.toLong()
                        if (b.isNotEmpty()) end = minOf(b.toLong(), total - 1)
                    } else if (b.isNotEmpty()) {
                        start = maxOf(0L, total - b.toLong())
                    }
                    partial = start in 0..end
                    if (!partial) {
                        start = 0; end = total - 1
                    }
                }
                val len = end - start + 1
                val headers = HashMap<String, String>()
                headers["Accept-Ranges"] = "bytes"
                headers["Content-Length"] = len.toString()
                headers["Access-Control-Allow-Origin"] = "*"
                if (partial) headers["Content-Range"] = "bytes $start-$end/$total"
                return WebResourceResponse(
                    mime, null, if (partial) 206 else 200, if (partial) "Partial Content" else "OK",
                    headers, RangeStream(afd, start, len)
                )
            }
            val enc = if (mime.startsWith("text/") || mime.endsWith("javascript")) "utf-8" else null
            return WebResourceResponse(mime, enc, assets.open(name))
        } catch (_: FileNotFoundException) {
            return WebResourceResponse("text/plain", "utf-8", 404, "Not Found", emptyMap(), "".byteInputStream())
        } catch (_: Exception) {
            return WebResourceResponse("text/plain", "utf-8", 500, "Error", emptyMap(), "".byteInputStream())
        }
    }

    private fun mimeOf(name: String): String {
        val ext = name.substringAfterLast('.', "").lowercase()
        return when (ext) {
            "html", "htm" -> "text/html"
            "js" -> "text/javascript"
            "css" -> "text/css"
            "json" -> "application/json"
            "mp3" -> "audio/mpeg"
            else -> MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext) ?: "application/octet-stream"
        }
    }

    /** Az APK-ban lévő mp3 egy szakasza; pozíciós olvasással, hogy a párhuzamos lejátszások ne zavarják egymást. */
    private class RangeStream(private val afd: AssetFileDescriptor, start: Long, private var remaining: Long) : InputStream() {
        private val ch = FileInputStream(afd.fileDescriptor).channel
        private var pos = afd.startOffset + start

        override fun read(): Int {
            val one = ByteArray(1)
            return if (read(one, 0, 1) <= 0) -1 else one[0].toInt() and 0xff
        }

        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (remaining <= 0) return -1
            val n = minOf(len.toLong(), remaining).toInt()
            val r = ch.read(ByteBuffer.wrap(b, off, n), pos)
            if (r <= 0) return -1
            pos += r
            remaining -= r
            return r
        }

        override fun close() {
            try { ch.close() } catch (_: Exception) {}
            try { afd.close() } catch (_: Exception) {}
        }
    }

    companion object {
        const val HOST = "appassets.androidplatform.net"
        const val START_URL = "https://$HOST/index.html"
    }
}
