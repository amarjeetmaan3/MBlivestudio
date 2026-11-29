package com.mblivestudio

import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.view.Gravity
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import net.openid.appauth.AuthorizationException
import net.openid.appauth.AuthorizationRequest
import net.openid.appauth.AuthorizationResponse
import net.openid.appauth.AuthorizationService
import net.openid.appauth.AuthorizationServiceConfiguration
import net.openid.appauth.ResponseTypeValues
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

internal data class YtChannel(val id: String, val name: String, val logoUrl: String?, val refreshToken: String)

/**
 * Multi-channel YouTube login.
 * Each channel is added once (Google shows its account / brand-channel chooser),
 * then you can switch between saved channels inside the app with one tap.
 */
internal object AuthManager {
    const val AUTH_REQUEST = 2001
    private const val PREFS = "MBLiveAuth"
    private const val SCOPE = "https://www.googleapis.com/auth/youtube"

    private lateinit var appCtx: Context
    private var authService: AuthorizationService? = null
    private var cachedToken: String? = null
    private var cachedExpiry = 0L
    private var cachedFor: String? = null

    fun init(ctx: Context) { appCtx = ctx.applicationContext }

    private fun prefs() = appCtx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    // ---------- storage ----------
    fun channels(): List<YtChannel> {
        val arr = JSONArray(prefs().getString("channels", "[]"))
        return (0 until arr.length()).map {
            val o = arr.getJSONObject(it)
            YtChannel(o.getString("id"), o.getString("name"), o.optString("logo").ifEmpty { null }, o.getString("refresh"))
        }
    }

    private fun saveChannels(list: List<YtChannel>) {
        val arr = JSONArray()
        list.forEach { arr.put(JSONObject().put("id", it.id).put("name", it.name).put("logo", it.logoUrl ?: "").put("refresh", it.refreshToken)) }
        prefs().edit().putString("channels", arr.toString()).apply()
    }

    fun activeChannel(): YtChannel? {
        val id = prefs().getString("active", null)
        val list = channels()
        return list.firstOrNull { it.id == id } ?: list.firstOrNull()
    }

    fun setActive(id: String) {
        prefs().edit().putString("active", id).apply()
        cachedToken = null
    }

    private fun removeChannel(id: String) {
        saveChannels(channels().filter { it.id != id })
        if (prefs().getString("active", null) == id) prefs().edit().remove("active").apply()
        cachedToken = null
    }

    // ---------- login (opens Google's account + channel chooser) ----------
    fun startLogin(activity: MainActivity) {
        if (BuildConfig.OAUTH_CLIENT_ID.startsWith("PASTE")) {
            Toast.makeText(activity, "First paste your OAuth client id in app/build.gradle.kts", Toast.LENGTH_LONG).show()
            return
        }
        val config = AuthorizationServiceConfiguration(
            Uri.parse("https://accounts.google.com/o/oauth2/v2/auth"),
            Uri.parse("https://oauth2.googleapis.com/token")
        )
        val request = AuthorizationRequest.Builder(
            config, BuildConfig.OAUTH_CLIENT_ID, ResponseTypeValues.CODE, Uri.parse(BuildConfig.REDIRECT_URI)
        ).setScope(SCOPE).setPrompt("select_account consent").build()

        authService?.dispose()
        val svc = AuthorizationService(activity)
        authService = svc
        activity.startActivityForResult(svc.getAuthorizationRequestIntent(request), AUTH_REQUEST)
    }

    fun handleAuthResult(activity: MainActivity, data: Intent) {
        val resp = AuthorizationResponse.fromIntent(data)
        val ex = AuthorizationException.fromIntent(data)
        val svc = authService
        if (resp == null || svc == null) {
            Toast.makeText(activity, "Login failed: " + (ex?.errorDescription ?: ex?.error ?: "unknown"), Toast.LENGTH_LONG).show()
            return
        }
        svc.performTokenRequest(resp.createTokenExchangeRequest()) { tokenResp, tokenEx ->
            val access = tokenResp?.accessToken
            val refresh = tokenResp?.refreshToken
            if (access == null || refresh == null) {
                Toast.makeText(activity, "Token error: " + (tokenEx?.errorDescription ?: "no refresh token"), Toast.LENGTH_LONG).show()
            } else {
                Thread {
                    try {
                        val ch = fetchChannel(access, refresh)
                        saveChannels(channels().filter { it.id != ch.id } + ch)
                        setActive(ch.id)
                        activity.runOnUiThread { activity.fetchYouTubeChannelProfile() }
                    } catch (e: Exception) {
                        activity.runOnUiThread { Toast.makeText(activity, "Could not read channel: ${e.message}", Toast.LENGTH_LONG).show() }
                    }
                }.start()
            }
        }
    }

    private fun fetchChannel(access: String, refresh: String): YtChannel {
        val c = URL("https://www.googleapis.com/youtube/v3/channels?part=snippet&mine=true").openConnection() as HttpURLConnection
        c.setRequestProperty("Authorization", "Bearer $access")
        c.connectTimeout = 10000; c.readTimeout = 10000
        val ok = c.responseCode in 200..299
        val body = (if (ok) c.inputStream else c.errorStream).bufferedReader().readText()
        if (!ok) throw Exception("YouTube API ${c.responseCode}")
        val items = JSONObject(body).optJSONArray("items")
        if (items == null || items.length() == 0) throw Exception("This account has no YouTube channel")
        val first = items.getJSONObject(0)
        val sn = first.getJSONObject("snippet")
        val logo = sn.optJSONObject("thumbnails")?.optJSONObject("default")?.optString("url")
        return YtChannel(first.getString("id"), sn.getString("title"), logo, refresh)
    }

    // ---------- fresh access token for the active channel (call from a background thread) ----------
    @Synchronized
    fun accessToken(): String {
        val ch = activeChannel() ?: throw IllegalStateException("No YouTube channel selected")
        val now = System.currentTimeMillis()
        val t = cachedToken
        if (t != null && cachedFor == ch.id && now < cachedExpiry - 60000) return t

        val c = URL("https://oauth2.googleapis.com/token").openConnection() as HttpURLConnection
        c.requestMethod = "POST"; c.doOutput = true
        c.connectTimeout = 10000; c.readTimeout = 10000
        c.setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
        val form = "client_id=" + enc(BuildConfig.OAUTH_CLIENT_ID) +
                "&refresh_token=" + enc(ch.refreshToken) + "&grant_type=refresh_token"
        c.outputStream.use { it.write(form.toByteArray()) }
        val ok = c.responseCode in 200..299
        val body = (if (ok) c.inputStream else c.errorStream).bufferedReader().readText()
        if (!ok) throw Exception("Login expired - add this channel again (" + body.take(80) + ")")
        val j = JSONObject(body)
        cachedToken = j.getString("access_token")
        cachedExpiry = now + j.optLong("expires_in", 3600) * 1000
        cachedFor = ch.id
        return cachedToken!!
    }

    @Synchronized
    fun refreshAccessToken(): String {
        cachedToken = null
        cachedExpiry = 0L
        cachedFor = null
        return accessToken()
    }

    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")

    // ---------- in-app channel list ----------
    fun showChannelPicker(activity: MainActivity) {
        if (activity.rtmpCamera.isStreaming) {
            Toast.makeText(activity, "Stop the stream before switching channel", Toast.LENGTH_SHORT).show()
            return
        }
        var dialog: AlertDialog? = null
        val active = activeChannel()

        val root = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(activity.dp(16), activity.dp(14), activity.dp(16), activity.dp(12))
        }

        val list = channels()
        if (list.isEmpty()) {
            root.addView(TextView(activity).apply {
                text = "No YouTube channel connected yet. Add your channel to start live streaming."
                textSize = 13f
                typeface = activity.studioBodyFont()
                setTextColor(Color.parseColor("#94A3B8"))
                setPadding(activity.dp(4), activity.dp(4), activity.dp(4), activity.dp(14))
            })
        }

        for (ch in list) {
            val isSelected = ch.id == active?.id
            val row = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setBackgroundResource(if (isSelected) R.drawable.bg_layout_tile_selected else R.drawable.bg_channel_row)
                setPadding(activity.dp(12), activity.dp(10), activity.dp(14), activity.dp(10))
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = activity.dp(8) }
            }
            val img = ImageView(activity).apply {
                layoutParams = LinearLayout.LayoutParams(activity.dp(42), activity.dp(42))
                setBackgroundResource(R.drawable.bg_avatar_ring)
                setPadding(activity.dp(2), activity.dp(2), activity.dp(2), activity.dp(2))
                setImageResource(R.drawable.app_logo_circle)
            }
            val tv = TextView(activity).apply {
                text = ch.name
                textSize = 15f
                typeface = activity.studioDisplayFont()
                setTextColor(Color.parseColor("#F8FAFC"))
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginStart = activity.dp(12)
                }
            }
            row.addView(img)
            row.addView(tv)
            if (isSelected) {
                row.addView(TextView(activity).apply {
                    text = "ACTIVE"
                    textSize = 10f
                    typeface = activity.studioMonoFont()
                    setTextColor(Color.parseColor("#00E5FF"))
                    setPadding(activity.dp(8), activity.dp(4), activity.dp(8), activity.dp(4))
                })
            }
            ch.logoUrl?.let { activity.loadCircularChannelPhoto(it, img) }
            row.setOnClickListener {
                setActive(ch.id)
                dialog?.dismiss()
                activity.fetchYouTubeChannelProfile()
            }
            row.setOnLongClickListener {
                dialog?.dismiss()
                activity.createStudioDialogBuilder("Remove Channel?", ch.name)
                    .setMessage("Remove ${ch.name} from M.B. Live Studio?")
                    .setPositiveButton("Remove") { _, _ ->
                        removeChannel(ch.id)
                        if (activeChannel() == null) activity.ivProfilePhoto.setImageResource(R.drawable.app_logo_circle)
                        else activity.fetchYouTubeChannelProfile()
                    }
                    .setNegativeButton("Cancel", null)
                    .show()
                true
            }
            root.addView(row)
        }

        val addBtn = activity.createStudioButton("+ ADD YOUTUBE CHANNEL", StudioBtnStyle.PRIMARY_CRIMSON).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = activity.dp(6) }
            setOnClickListener { dialog?.dismiss(); startLogin(activity) }
        }
        root.addView(addBtn)

        if (list.isNotEmpty()) {
            root.addView(TextView(activity).apply {
                text = "Tap to switch channel  •  Long-press to remove"
                textSize = 11f
                typeface = activity.studioBodyFont()
                gravity = Gravity.CENTER
                setTextColor(Color.parseColor("#64748B"))
                setPadding(activity.dp(8), activity.dp(10), activity.dp(8), activity.dp(4))
            })
        }

        val scroll = ScrollView(activity).apply { addView(root) }
        dialog = activity.createStudioDialogBuilder("YouTube Channels", "Multi-channel studio switcher")
            .setView(scroll)
            .setNegativeButton("Close", null)
            .create()
        dialog.show()
    }
}
