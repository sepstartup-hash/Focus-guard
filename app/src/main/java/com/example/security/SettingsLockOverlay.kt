package com.example.security

import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.util.Log
import android.util.TypedValue
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import com.example.R

/**
 * Full-screen, non-cancelable WindowManager overlay using TYPE_ACCESSIBILITY_OVERLAY.
 * Attaches instantaneously over restricted Settings screens with zero launch delay
 * and blocks all touches behind it until the user enters the correct password or
 * cancels back out of the restricted screen.
 */
class SettingsLockOverlay(
    private val context: Context,
    private val onUnlocked: () -> Unit,
    private val onCancelBack: () -> Unit
) {
    private val tag = "SettingsLockOverlay"
    private val mainHandler = Handler(Looper.getMainLooper())
    private val windowManager = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager

    private var overlayView: FrameLayout? = null
    private var reasonTextView: TextView? = null
    private var errorTextView: TextView? = null
    private var passwordInput: EditText? = null
    private var isPasswordVisible = false
    private var lockoutRunnable: Runnable? = null

    @Volatile var isShowing: Boolean = false
        private set

    fun show(reasonLabel: String) {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            mainHandler.post { show(reasonLabel) }
            return
        }

        if (isShowing && overlayView != null) {
            reasonTextView?.text = "Protected area: $reasonLabel"
            updateLockoutStateIfNeeded()
            return
        }

        try {
            val view = buildOverlayView(reasonLabel)
            val layoutParams = WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                    WindowManager.LayoutParams.FLAG_SECURE or
                    WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH,
                PixelFormat.OPAQUE
            ).apply {
                gravity = Gravity.CENTER
                softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE or
                    WindowManager.LayoutParams.SOFT_INPUT_STATE_HIDDEN
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    layoutInDisplayCutoutMode =
                        WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
                }
            }

            windowManager.addView(view, layoutParams)
            overlayView = view
            isShowing = true
            updateLockoutStateIfNeeded()
        } catch (e: Exception) {
            Log.e(tag, "Failed to display accessibility overlay: ${e.message}")
        }
    }

    fun hide() {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            mainHandler.post { hide() }
            return
        }

        cancelLockoutTicker()
        hideKeyboard()
        clearPasswordField()

        val view = overlayView ?: run {
            isShowing = false
            return
        }

        try {
            if (view.isAttachedToWindow) {
                windowManager.removeViewImmediate(view)
            } else {
                windowManager.removeView(view)
            }
        } catch (e: Exception) {
            Log.w(tag, "Overlay remove error: ${e.message}")
        } finally {
            overlayView = null
            reasonTextView = null
            errorTextView = null
            passwordInput = null
            isPasswordVisible = false
            isShowing = false
        }
    }

    private fun clearPasswordField() {
        passwordInput?.setText("")
    }

    private fun hideKeyboard() {
        val input = passwordInput ?: return
        try {
            val imm = context.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
            imm.hideSoftInputFromWindow(input.windowToken, 0)
        } catch (_: Exception) {
        }
    }

    private fun buildOverlayView(reasonLabel: String): FrameLayout {
        val bgDark = Color.parseColor("#0A0A0A")
        val cardDark = Color.parseColor("#161616")
        val textPrimary = Color.parseColor("#F1F5F9")
        val textSecondary = Color.parseColor("#94A3B8")
        val accentIndigo = Color.parseColor("#6366F1")
        val accentRed = Color.parseColor("#EF4444")
        val borderLight = Color.parseColor("#26FFFFFF")
        val fieldBg = Color.parseColor("#0F0F12")

        val root = object : FrameLayout(context) {
            override fun dispatchKeyEvent(event: KeyEvent): Boolean {
                if (event.keyCode == KeyEvent.KEYCODE_BACK && event.action == KeyEvent.ACTION_UP) {
                    handleCancel()
                    return true
                }
                return super.dispatchKeyEvent(event)
            }
        }.apply {
            setBackgroundColor(bgDark)
            isClickable = true
            isFocusable = true
            isFocusableInTouchMode = true
            setOnTouchListener { _, _ -> true } // Consume all touches behind the overlay
        }

        val card = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(24), dp(28), dp(24), dp(24))
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dpF(28)
                setColor(cardDark)
                setStroke(dp(1), borderLight)
            }
        }

        // Shield / Lock badge
        val iconBadge = FrameLayout(context).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.parseColor("#26EF4444"))
                setStroke(dp(1), Color.parseColor("#4DEF4444"))
            }
        }
        val lockIcon = ImageView(context).apply {
            setImageResource(android.R.drawable.ic_lock_lock)
            setColorFilter(accentRed)
            contentDescription = context.getString(R.string.lock_overlay_icon_desc)
        }
        iconBadge.addView(
            lockIcon,
            FrameLayout.LayoutParams(dp(28), dp(28), Gravity.CENTER)
        )
        card.addView(
            iconBadge,
            LinearLayout.LayoutParams(dp(64), dp(64)).apply {
                bottomMargin = dp(20)
            }
        )

        val titleView = TextView(context).apply {
            text = context.getString(R.string.lock_overlay_title)
            setTextColor(textPrimary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 19f)
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            letterSpacing = 0.08f
            gravity = Gravity.CENTER
        }
        card.addView(titleView, matchWrap())

        val reasonView = TextView(context).apply {
            text = "Protected area: $reasonLabel"
            setTextColor(textSecondary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            gravity = Gravity.CENTER
            setPadding(0, dp(8), 0, dp(4))
        }
        reasonTextView = reasonView
        card.addView(reasonView, matchWrap())

        val descView = TextView(context).apply {
            text = context.getString(R.string.lock_overlay_subtitle)
            setTextColor(textSecondary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            gravity = Gravity.CENTER
            setPadding(0, 0, 0, dp(22))
        }
        card.addView(descView, matchWrap())

        // Password input container with show/hide toggle
        val inputRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(14), dp(4), dp(4), dp(4))
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dpF(16)
                setColor(fieldBg)
                setStroke(dp(1), borderLight)
            }
        }

        val input = EditText(context).apply {
            hint = context.getString(R.string.lock_overlay_password_hint)
            setHintTextColor(Color.parseColor("#64748B"))
            setTextColor(textPrimary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
            setBackgroundColor(Color.TRANSPARENT)
            isSingleLine = true
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            imeOptions = EditorInfo.IME_ACTION_DONE
            setPadding(dp(4), dp(12), dp(8), dp(12))
            setOnEditorActionListener { _, actionId, _ ->
                if (actionId == EditorInfo.IME_ACTION_DONE) {
                    attemptUnlock()
                    true
                } else {
                    false
                }
            }
        }
        passwordInput = input
        inputRow.addView(
            input,
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        )

        val toggleBtn = ImageButton(context).apply {
            setImageResource(android.R.drawable.ic_menu_view)
            setColorFilter(textSecondary)
            setBackgroundColor(Color.TRANSPARENT)
            contentDescription = context.getString(R.string.toggle_password_visibility)
            minimumWidth = dp(48)
            minimumHeight = dp(48)
            setOnClickListener {
                isPasswordVisible = !isPasswordVisible
                val sel = input.selectionEnd.coerceAtLeast(0)
                input.inputType = if (isPasswordVisible) {
                    InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
                } else {
                    InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
                }
                input.setSelection(sel.coerceAtMost(input.text?.length ?: 0))
            }
        }
        inputRow.addView(toggleBtn, LinearLayout.LayoutParams(dp(48), dp(48)))

        card.addView(
            inputRow,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply {
                bottomMargin = dp(8)
            }
        )

        val errorView = TextView(context).apply {
            setTextColor(accentRed)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            gravity = Gravity.CENTER
            visibility = View.INVISIBLE
            setPadding(0, dp(2), 0, dp(14))
        }
        errorTextView = errorView
        card.addView(errorView, matchWrap())

        // Primary Unlock button
        val unlockBtn = Button(context).apply {
            text = context.getString(R.string.lock_overlay_unlock_button)
            isAllCaps = false
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dpF(16)
                setColor(accentIndigo)
            }
            setOnClickListener { attemptUnlock() }
        }
        card.addView(
            unlockBtn,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(52)).apply {
                bottomMargin = dp(12)
            }
        )

        // Cancel / Back button
        val cancelBtn = Button(context).apply {
            text = context.getString(R.string.lock_overlay_cancel_button)
            isAllCaps = false
            setTextColor(textSecondary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dpF(16)
                setColor(Color.TRANSPARENT)
                setStroke(dp(1), borderLight)
            }
            setOnClickListener { handleCancel() }
        }
        card.addView(
            cancelBtn,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(52))
        )

        root.addView(
            card,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.CENTER
            ).apply {
                setMargins(dp(20), dp(24), dp(20), dp(24))
            }
        )

        return root
    }

    private fun attemptUnlock() {
        val entered = passwordInput?.text?.toString() ?: ""
        if (entered.isEmpty()) {
            showError("Enter your password to unlock.")
            return
        }

        when (val result = PasswordManager.verifyPassword(context, entered)) {
            is PasswordManager.VerifyResult.Success -> {
                cancelLockoutTicker()
                clearPasswordField()
                hideKeyboard()
                onUnlocked()
            }
            is PasswordManager.VerifyResult.WrongPassword -> {
                clearPasswordField()
                showError("Incorrect password. ${result.attemptsRemaining} attempts left.")
            }
            is PasswordManager.VerifyResult.LockedOut -> {
                clearPasswordField()
                startLockoutTicker(result.secondsRemaining)
            }
            is PasswordManager.VerifyResult.NotConfigured -> {
                hide()
            }
        }
    }

    private fun handleCancel() {
        clearPasswordField()
        hideKeyboard()
        onCancelBack()
    }

    private fun showError(message: String) {
        errorTextView?.apply {
            text = message
            visibility = View.VISIBLE
        }
    }

    private fun updateLockoutStateIfNeeded() {
        if (PasswordManager.isLockedOut()) {
            startLockoutTicker(PasswordManager.remainingLockoutSeconds())
        }
    }

    private fun startLockoutTicker(initialSeconds: Int) {
        cancelLockoutTicker()
        val runnable = object : Runnable {
            override fun run() {
                if (!isShowing) return
                val left = PasswordManager.remainingLockoutSeconds()
                if (left > 0) {
                    showError("Too many wrong attempts. Try again in ${left}s.")
                    mainHandler.postDelayed(this, 1000L)
                } else {
                    errorTextView?.visibility = View.INVISIBLE
                }
            }
        }
        lockoutRunnable = runnable
        showError("Too many wrong attempts. Try again in ${initialSeconds}s.")
        mainHandler.postDelayed(runnable, 1000L)
    }

    private fun cancelLockoutTicker() {
        lockoutRunnable?.let { mainHandler.removeCallbacks(it) }
        lockoutRunnable = null
    }

    private fun matchWrap() = LinearLayout.LayoutParams(
        ViewGroup.LayoutParams.MATCH_PARENT,
        ViewGroup.LayoutParams.WRAP_CONTENT
    )

    private fun dp(value: Int): Int = TypedValue.applyDimension(
        TypedValue.COMPLEX_UNIT_DIP,
        value.toFloat(),
        context.resources.displayMetrics
    ).toInt()

    private fun dpF(value: Int): Float = TypedValue.applyDimension(
        TypedValue.COMPLEX_UNIT_DIP,
        value.toFloat(),
        context.resources.displayMetrics
    )
}
