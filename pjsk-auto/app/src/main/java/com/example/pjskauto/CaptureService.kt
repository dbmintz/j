// Kotlin, CaptureService.kt, foreground service: MediaProjection capture + per-lane note detection
package com.example.pjskauto

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.PointF
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.Image
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.util.DisplayMetrics
import android.util.Log
import java.io.File
import kotlin.math.abs

class CaptureService : Service() {
    companion object {
        const val ACTION_STOP = "stop"
        const val EXTRA_CODE = "code"
        const val EXTRA_DATA = "data"
        private const val CH = "pjsk_auto"
        private const val TAG = "PjskAuto"
    }

    private var projection: MediaProjection? = null
    private var display: VirtualDisplay? = null
    private var reader: ImageReader? = null
    private var worker: Thread? = null
    @Volatile private var running = false

    override fun onBind(i: Intent?): IBinder? = null

    override fun onStartCommand(i: Intent?, flags: Int, startId: Int): Int {
        if (i?.action == ACTION_STOP) { shutdown(); stopSelf(); return START_NOT_STICKY }
        if (running) return START_NOT_STICKY
        val data: Intent? = i?.getParcelableExtra(EXTRA_DATA)
        val code = i?.getIntExtra(EXTRA_CODE, 0) ?: 0
        if (data == null) { stopSelf(); return START_NOT_STICKY }

        goForeground()
        val mgr = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        projection = mgr.getMediaProjection(code, data).also {
            it.registerCallback(object : MediaProjection.Callback() {
                override fun onStop() { shutdown(); stopSelf() }
            }, Handler(Looper.getMainLooper()))
        }
        running = true
        worker = Thread({ runLoop() }, "pjsk-detect").also { it.start() }
        return START_NOT_STICKY
    }

    private fun goForeground() {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CH, "Auto-player", NotificationManager.IMPORTANCE_LOW))
        val stop = PendingIntent.getService(
            this, 0, Intent(this, CaptureService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE
        )
        val n = Notification.Builder(this, CH)
            .setContentTitle("PJSK Auto running")
            .setSmallIcon(android.R.drawable.ic_media_play)
            .addAction(Notification.Action.Builder(null, "Stop", stop).build())
            .build()
        if (Build.VERSION.SDK_INT >= 29)
            startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)
        else startForeground(1, n)
    }

    private fun realMetrics(): DisplayMetrics {
        val dm = DisplayMetrics()
        val d = (getSystemService(Context.DISPLAY_SERVICE) as DisplayManager).getDisplay(0)
        @Suppress("DEPRECATION") d.getRealMetrics(dm)
        return dm
    }

    private fun runLoop() {
        try {
            val cfg = Config.load(getExternalFilesDir(null)!!)
            // Wait until the screen is landscape (switch to the game after pressing Start).
            var dm = realMetrics()
            while (running && dm.widthPixels <= dm.heightPixels) { Thread.sleep(250); dm = realMetrics() }
            if (!running) return
            val w = dm.widthPixels; val h = dm.heightPixels
            val rd = ImageReader.newInstance(w, h, PixelFormat.RGBA_8888, 2)
            reader = rd
            display = projection!!.createVirtualDisplay(
                "pjsk", w, h, dm.densityDpi, DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                rd.surface, null, null
            )
            detect(rd, cfg, w, h)
        } catch (e: Exception) {
            Log.e(TAG, "loop failed", e)
        } finally {
            shutdown(); stopSelf()
        }
    }

    private fun detect(rd: ImageReader, cfg: Config, w: Int, h: Int) {
        val n = Config.LANES
        val base = Array(n) { FloatArray(3) }
        var baseInit = false
        val active = BooleanArray(n)
        val lastTap = LongArray(n)
        val tapPts = List(n) { PointF(cfg.tapX[it] * w, cfg.tapY * h) }
        val sx = IntArray(n) { (cfg.sampleX[it] * w).toInt() }
        val sy = (cfg.sampleY * h).toInt()
        val t0 = System.currentTimeMillis()
        var dumped = cfg.dumpFrameAfterMs <= 0
        val cur = FloatArray(3)

        while (running) {
            val img = rd.acquireLatestImage()
            if (img == null) { Thread.sleep(1); continue }
            try {
                val plane = img.planes[0]
                val buf = plane.buffer
                val rs = plane.rowStride; val ps = plane.pixelStride
                val now = System.currentTimeMillis()
                val hits = ArrayList<PointF>(n)
                for (i in 0 until n) {
                    avgPatch(buf, rs, ps, sx[i], sy, cfg.patchW, cfg.patchH, w, h, cur)
                    if (!baseInit) { System.arraycopy(cur, 0, base[i], 0, 3); continue }
                    val dist = abs(cur[0] - base[i][0]) + abs(cur[1] - base[i][1]) + abs(cur[2] - base[i][2])
                    if (!active[i]) {
                        if (dist > cfg.threshold && now - lastTap[i] > cfg.cooldownMs) {
                            active[i] = true; lastTap[i] = now; hits.add(tapPts[i])
                        } else for (c in 0..2) base[i][c] += (cur[c] - base[i][c]) * 0.05f
                    } else if (dist < cfg.threshold * 0.5f) active[i] = false
                }
                baseInit = true
                if (hits.isNotEmpty()) TapService.instance?.tap(hits, cfg.tapMs)
                if (!dumped && now - t0 >= cfg.dumpFrameAfterMs) { dumped = true; dump(img, cfg, w, h) }
            } finally { img.close() }
        }
    }

    // RGBA_8888 plane: bytes are R,G,B,A per pixel; rowStride may exceed w*4.
    private fun avgPatch(
        buf: java.nio.ByteBuffer, rs: Int, ps: Int, cx: Int, cy: Int,
        pw: Int, ph: Int, w: Int, h: Int, out: FloatArray
    ) {
        var r = 0; var g = 0; var b = 0; var c = 0
        for (y in (cy - ph / 2)..(cy + ph / 2)) for (x in (cx - pw / 2)..(cx + pw / 2)) {
            if (x !in 0 until w || y !in 0 until h) continue
            val o = y * rs + x * ps
            r += buf.get(o).toInt() and 0xFF
            g += buf.get(o + 1).toInt() and 0xFF
            b += buf.get(o + 2).toInt() and 0xFF
            c++
        }
        if (c == 0) { out[0] = 0f; out[1] = 0f; out[2] = 0f; return }
        out[0] = r / c.toFloat(); out[1] = g / c.toFloat(); out[2] = b / c.toFloat()
    }

    private fun dump(img: Image, cfg: Config, w: Int, h: Int) {
        val p = img.planes[0]
        val full = Bitmap.createBitmap(p.rowStride / p.pixelStride, h, Bitmap.Config.ARGB_8888)
        full.copyPixelsFromBuffer(p.buffer)
        val bmp = Bitmap.createBitmap(full, 0, 0, w, h).copy(Bitmap.Config.ARGB_8888, true)
        val cv = Canvas(bmp)
        val red = Paint().apply { color = Color.RED; style = Paint.Style.STROKE; strokeWidth = 3f }
        val green = Paint().apply { color = Color.GREEN; style = Paint.Style.STROKE; strokeWidth = 3f }
        for (i in 0 until Config.LANES) {
            cv.drawCircle(cfg.sampleX[i] * w, cfg.sampleY * h, 10f, red)
            cv.drawCircle(cfg.tapX[i] * w, cfg.tapY * h, 14f, green)
        }
        File(getExternalFilesDir(null), "frame.png").outputStream().use {
            bmp.compress(Bitmap.CompressFormat.PNG, 100, it)
        }
        Log.i(TAG, "frame.png written (${w}x$h)")
    }

    private fun shutdown() {
        running = false
        display?.release(); display = null
        reader?.close(); reader = null
        projection?.stop(); projection = null
    }

    override fun onDestroy() { shutdown(); super.onDestroy() }
}
