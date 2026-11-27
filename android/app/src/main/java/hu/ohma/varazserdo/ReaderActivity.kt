package hu.ohma.varazserdo

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.google.common.util.concurrent.ListenableFuture

/**
 * Teljes képernyős lapozható könyv + hangoskönyv-vezérlő.
 * A hang a PlaybackService-ben szól, ezért kilépés után és kikapcsolt képernyővel is megy tovább.
 */
class ReaderActivity : Activity() {
    private lateinit var web: WebView
    private lateinit var panel: LinearLayout
    private lateinit var handle: TextView
    private lateinit var title: TextView
    private lateinit var seek: SeekBar
    private lateinit var playBtn: Button
    private lateinit var speedBtn: Button
    private lateinit var errorView: TextView
    private lateinit var zoom: ZoomLayout
    private lateinit var zoomReset: TextView

    private var future: ListenableFuture<MediaController>? = null
    private var player: MediaController? = null
    private var dragging = false
    private val ui = Handler(Looper.getMainLooper())
    private val speeds = floatArrayOf(1f, 1.15f, 1.3f, 1.5f, 0.85f)
    private var speedIdx = 0
    private var pendingVolume = 0
    private var pendingAutoplay = false

    private val tick = object : Runnable {
        override fun run() {
            refresh()
            ui.postDelayed(this, 500)
        }
    }

    @SuppressLint("SetJavaScriptEnabled", "ClickableViewAccessibility")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        if (Build.VERSION.SDK_INT >= 28) {
            window.attributes.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }

        val root = FrameLayout(this).apply { setBackgroundColor(Color.BLACK) }

        web = WebView(this).apply {
            setBackgroundColor(Color.WHITE)
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.mediaPlaybackRequiresUserGesture = false
            settings.useWideViewPort = true
            settings.loadWithOverviewMode = true
            settings.builtInZoomControls = false
            settings.displayZoomControls = false
            settings.mixedContentMode = android.webkit.WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
            webChromeClient = WebChromeClient()
            webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                    val s = request.url.scheme
                    if (s == "http" || s == "https") return false
                    try { startActivity(Intent(Intent.ACTION_VIEW, request.url)) } catch (_: Exception) {}
                    return true
                }

                override fun onPageFinished(view: WebView, url: String) {
                    errorView.visibility = View.GONE
                }

                override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
                    if (request.isForMainFrame) errorView.visibility = View.VISIBLE
                }
            }
        }
        // a könyv egy nagyítható, pásztázható keretben van
        zoom = ZoomLayout(this)
        zoom.addView(web, FrameLayout.LayoutParams(-1, -1))
        root.addView(zoom, FrameLayout.LayoutParams(-1, -1))

        errorView = TextView(this).apply {
            text = "Nincs internetkapcsolat, ezért a lapozható könyv most nem tölthető be.\n\nA hangoskönyv ettől még offline is szól – nyisd meg lent a 🎧 gombbal."
            setTextColor(Color.WHITE)
            textSize = 17f
            gravity = Gravity.CENTER
            setPadding(48, 48, 48, 48)
            setBackgroundColor(Color.parseColor("#1d251b"))
            visibility = View.GONE
        }
        root.addView(errorView, FrameLayout.LayoutParams(-1, -1))

        buildPanel()
        buildHandle()
        val lpPanel = FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM)
        root.addView(panel, lpPanel)
        val lpHandle = FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.END)
        root.addView(handle, lpHandle)
        zoomReset = TextView(this).apply {
            text = "⤢ 100%"
            textSize = 15f
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            setPadding(dp(14), dp(8), dp(14), dp(8))
            background = roundBg(Color.parseColor("#CC3f6b35"), 20)
            visibility = View.GONE
            contentDescription = "Nagyítás vissza"
            setOnClickListener { zoom.reset() }
        }
        val lpZoom = FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.START)
        root.addView(zoomReset, lpZoom)
        zoom.onZoomChanged = { sc -> zoomReset.visibility = if (sc > 1.01f) View.VISIBLE else View.GONE }

        // a kijelző szélén (kamera-kivágás, sávok) ne takarjon ki semmit a vezérlő
        ViewCompat.setOnApplyWindowInsetsListener(root) { _, insets ->
            val b = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            lpPanel.setMargins(b.left, 0, b.right, b.bottom)
            panel.layoutParams = lpPanel
            lpHandle.setMargins(0, 0, b.right + 16, b.bottom + 16)
            handle.layoutParams = lpHandle
            lpZoom.setMargins(b.left + dp(12), b.top + dp(12), 0, 0)
            zoomReset.layoutParams = lpZoom
            WindowInsetsCompat.CONSUMED
        }
        setContentView(root)
        hideBars()

        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
        }

        connect()
        handleIntent(intent)
        // induláskor röviden látszik a vezérlő, hogy tudd, hol van
        setPanel(true)
        ui.postDelayed({ if (player?.isPlaying != true) return@postDelayed; setPanel(false) }, 4000)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIntent(intent)
    }

    private fun handleIntent(i: Intent) {
        val url = i.getStringExtra(EXTRA_URL)
        if (url != null && web.url != url) web.loadUrl(url)
        pendingVolume = i.getIntExtra(EXTRA_VOLUME, 0)
        pendingAutoplay = i.getBooleanExtra(EXTRA_AUTOPLAY, false)
        applyPending()
    }

    /** Ha a kért kötet nem az, ami éppen szól, oda ugrik, ahol abbahagytad. */
    private fun applyPending() {
        val p = player ?: return
        val vol = pendingVolume
        if (vol in 1..Book.VOLUMES) {
            val (curVol, _) = Book.locate(p.currentMediaItemIndex)
            if (curVol != vol) {
                val (chunk, ms) = Progress.load(this, vol)
                p.seekTo(Book.firstIndex(vol) + chunk, ms)
            }
            if (pendingAutoplay) p.play()
        }
        pendingVolume = 0
        pendingAutoplay = false
    }

    private fun connect() {
        val token = SessionToken(this, ComponentName(this, PlaybackService::class.java))
        val f = MediaController.Builder(this, token).buildAsync()
        future = f
        f.addListener({
            try {
                val c = f.get()
                player = c
                c.addListener(object : Player.Listener {
                    override fun onEvents(player: Player, events: Player.Events) = refresh()
                })
                c.setPlaybackSpeed(speeds[speedIdx])
                applyPending()
                refresh()
            } catch (_: Exception) {
                title.text = "A hangoskönyv most nem érhető el."
            }
        }, ContextCompat.getMainExecutor(this))
    }

    // ---------------------------------------------------------------- UI

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private fun roundBg(color: Int, radiusDp: Int) = GradientDrawable().apply {
        setColor(color)
        cornerRadius = dp(radiusDp).toFloat()
    }

    private fun ctl(label: String, onClick: () -> Unit) = Button(this).apply {
        text = label
        textSize = 20f
        isAllCaps = false
        setTextColor(Color.WHITE)
        background = roundBg(Color.parseColor("#3f6b35"), 28)
        minWidth = dp(52)
        minimumWidth = dp(52)
        minHeight = dp(48)
        minimumHeight = dp(48)
        setPadding(dp(8), 0, dp(8), 0)
        setOnClickListener { onClick() }
    }

    private fun buildPanel() {
        panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#EE141a13"))
                val r = dp(18).toFloat()
                cornerRadii = floatArrayOf(r, r, r, r, 0f, 0f, 0f, 0f)
            }
            setPadding(dp(14), dp(10), dp(14), dp(10))
            visibility = View.GONE
        }
        title = TextView(this).apply {
            setTextColor(Color.WHITE)
            textSize = 15f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER_HORIZONTAL
            text = "Hangoskönyv"
        }
        seek = SeekBar(this).apply {
            max = 1000
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(s: SeekBar, p: Int, fromUser: Boolean) {
                    if (fromUser) showTime(p / 1000.0)
                }
                override fun onStartTrackingTouch(s: SeekBar) { dragging = true }
                override fun onStopTrackingTouch(s: SeekBar) {
                    dragging = false
                    val c = player ?: return
                    val vol = Book.locate(c.currentMediaItemIndex).first
                    val sec = s.progress / 1000.0 * Book.volumeSec(vol)
                    val (chunk, ms) = Book.seekTarget(vol, sec)
                    c.seekTo(Book.firstIndex(vol) + chunk, ms)
                }
            })
        }
        playBtn = ctl("▶") { togglePlay() }
        speedBtn = ctl("1×") {
            speedIdx = (speedIdx + 1) % speeds.size
            player?.setPlaybackSpeed(speeds[speedIdx])
            refresh()
        }
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }
        fun gap() = View(this).apply { layoutParams = LinearLayout.LayoutParams(dp(8), 1) }
        row.addView(ctl("⏮") { skipVolume(-1) })
        row.addView(gap())
        row.addView(ctl("−30") { skipBy(-30_000) })
        row.addView(gap())
        row.addView(playBtn)
        row.addView(gap())
        row.addView(ctl("+30") { skipBy(30_000) })
        row.addView(gap())
        row.addView(ctl("⏭") { skipVolume(1) })
        row.addView(gap())
        row.addView(speedBtn)
        row.addView(gap())
        row.addView(ctl("▾") { setPanel(false) })

        panel.addView(title)
        panel.addView(seek, LinearLayout.LayoutParams(-1, -2))
        panel.addView(row, LinearLayout.LayoutParams(-1, -2))
    }

    private fun buildHandle() {
        handle = TextView(this).apply {
            text = "🎧"
            textSize = 24f
            gravity = Gravity.CENTER
            background = roundBg(Color.parseColor("#CC3f6b35"), 30)
            layoutParams = FrameLayout.LayoutParams(dp(56), dp(56))
            setOnClickListener { setPanel(true) }
            contentDescription = "Hangoskönyv"
        }
    }

    private fun setPanel(show: Boolean) {
        panel.visibility = if (show) View.VISIBLE else View.GONE
        handle.visibility = if (show) View.GONE else View.VISIBLE
        if (show) {
            ui.removeCallbacks(tick)
            ui.post(tick)
        } else {
            ui.removeCallbacks(tick)
        }
        hideBars()
    }

    // ---------------------------------------------------------------- hang

    private fun togglePlay() {
        val c = player ?: return
        if (c.isPlaying) c.pause() else c.play()
    }

    private fun skipBy(ms: Long) {
        val c = player ?: return
        c.seekTo((c.currentPosition + ms).coerceAtLeast(0))
        // darabhatáron túl a következő/előző darabba lép a lejátszó maga
    }

    private fun skipVolume(delta: Int) {
        val c = player ?: return
        val cur = Book.locate(c.currentMediaItemIndex).first
        val target = (cur + delta).coerceIn(1, Book.VOLUMES)
        if (target == cur) {
            if (delta < 0) c.seekTo(Book.firstIndex(cur), 0)
            return
        }
        Progress.save(this, c.currentMediaItemIndex, c.currentPosition)
        val (chunk, ms) = Progress.load(this, target)
        c.seekTo(Book.firstIndex(target) + chunk, ms)
    }

    private fun showTime(sec: Double) {
        val c = player ?: return
        val vol = Book.locate(c.currentMediaItemIndex).first
        title.text = "$vol. kötet · ${Book.fmt(sec * Book.volumeSec(vol))} / ${Book.fmt(Book.volumeSec(vol))}"
    }

    private fun refresh() {
        val c = player ?: return
        if (c.mediaItemCount == 0) return
        val (vol, chunk) = Book.locate(c.currentMediaItemIndex)
        val total = Book.volumeSec(vol)
        val pos = Book.volumePos(vol, chunk, c.currentPosition)
        playBtn.text = if (c.isPlaying) "⏸" else "▶"
        speedBtn.text = "${speeds[speedIdx].toString().removeSuffix("0").removeSuffix(".")}×".replace(".", ",")
        if (!dragging) {
            seek.progress = (pos / total * 1000).toInt().coerceIn(0, 1000)
            title.text = "$vol. kötet · ${Book.fmt(pos)} / ${Book.fmt(total)}"
        }
    }

    // ---------------------------------------------------------------- teljes képernyő

    private fun hideBars() {
        val c = WindowCompat.getInsetsController(window, window.decorView)
        c.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        c.hide(WindowInsetsCompat.Type.systemBars())
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) hideBars()
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (panel.visibility == View.VISIBLE) setPanel(false)
        else if (web.canGoBack()) web.goBack()
        else finish()
    }

    override fun onResume() {
        super.onResume()
        web.onResume()
        if (panel.visibility == View.VISIBLE) ui.post(tick)
    }

    override fun onPause() {
        ui.removeCallbacks(tick)
        web.onPause()
        super.onPause()
    }

    override fun onDestroy() {
        ui.removeCallbacksAndMessages(null)
        future?.let { MediaController.releaseFuture(it) }
        player = null
        web.destroy()
        super.onDestroy()
    }

    companion object {
        const val EXTRA_URL = "url"
        const val EXTRA_VOLUME = "volume"
        const val EXTRA_AUTOPLAY = "autoplay"
    }
}
