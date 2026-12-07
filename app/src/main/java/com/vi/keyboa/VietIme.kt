package com.vi.keyboa

import android.content.Context
import android.content.res.Configuration
import android.annotation.SuppressLint
import android.graphics.Color
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.inputmethodservice.InputMethodService
import android.os.Build
import android.text.InputType
import android.view.Gravity
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast

@SuppressLint("ViewConstructor")
private class AccessibleKeyTextView(
    context: Context,
    private val onKeyClick: () -> Unit
) : TextView(context) {
    init {
        setOnClickListener { onKeyClick() }
    }

    override fun performClick(): Boolean {
        val handled = super.performClick()
        if (!handled) onKeyClick()
        return true
    }
}

class VietIme : InputMethodService() {
    private class FinishedWord(
        val raw: CharArray,
        val text: String,
        val start: Int
    ) {
        val end: Int get() = start + text.length
    }

    private class OverlayFilteringKeyboard(context: Context) : LinearLayout(context) {
        private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

        private var lastBlockedTouchToast = 0L
        private var previewCharacter: String? = null
        private val previewBounds = RectF()
        private var previewPointerX = 0f
        private var previewPointerBottom = 0f
        private val previewBackgroundPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val previewBorderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = dp(1).toFloat()
        }
        private val previewTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textAlign = Paint.Align.CENTER
            typeface = Typeface.DEFAULT_BOLD
        }

        fun showKeyPreview(key: View, character: String) {
            if (width == 0 || character.length != 1) return
            val rootLocation = IntArray(2)
            val keyLocation = IntArray(2)
            getLocationOnScreen(rootLocation)
            key.getLocationOnScreen(keyLocation)
            val centerX = keyLocation[0] - rootLocation[0] + key.width / 2f
            val keyTop = (keyLocation[1] - rootLocation[1]).toFloat()
            val bubbleWidth = dp(52).toFloat()
            val bubbleHeight = dp(48).toFloat()
            val pointerHeight = dp(9).toFloat()
            val left = (centerX - bubbleWidth / 2f).coerceIn(
                dp(3).toFloat(),
                (width - dp(3) - bubbleWidth).coerceAtLeast(dp(3).toFloat())
            )
            val top = (keyTop - bubbleHeight - pointerHeight + dp(2))
                .coerceAtLeast(dp(2).toFloat())
            previewBounds.set(left, top, left + bubbleWidth, top + bubbleHeight)
            previewPointerX = centerX.coerceIn(
                previewBounds.left + dp(10),
                previewBounds.right - dp(10)
            )
            previewPointerBottom = maxOf(previewBounds.bottom, keyTop + dp(1))
            previewCharacter = character
            invalidate()
        }

        fun hideKeyPreview() {
            if (previewCharacter == null) return
            previewCharacter = null
            invalidate()
        }

        override fun dispatchDraw(canvas: Canvas) {
            super.dispatchDraw(canvas)
            val character = previewCharacter ?: return
            val dark = resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK ==
                Configuration.UI_MODE_NIGHT_YES
            val bubbleColor = if (dark) 0xfff4f4f6.toInt() else Color.WHITE
            val glyphColor = if (dark) 0xff202332.toInt() else 0xff27314f.toInt()
            previewBackgroundPaint.color = bubbleColor
            previewBorderPaint.color = 0xff5266d8.toInt()
            previewTextPaint.color = glyphColor
            previewTextPaint.textSize = dp(32).toFloat()

            val radius = dp(9).toFloat()
            val tip = dp(8).toFloat()
            val tail = Path().apply {
                moveTo(previewPointerX - tip, previewBounds.bottom - dp(2))
                lineTo(previewPointerX, previewPointerBottom)
                lineTo(previewPointerX + tip, previewBounds.bottom - dp(2))
                close()
            }
            canvas.drawPath(tail, previewBackgroundPaint)
            canvas.drawRoundRect(previewBounds, radius, radius, previewBackgroundPaint)
            canvas.drawRoundRect(previewBounds, radius, radius, previewBorderPaint)
            val metrics = previewTextPaint.fontMetrics
            val baseline = previewBounds.centerY() - (metrics.ascent + metrics.descent) / 2f
            canvas.drawText(character, previewBounds.centerX(), baseline, previewTextPaint)
        }

        override fun onFilterTouchEventForSecurity(event: MotionEvent): Boolean {
            val partiallyObscured = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q &&
                (event.flags and MotionEvent.FLAG_WINDOW_IS_PARTIALLY_OBSCURED) != 0
            val fullyObscured = (event.flags and MotionEvent.FLAG_WINDOW_IS_OBSCURED) != 0
            if ((partiallyObscured || fullyObscured) && filterTouchesWhenObscured) {
                val now = SystemClock.elapsedRealtime()
                if (now - lastBlockedTouchToast >= 2_500L) {
                    lastBlockedTouchToast = now
                    Toast.makeText(context, R.string.overlay_touch_blocked, Toast.LENGTH_SHORT).show()
                }
                return false
            }
            return super.onFilterTouchEventForSecurity(event)
        }
    }

    private enum class Mode { TELEX, VNI, EN }
    private enum class ShiftState { OFF, WORDS, LOCKED }

    private var mode = Mode.TELEX
    private var shiftState = ShiftState.OFF
    private var capitalizeNextLetter = true
    private var autoCapitalizeSentenceStart = true
    private var sentencePunctuationPending = false
    private var showingSymbols = false
    private var numericPadOverride = false
    private var keyboardRoot: View? = null
    private val compositionRaw = CharArray(12)
    private var compositionRawLength = 0
    private var compositionText = ""
    private var compositionStart: Int? = null
    private var finishedWord: FinishedWord? = null
    private var selectionStart = -1
    private var selectionEnd = -1
    private val expectedCompositionCursors = mutableListOf<Int>()
    private val acknowledgedCompositionCursors = mutableListOf<Int>()

    override fun onCreate() {
        super.onCreate()
        val savedMode = getSharedPreferences(PREFERENCES_NAME, MODE_PRIVATE)
            .getString(PREFERENCE_MODE, Mode.TELEX.name)
        mode = Mode.entries.firstOrNull { it.name == savedMode } ?: Mode.TELEX
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        if (keyboardRoot != null) refreshKeyboard()
    }

    private fun isLandscape() = resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
    private fun standardRowHeight() = if (isLandscape()) 34 else 43

    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()
    private fun isDark() = resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES
    private fun backgroundColor() = if (isDark()) 0xff22242a.toInt() else 0xffeff0f6.toInt()
    private fun keyColor() = if (isDark()) 0xff3a3d46.toInt() else Color.WHITE
    private fun textColor() = if (isDark()) 0xfff4f4f6.toInt() else 0xff202332.toInt()

    private fun rounded(color: Int, radius: Int) = GradientDrawable().apply {
        setColor(color)
        cornerRadius = dp(radius).toFloat()
    }

    override fun onCreateInputView(): View {
        val compact = isLandscape()
        val accessibilitySensitive = isAccessibilitySensitiveInput(currentInputEditorInfo)
        val root = OverlayFilteringKeyboard(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(4), dp(if (compact) 2 else 5), dp(4), dp(if (compact) 3 else 6))
            setBackgroundColor(backgroundColor())
            filterTouchesWhenObscured = isSensitiveInput(currentInputEditorInfo)
            importantForAccessibility = if (accessibilitySensitive &&
                Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE
            ) {
                View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
            } else {
                View.IMPORTANT_FOR_ACCESSIBILITY_AUTO
            }
            if (accessibilitySensitive && Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                setAccessibilityDataSensitive(View.ACCESSIBILITY_DATA_SENSITIVE_YES)
            }
        }
        keyboardRoot = root
        val top = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        top.addView(TextView(this).apply {
            text = "U"
            gravity = Gravity.CENTER
            textSize = 17f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.WHITE)
            background = rounded(0xff5266d8.toInt(), 9)
            layoutParams = LinearLayout.LayoutParams(dp(if (compact) 30 else 35), dp(if (compact) 28 else 34))
        })
        top.addView(TextView(this).apply {
            text = getString(R.string.ime_brand)
            textSize = 14f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(textColor())
            setPadding(dp(8), 0, 0, 0)
            layoutParams = LinearLayout.LayoutParams(0, dp(if (compact) 28 else 34), 1f)
        })
        val numericEditor = isNumericOnlyInput(currentInputEditorInfo) ||
            (numericPadOverride && allowsNumericPadOverride(currentInputEditorInfo))
        val literalEditor = isLiteralInput(currentInputEditorInfo)
        val noLearningEditor = currentInputEditorInfo?.let(::noPersonalizedLearningRequested) == true
        top.addView(TextView(this).apply {
            visibility = if (literalEditor) View.GONE else View.VISIBLE
            text = when {
                numericEditor -> "Bàn phím số"
                literalEditor -> ""
                noLearningEditor -> "Không học · ${modeName()}"
                else -> modeName()
            }
            gravity = Gravity.CENTER
            textSize = 13f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(if (literalEditor) 0xffa33a3a.toInt() else 0xff4358ca.toInt())
            background = rounded(keyColor(), 9)
            setPadding(dp(if (compact) 8 else 11), 0, dp(if (compact) 8 else 11), 0)
            contentDescription = when {
                numericEditor -> "Bàn phím chỉ nhập số"
                literalEditor -> ""
                noLearningEditor -> "${modeName()}, ứng dụng yêu cầu không cá nhân hóa; Uniboard không lưu lịch sử gõ"
                else -> modeName()
            }
            isClickable = !numericEditor && !literalEditor
            if (isClickable) setOnClickListener {
                cycleMode()
                refreshKeyboard()
            }
        })
        root.addView(top)

        if (numericEditor) {
            addNumericPad(root, currentInputEditorInfo)
        } else if (showingSymbols) {
            // Like the letter-plane number row, symbol-plane digits must pass
            // through the VNI composer while a word is being composed.
            addNumberRow(root)
            addRow(root, listOf("!", "@", "#", "$", "%", "^", "&", "*", "(", ")"))
            addRow(root, listOf("-", "_", "+", "=", "/", "\\", "|", "~", "[", "]"))
            val third = newRow(if (compact) 35 else 43)
            addKey(third, "ABC", 1.15f) { showingSymbols = false; refreshKeyboard() }
            listOf("{", "}", ":", ";", "\"", "'", "<", ">", "?").forEach { symbol ->
                addKey(third, symbol, 0.8f) { commit(symbol) }
            }
            addKey(third, "⌫", 1.15f, repeatWhileHeld = true) { deleteBackspace() }
            root.addView(third)
        } else {
            addNumberRow(root)
            addLetterRow(root, "qwertyuiop")
            addLetterRow(root, "asdfghjkl", inset = 10)
            val third = newRow(if (compact) 35 else 45)
            addKey(
                third,
                if (shiftState == ShiftState.LOCKED) "⇪" else "⇧",
                1.25f,
                accent = shiftState != ShiftState.OFF
            ) {
                shiftState = when (shiftState) {
                    ShiftState.OFF -> ShiftState.WORDS
                    ShiftState.WORDS -> ShiftState.LOCKED
                    ShiftState.LOCKED -> ShiftState.OFF
                }
                capitalizeNextLetter = true
                refreshKeyboard()
            }
            "zxcvbnm".forEach { letter ->
                addKey(third, letterLabel(letter), 1f) {
                    typeLetter(letter)
                }
            }
            addKey(third, "⌫", 1.35f, repeatWhileHeld = true) { deleteBackspace() }
            root.addView(third)
        }

        if (numericEditor) {
            val bottom = newRow(if (compact) 38 else 47)
            if (numericPadOverride && !isNumericOnlyInput(currentInputEditorInfo)) {
                addKey(bottom, "ABC", 1f) {
                    numericPadOverride = false
                    refreshKeyboard()
                }
            } else {
                addInputMethodPickerKey(bottom, 1f)
            }
            addKey(bottom, "⌫", 1f, repeatWhileHeld = true) { deleteBackspace() }
            addKey(bottom, "↵", 1f, accent = true) { enter() }
            root.addView(bottom)
        } else {
            val bottom = newRow(if (compact) 38 else 47)
            addKey(
                bottom,
                if (showingSymbols) "ABC" else "?123",
                1.15f,
                onLongPress = if (allowsNumericPadOverride(currentInputEditorInfo)) ({
                    numericPadOverride = true
                    showingSymbols = false
                    refreshKeyboard()
                }) else null
            ) {
                showingSymbols = !showingSymbols
                refreshKeyboard()
            }
            addKey(bottom, ",", 0.7f) { typeChar(',') }
            addInputMethodPickerKey(bottom, 0.75f)
            addKey(bottom, "Tiếng Việt", 3.5f, accent = true) { commit(" ") }
            addKey(bottom, ".", 0.7f) { typeChar('.') }
            addKey(bottom, "↵", 1.05f, accent = true) { enter() }
            root.addView(bottom)
        }
        return root
    }

    override fun onStartInput(attribute: EditorInfo?, restarting: Boolean) {
        super.onStartInput(attribute, restarting)
        forgetFinishedWord()
        expectedCompositionCursors.clear()
        acknowledgedCompositionCursors.clear()
        clearCompositionState()
        selectionStart = attribute?.initialSelStart ?: -1
        selectionEnd = attribute?.initialSelEnd ?: selectionStart
        autoCapitalizeSentenceStart = supportsSentenceCapitalization(attribute)
        sentencePunctuationPending = false
        if (!restarting) {
            numericPadOverride = false
        }
        secureImeWindow()
    }

    override fun onFinishInput() {
        finishComposition()
        forgetFinishedWord()
        super.onFinishInput()
    }

    override fun onUpdateSelection(
        oldSelStart: Int,
        oldSelEnd: Int,
        newSelStart: Int,
        newSelEnd: Int,
        candidatesStart: Int,
        candidatesEnd: Int
    ) {
        super.onUpdateSelection(oldSelStart, oldSelEnd, newSelStart, newSelEnd, candidatesStart, candidatesEnd)
        if (newSelStart == newSelEnd) {
            val expectedIndex = expectedCompositionCursors.indexOf(newSelStart)
            if (expectedIndex >= 0) {
                repeat(expectedIndex + 1) {
                    rememberAcknowledgedCompositionCursor(expectedCompositionCursors.removeAt(0))
                }
                if (expectedCompositionCursors.isEmpty()) {
                    selectionStart = newSelStart
                    selectionEnd = newSelEnd
                    if (compositionRawLength > 0 && compositionStart == null) {
                        compositionStart = newSelStart - compositionText.length
                    }
                }
                return
            }
            val isLateAcknowledgedCursor = newSelStart in acknowledgedCompositionCursors &&
                (oldSelStart != selectionStart || oldSelEnd != selectionEnd)
            if (isLateAcknowledgedCursor) return
            if (compositionRawLength > 0 && expectedCompositionCursors.isEmpty() &&
                newSelStart == selectionStart && newSelEnd == selectionEnd
            ) return
            // The first callback can supply the initial cursor when the editor did not
            // provide one in EditorInfo and no composing operation had a known offset.
            if (compositionRawLength > 0 && compositionStart == null &&
                expectedCompositionCursors.isEmpty()
            ) {
                selectionStart = newSelStart
                selectionEnd = newSelEnd
                compositionStart = newSelStart - compositionText.length
                return
            }
        }

        if (compositionRawLength > 0) {
            // finishComposingText keeps the editor's newly reported caret in place.
            // Track that callback too, while retaining earlier pending callbacks.
            if (newSelStart == newSelEnd) rememberExpectedCompositionCursor(newSelStart)
            runCatching { currentInputConnection?.finishComposingText() }
            clearCompositionState()
            forgetFinishedWord()
        } else {
            finishedWord?.let { previous ->
                if (newSelStart != newSelEnd ||
                    (newSelStart != previous.end && newSelStart != previous.end + 1)
                ) {
                    forgetFinishedWord()
                }
            }
        }
        selectionStart = newSelStart
        selectionEnd = newSelEnd
    }

    override fun onStartInputView(info: EditorInfo?, restarting: Boolean) {
        hideKeyPreview()
        super.onStartInputView(info, restarting)
        // The same IME view can be reused when switching between a bank field and
        // a normal text field. Rebuild it from the new EditorInfo so the saved
        // Telex/VNI mode control is restored as soon as the next field opens.
        if (keyboardRoot != null) refreshKeyboard()
        secureImeWindow()
    }

    override fun onFinishInputView(finishingInput: Boolean) {
        hideKeyPreview()
        super.onFinishInputView(finishingInput)
        secureImeWindow()
    }

    override fun onWindowHidden() {
        hideKeyPreview()
        super.onWindowHidden()
    }

    override fun onEvaluateFullscreenMode() = false

    private fun secureImeWindow() {
        keyboardRoot?.filterTouchesWhenObscured = isSensitiveInput(currentInputEditorInfo)
        window?.window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
    }

    private fun modeName() = when (mode) {
        Mode.TELEX -> "VI · Telex"
        Mode.VNI -> "VI · VNI"
        Mode.EN -> "EN"
    }

    private fun cycleMode() {
        forgetFinishedWord()
        finishComposition()
        mode = when (mode) {
            Mode.TELEX -> Mode.VNI
            Mode.VNI -> Mode.EN
            Mode.EN -> Mode.TELEX
        }
        getSharedPreferences(PREFERENCES_NAME, MODE_PRIVATE)
            .edit()
            .putString(PREFERENCE_MODE, mode.name)
            .apply()
    }

    private fun refreshKeyboard() {
        setInputView(onCreateInputView())
    }

    private fun newRow(height: Int = standardRowHeight()) = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER
        layoutParams = LinearLayout.LayoutParams(-1, dp(height)).apply {
            topMargin = dp(if (isLandscape()) 2 else 4)
        }
    }

    private fun addRow(parent: LinearLayout, labels: List<String>) {
        val row = newRow()
        labels.forEach { label -> addKey(row, label, 1f) { typeChar(label[0]) } }
        parent.addView(row)
    }

    private fun addNumberRow(parent: LinearLayout) {
        val row = newRow()
        "1234567890".forEach { digit ->
            val label = digit.toString()
            addKey(row, label, 1f, onLongPress = { commit(label) }) { typeChar(digit) }
        }
        parent.addView(row)
    }

    private fun addNumericPad(parent: LinearLayout, info: EditorInfo?) {
        val inputType = info?.inputType ?: 0
        val inputClass = inputType and InputType.TYPE_MASK_CLASS
        val signed = inputClass == InputType.TYPE_CLASS_NUMBER &&
            (inputType and InputType.TYPE_NUMBER_FLAG_SIGNED) != 0
        val decimal = inputClass == InputType.TYPE_CLASS_NUMBER &&
            (inputType and InputType.TYPE_NUMBER_FLAG_DECIMAL) != 0
        val phone = inputClass == InputType.TYPE_CLASS_PHONE
        val rows = if (phone) listOf("123", "456", "789", "*0#") else listOf("123", "456", "789")
        rows.forEach { digits ->
            val row = newRow()
            digits.forEach { digit ->
                val longPress = if (phone && digit == '0') ({ commit("+") }) else null
                addKey(row, digit.toString(), 1f, onLongPress = longPress) { commit(digit.toString()) }
            }
            parent.addView(row)
        }

        if (!phone) {
            val row = newRow()
            when {
                signed -> addKey(row, "−", 1f) { commit("-") }
                decimal -> addKey(row, ".", 1f) { commit(".") }
                else -> addKeySpacer(row)
            }
            addKey(row, "0", 1f) { commit("0") }
            if (signed && decimal) {
                addKey(row, ".", 1f) { commit(".") }
            } else {
                addKeySpacer(row)
            }
            parent.addView(row)
        }
    }

    private fun addKeySpacer(row: LinearLayout) {
        row.addView(View(this), LinearLayout.LayoutParams(0, -1, 1f).apply {
            leftMargin = dp(2)
            rightMargin = dp(2)
        })
    }

    private fun addInputMethodPickerKey(row: LinearLayout, weight: Float) {
        addKey(row, "🌐", weight, accent = false) {
            (getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager)
                .showInputMethodPicker()
        }
    }

    private fun addLetterRow(parent: LinearLayout, letters: String, inset: Int = 0) {
        val row = newRow()
        row.setPadding(dp(inset), 0, dp(inset), 0)
        letters.forEach { letter ->
            addKey(row, letterLabel(letter), 1f) {
                typeLetter(letter)
            }
        }
        parent.addView(row)
    }

    private fun letterLabel(letter: Char): String {
        val uppercase = shiftState == ShiftState.LOCKED ||
            (shiftState == ShiftState.WORDS && capitalizeNextLetter) ||
            (shiftState == ShiftState.OFF && autoCapitalizeSentenceStart)
        return if (uppercase) letter.uppercaseChar().toString() else letter.toString()
    }

    private fun typeLetter(letter: Char) {
        val consumeOneShotShift = shiftState == ShiftState.WORDS
        val output = when (shiftState) {
            ShiftState.OFF -> letter.lowercaseChar()
            ShiftState.WORDS -> if (capitalizeNextLetter) letter.uppercaseChar() else letter.lowercaseChar()
            ShiftState.LOCKED -> letter.uppercaseChar()
        }.let { typed ->
            if (shiftState == ShiftState.OFF && autoCapitalizeSentenceStart) letter.uppercaseChar() else typed
        }
        typeChar(output)
        if (shiftState == ShiftState.WORDS) {
            shiftState = ShiftState.OFF
            capitalizeNextLetter = false
        }
        if (shiftState == ShiftState.OFF) autoCapitalizeSentenceStart = false
        if (consumeOneShotShift) refreshKeyboard() else refreshLetterKeyLabels(keyboardRoot)
    }

    private fun updateWordCapitalization(text: String) {
        if (text.isEmpty()) return
        text.forEach { char ->
            when {
                char.isLetterOrDigit() -> {
                    sentencePunctuationPending = false
                    autoCapitalizeSentenceStart = false
                }
                char == '.' || char == '!' || char == '?' -> sentencePunctuationPending = true
                char.isWhitespace() && sentencePunctuationPending -> {
                    autoCapitalizeSentenceStart = supportsSentenceCapitalization(currentInputEditorInfo)
                    sentencePunctuationPending = false
                }
                !char.isWhitespace() -> sentencePunctuationPending = false
            }
            if (shiftState == ShiftState.WORDS) {
                capitalizeNextLetter = !char.isLetterOrDigit() && char != '\u200D'
            }
        }
    }

    private fun supportsSentenceCapitalization(info: EditorInfo?): Boolean {
        if (info == null || isLiteralInput(info)) return false
        val variation = info.inputType and InputType.TYPE_MASK_VARIATION
        return info.inputType and InputType.TYPE_TEXT_FLAG_CAP_SENTENCES != 0 ||
            variation == InputType.TYPE_TEXT_VARIATION_SHORT_MESSAGE ||
            variation == InputType.TYPE_TEXT_VARIATION_LONG_MESSAGE
    }

    private fun refreshLetterKeyLabels(view: View?) {
        when (view) {
            is AccessibleKeyTextView -> {
                val letter = view.text?.toString()?.singleOrNull()?.lowercaseChar()
                if (letter != null && letter in 'a'..'z') view.text = letterLabel(letter)
            }
            is LinearLayout -> for (index in 0 until view.childCount) {
                refreshLetterKeyLabels(view.getChildAt(index))
            }
        }
    }

    private fun showKeyPreview(key: View, label: String) {
        if (label.length != 1 || !previewAllowed()) {
            hideKeyPreview()
            return
        }
        (keyboardRoot as? OverlayFilteringKeyboard)?.showKeyPreview(key, label)
    }

    private fun previewAllowed(): Boolean {
        val info = currentInputEditorInfo ?: return false
        return !isSensitiveInput(info) && !noPersonalizedLearningRequested(info)
    }

    private fun hideKeyPreview() {
        (keyboardRoot as? OverlayFilteringKeyboard)?.hideKeyPreview()
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun addKey(
        row: LinearLayout,
        label: String,
        weight: Float,
        accent: Boolean = false,
        onLongPress: (() -> Unit)? = null,
        repeatWhileHeld: Boolean = false,
        action: () -> Unit
    ) {
        val key = AccessibleKeyTextView(this, action).apply {
            text = label
            gravity = Gravity.CENTER
            textSize = if (label.length > 1) {
                if (isLandscape()) 11f else 13f
            } else {
                if (isLandscape()) 18f else 20f
            }
            typeface = if (accent) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
            setTextColor(if (accent) Color.WHITE else textColor())
            background = rounded(if (accent) 0xff5266d8.toInt() else keyColor(), 8)
            isClickable = true
            isFocusable = true
            isSoundEffectsEnabled = false
            isHapticFeedbackEnabled = false
            isLongClickable = onLongPress != null
            layoutParams = LinearLayout.LayoutParams(0, -1, weight).apply {
                leftMargin = dp(2)
                rightMargin = dp(2)
            }
            if (onLongPress != null) setOnLongClickListener { onLongPress(); true }
            if (!repeatWhileHeld) {
                setOnTouchListener { view, event ->
                    when (event.actionMasked) {
                        MotionEvent.ACTION_DOWN -> showKeyPreview(view, label)
                        MotionEvent.ACTION_MOVE -> {
                            val stillOnKey = event.x >= 0 && event.x < view.width &&
                                event.y >= 0 && event.y < view.height
                            if (stillOnKey) showKeyPreview(view, label) else hideKeyPreview()
                        }
                        MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> hideKeyPreview()
                    }
                    // Let View.onTouchEvent handle clicks and long-presses normally.
                    false
                }
            }
            if (repeatWhileHeld) {
                val repeatTarget = this
                val handler = Handler(Looper.getMainLooper())
                var repeatStartedAt = 0L
                val repeater = object : Runnable {
                    override fun run() {
                        val withinTimeLimit = SystemClock.uptimeMillis() - repeatStartedAt < MAX_BACKSPACE_HOLD_MS
                        if (repeatTarget.isAttachedToWindow && repeatTarget.isShown &&
                            repeatTarget.isPressed && withinTimeLimit) {
                            action()
                            handler.postDelayed(this, BACKSPACE_REPEAT_MS)
                        }
                    }
                }
                setOnTouchListener { view, event ->
                    when (event.actionMasked) {
                        MotionEvent.ACTION_DOWN -> {
                            hideKeyPreview()
                            view.isPressed = true
                            repeatStartedAt = SystemClock.uptimeMillis()
                            // Route the initial touch through performClick so accessibility
                            // services receive the same click action as a normal key tap.
                            view.performClick()
                            handler.postDelayed(repeater, BACKSPACE_INITIAL_DELAY_MS)
                            true
                        }
                        MotionEvent.ACTION_MOVE -> {
                            val stillOnKey = event.x >= 0 && event.x < view.width &&
                                event.y >= 0 && event.y < view.height
                            if (!stillOnKey) {
                                view.isPressed = false
                                handler.removeCallbacks(repeater)
                            }
                            true
                        }
                        MotionEvent.ACTION_UP,
                        MotionEvent.ACTION_CANCEL -> {
                            hideKeyPreview()
                            view.isPressed = false
                            handler.removeCallbacks(repeater)
                            true
                        }
                        else -> true
                    }
                }
                addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
                    override fun onViewAttachedToWindow(view: View) = Unit
                    override fun onViewDetachedFromWindow(view: View) {
                        view.isPressed = false
                        handler.removeCallbacks(repeater)
                    }
                })
            }
        }
        row.addView(key)
    }

    private fun typeChar(char: Char) {
        try {
            typeCharSafely(char)
        } catch (_: Exception) {
            finishComposition()
            runCatching { commit(char.toString()) }
        }
    }

    private fun typeCharSafely(char: Char) {
        val toneKey = char.lowercaseChar()
        if (compositionRawLength == 0 && mode != Mode.EN &&
            toneKey in (if (mode == Mode.VNI) VNI_TONE_KEYS else TELEX_TONE_KEYS)
        ) {
            restoreFinishedWordForTone()
        }
        if (mode == Mode.EN || !char.isLetterOrDigit() || !allowsVietnameseComposition(currentInputEditorInfo)) {
            finishComposition()
            commit(char.toString())
            return
        }
        val connection = currentInputConnection ?: return
        if (mode == Mode.TELEX && char.lowercaseChar() == 'z' && hasToneMark(compositionText)) {
            val untoned = stripToneMarks(compositionText)
            val start = compositionStart
            if (connection.setComposingText(untoned, 1)) {
                compositionRaw.fill('\u0000')
                compositionRawLength = minOf(untoned.length, MAX_COMPOSITION_CHARS)
                untoned.take(compositionRawLength).forEachIndexed { index, value -> compositionRaw[index] = value }
                compositionText = untoned
                if (start != null) {
                    compositionStart = start
                    rememberExpectedCompositionCursor(start + untoned.length)
                }
                return
            }
        }
        if (compositionRawLength == 0) {
            compositionStart = if (selectionStart >= 0 && selectionEnd >= 0) {
                minOf(selectionStart, selectionEnd)
            } else {
                null
            }
        }

        val repeatedTone = (toneKey in (if (mode == Mode.VNI) VNI_TONE_KEYS else TELEX_TONE_KEYS)) &&
            hasVniTone(compositionText, toneIndex(toneKey))
        if (repeatedTone) {
            // A repeated tone digit escapes composition: i33 -> i3, a11 -> a1.
            val escaped = if (mode == Mode.VNI) {
                stripToneMarks(compositionText) + char
            } else {
                currentCompositionRaw() + char
            }
            if (connection.setComposingText(escaped, 1)) {
                rememberExpectedCursorAfterText(escaped)
                connection.finishComposingText()
                rememberExpectedCursorAfterText(escaped)
            } else {
                if (connection.commitText(escaped, 1)) rememberExpectedCursorAfterText(escaped)
            }
            clearCompositionState()
            updateWordCapitalization(escaped)
            return
        }

        if (compositionRawLength >= MAX_COMPOSITION_CHARS) finishComposition()
        compositionRaw[compositionRawLength++] = char
        val output = convert(currentCompositionRaw(), mode)
        if (!connection.setComposingText(output, 1)) {
            // If an editor does not support composing text, preserve the produced text
            // and stop composing this word rather than reading the editor to recover it.
            if (connection.commitText(output, 1)) rememberExpectedCursorAfterText(output)
            clearCompositionState()
            updateWordCapitalization(output)
            return
        }
        compositionText = output
        val expectedCursor = compositionStart?.plus(output.length)
        if (expectedCursor != null) rememberExpectedCompositionCursor(expectedCursor)
        updateWordCapitalization(char.toString())
    }

    // Text fields use Vietnamese composition so search boxes with incomplete or unusual
    // variation metadata still work. Explicit password fields and non-text editors stay literal.
    private fun isSensitiveInput(info: EditorInfo?): Boolean {
        val editorInfo = info ?: return true
        return isLiteralInput(editorInfo) || noPersonalizedLearningRequested(editorInfo)
    }

    private fun isLiteralInput(info: EditorInfo?): Boolean {
        val editorInfo = info ?: return true
        val inputClass = editorInfo.inputType and InputType.TYPE_MASK_CLASS
        return inputClass != InputType.TYPE_CLASS_TEXT ||
            isTextPassword(editorInfo) || isEmailOrUriInput(editorInfo)
    }

    // Search and normal text compose; credentials, email addresses and URLs stay literal.
    private fun allowsVietnameseComposition(info: EditorInfo?): Boolean {
        val editorInfo = info ?: return false
        val inputClass = editorInfo.inputType and InputType.TYPE_MASK_CLASS
        return inputClass == InputType.TYPE_CLASS_TEXT &&
            !isTextPassword(editorInfo) && !isEmailOrUriInput(editorInfo)
    }

    private fun isAccessibilitySensitiveInput(info: EditorInfo?): Boolean {
        return isSensitiveInput(info)
    }

    private fun noPersonalizedLearningRequested(info: EditorInfo): Boolean =
        (info.imeOptions and EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING) != 0

    private fun isNumericOnlyInput(info: EditorInfo?): Boolean {
        val inputClass = info?.inputType?.and(InputType.TYPE_MASK_CLASS) ?: return false
        return inputClass == InputType.TYPE_CLASS_NUMBER || inputClass == InputType.TYPE_CLASS_PHONE
    }

    private fun allowsNumericPadOverride(info: EditorInfo?): Boolean =
        info != null &&
            (info.inputType and InputType.TYPE_MASK_CLASS) == InputType.TYPE_CLASS_TEXT &&
            !isTextPassword(info)

    private fun isTextPassword(info: EditorInfo): Boolean =
        (info.inputType and InputType.TYPE_MASK_VARIATION) in setOf(
            InputType.TYPE_TEXT_VARIATION_PASSWORD,
            InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD,
            InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD
        )

    private fun isEmailOrUriInput(info: EditorInfo): Boolean =
        (info.inputType and InputType.TYPE_MASK_VARIATION) in setOf(
            InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS,
            InputType.TYPE_TEXT_VARIATION_WEB_EMAIL_ADDRESS,
            InputType.TYPE_TEXT_VARIATION_URI
        )

    private fun rememberExpectedCompositionCursor(cursor: Int) {
        expectedCompositionCursors += cursor
        if (expectedCompositionCursors.size > MAX_PENDING_SELECTIONS) {
            expectedCompositionCursors.removeAt(0)
        }
    }

    private fun rememberAcknowledgedCompositionCursor(cursor: Int) {
        acknowledgedCompositionCursors += cursor
        if (acknowledgedCompositionCursors.size > MAX_PENDING_SELECTIONS) {
            acknowledgedCompositionCursors.removeAt(0)
        }
    }

    private fun rememberExpectedCursorAfterText(text: String) {
        val start = compositionStart ?: selectionStart.takeIf { it >= 0 }
        if (start != null) rememberExpectedCompositionCursor(start + text.length)
    }

    private fun stripToneMarks(word: String): String = buildString(word.length) {
        word.forEach { char ->
            val lowercase = char.lowercaseChar().toString()
            val baseVowel = vowelMarks.entries.firstOrNull { entry ->
                entry.value.drop(1).contains(lowercase)
            }?.key
            append(if (baseVowel == null) char else if (char.isUpperCase()) baseVowel.uppercaseChar() else baseVowel)
        }
    }

    private fun hasVniTone(word: String, tone: Int): Boolean =
        word.any { char -> vowelMarks.values.any { marks -> marks.getOrNull(tone) == char.toString() } }

    private fun hasToneMark(word: String): Boolean =
        word.any { char -> vowelMarks.values.any { marks -> marks.drop(1).contains(char.toString()) } }

    private fun deleteBackspace() {
        val connection = currentInputConnection ?: return
        if (compositionRawLength > 0) {
            val originalOutputLength = compositionText.length
            var output: String
            do {
                compositionRaw[--compositionRawLength] = '\u0000'
                output = convert(currentCompositionRaw(), mode)
            } while (compositionRawLength > 0 && output.length >= originalOutputLength)

            if (compositionRawLength == 0) {
                if (connection.setComposingText("", 1)) {
                    compositionStart?.let(::rememberExpectedCompositionCursor)
                }
                connection.finishComposingText()
                compositionStart?.let(::rememberExpectedCompositionCursor)
                clearCompositionState()
            } else {
                if (connection.setComposingText(output, 1)) {
                    compositionText = output
                    val expectedCursor = compositionStart?.plus(output.length)
                    if (expectedCursor != null) rememberExpectedCompositionCursor(expectedCursor)
                } else {
                    if (connection.commitText(output, 1)) rememberExpectedCursorAfterText(output)
                    clearCompositionState()
                }
            }
            return
        }
        connection.sendKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DEL))
        connection.sendKeyEvent(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_DEL))
    }

    private fun finishComposition() {
        val composingEnd = compositionStart?.plus(compositionText.length)
        if (composingEnd != null) {
            selectionStart = composingEnd
            selectionEnd = composingEnd
        }
        if (compositionRawLength > 0) {
            composingEnd?.let(::rememberExpectedCompositionCursor)
            runCatching { currentInputConnection?.finishComposingText() }
        }
        clearCompositionState()
    }

    private fun clearCompositionState() {
        compositionRaw.fill('\u0000')
        compositionRawLength = 0
        compositionText = ""
        compositionStart = null
    }

    private fun rememberFinishedWordBeforeSpace(text: String) {
        forgetFinishedWord()
        val start = compositionStart ?: return
        if (compositionRawLength == 0 || text.isEmpty()) return
        finishedWord = FinishedWord(
            raw = compositionRaw.copyOf(compositionRawLength),
            text = text,
            start = start
        )
    }

    private fun restoreFinishedWordForTone(): Boolean {
        val previous = finishedWord ?: return false
        if (selectionStart != previous.end || selectionEnd != previous.end) return false
        val connection = currentInputConnection ?: return false
        if (!connection.setComposingRegion(previous.start, previous.end)) return false
        rememberExpectedCompositionCursor(previous.end)
        if (!connection.setComposingText(previous.text, 1)) {
            connection.finishComposingText()
            rememberExpectedCompositionCursor(previous.end)
            return false
        }
        rememberExpectedCompositionCursor(previous.end)

        compositionRaw.fill('\u0000')
        previous.raw.copyInto(compositionRaw)
        compositionRawLength = previous.raw.size
        compositionText = previous.text
        compositionStart = previous.start
        rememberExpectedCompositionCursor(previous.end)
        forgetFinishedWord()
        return true
    }

    private fun forgetFinishedWord() {
        finishedWord?.raw?.fill('\u0000')
        finishedWord = null
    }

    private fun currentCompositionRaw() = String(compositionRaw, 0, compositionRawLength)

    private fun convert(raw: String, selectedMode: Mode): String {
        // Don't case-fold identifiers such as iPhone, GitHub or AbC123.
        val allLettersUppercase = raw.filter { it.isLetter() }.let { letters ->
            letters.isNotEmpty() && letters.all { it.isUpperCase() }
        }
        val composingUppercase = shiftState == ShiftState.LOCKED && allLettersUppercase
        if (raw.drop(1).any { it.isUpperCase() } && !composingUppercase) return raw
        val letters = raw.lowercase()
        var existingTone = 0
        val normalized = StringBuilder(letters.length)
        for (char in letters) {
            val accented = vowelMarks.entries.firstOrNull { entry ->
                entry.value.drop(1).contains(char.toString())
            }
            if (accented == null) {
                normalized.append(char)
            } else {
                normalized.append(accented.key)
                existingTone = accented.value.indexOf(char.toString())
            }
        }
        var text = normalized.toString()
        val inputLetters = raw.filter { it.isLetter() }
        val uppercaseIdentifier = inputLetters.length > 1 &&
            inputLetters.all { it.isUpperCase() } && !composingUppercase
        val toneKeys = if (selectedMode == Mode.TELEX) "sfrxj" else "12345"
        var requestedTone: Char? = null
        if (selectedMode == Mode.TELEX && text.isNotEmpty() && text.last() in toneKeys) {
            val candidate = text.dropLast(1)
            if (isPlausibleVietnameseSyllable(candidate)) {
                requestedTone = text.last()
                text = candidate
            }
        }
        // Allow the tone key before the final n in gìn, the common gi + tone + coda order.
        if (selectedMode == Mode.TELEX && requestedTone == null && text.startsWith("gi")) {
            val tonePosition = text.indexOfFirst { it in toneKeys }
            if (tonePosition == 2 && tonePosition < text.lastIndex) {
                val candidate = text.removeRange(tonePosition, tonePosition + 1)
                if (candidate.lastOrNull() in setOf('c', 'm', 'n', 'p', 't') &&
                    isPlausibleVietnameseSyllable(candidate)
                ) {
                    requestedTone = text[tonePosition]
                    text = candidate
                }
            }
        }

        if (selectedMode == Mode.TELEX) {
            if (text == "w") text = "ư"
            text = text.replace("dd", "đ")
            text = text.replace("aa", "â").replace("ee", "ê").replace("oo", "ô")
            text = text.replace("uow", "ươ")
            text = text.replace("aw", "ă").replace("ow", "ơ").replace("uw", "ư")
        } else {
            // VNI marks can be typed before the final consonant (tha61p) or
            // after the syllable (diem963). Parse each mark as it appears.
            if (!uppercaseIdentifier) {
                val literalDigitIndexes = vniLiteralDigitIndexes(text)
                val parsed = StringBuilder(text.length)
                for (index in text.indices) {
                    val char = text[index]
                    if (index in literalDigitIndexes) {
                        parsed.append(char)
                        continue
                    }
                    when (char) {
                        '9' -> {
                            val dIndex = parsed.indices.lastOrNull { parsed[it] == 'd' }
                            // Match VietTelex's key-by-key VNI behavior: 9 marks the
                            // preceding d immediately, even before the vowel is typed.
                            if (dIndex == null) {
                                parsed.append(char)
                            } else {
                                parsed.replace(dIndex, dIndex + 1, "đ")
                            }
                        }
                        '6', '7', '8' -> {
                            val targetIndex = when (char) {
                                '6' -> parsed.indices.lastOrNull { parsed[it] in "aeo" }
                                '7' -> parsed.indices.lastOrNull { parsed[it] in "ou" }
                                else -> parsed.indices.lastOrNull { parsed[it] == 'a' }
                            }
                            if (targetIndex == null || !isPlausibleVietnameseSyllable(parsed.toString())) {
                                parsed.append(char)
                            } else {
                                val original = parsed[targetIndex]
                                val shaped = when (char) {
                                    '6' -> when (original) { 'a' -> 'â'; 'e' -> 'ê'; else -> 'ô' }
                                    '7' -> if (original == 'o') 'ơ' else 'ư'
                                    else -> 'ă'
                                }
                                parsed.replace(targetIndex, targetIndex + 1, shaped.toString())
                            }
                        }
                        in '1'..'5' -> {
                            if (isPlausibleVietnameseSyllable(parsed.toString())) {
                                requestedTone = char
                            } else {
                                parsed.append(char)
                            }
                        }
                        else -> parsed.append(char)
                    }
                }
                text = parsed.toString()
            }
        }

        // A tone key is literal when there is no vowel to modify. In VNI, preserve
        // trailing digits on all-caps identifiers such as ABC1 or VCB2024.
        if (requestedTone != null && toneTargetIndex(text) < 0) {
            text += requestedTone
            requestedTone = null
        }
        val tone = requestedTone?.let(::toneIndex) ?: existingTone
        if (tone > 0) {
            val index = toneTargetIndex(text)
            if (index >= 0) {
                val vowel = text[index]
                text = text.substring(0, index) + vowelMarks.getValue(vowel)[tone] + text.substring(index + 1)
            }
        }
        return when {
            inputLetters.isNotEmpty() && inputLetters.all { it.isUpperCase() } -> text.uppercase()
            raw.firstOrNull()?.isUpperCase() == true -> text.replaceFirstChar { it.uppercase() }
            else -> text
        }
    }

    private fun vniLiteralDigitIndexes(text: String): Set<Int> {
        val literal = mutableSetOf<Int>()
        var start = 0
        while (start < text.length) {
            if (!text[start].isDigit()) {
                start++
                continue
            }
            var end = start + 1
            while (end < text.length && text[end].isDigit()) end++
            val run = text.substring(start, end)
            if ('0' in run || (run.length > 1 && run.all { it in '1'..'5' })) {
                for (index in start until end) literal += index
            }
            start = end
        }
        return literal
    }

    private fun isPlausibleVietnameseSyllable(candidate: String): Boolean {
        val word = candidate.lowercase()
        if (word.isEmpty() || word.none { it in vowelMarks }) return false

        val codas = listOf("ng", "nh", "ch", "c", "m", "n", "p", "t")
        val coda = codas.firstOrNull { word.endsWith(it) }.orEmpty()
        val withoutCoda = if (coda.isEmpty()) word else word.dropLast(coda.length)
        val onsets = listOf("ngh", "ch", "gh", "gi", "kh", "ng", "nh", "ph", "th", "tr", "qu",
            "b", "c", "d", "đ", "g", "h", "k", "l", "m", "n", "p", "q", "r", "s", "t", "v", "x")
        val onset = onsets.firstOrNull { withoutCoda.startsWith(it) }.orEmpty()
        val nucleus = withoutCoda.drop(onset.length)
        if (nucleus.isEmpty() && onset == "gi") {
            val giNucleus = withoutCoda.drop(1)
            return giNucleus.isNotEmpty() && giNucleus.all { it in vowelMarks }
        }
        return nucleus.isNotEmpty() && nucleus.all { it in vowelMarks }
    }

    private fun toneTargetIndex(text: String): Int {
        val vowels = text.indices.filter { text[it] in vowelMarks }
        if (vowels.isEmpty()) return -1

        val nucleus = if (vowels.size > 1 &&
            ((text.startsWith("qu") && vowels.first() == 1) ||
                (text.startsWith("gi") && vowels.first() == 1))) {
            vowels.drop(1)
        } else {
            vowels
        }
        if (nucleus.isEmpty()) return vowels.first()

        val shapedVowel = nucleus.lastOrNull { text[it] in "ăâêôơư" }
        if (shapedVowel != null) return shapedVowel
        if (nucleus.size == 2 && nucleus.last() < text.length - 1) return nucleus.last()
        return if (nucleus.size >= 3) nucleus[1] else nucleus.first()
    }

    private fun toneIndex(key: Char) = when (key) {
        's', '1' -> 1
        'f', '2' -> 2
        'r', '3' -> 3
        'x', '4' -> 4
        else -> 5
    }

    private fun commit(text: String) {
        if (text == " " && compositionRawLength > 0) {
            rememberFinishedWordBeforeSpace(compositionText)
        } else {
            forgetFinishedWord()
        }
        finishComposition()
        val connection = currentInputConnection
        if (connection?.commitText(text, 1) == true && selectionStart >= 0 && selectionStart == selectionEnd) {
            selectionStart += text.length
            selectionEnd = selectionStart
            rememberExpectedCompositionCursor(selectionStart)
        }
        updateWordCapitalization(text)
        refreshLetterKeyLabels(keyboardRoot)
    }

    private fun enter() {
        finishComposition()
        val connection = currentInputConnection ?: return
        val imeOptions = currentInputEditorInfo?.imeOptions ?: 0
        val action = imeOptions and EditorInfo.IME_MASK_ACTION
        val noEnterAction = imeOptions and EditorInfo.IME_FLAG_NO_ENTER_ACTION != 0
        if (noEnterAction || action == EditorInfo.IME_ACTION_NONE || action == EditorInfo.IME_ACTION_UNSPECIFIED) {
            if (connection.commitText("\n", 1) && selectionStart >= 0 && selectionStart == selectionEnd) {
                selectionStart++
                selectionEnd = selectionStart
                rememberExpectedCompositionCursor(selectionStart)
            }
            updateWordCapitalization("\n")
        } else {
            connection.performEditorAction(action)
            updateWordCapitalization("\n")
        }
        refreshLetterKeyLabels(keyboardRoot)
    }

    private companion object {
        const val MAX_COMPOSITION_CHARS = 12
        const val MAX_PENDING_SELECTIONS = 64
        const val VNI_TONE_KEYS = "12345"
        const val TELEX_TONE_KEYS = "sfrxj"
        const val BACKSPACE_INITIAL_DELAY_MS = 400L
        const val BACKSPACE_REPEAT_MS = 55L
        const val MAX_BACKSPACE_HOLD_MS = 10_000L
        const val PREFERENCES_NAME = "vietkey_settings"
        const val PREFERENCE_MODE = "input_mode"
        val vowelMarks = mapOf(
            'a' to listOf("a", "á", "à", "ả", "ã", "ạ"),
            'ă' to listOf("ă", "ắ", "ằ", "ẳ", "ẵ", "ặ"),
            'â' to listOf("â", "ấ", "ầ", "ẩ", "ẫ", "ậ"),
            'e' to listOf("e", "é", "è", "ẻ", "ẽ", "ẹ"),
            'ê' to listOf("ê", "ế", "ề", "ể", "ễ", "ệ"),
            'i' to listOf("i", "í", "ì", "ỉ", "ĩ", "ị"),
            'o' to listOf("o", "ó", "ò", "ỏ", "õ", "ọ"),
            'ô' to listOf("ô", "ố", "ồ", "ổ", "ỗ", "ộ"),
            'ơ' to listOf("ơ", "ớ", "ờ", "ở", "ỡ", "ợ"),
            'u' to listOf("u", "ú", "ù", "ủ", "ũ", "ụ"),
            'ư' to listOf("ư", "ứ", "ừ", "ử", "ữ", "ự"),
            'y' to listOf("y", "ý", "ỳ", "ỷ", "ỹ", "ỵ")
        )
    }
}





