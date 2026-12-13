package com.mblivestudio

import android.content.Context
import android.graphics.Color
import android.view.View
import android.widget.Toast
import com.google.api.client.googleapis.json.GoogleJsonResponseException
import com.google.api.client.http.HttpRequestInitializer
import com.google.api.client.http.InputStreamContent
import com.google.api.client.http.javanet.NetHttpTransport
import com.google.api.client.json.gson.GsonFactory
import com.google.api.client.util.DateTime
import com.google.api.services.youtube.YouTube
import com.google.api.services.youtube.model.*
import java.net.Inet4Address
import java.net.InetAddress

internal fun MainActivity.loadQuota() {
    val prefs = getSharedPreferences("MBLivePrefs", Context.MODE_PRIVATE)
    val today = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US).format(java.util.Date())
    val savedDate = prefs.getString("QuotaDate", "")
    if (savedDate != today) { dailyQuotaUsed = 0; prefs.edit().putString("QuotaDate", today).putInt("QuotaUsed", 0).apply() } else { dailyQuotaUsed = prefs.getInt("QuotaUsed", 0) }
    updateQuotaUI()
}

internal fun MainActivity.addQuota(amount: Int) {
    dailyQuotaUsed += amount
    getSharedPreferences("MBLivePrefs", Context.MODE_PRIVATE).edit().putInt("QuotaUsed", dailyQuotaUsed).apply()
    runOnUiThread { updateQuotaUI() }
}

internal fun MainActivity.updateQuotaUI() { tvApiQuota.text = "$dailyQuotaUsed/10K" }

internal fun MainActivity.createYouTubeClient(): YouTube {
    return YouTube.Builder(
        NetHttpTransport(),
        GsonFactory.getDefaultInstance(),
        HttpRequestInitializer { request ->
            request.headers.setAuthorization("Bearer " + AuthManager.accessToken())
            request.connectTimeout = 10000
            request.readTimeout = 10000
            request.numberOfRetries = 0
        }
    ).setApplicationName("MBLiveStudio").build()
}

internal fun MainActivity.refreshChatOverlayText() {
    if (tvStreamChatOverlay.visibility != View.VISIBLE) return
    val maxLines = if (tvStreamChatOverlay.height > 0 && tvStreamChatOverlay.lineHeight > 0) tvStreamChatOverlay.height / tvStreamChatOverlay.lineHeight else 8
    tvStreamChatOverlay.text = streamChatHistory.takeLast(maxLines.coerceAtLeast(1)).joinToString("\n")
}

internal fun MainActivity.saveStreamLocally(title: String, broadcastId: String, chatId: String, rtmpUrl: String) {
    val prefs = getSharedPreferences("MBLiveStreams", Context.MODE_PRIVATE)
    val arr = org.json.JSONArray(prefs.getString("streams", "[]"))
    val obj = org.json.JSONObject().apply { put("title", title); put("broadcastId", broadcastId); put("chatId", chatId); put("rtmpUrl", rtmpUrl); put("time", System.currentTimeMillis()) }
    arr.put(obj); prefs.edit().putString("streams", arr.toString()).apply()
}

internal fun MainActivity.removeSavedStream(broadcastId: String) {
    val prefs = getSharedPreferences("MBLiveStreams", Context.MODE_PRIVATE)
    val arr = org.json.JSONArray(prefs.getString("streams", "[]")); val newArr = org.json.JSONArray()
    for (i in 0 until arr.length()) { val obj = arr.getJSONObject(i); if (obj.getString("broadcastId") != broadcastId) newArr.put(obj) }
    prefs.edit().putString("streams", newArr.toString()).apply()
}

internal fun MainActivity.createYouTubeBroadcast() {
    val activity = this
    btnGoLive.text = "1/3: API..."; btnGoLive.isEnabled = false
    val finalTitle = pendingTitle.trim().ifEmpty { "Live from M.B. Live Studio" }
    val finalDesc = pendingDesc.trim().ifEmpty { "Streaming via Android App" }
    val privacyInput = pendingPrivacy
    Thread {
        addQuota(150)
        var step = "login"
        try {
            val youtube = createYouTubeClient()
            youtubeClient = youtube
            runOnUiThread { btnGoLive.text = "2/3: ROOM..." }

            // key first: if this step fails, no half-made broadcast is left behind on YouTube
            step = "stream key"
            var stream2 = try { retry5xx { getOrCreateAppStream(youtube) } } catch (e: Exception) {
                e.printStackTrace()
                retry5xx { createSingleUseStream(youtube, finalTitle) }   // same as the old, working way
            }

            val scheduleTime = if (pendingScheduleTimeMs > 0) DateTime(pendingScheduleTimeMs) else DateTime(System.currentTimeMillis())
            val broadcastSnippet = LiveBroadcastSnippet().apply { title = finalTitle; description = finalDesc; scheduledStartTime = scheduleTime }
            val broadcastStatus = LiveBroadcastStatus().apply { privacyStatus = privacyInput; selfDeclaredMadeForKids = false }
            val broadcastContentDetails = LiveBroadcastContentDetails().apply { enableAutoStart = true; latencyPreference = "ultraLow" }
            step = "create live"
            val broadcast = retry5xx { youtube.liveBroadcasts().insert("snippet,status,contentDetails", LiveBroadcast().apply { snippet = broadcastSnippet; status = broadcastStatus; contentDetails = broadcastContentDetails }).execute() }

            val bId = broadcast.id
            val liveChatId = broadcast.snippet?.liveChatId ?: ""

            pendingThumbnailUri?.let { uri -> try { val stream = contentResolver.openInputStream(uri); if (stream != null) { youtube.thumbnails().set(bId, InputStreamContent("image/jpeg", stream)).execute() } } catch (e: Exception) { e.printStackTrace() } }
            runOnUiThread { btnGoLive.text = "3/3: KEY..." }

            step = "connect key"
            try {
                retry5xx { youtube.liveBroadcasts().bind(bId, "id,contentDetails").apply { streamId = stream2.id }.execute() }
            } catch (e: Exception) {
                e.printStackTrace()
                try {
                    // the shared key refused: use a fresh key for this live (the old way)
                    stream2 = retry5xx { createSingleUseStream(youtube, finalTitle) }
                    retry5xx { youtube.liveBroadcasts().bind(bId, "id,contentDetails").apply { streamId = stream2.id }.execute() }
                } catch (e2: Exception) {
                    try { youtube.liveBroadcasts().delete(bId).execute() } catch (e3: Exception) {}   // do not leave a half-made live behind
                    throw e2
                }
            }
            currentStreamId = stream2.id

            // Tags + category: done last and never fatal. A brand-new video is sometimes not ready
            // for videos.update yet (YouTube returns 500), so retry; if it still fails the live is
            // created anyway and only the tags/category are skipped.
            val metaOk = applyTagsAndCategory(youtube, bId, finalTitle, finalDesc)
            if (!metaOk) runOnUiThread { Toast.makeText(activity, "Live created, but tags/category could not be saved (YouTube busy). Set them in Studio or try again.", Toast.LENGTH_LONG).show() }

            val ingestionUrl = stream2.cdn.ingestionInfo.ingestionAddress
            var resolvedIp: String? = null
            try {
                val host = if (ingestionUrl.contains("b.rtmp")) "b.rtmp.youtube.com" else "a.rtmp.youtube.com"
                resolvedIp = InetAddress.getAllByName(host)
                    .firstOrNull { it is Inet4Address }?.hostAddress
            } catch (e: Exception) {
                e.printStackTrace()
            }
            val finalUrl = if (resolvedIp != null && ingestionUrl.contains("a.rtmp.youtube.com")) {
                ingestionUrl.replace("a.rtmp.youtube.com", resolvedIp) + "/" + stream2.cdn.ingestionInfo.streamName
            } else {
                ingestionUrl.replace("a.rtmp", "b.rtmp") + "/" + stream2.cdn.ingestionInfo.streamName
            }

            val shareLink = "https://youtu.be/$bId"
            saveStreamLocally(finalTitle, bId, liveChatId, finalUrl)

            runOnUiThread {
                btnGoLive.text = "GO LIVE"
                btnGoLive.isEnabled = true
                showStreamReadyDialog(finalTitle, shareLink, finalUrl, bId, liveChatId)
            }
        } catch (e: Exception) { e.printStackTrace(); runOnUiThread { btnGoLive.text = "GO LIVE"; btnGoLive.isEnabled = true; val why = (e as? GoogleJsonResponseException)?.details?.errors?.firstOrNull()?.let { "${it.reason} - ${it.message}" } ?: e.message
                Toast.makeText(activity, "Error at step [$step]: $why", Toast.LENGTH_LONG).show() } }
    }.start()
}

internal fun MainActivity.stopLiveStream() {
    val activity = this
    btnGoLive.isEnabled = false; btnGoLive.text = "STOPPING..."
    StreamStats.stop()
    Thread {
        currentBroadcastId?.let { broadcastId -> 
            try { youtubeClient?.liveBroadcasts()?.transition("complete", broadcastId, "status")?.execute() } catch (e: Exception) { e.printStackTrace() }
            removeSavedStream(broadcastId)
            currentBroadcastId = null 
        }
        currentStreamId = null
        try { rtmpCamera.stopStream() } catch (e: Exception) {}
        StreamingService.stop(activity)
        runOnUiThread {
            btnGoLive.text = "GO LIVE"; btnGoLive.isEnabled = true; btnGoLive.setBackgroundResource(R.drawable.bg_btn_go_live)
            Toast.makeText(activity, "Stream Ended Permanently.", Toast.LENGTH_SHORT).show()
            generatedRtmpUrl = null; stopChatPolling(); stopStudioTimer()
        }
    }.start()
}

internal fun MainActivity.ensureBroadcastGoesLive() {
    val youtube = youtubeClient ?: return
    val broadcastId = currentBroadcastId ?: return
    val streamId = currentStreamId ?: return
    Thread {
        val maxAttempts = 30
        var attempts = 0
        while (attempts < maxAttempts) {
            if (!rtmpCamera.isStreaming || currentBroadcastId != broadcastId) return@Thread
            attempts++
            try {
                addQuota(1)
                val streamStatus = youtube.liveStreams().list("status").setId(streamId).execute()
                    .items?.firstOrNull()?.status?.streamStatus

                if (streamStatus == "active") {
                    addQuota(1)
                    val lifeCycleStatus = youtube.liveBroadcasts().list("status").setId(broadcastId).execute()
                        .items?.firstOrNull()?.status?.lifeCycleStatus

                    if (lifeCycleStatus != "live" && lifeCycleStatus != "liveStarting" && lifeCycleStatus != "complete" && lifeCycleStatus != "completeStarting") {
                        try {
                            addQuota(50)
                            youtube.liveBroadcasts().transition("live", broadcastId, "status").execute()
                        } catch (e: Exception) {
                            e.printStackTrace()
                            // Lives created on YouTube Studio usually have the monitor stream on:
                            // YouTube then wants "testing" first, and only after that "live".
                            try {
                                if (lifeCycleStatus != "testing" && lifeCycleStatus != "testStarting") {
                                    addQuota(50)
                                    youtube.liveBroadcasts().transition("testing", broadcastId, "status").execute()
                                }
                                var waits = 0
                                while (waits < 15 && rtmpCamera.isStreaming && currentBroadcastId == broadcastId) {
                                    waits++
                                    Thread.sleep(2000)
                                    addQuota(1)
                                    val st = youtube.liveBroadcasts().list("status").setId(broadcastId).execute()
                                        .items?.firstOrNull()?.status?.lifeCycleStatus
                                    if (st == "testing") {
                                        addQuota(50)
                                        youtube.liveBroadcasts().transition("live", broadcastId, "status").execute()
                                        break
                                    }
                                    if (st == "live" || st == "complete") break
                                }
                            } catch (e2: Exception) {
                                e2.printStackTrace()
                            }
                        }
                    }
                    return@Thread
                }
            } catch (e: Exception) {
                e.printStackTrace()
            }
            Thread.sleep(3000)
        }
    }.start()
}

internal fun MainActivity.startChatPolling(liveChatId: String) { currentLiveChatId = liveChatId; chatNextPageToken = null; chatPollingActive = true; pollChatOnce(); pollViewersOnce() }

internal fun MainActivity.stopChatPolling() { chatPollingActive = false; chatHandler.removeCallbacksAndMessages(null); currentLiveChatId = null; runOnUiThread { tvViewerCount.visibility = View.GONE } }

internal fun MainActivity.pollViewersOnce() {
    if (!chatPollingActive || currentBroadcastId == null) return
    if (!switchViewerSync.isChecked) { chatHandler.postDelayed({ pollViewersOnce() }, 5000L); return }
    val youtube = youtubeClient ?: return
    Thread {
        addQuota(1)
        try {
            val response = youtube.videos().list("liveStreamingDetails").setId(currentBroadcastId).execute()
            val details = response.items?.firstOrNull()?.liveStreamingDetails
            val viewers = details?.concurrentViewers?.toString() ?: "0"
            runOnUiThread { 
                tvViewerCount.text = viewers
                if (switchShowViewers.isChecked) tvViewerCount.visibility = View.VISIBLE 
            }
        } catch (e: GoogleJsonResponseException) {
            if (e.statusCode == 401) {
                try { AuthManager.refreshAccessToken() } catch (ex: Exception) { ex.printStackTrace() }
                if (chatPollingActive) chatHandler.postDelayed({ pollViewersOnce() }, 2000L)
                return@Thread
            }
        } catch (e: Exception) { e.printStackTrace() }
        if (chatPollingActive) chatHandler.postDelayed({ pollViewersOnce() }, 5000L)
    }.start()
}

internal fun MainActivity.pollChatOnce() {
    if (!chatPollingActive) return
    if (!switchChatSync.isChecked) { chatHandler.postDelayed({ pollChatOnce() }, 5000L); return }
    val chatId = currentLiveChatId ?: return
    val youtube = youtubeClient ?: return
    Thread {
        addQuota(1)
        try {
            val request = youtube.liveChatMessages().list(chatId, "snippet,authorDetails")
            chatNextPageToken?.let { request.pageToken = it }
            val response = request.execute()
            chatNextPageToken = response.nextPageToken
            val newLines = response.items.orEmpty().mapNotNull { msg -> val author = msg.authorDetails?.displayName ?: "Viewer"; val text = msg.snippet?.displayMessage ?: return@mapNotNull null; "$author: $text" }
            if (newLines.isNotEmpty()) {
                runOnUiThread {
                    tvCommentsFeed.text = (tvCommentsFeed.text.toString().lines() + newLines).takeLast(30).joinToString("\n")
                    commentsScrollView.post { commentsScrollView.fullScroll(View.FOCUS_DOWN) }
                    streamChatHistory.addAll(newLines); if (streamChatHistory.size > 50) streamChatHistory.subList(0, streamChatHistory.size - 50).clear()
                    refreshChatOverlayText(); updateSnapshot(500)
                }
            }
            val youtubeDelay = response.pollingIntervalMillis ?: 5000L
            val finalDelay = if (youtubeDelay > 5000L) youtubeDelay else 5000L
            if (chatPollingActive) chatHandler.postDelayed({ pollChatOnce() }, finalDelay)
        } catch (e: GoogleJsonResponseException) {
            e.printStackTrace()
            // Catch 401 Unauthorized errors caused by expired tokens and trigger a silent refresh
            if (e.statusCode == 401) {
                try { AuthManager.refreshAccessToken() } catch (ex: Exception) { ex.printStackTrace() }
                if (chatPollingActive) chatHandler.postDelayed({ pollChatOnce() }, 2000L)
                return@Thread
            }
            if (chatPollingActive) chatHandler.postDelayed({ pollChatOnce() }, 10000L)
        } catch (e: Exception) {
            e.printStackTrace()
            if (chatPollingActive) chatHandler.postDelayed({ pollChatOnce() }, 10000L)
        }
    }.start()
}

internal fun MainActivity.startStudioTimer() { 
    liveStartTimeMillis = System.currentTimeMillis()
    timerRunning = true
    tvLiveTimer.visibility = View.VISIBLE
    timerHandler.post(timerRunnable) 
}

internal fun MainActivity.stopStudioTimer() { 
    timerRunning = false
    timerHandler.removeCallbacksAndMessages(null)
    tvLiveTimer.visibility = View.GONE
    tvLiveTimer.text = "00:00:00" 
}

internal fun MainActivity.fetchYouTubeChannelProfile() {
    val ch = AuthManager.activeChannel() ?: return
    Toast.makeText(this, "Channel Linked: ${ch.name}", Toast.LENGTH_LONG).show()
    val logoUrl = ch.logoUrl ?: return
    loadCircularChannelPhoto(logoUrl, ivProfilePhoto)
}

/** Saves tags + category on the broadcast's video. Returns false (never throws) if YouTube keeps refusing. */
internal fun MainActivity.applyTagsAndCategory(youtube: YouTube, videoId: String, title: String, desc: String): Boolean {
    // YouTube allows ~500 characters of tags in total; tags with a space count 2 extra (quotes)
    val cleanTags = ArrayList<String>(); var used = 0
    for (t in pendingTags) {
        val tag = t.replace("<", "").replace(">", "").trim()
        if (tag.isEmpty()) continue
        val cost = tag.length + (if (tag.contains(' ')) 2 else 0) + 1
        if (used + cost > 480) break
        cleanTags.add(tag); used += cost
    }
    for (attempt in 1..4) {
        try {
            addQuota(50)
            youtube.videos().update("snippet", Video().apply {
                id = videoId
                snippet = VideoSnippet().apply {
                    this.title = title
                    description = desc
                    categoryId = pendingCategoryId.ifBlank { "17" }
                    tags = cleanTags
                }
            }).execute()
            return true
        } catch (e: Exception) {
            e.printStackTrace()
            if (attempt < 4) try { Thread.sleep(2500L * attempt) } catch (ie: InterruptedException) { return false }
        }
    }
    return false
}

/** YouTube sometimes answers 500/503 for a moment; retry those (not 4xx) a few times. */
internal fun <T> retry5xx(times: Int = 3, block: () -> T): T {
    var attempt = 0
    while (true) {
        attempt++
        try { return block() } catch (e: GoogleJsonResponseException) {
            if (e.statusCode < 500 || attempt >= times) throw e
            try { Thread.sleep(1500L * attempt) } catch (ie: InterruptedException) { throw e }
        }
    }
}
