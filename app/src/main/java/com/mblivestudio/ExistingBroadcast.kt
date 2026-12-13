package com.mblivestudio

import android.app.AlertDialog
import android.graphics.Color
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.google.api.services.youtube.model.CdnSettings
import com.google.api.services.youtube.model.LiveBroadcast
import com.google.api.services.youtube.model.LiveStream
import com.google.api.services.youtube.model.LiveStreamSnippet
import java.net.Inet4Address
import java.net.InetAddress
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Lets the user pick a live that was already created on YouTube (Studio / website),
 * so its title, tags, thumbnail and description stay exactly as set there.
 * Quota: liveBroadcasts.list = 1 unit, liveStreams.list = 1 unit.
 */
internal fun MainActivity.showExistingBroadcastPicker(onPicked: (LiveBroadcast) -> Unit) {
    val activity = this
    Toast.makeText(activity, "Loading your upcoming lives...", Toast.LENGTH_SHORT).show()
    Thread {
        try {
            addQuota(1)
            val youtube = createYouTubeClient()
            youtubeClient = youtube
            val items = youtube.liveBroadcasts()
                .list("snippet,status,contentDetails")
                .setBroadcastStatus("upcoming")
                .setMaxResults(25L)
                .execute().items ?: emptyList()

            runOnUiThread {
                if (items.isEmpty()) {
                    Toast.makeText(activity, "No upcoming lives found on this channel.", Toast.LENGTH_LONG).show()
                    return@runOnUiThread
                }
                val container = LinearLayout(activity).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(dp(16), dp(14), dp(16), dp(14))
                }
                var picker: AlertDialog? = null
                items.forEach { b ->
                    val row = LinearLayout(activity).apply {
                        orientation = LinearLayout.VERTICAL
                        setBackgroundResource(R.drawable.bg_channel_row)
                        setPadding(dp(14), dp(12), dp(14), dp(12))
                        layoutParams = LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.MATCH_PARENT,
                            LinearLayout.LayoutParams.WRAP_CONTENT
                        ).apply { bottomMargin = dp(8) }
                    }
                    row.addView(TextView(activity).apply {
                        text = b.snippet?.title ?: "(untitled)"
                        textSize = 14f
                        typeface = studioDisplayFont()
                        setTextColor(Color.parseColor("#F8FAFC"))
                    })
                    val whenText = b.snippet?.scheduledStartTime?.value?.let {
                        SimpleDateFormat("dd MMM, HH:mm", Locale.US).format(Date(it))
                    } ?: "Not scheduled"
                    row.addView(TextView(activity).apply {
                        text = "$whenText  •  ${b.status?.privacyStatus ?: ""}"
                        textSize = 11f
                        typeface = studioMonoFont()
                        setTextColor(Color.parseColor("#94A3B8"))
                    })
                    row.setOnClickListener { picker?.dismiss(); onPicked(b) }
                    container.addView(row)
                }
                picker = createStudioDialogBuilder("Your Upcoming Lives", "${items.size} found on YouTube")
                    .setView(ScrollView(activity).apply { addView(container) })
                    .setNegativeButton("Close", null)
                    .create()
                picker?.show()
            }
        } catch (e: Exception) {
            e.printStackTrace()
            runOnUiThread { Toast.makeText(activity, "Could not load lives: ${e.message}", Toast.LENGTH_LONG).show() }
        }
    }.start()
}

/**
 * Uses an already-created YouTube broadcast: nothing about it is changed (title, tags,
 * thumbnail, description stay as set on YouTube). Finds its bound stream key, or binds
 * a fresh key if the live has none yet, then shows the normal "Stream Ready" dialog.
 */
internal fun MainActivity.useExistingYouTubeBroadcast(existing: LiveBroadcast) {
    val activity = this
    btnGoLive.text = "1/2: LIVE..."; btnGoLive.isEnabled = false
    Thread {
        try {
            val youtube = createYouTubeClient()
            youtubeClient = youtube
            val bId = existing.id
            val title = existing.snippet?.title ?: "Live from M.B. Live Studio"
            val liveChatId = existing.snippet?.liveChatId ?: ""
            runOnUiThread { btnGoLive.text = "2/2: KEY..." }

            val boundId = existing.contentDetails?.boundStreamId
            val stream = if (!boundId.isNullOrEmpty()) {
                addQuota(1)
                youtube.liveStreams().list("snippet,cdn,status").setId(boundId).execute().items?.firstOrNull()
            } else null

            val liveStream = stream ?: run {
                // live has no stream key yet: bind the app's one reusable key (title/tags/thumbnail untouched)
                val created = try { retry5xx { getOrCreateAppStream(youtube) } } catch (e: Exception) {
                    e.printStackTrace()
                    retry5xx { createSingleUseStream(youtube, title) }
                }
                addQuota(50)
                youtube.liveBroadcasts().bind(bId, "id,contentDetails").apply { streamId = created.id }.execute()
                created
            }
            currentStreamId = liveStream.id

            val ingestionUrl = liveStream.cdn.ingestionInfo.ingestionAddress
            val streamName = liveStream.cdn.ingestionInfo.streamName
            var resolvedIp: String? = null
            try {
                val host = if (ingestionUrl.contains("b.rtmp")) "b.rtmp.youtube.com" else "a.rtmp.youtube.com"
                resolvedIp = InetAddress.getAllByName(host).firstOrNull { it is Inet4Address }?.hostAddress
            } catch (e: Exception) { e.printStackTrace() }
            val finalUrl = if (resolvedIp != null && ingestionUrl.contains("a.rtmp.youtube.com")) {
                ingestionUrl.replace("a.rtmp.youtube.com", resolvedIp) + "/" + streamName
            } else {
                ingestionUrl.replace("a.rtmp", "b.rtmp") + "/" + streamName
            }

            saveStreamLocally(title, bId, liveChatId, finalUrl)
            runOnUiThread {
                btnGoLive.text = "GO LIVE"; btnGoLive.isEnabled = true
                showStreamReadyDialog(title, "https://youtu.be/$bId", finalUrl, bId, liveChatId)
            }
        } catch (e: Exception) {
            e.printStackTrace()
            runOnUiThread {
                btnGoLive.text = "GO LIVE"; btnGoLive.isEnabled = true
                Toast.makeText(activity, "Timeout/API Error: ${e.message}", Toast.LENGTH_LONG).show()
            }
        }
    }.start()
}

/**
 * One reusable stream key for the whole app, so YouTube Studio's key dropdown does not fill up
 * with a new "<title> - Key" entry for every live. Finds it by name, creates it only the first time.
 */
internal fun MainActivity.getOrCreateAppStream(youtube: com.google.api.services.youtube.YouTube): LiveStream {
    val keyName = "MB Live Studio - Key"
    // look through ALL pages: with many keys the shared key may not be on the first 50
    var page: String? = null
    var pages = 0
    var found: LiveStream? = null
    do {
        addQuota(1)
        val resp = youtube.liveStreams().list("snippet,status").setMine(true).setMaxResults(50L).setPageToken(page).execute()
        found = resp.items?.firstOrNull { it.snippet?.title == keyName }
        page = resp.nextPageToken
        pages++
    } while (found == null && page != null && pages < 10)
    if (found != null) {
        // key details (address + name) for just this one key
        addQuota(1)
        val full = retry5xx { youtube.liveStreams().list("snippet,cdn,status").setId(found!!.id).execute().items?.firstOrNull() }
        if (full?.cdn?.ingestionInfo != null) return full
        throw IllegalStateException("shared stream key has no ingestion info")
    }
    addQuota(100)
    return youtube.liveStreams().insert("snippet,cdn,contentDetails", LiveStream().apply {
        snippet = LiveStreamSnippet().apply { title = keyName }
        contentDetails = com.google.api.services.youtube.model.LiveStreamContentDetails().apply { isReusable = true }
        cdn = CdnSettings().apply { ingestionType = "rtmp"; resolution = "variable"; frameRate = "variable" }
    }).execute()
}

/** Old behaviour: a fresh key just for one live. Used only as a fallback if the shared key fails. */
internal fun MainActivity.createSingleUseStream(youtube: com.google.api.services.youtube.YouTube, title: String): LiveStream {
    addQuota(50)
    return youtube.liveStreams().insert("snippet,cdn", LiveStream().apply {
        snippet = LiveStreamSnippet().apply { this.title = "$title - Key" }
        cdn = CdnSettings().apply { ingestionType = "rtmp"; resolution = "variable"; frameRate = "variable" }
    }).execute()
}
