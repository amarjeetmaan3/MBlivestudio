package com.mblivestudio

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.media.AudioDeviceCallback
import android.media.AudioManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.SurfaceHolder
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.view.inputmethod.InputMethodManager
import android.widget.*
import com.mblivestudio.filters.CameraLayoutFilterRender
import com.mblivestudio.filters.OverlaySurfaceFilterRender
import com.pedro.common.ConnectChecker
import com.pedro.encoder.input.gl.render.filters.`object`.ImageObjectFilterRender
import com.pedro.encoder.utils.gl.AspectRatioMode
import com.pedro.library.rtmp.RtmpCamera2
import com.google.api.services.youtube.YouTube
import com.pedro.library.view.OpenGlView

internal enum class MicRoute { PHONE, BLUETOOTH, WIRED }

class MainActivity : Activity(), ConnectChecker, SurfaceHolder.Callback {

    internal lateinit var rtmpCamera: RtmpCamera2
    internal lateinit var openGlView: OpenGlView
    internal lateinit var overlayContainer: RelativeLayout
    internal lateinit var imageFilterRender: ImageObjectFilterRender
    internal val cameraLayoutFilter = CameraLayoutFilterRender()
    internal val overlaySurfaceFilter = OverlaySurfaceFilterRender()   // hardware overlay (beta)
    internal var useHardwareOverlay = false

    internal lateinit var dragScoreboard: LinearLayout
    internal lateinit var scoreMainText: TextView
    internal lateinit var scoreSubText: TextView

    internal lateinit var btnGoLive: Button
    internal lateinit var btnStreamsManager: Button
    internal lateinit var ivProfilePhoto: ImageView
    internal lateinit var tvLiveTimer: TextView
    internal lateinit var tvViewerCount: TextView
    internal lateinit var tvApiQuota: TextView

    internal lateinit var commentsPanel: LinearLayout
    internal lateinit var tvCommentsFeed: TextView
    internal lateinit var commentsScrollView: ScrollView
    internal lateinit var tvStreamChatOverlay: TextView
    
    internal lateinit var switchChatSync: Switch
    internal lateinit var switchViewerSync: Switch
    internal lateinit var switchShowQuota: Switch
    internal lateinit var switchShowViewers: Switch
    internal lateinit var switchStreamHud: Switch
    internal lateinit var switchHardwareOverlay: Switch
    internal lateinit var switchHardwareOverlayFlip: Switch

    internal lateinit var btnOverlayMenu: ImageButton
    internal lateinit var btnOverlayDone: Button
    internal var currentMode = "DRAG"
    internal val resizeHandles = mutableListOf<View>()
    internal val cropFrameViews = mutableListOf<View>()

    internal var selectedOverlay: View? = null
    internal val lockedOverlays = mutableSetOf<View>()
    
    internal var isAudioMuted = false
    internal var isBluetoothMicActive = false
    internal lateinit var audioManager: AudioManager

    internal var detectedMicRoute = MicRoute.PHONE
    internal var audioDeviceCallback: AudioDeviceCallback? = null
    internal var scoStateReceiver: android.content.BroadcastReceiver? = null
    internal val scoConnectTimeoutHandler = Handler(Looper.getMainLooper())

    internal val PICK_IMAGE_REQUEST = 101
    internal val PICK_THUMBNAIL_REQUEST = 103
    internal val WEB_FILE_REQUEST = 104
    internal var webFileCallback: android.webkit.ValueCallback<Array<android.net.Uri>>? = null


    internal var retryCount = 0
    internal val MAX_RETRIES = 120   // ~20 minutes of reconnect attempts
    internal var generatedRtmpUrl: String? = null

    internal var pendingRefresh = false
    internal var refreshQueued = false
    internal var surfaceReady = false
    internal var isBackgrounded = false

    internal var bitmapA: Bitmap? = null
    internal var canvasA: Canvas? = null
    internal var bitmapB: Bitmap? = null
    internal var canvasB: Canvas? = null
    internal var useBufferA = true

    internal var streamWidth = 1280
    internal var streamHeight = 720
    internal var streamBitrate = 3_000_000
    internal var streamFps = 30 

    internal var pendingTitle: String = ""
    internal var pendingDesc: String = ""
    internal var pendingTags: List<String> = emptyList()
    internal var pendingCategoryId: String = "17"
    internal var pendingPrivacy: String = "unlisted"
    internal var pendingScheduleTimeMs: Long = 0L
    internal var pendingThumbnailUri: android.net.Uri? = null
    internal var thumbnailPreviewImageView: ImageView? = null

    internal var youtubeClient: YouTube? = null
    internal var currentLiveChatId: String? = null
    internal var currentBroadcastId: String? = null
    internal var currentStreamId: String? = null
    
    internal var chatNextPageToken: String? = null
    internal var chatPollingActive = false
    internal val chatHandler = Handler(Looper.getMainLooper())
    
    internal val streamChatHistory = mutableListOf<String>()

    internal var dailyQuotaUsed = 0

    internal var liveStartTimeMillis: Long = 0L
    internal var timerRunning = false
    internal val timerHandler = Handler(Looper.getMainLooper())
    internal val timerRunnable = object : Runnable {
        override fun run() {
            if (!timerRunning) return
            val elapsed = System.currentTimeMillis() - liveStartTimeMillis
            val hours = elapsed / 3_600_000
            val minutes = (elapsed / 60_000) % 60
            val seconds = (elapsed / 1000) % 60
            tvLiveTimer.text = String.format("%02d:%02d:%02d", hours, minutes, seconds)
            timerHandler.postDelayed(this, 1000)
        }
    }

    internal fun lockOrientation() {
        val isLandscape = resources.configuration.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE
        requestedOrientation = if (isLandscape) {
            ActivityInfo.SCREEN_ORIENTATION_USER_LANDSCAPE
        } else {
            ActivityInfo.SCREEN_ORIENTATION_USER_PORTRAIT
        }
    }

    internal fun unlockOrientation() {
        requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_USER
    }

    private fun updateStreamDimensions(orientation: Int) {
        val maxDim = maxOf(streamWidth, streamHeight)
        val minDim = minOf(streamWidth, streamHeight)
        val isLandscape = orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE
        streamWidth = if (isLandscape) maxDim else minDim
        streamHeight = if (isLandscape) minDim else maxDim
    }

    private fun applyImmersiveFullscreen() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) window.setDecorFitsSystemWindows(false)
        window.decorView.systemUiVisibility = (
            View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                or View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                or View.SYSTEM_UI_FLAG_FULLSCREEN
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            window.attributes.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }
    }

    override fun attachBaseContext(newBase: Context?) {
        super.attachBaseContext(newBase)
        System.setProperty("java.net.preferIPv4Stack", "true")
        System.setProperty("java.net.preferIPv6Addresses", "false")
    }

    override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {
        super.onConfigurationChanged(newConfig)
        if (!rtmpCamera.isStreaming) {
            updateStreamDimensions(newConfig.orientation)
            if (surfaceReady && rtmpCamera.isOnPreview) {
                try { rtmpCamera.stopPreview() } catch (e: Exception) {}
                Handler(Looper.getMainLooper()).postDelayed({ tryStartCameraPreview() }, 300)
            }
        }
        updateSnapshot()
        setupSmart16by9Layout()
        // Re-check once the new screen size has really been laid out (rotation can report sizes late).
        findViewById<View>(R.id.rootLayout)?.postDelayed({ applySettingsSheetOrientation(); refreshTopBarFit() }, 250)
    }

    /** Portrait: one column, 336dp card. Landscape: three columns across most of the screen width. */
    private fun applySettingsSheetOrientation() {
        val sheet = findViewById<LinearLayout>(R.id.popupSettings) ?: return
        val columns = findViewById<LinearLayout>(R.id.settingsColumns) ?: return
        val cols = listOf(R.id.settingsCol1, R.id.settingsCol2, R.id.settingsCol3).map { findViewById<LinearLayout>(it) }
        // Decide from the real on-screen size, not from cached metrics (those can be stale right after rotating).
        val root = findViewById<View>(R.id.rootLayout)
        val rootW = root?.width ?: 0
        val rootH = root?.height ?: 0
        val isLandscape = if (rootW > 0 && rootH > 0) rootW > rootH
            else resources.configuration.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE
        val screenW = if (rootW > 0) rootW else resources.displayMetrics.widthPixels
        sheet.layoutParams = sheet.layoutParams.apply {
            width = if (isLandscape) minOf((screenW * 0.9f).toInt(), dp(960)) else dp(336)
        }
        columns.orientation = if (isLandscape) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL
        cols.forEachIndexed { i, col ->
            col.layoutParams = if (isLandscape) {
                LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    if (i < cols.size - 1) marginEnd = dp(14)
                }
            } else {
                LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
            }
        }
        findViewById<View>(R.id.btnCloseSettings)?.visibility = if (isLandscape) View.GONE else View.VISIBLE
        sheet.requestLayout()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) applyImmersiveFullscreen()
    }

    @SuppressLint("SetJavaScriptEnabled", "ClickableViewAccessibility")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        
        requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_USER

        updateStreamDimensions(resources.configuration.orientation)

        applyImmersiveFullscreen()
        
        setContentView(R.layout.activity_main)

        try { StreamingService.stop(this) } catch (e: Exception) {}

        openGlView = findViewById(R.id.surfaceView)
        openGlView.holder.addCallback(this)
        
        rtmpCamera = RtmpCamera2(openGlView, this)
        val appPrefs = getSharedPreferences(SETTINGS_PREFS, Context.MODE_PRIVATE)
        if (appPrefs.getBoolean("hw_overlay_pending", false)) {
            // the app closed unexpectedly right after starting in hardware-overlay mode -> switch it off automatically
            appPrefs.edit().putBoolean("hw_overlay", false).putBoolean("hw_overlay_pending", false).apply()
            Toast.makeText(this, "Hardware overlay was switched off (app closed unexpectedly).", Toast.LENGTH_LONG).show()
        }
        useHardwareOverlay = appPrefs.getBoolean("hw_overlay", true)
        AudioEngine.enabled = true
        overlaySurfaceFilter.flipY = appPrefs.getBoolean("hw_overlay_flip", false)

        imageFilterRender = ImageObjectFilterRender()
        audioManager = getSystemService(Context.AUDIO_SERVICE) as AudioManager
        clearBluetoothRoute()
        registerAudioDeviceMonitoring()

        overlayContainer = findViewById(R.id.overlayContainer)
        setupOverlayLayerOrder()

        setupSmart16by9Layout()

        dragScoreboard = findViewById(R.id.dragScoreboard)
        scoreMainText = findViewById(R.id.scoreMainText)
        scoreSubText = findViewById(R.id.scoreSubText)

        btnGoLive = findViewById(R.id.btnGoLive)
        btnStreamsManager = findViewById(R.id.btnStreamsManager)
        ivProfilePhoto = findViewById(R.id.ivProfilePhoto)
        tvLiveTimer = findViewById(R.id.tvLiveTimer)
        tvViewerCount = findViewById(R.id.tvViewerCount)
        tvApiQuota = findViewById(R.id.tvApiQuota)
        setupTopBarAutoFit()
        
        loadQuota()

        commentsPanel = findViewById(R.id.commentsPanel)
        tvCommentsFeed = findViewById(R.id.tvCommentsFeed)
        commentsScrollView = findViewById(R.id.commentsScrollView)
        tvStreamChatOverlay = findViewById(R.id.tvStreamChatOverlay)
        tvStreamChatOverlay.setOnTouchListener(null)
        makeDraggableAndScalable(tvStreamChatOverlay)
        
        val tvChatDragHandle: TextView = findViewById(R.id.tvChatDragHandle)
        var cDx = 0f; var cDy = 0f
        tvChatDragHandle.setOnTouchListener { _, event -> 
            when (event.actionMasked) { 
                MotionEvent.ACTION_DOWN -> { cDx = commentsPanel.x - event.rawX; cDy = commentsPanel.y - event.rawY }
                MotionEvent.ACTION_MOVE -> { commentsPanel.x = event.rawX + cDx; commentsPanel.y = event.rawY + cDy } 
            }
            true 
        }

        val rootLayoutView: RelativeLayout = findViewById(R.id.rootLayout)
        val topControlBar: LinearLayout = findViewById(R.id.topControlBar)
        val leftActionDock: LinearLayout = findViewById(R.id.leftActionDock)
        val rightToolDock: LinearLayout = findViewById(R.id.rightToolDock)
        val zoomControlPill: LinearLayout = findViewById(R.id.zoomControlPill)

        rootLayoutView.setOnApplyWindowInsetsListener { _, insets ->
            val topInset = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                insets.displayCutout?.safeInsetTop ?: 0
            } else 0
            val leftInset = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                insets.displayCutout?.safeInsetLeft ?: 0
            } else 0
            val rightInset = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                insets.displayCutout?.safeInsetRight ?: 0
            } else 0
            val bottomInset = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                insets.displayCutout?.safeInsetBottom ?: 0
            } else 0

            topControlBar.setPadding(
                dp(14) + leftInset,
                dp(14) + topInset,
                dp(14) + rightInset,
                dp(10)
            )
            (leftActionDock.layoutParams as? RelativeLayout.LayoutParams)?.let {
                it.marginStart = dp(14) + leftInset
                leftActionDock.layoutParams = it
            }
            (rightToolDock.layoutParams as? RelativeLayout.LayoutParams)?.let {
                it.marginEnd = dp(14) + rightInset
                rightToolDock.layoutParams = it
            }
            (zoomControlPill.layoutParams as? RelativeLayout.LayoutParams)?.let {
                it.marginEnd = dp(16) + rightInset
                it.bottomMargin = dp(16) + bottomInset
                zoomControlPill.layoutParams = it
            }
            insets
        }

        val popupSettings: LinearLayout = findViewById(R.id.popupSettings)
        applySettingsSheetOrientation()
        val btnSettings: ImageButton = findViewById(R.id.btnSettings)
        val btnCloseSettings: Button = findViewById(R.id.btnCloseSettings)
        val btnCloseSettingsHeader: ImageButton = findViewById(R.id.btnCloseSettingsHeader)

        fun showSettingsSheet() {
            applySettingsSheetOrientation()
            popupSettings.alpha = 0f
            popupSettings.scaleX = 0.94f
            popupSettings.scaleY = 0.94f
            popupSettings.visibility = View.VISIBLE
            popupSettings.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(180).start()
        }

        fun hideSettingsSheet() {
            popupSettings.animate().alpha(0f).scaleX(0.96f).scaleY(0.96f).setDuration(140).withEndAction {
                popupSettings.visibility = View.GONE
            }.start()
        }

        btnSettings.setOnClickListener {
            if (popupSettings.visibility == View.VISIBLE) hideSettingsSheet() else showSettingsSheet()
        }
        btnCloseSettings.setOnClickListener { hideSettingsSheet() }
        btnCloseSettingsHeader.setOnClickListener { hideSettingsSheet() }

        switchChatSync = findViewById(R.id.switchChatSync)
        switchViewerSync = findViewById(R.id.switchViewerSync)
        switchShowQuota = findViewById(R.id.switchShowQuota)
        switchShowViewers = findViewById(R.id.switchShowViewers)

        switchShowQuota.setOnCheckedChangeListener { _, isChecked -> tvApiQuota.visibility = if (isChecked) View.VISIBLE else View.GONE }
        switchShowViewers.setOnCheckedChangeListener { _, isChecked -> tvViewerCount.visibility = if (chatPollingActive && isChecked) View.VISIBLE else View.GONE }

        val settingsPrefs = getSharedPreferences(SETTINGS_PREFS, Context.MODE_PRIVATE)
        switchStreamHud = findViewById(R.id.switchStreamHud)
        val switchWebOverlayControl: Switch = findViewById(R.id.switchWebOverlayControl)
        switchHardwareOverlay = findViewById(R.id.switchHardwareOverlay)
        switchHardwareOverlayFlip = findViewById(R.id.switchHardwareOverlayFlip)
        switchStreamHud.isChecked = settingsPrefs.getBoolean("stream_hud", false)
        switchWebOverlayControl.isChecked = settingsPrefs.getBoolean("web_overlay_control", false)
        switchHardwareOverlay.isChecked = settingsPrefs.getBoolean("hw_overlay", true)
        switchHardwareOverlayFlip.isChecked = settingsPrefs.getBoolean("hw_overlay_flip", false)
        switchStreamHud.setOnCheckedChangeListener { _, enabled ->
            settingsPrefs.edit().putBoolean("stream_hud", enabled).apply()
            if (enabled && rtmpCamera.isStreaming) StreamStats.start(this) else if (!enabled) StreamStats.stop()
        }
        switchWebOverlayControl.setOnCheckedChangeListener { _, enabled ->
            settingsPrefs.edit().putBoolean("web_overlay_control", enabled).apply()
            Toast.makeText(this, if (enabled) "Web Overlay page controls enabled. Turn off to move the overlay." else "Web Overlay page controls disabled.", Toast.LENGTH_SHORT).show()
        }
        switchHardwareOverlay.setOnCheckedChangeListener { _, enabled ->
            settingsPrefs.edit().putBoolean("hw_overlay", enabled).apply()
            Toast.makeText(this, "Restart the app to apply the hardware overlay setting.", Toast.LENGTH_SHORT).show()
        }
        switchHardwareOverlayFlip.setOnCheckedChangeListener { _, enabled ->
            settingsPrefs.edit().putBoolean("hw_overlay_flip", enabled).apply()
            Toast.makeText(this, "Restart the app to apply the overlay flip setting.", Toast.LENGTH_SHORT).show()
        }

        btnOverlayMenu = findViewById(R.id.btnOverlayMenu)
        btnOverlayDone = findViewById(R.id.btnOverlayDone)

        btnOverlayMenu.setOnClickListener {
            val target = selectedOverlay ?: return@setOnClickListener
            val popup = PopupMenu(this, btnOverlayMenu)
            val isLocked = target in lockedOverlays
            popup.menu.add(if (isLocked) "Unlock" else "Lock")
            if (!isLocked) popup.menu.add("Resize")
            if (!isLocked && target !is TextView && target.tag != "LOWER_THIRD") popup.menu.add("Crop")
            if (target is TextView || target is EditText || target.tag == "LOWER_THIRD") popup.menu.add("Change Color")
            if (visibleOverlayLayerCount() > 1) {
                popup.menu.add("Bring to Front")
                popup.menu.add("Bring Forward")
                popup.menu.add("Send Backward")
                popup.menu.add("Send to Back")
            }
            popup.setOnMenuItemClickListener { item ->
                when (item.title) {
                    "Lock" -> {
                        lockedOverlays.add(target)
                        Toast.makeText(this, "Overlay locked", Toast.LENGTH_SHORT).show()
                        updateOverlayMenuButtonPosition()
                    }
                    "Unlock" -> {
                        lockedOverlays.remove(target)
                        Toast.makeText(this, "Overlay unlocked", Toast.LENGTH_SHORT).show()
                        updateOverlayMenuButtonPosition()
                    }
                    "Resize" -> enterResizeMode(target)
                    "Crop" -> enterCropMode(target)
                    "Change Color" -> showCustomColorPickerDialog()
                    "Bring to Front" -> moveOverlayLayer(target, LayerMove.TO_FRONT)
                    "Bring Forward" -> moveOverlayLayer(target, LayerMove.FORWARD)
                    "Send Backward" -> moveOverlayLayer(target, LayerMove.BACKWARD)
                    "Send to Back" -> moveOverlayLayer(target, LayerMove.TO_BACK)
                }
                true
            }
            popup.show()
        }

        btnOverlayDone.setOnClickListener {
            currentMode = "DRAG"
            btnOverlayDone.visibility = View.GONE
            val root = findViewById<RelativeLayout>(R.id.rootLayout)
            resizeHandles.forEach { root.removeView(it) }
            resizeHandles.clear()
            cropFrameViews.forEach { root.removeView(it) }
            cropFrameViews.clear()
            selectedOverlay?.let { 
                if (it is EditText) it.clearFocus()
                it.setOnTouchListener(null)
                makeDraggableAndScalable(it) 
            }
            updateOverlayMenuButtonPosition()
            updateSnapshot()
        }

        val btnSwitchCamera: ImageButton = findViewById(R.id.btnSwitchCamera)
        val btnMicToggle: ImageButton = findViewById(R.id.btnMicToggle)
        val btnBluetoothMic: ImageButton = findViewById(R.id.btnBluetoothMic)
        
        findViewById<Button>(R.id.btnToggleComments).setOnClickListener {
            popupSettings.visibility = View.GONE
            commentsPanel.visibility = if (commentsPanel.visibility == View.VISIBLE) View.GONE else View.VISIBLE
        }

        findViewById<Button>(R.id.btnToggleStreamChat).setOnClickListener {
            popupSettings.visibility = View.GONE
            if (tvStreamChatOverlay.visibility == View.VISIBLE) {
                tvStreamChatOverlay.visibility = View.GONE
                updateSnapshot()
            } else {
                tvStreamChatOverlay.visibility = View.VISIBLE
                tvStreamChatOverlay.bringToFront()
                refreshChatOverlayText()
                updateSnapshot()
            }
        }

        findViewById<Button>(R.id.btnAddText).setOnClickListener { popupSettings.visibility = View.GONE; showAddTextDialog() }
        findViewById<Button>(R.id.btnAddWebOverlay).setOnClickListener { popupSettings.visibility = View.GONE; showAddWebDialog() }
        findViewById<Button>(R.id.btnAddLogo).setOnClickListener { popupSettings.visibility = View.GONE; val intent = Intent(Intent.ACTION_GET_CONTENT); intent.type = "image/*"; startActivityForResult(intent, PICK_IMAGE_REQUEST) }
        findViewById<Button>(R.id.btnToggleScore).setOnClickListener { popupSettings.visibility = View.GONE; if (dragScoreboard.visibility == View.VISIBLE) { dragScoreboard.visibility = View.GONE; updateSnapshot() } else { showScoreboardDialog() } }
        findViewById<Button>(R.id.btnAddLowerThird).setOnClickListener { popupSettings.visibility = View.GONE; showAddLowerThirdDialog() }
        
        val layoutButtons = listOf(
            R.id.btnLayoutFull to CameraLayoutFilterRender.FULL,
            R.id.btnLayoutSplitLeft to CameraLayoutFilterRender.SPLIT_LEFT,
            R.id.btnLayoutSplitRight to CameraLayoutFilterRender.SPLIT_RIGHT,
            R.id.btnLayoutSplitTop to CameraLayoutFilterRender.SPLIT_TOP,
            R.id.btnLayoutSplitBottom to CameraLayoutFilterRender.SPLIT_BOTTOM,
            R.id.btnLayoutCornerTL to CameraLayoutFilterRender.CORNER_TOP_LEFT,
            R.id.btnLayoutCornerTR to CameraLayoutFilterRender.CORNER_TOP_RIGHT,
            R.id.btnLayoutCornerBL to CameraLayoutFilterRender.CORNER_BOTTOM_LEFT,
            R.id.btnLayoutCornerBR to CameraLayoutFilterRender.CORNER_BOTTOM_RIGHT
        )
        val layoutButtonViews = layoutButtons.map { (id, _) -> findViewById<ImageButton>(id) }
        layoutButtons.forEachIndexed { index, (_, rect) ->
            layoutButtonViews[index].setOnClickListener {
                layoutButtonViews.forEachIndexed { i, btn ->
                    btn.setBackgroundResource(if (i == index) R.drawable.bg_layout_tile_selected else R.drawable.bg_layout_tile)
                }
                applyCameraLayout(rect)
                popupSettings.visibility = View.GONE
            }
        }

        findViewById<Button>(R.id.btnCameraCropSource).setOnClickListener {
            popupSettings.visibility = View.GONE
            showCameraCropModeDialog()
        }
        findViewById<Button>(R.id.btnCameraOutputPosition).setOnClickListener {
            popupSettings.visibility = View.GONE
            showCameraOutputPlacement()
        }
        findViewById<Button>(R.id.btnCameraCropReset).setOnClickListener {
            resetCameraCrop()
            layoutButtonViews.forEachIndexed { i, btn ->
                btn.setBackgroundResource(if (i == 0) R.drawable.bg_layout_tile_selected else R.drawable.bg_layout_tile)
            }
            updateSnapshot()
            Toast.makeText(this, "Camera crop and output position reset.", Toast.LENGTH_SHORT).show()
        }

        val btnLiveText: ImageButton = findViewById(R.id.btnLiveText)
        btnLiveText.setOnClickListener { popupSettings.visibility = View.GONE; addLiveTextOverlay() }
        
        findViewById<ImageButton>(R.id.btnRemoveSelected).setOnClickListener { 
            popupSettings.visibility = View.GONE
            var target = selectedOverlay
            if (target == null) {
                val focusView = currentFocus
                if (focusView is EditText && focusView.parent == overlayContainer) target = focusView
            }
            target?.let { 
                if (it != dragScoreboard) { 
                    if (it is EditText) {
                        it.clearFocus()
                        val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
                        imm.hideSoftInputFromWindow(it.windowToken, 0)
                    }
                    overlayContainer.removeView(it)
                    if (selectedOverlay == it) selectedOverlay = null
                    updateOverlayMenuButtonPosition()
                    updateSnapshot() 
                } 
            } 
        }

        btnMicToggle.setImageResource(R.drawable.ic_mic_on)
        btnMicToggle.setBackgroundResource(R.drawable.bg_dock_icon_btn)
        btnMicToggle.setOnClickListener {
            if (isAudioMuted) {
                rtmpCamera.enableAudio()
                isAudioMuted = false
                AudioEngine.muted = false
                btnMicToggle.setImageResource(R.drawable.ic_mic_on)
                btnMicToggle.setBackgroundResource(R.drawable.bg_dock_icon_btn)
            } else {
                rtmpCamera.disableAudio()
                isAudioMuted = true
                AudioEngine.muted = true
                btnMicToggle.setImageResource(R.drawable.ic_mic_off)
                btnMicToggle.setBackgroundResource(R.drawable.bg_dock_icon_active_red)
            }
        }

        btnSwitchCamera.setOnClickListener { try { rtmpCamera.switchCamera() } catch (e: Exception) { e.printStackTrace() } }

        findViewById<ImageButton>(R.id.btnOrientation).setOnClickListener {
            if (rtmpCamera.isStreaming) {
                Toast.makeText(this, "Orientation is locked while live streaming.", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            val isLandscape = resources.configuration.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE
            requestedOrientation = if (isLandscape) {
                ActivityInfo.SCREEN_ORIENTATION_USER_PORTRAIT
            } else {
                ActivityInfo.SCREEN_ORIENTATION_USER_LANDSCAPE
            }
        }

        btnBluetoothMic.clearColorFilter()
        btnBluetoothMic.setOnClickListener {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED) { 
                requestPermissions(arrayOf(Manifest.permission.BLUETOOTH_CONNECT), 2)
                return@setOnClickListener 
            }
            toggleBluetoothMic(btnBluetoothMic)
        }

        // ZOOM: rtmpCamera.setZoom() takes the ABSOLUTE zoom level (1.0 = no zoom), not a multiplier,
        // so every change starts from the current level (see zoomBy below).
        findViewById<View>(R.id.btnZoomIn).setOnClickListener { zoomBy(1.15f) }
        findViewById<View>(R.id.btnZoomOut).setOnClickListener { zoomBy(1f / 1.15f) }

        val scaleGestureDetector = ScaleGestureDetector(this, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
            override fun onScale(detector: ScaleGestureDetector): Boolean {
                zoomBy(detector.scaleFactor)
                return true
            }
        })

        openGlView.setOnTouchListener { _, event ->
            if (event.action == MotionEvent.ACTION_DOWN) {
                currentFocus?.clearFocus()
                val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
                imm.hideSoftInputFromWindow(openGlView.windowToken, 0)
            }
            if (event.pointerCount > 1) {
                scaleGestureDetector.onTouchEvent(event)
                true
            } else false
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO), 1)
        }
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 3)
        }

        AuthManager.init(this)
        if (AuthManager.activeChannel() != null) { fetchYouTubeChannelProfile() }
        ivProfilePhoto.setOnClickListener { AuthManager.showChannelPicker(this) }
        Updater.checkForUpdate(this)

        btnStreamsManager.setOnClickListener { showSavedStreamsManager() }

        btnGoLive.setOnClickListener {
            if (rtmpCamera.isStreaming) {
                createStudioDialogBuilder("Stop Live Stream?", "Active YouTube Broadcast")
                    .setMessage("This will permanently end your live broadcast on YouTube.")
                    .setPositiveButton("End Stream") { _, _ -> stopLiveStream() }
                    .setNegativeButton("Cancel", null)
                    .show()
                return@setOnClickListener
            }
            if (!rtmpCamera.isOnPreview) { tryStartCameraPreview(); Toast.makeText(this, "Camera starting, try LIVE again in a moment.", Toast.LENGTH_SHORT).show(); return@setOnClickListener }
            if (AuthManager.activeChannel() == null) { Toast.makeText(this, "Please add a YouTube channel first!", Toast.LENGTH_SHORT).show(); AuthManager.showChannelPicker(this); return@setOnClickListener }
            
            lockOrientation()
            showGoLiveDialog()
        }
        makeDraggableAndScalable(dragScoreboard)
    }

    override fun onConnectionSuccess() { 
        try { StreamingService.start(this@MainActivity) } catch (e: Exception) {} 
        runOnUiThread {
            retryCount = 0
            btnGoLive.text = "STOP STREAM"
            btnGoLive.isEnabled = true
            btnGoLive.setBackgroundResource(R.drawable.bg_btn_stop_stream)
            Toast.makeText(this@MainActivity, "Connected! Going live on YouTube...", Toast.LENGTH_LONG).show()
            if (!timerRunning) startStudioTimer()
        }
        // keep the microphone threads from ever being starved (ticks / crackle); a second pass once everything has started
        AudioBoost.apply()
        Handler(Looper.getMainLooper()).postDelayed({ AudioBoost.apply() }, 3000)
        AudioEngine.start(this)                      // beta: own capture + exact AAC frames (only if switched on)
        runOnUiThread { StreamStats.start(this) }   // shows when the library has to throw away frames (network too slow)
         ensureBroadcastGoesLive() 
    }
    
    override fun onConnectionFailed(reason: String) {
        if (retryCount < MAX_RETRIES && generatedRtmpUrl != null) {
            retryCount++
            val waitMs = minOf(2000L + retryCount * 500L, 10000L)   // 2.5s, 3s, 3.5s ... max 10s
            runOnUiThread { btnGoLive.text = "RECONNECTING ($retryCount)..." }
            Thread {
                try { Thread.sleep(waitMs) } catch (e: InterruptedException) {}
                val url = generatedRtmpUrl   // null means the user stopped the stream meanwhile
                if (url != null) { try { rtmpCamera.startStream(url) } catch (e: Exception) {} }
            }.start()
        } else {
            StreamStats.stop(); AudioEngine.stop(); StreamingService.stop(this@MainActivity)
            runOnUiThread {
                try { rtmpCamera.stopPreview() } catch (e: Exception) {}
                unlockOrientation()
                tryStartCameraPreview()
                btnGoLive.text = "GO LIVE"
                btnGoLive.isEnabled = true
                btnGoLive.setBackgroundResource(R.drawable.bg_btn_go_live)
                try { rtmpCamera.stopStream() } catch (e: Exception) {}
                Toast.makeText(this@MainActivity, "RTMP TIMEOUT: $reason", Toast.LENGTH_LONG).show()
                stopChatPolling()
                stopStudioTimer()
            }
        }
    }
    
    override fun onDisconnect() {
        StreamStats.stop(); AudioEngine.stop(); StreamingService.stop(this@MainActivity)
        runOnUiThread {
            btnGoLive.text = "GO LIVE"
            btnGoLive.isEnabled = true
            btnGoLive.setBackgroundResource(R.drawable.bg_btn_go_live)
            try { rtmpCamera.stopPreview() } catch (e: Exception) {}
            unlockOrientation()
            tryStartCameraPreview()
            stopChatPolling()
            stopStudioTimer()
        }
    }
    
    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) { super.onRequestPermissionsResult(requestCode, permissions, grantResults); tryStartCameraPreview() }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == WEB_FILE_REQUEST) {
            // वेब पेज को जवाब देना ज़रूरी है (रद्द करने पर भी), वरना अगली बार फ़ाइल खिड़की नहीं खुलती
            val cb = webFileCallback; webFileCallback = null
            val result: Array<android.net.Uri>? = if (resultCode == Activity.RESULT_OK && data != null) {
                android.webkit.WebChromeClient.FileChooserParams.parseResult(resultCode, data)
            } else null
            cb?.onReceiveValue(result)
            return
        }
        if (resultCode == Activity.RESULT_OK && data != null) {
            when (requestCode) {
                PICK_IMAGE_REQUEST -> {
                    try {
                        val imageUri = data.data
                        if (imageUri != null) {
                            val inputStream = contentResolver.openInputStream(imageUri)
                            val bitmap = BitmapFactory.decodeStream(inputStream)
                            addImageOverlayToScreen(bitmap) 
                        }
                    } catch (e: Exception) { e.printStackTrace(); Toast.makeText(this, "Failed to load image", Toast.LENGTH_SHORT).show() }
                }
                PICK_THUMBNAIL_REQUEST -> { pendingThumbnailUri = data.data; thumbnailPreviewImageView?.setImageURI(pendingThumbnailUri) }
                AuthManager.AUTH_REQUEST -> AuthManager.handleAuthResult(this, data)
            }
        }
    }

    override fun onPause() { super.onPause(); getSharedPreferences(SETTINGS_PREFS, Context.MODE_PRIVATE).edit().putBoolean("hw_overlay_pending", false).apply(); if (!rtmpCamera.isStreaming) { if (rtmpCamera.isOnPreview) { try { rtmpCamera.stopPreview() } catch (e: Exception) {} } } }

    override fun onResume() { super.onResume(); if (rtmpCamera.isStreaming) { if (surfaceReady) { try { rtmpCamera.startPreview() } catch (e: Exception) { e.printStackTrace() } } } else if (surfaceReady) { tryStartCameraPreview() } }

    override fun onDestroy() {
        super.onDestroy()
        if (!rtmpCamera.isStreaming) { try { rtmpCamera.stopPreview() } catch (e: Exception) {} }
        
        StreamStats.stop()
        chatHandler.removeCallbacksAndMessages(null); timerHandler.removeCallbacksAndMessages(null)
        bitmapA?.let { if (!it.isRecycled) it.recycle() }; bitmapA = null; canvasA = null; bitmapB?.let { if (!it.isRecycled) it.recycle() }; bitmapB = null; canvasB = null
    }

    override fun surfaceCreated(holder: SurfaceHolder) {}
    
    override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) { 
        openGlView.setAspectRatioMode(AspectRatioMode.Fill)
        surfaceReady = true
        
        val wasBackgrounded = isBackgrounded
        // The screen is back: always leave background mode, live or not. (Before, this was only reset while
        // streaming, so after the gallery / login browser / an app switch the overlay stayed stuck in
        // background mode: 1 update per second, ticker jumping, web overlay re-laid out every frame.)
        isBackgrounded = false
        if (wasBackgrounded && rtmpCamera.isStreaming) { 
            try { rtmpCamera.replaceView(openGlView) } catch (e: Exception) {}
        } else if (!rtmpCamera.isOnPreview) { 
            tryStartCameraPreview() 
        } 
        updateSnapshot()   // restart the smooth overlay loop right away
    }

    /** Multiplies the current camera zoom by [factor], kept inside the camera's own zoom range. */
    internal fun zoomBy(factor: Float) {
        try {
            val range = rtmpCamera.getZoomRange()
            val current = rtmpCamera.getZoom()
            val next = (current * factor).coerceIn(range.lower, range.upper)
            if (next != current) rtmpCamera.setZoom(next)
        } catch (e: Exception) {}
    }
    
    override fun surfaceDestroyed(holder: SurfaceHolder) { 
        surfaceReady = false
        isBackgrounded = true 
        
        if (rtmpCamera.isStreaming) {
            try { rtmpCamera.replaceView(this) } catch (e: Exception) {}
        } else if (rtmpCamera.isOnPreview) { 
            try { rtmpCamera.stopPreview() } catch (e: Exception) {} 
        } 
    }
    
    override fun onAuthError() { runOnUiThread { Toast.makeText(this, "Auth Error", Toast.LENGTH_SHORT).show() } }
    override fun onAuthSuccess() { runOnUiThread { Toast.makeText(this, "Auth Success", Toast.LENGTH_SHORT).show() } }
    override fun onConnectionStarted(url: String) {}
    
    // Quality fix: 'bitrate' here is what was actually SENT in the last second, not a recommendation.
    // Feeding it back to the encoder made the target sink in calm scenes, so fast motion looked blocky.
    // The bitrate chosen in the Go Live dialog now stays fixed for the whole stream.
    override fun onNewBitrate(bitrate: Long) { StreamStats.lastBitrateBps = bitrate }
}

internal fun MainActivity.setupSmart16by9Layout() {
    val rootLayout = findViewById<ViewGroup>(R.id.rootLayout)
    
    rootLayout.viewTreeObserver.addOnGlobalLayoutListener(object : android.view.ViewTreeObserver.OnGlobalLayoutListener {
        override fun onGlobalLayout() {
            rootLayout.viewTreeObserver.removeOnGlobalLayoutListener(this)
            
            val screenW = rootLayout.width.toFloat()
            val screenH = rootLayout.height.toFloat()
            if (screenW == 0f || screenH == 0f) return

            val targetRatio = streamWidth.toFloat() / streamHeight.toFloat()
            val currentRatio = screenW / screenH

            var finalW = screenW
            var finalH = screenH

            if (currentRatio > targetRatio) {
                finalH = screenH
                finalW = screenH * targetRatio
            } else {
                finalW = screenW
                finalH = screenW / targetRatio
            }

            val glParams = openGlView.layoutParams as RelativeLayout.LayoutParams
            glParams.width = finalW.toInt()
            glParams.height = finalH.toInt()
            glParams.addRule(RelativeLayout.CENTER_IN_PARENT, RelativeLayout.TRUE)
            openGlView.layoutParams = glParams
            
            openGlView.setAspectRatioMode(com.pedro.encoder.utils.gl.AspectRatioMode.Adjust) 

            val overlayParams = overlayContainer.layoutParams as RelativeLayout.LayoutParams
            overlayParams.width = finalW.toInt()
            overlayParams.height = finalH.toInt()
            overlayParams.addRule(RelativeLayout.CENTER_IN_PARENT, RelativeLayout.TRUE)
            overlayContainer.layoutParams = overlayParams
            
            updateSnapshot(100)
        }
    })
}
