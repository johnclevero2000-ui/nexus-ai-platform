package com.nexus.os.screen

import android.app.Activity
import android.app.Notification
import android.app.PendingIntent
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
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.util.Base64
import androidx.core.content.ContextCompat
import androidx.core.content.IntentCompat
import com.nexus.os.Channels
import com.nexus.os.R
import com.nexus.os.graph
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.ByteArrayOutputStream
import kotlin.coroutines.resume

/**
 * Sesión de captura con MediaProjection. Android pide permiso en cada sesión y muestra su propio aviso. Entre capturas
 * la pantalla virtual queda sin superficie: no se genera ni guarda ninguna imagen.
 */
class CaptureService : Service() {
    private var projection: MediaProjection? = null
    private var display: VirtualDisplay? = null
    private var reader: ImageReader? = null
    private val mutex = Mutex()

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == STOP) { stopSelf(); return START_NOT_STICKY }
        val data = intent?.let { IntentCompat.getParcelableExtra(it, DATA, Intent::class.java) } ?: run { stopSelf(); return START_NOT_STICKY }
        startForeground(NOTIFICATION, notification(), ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)
        runCatching { begin(intent.getIntExtra(CODE, Activity.RESULT_CANCELED), data) }
            .onSuccess { instance.value = this }
            .onFailure { graph.log.error("Captura de pantalla", it); stopSelf() }
        return START_NOT_STICKY
    }

    private fun begin(code: Int, data: Intent) {
        close()
        val p = getSystemService(MediaProjectionManager::class.java).getMediaProjection(code, data) ?: error("Android no concedió la captura")
        projection = p
        p.registerCallback(object : MediaProjection.Callback() { override fun onStop() = stopSelf() }, Handler(Looper.getMainLooper()))
        val (w, h) = screenSize()
        val r = ImageReader.newInstance(w, h, PixelFormat.RGBA_8888, 3)
        reader = r
        display = p.createVirtualDisplay("nexus", r.width, r.height, resources.displayMetrics.densityDpi, DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, null, null, null)
    }

    /**
     * Tamaño real de la pantalla. El que informa un servicio descuenta las barras del sistema: con él, Android encoge la imagen y todo lo leído
     * con OCR queda desplazado respecto a lo que hay que tocar o recortar.
     */
    private fun screenSize(): Pair<Int, Int> {
        val real = android.util.DisplayMetrics()
        @Suppress("DEPRECATION") getSystemService(DisplayManager::class.java).getDisplay(android.view.Display.DEFAULT_DISPLAY).getRealMetrics(real)
        return real.widthPixels to real.heightPixels
    }

    /** Al girar el teléfono cambian el ancho y el alto. */
    private fun fit() {
        val old = reader ?: return
        val (w, h) = screenSize()
        if (old.width == w && old.height == h) return
        reader = ImageReader.newInstance(w, h, PixelFormat.RGBA_8888, 3)
        display?.resize(w, h, resources.displayMetrics.densityDpi)
        old.close()
    }

    /** Una sola imagen de la pantalla. Las apps protegidas con FLAG_SECURE salen en negro: Android lo impone y se respeta. */
    suspend fun grab(): Bitmap? = mutex.withLock {
        fit()
        val r = reader ?: return null
        val d = display ?: return null
        withContext(Dispatchers.Main.immediate) {
            // Al soltar la superficie todavía puede llegar algún fotograma. Si se quedan en la cola la llenan, y ya no entra ninguno nuevo.
            drain(r)
            try {
                withTimeoutOrNull(4_000) {
                    // Con la pantalla quieta, Android puede no dibujar nada nuevo y la imagen no llega nunca: se provoca un redibujo del panel.
                    val nudge = launch { while (true) { delay(200); NexusAccessibilityService.current.value?.overlay?.redraw() } }
                    var blank = 0
                    suspendCancellableCoroutine<Bitmap> { c ->
                        r.setOnImageAvailableListener({ source ->
                            val image = source.acquireLatestImage() ?: return@setOnImageAvailableListener
                            val bitmap = image.use {
                                val plane = it.planes[0]
                                val stride = plane.rowStride / plane.pixelStride
                                val full = Bitmap.createBitmap(stride, it.height, Bitmap.Config.ARGB_8888).apply { copyPixelsFromBuffer(plane.buffer) }
                                if (stride == it.width) full else Bitmap.createBitmap(full, 0, 0, it.width, it.height)
                            }
                            // El primer fotograma puede llegar vacío. Una aplicación protegida también sale así: por eso solo se descartan unos pocos.
                            if (uniform(bitmap) && blank++ < 4) return@setOnImageAvailableListener
                            if (c.isActive) c.resume(bitmap)
                        }, Handler(Looper.getMainLooper()))
                        d.surface = r.surface
                    }.also { nudge.cancel() }
                } ?: null.also { graph.log.add(com.nexus.os.data.EventLog.ERROR, "La captura no devolvió ninguna imagen") }
            } finally {
                d.surface = null
                r.setOnImageAvailableListener(null, null)
                drain(r)
            }
        }
    }

    private fun drain(r: ImageReader) = generateSequence { runCatching { r.acquireNextImage() }.getOrNull() }.take(4).forEach { it.close() }

    private fun uniform(b: Bitmap): Boolean {
        val first = b.getPixel(b.width / 2, b.height / 2)
        // Se salta la barra de estado: su reloj no dice nada del resto.
        for (y in 1..24) for (x in 0..15) if (b.getPixel(b.width * x / 16, b.height * (y + 2) / 28) != first) return false
        return true
    }

    private fun notification(): Notification = Notification.Builder(this, Channels.SESSION)
        .setSmallIcon(R.drawable.ic_logo)
        .setContentTitle("NEXUS puede capturar la pantalla")
        .setContentText("Solo mira cuando le pides una tarea. Toca Terminar para revocarlo.")
        .setOngoing(true)
        .addAction(Notification.Action.Builder(null, "Terminar", PendingIntent.getService(this, 0, Intent(this, CaptureService::class.java).setAction(STOP), PendingIntent.FLAG_IMMUTABLE)).build())
        .build()

    private fun close() {
        display?.release(); display = null
        reader?.close(); reader = null
        projection?.let { p -> projection = null; runCatching { p.stop() } }
    }

    override fun onDestroy() {
        if (instance.value === this) instance.value = null
        close()
        super.onDestroy()
    }

    companion object {
        private const val STOP = "com.nexus.os.STOP_CAPTURE"
        private const val CODE = "code"
        private const val DATA = "data"
        private const val NOTIFICATION = 11
        private val instance = MutableStateFlow<CaptureService?>(null)
        val current: StateFlow<CaptureService?> = instance.asStateFlow()

        fun start(context: Context, resultCode: Int, data: Intent) =
            ContextCompat.startForegroundService(context, Intent(context, CaptureService::class.java).putExtra(CODE, resultCode).putExtra(DATA, data))

        fun stop(context: Context) { context.stopService(Intent(context, CaptureService::class.java)) }

        /** Reduce la captura antes de enviarla: menos tokens y menos detalle del necesario. */
        fun encode(bitmap: Bitmap, width: Int = 768): String {
            val small = if (bitmap.width <= width) bitmap else Bitmap.createScaledBitmap(bitmap, width, bitmap.height * width / bitmap.width, true)
            val out = ByteArrayOutputStream()
            small.compress(Bitmap.CompressFormat.JPEG, 60, out)
            return Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
        }
    }
}
