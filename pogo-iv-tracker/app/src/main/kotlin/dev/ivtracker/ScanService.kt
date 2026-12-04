package dev.ivtracker

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.Looper
import android.util.Log
import android.view.ContextThemeWrapper
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.TextView
import android.widget.Toast
import kotlin.math.abs

/**
 * Foreground service that owns the screen capture session, the floating
 * "IV" bubble and the result panel. Tap the bubble on a Pokémon's detail
 * screen: it grabs the current frame, OCRs it and opens the panel.
 *
 * Read-only: it never touches the game process, its files or its network traffic.
 */
class ScanService : Service() {

    private val main = Handler(Looper.getMainLooper())
    private val captureThread = HandlerThread("capture").apply { start() }
    private val captureHandler = Handler(captureThread.looper)

    private lateinit var windowManager: WindowManager
    private var projection: MediaProjection? = null
    private var grabber: ScreenGrabber? = null
    private var textReader: TextReader? = null
    private var bubble: TextView? = null
    private var panel: IvPanel? = null
    private var panelShown = false
    private var busy = false

    private val projectionCallback = object : MediaProjection.Callback() {
        override fun onStop() {
            // User hit "stop sharing", locked the screen, or another app took the projection.
            main.post { stopSelf() }
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager
        createChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }
        val resultCode = intent?.getIntExtra(EXTRA_RESULT_CODE, 0) ?: 0
        val data: Intent? = intent?.let {
            if (Build.VERSION.SDK_INT >= 33) {
                it.getParcelableExtra(EXTRA_RESULT_DATA, Intent::class.java)
            } else {
                @Suppress("DEPRECATION")
                it.getParcelableExtra(EXTRA_RESULT_DATA)
            }
        }
        if (data == null) {
            stopSelf()
            return START_NOT_STICKY
        }

        // Must be in the foreground with type mediaProjection *before* getMediaProjection().
        startForeground(NOTIFICATION_ID, buildNotification(), ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)

        teardownCapture()
        val mpm = getSystemService(MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        val mp = mpm.getMediaProjection(resultCode, data)
        if (mp == null) {
            stopSelf()
            return START_NOT_STICKY
        }
        mp.registerCallback(projectionCallback, main) // required before createVirtualDisplay on 14+
        projection = mp

        val bounds = windowManager.currentWindowMetricsCompat()
        grabber = try {
            ScreenGrabber(mp, bounds.first, bounds.second, resources.displayMetrics.densityDpi, captureHandler)
        } catch (e: RuntimeException) {
            // SecurityException if the consent token was already used, or the display was refused.
            Log.w(TAG, "Capture setup failed", e)
            Toast.makeText(this, "Screen capture failed to start: ${e.message}", Toast.LENGTH_LONG).show()
            stopSelf()
            return START_NOT_STICKY
        }
        textReader = TextReader()
        showBubble()
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        removeOverlays()
        teardownCapture()
        textReader?.close()
        textReader = null
        captureThread.quitSafely()
        super.onDestroy()
    }

    private fun teardownCapture() {
        grabber?.release()
        grabber = null
        projection?.let {
            it.unregisterCallback(projectionCallback)
            it.stop()
        }
        projection = null
    }

    // --- overlay -----------------------------------------------------------

    private fun overlayParams(w: Int, h: Int, focusable: Boolean) = WindowManager.LayoutParams(
        w, h,
        WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
        if (focusable) 0 else WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
        PixelFormat.TRANSLUCENT,
    )

    @SuppressLint("ClickableViewAccessibility")
    private fun showBubble() {
        if (bubble != null) return
        val size = (56 * resources.displayMetrics.density).toInt()
        val params = overlayParams(size, size, focusable = false).apply {
            gravity = Gravity.TOP or Gravity.START
            x = 0
            y = resources.displayMetrics.heightPixels / 3
        }
        val view = TextView(this).apply {
            text = "IV"
            textSize = 18f
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.argb(220, 33, 99, 235))
                setStroke((2 * resources.displayMetrics.density).toInt(), Color.WHITE)
            }
        }
        var downX = 0f
        var downY = 0f
        var startX = 0
        var startY = 0
        var moved = false
        val slop = 12 * resources.displayMetrics.density
        view.setOnTouchListener { v, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downX = e.rawX; downY = e.rawY; startX = params.x; startY = params.y; moved = false
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = e.rawX - downX
                    val dy = e.rawY - downY
                    if (abs(dx) > slop || abs(dy) > slop) moved = true
                    if (moved) {
                        params.x = startX + dx.toInt()
                        params.y = startY + dy.toInt()
                        windowManager.updateViewLayout(v, params)
                    }
                }
                MotionEvent.ACTION_UP -> if (!moved) onBubbleTapped()
            }
            true
        }
        windowManager.addView(view, params)
        bubble = view
    }

    private fun onBubbleTapped() {
        if (busy) return
        if (panelShown) {
            hidePanel()
            return
        }
        val bitmap = grabber?.capture()
        if (bitmap == null) {
            Toast.makeText(this, "No frame yet - try again in a second", Toast.LENGTH_SHORT).show()
            return
        }
        busy = true
        bubble?.text = "…"
        textReader?.read(
            bitmap,
            onLines = { lines ->
                bitmap.recycle()
                busy = false
                bubble?.text = "IV"
                val reading = ivApp.parser.parse(lines)
                Log.d(TAG, "OCR lines: $lines -> cp=${reading.cp} hp=${reading.hp} dust=${reading.stardust}")
                showPanel().fill(reading)
            },
            onError = { err ->
                bitmap.recycle()
                busy = false
                bubble?.text = "IV"
                Log.w(TAG, "OCR failed", err)
                Toast.makeText(this, "Couldn't read the screen: ${err.message}", Toast.LENGTH_SHORT).show()
            },
        )
    }

    private fun showPanel(): IvPanel {
        val existing = panel
        if (existing != null && panelShown) return existing
        val themed = ContextThemeWrapper(this, android.R.style.Theme_DeviceDefault_Light)
        val p = existing ?: IvPanel(themed, ivApp, onClose = { hidePanel() })
        panel = p
        val dm = resources.displayMetrics
        val params = overlayParams(WindowManager.LayoutParams.MATCH_PARENT, (dm.heightPixels * 0.6).toInt(), focusable = true).apply {
            gravity = Gravity.BOTTOM
            softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
        }
        p.view.setBackgroundColor(Color.argb(245, 255, 255, 255))
        windowManager.addView(p.view, params)
        panelShown = true
        return p
    }

    private fun hidePanel() {
        val p = panel ?: return
        if (panelShown) windowManager.removeView(p.view)
        panelShown = false
    }

    private fun removeOverlays() {
        hidePanel()
        bubble?.let { windowManager.removeView(it) }
        bubble = null
    }

    // --- notification --------------------------------------------------------

    private fun createChannel() {
        val nm = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
        nm.createNotificationChannel(NotificationChannel(CHANNEL_ID, "IV scanner", NotificationManager.IMPORTANCE_LOW))
    }

    private fun buildNotification(): Notification {
        val stop = PendingIntent.getService(
            this, 1, Intent(this, ScanService::class.java).setAction(ACTION_STOP), PendingIntent.FLAG_IMMUTABLE,
        )
        val open = PendingIntent.getActivity(
            this, 2, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE,
        )
        return Notification.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_menu_search)
            .setContentTitle("IV scanner is on")
            .setContentText("Tap the IV bubble on a Pokémon's screen.")
            .setContentIntent(open)
            .addAction(Notification.Action.Builder(null, "Stop", stop).build())
            .setOngoing(true)
            .build()
    }

    companion object {
        private const val TAG = "IvScan"
        private const val CHANNEL_ID = "scanner"
        private const val NOTIFICATION_ID = 1
        const val ACTION_STOP = "dev.ivtracker.STOP"
        const val EXTRA_RESULT_CODE = "result_code"
        const val EXTRA_RESULT_DATA = "result_data"

        fun start(context: Context, resultCode: Int, data: Intent) {
            context.startForegroundService(
                Intent(context, ScanService::class.java)
                    .putExtra(EXTRA_RESULT_CODE, resultCode)
                    .putExtra(EXTRA_RESULT_DATA, data),
            )
        }

        fun stop(context: Context) {
            context.startService(Intent(context, ScanService::class.java).setAction(ACTION_STOP))
        }
    }
}

/** Full screen size in pixels (width, height), including system bars. */
private fun WindowManager.currentWindowMetricsCompat(): Pair<Int, Int> =
    if (Build.VERSION.SDK_INT >= 30) {
        currentWindowMetrics.bounds.let { it.width() to it.height() }
    } else {
        val dm = android.util.DisplayMetrics()
        @Suppress("DEPRECATION")
        defaultDisplay.getRealMetrics(dm)
        dm.widthPixels to dm.heightPixels
    }
