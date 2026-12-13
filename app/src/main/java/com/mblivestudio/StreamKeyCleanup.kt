package com.mblivestudio

import android.widget.Toast

private const val KEEP_KEY_NAME = "MB Live Studio - Key"
private const val MAX_DELETE_PER_RUN = 100

/**
 * Finds old stream keys that this app created earlier ("<title> - Key") and offers to delete them.
 * Kept safe: the one shared key, keys of upcoming/active lives and any key that is receiving video are never deleted.
 * Cost: finding = a few units, deleting = 50 units per key (YouTube's price).
 */
internal fun MainActivity.showCleanOldKeysDialog() {
    val activity = this
    Toast.makeText(activity, "Looking for old stream keys...", Toast.LENGTH_SHORT).show()
    Thread {
        try {
            val youtube = createYouTubeClient()
            youtubeClient = youtube

            val all = ArrayList<com.google.api.services.youtube.model.LiveStream>()
            var page: String? = null
            var pages = 0
            do {
                addQuota(1)
                val resp = youtube.liveStreams().list("snippet,status").setMine(true).setMaxResults(50L).setPageToken(page).execute()
                all.addAll(resp.items.orEmpty())
                page = resp.nextPageToken
                pages++
            } while (page != null && pages < 10)

            // keys that belong to lives which are still to come or running must stay
            val inUse = HashSet<String>()
            for (state in listOf("upcoming", "active")) {
                addQuota(1)
                youtube.liveBroadcasts().list("contentDetails").setBroadcastStatus(state).setMaxResults(50L).execute()
                    .items.orEmpty().forEach { b -> b.contentDetails?.boundStreamId?.let { inUse.add(it) } }
            }

            // the one shared key = the first one with that name (same one the app picks); extra copies are cleaned too
            val keepId = all.firstOrNull { it.snippet?.title == KEEP_KEY_NAME }?.id
            val old = all.filter { s ->
                val t = s.snippet?.title ?: ""
                t.endsWith(" - Key") && s.id != keepId &&
                    s.status?.streamStatus != "active" && s.id !in inUse
            }

            runOnUiThread {
                if (old.isEmpty()) {
                    Toast.makeText(activity, "No old keys to clean. (${all.size} keys total)", Toast.LENGTH_LONG).show()
                    return@runOnUiThread
                }
                val count = minOf(old.size, MAX_DELETE_PER_RUN)
                createStudioDialogBuilder("Clean Old Stream Keys", "${old.size} unused keys found")
                    .setMessage(
                        "Keys made earlier by this app (named \"... - Key\") that no upcoming or running live uses.\n\n" +
                        "Will delete: $count now" + (if (old.size > count) " (run again for the rest)" else "") + "\n" +
                        "API cost: about ${count * 50} units (50 per key).\n\n" +
                        "Kept: \"$KEEP_KEY_NAME\", keys of upcoming/live broadcasts, and any key you made by hand in Studio."
                    )
                    .setPositiveButton("DELETE $count") { _, _ -> deleteOldKeys(old.take(count).mapNotNull { it.id }) }
                    .setNegativeButton("Cancel", null)
                    .show()
            }
        } catch (e: Exception) {
            e.printStackTrace()
            runOnUiThread { Toast.makeText(activity, "Could not look for keys: ${e.message}", Toast.LENGTH_LONG).show() }
        }
    }.start()
}

private fun MainActivity.deleteOldKeys(ids: List<String>) {
    val activity = this
    Thread {
        val youtube = youtubeClient ?: createYouTubeClient()
        var deleted = 0
        var failed = 0
        for (id in ids) {
            try {
                addQuota(50)
                youtube.liveStreams().delete(id).execute()
                deleted++
            } catch (e: Exception) {
                e.printStackTrace()
                failed++
                // stop early if YouTube says the daily quota is finished
                if (e.message?.contains("quota", ignoreCase = true) == true) break
            }
            if ((deleted + failed) % 10 == 0) {
                val done = deleted + failed
                runOnUiThread { Toast.makeText(activity, "Cleaning keys... $done/${ids.size}", Toast.LENGTH_SHORT).show() }
            }
        }
        runOnUiThread {
            Toast.makeText(activity, "Deleted $deleted old keys" + (if (failed > 0) ", $failed could not be deleted" else ""), Toast.LENGTH_LONG).show()
        }
    }.start()
}
