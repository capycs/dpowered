package dev.ivtracker

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Typeface
import android.media.projection.MediaProjectionConfig
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.text.InputType
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import java.text.DateFormat
import java.util.Date

class MainActivity : Activity() {

    private lateinit var overlayButton: Button
    private lateinit var savedList: LinearLayout
    private lateinit var manualPanel: IvPanel

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val pad = dp(16)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad, pad, pad)
        }

        root.addView(text("Reads Pokémon GO's screen with on-device OCR and works out IVs. It never touches the game, its files, its traffic or your account.", 14f))

        val trainerLevel = EditText(this).apply {
            hint = "Your trainer level (optional, caps the Pokémon level)"
            inputType = InputType.TYPE_CLASS_NUMBER
            ivApp.trainerLevel?.let { setText(it.toString()) }
            setOnFocusChangeListener { _, hasFocus ->
                if (!hasFocus) ivApp.trainerLevel = text.toString().toIntOrNull()
            }
        }
        root.addView(trainerLevel, match())

        overlayButton = Button(this).apply {
            setOnClickListener {
                startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
            }
        }
        root.addView(overlayButton, match())

        root.addView(Button(this).apply {
            text = "Start scanner"
            setOnClickListener {
                ivApp.trainerLevel = trainerLevel.text.toString().toIntOrNull()
                startScanner()
            }
        }, match())
        root.addView(Button(this).apply {
            text = "Stop scanner"
            setOnClickListener { ScanService.stop(this@MainActivity) }
        }, match())

        root.addView(header("Manual check"))
        manualPanel = IvPanel(this, ivApp, onSaved = { refreshSaved() })
        root.addView(manualPanel.content, match())

        root.addView(header("Saved Pokémon"))
        root.addView(Button(this).apply {
            text = "Export CSV"
            setOnClickListener { exportCsv() }
        }, match())
        savedList = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        root.addView(savedList, match())

        setContentView(ScrollView(this).apply { addView(root) })
    }

    override fun onResume() {
        super.onResume()
        val granted = Settings.canDrawOverlays(this)
        overlayButton.text = if (granted) "Draw over apps: allowed ✓" else "Allow drawing over apps (needed for the bubble)"
        overlayButton.isEnabled = !granted
        refreshSaved()
    }

    private fun startScanner() {
        if (!Settings.canDrawOverlays(this)) {
            Toast.makeText(this, "Allow drawing over apps first", Toast.LENGTH_SHORT).show()
            return
        }
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            // Not required for capture, but without it the "scanner is on / Stop" notification is hidden.
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), REQ_NOTIFICATIONS)
            return
        }
        requestCapture()
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQ_NOTIFICATIONS) requestCapture()
    }

    private fun requestCapture() {
        val mpm = getSystemService(MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        // Android 14+ offers "single app" sharing; force whole-screen so the bubble keeps working
        // when you switch between the game and this app.
        val intent = if (Build.VERSION.SDK_INT >= 34) {
            mpm.createScreenCaptureIntent(MediaProjectionConfig.createConfigForDefaultDisplay())
        } else {
            mpm.createScreenCaptureIntent()
        }
        @Suppress("DEPRECATION")
        startActivityForResult(intent, REQ_CAPTURE)
    }

    @Deprecated("Platform Activity API")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        @Suppress("DEPRECATION")
        super.onActivityResult(requestCode, resultCode, data)
        when (requestCode) {
            REQ_CAPTURE -> if (resultCode == RESULT_OK && data != null) {
                ScanService.start(this, resultCode, data)
                Toast.makeText(this, "Scanner on. Open Pokémon GO and tap the IV bubble on a Pokémon.", Toast.LENGTH_LONG).show()
                moveTaskToBack(true)
            } else {
                Toast.makeText(this, "Screen capture not allowed", Toast.LENGTH_SHORT).show()
            }
            REQ_EXPORT -> if (resultCode == RESULT_OK) {
                val uri = data?.data ?: return
                runCatching {
                    contentResolver.openOutputStream(uri)?.use { it.write(ivApp.store.exportCsv().toByteArray()) }
                }.onSuccess { Toast.makeText(this, "Exported", Toast.LENGTH_SHORT).show() }
                    .onFailure { Toast.makeText(this, "Export failed: ${it.message}", Toast.LENGTH_LONG).show() }
            }
        }
    }

    private fun exportCsv() {
        val intent = Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "text/csv"
            putExtra(Intent.EXTRA_TITLE, "pokemon-ivs.csv")
        }
        @Suppress("DEPRECATION")
        startActivityForResult(intent, REQ_EXPORT)
    }

    private fun refreshSaved() {
        savedList.removeAllViews()
        val items = ivApp.store.all()
        if (items.isEmpty()) {
            savedList.addView(text("Nothing saved yet.", 14f))
            return
        }
        val fmt = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT)
        items.forEach { p ->
            val pct = if (p.minPercent == p.maxPercent) "%.1f%%".format(p.minPercent) else "%.1f–%.1f%%".format(p.minPercent, p.maxPercent)
            val best = p.combos.substringBefore(';')
            val row = text("${p.displayName}  CP ${p.cp}  $pct\nbest ${best.replace("@", " L")}  · ${fmt.format(Date(p.timestamp))}", 14f).apply {
                setPadding(0, dp(6), 0, dp(6))
                setOnLongClickListener {
                    AlertDialog.Builder(this@MainActivity)
                        .setMessage("Delete ${p.displayName} (CP ${p.cp})?")
                        .setPositiveButton("Delete") { _, _ -> ivApp.store.delete(p.timestamp); refreshSaved() }
                        .setNegativeButton("Cancel", null)
                        .show()
                    true
                }
            }
            savedList.addView(row, match())
        }
    }

    private fun text(s: String, size: Float) = TextView(this).apply {
        text = s
        textSize = size
    }

    private fun header(s: String) = TextView(this).apply {
        text = s
        textSize = 18f
        setTypeface(typeface, Typeface.BOLD)
        setPadding(0, dp(20), 0, dp(4))
    }

    private fun match() = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()


    companion object {
        private const val REQ_CAPTURE = 1
        private const val REQ_NOTIFICATIONS = 2
        private const val REQ_EXPORT = 3
    }
}
