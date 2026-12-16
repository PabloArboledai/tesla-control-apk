package mx.inea.teslacontrol

import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.util.DisplayMetrics
import android.view.WindowManager
import java.io.ByteArrayOutputStream
import java.net.NetworkInterface
import java.util.UUID
import kotlin.math.max

/**
 * Ojos sin ADB: MediaProjection -> ImageReader 540px -> JPEG q60 ~15fps
 * -> WebSocket local -> canvas Tesla (funciona en Drive, sin HTTPS).
 * H.264/WebCodecs fase 2 (exige contexto seguro HTTPS).
 * Toques -> ControlAccessibilityService (solo gestos de Ruben).
 * FLAG_SECURE: frames negros sostenidos se avisan en el cliente.
 */
class MirrorService : Service() {
    private var projection: MediaProjection? = null
    private var display: VirtualDisplay? = null
    private var reader: ImageReader? = null
    private var server: WsServer? = null
    private var thread: HandlerThread? = null
    @Volatile private var seq = 0
    @Volatile private var lastFrameAt = 0L
    @Volatile private var blackFrames = 0

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        startForegroundWithNotification()
        val resultCode = intent?.getIntExtra(EXTRA_RESULT, Activity.RESULT_CANCELED) ?: Activity.RESULT_CANCELED
        @Suppress("DEPRECATION")
        val data: Intent? = intent?.getParcelableExtra(EXTRA_DATA)
        if (resultCode != Activity.RESULT_OK || data == null) { stopSelf(); return START_NOT_STICKY }

        val ws = WsServer(PORT, token(this)) { text -> onClientText(text) }
        server = ws; ws.start()

        val mpm = getSystemService(MediaProjectionManager::class.java)
        val proj = mpm.getMediaProjection(resultCode, data)
        projection = proj
        proj.registerCallback(object : MediaProjection.Callback() {
            override fun onStop() { stopSelf() }
        }, null)

        val metrics = DisplayMetrics()
        @Suppress("DEPRECATION")
        (getSystemService(WINDOW_SERVICE) as WindowManager).defaultDisplay.getRealMetrics(metrics)
        val scale = STREAM_W.toFloat() / metrics.widthPixels
        val streamH = max(2, (metrics.heightPixels * scale).toInt() / 2 * 2)

        val ht = HandlerThread("mirror").apply { start() }; thread = ht
        val handler = Handler(ht.looper)
        val ir = ImageReader.newInstance(STREAM_W, streamH, PixelFormat.RGBA_8888, 2)
        reader = ir
        ir.setOnImageAvailableListener({ r ->
            val now = System.currentTimeMillis()
            if (now - lastFrameAt < FRAME_MS) { r.acquireLatestImage()?.close(); return@setOnImageAvailableListener }
            val image = r.acquireLatestImage() ?: return@setOnImageAvailableListener
            try {
                lastFrameAt = now
                val plane = image.planes[0]
                val rowPadding = plane.rowStride - plane.pixelStride * image.width
                val bmpW = image.width + rowPadding / plane.pixelStride
                val bmp = Bitmap.createBitmap(bmpW, image.height, Bitmap.Config.ARGB_8888)
                bmp.copyPixelsFromBuffer(plane.buffer)
                val cropped = if (bmpW != image.width)
                    Bitmap.createBitmap(bmp, 0, 0, image.width, image.height) else bmp
                checkBlack(cropped)
                val baos = ByteArrayOutputStream()
                cropped.compress(Bitmap.CompressFormat.JPEG, 60, baos)
                ws.broadcastJpeg(baos.toByteArray(), seq++)
                if (cropped !== bmp) cropped.recycle()
                bmp.recycle()
            } catch (_: Exception) {
            } finally { image.close() }
        }, handler)

        display = proj.createVirtualDisplay(
            "tesla-control", STREAM_W, streamH, metrics.densityDpi,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, ir.surface, null, handler)
        return START_STICKY
    }

    private fun checkBlack(bmp: Bitmap) {
        val pts = listOf(bmp.width / 2 to bmp.height / 2, 10 to 10,
            bmp.width - 10 to 10, 10 to bmp.height - 10, bmp.width - 10 to bmp.height - 10)
        val allBlack = pts.all { (x, y) -> (bmp.getPixel(x, y) and 0xFFFFFF) == 0 }
        if (allBlack) {
            if (++blackFrames == 30) server?.broadcastText(
                "{\"type\":\"launch-error\",\"error\":\"Pantalla negra sostenida: posible FLAG_SECURE\"}")
        } else blackFrames = 0
    }

    private fun onClientText(text: String) {
        fun num(key: String): Double? =
            Regex("\"$key\"\\s*:\\s*(-?[0-9.]+)").find(text)?.groupValues?.get(1)?.toDoubleOrNull()
        val metrics = DisplayMetrics()
        @Suppress("DEPRECATION")
        (getSystemService(WINDOW_SERVICE) as WindowManager).defaultDisplay.getRealMetrics(metrics)
        val w = metrics.widthPixels.toFloat(); val h = metrics.heightPixels.toFloat()
        val acc = ControlAccessibilityService.instance
        when {
            text.contains("\"ping\"") ->
                server?.broadcastText("{\"type\":\"pong\",\"t\":${num("t")?.toLong() ?: 0}}")
            text.contains("\"tap\"") -> acc?.tap(((num("x") ?: 0.0) * w).toFloat(), ((num("y") ?: 0.0) * h).toFloat())
            text.contains("\"swipe\"") -> acc?.swipe(
                ((num("x1") ?: 0.0) * w).toFloat(), ((num("y1") ?: 0.0) * h).toFloat(),
                ((num("x2") ?: 0.0) * w).toFloat(), ((num("y2") ?: 0.0) * h).toFloat(),
                (num("ms") ?: 250.0).toLong())
            text.contains("\"key\"") -> when {
                text.contains("back") -> acc?.back()
                text.contains("home") -> acc?.home()
                text.contains("recents") -> acc?.recents()
            }
            text.contains("\"launch\"") -> {
                try {
                    if (DevGate.hasGrant(this)) DevGate.openRappiClean(this)
                    else {
                        val launch = packageManager.getLaunchIntentForPackage(DevGate.RAPPI_PACKAGE)
                        if (launch != null) startActivity(launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                        else server?.broadcastText("{\"type\":\"launch-error\",\"error\":\"Soy Rappi no instalado\"}")
                    }
                } catch (e: Exception) {
                    server?.broadcastText("{\"type\":\"launch-error\",\"error\":\"${e.message}\"}")
                }
            }
        }
    }

    private fun startForegroundWithNotification() {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CHANNEL, "Tesla Control", NotificationManager.IMPORTANCE_LOW))
        val notif: Notification = Notification.Builder(this, CHANNEL)
            .setContentTitle("Tesla Control activo")
            .setContentText("Espejo local para la pantalla del Tesla")
            .setSmallIcon(android.R.drawable.ic_menu_view)
            .build()
        if (Build.VERSION.SDK_INT >= 29)
            startForeground(1, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)
        else startForeground(1, notif)
    }

    override fun onDestroy() {
        try { display?.release() } catch (_: Exception) {}
        try { reader?.close() } catch (_: Exception) {}
        try { projection?.stop() } catch (_: Exception) {}
        server?.stop(); thread?.quitSafely()
        super.onDestroy()
    }

    companion object {
        const val PORT = 20197
        const val STREAM_W = 540
        const val FRAME_MS = 66L
        const val EXTRA_RESULT = "resultCode"
        const val EXTRA_DATA = "data"
        private const val CHANNEL = "tesla-control"

        fun token(ctx: Context): String {
            val prefs = ctx.getSharedPreferences("tesla-control", Context.MODE_PRIVATE)
            var t = prefs.getString("token", null)
            if (t.isNullOrEmpty()) {
                t = UUID.randomUUID().toString().replace("-", "").take(24)
                prefs.edit().putString("token", t).apply()
            }
            return t
        }

        fun localUrls(ctx: Context): List<String> {
            val t = token(ctx); val urls = mutableListOf<String>()
            try {
                for (ni in NetworkInterface.getNetworkInterfaces()) {
                    if (!ni.isUp || ni.isLoopback) continue
                    for (addr in ni.inetAddresses) {
                        val ip = addr.hostAddress ?: continue
                        if (ip.contains('.')) urls.add("http://$ip:$PORT/?t=$t")
                    }
                }
            } catch (_: Exception) {}
            return urls
        }
    }
}
