package hu.ohma.varazserdo

import android.content.Context
import kotlin.math.roundToLong

/**
 * A hangoskönyv felépítése: 7 kötet, kötetenként 10 perces mp3-darabok (hang/mix/k{kötet}_{darab}.mp3).
 * A lejátszási lista mind az 57 darabot egymás után tartalmazza, így a kötetek folyamatosan követik egymást.
 */
object Book {
    const val VOLUMES = 7
    private const val CHUNK_SEC = 600.05

    /** Darabok száma kötetenként (1. kötet = 0. elem). */
    private val counts = intArrayOf(7, 7, 8, 10, 8, 9, 8)

    /** Az utolsó darab hossza másodpercben kötetenként. */
    private val lastSec = doubleArrayOf(213.34, 168.91, 494.06, 205.34, 136.98, 484.56, 450.47)

    fun chunks(vol: Int) = counts[vol - 1]

    fun chunkSec(vol: Int, i: Int): Double = if (i == counts[vol - 1] - 1) lastSec[vol - 1] else CHUNK_SEC

    fun volumeSec(vol: Int): Double = (0 until chunks(vol)).sumOf { chunkSec(vol, it) }

    /** A kötet első darabjának helye a teljes lejátszási listában. */
    fun firstIndex(vol: Int): Int = (1 until vol).sumOf { counts[it - 1] }

    val total: Int get() = counts.sum()

    fun uri(vol: Int, i: Int) = "asset:///hang/mix/k${vol}_${i.toString().padStart(2, '0')}.mp3"

    /** Lejátszási lista-index → (kötet, darab a kötetben). */
    fun locate(global: Int): Pair<Int, Int> {
        var rest = global
        for (v in 1..VOLUMES) {
            if (rest < counts[v - 1]) return v to rest
            rest -= counts[v - 1]
        }
        return VOLUMES to counts[VOLUMES - 1] - 1
    }

    /** Hely a kötetben másodpercben. */
    fun volumePos(vol: Int, chunk: Int, posMs: Long): Double =
        (0 until chunk).sumOf { chunkSec(vol, it) } + posMs / 1000.0

    /** Másodperc a kötetben → (darab, ms a darabban). */
    fun seekTarget(vol: Int, sec: Double): Pair<Int, Long> {
        var rest = sec.coerceIn(0.0, volumeSec(vol) - 1.0)
        for (i in 0 until chunks(vol)) {
            val len = chunkSec(vol, i)
            if (rest < len || i == chunks(vol) - 1) return i to (rest * 1000).roundToLong()
            rest -= len
        }
        return 0 to 0L
    }

    fun fmt(sec: Double): String {
        val s = sec.toLong().coerceAtLeast(0)
        val h = s / 3600
        val m = (s % 3600) / 60
        val r = s % 60
        return if (h > 0) "%d:%02d:%02d".format(h, m, r) else "%d:%02d".format(m, r)
    }
}

/** Kötetenként megjegyzi, hol tartasz a hangoskönyvben. */
object Progress {
    private fun prefs(c: Context) = c.getSharedPreferences("ohma", Context.MODE_PRIVATE)

    fun save(c: Context, global: Int, posMs: Long) {
        val (vol, chunk) = Book.locate(global)
        prefs(c).edit().putString("pos_$vol", "$chunk:$posMs").putInt("last_vol", vol).apply()
    }

    /** (darab a kötetben, ms a darabban) – alapból a kötet eleje. */
    fun load(c: Context, vol: Int): Pair<Int, Long> {
        val raw = prefs(c).getString("pos_$vol", null) ?: return 0 to 0L
        val p = raw.split(":")
        val chunk = p.getOrNull(0)?.toIntOrNull() ?: 0
        val ms = p.getOrNull(1)?.toLongOrNull() ?: 0L
        return if (chunk in 0 until Book.chunks(vol)) chunk to ms else 0 to 0L
    }

    fun lastVolume(c: Context): Int = prefs(c).getInt("last_vol", 1).coerceIn(1, Book.VOLUMES)
}
