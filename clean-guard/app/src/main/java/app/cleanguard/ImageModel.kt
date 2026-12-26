package app.cleanguard

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.util.Log
import org.tensorflow.lite.Interpreter
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.channels.FileChannel
import kotlin.math.ceil

/** Runs the open-source NSFW picture classifier on the phone. Pictures are never saved or sent. */
class ImageModel(context: Context) {
    private val net = context.assets.openFd("nsfw.tflite").use { fd ->
        fd.createInputStream().channel.use {
            Interpreter(it.map(FileChannel.MapMode.READ_ONLY, fd.startOffset, fd.declaredLength), Interpreter.Options().setNumThreads(2))
        }
    }
    private val input = ByteBuffer.allocateDirect(SIDE * SIDE * 3 * 4).order(ByteOrder.nativeOrder())
    private val output = arrayOf(FloatArray(5)) // drawings, hentai, neutral, porn, sexy
    private val tile = Bitmap.createBitmap(SIDE, SIDE, Bitmap.Config.ARGB_8888)
    private val canvas = Canvas(tile)
    private val paint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val pixels = IntArray(SIDE * SIDE)

    /** True if any part of the [screen] looks explicit. Stops at the first hit. */
    fun isExplicit(screen: Bitmap, strict: Boolean): Boolean {
        val small = shrink(screen)
        val hit = tiles(small.width, small.height, strict).any { area ->
            val scores = classify(small, area)
            // To see scores while tuning: adb shell setprop log.tag.CleanGuard DEBUG
            if (Log.isLoggable("CleanGuard", Log.DEBUG)) Log.d("CleanGuard", "$area ${scores.joinToString { "%.2f".format(it) }}")
            explicit(scores, strict)
        }
        if (small !== screen) small.recycle()
        return hit
    }

    /**
     * Halve the picture until it is near the model's input size. Halving averages neighbouring
     * pixels; shrinking a sharp phone screen in one step would skip most of them and hurt accuracy.
     */
    private fun shrink(screen: Bitmap): Bitmap {
        var b = screen
        while (minOf(b.width, b.height) / 2 >= 360) {
            val half = Bitmap.createScaledBitmap(b, b.width / 2, b.height / 2, true)
            if (b !== screen) b.recycle()
            b = half
        }
        return b
    }

    private fun classify(screen: Bitmap, area: Rect): FloatArray {
        canvas.drawBitmap(screen, area, Rect(0, 0, SIDE, SIDE), paint)
        tile.getPixels(pixels, 0, SIDE, 0, 0, SIDE, SIDE)
        input.rewind()
        for (p in pixels) {
            input.putFloat((p shr 16 and 0xff) / 255f).putFloat((p shr 8 and 0xff) / 255f).putFloat((p and 0xff) / 255f)
        }
        input.rewind()
        net.run(input, output)
        return output[0]
    }

    fun close() = net.close()

    companion object {
        const val SIDE = 224

        fun explicit(s: FloatArray, strict: Boolean): Boolean {
            val porn = s[1] + s[3]
            return if (strict) porn > 0.6f || porn + s[4] > 0.85f else porn > 0.8f
        }

        /** The whole screen, overlapping squares along its long side, and in strict mode a finer grid for thumbnails. */
        fun tiles(w: Int, h: Int, strict: Boolean): List<Rect> {
            val out = ArrayList<Rect>()
            out += Rect(0, 0, w, h)
            fun grid(side: Int) {
                fun starts(len: Int): List<Int> {
                    if (len <= side) return listOf(0)
                    val n = ceil((len - side) / (side * 0.6)).toInt()
                    return (0..n).map { (len - side) * it / n }
                }
                for (y in starts(h)) for (x in starts(w)) out += Rect(x, y, x + side, y + side)
            }
            grid(minOf(w, h))
            if (strict) grid(minOf(w, h) * 55 / 100)
            return out
        }
    }
}
