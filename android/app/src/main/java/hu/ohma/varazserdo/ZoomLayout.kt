package hu.ohma.varazserdo

import android.content.Context
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.ViewConfiguration
import android.widget.FrameLayout
import kotlin.math.abs

/**
 * Nagyítható, pásztázható keret a könyv körül – akkor is működik, ha a könyv oldala maga tiltja a nagyítást.
 *  - két ujj: nagyítás (1–5×), az ujjak közötti pont helyben marad
 *  - nagyítva egy ujjal húzva: pásztázás
 *  - dupla koppintás: 2,5× oda, ahová koppintottál / vissza az egész oldalra
 *  - nagyítás nélkül minden érintés a könyvé (lapozás, gombok)
 */
class ZoomLayout(ctx: Context) : FrameLayout(ctx) {
    var scale = 1f
        private set
    private var tx = 0f
    private var ty = 0f
    private val slop = ViewConfiguration.get(ctx).scaledTouchSlop
    private var downX = 0f
    private var downY = 0f
    private var lastX = 0f
    private var lastY = 0f

    /** Minden nagyításváltozáskor hívódik (pl. a „vissza 100%-ra” gomb megjelenítéséhez). */
    var onZoomChanged: ((Float) -> Unit)? = null

    private val scaler = ScaleGestureDetector(ctx, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
        override fun onScale(d: ScaleGestureDetector): Boolean {
            zoomAt(scale * d.scaleFactor, d.focusX, d.focusY)
            return true
        }
    })

    private val taps = GestureDetector(ctx, object : GestureDetector.SimpleOnGestureListener() {
        override fun onDoubleTap(e: MotionEvent): Boolean {
            if (scale > 1.05f) reset() else zoomAt(2.5f, e.x, e.y)
            return true
        }
    })

    fun reset() {
        scale = 1f; tx = 0f; ty = 0f
        apply()
    }

    private fun zoomAt(newScale: Float, fx: Float, fy: Float) {
        val s = newScale.coerceIn(1f, 5f)
        // a fókuszpont alatti tartalom maradjon az ujjak alatt
        val cx = (fx - tx) / scale
        val cy = (fy - ty) / scale
        scale = s
        tx = fx - cx * s
        ty = fy - cy * s
        apply()
    }

    private fun panBy(dx: Float, dy: Float) {
        tx += dx; ty += dy
        apply()
    }

    private fun apply() {
        tx = tx.coerceIn(width - width * scale, 0f)
        ty = ty.coerceIn(height - height * scale, 0f)
        for (i in 0 until childCount) getChildAt(i).apply {
            pivotX = 0f; pivotY = 0f
            scaleX = scale; scaleY = scale
            translationX = tx; translationY = ty
        }
        onZoomChanged?.invoke(scale)
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        reset()
    }

    override fun onInterceptTouchEvent(ev: MotionEvent): Boolean {
        scaler.onTouchEvent(ev)
        taps.onTouchEvent(ev)
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = ev.x; downY = ev.y; lastX = ev.x; lastY = ev.y
            }
            MotionEvent.ACTION_POINTER_DOWN -> {
                lastX = ev.getX(0); lastY = ev.getY(0)
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                if (scale > 1.01f && (abs(ev.x - downX) > slop || abs(ev.y - downY) > slop)) {
                    lastX = ev.x; lastY = ev.y
                    return true
                }
            }
        }
        return false
    }

    override fun onTouchEvent(ev: MotionEvent): Boolean {
        scaler.onTouchEvent(ev)
        taps.onTouchEvent(ev)
        when (ev.actionMasked) {
            MotionEvent.ACTION_MOVE -> {
                if (!scaler.isInProgress && ev.pointerCount == 1 && scale > 1.01f) panBy(ev.x - lastX, ev.y - lastY)
                lastX = ev.x; lastY = ev.y
            }
            MotionEvent.ACTION_POINTER_UP -> {
                val keep = if (ev.actionIndex == 0) 1 else 0
                lastX = ev.getX(keep); lastY = ev.getY(keep)
            }
        }
        return true
    }
}
