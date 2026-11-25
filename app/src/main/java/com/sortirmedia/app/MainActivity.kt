package com.sortirmedia.app

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.media.MediaPlayer
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.provider.DocumentsContract
import android.provider.Settings
import android.text.InputFilter
import android.text.InputType
import android.text.TextUtils
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import android.widget.VideoView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.AppCompatImageView
import androidx.core.content.ContextCompat
import androidx.exifinterface.media.ExifInterface
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

class ZoomablePhotoView(context: Context) : AppCompatImageView(context) {

    var userScale = 1.0f
        private set
    private var panX = 0f
    private var panY = 0f
    private val displayMatrix = Matrix()

    private var downRawX = 0f
    private var downRawY = 0f
    private var lastTouchX = 0f
    private var lastTouchY = 0f
    private var isPinching = false
    private var isSwipingCard = false

    var onZoomChanged: ((Float) -> Unit)? = null
    var onSwipeMove: ((Float) -> Unit)? = null
    var onSwipeEnd: ((Float) -> Unit)? = null

    private val scaleDetector = ScaleGestureDetector(
        context,
        object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
            override fun onScaleBegin(detector: ScaleGestureDetector): Boolean {
                isPinching = true
                if (isSwipingCard) {
                    isSwipingCard = false
                    onSwipeEnd?.invoke(0f)
                }
                return true
            }

            override fun onScale(detector: ScaleGestureDetector): Boolean {
                val nextScale = (userScale * detector.scaleFactor).coerceIn(1.0f, 5.0f)
                userScale = nextScale
                updateMatrix()
                onZoomChanged?.invoke(userScale)
                return true
            }
        }
    )

    init {
        scaleType = ScaleType.MATRIX
    }

    override fun setImageBitmap(bm: Bitmap?) {
        super.setImageBitmap(bm)
        resetZoom(notify = false)
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        updateMatrix()
    }

    fun setZoomFromSlider(scale: Float) {
        userScale = scale.coerceIn(1.0f, 5.0f)
        updateMatrix()
    }

    fun resetZoom(notify: Boolean = true) {
        userScale = 1.0f
        panX = 0f
        panY = 0f
        updateMatrix()
        if (notify) onZoomChanged?.invoke(userScale)
    }

    private fun updateMatrix() {
        val d = drawable ?: return
        val vw = width.toFloat()
        val vh = height.toFloat()
        val dw = d.intrinsicWidth.toFloat()
        val dh = d.intrinsicHeight.toFloat()
        if (vw <= 0f || vh <= 0f || dw <= 0f || dh <= 0f) return

        val baseScale = min(vw / dw, vh / dh)
        val totalScale = baseScale * userScale
        val dispW = dw * totalScale
        val dispH = dh * totalScale

        if (userScale <= 1.01f) {
            panX = 0f
            panY = 0f
        } else {
            val maxPanX = max(0f, (dispW - vw) / 2f)
            val maxPanY = max(0f, (dispH - vh) / 2f)
            panX = panX.coerceIn(-maxPanX, maxPanX)
            panY = panY.coerceIn(-maxPanY, maxPanY)
        }

        val tx = (vw - dispW) / 2f + panX
        val ty = (vh - dispH) / 2f + panY

        displayMatrix.reset()
        displayMatrix.postScale(totalScale, totalScale)
        displayMatrix.postTranslate(tx, ty)
        imageMatrix = displayMatrix
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        scaleDetector.onTouchEvent(event)

        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downRawX = event.rawX
                downRawY = event.rawY
                lastTouchX = event.x
                lastTouchY = event.y
                isPinching = false
                isSwipingCard = false
            }

            MotionEvent.ACTION_POINTER_DOWN -> {
                isPinching = true
                if (isSwipingCard) {
                    isSwipingCard = false
                    onSwipeEnd?.invoke(0f)
                }
            }

            MotionEvent.ACTION_MOVE -> {
                if (isPinching || event.pointerCount > 1) {
                    lastTouchX = event.x
                    lastTouchY = event.y
                    return true
                }

                if (userScale > 1.02f) {
                    val dx = event.x - lastTouchX
                    val dy = event.y - lastTouchY
                    panX += dx
                    panY += dy
                    updateMatrix()
                } else {
                    val totalDx = event.rawX - downRawX
                    if (abs(totalDx) > 12f || isSwipingCard) {
                        isSwipingCard = true
                        onSwipeMove?.invoke(totalDx)
                    }
                }
                lastTouchX = event.x
                lastTouchY = event.y
            }

            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                if (isSwipingCard && !isPinching && userScale <= 1.02f) {
                    val totalDx = event.rawX - downRawX
                    onSwipeEnd?.invoke(totalDx)
                }
                isSwipingCard = false
                isPinching = false
            }
        }
        return true
    }
}

class MainActivity : AppCompatActivity() {

    data class CategoryItem(val folder: String, val key: String)
    data class SortRecord(
        val originalFile: File,
        val movedFile: File?,
        val index: Int,
        val wasSkipped: Boolean = false
    )

    private val imageExts = setOf("jpg", "jpeg", "png", "webp", "bmp", "gif")
    private val videoExts = setOf("mp4", "mkv", "mov", "avi", "webm", "3gp", "m4v")

    private val buttonColors = listOf(
        "#22C55E", "#3B82F6", "#F59E0B", "#EC4899",
        "#8B5CF6", "#14B8A6", "#F97316", "#06B6D4"
    )

    private lateinit var statusText: TextView
    private lateinit var filenameText: TextView
    private lateinit var swipeHintText: TextView
    private lateinit var btnSkipHeader: Button
    private lateinit var btnUndoHeader: Button

    // State Layar Kosong / Selesai
    private lateinit var centerStateContainer: LinearLayout
    private lateinit var centerInfoTitle: TextView
    private lateinit var centerInfoDesc: TextView
    private lateinit var btnSortSkipped: Button
    private lateinit var btnRepeatFolder: Button
    private lateinit var btnPickFolder: Button

    private lateinit var cardContainer: FrameLayout
    private lateinit var photoView: ZoomablePhotoView
    private lateinit var videoWrapper: FrameLayout
    private lateinit var videoView: VideoView
    private lateinit var badgeRight: TextView
    private lateinit var badgeLeft: TextView

    // Bar Kontrol Kontekstual
    private lateinit var photoZoomBar: LinearLayout
    private lateinit var zoomSeekBar: SeekBar
    private lateinit var zoomPercentText: TextView

    private lateinit var videoControlBar: LinearLayout
    private lateinit var btnVideoPlayPause: Button
    private lateinit var btnVideoStop: Button
    private lateinit var videoSeekBar: SeekBar
    private lateinit var videoTimeText: TextView
    private lateinit var btnVideoMute: Button

    // Panel Kategori Bawah
    private lateinit var bottomPanel: LinearLayout
    private lateinit var buttonsScrollView: ScrollView
    private lateinit var categoryButtonsContainer: LinearLayout

    private var categories: MutableList<CategoryItem> = mutableListOf()
    private var currentDir: File? = null
    private var mediaFiles: List<File> = emptyList()
    private var currentIndex = 0
    private val historyStack = ArrayDeque<SortRecord>()
    private val skippedFiles = mutableListOf<File>()
    private var isAnimating = false
    private var currentIsVideo = false

    // State Pemutar Video
    private var activeMediaPlayer: MediaPlayer? = null
    private var isVideoMuted = false
    private var isUserSeekingVideo = false
    private val videoHandler = Handler(Looper.getMainLooper())
    private val videoProgressRunnable = object : Runnable {
        override fun run() {
            if (currentIsVideo && !isUserSeekingVideo) {
                try {
                    val pos = videoView.currentPosition
                    val dur = videoView.duration
                    if (dur > 0) {
                        videoSeekBar.max = dur
                        videoSeekBar.progress = pos
                        videoTimeText.text = "${formatMs(pos)}/${formatMs(dur)}"
                    }
                } catch (_: Exception) {
                }
            }
            videoHandler.postDelayed(this, 250)
        }
    }

    private val folderPickerLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocumentTree()
    ) { uri ->
        if (uri != null) {
            val resolvedPath = resolveTreeUriToPath(uri)
            if (resolvedPath != null) {
                loadDirectory(File(resolvedPath), allowEmptyCompletion = false)
            } else {
                Toast.makeText(this, "Pilih folder dari penyimpanan internal HP", Toast.LENGTH_LONG).show()
            }
        }
    }

    private val legacyPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { perms ->
        if (perms.values.all { it }) {
            folderPickerLauncher.launch(null)
        } else {
            Toast.makeText(this, "Izin penyimpanan dibutuhin buat mindahin file", Toast.LENGTH_SHORT).show()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        categories = loadCategories()
        setupUi()
        renderCategoryButtons()
        updateHeaderActionStates()

        window.decorView.post {
            handleStartupFlow()
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        stopVideoSafely()
    }

    private fun dp(value: Int): Int {
        return (value * resources.displayMetrics.density).toInt()
    }

    private fun formatMs(ms: Int): String {
        if (ms <= 0) return "00:00"
        val totalSec = ms / 1000
        val min = totalSec / 60
        val sec = totalSec % 60
        return String.format(Locale.US, "%02d:%02d", min, sec)
    }

    private fun sanitizeFolderName(raw: String): String {
        return raw.replace(Regex("[\\\\/:*?\"<>|]"), "").trim()
    }

    private fun getPrefs() = getSharedPreferences("sortir_media_prefs", Context.MODE_PRIVATE)

    private fun saveLastFolder(path: String) {
        getPrefs().edit().putString("last_folder_path", path).apply()
    }

    private fun getLastFolder(): File? {
        val path = getPrefs().getString("last_folder_path", null) ?: return null
        val dir = File(path)
        return if (dir.exists() && dir.isDirectory) dir else null
    }

    private fun handleStartupFlow() {
        val prefs = getPrefs()
        val hasSeenTutorial = prefs.getBoolean("has_seen_tutorial", false)
        if (!hasSeenTutorial) {
            prefs.edit().putBoolean("has_seen_tutorial", true).apply()
            showTutorialDialog {
                continueAfterTutorial()
            }
        } else {
            continueAfterTutorial()
        }
    }

    private fun continueAfterTutorial() {
        val lastDir = getLastFolder()
        if (lastDir != null) {
            showLastFolderDialog(lastDir)
        } else {
            showSettingsDialog(isStartup = true)
        }
    }

    private fun showTutorialDialog(onClose: (() -> Unit)? = null) {
        val scroll = ScrollView(this).apply {
            setPadding(dp(20), dp(12), dp(20), dp(8))
        }

        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }

        val tips = listOf(
            "1. Pilih Folder Sumber" to "Tap tombol pilih folder (atau tombol 'Folder' di atas kapan saja). Subfolder kategori otomatis dibuat di dalam masing-masing folder yang kamu buka.",
            "2. Geser atau Tap Kategori" to "Geser kartu ke kanan untuk kategori ke-1, geser ke kiri untuk kategori ke-2, atau tap langsung tombol kategori di bawah.",
            "3. Lewati (Skip) Jika Ragu" to "Tap 'Skip' (atau tombol 0 / S) kalau bingung mau ditaruh mana. Di akhir sesi bakal ada info jumlah media yang belum tersortir dan opsi untuk menyortir ulang.",
            "4. Ganti Folder di Tengah Jalan" to "Tap tombol 'Folder' di pojok kanan atas kapan saja untuk pindah ke folder lain tanpa mencampur hasil sortir folder sebelumnya.",
            "5. Zoom, Video & Undo" to "Cubit foto atau pakai slider untuk zoom. Tap video untuk play/pause. Tap 'Undo' kalau salah mindahin atau salah skip."
        )

        for ((title, desc) in tips) {
            val tView = TextView(this).apply {
                text = title
                setTextColor(Color.parseColor("#22C55E"))
                textSize = 14f
                typeface = Typeface.DEFAULT_BOLD
                setPadding(0, dp(6), 0, dp(2))
            }
            val dView = TextView(this).apply {
                text = desc
                setTextColor(Color.parseColor("#D4D4D8"))
                textSize = 12.5f
                setPadding(0, 0, 0, dp(6))
            }
            content.addView(tView)
            content.addView(dView)
        }

        scroll.addView(content)

        val dialog = AlertDialog.Builder(this)
            .setTitle("Panduan Penggunaan Sortir Media")
            .setView(scroll)
            .setCancelable(onClose == null)
            .setPositiveButton("Mengerti") { d, _ ->
                d.dismiss()
                onClose?.invoke()
            }
            .create()

        dialog.setOnShowListener {
            dialog.window?.setBackgroundDrawable(createRoundedBg("#18181B", dp(14).toFloat()))
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setTextColor(Color.parseColor("#22C55E"))
        }
        dialog.show()
    }

    private fun showLastFolderDialog(lastDir: File) {
        val allValidExts = imageExts + videoExts
        val remainingCount = lastDir.listFiles { file ->
            file.isFile && file.extension.lowercase() in allValidExts
        }?.size ?: 0

        val wrapper = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(14), dp(20), dp(8))
        }

        val folderTitle = TextView(this).apply {
            text = "Folder terakhir: ${lastDir.name}"
            setTextColor(Color.WHITE)
            textSize = 15f
            typeface = Typeface.DEFAULT_BOLD
        }

        val folderPathText = TextView(this).apply {
            text = "${lastDir.absolutePath}\n\nMedia belum tersortir di folder utama: $remainingCount file"
            setTextColor(Color.parseColor("#A1A1AA"))
            textSize = 12.5f
            setPadding(0, dp(6), 0, dp(4))
        }

        wrapper.addView(folderTitle)
        wrapper.addView(folderPathText)

        val dialog = AlertDialog.Builder(this)
            .setTitle("Lanjutkan Folder Sebelumnya?")
            .setView(wrapper)
            .setPositiveButton("Buka Folder Ini") { d, _ ->
                d.dismiss()
                loadDirectory(lastDir, allowEmptyCompletion = true)
            }
            .setNegativeButton("Pilih Folder Lain") { d, _ ->
                d.dismiss()
                checkStorageAndPickFolder()
            }
            .setNeutralButton("Atur Kategori") { d, _ ->
                d.dismiss()
                showSettingsDialog(isStartup = true)
            }
            .create()

        dialog.setOnShowListener {
            dialog.window?.setBackgroundDrawable(createRoundedBg("#18181B", dp(14).toFloat()))
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setTextColor(Color.parseColor("#22C55E"))
            dialog.getButton(AlertDialog.BUTTON_NEGATIVE).setTextColor(Color.parseColor("#3B82F6"))
            dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setTextColor(Color.parseColor("#A1A1AA"))
        }
        dialog.show()
    }

    private fun loadCategories(): MutableList<CategoryItem> {
        val rawJson = getPrefs().getString("categories_json", null)
        if (!rawJson.isNullOrEmpty()) {
            try {
                val arr = JSONArray(rawJson)
                val list = mutableListOf<CategoryItem>()
                for (i in 0 until arr.length()) {
                    val obj = arr.getJSONObject(i)
                    val folder = obj.optString("folder", "").trim()
                    val key = obj.optString("key", "").trim().lowercase()
                    if (folder.isNotEmpty()) {
                        list.add(CategoryItem(folder, key))
                    }
                }
                if (list.isNotEmpty()) return list
            } catch (_: Exception) {
            }
        }
        return mutableListOf(
            CategoryItem("Bagus", "1"),
            CategoryItem("Kurang", "2"),
            CategoryItem("Video Mentah", "3")
        )
    }

    private fun saveCategories() {
        val arr = JSONArray()
        for (cat in categories) {
            val obj = JSONObject()
            obj.put("folder", cat.folder)
            obj.put("key", cat.key)
            arr.put(obj)
        }
        getPrefs().edit().putString("categories_json", arr.toString()).apply()
    }

    private fun ensureSubfolders() {
        val dir = currentDir ?: return
        for (cat in categories) {
            File(dir, cat.folder).mkdirs()
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun setupUi() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#121214"))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.MATCH_PARENT
            )
        }

        // Header
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#18181B"))
            setPadding(dp(14), dp(16), dp(14), dp(10))
        }

        // Baris 1 Header: Judul + Tombol Ganti Folder + Tombol Tutorial
        val topRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        val titleCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                rightMargin = dp(8)
            }
        }

        statusText = TextView(this).apply {
            text = "Sortir Foto & Video"
            setTextColor(Color.parseColor("#F4F4F5"))
            textSize = 15f
            typeface = Typeface.DEFAULT_BOLD
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }

        filenameText = TextView(this).apply {
            text = "Atur kategori lalu pilih folder"
            setTextColor(Color.parseColor("#A1A1AA"))
            textSize = 11.5f
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.MIDDLE
            setPadding(0, dp(2), 0, 0)
        }

        titleCol.addView(statusText)
        titleCol.addView(filenameText)
        topRow.addView(titleCol)

        topRow.addView(createSmallHeaderButton("Folder", "#0EA5E9") { checkStorageAndPickFolder() })
        topRow.addView(horizontalSpace(6))
        topRow.addView(createSmallHeaderButton("?", "#3F3F46") { showTutorialDialog() })

        // Baris 2 Header: Tombol Aksi Cepat
        val actionRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = dp(8)
            }
        }

        val btnAddCat = createToolbarButton("+ Kategori", "#2563EB") { showQuickAddDialog() }
        val btnSettings = createToolbarButton("Atur", "#3F3F46") { showSettingsDialog(isStartup = false) }
        btnSkipHeader = createToolbarButton("Skip", "#D97706") { skipCurrentMedia() }
        btnUndoHeader = createToolbarButton("Undo", "#52525B") { undoLastMove() }

        actionRow.addView(btnAddCat)
        actionRow.addView(horizontalSpace(6))
        actionRow.addView(btnSettings)
        actionRow.addView(horizontalSpace(6))
        actionRow.addView(btnSkipHeader)
        actionRow.addView(horizontalSpace(6))
        actionRow.addView(btnUndoHeader)

        header.addView(topRow)
        header.addView(actionRow)
        root.addView(header)

        // Stage Preview Media
        val stage = FrameLayout(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f
            )
            setPadding(dp(12), dp(10), dp(12), dp(6))
        }

        // Container Layar Awal / Selesai Sortir
        centerStateContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(dp(20), dp(20), dp(20), dp(20))
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.CENTER
            )
        }

        centerInfoTitle = TextView(this).apply {
            text = "Siap Menyortir Media"
            setTextColor(Color.WHITE)
            textSize = 18f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            visibility = View.GONE
            setPadding(0, 0, 0, dp(6))
        }

        centerInfoDesc = TextView(this).apply {
            text = ""
            setTextColor(Color.parseColor("#FBBF24"))
            textSize = 13.5f
            gravity = Gravity.CENTER
            visibility = View.GONE
            setPadding(0, 0, 0, dp(16))
        }

        btnSortSkipped = Button(this).apply {
            text = "Sortir Media yang Dilewati"
            setTextColor(Color.WHITE)
            textSize = 14f
            isAllCaps = false
            typeface = Typeface.DEFAULT_BOLD
            background = createRoundedBg("#D97706", dp(12).toFloat())
            setPadding(dp(20), dp(12), dp(20), dp(12))
            visibility = View.GONE
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                bottomMargin = dp(10)
            }
            setOnClickListener { retrySkippedMedia() }
        }

        btnRepeatFolder = Button(this).apply {
            text = "Ulangi / Cek Lagi Folder Ini"
            setTextColor(Color.WHITE)
            textSize = 14f
            isAllCaps = false
            typeface = Typeface.DEFAULT_BOLD
            background = createRoundedBg("#3B82F6", dp(12).toFloat())
            setPadding(dp(20), dp(12), dp(20), dp(12))
            visibility = View.GONE
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                bottomMargin = dp(10)
            }
            setOnClickListener {
                currentDir?.let { loadDirectory(it, allowEmptyCompletion = true) }
            }
        }

        btnPickFolder = Button(this).apply {
            text = "Pilih Folder Foto / Video"
            setTextColor(Color.parseColor("#052E16"))
            textSize = 15f
            isAllCaps = false
            typeface = Typeface.DEFAULT_BOLD
            background = createRoundedBg("#22C55E", dp(14).toFloat())
            setPadding(dp(24), dp(14), dp(24), dp(14))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
            setOnClickListener { checkStorageAndPickFolder() }
        }

        centerStateContainer.addView(centerInfoTitle)
        centerStateContainer.addView(centerInfoDesc)
        centerStateContainer.addView(btnSortSkipped)
        centerStateContainer.addView(btnRepeatFolder)
        centerStateContainer.addView(btnPickFolder)

        cardContainer = FrameLayout(this).apply {
            visibility = View.GONE
            background = createRoundedBg("#1E1E22", dp(16).toFloat())
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        }

        // 1. View Foto (Cubit + Slider Zoom)
        photoView = ZoomablePhotoView(this).apply {
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
            onZoomChanged = { scale ->
                val progress = ((scale - 1.0f) * 100f).toInt().coerceIn(0, 400)
                zoomSeekBar.progress = progress
                zoomPercentText.text = String.format(Locale.US, "%.1fx", scale)
            }
            onSwipeMove = { dx -> handleCardSwipeMove(dx) }
            onSwipeEnd = { dx -> handleCardSwipeEnd(dx) }
        }

        // 2. View Video + Area Swipe/Tap
        videoWrapper = FrameLayout(this).apply {
            visibility = View.GONE
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        }

        videoView = VideoView(this).apply {
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT,
                Gravity.CENTER
            )
        }

        val videoTouchOverlay = View(this).apply {
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        }
        setupVideoTouchGesture(videoTouchOverlay)

        videoWrapper.addView(videoView)
        videoWrapper.addView(videoTouchOverlay)

        badgeRight = createBadge("BAGUS", buttonColors[0], Gravity.TOP or Gravity.START, -12f)
        badgeLeft = createBadge("KURANG", buttonColors[1], Gravity.TOP or Gravity.END, 12f)

        cardContainer.addView(photoView)
        cardContainer.addView(videoWrapper)
        cardContainer.addView(badgeRight)
        cardContainer.addView(badgeLeft)

        stage.addView(centerStateContainer)
        stage.addView(cardContainer)
        root.addView(stage)

        // --- BAR KONTROL ZOOM FOTO ---
        photoZoomBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            visibility = View.GONE
            gravity = Gravity.CENTER_VERTICAL
            background = createRoundedBg("#27272A", dp(10).toFloat())
            setPadding(dp(12), dp(6), dp(12), dp(6))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                setMargins(dp(12), 0, dp(12), dp(6))
            }
        }

        val zoomLabel = TextView(this).apply {
            text = "Zoom"
            setTextColor(Color.parseColor("#D4D4D8"))
            textSize = 12f
            typeface = Typeface.DEFAULT_BOLD
        }

        zoomSeekBar = SeekBar(this).apply {
            max = 400 // 1.0x sampai 5.0x
            progress = 0
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                leftMargin = dp(8)
                rightMargin = dp(8)
            }
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar?, progress: Int, fromUser: Boolean) {
                    if (fromUser) {
                        val scale = 1.0f + (progress / 100f)
                        photoView.setZoomFromSlider(scale)
                        zoomPercentText.text = String.format(Locale.US, "%.1fx", scale)
                    }
                }
                override fun onStartTrackingTouch(sb: SeekBar?) {}
                override fun onStopTrackingTouch(sb: SeekBar?) {}
            })
        }

        zoomPercentText = TextView(this).apply {
            text = "1.0x"
            setTextColor(Color.parseColor("#22C55E"))
            textSize = 12f
            typeface = Typeface.DEFAULT_BOLD
            setPadding(0, 0, dp(8), 0)
        }

        val btnResetZoom = createSmallHeaderButton("Reset", "#3F3F46") {
            photoView.resetZoom(notify = true)
        }

        photoZoomBar.addView(zoomLabel)
        photoZoomBar.addView(zoomSeekBar)
        photoZoomBar.addView(zoomPercentText)
        photoZoomBar.addView(btnResetZoom)
        root.addView(photoZoomBar)

        // --- BAR KONTROL PEMUTAR VIDEO ---
        videoControlBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            visibility = View.GONE
            gravity = Gravity.CENTER_VERTICAL
            background = createRoundedBg("#27272A", dp(10).toFloat())
            setPadding(dp(8), dp(6), dp(8), dp(6))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                setMargins(dp(12), 0, dp(12), dp(6))
            }
        }

        btnVideoPlayPause = createSmallHeaderButton("❚❚", "#22C55E") {
            toggleVideoPlayPause()
        }
        btnVideoStop = createSmallHeaderButton("■", "#EF4444") {
            stopVideoToStart()
        }

        videoSeekBar = SeekBar(this).apply {
            max = 100
            progress = 0
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                leftMargin = dp(4)
                rightMargin = dp(4)
            }
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar?, progress: Int, fromUser: Boolean) {
                    if (fromUser && currentIsVideo) {
                        videoView.seekTo(progress)
                        videoTimeText.text = "${formatMs(progress)}/${formatMs(videoView.duration)}"
                    }
                }
                override fun onStartTrackingTouch(sb: SeekBar?) {
                    isUserSeekingVideo = true
                }
                override fun onStopTrackingTouch(sb: SeekBar?) {
                    isUserSeekingVideo = false
                }
            })
        }

        videoTimeText = TextView(this).apply {
            text = "00:00/00:00"
            setTextColor(Color.parseColor("#D4D4D8"))
            textSize = 10f
            setPadding(0, 0, dp(6), 0)
        }

        btnVideoMute = createSmallHeaderButton("Suara", "#3F3F46") {
            toggleVideoMute()
        }

        videoControlBar.addView(btnVideoPlayPause)
        videoControlBar.addView(horizontalSpace(4))
        videoControlBar.addView(btnVideoStop)
        videoControlBar.addView(videoSeekBar)
        videoControlBar.addView(videoTimeText)
        videoControlBar.addView(btnVideoMute)
        root.addView(videoControlBar)

        // --- PANEL KATEGORI BAWAH ---
        bottomPanel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            setBackgroundColor(Color.parseColor("#18181B"))
            setPadding(dp(12), dp(6), dp(12), dp(16))
        }

        swipeHintText = TextView(this).apply {
            textSize = 11f
            setTextColor(Color.parseColor("#A1A1AA"))
            gravity = Gravity.CENTER
            setPadding(0, 0, 0, dp(6))
        }

        buttonsScrollView = ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }

        categoryButtonsContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }

        buttonsScrollView.addView(categoryButtonsContainer)
        bottomPanel.addView(swipeHintText)
        bottomPanel.addView(buttonsScrollView)
        root.addView(bottomPanel)

        setContentView(root)
    }

    private fun updateHeaderActionStates() {
        val hasActiveMedia = currentDir != null && currentIndex < mediaFiles.size
        btnSkipHeader.alpha = if (hasActiveMedia) 1f else 0.45f
        btnSkipHeader.isEnabled = hasActiveMedia

        val canUndo = historyStack.isNotEmpty()
        btnUndoHeader.alpha = if (canUndo) 1f else 0.45f
        btnUndoHeader.isEnabled = canUndo
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun setupVideoTouchGesture(overlay: View) {
        var downX = 0f
        var moved = false

        overlay.setOnTouchListener { _, event ->
            if (isAnimating || !currentIsVideo) return@setOnTouchListener false
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    downX = event.rawX
                    moved = false
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = event.rawX - downX
                    if (abs(dx) > 15f) {
                        moved = true
                        handleCardSwipeMove(dx)
                    }
                    true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    val dx = event.rawX - downX
                    if (!moved && abs(dx) <= 15f) {
                        toggleVideoPlayPause()
                    } else {
                        handleCardSwipeEnd(dx)
                    }
                    true
                }
                else -> false
            }
        }
    }

    private fun handleCardSwipeMove(dx: Float) {
        if (isAnimating || currentIndex >= mediaFiles.size) return
        cardContainer.translationX = dx
        cardContainer.rotation = dx * 0.035f

        if (dx > 40f && categories.isNotEmpty()) {
            badgeRight.alpha = min((dx - 40f) / 220f, 1f)
            badgeLeft.alpha = 0f
        } else if (dx < -40f && categories.size >= 2) {
            badgeLeft.alpha = min((abs(dx) - 40f) / 220f, 1f)
            badgeRight.alpha = 0f
        } else {
            badgeRight.alpha = 0f
            badgeLeft.alpha = 0f
        }
    }

    private fun handleCardSwipeEnd(dx: Float) {
        if (isAnimating || currentIndex >= mediaFiles.size) return
        when {
            dx > 230f && categories.isNotEmpty() -> animateSwipe(categories[0].folder, isRight = true)
            dx < -230f && categories.size >= 2 -> animateSwipe(categories[1].folder, isRight = false)
            else -> {
                cardContainer.animate()
                    .translationX(0f)
                    .rotation(0f)
                    .setDuration(180)
                    .start()
                badgeRight.alpha = 0f
                badgeLeft.alpha = 0f
            }
        }
    }

    private fun createSmallHeaderButton(label: String, hexColor: String, onClick: () -> Unit): Button {
        return Button(this).apply {
            text = label
            setTextColor(Color.WHITE)
            textSize = 11.5f
            isAllCaps = false
            typeface = Typeface.DEFAULT_BOLD
            background = createRoundedBg(hexColor, dp(8).toFloat())
            minWidth = 0
            minimumWidth = 0
            minHeight = 0
            minimumHeight = 0
            setPadding(dp(11), dp(7), dp(11), dp(7))
            setOnClickListener { onClick() }
        }
    }

    private fun createToolbarButton(label: String, hexColor: String, onClick: () -> Unit): Button {
        return Button(this).apply {
            text = label
            setTextColor(Color.WHITE)
            textSize = 11.5f
            isAllCaps = false
            typeface = Typeface.DEFAULT_BOLD
            background = createRoundedBg(hexColor, dp(8).toFloat())
            minWidth = 0
            minimumWidth = 0
            minHeight = 0
            minimumHeight = 0
            setPadding(dp(6), dp(7), dp(6), dp(7))
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            setOnClickListener { onClick() }
        }
    }

    private fun horizontalSpace(dpWidth: Int): View {
        return View(this).apply {
            layoutParams = LinearLayout.LayoutParams(dp(dpWidth), 1)
        }
    }

    private fun createRoundedBg(hexColor: String, radius: Float): GradientDrawable {
        return GradientDrawable().apply {
            setColor(Color.parseColor(hexColor))
            cornerRadius = radius
        }
    }

    private fun createBadge(label: String, hexColor: String, gravityFlag: Int, rot: Float): TextView {
        val colorInt = Color.parseColor(hexColor)
        return TextView(this).apply {
            text = label
            setTextColor(colorInt)
            textSize = 20f
            typeface = Typeface.DEFAULT_BOLD
            rotation = rot
            alpha = 0f
            setPadding(dp(14), dp(5), dp(14), dp(5))
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#CC18181B"))
                setStroke(dp(3), colorInt)
                cornerRadius = dp(10).toFloat()
            }
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                gravityFlag
            ).apply {
                setMargins(dp(20), dp(20), dp(20), dp(20))
            }
        }
    }

    private fun renderCategoryButtons() {
        categoryButtonsContainer.removeAllViews()

        if (categories.size >= 2) {
            swipeHintText.text = "Geser kanan → ${categories[0].folder}  |  Geser kiri → ${categories[1].folder}"
            badgeRight.text = "${categories[0].folder.uppercase()} →"
            badgeLeft.text = "← ${categories[1].folder.uppercase()}"
        } else if (categories.size == 1) {
            swipeHintText.text = "Geser kanan atau tap tombol untuk masuk ke ${categories[0].folder}"
            badgeRight.text = "${categories[0].folder.uppercase()} →"
        }

        val scrollParams = buttonsScrollView.layoutParams
        scrollParams.height = if (categories.size > 4) dp(122) else LinearLayout.LayoutParams.WRAP_CONTENT
        buttonsScrollView.layoutParams = scrollParams

        for (i in categories.indices step 2) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply {
                    bottomMargin = dp(6)
                }
            }

            for (offset in 0..1) {
                val idx = i + offset
                if (idx >= categories.size) break
                val cat = categories[idx]
                val colorHex = buttonColors[idx % buttonColors.size]
                val prefix = if (cat.key.isNotEmpty()) "[${cat.key.uppercase()}] " else ""

                val btn = Button(this).apply {
                    text = "$prefix${cat.folder}"
                    setTextColor(Color.WHITE)
                    textSize = 14f
                    isAllCaps = false
                    typeface = Typeface.DEFAULT_BOLD
                    background = createRoundedBg(colorHex, dp(10).toFloat())
                    layoutParams = LinearLayout.LayoutParams(0, dp(46), 1f).apply {
                        if (offset == 0 && idx + 1 < categories.size) {
                            rightMargin = dp(6)
                        }
                    }
                    setOnClickListener { executeMove(cat.folder) }
                }
                row.addView(btn)
            }
            categoryButtonsContainer.addView(row)
        }
    }

    private fun showSettingsDialog(isStartup: Boolean) {
        val wrapper = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(14), dp(18), dp(8))
            setBackgroundColor(Color.parseColor("#18181B"))
        }

        val info = TextView(this).apply {
            text = "Atur nama subfolder tujuan & tombol shortcut (opsional untuk keyboard)."
            setTextColor(Color.parseColor("#A1A1AA"))
            textSize = 12f
            setPadding(0, 0, 0, dp(10))
        }
        wrapper.addView(info)

        val scroll = ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(250)
            )
        }

        val rowsContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        scroll.addView(rowsContainer)
        wrapper.addView(scroll)

        data class RowInputs(val container: LinearLayout, val folderEdit: EditText, val keyEdit: EditText)
        val rowInputsList = mutableListOf<RowInputs>()

        fun addCategoryRow(folderVal: String, keyVal: String) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, dp(4), 0, dp(4))
            }

            val folderEdit = EditText(this).apply {
                setText(folderVal)
                hint = "Nama folder"
                setHintTextColor(Color.parseColor("#71717A"))
                setTextColor(Color.WHITE)
                textSize = 14f
                background = createRoundedBg("#27272A", dp(8).toFloat())
                setPadding(dp(10), dp(8), dp(10), dp(8))
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }

            val keyEdit = EditText(this).apply {
                setText(keyVal)
                hint = "Key"
                setHintTextColor(Color.parseColor("#71717A"))
                setTextColor(Color.parseColor("#22C55E"))
                textSize = 14f
                typeface = Typeface.DEFAULT_BOLD
                gravity = Gravity.CENTER
                inputType = InputType.TYPE_CLASS_TEXT
                filters = arrayOf(InputFilter.LengthFilter(1))
                background = createRoundedBg("#27272A", dp(8).toFloat())
                setPadding(dp(6), dp(8), dp(6), dp(8))
                layoutParams = LinearLayout.LayoutParams(dp(48), LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                    leftMargin = dp(6)
                    rightMargin = dp(6)
                }
            }

            val item = RowInputs(row, folderEdit, keyEdit)

            val delBtn = Button(this).apply {
                text = "X"
                setTextColor(Color.WHITE)
                textSize = 12f
                typeface = Typeface.DEFAULT_BOLD
                background = createRoundedBg("#EF4444", dp(8).toFloat())
                minWidth = 0
                minimumWidth = 0
                layoutParams = LinearLayout.LayoutParams(dp(38), dp(38))
                setOnClickListener {
                    if (rowInputsList.size <= 1) {
                        Toast.makeText(this@MainActivity, "Minimal harus ada 1 folder", Toast.LENGTH_SHORT).show()
                    } else {
                        rowsContainer.removeView(row)
                        rowInputsList.remove(item)
                    }
                }
            }

            row.addView(folderEdit)
            row.addView(keyEdit)
            row.addView(delBtn)
            rowsContainer.addView(row)
            rowInputsList.add(item)
        }

        for (cat in categories) {
            addCategoryRow(cat.folder, cat.key)
        }

        val addMoreBtn = Button(this).apply {
            text = "+ Tambah Baris Kategori"
            setTextColor(Color.WHITE)
            textSize = 13f
            isAllCaps = false
            typeface = Typeface.DEFAULT_BOLD
            background = createRoundedBg("#3F3F46", dp(8).toFloat())
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = dp(8)
            }
            setOnClickListener {
                val nextNum = (rowInputsList.size + 1).toString()
                addCategoryRow("", if (nextNum.length == 1) nextNum else "")
                scroll.post { scroll.fullScroll(View.FOCUS_DOWN) }
            }
        }
        wrapper.addView(addMoreBtn)

        val dialog = AlertDialog.Builder(this)
            .setTitle("Pengaturan Kategori & Shortcut")
            .setView(wrapper)
            .setCancelable(!isStartup)
            .setPositiveButton(if (isStartup) "Simpan & Pilih Folder" else "Simpan", null)
            .apply {
                if (!isStartup) {
                    setNegativeButton("Batal", null)
                }
            }
            .create()

        dialog.setOnShowListener {
            dialog.window?.setBackgroundDrawable(createRoundedBg("#18181B", dp(14).toFloat()))
            val saveBtn = dialog.getButton(AlertDialog.BUTTON_POSITIVE)
            saveBtn.setTextColor(Color.parseColor("#22C55E"))
            saveBtn.setOnClickListener {
                val updated = mutableListOf<CategoryItem>()
                val usedFolders = mutableSetOf<String>()
                val usedKeys = mutableSetOf<String>()

                for (r in rowInputsList) {
                    val fClean = sanitizeFolderName(r.folderEdit.text.toString())
                    val kClean = r.keyEdit.text.toString().trim().lowercase()

                    if (fClean.isEmpty()) {
                        Toast.makeText(this, "Nama folder nggak boleh kosong", Toast.LENGTH_SHORT).show()
                        return@setOnClickListener
                    }
                    if (fClean.lowercase() in usedFolders) {
                        Toast.makeText(this, "Nama folder '$fClean' duplikat", Toast.LENGTH_SHORT).show()
                        return@setOnClickListener
                    }
                    if (kClean.isNotEmpty() && kClean in usedKeys) {
                        Toast.makeText(this, "Tombol '$kClean' dipakai lebih dari 1 folder", Toast.LENGTH_SHORT).show()
                        return@setOnClickListener
                    }

                    usedFolders.add(fClean.lowercase())
                    if (kClean.isNotEmpty()) usedKeys.add(kClean)
                    updated.add(CategoryItem(fClean, kClean))
                }

                categories = updated
                saveCategories()
                ensureSubfolders()
                renderCategoryButtons()
                dialog.dismiss()

                if (isStartup) {
                    checkStorageAndPickFolder()
                }
            }
        }
        dialog.show()
    }

    private fun showQuickAddDialog() {
        val wrapper = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(14), dp(20), dp(8))
            setBackgroundColor(Color.parseColor("#18181B"))
        }

        val folderEdit = EditText(this).apply {
            hint = "Nama subfolder baru (misal: Liburan)"
            setHintTextColor(Color.parseColor("#71717A"))
            setTextColor(Color.WHITE)
            textSize = 14f
            background = createRoundedBg("#27272A", dp(8).toFloat())
            setPadding(dp(12), dp(10), dp(12), dp(10))
        }

        val nextAutoKey = if (categories.size < 9) (categories.size + 1).toString() else ""
        val keyEdit = EditText(this).apply {
            setText(nextAutoKey)
            hint = "Tombol shortcut 1 huruf/angka (opsional)"
            setHintTextColor(Color.parseColor("#71717A"))
            setTextColor(Color.parseColor("#22C55E"))
            textSize = 14f
            typeface = Typeface.DEFAULT_BOLD
            filters = arrayOf(InputFilter.LengthFilter(1))
            background = createRoundedBg("#27272A", dp(8).toFloat())
            setPadding(dp(12), dp(10), dp(12), dp(10))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = dp(10)
            }
        }

        wrapper.addView(folderEdit)
        wrapper.addView(keyEdit)

        val dialog = AlertDialog.Builder(this)
            .setTitle("Tambah Kategori Cepat")
            .setView(wrapper)
            .setPositiveButton("Tambahkan", null)
            .setNegativeButton("Batal", null)
            .create()

        dialog.setOnShowListener {
            dialog.window?.setBackgroundDrawable(createRoundedBg("#18181B", dp(14).toFloat()))
            val addBtn = dialog.getButton(AlertDialog.BUTTON_POSITIVE)
            addBtn.setTextColor(Color.parseColor("#22C55E"))
            addBtn.setOnClickListener {
                val fClean = sanitizeFolderName(folderEdit.text.toString())
                val kClean = keyEdit.text.toString().trim().lowercase()

                if (fClean.isEmpty()) {
                    Toast.makeText(this, "Isi nama foldernya dulu", Toast.LENGTH_SHORT).show()
                    return@setOnClickListener
                }
                if (categories.any { it.folder.equals(fClean, ignoreCase = true) }) {
                    Toast.makeText(this, "Folder '$fClean' udah ada", Toast.LENGTH_SHORT).show()
                    return@setOnClickListener
                }
                if (kClean.isNotEmpty() && categories.any { it.key.equals(kClean, ignoreCase = true) }) {
                    Toast.makeText(this, "Tombol '$kClean' udah dipakai kategori lain", Toast.LENGTH_SHORT).show()
                    return@setOnClickListener
                }

                categories.add(CategoryItem(fClean, kClean))
                saveCategories()
                ensureSubfolders()
                renderCategoryButtons()
                dialog.dismiss()
            }
        }
        dialog.show()
    }

    private fun checkStorageAndPickFolder() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            if (!Environment.isExternalStorageManager()) {
                Toast.makeText(this, "Aktifin izin Akses Semua File dulu", Toast.LENGTH_LONG).show()
                val intent = Intent(
                    Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                    Uri.parse("package:$packageName")
                )
                startActivity(intent)
                return
            }
            folderPickerLauncher.launch(null)
        } else {
            val readGranted = ContextCompat.checkSelfPermission(
                this, Manifest.permission.READ_EXTERNAL_STORAGE
            ) == PackageManager.PERMISSION_GRANTED
            val writeGranted = ContextCompat.checkSelfPermission(
                this, Manifest.permission.WRITE_EXTERNAL_STORAGE
            ) == PackageManager.PERMISSION_GRANTED

            if (readGranted && writeGranted) {
                folderPickerLauncher.launch(null)
            } else {
                legacyPermissionLauncher.launch(
                    arrayOf(
                        Manifest.permission.READ_EXTERNAL_STORAGE,
                        Manifest.permission.WRITE_EXTERNAL_STORAGE
                    )
                )
            }
        }
    }

    private fun resolveTreeUriToPath(uri: Uri): String? {
        val docId = DocumentsContract.getTreeDocumentId(uri)
        if (docId.startsWith("primary:")) {
            val subPath = docId.removePrefix("primary:")
            val base = Environment.getExternalStorageDirectory().absolutePath
            return if (subPath.isEmpty()) base else "$base/$subPath"
        }
        val parts = docId.split(":")
        if (parts.size == 2) {
            return "/storage/${parts[0]}/${parts[1]}"
        }
        return null
    }

    private fun loadDirectory(dir: File, allowEmptyCompletion: Boolean = false) {
        if (!dir.exists() || !dir.isDirectory) {
            Toast.makeText(this, "Folder nggak ditemuin", Toast.LENGTH_SHORT).show()
            return
        }

        val allValidExts = imageExts + videoExts
        val files = dir.listFiles { file ->
            file.isFile && file.extension.lowercase() in allValidExts
        }?.sortedBy { it.name.lowercase() } ?: emptyList()

        if (files.isEmpty() && !allowEmptyCompletion) {
            Toast.makeText(this, "Nggak ada file foto atau video di folder ini", Toast.LENGTH_SHORT).show()
            return
        }

        stopVideoSafely()
        currentDir = dir
        saveLastFolder(dir.absolutePath)
        ensureSubfolders()
        mediaFiles = files
        currentIndex = 0
        historyStack.clear()
        skippedFiles.clear()

        renderCurrentMedia()
    }

    private fun retrySkippedMedia() {
        val validSkipped = skippedFiles.filter { it.exists() }
        if (validSkipped.isEmpty()) {
            Toast.makeText(this, "Semua file yang dilewati sudah nggak ada di folder utama", Toast.LENGTH_SHORT).show()
            skippedFiles.clear()
            renderCurrentMedia()
            return
        }
        mediaFiles = validSkipped
        currentIndex = 0
        historyStack.clear()
        skippedFiles.clear()
        renderCurrentMedia()
    }

    private fun stopVideoSafely() {
        videoHandler.removeCallbacks(videoProgressRunnable)
        activeMediaPlayer = null
        try {
            if (videoView.isPlaying) {
                videoView.stopPlayback()
            } else {
                videoView.suspend()
            }
        } catch (_: Exception) {
        }
    }

    private fun renderCurrentMedia() {
        stopVideoSafely()
        cardContainer.animate().cancel()
        cardContainer.translationX = 0f
        cardContainer.rotation = 0f
        badgeRight.alpha = 0f
        badgeLeft.alpha = 0f
        isAnimating = false

        photoView.visibility = View.GONE
        videoWrapper.visibility = View.GONE
        photoZoomBar.visibility = View.GONE
        videoControlBar.visibility = View.GONE

        if (currentIndex >= mediaFiles.size) {
            currentIsVideo = false
            cardContainer.visibility = View.GONE
            bottomPanel.visibility = View.GONE
            centerStateContainer.visibility = View.VISIBLE

            val dirName = currentDir?.name ?: "Folder"
            val unSortedExisting = skippedFiles.filter { it.exists() }

            centerInfoTitle.visibility = View.VISIBLE
            centerInfoDesc.visibility = View.VISIBLE
            btnRepeatFolder.visibility = View.VISIBLE
            btnPickFolder.text = "Pilih Folder Lain"

            if (unSortedExisting.isNotEmpty()) {
                statusText.text = "Selesai! (${unSortedExisting.size} media belum tersortir)"
                filenameText.text = "Folder aktif: $dirName"
                centerInfoTitle.text = "Ada ${unSortedExisting.size} Media Belum Tersortir"
                centerInfoDesc.setTextColor(Color.parseColor("#FBBF24"))
                centerInfoDesc.text = "Kamu melewati ${unSortedExisting.size} file di folder \"$dirName\". File tersebut masih berada di folder utama."
                btnSortSkipped.text = "Sortir Media yang Dilewati (${unSortedExisting.size})"
                btnSortSkipped.visibility = View.VISIBLE
            } else {
                statusText.text = "Selesai! Semua media udah disortir"
                filenameText.text = "Subfolder tersimpan di $dirName"
                centerInfoTitle.text = "Semua Media Sudah Tersortir!"
                centerInfoDesc.setTextColor(Color.parseColor("#A1A1AA"))
                centerInfoDesc.text = "Seluruh foto dan video di folder \"$dirName\" sudah dipindahkan ke subfolder masing-masing."
                btnSortSkipped.visibility = View.GONE
            }

            updateHeaderActionStates()
            return
        }

        centerStateContainer.visibility = View.GONE
        cardContainer.visibility = View.VISIBLE
        bottomPanel.visibility = View.VISIBLE

        val file = mediaFiles[currentIndex]
        val ext = file.extension.lowercase()
        currentIsVideo = ext in videoExts
        val folderLabel = currentDir?.name ?: ""
        val skipInfo = if (skippedFiles.isNotEmpty()) "  •  Skip: ${skippedFiles.size}" else ""

        if (currentIsVideo) {
            statusText.text = "[$folderLabel] Video ${currentIndex + 1}/${mediaFiles.size}$skipInfo"
            filenameText.text = file.name
            videoWrapper.visibility = View.VISIBLE
            videoControlBar.visibility = View.VISIBLE
            startVideoPlayer(file)
        } else {
            statusText.text = "[$folderLabel] Foto ${currentIndex + 1}/${mediaFiles.size}$skipInfo"
            filenameText.text = file.name
            photoView.visibility = View.VISIBLE
            photoZoomBar.visibility = View.VISIBLE
            zoomSeekBar.progress = 0
            zoomPercentText.text = "1.0x"
            val bitmap = decodeSampledBitmap(file, 1440, 1440)
            photoView.setImageBitmap(bitmap)
        }

        updateHeaderActionStates()
    }

    private fun startVideoPlayer(file: File) {
        videoSeekBar.progress = 0
        videoTimeText.text = "00:00/00:00"
        btnVideoPlayPause.text = "❚❚"
        btnVideoPlayPause.background = createRoundedBg("#22C55E", dp(8).toFloat())

        videoView.setVideoPath(file.absolutePath)
        videoView.setOnPreparedListener { mp ->
            activeMediaPlayer = mp
            mp.isLooping = true
            val vol = if (isVideoMuted) 0f else 1f
            mp.setVolume(vol, vol)
            videoSeekBar.max = mp.duration
            videoTimeText.text = "00:00/${formatMs(mp.duration)}"
            mp.start()
            videoHandler.post(videoProgressRunnable)
        }
        videoView.setOnErrorListener { _, _, _ ->
            Toast.makeText(this, "Format video nggak didukung pemutar bawaan", Toast.LENGTH_SHORT).show()
            true
        }
    }

    private fun toggleVideoPlayPause() {
        if (!currentIsVideo) return
        if (videoView.isPlaying) {
            videoView.pause()
            btnVideoPlayPause.text = "▶"
            btnVideoPlayPause.background = createRoundedBg("#3B82F6", dp(8).toFloat())
        } else {
            videoView.start()
            btnVideoPlayPause.text = "❚❚"
            btnVideoPlayPause.background = createRoundedBg("#22C55E", dp(8).toFloat())
        }
    }

    private fun stopVideoToStart() {
        if (!currentIsVideo) return
        if (videoView.isPlaying) {
            videoView.pause()
        }
        videoView.seekTo(0)
        videoSeekBar.progress = 0
        videoTimeText.text = "00:00/${formatMs(videoView.duration)}"
        btnVideoPlayPause.text = "▶"
        btnVideoPlayPause.background = createRoundedBg("#3B82F6", dp(8).toFloat())
    }

    private fun toggleVideoMute() {
        isVideoMuted = !isVideoMuted
        val vol = if (isVideoMuted) 0f else 1f
        activeMediaPlayer?.setVolume(vol, vol)
        if (isVideoMuted) {
            btnVideoMute.text = "Bisu"
            btnVideoMute.background = createRoundedBg("#EF4444", dp(8).toFloat())
        } else {
            btnVideoMute.text = "Suara"
            btnVideoMute.background = createRoundedBg("#3F3F46", dp(8).toFloat())
        }
    }

    private fun decodeSampledBitmap(file: File, reqWidth: Int, reqHeight: Int): Bitmap? {
        return try {
            val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(file.absolutePath, options)

            var inSampleSize = 1
            if (options.outHeight > reqHeight || options.outWidth > reqWidth) {
                val halfHeight = options.outHeight / 2
                val halfWidth = options.outWidth / 2
                while (halfHeight / inSampleSize >= reqHeight && halfWidth / inSampleSize >= reqWidth) {
                    inSampleSize *= 2
                }
            }

            val decodeOptions = BitmapFactory.Options().apply { this.inSampleSize = inSampleSize }
            val rawBitmap = BitmapFactory.decodeFile(file.absolutePath, decodeOptions) ?: return null

            val exif = ExifInterface(file.absolutePath)
            val orientation = exif.getAttributeInt(
                ExifInterface.TAG_ORIENTATION,
                ExifInterface.ORIENTATION_NORMAL
            )
            val angle = when (orientation) {
                ExifInterface.ORIENTATION_ROTATE_90 -> 90f
                ExifInterface.ORIENTATION_ROTATE_180 -> 180f
                ExifInterface.ORIENTATION_ROTATE_270 -> 270f
                else -> 0f
            }

            if (angle != 0f) {
                val matrix = Matrix().apply { postRotate(angle) }
                Bitmap.createBitmap(rawBitmap, 0, 0, rawBitmap.width, rawBitmap.height, matrix, true)
            } else {
                rawBitmap
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun animateSwipe(targetFolder: String, isRight: Boolean) {
        if (isAnimating || currentIndex >= mediaFiles.size) return
        isAnimating = true

        val screenW = resources.displayMetrics.widthPixels.toFloat()
        val targetX = if (isRight) screenW * 1.3f else -screenW * 1.3f
        val targetRot = if (isRight) 18f else -18f

        cardContainer.animate()
            .translationX(targetX)
            .rotation(targetRot)
            .setDuration(200)
            .withEndAction { executeMove(targetFolder) }
            .start()
    }

    private fun getUniqueDestFile(destFolder: File, filename: String): File {
        var candidate = File(destFolder, filename)
        if (!candidate.exists()) return candidate

        val dotIdx = filename.lastIndexOf('.')
        val base = if (dotIdx > 0) filename.substring(0, dotIdx) else filename
        val ext = if (dotIdx > 0) filename.substring(dotIdx) else ""
        var counter = 1
        while (candidate.exists()) {
            candidate = File(destFolder, "${base}_$counter$ext")
            counter++
        }
        return candidate
    }

    private fun executeMove(targetFolderName: String) {
        val dir = currentDir ?: return
        if (currentIndex >= mediaFiles.size) return

        stopVideoSafely()

        val srcFile = mediaFiles[currentIndex]
        val destFolder = File(dir, targetFolderName).apply { mkdirs() }
        val destFile = getUniqueDestFile(destFolder, srcFile.name)

        try {
            if (srcFile.exists()) {
                val moved = srcFile.renameTo(destFile)
                if (!moved) {
                    srcFile.copyTo(destFile, overwrite = true)
                    srcFile.delete()
                }
                historyStack.addLast(SortRecord(srcFile, destFile, currentIndex, wasSkipped = false))
            }
            currentIndex++
            renderCurrentMedia()
        } catch (e: Exception) {
            Toast.makeText(this, "Gagal mindahin file: ${e.message}", Toast.LENGTH_SHORT).show()
            renderCurrentMedia()
        }
    }

    private fun skipCurrentMedia() {
        if (isAnimating || currentDir == null || currentIndex >= mediaFiles.size) return
        stopVideoSafely()

        val srcFile = mediaFiles[currentIndex]
        if (srcFile.exists() && !skippedFiles.contains(srcFile)) {
            skippedFiles.add(srcFile)
        }
        historyStack.addLast(SortRecord(srcFile, null, currentIndex, wasSkipped = true))
        currentIndex++
        renderCurrentMedia()
    }

    private fun undoLastMove() {
        if (isAnimating || historyStack.isEmpty()) return
        stopVideoSafely()
        val last = historyStack.removeLast()

        try {
            if (last.wasSkipped) {
                skippedFiles.remove(last.originalFile)
            } else if (last.movedFile != null && last.movedFile.exists()) {
                val restored = last.movedFile.renameTo(last.originalFile)
                if (!restored) {
                    last.movedFile.copyTo(last.originalFile, overwrite = true)
                    last.movedFile.delete()
                }
            }
            currentIndex = last.index
            renderCurrentMedia()
        } catch (e: Exception) {
            Toast.makeText(this, "Gagal batalin: ${e.message}", Toast.LENGTH_SHORT).show()
        }
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        if (currentIndex >= mediaFiles.size || cardContainer.visibility != View.VISIBLE) {
            return super.onKeyDown(keyCode, event)
        }

        if (keyCode == KeyEvent.KEYCODE_SPACE && currentIsVideo) {
            toggleVideoPlayPause()
            return true
        }

        if (keyCode == KeyEvent.KEYCODE_DEL) {
            undoLastMove()
            return true
        }

        val pressedChar = when (keyCode) {
            in KeyEvent.KEYCODE_NUMPAD_0..KeyEvent.KEYCODE_NUMPAD_9 ->
                (keyCode - KeyEvent.KEYCODE_NUMPAD_0).toString()
            else -> {
                val uni = event?.unicodeChar ?: 0
                if (uni != 0) uni.toChar().lowercaseChar().toString() else ""
            }
        }

        if (pressedChar.isNotEmpty()) {
            val matched = categories.find { it.key.equals(pressedChar, ignoreCase = true) }
            if (matched != null) {
                executeMove(matched.folder)
                return true
            }
            if (pressedChar == "0" || pressedChar == "s") {
                skipCurrentMedia()
                return true
            }
            if (pressedChar == "z") {
                undoLastMove()
                return true
            }
        }

        return super.onKeyDown(keyCode, event)
    }
}
