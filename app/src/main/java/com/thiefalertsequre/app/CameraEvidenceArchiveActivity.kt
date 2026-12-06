package com.thiefalertsequre.app

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Bundle
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.fragment.app.FragmentActivity
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors

/** Photo list and photo detail share one Activity so Back always returns to the list first. */
class CameraEvidenceArchiveActivity : FragmentActivity() {
    private var selectedId: String? = null
    private var displayedBitmap: Bitmap? = null
    private var bitmapEntryId: String? = null
    private var pendingExportId: String? = null
    private val io = Executors.newSingleThreadExecutor()
    private val exportPhoto = registerForActivityResult(ActivityResultContracts.CreateDocument("image/jpeg")) { uri ->
        val id = pendingExportId
        pendingExportId = null
        if (uri != null && id != null) exportEntry(uri, id)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        selectedId = savedInstanceState?.getString("selected_photo_id")
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (selectedId != null) {
                    selectedId = null
                    clearBitmap()
                    render()
                } else {
                    isEnabled = false
                    onBackPressedDispatcher.onBackPressed()
                }
            }
        })
        render()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putString("selected_photo_id", selectedId)
        super.onSaveInstanceState(outState)
    }

    override fun onResume() {
        super.onResume()
        if (!isFinishing && !isDestroyed) ThemeRuntime.apply(this, window.decorView)
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    private fun makeButton(label: String, palette: ThemePalette, action: () -> Unit) =
        MaterialButton(this).apply {
            text = label
            isAllCaps = false
            minHeight = dp(50)
            cornerRadius = dp(14)
            backgroundTintList = android.content.res.ColorStateList.valueOf(palette.surface)
            setTextColor(palette.text)
            strokeWidth = dp(1)
            strokeColor = android.content.res.ColorStateList.valueOf(palette.variant)
            setOnClickListener { action() }
        }

    private fun addText(parent: LinearLayout, value: String, size: Float, color: Int, bold: Boolean = false) {
        parent.addView(TextView(this).apply {
            text = value
            textSize = size
            setTextColor(color)
            if (bold) setTypeface(typeface, android.graphics.Typeface.BOLD)
            setPadding(0, dp(5), 0, dp(5))
        }, LinearLayout.LayoutParams(-1, -2))
    }

    private fun render() {
        val palette = ThemeStore.get(this)
        val scroll = ScrollView(this).apply { isFillViewport = true }
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(16), dp(18), dp(28))
            setBackgroundColor(palette.background)
        }
        scroll.addView(root)
        root.addView(makeButton(if (selectedId == null) "‹  Back to Evidence" else "‹  Back to photos", palette) {
            if (selectedId == null) finish() else {
                selectedId = null
                clearBitmap()
                render()
            }
        })
        if (selectedId == null) renderList(root, palette) else renderDetail(root, palette, selectedId!!)
        setContentView(scroll)
        AndroidDeviceCompatibility.applySystemBarInsets(scroll)
        ThemeRuntime.apply(this, scroll)
    }

    private fun renderList(root: LinearLayout, palette: ThemePalette) {
        addText(root, "ENCRYPTED EVIDENCE", 11f, palette.primary, true)
        addText(root, "Encrypted front-camera photos", 25f, palette.text, true)
        addText(root, "Select a photo to inspect it. Press Back from the photo detail to return to this list, not the Evidence settings page.", 13f, palette.muted)
        // Listing reads only the encrypted metadata index. Each JPEG is
        // decrypted and SHA-256 verified only when its detail is opened.
        val entries = runCatching { CameraEvidenceVault.entries(this) }.getOrDefault(emptyList())
        if (entries.isEmpty()) {
            addText(root, "No encrypted front-camera photos are stored.", 14f, palette.muted)
            return
        }
        val formatter = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US)
        entries.forEach { entry ->
            val triggerLabel = when {
                entry.trigger.contains("device_credential") -> "Failed device PIN / pattern / password"
                entry.trigger.contains("biometric") -> "Failed in-app biometric authentication"
                else -> "Successful owner authentication"
            }
            val card = MaterialCardView(this).apply {
                radius = dp(16).toFloat()
                cardElevation = 0f
                strokeWidth = dp(1)
                strokeColor = palette.variant
                setCardBackgroundColor(palette.surface)
                isClickable = true
                isFocusable = true
                setOnClickListener { openEntry(entry.id) }
            }
            val content = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(14), dp(10), dp(14), dp(10))
            }
            addText(content, formatter.format(Date(entry.timestampEpochMs)), 15f, palette.text, true)
            addText(content, triggerLabel, 12f, palette.primary, true)
            addText(content, "${entry.sizeBytes} bytes • SHA-256 ${entry.sha256.take(16)}…", 11f, palette.muted)
            card.addView(content)
            root.addView(card, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(9) })
        }
    }

    private fun openEntry(id: String) {
        selectedId = id
        clearBitmap()
        render()
    }

    private fun renderDetail(root: LinearLayout, palette: ThemePalette, id: String) {
        val entry = runCatching { CameraEvidenceVault.entries(this).firstOrNull { it.id == id } }.getOrNull()
        if (entry == null) {
            addText(root, "This photo is no longer available.", 14f, palette.danger, true)
            return
        }
        addText(root, "PHOTO DETAILS", 11f, palette.primary, true)
        addText(root, if (displayedBitmap != null && bitmapEntryId == id) "Verified encrypted photo" else "Encrypted photo details", 24f, palette.text, true)
        val triggerLabel = when {
            entry.trigger.contains("device_credential") -> "Failed device PIN / pattern / password"
            entry.trigger.contains("biometric") -> "Failed in-app biometric authentication"
            else -> "Successful owner authentication"
        }
        addText(root, triggerLabel, 13f, palette.primary, true)
        addText(root, "Captured: " + SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date(entry.timestampEpochMs)), 12f, palette.muted)
        addText(root, "SHA-256: ${entry.sha256}", 11f, palette.muted)
        val bitmap = displayedBitmap.takeIf { bitmapEntryId == id }
        if (bitmap == null) {
            addText(root, "Decrypting and verifying photo…", 13f, palette.muted)
            if (bitmapEntryId != "loading:$id") {
                bitmapEntryId = "loading:$id"
                loadPhoto(id)
            }
        } else {
            root.addView(ImageView(this).apply {
                contentDescription = "Decrypted front-camera evidence photo"
                setImageBitmap(bitmap)
                adjustViewBounds = true
                maxHeight = dp(520)
                scaleType = ImageView.ScaleType.FIT_CENTER
                setPadding(0, dp(10), 0, dp(10))
            }, LinearLayout.LayoutParams(-1, -2))
        }
        root.addView(makeButton("Export JPEG", palette) {
            pendingExportId = entry.id
            exportPhoto.launch("ThiefAlertSeQure-front-camera-${entry.timestampEpochMs}.jpg")
        }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10) })
        root.addView(makeButton("Delete this photo", palette) {
            val deleted = runCatching { CameraEvidenceVault.delete(this, entry.id) }.getOrDefault(false)
            LocalEvidenceVault.recordAsync(this, "camera_evidence_deleted", "Owner deleted photo id=${entry.id}; success=$deleted")
            android.widget.Toast.makeText(this, if (deleted) "Photo deleted." else "Photo deletion could not be confirmed.", android.widget.Toast.LENGTH_LONG).show()
            selectedId = null
            clearBitmap()
            render()
        }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
    }

    private fun loadPhoto(id: String) {
        io.execute {
            val bytes = runCatching { CameraEvidenceVault.read(this, id) }.getOrNull()
            val bitmap = if (bytes == null) null else try {
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
                if (bounds.outWidth <= 0 || bounds.outHeight <= 0) null else {
                    val sample = CameraEvidencePolicy.decodeSampleSize(
                        bounds.outWidth, bounds.outHeight, 3072, 2304
                    )
                    BitmapFactory.decodeByteArray(
                        bytes, 0, bytes.size,
                        BitmapFactory.Options().apply { inSampleSize = sample }
                    )
                }
            } finally {
                bytes.fill(0)
            }
            runOnUiThread {
                if (isFinishing || isDestroyed || selectedId != id) {
                    runCatching { bitmap?.recycle() }
                    return@runOnUiThread
                }
                if (bitmap == null) {
                    bitmapEntryId = null
                    android.widget.Toast.makeText(this, "Photo failed its integrity check or could not be decoded.", android.widget.Toast.LENGTH_LONG).show()
                    selectedId = null
                } else {
                    displayedBitmap = bitmap
                    bitmapEntryId = id
                }
                render()
            }
        }
    }

    private fun exportEntry(uri: android.net.Uri, id: String) {
        io.execute {
            val result = runCatching {
                val bytes = CameraEvidenceVault.read(this, id)
                    ?: throw IllegalStateException("Photo is missing or failed its integrity check.")
                try {
                    contentResolver.openOutputStream(uri)?.use { output ->
                        output.write(bytes)
                        output.flush()
                    } ?: throw IllegalStateException("Android could not open the selected export destination.")
                    bytes.size
                } finally {
                    bytes.fill(0)
                }
            }
            runOnUiThread {
                LocalEvidenceVault.recordAsync(this, "camera_evidence_export", "Photo id=$id; success=${result.isSuccess}")
                android.widget.Toast.makeText(
                    this,
                    result.fold({ "Photo exported as JPEG ($it bytes)." }, { "Photo export failed: ${it.message}" }),
                    android.widget.Toast.LENGTH_LONG
                ).show()
            }
        }
    }

    private fun clearBitmap() {
        displayedBitmap?.let { runCatching { it.recycle() } }
        displayedBitmap = null
        bitmapEntryId = null
    }

    override fun onDestroy() {
        clearBitmap()
        io.shutdownNow()
        super.onDestroy()
    }
}
