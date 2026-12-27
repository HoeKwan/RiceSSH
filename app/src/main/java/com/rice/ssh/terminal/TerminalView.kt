package com.rice.ssh.terminal

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.text.InputType
import android.util.AttributeSet
import android.util.TypedValue
import android.view.GestureDetector
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import android.view.ViewConfiguration
import android.widget.OverScroller
import android.view.inputmethod.BaseInputConnection
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.view.inputmethod.InputConnection
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.roundToInt

/**
 * Custom Android view that renders a [TerminalEmulator] and handles touch, keyboard, and IME input.
 *
 * Drawing groups background runs, selected cells, text runs, decorations, the cursor, composing
 * text, selection cursor markers, and a scrollbar into a single canvas pass. Touch handling
 * supports inertial scrolling with rubber-band overscroll on the main screen, pinch zoom,
 * single-tap focus, long-press menus, and two-phase text selection. Input handling routes
 * hardware keys, soft-keyboard commits, and key-bar buttons into terminal byte sequences.
 */
class TerminalView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : View(context, attrs) {



    /** Emulator currently rendered and controlled by this view. */
    var emulator: TerminalEmulator? = null
        set(value) {
            field = value
            value?.onUpdate = { postInvalidateOnAnimation() }
            scrollPx = 0f
            scroller.forceFinished(true)
            requestLayoutInvalidate()
        }

    /** Resolved colour theme used for drawing. */
    var theme: TerminalTheme = TerminalTheme.byId(TerminalTheme.DEFAULT_ID).resolve(true)
        set(value) { field = value; paletteCache = IntArray(256) { value.paletteColor(it) }; postInvalidateOnAnimation() }

    /** TERM value used when encoding function-key sequences. */
    var terminalType: String = "linux"
    /** Whether Backspace emits BS rather than DEL. */
    var legacyBackspace: Boolean = false
    /**
     * When true, requests a normal text input type so OEM keyboards do not switch to a secure
     * password keyboard that blocks screenshots. Defaults to false to preserve the original
     * password-style input type that suppresses IME suggestions on standard keyboards.
     */
    var disableSecureKeyboard: Boolean = false
        set(value) {
            if (field == value) return
            field = value
            if (isAttachedToWindow) {
                val imm = context.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
                imm?.restartInput(this)
            }
        }


    /** User-configured cursor shape when remote style locking is disabled. */
    var cursorStyle: Int = TerminalCursorStyle.BLOCK
    /** Whether cursor blinking is enabled by the user. */
    var cursorBlinkEnabled: Boolean = true
    /** When true, ignores application-requested cursor shape and blink settings. */
    var lockCursorStyle: Boolean = false


    /** Preview mode that treats the view as focused for cursor rendering. */
    var demoMode: Boolean = false


    private var scrollPx = 0f
    private var dragRawPx = 0f
    private var isDragging = false
    private var flingStarted = false
    private val scroller = OverScroller(context)



    /** Receives encoded terminal input bytes. */
    var onInput: ((ByteArray) -> Unit)? = null
    /** Invoked on long press when no selection is active. */
    var onLongPress: (() -> Unit)? = null
    /** Invoked on single tap before focusing the terminal. */
    var onSingleTap: (() -> Unit)? = null
    /** Notifies selection activation and phase changes (1 placing start, 2 adjusting end). */
    var onSelectionChanged: ((active: Boolean, phase: Int) -> Unit)? = null
    /** Delivers the selected text when selection finishes. */
    var onSelectionComplete: ((String) -> Unit)? = null
    /** Invoked whenever scroll offset or scrollback availability changes. */
    var onScrolled: (() -> Unit)? = null
    /** Invoked with an accumulated pinch scale factor to change terminal font size. */
    var onPinchZoom: ((Float) -> Unit)? = null
    /** Enables two-finger pinch zoom gestures. */
    var pinchZoomEnabled: Boolean = true



    /** Reusable paint for glyph rendering with subpixel text positioning. */
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        isSubpixelText = true
    }
    /** Reusable fill paint for backgrounds, cursor, and selection markers. */
    private val rectPaint = Paint().apply { style = Paint.Style.FILL }
    /** Stroke paint used for hollow cursor rendering when unfocused or blinking off. */
    private val cursorOutlinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2f
    }
    /** Fill paint for selected cell ranges. */
    private val selectionPaint = Paint().apply { style = Paint.Style.FILL }
    /** Fill paint for the scrollback thumb. */
    private val scrollbarPaint = Paint().apply { style = Paint.Style.FILL }

    /** Cached ARGB values for all 256 ANSI palette indices. */
    private var paletteCache = IntArray(256) { theme.paletteColor(it) }
    /** Current terminal text size in pixels. */
    private var fontSizePx: Float = spToPx(8f)
    /** Content inset inside padding in pixels. */
    private var marginPx: Int = 0
    /** Measured cell width in pixels. */
    private var charWidth: Float = 1f
    /** Measured cell height in pixels. */
    private var charHeight: Float = 1f
    /** Distance from cell top to the text baseline in pixels. */
    private var baselineOffset: Float = 0f
    /** True when the active typeface renders monospace metrics for drawing runs. */
    private var isMonospace: Boolean = true
    /** Asset path of the selected font, or empty for the default font. */
    private var fontPath: String = ""
    /** Resolved typeface used for rendering. */
    private var baseTypeface: Typeface = Typeface.MONOSPACE

    /** Last column count known to the view. */
    private var cols = 0
    /** Last row count known to the view. */
    private var rows = 0



    /** Current cursor blink visibility phase. */
    private var blinkOn = true
    /** Timestamp of the last blink toggle in milliseconds. */
    private var lastBlinkAt = 0L
    /** Toggles cursor blink visibility and invalidates the view. */
    private val blinkRunnable = Runnable {
        blinkOn = !blinkOn
        lastBlinkAt = System.currentTimeMillis()
        invalidate()
    }

    /** Current IME composing text shown inline at the cursor. */
    private var composingText: String = ""


    /** Invoked when Ctrl or Alt latches are cleared so the key bar can update. */
    var onLatchChanged: (() -> Unit)? = null
    /** Whether Ctrl is latched for the next input. */
    var ctrlLatch: Boolean = false
    /** Whether Alt is latched for the next input. */
    var altLatch: Boolean = false

    /** Clears Ctrl and Alt latches and notifies the listener when either was set. */
    private fun clearLatches() {
        if (ctrlLatch || altLatch) {
            ctrlLatch = false
            altLatch = false
            onLatchChanged?.invoke()
        }
    }




    /** Selection state: 0 inactive, 1 choosing start, 2 adjusting end. */
    var selectionPhase: Int = 0
        private set
    /** Anchor line of the selection in absolute main-screen coordinates. */
    private var selStartLine = 0
    /** Anchor column of the selection. */
    private var selStartCol = 0
    /** Current end line of the selection. */
    private var selEndLine = 0
    /** Current end column of the selection. */
    private var selEndCol = 0
    /** Selection cursor line shown while placing the anchor. */
    private var selCursorLine = 0
    /** Selection cursor column shown while placing the anchor. */
    private var selCursorCol = 0

    /** Gesture detector for taps, long press, scrolling, and fling. */
    private val gestureDetector = GestureDetector(context, object : GestureDetector.SimpleOnGestureListener() {
        override fun onSingleTapUp(e: MotionEvent): Boolean {
            if (selectionPhase != 0) return true
            onSingleTap?.invoke()

            requestFocusSafe()
            return true
        }

        override fun onLongPress(e: MotionEvent) {
            if (selectionPhase != 0) return
            onLongPress?.invoke()
        }

        /** Tracks a drag on the main screen with rubber-band overscroll at both ends. */
        override fun onScroll(e1: MotionEvent?, e2: MotionEvent, distanceX: Float, distanceY: Float): Boolean {
            if (selectionPhase != 0) return false
            val emu = emulator ?: return false
            if (emu.isAltScreen()) return false
            val maxPx = maxScrollPx(emu)
            if (!isDragging) {
                isDragging = true
                flingStarted = false
                dragRawPx = rawFromScroll(scrollPx, maxPx)
            }


            dragRawPx += -distanceY
            val next = rubberBandScroll(dragRawPx, maxPx)
            if (next != scrollPx) {
                scrollPx = next
                onScrolled?.invoke()
                invalidate()
            }
            return true
        }

        /** Starts inertial fling scrolling or springs back when overscrolled. */
        override fun onFling(e1: MotionEvent?, e2: MotionEvent, velocityX: Float, velocityY: Float): Boolean {
            if (selectionPhase != 0) return false
            val emu = emulator ?: return false
            if (emu.isAltScreen()) return false
            val maxPx = maxScrollPx(emu)
            val minFling = ViewConfiguration.get(context).scaledMinimumFlingVelocity
            val outOfBounds = scrollPx < 0f || scrollPx > maxPx
            if (!outOfBounds && (maxPx <= 0f || abs(velocityY) < minFling)) return false
            scroller.forceFinished(true)
            val maxInt = maxPx.roundToInt()
            if (outOfBounds || maxPx <= 0f) {
                scroller.springBack(0, scrollPx.roundToInt(), 0, 0, 0, maxInt)
            } else {
                scroller.fling(
                    0,
                    scrollPx.roundToInt(),
                    0,
                    velocityY.roundToInt(),
                    0,
                    0,
                    0,
                    maxInt,
                    0,
                    maxOverscrollPx().roundToInt(),
                )
            }
            flingStarted = true
            isDragging = false
            postInvalidateOnAnimation()
            return true
        }

        override fun onDown(e: MotionEvent): Boolean = true
    })

    /** Maximum normal scroll offset in pixels for the emulator scrollback. */
    private fun maxScrollPx(emu: TerminalEmulator): Float {
        if (emu.isAltScreen()) return 0f
        return emu.scrollbackSize().coerceAtLeast(0) * charHeight.coerceAtLeast(1f)
    }

    /** Maximum rubber-band overscroll distance in pixels for the view height. */
    private fun maxOverscrollPx(): Float {
        val h = if (height > 0) height.toFloat() else resources.displayMetrics.heightPixels.toFloat()
        return (h * 0.055f).coerceIn(dp(24f), dp(64f))
    }


    /** Applies resistance to a raw scroll offset beyond the valid range. */
    private fun rubberBandScroll(raw: Float, maxPx: Float): Float {
        val limit = maxOverscrollPx()
        val resistance = 0.38f
        return when {
            raw < 0f -> -minOf(limit, -raw * resistance)
            raw > maxPx -> maxPx + minOf(limit, (raw - maxPx) * resistance)
            else -> raw
        }
    }

    /** Inverts rubber-band resistance when a new drag begins from an overscrolled position. */
    private fun rawFromScroll(scroll: Float, maxPx: Float): Float {
        val resistance = 0.38f
        return when {
            scroll < 0f -> scroll / resistance
            scroll > maxPx -> maxPx + (scroll - maxPx) / resistance
            else -> scroll
        }
    }

    /** Advances fling or spring-back animation and updates the scroll offset. */
    override fun computeScroll() {
        val emu = emulator
        if (emu != null && scroller.computeScrollOffset()) {
            val maxPx = maxScrollPx(emu)
            val limit = maxOverscrollPx()
            val next = scroller.currY.toFloat().coerceIn(-limit, maxPx + limit)
            if (next != scrollPx) {
                scrollPx = next
                onScrolled?.invoke()
                invalidate()
            }
            if (!scroller.isFinished) {
                postInvalidateOnAnimation()
            } else if (scrollPx < 0f || scrollPx > maxPx) {
                scroller.springBack(0, scrollPx.roundToInt(), 0, 0, 0, maxPx.roundToInt())
                postInvalidateOnAnimation()
            } else {
                flingStarted = false
            }
        } else if (emu == null) {
            flingStarted = false
        }
    }

    private var pinching = false
    /** Detects pinch zoom gestures and reports batched scale changes. */
    private val scaleDetector = ScaleGestureDetector(context, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
        private var accumulated = 1f

        override fun onScaleBegin(detector: ScaleGestureDetector): Boolean {
            if (!pinchZoomEnabled) return false
            accumulated = 1f
            return true
        }

        override fun onScale(detector: ScaleGestureDetector): Boolean {
            if (!pinchZoomEnabled) return false
            accumulated *= detector.scaleFactor
            if (accumulated >= 1.12f || accumulated <= 1f / 1.12f) {
                onPinchZoom?.invoke(accumulated)
                accumulated = 1f
            }
            return true
        }

        override fun onScaleEnd(detector: ScaleGestureDetector) {
            accumulated = 1f
        }
    })

    /** Configures focusability, default paints, and the initial typeface. */
    init {
        isFocusable = true
        isFocusableInTouchMode = true
        setBackgroundColor(theme.background)
        selectionPaint.color = 0x6681D4FA
        scrollbarPaint.color = 0x66FFFFFF
        updateTypeface()
    }



    /**
     * Applies display settings and invalidates layout.
     *
     * @param fontPath Asset path of the font to use.
     * @param fontSizeSp Text size in sp, clamped to 4..40.
     * @param marginPx Content margin in pixels.
     * @param newTheme Resolved theme palette.
     * @param cursorStyle Cursor shape preference.
     * @param cursorBlink Whether blinking is enabled.
     * @param lockCursorStyle Whether remote cursor style requests are ignored.
     */
    fun applySettings(
        fontPath: String,
        fontSizeSp: Int,
        marginPx: Int,
        newTheme: TerminalTheme,
        cursorStyle: Int = TerminalCursorStyle.BLOCK,
        cursorBlink: Boolean = true,
        lockCursorStyle: Boolean = false,
    ) {
        this.fontPath = fontPath
        this.fontSizePx = spToPx(fontSizeSp.toFloat().coerceIn(4f, 40f))
        this.marginPx = marginPx.coerceAtLeast(0)
        this.cursorStyle = cursorStyle
        this.cursorBlinkEnabled = cursorBlink
        this.lockCursorStyle = lockCursorStyle
        if (!cursorBlink) {
            removeCallbacks(blinkRunnable)
            blinkOn = true
        }
        updateTypeface()
        this.theme = newTheme
        setBackgroundColor(newTheme.background)
        requestLayoutInvalidate()
    }

    /** Requests a layout pass followed by an animated invalidation. */
    fun requestLayoutInvalidate() {
        requestLayout()
        postInvalidateOnAnimation()
    }

    /** Sends non-empty encoded bytes to [onInput] and scrolls back to the live prompt. */
    fun sendBytes(bytes: ByteArray) {
        if (bytes.isNotEmpty()) onInput?.invoke(bytes)
        scrollToBottomIfLive()
    }


    /** Encodes [text] with latched or active modifiers, clears latches, and sends it. */
    fun sendText(text: String) {
        if (text.isEmpty()) return
        val bytes = TerminalKeys.applyModifiers(text, ctrlLatch || isCtrlDown, altLatch)
        clearLatches()
        sendBytes(bytes)
    }

    /** Encodes and sends [key] using current terminal modes and modifier latches. */
    fun sendSpecialKey(key: SpecialKey, ctrl: Boolean = false, alt: Boolean = false) {
        val emu = emulator
        val bytes = TerminalKeys.sequence(
            key = key,
            appCursorKeys = emu?.appCursorKeys ?: false,
            terminalType = terminalType,
            legacyBackspace = legacyBackspace,
            ctrl = ctrl || ctrlLatch,
            alt = alt || altLatch,
        )
        clearLatches()
        sendBytes(bytes)
    }

    /** Stops scrolling animation and resets the scroll offset to the live bottom. */
    fun scrollToBottom() {
        scroller.forceFinished(true)
        if (scrollPx != 0f) {
            scrollPx = 0f
            onScrolled?.invoke()
            invalidate()
        }
    }

    /** True when the viewport is scrolled into scrollback history. */
    val isScrolledBack: Boolean get() = scrollPx > 0.5f

    /** Returns the full main-screen transcript, or an empty string without an emulator. */
    fun copyTranscript(): String = emulator?.transcript() ?: ""

    /** Aborts any active text selection and notifies listeners. */
    fun cancelSelection() {
        if (selectionPhase == 0) return
        selectionPhase = 0
        invalidate()
        onSelectionChanged?.invoke(false, 0)
    }

    /** Extracts currently selected text from the emulator, or an empty string when unavailable. */
    fun selectedText(): String {
        val emu = emulator ?: return ""
        return emu.textBetween(selStartLine, selStartCol, selEndLine, selEndCol)
    }



    /** Converts sp to pixels using display metrics. */
    private fun spToPx(sp: Float): Float = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, sp, resources.displayMetrics)
    /** Converts dp to pixels using display density. */
    private fun dp(v: Float): Float = v * resources.displayMetrics.density

    /** Loads the configured or fallback bundled font and recomputes cell metrics. */
    private fun updateTypeface() {
        baseTypeface = if (fontPath.isNotEmpty()) {
            try {
                Typeface.createFromAsset(context.assets, fontPath)
            } catch (_: Throwable) {
                Typeface.MONOSPACE
            }
        } else {


            try {
                Typeface.createFromAsset(context.assets, "fonts/DroidSansMono.otf")
            } catch (_: Throwable) {
                try {
                    Typeface.createFromAsset(context.assets, "fonts/RobotoMono.ttf")
                } catch (_: Throwable) {
                    Typeface.MONOSPACE
                }
            }
        }
        textPaint.typeface = baseTypeface
        updateMetrics()
    }

    /** Measures character cell width, height, baseline offset, and monospace suitability. */
    private fun updateMetrics() {
        textPaint.textSize = fontSizePx
        textPaint.textScaleX = 1f
        charWidth = textPaint.measureText("M").coerceAtLeast(1f)
        isMonospace = abs(textPaint.measureText("i") - charWidth) < 0.5f &&
            abs(textPaint.measureText(" ") - charWidth) < 0.5f
        val fm = textPaint.fontMetrics
        charHeight = ceil(fm.descent - fm.ascent + fm.leading).coerceAtLeast(1f)
        baselineOffset = -fm.ascent + (if (fm.leading > 0) fm.leading / 2f else 0f)
    }

    /**
     * Computes grid dimensions from measured size and resizes the emulator when needed.
     *
     * Rounds columns up when the fractional cell fits within half a character width. Adjusts
     * scroll offset when rows change so the live prompt remains visible after growth.
     */
    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
        val emu = emulator ?: return
        val availW = (measuredWidth - paddingLeft - paddingRight - marginPx * 2).coerceAtLeast(1)
        val availH = (measuredHeight - paddingTop - paddingBottom - marginPx * 2).coerceAtLeast(1)
        val exactCols = availW / charWidth
        var newCols = exactCols.toInt().coerceAtLeast(2)


        val roundedCols = exactCols.roundToInt()
        if (roundedCols > newCols && roundedCols * charWidth - availW <= charWidth * 0.5f) {
            newCols = roundedCols
        }
        val newRows = (availH / charHeight).toInt().coerceAtLeast(1)
        cols = newCols
        rows = newRows
        if (newCols != emu.cols || newRows != emu.rows) {
            val grewRows = newRows > emu.rows
            emu.resize(newCols, newRows)


            if (grewRows) {
                scroller.forceFinished(true)
                if (scrollPx != 0f) {
                    scrollPx = 0f
                    onScrolled?.invoke()
                }
            } else {
                val maxPx = maxScrollPx(emu)
                val clamped = scrollPx.coerceIn(0f, maxPx)
                if (clamped != scrollPx) {
                    scrollPx = clamped
                    scroller.forceFinished(true)
                    onScrolled?.invoke()
                }
            }
            invalidate()
        }
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
    }

    /** Stops cursor blink callbacks when the view leaves its window. */
    override fun onDetachedFromWindow() {
        removeCallbacks(blinkRunnable)
        super.onDetachedFromWindow()
    }



    /** Returns the absolute main-screen line index at the top of the viewport. */
    private fun topVisibleLine(emu: TerminalEmulator): Int {
        val total = emu.totalLines()
        val sb = emu.scrollbackSize()
        val scrolledLines = (scrollPx / charHeight.coerceAtLeast(1f)).roundToInt().coerceIn(0, sb)
        return (total - emu.rows - scrolledLines).coerceAtLeast(0)
    }

    /**
     * Renders the visible terminal content and overlays in one pass.
     *
     * Draws background runs, selection highlight, text and decorations, cursor shape, composing
     * text, selection markers, and scrollbar, then schedules cursor blink when appropriate.
     */
    override fun onDraw(canvas: Canvas) {
        val emu = emulator ?: return
        canvas.drawColor(theme.background)
        var shouldScheduleBlink = false
        synchronized(emu) {
            val colsNow = emu.cols
            val rowsNow = emu.rows
            if (colsNow != cols || rowsNow != rows) {
                cols = colsNow
                rows = rowsNow
            }
            val alt = emu.isAltScreen()
            val total = emu.totalLines()
            val sbNow = if (alt) 0 else emu.scrollbackSize().coerceAtLeast(0)
            val maxScroll = sbNow * charHeight
            val overLimit = maxOverscrollPx()
            if (scrollPx > maxScroll + overLimit) scrollPx = maxScroll + overLimit
            if (scrollPx < -overLimit) scrollPx = -overLimit


            val contentTopPx = if (alt) 0f else (total * charHeight - rowsNow * charHeight - scrollPx)
            val firstLine = if (alt) 0 else floor(contentTopPx / charHeight).toInt().coerceAtLeast(0)
            val shiftPx = if (alt) 0f else contentTopPx - firstLine * charHeight
            val topAbs = firstLine

            val left = paddingLeft + marginPx
            val top = paddingTop + marginPx
            val bgColor = theme.background
            val fgDefault = theme.foreground


            val selActive = selectionPhase != 0 && !alt
            val sLine = if (selectionPhase == 2) minOf(selStartLine, selEndLine) else selCursorLine
            val sLineEnd = if (selectionPhase == 2) maxOf(selStartLine, selEndLine) else selCursorLine
            val sColStart = if (selectionPhase == 2 && selEndLine < selStartLine) selEndCol else selStartCol
            val sColEnd = if (selectionPhase == 2) (if (selEndLine < selStartLine) selStartCol else selEndCol) else selCursorCol

            val cursor = emu.cursor()
            val cursorOnLive = !alt && scrollPx <= 0.5f

            canvas.save()
            canvas.clipRect(0f, top.toFloat(), width.toFloat(), top + rowsNow * charHeight)
            val slots = if (alt) rowsNow else rowsNow + 1
            for (slot in 0 until slots) {
                val line: TerminalLine? = if (alt) {
                    if (slot >= rowsNow) null else emu.activeLineAt(slot)
                } else {
                    emu.mainLineAt(firstLine + slot)
                }
                val yTop = top + slot * charHeight - shiftPx
                val baseline = yTop + baselineOffset
                if (line == null) continue


                var x = 0
                while (x < colsNow) {
                    val bg = resolveBg(line, x)
                    if (bg != bgColor) {
                        var runEnd = x + 1
                        while (runEnd < colsNow && resolveBg(line, runEnd) == bg) runEnd++
                        rectPaint.color = bg
                        canvas.drawRect(left + x * charWidth, yTop, left + runEnd * charWidth, yTop + charHeight, rectPaint)
                        x = runEnd
                    } else x++
                }

                if (selActive && !alt) {
                    val absLine = firstLine + slot
                    if (absLine in sLine..sLineEnd) {
                        val from = if (absLine == sLine) sColStart else 0
                        val to = if (absLine == sLineEnd) sColEnd else colsNow - 1
                        if (to >= from) {
                            canvas.drawRect(
                                left + from * charWidth, yTop,
                                left + (to + 1) * charWidth, yTop + charHeight,
                                selectionPaint,
                            )
                        }
                    }
                }


                var cx = 0
                while (cx < colsNow) {
                    val cp = line.chars[cx]
                    if (cp == 0) { cx++; continue }
                    if (cp == ' '.code) { cx++; continue }
                    val flags = line.flags[cx]
                    if ((flags and TermFlags.HIDDEN) != 0) { cx++; continue }
                    val wide = TerminalLine.isWideBmp(cp)
                    val fg = resolveFg(line, cx)
                    if (wide) {
                        val str = String(Character.toChars(cp))
                        configureTextPaint(fg, flags, bgColor)
                        val measured = textPaint.measureText(str)
                        val target = charWidth * 2
                        textPaint.textScaleX = if (measured > 0 && abs(measured - target) > 0.5f) target / measured else 1f
                        canvas.drawText(str, left + cx * charWidth, baseline, textPaint)
                        textPaint.textScaleX = 1f
                        drawDecorations(canvas, fg, flags, left + cx * charWidth, yTop, target, baseline)
                        cx += 2
                        continue
                    }
                    if (isMonospace) {

                        val runStart = cx
                        val sb = StringBuilder()
                        sb.appendCodePoint(cp)
                        var j = cx + 1
                        while (j < colsNow) {
                            val cp2 = line.chars[j]
                            if (cp2 == 0 || cp2 == ' '.code) break
                            if (TerminalLine.isWideBmp(cp2)) break
                            if (line.flags[j] != flags) break
                            if (resolveFg(line, j) != fg) break
                            sb.appendCodePoint(cp2)
                            j++
                        }
                        val runChars = j - runStart
                        configureTextPaint(fg, flags, bgColor)
                        canvas.drawText(sb.toString(), left + runStart * charWidth, baseline, textPaint)
                        if ((flags and (TermFlags.UNDERLINE or TermFlags.STRIKE)) != 0) {
                            drawDecorations(canvas, fg, flags, left + runStart * charWidth, yTop, runChars * charWidth, baseline)
                        }
                        cx = j
                    } else {

                        val str = String(Character.toChars(cp))
                        val target = charWidth
                        configureTextPaint(fg, flags, bgColor)
                        val measured = textPaint.measureText(str)
                        textPaint.textScaleX = if (measured > 0f) target / measured else 1f
                        canvas.drawText(str, left + cx * charWidth, baseline, textPaint)
                        textPaint.textScaleX = 1f
                        drawDecorations(canvas, fg, flags, left + cx * charWidth, yTop, target, baseline)
                        cx++
                    }
                }
            }
            canvas.restore()


            val showCursor = emu.isCursorVisible() && cursorOnLive && selectionPhase == 0
            val remoteActive = !lockCursorStyle && emu.remoteCursorStyle != TerminalCursorStyle.REMOTE_UNSET
            val effectiveCursorStyle = if (remoteActive) emu.remoteCursorStyle else cursorStyle
            val blinkAllowed = cursorBlinkEnabled && emu.cursorBlink &&
                (lockCursorStyle || !remoteActive || emu.remoteCursorBlink)
            shouldScheduleBlink = blinkAllowed
            if (showCursor) {
                val cx = cursor.first.coerceIn(0, colsNow - 1)
                val cy = cursor.second.coerceIn(0, rowsNow - 1)
                val xLeft = left + cx * charWidth
                val cursorSlot = if (alt) cy else (sbNow + cy) - firstLine
                val yTop = top + cursorSlot * charHeight - shiftPx
                val focused = isFocused || demoMode
                val filled = focused && (!blinkAllowed || blinkOn)
                if (filled) {
                    rectPaint.color = theme.cursor
                    when (effectiveCursorStyle) {
                        TerminalCursorStyle.UNDERLINE -> {
                            val thickness = dp(2.5f).coerceAtLeast(2f)
                            canvas.drawRect(
                                xLeft, yTop + charHeight - thickness,
                                xLeft + charWidth, yTop + charHeight,
                                rectPaint,
                            )
                        }
                        TerminalCursorStyle.BAR -> {
                            val barWidth = (charWidth * 0.18f).coerceAtLeast(dp(2f))
                            canvas.drawRect(
                                xLeft, yTop,
                                xLeft + barWidth, yTop + charHeight,
                                rectPaint,
                            )
                        }
                        else -> {
                            canvas.drawRect(xLeft, yTop, xLeft + charWidth, yTop + charHeight, rectPaint)

                            val line = emu.activeLineAt(cy)
                            if (line != null && cx < colsNow) {
                                val cp = line.chars[cx]
                                if (cp != 0 && cp != ' '.code) {
                                    val str = String(Character.toChars(cp))
                                    textPaint.color = bgColor
                                    textPaint.isFakeBoldText = false
                                    textPaint.textSkewX = 0f
                                    textPaint.textScaleX = 1f
                                    val measured = textPaint.measureText(str)
                                    val target = charWidth * if (TerminalLine.isWideBmp(cp)) 2 else 1
                                    textPaint.textScaleX = if (measured > 0 && measured > target) target / measured else 1f
                                    canvas.drawText(str, xLeft, yTop + baselineOffset, textPaint)
                                    textPaint.textScaleX = 1f
                                }
                            }
                        }
                    }
                } else {
                    cursorOutlinePaint.color = theme.cursor
                    when (effectiveCursorStyle) {
                        TerminalCursorStyle.UNDERLINE -> {
                            val thickness = dp(2.5f).coerceAtLeast(2f)
                            canvas.drawRect(
                                xLeft + 1f,
                                yTop + charHeight - thickness + 1f,
                                xLeft + charWidth - 1f,
                                yTop + charHeight - 1f,
                                cursorOutlinePaint,
                            )
                        }
                        TerminalCursorStyle.BAR -> {
                            val barWidth = (charWidth * 0.18f).coerceAtLeast(dp(2f))
                            canvas.drawRect(
                                xLeft + 1f,
                                yTop + 1f,
                                xLeft + barWidth.coerceAtLeast(4f) - 1f,
                                yTop + charHeight - 1f,
                                cursorOutlinePaint,
                            )
                        }
                        else -> canvas.drawRect(
                            xLeft + 1f,
                            yTop + 1f,
                            xLeft + charWidth - 1f,
                            yTop + charHeight - 1f,
                            cursorOutlinePaint,
                        )
                    }
                }
            }


            if (composingText.isNotEmpty() && cursorOnLive) {
                val xLeft = left + cursor.first.coerceIn(0, colsNow - 1) * charWidth
                val yTop = top + cursor.second.coerceIn(0, rowsNow - 1) * charHeight
                rectPaint.color = theme.background
                val w = textPaint.measureText(composingText)
                canvas.drawRect(xLeft, yTop, xLeft + w + 4, yTop + charHeight, rectPaint)
                textPaint.color = theme.foreground
                textPaint.isFakeBoldText = false
                textPaint.textSkewX = 0f
                canvas.drawText(composingText, xLeft + 2, yTop + baselineOffset, textPaint)
                canvas.drawRect(xLeft, yTop + charHeight - 3f, xLeft + w + 2, yTop + charHeight, rectPaint.apply { color = theme.cursor })
            }


            if (selectionPhase != 0 && !alt) {
                val row = selCursorLine - firstLine
                if (row in 0 until rowsNow) {
                    val xLeft = left + selCursorCol * charWidth
                    val yTop = top + row * charHeight - shiftPx
                    rectPaint.color = if (selectionPhase == 1) 0xFFFF5252.toInt() else 0xFF4CAF50.toInt()
                    canvas.drawRect(xLeft, yTop, xLeft + charWidth, yTop + charHeight, rectPaint)
                }
            }


            if (!alt && maxScroll > 0f) {
                val trackH = rowsNow * charHeight
                val thumbH = (trackH * rowsNow / total).coerceAtLeast(charHeight)
                val scrollRatio = 1f - (scrollPx / maxScroll).coerceIn(0f, 1f)
                val thumbTop = top + (trackH - thumbH) * scrollRatio
                canvas.drawRoundRect(
                    RectF(width - dp(6f), thumbTop, width - dp(2f), thumbTop + thumbH),
                    dp(2f), dp(2f), scrollbarPaint,
                )
            }
        }


        if ((isFocused || demoMode) && shouldScheduleBlink && selectionPhase == 0) {
            val now = System.currentTimeMillis()
            val delay = 500L - (now - lastBlinkAt) % 500L
            removeCallbacks(blinkRunnable)
            postDelayed(blinkRunnable, delay)
        } else {
            removeCallbacks(blinkRunnable)
            blinkOn = true
        }
    }

    /** Draws underline and strikethrough decorations for a text run. */
    private fun drawDecorations(canvas: Canvas, fg: Int, flags: Int, left: Float, top: Float, width: Float, baseline: Float) {
        if ((flags and TermFlags.UNDERLINE) != 0) {
            val p = rectPaint
            p.color = fg
            val y = top + charHeight - 2f
            canvas.drawRect(left, y, left + width, y + 1.5f, p)
        }
        if ((flags and TermFlags.STRIKE) != 0) {
            val p = rectPaint
            p.color = fg
            val y = baseline - charHeight * 0.3f
            canvas.drawRect(left, y, left + width, y + 1.5f, p)
        }
    }

    /** Configures text paint colour, bold, italic, and dim blending for a cell run. */
    private fun configureTextPaint(fg: Int, flags: Int, bg: Int) {
        var color = fg
        if ((flags and TermFlags.DIM) != 0) color = blend(color, bg, 0.55f)
        textPaint.color = color
        textPaint.isFakeBoldText = (flags and TermFlags.BOLD) != 0
        textPaint.textSkewX = if ((flags and TermFlags.ITALIC) != 0) -0.25f else 0f
        textPaint.textScaleX = 1f
    }

    /** Blends foreground toward background by [ratio] for dim text. */
    private fun blend(fg: Int, bg: Int, ratio: Float): Int {
        val r = (Color.red(fg) * ratio + Color.red(bg) * (1 - ratio)).toInt()
        val g = (Color.green(fg) * ratio + Color.green(bg) * (1 - ratio)).toInt()
        val b = (Color.blue(fg) * ratio + Color.blue(bg) * (1 - ratio)).toInt()
        return Color.rgb(r, g, b)
    }

    /** Resolves a cell background colour, honouring inverse video. */
    private fun resolveBg(line: TerminalLine, x: Int): Int {
        val raw = line.bg[x]
        val flags = line.flags[x]
        val base = if (TermColor.isDefault(raw)) theme.background else resolvePacked(raw)
        return if ((flags and TermFlags.INVERSE) != 0) {
            resolveFgRaw(line.fg[x], flags and TermFlags.BOLD.inv())
        } else base
    }

    /** Resolves a cell foreground colour, honouring inverse video. */
    private fun resolveFg(line: TerminalLine, x: Int): Int {
        val raw = line.fg[x]
        val flags = line.flags[x]
        if ((flags and TermFlags.INVERSE) != 0) {
            val b = if (TermColor.isDefault(line.bg[x])) theme.background else resolvePacked(line.bg[x])
            return b
        }
        return resolveFgRaw(raw, flags)
    }

    /** Resolves a packed foreground colour, promoting bold palette colours 0..7 to bright variants. */
    private fun resolveFgRaw(raw: Int, flags: Int): Int {
        if (TermColor.isDefault(raw)) return theme.foreground
        var idx = raw

        if ((flags and TermFlags.BOLD) != 0 && TermColor.isPalette(raw) && raw in 0..7) {
            idx = raw + 8
        }
        return resolvePacked(idx)
    }

    /** Converts a packed colour value to opaque ARGB using the current theme palette. */
    private fun resolvePacked(color: Int): Int = when {
        TermColor.isDefault(color) -> theme.foreground
        TermColor.isRgb(color) -> 0xFF000000.toInt() or (color and 0x00FFFFFF)
        else -> paletteCache[color and 0xFF]
    }



    private var lastTouchRow = 0
    private var lastTouchCol = 0

    /** Handles pinch zoom, selection gestures, drag scrolling, taps, and flings. */
    override fun onTouchEvent(event: MotionEvent): Boolean {
        val emu = emulator ?: return super.onTouchEvent(event)
        val left = paddingLeft + marginPx
        val top = paddingTop + marginPx
        if (selectionPhase == 0) {
            scaleDetector.onTouchEvent(event)
            if (event.pointerCount > 1 || scaleDetector.isInProgress || pinching) {
                if (event.pointerCount > 1) pinching = true
                if (event.actionMasked == MotionEvent.ACTION_UP || event.actionMasked == MotionEvent.ACTION_CANCEL) {
                    pinching = false
                    val cancel = MotionEvent.obtain(event).apply { action = MotionEvent.ACTION_CANCEL }
                    gestureDetector.onTouchEvent(cancel)
                    cancel.recycle()
                }
                return true
            }
        }
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                scroller.forceFinished(true)
                lastTouchCol = ((event.x - left) / charWidth).toInt().coerceAtLeast(0)
                lastTouchRow = ((event.y - top) / charHeight).toInt().coerceAtLeast(0)
            }
            MotionEvent.ACTION_UP -> {
                if (selectionPhase == 1) {
                    updateSelectionCursor(event, emu)
                    selStartLine = selCursorLine
                    selStartCol = selCursorCol
                    selEndLine = selCursorLine
                    selEndCol = selCursorCol
                    selectionPhase = 2
                    onSelectionChanged?.invoke(true, 2)
                    invalidate()
                    return true
                } else if (selectionPhase == 2) {
                    updateSelectionCursor(event, emu)
                    selEndLine = selCursorLine
                    selEndCol = selCursorCol
                    val text = selectedText()
                    selectionPhase = 0
                    invalidate()
                    onSelectionChanged?.invoke(false, 0)
                    onSelectionComplete?.invoke(text)
                    return true
                }
            }
        }
        if (selectionPhase != 0) {
            if (event.actionMasked == MotionEvent.ACTION_MOVE || event.actionMasked == MotionEvent.ACTION_DOWN) {
                updateSelectionCursor(event, emu)
                if (selectionPhase == 2) {
                    selEndLine = selCursorLine
                    selEndCol = selCursorCol
                }
                invalidate()
            }
            return true
        }
        val handled = gestureDetector.onTouchEvent(event)
        val action = event.actionMasked
        if (action == MotionEvent.ACTION_DOWN) {
            scroller.forceFinished(true)
            isDragging = false
            flingStarted = false

            if (!isFocused) requestFocus()
            super.onTouchEvent(event)
            return true
        }
        if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
            if (isDragging) {
                isDragging = false
                if (!flingStarted && !emu.isAltScreen()) {
                    val maxPx = maxScrollPx(emu)
                    if (scrollPx < 0f || scrollPx > maxPx) {
                        scroller.forceFinished(true)
                        scroller.springBack(0, scrollPx.roundToInt(), 0, 0, 0, maxPx.roundToInt())
                        postInvalidateOnAnimation()
                    }
                }
            }
        }
        return handled || super.onTouchEvent(event)
    }

    /** Maps a touch point to an absolute main-screen cell for selection. */
    private fun updateSelectionCursor(event: MotionEvent, emu: TerminalEmulator) {
        val left = paddingLeft + marginPx
        val top = paddingTop + marginPx
        val total = emu.totalLines()
        val sb = emu.scrollbackSize()
        val scrolled = (scrollPx / charHeight.coerceAtLeast(1f)).roundToInt().coerceIn(0, sb)
        val topAbs = (total - emu.rows - scrolled).coerceAtLeast(0)
        val row = ((event.y - top) / charHeight).toInt().coerceIn(0, emu.rows - 1)
        val col = ((event.x - left) / charWidth).toInt().coerceIn(0, emu.cols - 1)
        selCursorLine = (topAbs + row).coerceIn(topAbs, topAbs + emu.rows - 1)
        selCursorCol = col
    }

    /** Focuses the view and restarts IME input so the soft keyboard appears. */
    private fun requestFocusSafe() {
        if (!isFocused) requestFocus()
        try {
            val imm = context.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager


            imm.restartInput(this)
            imm.showSoftInput(this, InputMethodManager.SHOW_IMPLICIT)
        } catch (_: Throwable) {
        }
    }

    /** Reports that the view accepts text input from the IME. */
    override fun onCheckIsTextEditor(): Boolean = true


    /** Hides the soft keyboard for this view. */
    fun hideSoftKeyboard() {
        try {
            val imm = context.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
            imm.hideSoftInputFromWindow(windowToken, 0)
        } catch (_: Throwable) {
        }
    }


    /** Focuses the view if needed and requests the soft keyboard. */
    fun showSoftKeyboard() {
        try {
            val gained = !isFocused
            if (gained) requestFocus()
            val imm = context.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
            if (gained) imm.restartInput(this)
            imm.showSoftInput(this, InputMethodManager.SHOW_IMPLICIT)
        } catch (_: Throwable) {
        }
    }

    /** Scrolls to the live bottom after sending input. */
    private fun scrollToBottomIfLive() {

        scrollToBottom()
    }



    /** Reserved hardware Ctrl state; key events carry Ctrl directly. */
    private val isCtrlDown: Boolean
        get() = false

    /** Routes hardware key presses through special-key and character handling. */
    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        val emu = emulator ?: return super.onKeyDown(keyCode, event)
        val ctrl = event.isCtrlPressed
        val alt = event.isAltPressed
        val handled = handleHardwareKey(keyCode, event, ctrl, alt)
        if (handled) return true
        return super.onKeyDown(keyCode, event)
    }

    /** Maps Android key codes to terminal special keys or modified Unicode input. */
    private fun handleHardwareKey(keyCode: Int, event: KeyEvent, ctrl: Boolean, alt: Boolean): Boolean {
        val special: SpecialKey? = when (keyCode) {
            KeyEvent.KEYCODE_ESCAPE -> SpecialKey.ESC
            KeyEvent.KEYCODE_TAB -> SpecialKey.TAB
            KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER -> SpecialKey.ENTER
            KeyEvent.KEYCODE_DEL -> SpecialKey.BACKSPACE
            KeyEvent.KEYCODE_FORWARD_DEL -> SpecialKey.DELETE
            KeyEvent.KEYCODE_DPAD_UP -> SpecialKey.UP
            KeyEvent.KEYCODE_DPAD_DOWN -> SpecialKey.DOWN
            KeyEvent.KEYCODE_DPAD_LEFT -> SpecialKey.LEFT
            KeyEvent.KEYCODE_DPAD_RIGHT -> SpecialKey.RIGHT
            KeyEvent.KEYCODE_MOVE_HOME -> SpecialKey.HOME
            KeyEvent.KEYCODE_MOVE_END -> SpecialKey.END
            KeyEvent.KEYCODE_PAGE_UP -> SpecialKey.PAGE_UP
            KeyEvent.KEYCODE_PAGE_DOWN -> SpecialKey.PAGE_DOWN
            KeyEvent.KEYCODE_INSERT -> SpecialKey.INSERT
            KeyEvent.KEYCODE_F1 -> SpecialKey.F1
            KeyEvent.KEYCODE_F2 -> SpecialKey.F2
            KeyEvent.KEYCODE_F3 -> SpecialKey.F3
            KeyEvent.KEYCODE_F4 -> SpecialKey.F4
            KeyEvent.KEYCODE_F5 -> SpecialKey.F5
            KeyEvent.KEYCODE_F6 -> SpecialKey.F6
            KeyEvent.KEYCODE_F7 -> SpecialKey.F7
            KeyEvent.KEYCODE_F8 -> SpecialKey.F8
            KeyEvent.KEYCODE_F9 -> SpecialKey.F9
            KeyEvent.KEYCODE_F10 -> SpecialKey.F10
            KeyEvent.KEYCODE_F11 -> SpecialKey.F11
            KeyEvent.KEYCODE_F12 -> SpecialKey.F12
            else -> null
        }
        if (special != null) {
            sendSpecialKey(special, ctrl = ctrl, alt = alt)
            return true
        }
        if (keyCode == KeyEvent.KEYCODE_VOLUME_UP || keyCode == KeyEvent.KEYCODE_VOLUME_DOWN) return false
        if (event.action == KeyEvent.ACTION_DOWN) {
            val cp = event.getUnicodeChar(event.metaState and (KeyEvent.META_CTRL_MASK or KeyEvent.META_ALT_MASK or KeyEvent.META_META_MASK).inv())
            if (cp != 0) {
                val text = String(Character.toChars(cp))
                val effCtrl = ctrl || ctrlLatch
                val effAlt = alt || altLatch
                val bytes = TerminalKeys.applyModifiers(text, effCtrl, effAlt)
                clearLatches()
                sendBytes(bytes)
                return true
            }
        }
        return false
    }

    /** Creates an input connection configured for raw terminal text without suggestions. */
    override fun onCreateInputConnection(outAttrs: EditorInfo): InputConnection {
        val variation = if (disableSecureKeyboard) {
            InputType.TYPE_TEXT_VARIATION_NORMAL
        } else {
            InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
        }
        outAttrs.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS or variation
        outAttrs.imeOptions = EditorInfo.IME_ACTION_NONE or EditorInfo.IME_FLAG_NO_EXTRACT_UI or EditorInfo.IME_FLAG_NO_ENTER_ACTION
        return TerminalInputConnection()
    }

    /** Input connection translating IME commits, composing text, deletes, and key events into terminal input. */
    private inner class TerminalInputConnection : BaseInputConnection(this@TerminalView, false) {
        /** Commits composed or pasted text as terminal input. */
        override fun commitText(text: CharSequence?, newCursorPosition: Int): Boolean {
            if (text != null) {
                composingText = ""
                sendText(text.toString())
            }
            invalidate()
            return true
        }

        /** Replaces text by sending the replacement as terminal input. */
        override fun replaceText(
            start: Int,
            end: Int,
            text: CharSequence,
            newCursorPosition: Int,
            textAttribute: android.view.inputmethod.TextAttribute?,
        ): Boolean {
            composingText = ""
            sendText(text.toString())
            invalidate()
            return true
        }

        /** Stores composing text for inline preview without sending it to the shell. */
        override fun setComposingText(text: CharSequence?, newCursorPosition: Int): Boolean {
            composingText = text?.toString() ?: ""
            invalidate()
            return true
        }

        /** Sends any pending composing text on completion. */
        override fun finishComposingText(): Boolean {
            if (composingText.isNotEmpty()) {
                val pending = composingText
                composingText = ""
                sendText(pending)
            }
            invalidate()
            return true
        }

        /** Deletes composing text locally or sends Backspace keys to the shell. */
        override fun deleteSurroundingText(beforeLength: Int, afterLength: Int): Boolean {
            if (composingText.isNotEmpty()) {
                composingText = ""
                invalidate()
                return true
            }
            repeat(beforeLength.coerceAtLeast(0)) {
                sendSpecialKey(SpecialKey.BACKSPACE)
            }
            return true
        }

        /** Dispatches key events through hardware handling or Unicode characters. */
        override fun sendKeyEvent(event: KeyEvent?): Boolean {
            if (event == null) return false
            if (event.action == KeyEvent.ACTION_DOWN) {
                if (composingText.isNotEmpty()) {
                    composingText = ""
                    invalidate()
                }
                val ctrl = event.isCtrlPressed
                val alt = event.isAltPressed
                if (handleHardwareKey(event.keyCode, event, ctrl, alt)) return true
                val cp = event.unicodeChar
                if (cp != 0) {
                    sendText(String(Character.toChars(cp)))
                    return true
                }
            }
            return super.sendKeyEvent(event)
        }
    }
}

/** Cursor shape constants shared by user settings and remote DECSCUSR requests. */
object TerminalCursorStyle {
    /** Filled or outlined rectangular cell cursor. */
    const val BLOCK = 0
    /** Underline cursor at the bottom of the cell. */
    const val UNDERLINE = 1
    /** Vertical bar cursor at the left of the cell. */
    const val BAR = 2


    /** Sentinel indicating no remote cursor style has been requested. */
    const val REMOTE_UNSET = -1
}
