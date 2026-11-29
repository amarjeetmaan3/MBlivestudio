package com.mblivestudio

import android.app.AlertDialog
import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.Spinner
import android.widget.TextView
import androidx.core.content.res.ResourcesCompat

internal enum class StudioBtnStyle {
    PRIMARY_CRIMSON,
    SUCCESS_EMERALD,
    SECONDARY_GLASS,
    CLOSE_OUTLINE
}

internal fun Context.dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

internal fun Context.studioDisplayFont(): Typeface =
    ResourcesCompat.getFont(this, R.font.space_grotesk) ?: Typeface.DEFAULT_BOLD

internal fun Context.studioBodyFont(): Typeface =
    ResourcesCompat.getFont(this, R.font.plus_jakarta_sans) ?: Typeface.DEFAULT

internal fun Context.studioMonoFont(): Typeface =
    ResourcesCompat.getFont(this, R.font.jetbrains_mono) ?: Typeface.MONOSPACE

internal fun Context.createStudioDialogBuilder(
    title: String,
    subtitle: String? = null
): AlertDialog.Builder {
    val header = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(20), dp(18), dp(20), dp(14))
    }

    val logo = ImageView(this).apply {
        layoutParams = LinearLayout.LayoutParams(dp(30), dp(30))
        setImageResource(R.drawable.app_logo_circle)
        contentDescription = getString(R.string.app_name)
    }

    val textCol = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
            marginStart = dp(12)
        }
    }

    val tvTitle = TextView(this).apply {
        text = title
        textSize = 17f
        typeface = studioDisplayFont()
        setTextColor(Color.parseColor("#F8FAFC"))
        letterSpacing = 0.02f
    }
    textCol.addView(tvTitle)

    if (!subtitle.isNullOrBlank()) {
        textCol.addView(TextView(this).apply {
            text = subtitle
            textSize = 12f
            typeface = studioBodyFont()
            setTextColor(Color.parseColor("#00E5FF"))
            setPadding(0, dp(2), 0, 0)
        })
    }

    header.addView(logo)
    header.addView(textCol)

    val wrapper = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        addView(header)
        addView(View(this@createStudioDialogBuilder).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1))
            setBackgroundColor(Color.parseColor("#24FFFFFF"))
        })
    }

    return AlertDialog.Builder(this, R.style.Theme_MBLiveStudio_Dialog)
        .setCustomTitle(wrapper)
}

internal fun Context.createStudioEditText(
    hintText: String,
    initialText: String = "",
    inputTypeVal: Int = InputType.TYPE_CLASS_TEXT
): EditText = EditText(this).apply {
    hint = hintText
    setText(initialText)
    inputType = inputTypeVal
    setTextColor(Color.parseColor("#F8FAFC"))
    setHintTextColor(Color.parseColor("#64748B"))
    textSize = 14f
    typeface = studioBodyFont()
    setBackgroundResource(R.drawable.bg_studio_input)
    setPadding(dp(14), dp(12), dp(14), dp(12))
    minHeight = dp(48)
}

internal fun Context.createStudioSpinner(items: Array<String>): Spinner {
    val ctx = this
    val adapter = object : ArrayAdapter<String>(ctx, android.R.layout.simple_spinner_item, items) {
        override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
            val tv = (super.getView(position, convertView, parent) as TextView)
            tv.setTextColor(Color.parseColor("#F8FAFC"))
            tv.textSize = 14f
            tv.typeface = ctx.studioBodyFont()
            tv.setPadding(ctx.dp(12), ctx.dp(10), ctx.dp(12), ctx.dp(10))
            return tv
        }

        override fun getDropDownView(position: Int, convertView: View?, parent: ViewGroup): View {
            val tv = (super.getDropDownView(position, convertView, parent) as TextView)
            tv.setTextColor(Color.parseColor("#F8FAFC"))
            tv.setBackgroundColor(Color.parseColor("#141C2E"))
            tv.textSize = 14f
            tv.typeface = ctx.studioBodyFont()
            tv.setPadding(ctx.dp(16), ctx.dp(12), ctx.dp(16), ctx.dp(12))
            return tv
        }
    }
    return Spinner(this).apply {
        this.adapter = adapter
        setBackgroundResource(R.drawable.bg_studio_input)
        minimumHeight = dp(48)
        setPadding(dp(4), dp(2), dp(8), dp(2))
        setPopupBackgroundDrawable(GradientDrawable().apply {
            setColor(Color.parseColor("#141C2E"))
            cornerRadius = dp(14).toFloat()
            setStroke(dp(1), Color.parseColor("#33FFFFFF"))
        })
    }
}

internal fun Context.createStudioButton(
    label: String,
    style: StudioBtnStyle = StudioBtnStyle.SECONDARY_GLASS
): Button = Button(this).apply {
    text = label
    isAllCaps = style != StudioBtnStyle.SECONDARY_GLASS
    typeface = studioDisplayFont()
    textSize = 13f
    letterSpacing = 0.05f
    stateListAnimator = null
    minHeight = dp(46)
    minimumHeight = dp(46)
    setPadding(dp(16), dp(10), dp(16), dp(10))
    when (style) {
        StudioBtnStyle.PRIMARY_CRIMSON -> {
            setBackgroundResource(R.drawable.bg_btn_go_live)
            setTextColor(Color.WHITE)
        }
        StudioBtnStyle.SUCCESS_EMERALD -> {
            setBackgroundResource(R.drawable.bg_btn_done)
            setTextColor(Color.WHITE)
        }
        StudioBtnStyle.SECONDARY_GLASS -> {
            setBackgroundResource(R.drawable.bg_studio_action_btn)
            setTextColor(Color.parseColor("#F8FAFC"))
        }
        StudioBtnStyle.CLOSE_OUTLINE -> {
            setBackgroundResource(R.drawable.bg_studio_close_btn)
            setTextColor(Color.parseColor("#FF6B84"))
        }
    }
}

internal fun Context.createStudioSectionHeader(title: String): TextView = TextView(this).apply {
    text = title.uppercase()
    textSize = 11f
    typeface = studioDisplayFont()
    letterSpacing = 0.12f
    setTextColor(Color.parseColor("#00E5FF"))
    setPadding(0, dp(12), 0, dp(6))
}

internal fun Context.createStudioFieldLabel(label: String): TextView = TextView(this).apply {
    text = label
    textSize = 12f
    typeface = studioBodyFont()
    setTextColor(Color.parseColor("#94A3B8"))
    setPadding(dp(2), dp(4), 0, dp(4))
}
