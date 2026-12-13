package com.mblivestudio

import android.annotation.SuppressLint
import android.app.DatePickerDialog
import android.app.TimePickerDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.InputType
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.*
import com.google.api.services.youtube.model.LiveBroadcast
import java.util.Calendar

internal fun MainActivity.showGoLiveDialog() {
    val activity = this
    pendingScheduleTimeMs = 0L
    val container = LinearLayout(activity).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(20), dp(14), dp(20), dp(16))
    }

    val etTitle = createStudioEditText("Broadcast Title", pendingTitle)
    val etDesc = createStudioEditText("Broadcast Description", pendingDesc)
    val privacyOptions = arrayOf("Public", "Unlisted", "Private")
    val spinner = createStudioSpinner(privacyOptions).apply {
        setSelection(privacyOptions.indexOfFirst { it.equals(pendingPrivacy, ignoreCase = true) }.coerceAtLeast(1))
    }

    val resOptions = arrayOf("720p (HD)", "1080p (Full HD)")
    val resSpinner = createStudioSpinner(resOptions).apply {
        setSelection(if (streamWidth == 1920 || streamHeight == 1920) 1 else 0)
    }

    val fpsOptions = arrayOf("24 FPS", "30 FPS", "60 FPS")
    val fpsSpinner = createStudioSpinner(fpsOptions).apply {
        setSelection(when (streamFps) { 24 -> 0; 60 -> 2; else -> 1 })
    }

    val bitOptions = arrayOf("2 Mbps", "3 Mbps", "4 Mbps", "6 Mbps", "8 Mbps", "10 Mbps")
    val bitValues = intArrayOf(2_000_000, 3_000_000, 4_000_000, 6_000_000, 8_000_000, 10_000_000)
    val bitSpinner = createStudioSpinner(bitOptions).apply {
        val currentBitIndex = bitValues.indexOf(streamBitrate).let { if (it == -1) 1 else it }
        setSelection(currentBitIndex)
    }


    // YouTube metadata: tags and category for newly created broadcasts only.
    val detailsPrefs = getSharedPreferences("MBLiveStreamDetails", Context.MODE_PRIVATE)
    val tags = mutableListOf<String>().apply {
        addAll(detailsPrefs.getString("tags", "").orEmpty().split(",").map { it.trim() }.filter { it.isNotEmpty() })
    }
    val tagInput = createStudioEditText("Add a tag...")
    val tagChips = FlowLayout(activity).apply {
        setPadding(0, dp(4), 0, dp(4))
    }
    fun renderTagChips() {
        tagChips.removeAllViews()
        tags.forEachIndexed { index, tag ->
            val chip = TextView(activity).apply {
                text = "$tag  ×"
                textSize = 12f
                typeface = studioBodyFont()
                setTextColor(Color.parseColor("#F8FAFC"))
                setBackgroundResource(R.drawable.bg_channel_row)
                setPadding(dp(10), dp(7), dp(10), dp(7))
                layoutParams = ViewGroup.MarginLayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { rightMargin = dp(6); bottomMargin = dp(6) }
                setOnClickListener {
                    tags.removeAt(index)
                    renderTagChips()
                }
            }
            tagChips.addView(chip)
        }
    }
    renderTagChips()
    val tagEntryRow = LinearLayout(activity).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
    }
    tagInput.layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
        marginEnd = dp(8)
    }
    val btnAddTag = createStudioButton("ADD", StudioBtnStyle.SECONDARY_GLASS).apply {
        layoutParams = LinearLayout.LayoutParams(dp(76), LinearLayout.LayoutParams.WRAP_CONTENT)
    }
    tagEntryRow.addView(tagInput)
    tagEntryRow.addView(btnAddTag)
    btnAddTag.setOnClickListener {
        val value = tagInput.text.toString().trim().trim(',')
        if (value.isNotEmpty()) {
            value.split(",", "\n").map { it.trim() }.filter { it.isNotEmpty() }.forEach { candidate ->
                if (tags.none { it.equals(candidate, ignoreCase = true) } && tags.size < 500) tags.add(candidate)
            }
            tagInput.setText("")
            renderTagChips()
        }
    }
    val rememberTags = Switch(activity).apply {
        text = if (detailsPrefs.getBoolean("rememberTags", true)) "Yes" else "No"
        isChecked = detailsPrefs.getBoolean("rememberTags", true)
        setOnCheckedChangeListener { _, checked -> text = if (checked) "Yes" else "No" }
    }

    val categoryNames = arrayOf(
        "Film & Animation", "Autos & Vehicles", "Music", "Pets & Animals", "Sports",
        "Travel & Events", "Gaming", "People & Blogs", "Comedy", "Entertainment",
        "News & Politics", "Howto & Style", "Education", "Science & Technology",
        "Nonprofits & Activism"
    )
    val categoryIds = arrayOf("1", "2", "10", "15", "17", "19", "20", "22", "23", "24", "25", "26", "27", "28", "29")
    val savedCategoryId = detailsPrefs.getString("categoryId", "17") ?: "17"
    val categorySpinner = createStudioSpinner(categoryNames).apply {
        setSelection(categoryIds.indexOf(savedCategoryId).let { if (it < 0) categoryIds.indexOf("17") else it })
    }
    val rememberCategory = Switch(activity).apply {
        text = if (detailsPrefs.getBoolean("rememberCategory", true)) "Yes" else "No"
        isChecked = detailsPrefs.getBoolean("rememberCategory", true)
        setOnCheckedChangeListener { _, checked -> text = if (checked) "Yes" else "No" }
    }

    val btnTime = createStudioButton("Schedule Broadcast (Optional)", StudioBtnStyle.SECONDARY_GLASS)

    val thumbPreview = ImageView(activity).apply {
        layoutParams = LinearLayout.LayoutParams(dp(176), dp(100)).apply {
            gravity = Gravity.CENTER_HORIZONTAL
        }
        scaleType = ImageView.ScaleType.CENTER_CROP
        background = GradientDrawable().apply {
            setColor(Color.parseColor("#141C2E"))
            cornerRadius = dp(12).toFloat()
            setStroke(dp(1), Color.parseColor("#33FFFFFF"))
        }
        clipToOutline = true
        pendingThumbnailUri?.let { setImageURI(it) }
    }
    thumbnailPreviewImageView = thumbPreview

    val thumbWrapper = LinearLayout(activity).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER
        setPadding(0, dp(6), 0, dp(4))
        addView(thumbPreview)
    }

    val btnThumbnail = createStudioButton("Choose Custom Thumbnail", StudioBtnStyle.SECONDARY_GLASS)
    val btnConfirmLive = createStudioButton("CREATE STREAM", StudioBtnStyle.PRIMARY_CRIMSON)
    val btnCleanKeys = createStudioButton("Clean Old Stream Keys", StudioBtnStyle.SECONDARY_GLASS)
    btnCleanKeys.setOnClickListener { showCleanOldKeysDialog() }

    // Use a live already created on YouTube (keeps its title, tags, thumbnail, description as set there)
    var chosenExisting: LiveBroadcast? = null
    val btnExisting = createStudioButton("Use Existing YouTube Live", StudioBtnStyle.SECONDARY_GLASS)
    btnExisting.setOnClickListener {
        if (chosenExisting != null) {
            chosenExisting = null
            btnExisting.text = "Use Existing YouTube Live"
            etTitle.isEnabled = true; etDesc.isEnabled = true; spinner.isEnabled = true
            tagInput.isEnabled = true; btnAddTag.isEnabled = true; categorySpinner.isEnabled = true
            rememberTags.isEnabled = true; rememberCategory.isEnabled = true
            for (i in 0 until tagChips.childCount) tagChips.getChildAt(i).isEnabled = true
            btnTime.isEnabled = true; btnThumbnail.isEnabled = true
        } else {
            showExistingBroadcastPicker { b ->
                chosenExisting = b
                btnExisting.text = "Using: ${b.snippet?.title ?: "live"}  (tap to clear)"
                etTitle.isEnabled = false; etDesc.isEnabled = false; spinner.isEnabled = false
                tagInput.isEnabled = false; btnAddTag.isEnabled = false; categorySpinner.isEnabled = false
                rememberTags.isEnabled = false; rememberCategory.isEnabled = false
                for (i in 0 until tagChips.childCount) tagChips.getChildAt(i).isEnabled = false
                btnTime.isEnabled = false; btnThumbnail.isEnabled = false
            }
        }
    }

    btnTime.setOnClickListener {
        val c = Calendar.getInstance()
        DatePickerDialog(activity, { _, y, m, d ->
            TimePickerDialog(activity, { _, h, min ->
                val sel = Calendar.getInstance().apply { set(y, m, d, h, min, 0) }
                pendingScheduleTimeMs = sel.timeInMillis
                btnTime.text = "Scheduled: ${java.text.SimpleDateFormat("dd MMM, HH:mm", java.util.Locale.US).format(sel.time)}"
            }, c.get(Calendar.HOUR_OF_DAY), c.get(Calendar.MINUTE), false).show()
        }, c.get(Calendar.YEAR), c.get(Calendar.MONTH), c.get(Calendar.DAY_OF_MONTH)).show()
    }

    val items: List<View> = listOf(
        btnExisting,
        createStudioSectionHeader("Broadcast Details"),
        etTitle,
        etDesc,
        createStudioFieldLabel("Privacy"),
        spinner,
        createStudioSectionHeader("YouTube Details"),
        createStudioFieldLabel("Tags (tap a tag to remove)"),
        tagEntryRow,
        tagChips,
        createStudioFieldLabel("Remember Tags for Next Time"),
        rememberTags,
        createStudioFieldLabel("Category"),
        categorySpinner,
        createStudioFieldLabel("Remember Category for Next Time"),
        rememberCategory,
        createStudioSectionHeader("Stream Quality"),
        createStudioFieldLabel("Resolution"),
        resSpinner,
        createStudioFieldLabel("Frame Rate"),
        fpsSpinner,
        createStudioFieldLabel("Video Bitrate"),
        bitSpinner,
        createStudioSectionHeader("Schedule & Thumbnail"),
        btnTime,
        thumbWrapper,
        btnThumbnail,
        btnCleanKeys,
        btnConfirmLive
    )

    items.forEachIndexed { idx, view ->
        val lp = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        )
        lp.bottomMargin = if (idx == items.lastIndex) dp(4) else dp(8)
        if (view === btnConfirmLive) lp.topMargin = dp(8)
        view.layoutParams = lp
        container.addView(view)
    }

    val dialog = createStudioDialogBuilder("Setup Broadcast", "Configure YouTube live stream")
        .setView(ScrollView(activity).apply { addView(container) })
        .setNegativeButton("Cancel", null)
        .create()

    btnThumbnail.setOnClickListener {
        val intent = Intent(Intent.ACTION_GET_CONTENT)
        intent.type = "image/*"
        activity.startActivityForResult(intent, PICK_THUMBNAIL_REQUEST)
    }

    btnConfirmLive.setOnClickListener {
        pendingTitle = etTitle.text.toString()
        pendingDesc = etDesc.text.toString()
        pendingPrivacy = spinner.selectedItem.toString().lowercase()
        pendingTags = tags.toList()
        pendingCategoryId = categoryIds[categorySpinner.selectedItemPosition]
        detailsPrefs.edit().apply {
            putBoolean("rememberTags", rememberTags.isChecked)
            if (rememberTags.isChecked) putString("tags", tags.joinToString(",")) else remove("tags")
            putBoolean("rememberCategory", rememberCategory.isChecked)
            if (rememberCategory.isChecked) putString("categoryId", pendingCategoryId) else remove("categoryId")
        }.apply()
        val isPortrait = streamHeight > streamWidth
        if (resSpinner.selectedItemPosition == 0) {
            streamWidth = if (isPortrait) 720 else 1280
            streamHeight = if (isPortrait) 1280 else 720
        } else {
            streamWidth = if (isPortrait) 1080 else 1920
            streamHeight = if (isPortrait) 1920 else 1080
        }
        streamFps = fpsOptions[fpsSpinner.selectedItemPosition].split(" ")[0].toInt()
        streamBitrate = bitValues[bitSpinner.selectedItemPosition]
        dialog.dismiss()
        retryCount = 0
        if (rtmpCamera.isOnPreview) { rtmpCamera.stopPreview() }
        surfaceReady = true
        tryStartCameraPreview()
        val existing = chosenExisting
        if (existing != null) useExistingYouTubeBroadcast(existing) else createYouTubeBroadcast()
    }
    dialog.show()
}

internal fun MainActivity.showStreamReadyDialog(
    title: String,
    link: String,
    rtmpUrl: String,
    broadcastId: String,
    chatId: String
) {
    val activity = this
    val container = LinearLayout(activity).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(20), dp(16), dp(20), dp(16))
    }

    container.addView(TextView(activity).apply {
        text = "Your YouTube broadcast room is ready. Share the link below or start streaming now."
        textSize = 13f
        typeface = studioBodyFont()
        setTextColor(Color.parseColor("#CBD5E1"))
        setPadding(0, 0, 0, dp(12))
    })

    container.addView(TextView(activity).apply {
        text = link
        textSize = 14f
        typeface = studioMonoFont()
        setTextColor(Color.parseColor("#00E5FF"))
        setBackgroundResource(R.drawable.bg_studio_input)
        setPadding(dp(14), dp(12), dp(14), dp(12))
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { bottomMargin = dp(14) }
    })

    val row = LinearLayout(activity).apply {
        orientation = LinearLayout.HORIZONTAL
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { bottomMargin = dp(12) }
    }
    val btnCopy = createStudioButton("Copy Link", StudioBtnStyle.SECONDARY_GLASS).apply {
        layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
            marginEnd = dp(8)
        }
    }
    val btnShare = createStudioButton("Share Link", StudioBtnStyle.SECONDARY_GLASS).apply {
        layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
    }
    row.addView(btnCopy)
    row.addView(btnShare)

    val btnStart = createStudioButton("START LIVE CAMERA", StudioBtnStyle.SUCCESS_EMERALD).apply {
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        )
    }

    container.addView(row)
    container.addView(btnStart)

    val scrollContainer = ScrollView(activity).apply { addView(container) }
    val dialog = createStudioDialogBuilder(title, "Stream Ready")
        .setView(scrollContainer)
        .setNegativeButton("Save For Later", null)
        .create()

    btnCopy.setOnClickListener {
        val clipboard = activity.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        clipboard.setPrimaryClip(ClipData.newPlainText("Live Stream Link", link))
        Toast.makeText(activity, "Copied!", Toast.LENGTH_SHORT).show()
    }
    btnShare.setOnClickListener {
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_SUBJECT, title)
            putExtra(Intent.EXTRA_TEXT, "Join my live stream: $link")
        }
        activity.startActivity(Intent.createChooser(intent, "Share via"))
    }
    btnStart.setOnClickListener {
        dialog.dismiss()
        currentBroadcastId = broadcastId
        generatedRtmpUrl = rtmpUrl
        btnGoLive.text = "CONNECTING..."
        try {
            StreamingService.start(activity)
            rtmpCamera.startStream(rtmpUrl)
            startChatPolling(chatId)
        } catch (e: Exception) {
            StreamingService.stop(activity)
            Toast.makeText(activity, "Stream Error", Toast.LENGTH_LONG).show()
            btnGoLive.text = "GO LIVE"
        }
    }
    dialog.show()
}

internal fun MainActivity.showSavedStreamsManager() {
    val activity = this
    val prefs = getSharedPreferences("MBLiveStreams", Context.MODE_PRIVATE)
    val arr = org.json.JSONArray(prefs.getString("streams", "[]"))
    if (arr.length() == 0) {
        Toast.makeText(activity, "No saved streams. Click GO LIVE to create one.", Toast.LENGTH_SHORT).show()
        return
    }

    val container = LinearLayout(activity).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(16), dp(14), dp(16), dp(14))
    }

    var dialog: android.app.AlertDialog? = null
    for (i in 0 until arr.length()) {
        val obj = arr.getJSONObject(i)
        val title = obj.getString("title")
        val bId = obj.getString("broadcastId")
        val link = "https://youtu.be/$bId"

        val row = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundResource(R.drawable.bg_channel_row)
            setPadding(dp(14), dp(12), dp(14), dp(12))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(8) }
        }

        val icon = ImageView(activity).apply {
            layoutParams = LinearLayout.LayoutParams(dp(22), dp(22))
            setImageResource(R.drawable.ic_streams)
        }

        val col = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginStart = dp(12)
            }
        }
        col.addView(TextView(activity).apply {
            text = title
            textSize = 14f
            typeface = studioDisplayFont()
            setTextColor(Color.parseColor("#F8FAFC"))
        })
        col.addView(TextView(activity).apply {
            text = link
            textSize = 11f
            typeface = studioMonoFont()
            setTextColor(Color.parseColor("#94A3B8"))
        })

        row.addView(icon)
        row.addView(col)
        row.setOnClickListener {
            dialog?.dismiss()
            showStreamReadyDialog(title, link, obj.getString("rtmpUrl"), bId, obj.getString("chatId"))
        }
        container.addView(row)
    }

    dialog = createStudioDialogBuilder("Your Streams", "${arr.length()} saved broadcast(s)")
        .setView(ScrollView(activity).apply { addView(container) })
        .setNegativeButton("Close", null)
        .create()
    dialog.show()
}

internal fun MainActivity.showAddTextDialog() {
    val activity = this
    val wrapper = LinearLayout(activity).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(20), dp(16), dp(20), dp(10))
    }
    val input = createStudioEditText("Enter overlay text...", "", InputType.TYPE_CLASS_TEXT)
    wrapper.addView(input)

    createStudioDialogBuilder("Add Text Overlay", "Draggable on-screen typography")
        .setView(wrapper)
        .setPositiveButton("Add") { _, _ ->
            if (input.text.toString().trim().isNotEmpty()) {
                val textView = TextView(activity).apply {
                    text = input.text.toString().trim()
                    setTextColor(Color.parseColor("#FFB800"))
                    textSize = 30f
                    typeface = studioDisplayFont()
                    setShadowLayer(6f, 2f, 2f, Color.BLACK)
                    layoutParams = RelativeLayout.LayoutParams(
                        RelativeLayout.LayoutParams.WRAP_CONTENT,
                        RelativeLayout.LayoutParams.WRAP_CONTENT
                    ).apply { addRule(RelativeLayout.CENTER_IN_PARENT, RelativeLayout.TRUE) }
                }
                overlayContainer.addView(textView)
                makeDraggableAndScalable(textView)
                selectedOverlay = textView
                updateOverlayMenuButtonPosition()
                updateSnapshot()
            }
        }
        .setNegativeButton("Cancel", null)
        .show()
}

internal fun MainActivity.showAddLowerThirdDialog() {
    val activity = this
    val container = LinearLayout(activity).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(20), dp(16), dp(20), dp(10))
    }
    val titleInput = createStudioEditText("Title (e.g. BREAKING NEWS)").apply {
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { bottomMargin = dp(10) }
    }
    val msgInput = createStudioEditText("Running Ticker Text (e.g. Subscribe live...)")
    container.addView(titleInput)
    container.addView(msgInput)

    createStudioDialogBuilder("Lower Third Ticker", "Broadcast news & marquee banner")
        .setView(container)
        .setPositiveButton("Add") { _, _ ->
            val wrapper = LinearLayout(activity).apply {
                tag = "LOWER_THIRD"
                orientation = LinearLayout.HORIZONTAL
                layoutParams = RelativeLayout.LayoutParams(1200, RelativeLayout.LayoutParams.WRAP_CONTENT).apply {
                    addRule(RelativeLayout.ALIGN_PARENT_BOTTOM, RelativeLayout.TRUE)
                    bottomMargin = 100
                    leftMargin = 50
                }
            }
            val tvTitle = TextView(activity).apply {
                text = titleInput.text.toString().ifBlank { "LIVE" }
                setBackgroundColor(Color.parseColor("#FF2A54"))
                setTextColor(Color.WHITE)
                textSize = 22f
                typeface = studioDisplayFont()
                setPadding(32, 20, 32, 20)
            }
            val tvMsg = TextView(activity).apply {
                text = msgInput.text.toString()
                setBackgroundColor(Color.parseColor("#E60D1424"))
                setTextColor(Color.parseColor("#F8FAFC"))
                textSize = 22f
                typeface = studioBodyFont()
                setPadding(30, 20, 30, 20)
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.MATCH_PARENT
                )
                ellipsize = TextUtils.TruncateAt.MARQUEE
                marqueeRepeatLimit = -1
                isSingleLine = true
                isSelected = true
            }
            wrapper.addView(tvTitle)
            wrapper.addView(tvMsg)
            overlayContainer.addView(wrapper)
            makeDraggableAndScalable(wrapper)
            selectedOverlay = wrapper
            updateOverlayMenuButtonPosition()
            updateSnapshot()
        }
        .setNegativeButton("Cancel", null)
        .show()
}

internal fun MainActivity.showCustomColorPickerDialog() {
    val activity = this
    val target = selectedOverlay ?: run {
        Toast.makeText(activity, "Select a text/overlay first.", Toast.LENGTH_SHORT).show()
        return
    }
    val container = LinearLayout(activity).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(20), dp(16), dp(20), dp(14))
    }
    val previewDrawable = GradientDrawable().apply {
        setColor(Color.WHITE)
        cornerRadius = dp(14).toFloat()
        setStroke(dp(1), Color.parseColor("#4DFFFFFF"))
    }
    val previewBox = View(activity).apply {
        layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(64)).apply {
            bottomMargin = dp(12)
        }
        background = previewDrawable
    }

    var r = 255
    var g = 255
    var b = 255
    val rSeek = SeekBar(activity).apply { max = 255; progress = 255 }
    val gSeek = SeekBar(activity).apply { max = 255; progress = 255 }
    val bSeek = SeekBar(activity).apply { max = 255; progress = 255 }

    val hexPreview = TextView(activity).apply {
        text = "#FFFFFF"
        typeface = studioMonoFont()
        textSize = 13f
        gravity = Gravity.CENTER
        setTextColor(Color.parseColor("#00E5FF"))
        setPadding(0, 0, 0, dp(8))
    }

    val updateColor = {
        r = rSeek.progress
        g = gSeek.progress
        b = bSeek.progress
        val c = Color.rgb(r, g, b)
        previewDrawable.setColor(c)
        hexPreview.text = String.format("#%02X%02X%02X", r, g, b)
    }
    val listener = object : SeekBar.OnSeekBarChangeListener {
        override fun onProgressChanged(s: SeekBar?, p: Int, f: Boolean) { updateColor() }
        override fun onStartTrackingTouch(s: SeekBar?) {}
        override fun onStopTrackingTouch(s: SeekBar?) {}
    }
    rSeek.setOnSeekBarChangeListener(listener)
    gSeek.setOnSeekBarChangeListener(listener)
    bSeek.setOnSeekBarChangeListener(listener)

    container.addView(previewBox)
    container.addView(hexPreview)
    container.addView(createStudioFieldLabel("Red"))
    container.addView(rSeek)
    container.addView(createStudioFieldLabel("Green"))
    container.addView(gSeek)
    container.addView(createStudioFieldLabel("Blue"))
    container.addView(bSeek)

    val btnRow = LinearLayout(activity).apply {
        orientation = LinearLayout.HORIZONTAL
        setPadding(0, dp(16), 0, 0)
    }
    val dialog = createStudioDialogBuilder("Color Studio", "Customize overlay palette")
        .setView(container)
        .setNegativeButton("Close", null)
        .create()

    if (target.tag == "LOWER_THIRD" && target is LinearLayout) {
        val btnTitleBg = createStudioButton("Title BG", StudioBtnStyle.SECONDARY_GLASS).apply {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(6) }
        }
        val btnTickerBg = createStudioButton("Ticker BG", StudioBtnStyle.SECONDARY_GLASS).apply {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(6) }
        }
        val btnTextColor = createStudioButton("Text", StudioBtnStyle.PRIMARY_CRIMSON).apply {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        btnTitleBg.setOnClickListener { (target.getChildAt(0) as? TextView)?.setBackgroundColor(Color.rgb(r, g, b)); updateSnapshot(); dialog.dismiss() }
        btnTickerBg.setOnClickListener { (target.getChildAt(1) as? TextView)?.setBackgroundColor(Color.rgb(r, g, b)); updateSnapshot(); dialog.dismiss() }
        btnTextColor.setOnClickListener { (target.getChildAt(0) as? TextView)?.setTextColor(Color.rgb(r, g, b)); (target.getChildAt(1) as? TextView)?.setTextColor(Color.rgb(r, g, b)); updateSnapshot(); dialog.dismiss() }
        btnRow.addView(btnTitleBg); btnRow.addView(btnTickerBg); btnRow.addView(btnTextColor)
    } else {
        val btnTextColor = createStudioButton("Text", StudioBtnStyle.PRIMARY_CRIMSON).apply {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(6) }
        }
        val btnBgColor = createStudioButton("BG Fill", StudioBtnStyle.SECONDARY_GLASS).apply {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(6) }
        }
        val btnTransparentBg = createStudioButton("No BG", StudioBtnStyle.CLOSE_OUTLINE).apply {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        btnTextColor.setOnClickListener { (target as? TextView)?.setTextColor(Color.rgb(r, g, b)); updateSnapshot(); dialog.dismiss() }
        btnBgColor.setOnClickListener { (target as? TextView)?.setBackgroundColor(Color.rgb(r, g, b)); updateSnapshot(); dialog.dismiss() }
        btnTransparentBg.setOnClickListener { (target as? TextView)?.setBackgroundColor(Color.TRANSPARENT); updateSnapshot(); dialog.dismiss() }
        btnRow.addView(btnTextColor); btnRow.addView(btnBgColor); btnRow.addView(btnTransparentBg)
    }
    container.addView(btnRow)
    dialog.show()
}

internal fun MainActivity.showScoreboardDialog() {
    val activity = this
    val layout = LinearLayout(activity).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(20), dp(16), dp(20), dp(10))
    }
    val mainInput = createStudioEditText("Main Score (IND 245/3)", scoreMainText.text.toString()).apply {
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { bottomMargin = dp(10) }
    }
    val subInput = createStudioEditText("Sub Score (Target: 312)", scoreSubText.text.toString())
    layout.addView(mainInput)
    layout.addView(subInput)

    createStudioDialogBuilder("Update Scoreboard", "Broadcast sports bug")
        .setView(layout)
        .setPositiveButton("Show") { _, _ ->
            scoreMainText.text = mainInput.text.toString()
            scoreSubText.text = subInput.text.toString()
            dragScoreboard.visibility = View.VISIBLE
            updateSnapshot()
        }
        .setNegativeButton("Cancel", null)
        .show()
}

@SuppressLint("SetJavaScriptEnabled")
internal fun MainActivity.showAddWebDialog() {
    val activity = this
    val wrapper = LinearLayout(activity).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(20), dp(16), dp(20), dp(10))
    }
    val input = createStudioEditText("https://...", "", InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI)
    wrapper.addView(input)

    createStudioDialogBuilder("Add Web Overlay", "Live browser widget source")
        .setView(wrapper)
        .setPositiveButton("Add") { _, _ ->
            val url = input.text.toString().trim()
            if (url.isNotEmpty()) {
                val finalUrl = if (!url.startsWith("http")) "https://$url" else url

                // BUG FIX: Dynamic Viewport & Uniform Scaling
                val isPortrait = streamHeight > streamWidth
                val targetWebWidth = if (isPortrait) 1080 else 1920
                val targetWebHeight = if (isPortrait) 1920 else 1080

                val webView = WebView(activity).apply {
                    tag = "WEB_OVERLAY"
                    layoutParams = RelativeLayout.LayoutParams(targetWebWidth, targetWebHeight).apply {
                        addRule(RelativeLayout.CENTER_IN_PARENT, RelativeLayout.TRUE)
                    }

                    val containerW = overlayContainer.width.toFloat()
                    val containerH = overlayContainer.height.toFloat()
                    val displayMetrics = resources.displayMetrics

                    val scaleFactor = if (containerW > 0f && containerH > 0f) {
                        minOf(containerW / targetWebWidth, containerH / targetWebHeight)
                    } else {
                        minOf(displayMetrics.widthPixels.toFloat() / targetWebWidth, displayMetrics.heightPixels.toFloat() / targetWebHeight)
                    }

                    scaleX = scaleFactor
                    scaleY = scaleFactor

                    setBackgroundColor(Color.TRANSPARENT)
                    setLayerType(if (useHardwareOverlay) View.LAYER_TYPE_NONE else View.LAYER_TYPE_SOFTWARE, null)
                    isVerticalScrollBarEnabled = false
                    isHorizontalScrollBarEnabled = false
                    settings.apply {
                        javaScriptEnabled = true
                        domStorageEnabled = true
                        useWideViewPort = true
                        loadWithOverviewMode = true
                        textZoom = 100
                        setSupportZoom(false)
                        builtInZoomControls = false
                        displayZoomControls = false
                    }
                    alpha = 0f
                    // वेब पेज के <input type=file> (जैसे SmartOverlay का अपलोड बटन) के लिए फ़ाइल चुनने की खिड़की
                    webChromeClient = object : WebChromeClient() {
                        override fun onShowFileChooser(
                            view: WebView?,
                            filePathCallback: android.webkit.ValueCallback<Array<android.net.Uri>>?,
                            fileChooserParams: FileChooserParams?
                        ): Boolean {
                            webFileCallback?.onReceiveValue(null)
                            webFileCallback = filePathCallback
                            return try {
                                val pick = Intent(Intent.ACTION_GET_CONTENT).apply {
                                    type = "*/*"
                                    addCategory(Intent.CATEGORY_OPENABLE)
                                }
                                startActivityForResult(Intent.createChooser(pick, "Select file"), WEB_FILE_REQUEST)
                                true
                            } catch (e: Exception) {
                                webFileCallback = null
                                filePathCallback?.onReceiveValue(null)
                                false
                            }
                        }
                    }
                    webViewClient = object : WebViewClient() {
                        override fun onPageFinished(view: WebView?, url: String?) {
                            super.onPageFinished(view, url)
                            view?.animate()?.alpha(1f)?.setDuration(500)?.setUpdateListener { updateSnapshot(0) }?.start()
                        }
                    }
                    loadUrl(finalUrl)
                }
                overlayContainer.addView(webView)
                makeDraggableAndScalable(webView)
                selectedOverlay = webView
                updateOverlayMenuButtonPosition()
            }
        }
        .setNegativeButton("Cancel", null)
        .show()
}
