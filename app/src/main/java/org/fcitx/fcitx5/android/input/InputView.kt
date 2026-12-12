/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2025 Fcitx5 for Android Contributors
 */

package org.fcitx.fcitx5.android.input

import android.annotation.SuppressLint
import android.content.res.Configuration
import android.graphics.Point
import android.graphics.Rect
import android.graphics.Region
import android.graphics.drawable.GradientDrawable
import android.inputmethodservice.InputMethodService.Insets
import android.os.Build
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InlineSuggestionsResponse
import android.widget.ImageView
import android.widget.OverScroller
import androidx.annotation.Keep
import androidx.annotation.RequiresApi
import androidx.constraintlayout.widget.ConstraintLayout
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.updateLayoutParams
import org.fcitx.fcitx5.android.core.CapabilityFlags
import org.fcitx.fcitx5.android.core.FcitxEvent
import org.fcitx.fcitx5.android.daemon.FcitxConnection
import org.fcitx.fcitx5.android.daemon.launchOnReady
import org.fcitx.fcitx5.android.data.prefs.AppPrefs
import org.fcitx.fcitx5.android.data.prefs.ManagedPreferenceProvider
import org.fcitx.fcitx5.android.data.theme.Theme
import org.fcitx.fcitx5.android.data.theme.ThemeManager
import org.fcitx.fcitx5.android.input.bar.KawaiiBarComponent
import org.fcitx.fcitx5.android.input.broadcast.InputBroadcaster
import org.fcitx.fcitx5.android.input.broadcast.PreeditEmptyStateComponent
import org.fcitx.fcitx5.android.input.broadcast.PunctuationComponent
import org.fcitx.fcitx5.android.input.broadcast.ReturnKeyDrawableComponent
import org.fcitx.fcitx5.android.input.candidates.horizontal.HorizontalCandidateComponent
import org.fcitx.fcitx5.android.input.floating.FloatingKeyboardChrome
import org.fcitx.fcitx5.android.input.floating.FloatingKeyboardController
import org.fcitx.fcitx5.android.input.keyboard.CommonKeyActionListener
import org.fcitx.fcitx5.android.input.keyboard.KeyboardHeightPercentBase.DisplayMetrics
import org.fcitx.fcitx5.android.input.keyboard.KeyboardHeightPercentBase.RealSize
import org.fcitx.fcitx5.android.input.keyboard.KeyboardWindow
import org.fcitx.fcitx5.android.input.picker.emojiPicker
import org.fcitx.fcitx5.android.input.picker.emoticonPicker
import org.fcitx.fcitx5.android.input.picker.symbolPicker
import org.fcitx.fcitx5.android.input.popup.PopupComponent
import org.fcitx.fcitx5.android.input.preedit.PreeditComponent
import org.fcitx.fcitx5.android.input.wm.InputWindowManager
import org.fcitx.fcitx5.android.utils.unset
import org.fcitx.fcitx5.android.utils.windowManager
import org.mechdancer.dependency.DynamicScope
import org.mechdancer.dependency.manager.wrapToUniqueComponent
import org.mechdancer.dependency.plusAssign
import splitties.dimensions.dp
import splitties.views.dsl.constraintlayout.above
import splitties.views.dsl.constraintlayout.below
import splitties.views.dsl.constraintlayout.bottomOfParent
import splitties.views.dsl.constraintlayout.centerHorizontally
import splitties.views.dsl.constraintlayout.centerVertically
import splitties.views.dsl.constraintlayout.constraintLayout
import splitties.views.dsl.constraintlayout.endOfParent
import splitties.views.dsl.constraintlayout.endToStartOf
import splitties.views.dsl.constraintlayout.lParams
import splitties.views.dsl.constraintlayout.startOfParent
import splitties.views.dsl.constraintlayout.startToEndOf
import splitties.views.dsl.constraintlayout.topOfParent
import splitties.views.dsl.core.add
import splitties.views.dsl.core.imageView
import splitties.views.dsl.core.matchParent
import splitties.views.dsl.core.view
import splitties.views.dsl.core.wrapContent
import splitties.views.imageDrawable
import timber.log.Timber
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

@SuppressLint("ViewConstructor")
class InputView(
    service: FcitxInputMethodService,
    fcitx: FcitxConnection,
    theme: Theme
) : BaseInputView(service, fcitx, theme) {

    private val keyBorder by ThemeManager.prefs.keyBorder

    private val customBackground = imageView {
        scaleType = ImageView.ScaleType.CENTER_CROP
    }

    private val placeholderOnClickListener = OnClickListener { }

    // use clickable view as padding, so MotionEvent can be split to padding view and keyboard view
    private val leftPaddingSpace = view(::View) {
        setOnClickListener(placeholderOnClickListener)
    }
    private val rightPaddingSpace = view(::View) {
        setOnClickListener(placeholderOnClickListener)
    }
    private val bottomPaddingSpace = view(::View) {
        // height as keyboardBottomPadding
        // bottomMargin as WindowInsets (Navigation Bar) offset
        setOnClickListener(placeholderOnClickListener)
    }

    private val scope = DynamicScope()
    private val broadcaster = InputBroadcaster()
    private val popup = PopupComponent()
    private val punctuation = PunctuationComponent()
    private val returnKeyDrawable = ReturnKeyDrawableComponent()
    private val preeditEmptyState = PreeditEmptyStateComponent()
    private val preedit = PreeditComponent()
    private val commonKeyActionListener = CommonKeyActionListener()
    private val windowManager = InputWindowManager()
    private val kawaiiBar = KawaiiBarComponent()
    private val horizontalCandidate = HorizontalCandidateComponent()
    private val keyboardWindow = KeyboardWindow()
    private val symbolPicker = symbolPicker()
    private val emojiPicker = emojiPicker()
    private val emoticonPicker = emoticonPicker()

    private fun setupScope() {
        scope += this@InputView.wrapToUniqueComponent()
        scope += service.wrapToUniqueComponent()
        scope += fcitx.wrapToUniqueComponent()
        scope += theme.wrapToUniqueComponent()
        scope += themedContext.wrapToUniqueComponent()
        scope += broadcaster
        scope += popup
        scope += punctuation
        scope += returnKeyDrawable
        scope += preeditEmptyState
        scope += preedit
        scope += commonKeyActionListener
        scope += windowManager
        scope += kawaiiBar
        scope += horizontalCandidate
        broadcaster.onScopeSetupFinished(scope)
    }

    private val keyboardPrefs = AppPrefs.getInstance().keyboard

    private val focusChangeResetKeyboard by keyboardPrefs.focusChangeResetKeyboard

    private val keyboardHeightPercent = keyboardPrefs.keyboardHeightPercent
    private val keyboardHeightPercentLandscape = keyboardPrefs.keyboardHeightPercentLandscape
    private val keyboardSidePadding = keyboardPrefs.keyboardSidePadding
    private val keyboardSidePaddingLandscape = keyboardPrefs.keyboardSidePaddingLandscape
    private val keyboardBottomPadding = keyboardPrefs.keyboardBottomPadding
    private val keyboardBottomPaddingLandscape = keyboardPrefs.keyboardBottomPaddingLandscape

    private val advancedPrefs = AppPrefs.getInstance().advanced
    private val internalPrefs = AppPrefs.getInstance().internal
    private val keyboardHeightPercentBase = advancedPrefs.keyboardHeightPercentBase

    // --- Fling (inertia) and boundary spring-back for the floating keyboard drag handle ---

    private val flingScroller = OverScroller(context)
    private val flingOverscroll = dp(24)
    private var flingMinX = 0
    private var flingMaxX = 0
    private var flingMinY = 0
    private var flingMaxY = 0
    private var springBackStarted = false

    private val flingRunnable = object : Runnable {
        override fun run() {
            if (!floatingController.isFloating) {
                finishFloatingFling()
                return
            }
            if (flingScroller.computeScrollOffset()) {
                floatingController.moveToRaw(flingScroller.currX, flingScroller.currY)
                postOnAnimation(this)
                return
            }
            val x = flingScroller.currX
            val y = flingScroller.currY
            // The fling may have overscrolled a boundary; bounce back into the allowed area.
            if (!springBackStarted &&
                (x < flingMinX || x > flingMaxX || y < flingMinY || y > flingMaxY)
            ) {
                springBackStarted = true
                flingScroller.springBack(x, y, flingMinX, flingMaxX, flingMinY, flingMaxY)
                postOnAnimation(this)
                return
            }
            floatingController.moveToRaw(x, y)
            // Persist the position where the keyboard came to rest.
            floatingController.endDrag()
            finishFloatingFling()
        }
    }

    private fun startFloatingFling(velocityX: Float, velocityY: Float) {
        if (!floatingController.isFloating) {
            floatingChrome.hideResizeFrame(0)
            return
        }
        val area = floatingController.availableBounds()
        val rect = floatingController.geometry
        if (area.isEmpty || rect.isEmpty) {
            floatingChrome.hideResizeFrame(0)
            return
        }
        flingMinX = area.left
        flingMaxX = area.right - rect.width()
        flingMinY = area.top
        flingMaxY = area.bottom - rect.height()
        if (flingMaxX < flingMinX || flingMaxY < flingMinY) {
            // The card does not fit into the available area; do not fling it.
            floatingChrome.hideResizeFrame()
            return
        }
        springBackStarted = false
        flingScroller.forceFinished(true)
        flingScroller.fling(
            rect.left, rect.top,
            velocityX.roundToInt(), velocityY.roundToInt(),
            flingMinX, flingMaxX, flingMinY, flingMaxY,
            flingOverscroll, flingOverscroll
        )
        postOnAnimation(flingRunnable)
    }

    private fun stopFloatingFling() {
        removeCallbacks(flingRunnable)
        flingScroller.forceFinished(true)
        springBackStarted = false
    }

    private fun finishFloatingFling() {
        stopFloatingFling()
        floatingChrome.hideResizeFrame(220L)
    }

    private val floatingController = FloatingKeyboardController(
        context,
        internalPrefs,
        onModeChanged = { floating -> onFloatingKeyboardModeChanged(floating) },
        onGeometryChanged = { geometry -> applyFloatingGeometry(geometry) }
    )

    private val floatingChrome = FloatingKeyboardChrome(
        context,
        theme,
        onDock = { floatingController.setFloating(false, persist = true) },
        onReset = { floatingController.reset() },
        dragListener = object : FloatingKeyboardChrome.Listener {
            override fun onStart(rawX: Float, rawY: Float) {
                popup.dismissAll()
                stopFloatingFling()
                beginFloatingGesture()
                floatingController.beginDrag(rawX, rawY)
            }

            override fun onMove(rawX: Float, rawY: Float) = floatingController.drag(rawX, rawY)
            override fun onEnd() {
                floatingController.endDrag()
                endFloatingGesture()
            }

            override fun onFling(velocityX: Float, velocityY: Float) =
                startFloatingFling(velocityX, velocityY)
        },
        frameStart = { corner, rawX, rawY ->
            popup.dismissAll()
            stopFloatingFling()
            beginFloatingGesture()
            floatingController.beginResize(corner, rawX, rawY)
        },
        frameMove = { corner, rawX, rawY -> floatingController.resize(corner, rawX, rawY) },
        frameEnd = {
            floatingController.endResize()
            endFloatingGesture()
        }
    )

    private val keyboardSizePrefs = listOf(
        keyboardHeightPercent,
        keyboardHeightPercentLandscape,
        keyboardSidePadding,
        keyboardSidePaddingLandscape,
        keyboardBottomPadding,
        keyboardBottomPaddingLandscape,
        keyboardHeightPercentBase,
    )

    private val keyboardHeightPx: Int
        get() {
            val baseType = keyboardHeightPercentBase.getValue()
            val base = when (baseType) {
                DisplayMetrics -> resources.displayMetrics.heightPixels
                RealSize -> Point().also {
                    @Suppress("DEPRECATION")
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                        context.display
                    } else {
                        context.windowManager.defaultDisplay
                    }.getRealSize(it)
                }.y
            }
            val percent = when (resources.configuration.orientation) {
                Configuration.ORIENTATION_LANDSCAPE -> keyboardHeightPercentLandscape
                else -> keyboardHeightPercent
            }.getValue()
            Timber.d("keyboardHeightPx get(): baseType=${baseType}, base=${base}, percent=${percent}")
            return base * percent / 100
        }

    private val keyboardSidePaddingPx: Int
        get() {
            val value = when (resources.configuration.orientation) {
                Configuration.ORIENTATION_LANDSCAPE -> keyboardSidePaddingLandscape
                else -> keyboardSidePadding
            }.getValue()
            return dp(value)
        }

    private val keyboardBottomPaddingPx: Int
        get() {
            val value = when (resources.configuration.orientation) {
                Configuration.ORIENTATION_LANDSCAPE -> keyboardBottomPaddingLandscape
                else -> keyboardBottomPadding
            }.getValue()
            return dp(value)
        }

    @Keep
    private val onKeyboardSizeChangeListener = ManagedPreferenceProvider.OnChangeListener { key ->
        if (keyboardSizePrefs.any { it.key == key }) {
            if (floatingController.isFloating) {
                updateFloatingEnvironment(restore = true)
            }
            updateKeyboardSize()
        }
    }

    val keyboardView: View

    init {
        // MUST call before any operation
        setupScope()

        // restore punctuation mapping in case of InputView recreation
        fcitx.launchOnReady {
            punctuation.updatePunctuationMapping(it.statusAreaActionsCached)
        }

        // make sure KeyboardWindow's view has been created before it receives any broadcast
        windowManager.addEssentialWindow(keyboardWindow, createView = true)
        windowManager.addEssentialWindow(symbolPicker)
        windowManager.addEssentialWindow(emojiPicker)
        windowManager.addEssentialWindow(emoticonPicker)
        // show KeyboardWindow by default
        windowManager.attachWindow(KeyboardWindow)

        broadcaster.onImeUpdate(fcitx.runImmediately { inputMethodEntryCached })

        customBackground.imageDrawable = theme.backgroundDrawable(keyBorder)

        keyboardView = constraintLayout {
            // allow MotionEvent to be delivered to keyboard while pressing on padding views.
            // although it should be default for apps targeting Honeycomb (3.0, API 11) and higher,
            // but it's not the case on some devices ... just set it here
            isMotionEventSplittingEnabled = true
            add(customBackground, lParams {
                centerVertically()
                centerHorizontally()
            })
            add(kawaiiBar.view, lParams(matchParent, dp(KawaiiBarComponent.HEIGHT)) {
                topOfParent()
                centerHorizontally()
            })
            add(leftPaddingSpace, lParams {
                below(kawaiiBar.view)
                startOfParent()
                bottomOfParent()
            })
            add(rightPaddingSpace, lParams {
                below(kawaiiBar.view)
                endOfParent()
                bottomOfParent()
            })
            add(windowManager.view, lParams {
                below(kawaiiBar.view)
                above(bottomPaddingSpace)
                /**
                 * set start and end constrain in [updateKeyboardSize]
                 */
            })
            add(bottomPaddingSpace, lParams {
                startToEndOf(leftPaddingSpace)
                endToStartOf(rightPaddingSpace)
                bottomOfParent()
            })
        }

        updateKeyboardSize()

        add(preedit.ui.root, lParams(matchParent, wrapContent) {
            above(keyboardView)
            centerHorizontally()
        })
        add(keyboardView, lParams(matchParent, wrapContent) {
            centerHorizontally()
            bottomOfParent()
        })
        add(popup.root, lParams(matchParent, matchParent) {
            centerVertically()
            centerHorizontally()
        })
        add(floatingChrome.root, lParams(matchParent, matchParent) {
            centerVertically()
            centerHorizontally()
        })

        keyboardPrefs.registerOnChangeListener(onKeyboardSizeChangeListener)
        advancedPrefs.registerOnChangeListener(onKeyboardSizeChangeListener)

        setupFloatingKeyboard()
    }

    private var navbarBottomInset = 0

    /** True while the user is dragging or resizing the floating keyboard. */
    private var floatingGestureActive = false

    private fun updateKeyboardSize() {
        if (floatingController.isFloating) {
            val rect = floatingController.geometry
            val footerHeight = dp(FloatingKeyboardChrome.FOOTER_HEIGHT_DP)
            val innerHeight = if (rect.height() > 0) {
                (rect.height() - dp(KawaiiBarComponent.HEIGHT) - footerHeight)
                    .coerceAtLeast(dp(80))
            } else {
                keyboardHeightPx
            }
            windowManager.view.updateLayoutParams {
                height = innerHeight
            }
            // Reserve the footer inside the card for the drag handle and the reset button.
            // The navigation bar offset is accounted for by the floating area instead.
            bottomPaddingSpace.updateLayoutParams<LayoutParams> {
                height = footerHeight
                bottomMargin = 0
            }
        } else {
            windowManager.view.updateLayoutParams {
                height = keyboardHeightPx
            }
            bottomPaddingSpace.updateLayoutParams<LayoutParams> {
                height = keyboardBottomPaddingPx
                bottomMargin = navbarBottomInset
            }
        }
        val sidePadding = keyboardSidePaddingPx
        if (sidePadding == 0) {
            // hide side padding space views when unnecessary
            leftPaddingSpace.visibility = GONE
            rightPaddingSpace.visibility = GONE
            windowManager.view.updateLayoutParams<LayoutParams> {
                startToEnd = unset
                endToStart = unset
                startOfParent()
                endOfParent()
            }
        } else {
            leftPaddingSpace.visibility = VISIBLE
            rightPaddingSpace.visibility = VISIBLE
            leftPaddingSpace.updateLayoutParams {
                width = sidePadding
            }
            rightPaddingSpace.updateLayoutParams {
                width = sidePadding
            }
            windowManager.view.updateLayoutParams<LayoutParams> {
                startToStart = unset
                endToEnd = unset
                startToEndOf(leftPaddingSpace)
                endToStartOf(rightPaddingSpace)
            }
        }
        preedit.ui.root.setPadding(sidePadding, 0, sidePadding, 0)
        kawaiiBar.view.setPadding(sidePadding, 0, sidePadding, 0)
    }

    override fun onApplyWindowInsets(insets: WindowInsets): WindowInsets {
        navbarBottomInset = getNavBarBottomInset(insets)
        bottomPaddingSpace.updateLayoutParams<LayoutParams> {
            bottomMargin = if (floatingController.isFloating) 0 else navbarBottomInset
        }
        if (floatingController.isFloating) {
            updateFloatingEnvironment(restore = false)
        }
        return insets
    }

    private fun setupFloatingKeyboard() {
        floatingChrome.visible = false
        // Keep the chrome aligned with the keyboard card even when the geometry passed to
        // applyFloatingGeometry and the final layout differ (e.g. due to a deferred layout pass).
        keyboardView.addOnLayoutChangeListener { view, _, _, _, _, _, _, _, _ ->
            if (floatingController.isFloating) {
                val location = IntArray(2)
                view.getLocationInWindow(location)
                val left = location[0]
                val top = location[1]
                floatingChrome.positionTo(
                    Rect(left, top, left + view.width, top + view.height),
                    width,
                    height
                )
            }
        }
        popup.onVisibleBoundsChanged = {
            if (floatingController.isFloating) {
                service.requestInsetsUpdate()
            }
        }
        // preedit height changes (eg. auxiliary text appears) move the touchable region
        preedit.ui.root.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
            if (floatingController.isFloating) {
                updatePreeditPosition(floatingController.geometry)
                service.requestInsetsUpdate()
            }
        }
        floatingController.onOrientationChanged(isLandscape())
        updateFloatingKeyboardAction()
    }

    private fun isLandscape() =
        resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE

    private fun updateFloatingKeyboardAction() {
        kawaiiBar.setFloatingKeyboardAction(
            supported = isLandscape(),
            active = floatingController.isFloating,
            onClick = { floatingController.toggle() }
        )
    }

    private fun beginFloatingGesture() {
        if (floatingGestureActive) return
        floatingGestureActive = true
        service.requestInsetsUpdate()
    }

    private fun endFloatingGesture() {
        if (!floatingGestureActive) return
        floatingGestureActive = false
        service.requestInsetsUpdate()
    }

    private fun onFloatingKeyboardModeChanged(floating: Boolean) {
        stopFloatingFling()
        endFloatingGesture()
        popup.dismissAll()
        if (floating) {
            prepareFloatingKeyboardView()
            floatingChrome.visible = true
        } else {
            restoreDockedKeyboardView()
            floatingChrome.visible = false
        }
        updateKeyboardSize()
        updateFloatingKeyboardAction()
        service.requestInsetsUpdate()
    }

    private fun prepareFloatingKeyboardView() {
        keyboardView.background = GradientDrawable().apply {
            cornerRadius = dp(FloatingKeyboardChrome.CARD_CORNER_RADIUS_DP).toFloat()
            setColor(theme.keyboardColor)
            setStroke(dp(1), theme.dividerColor)
        }
        keyboardView.clipToOutline = true
        keyboardView.elevation = dp(6).toFloat()
    }

    private fun restoreDockedKeyboardView() {
        keyboardView.background = null
        keyboardView.clipToOutline = false
        keyboardView.elevation = 0f
        keyboardView.updateLayoutParams<ConstraintLayout.LayoutParams> {
            leftToLeft = ConstraintLayout.LayoutParams.UNSET
            topToTop = ConstraintLayout.LayoutParams.UNSET
            leftMargin = 0
            topMargin = 0
            startToStart = ConstraintLayout.LayoutParams.PARENT_ID
            endToEnd = ConstraintLayout.LayoutParams.PARENT_ID
            horizontalBias = 0.5f
            bottomToBottom = ConstraintLayout.LayoutParams.PARENT_ID
            width = ViewGroup.LayoutParams.MATCH_PARENT
            height = ViewGroup.LayoutParams.WRAP_CONTENT
        }
        restorePreeditPosition()
        keyboardView.requestLayout()
    }

    private fun applyFloatingGeometry(rect: Rect) {
        if (!floatingController.isFloating || rect.isEmpty) return
        keyboardView.updateLayoutParams<ConstraintLayout.LayoutParams> {
            leftToLeft = ConstraintLayout.LayoutParams.PARENT_ID
            topToTop = ConstraintLayout.LayoutParams.PARENT_ID
            startToStart = ConstraintLayout.LayoutParams.UNSET
            endToEnd = ConstraintLayout.LayoutParams.UNSET
            bottomToBottom = ConstraintLayout.LayoutParams.UNSET
            topToBottom = ConstraintLayout.LayoutParams.UNSET
            bottomToTop = ConstraintLayout.LayoutParams.UNSET
            leftMargin = rect.left
            topMargin = rect.top
            width = rect.width()
            height = rect.height()
        }
        keyboardView.requestLayout()
        updateKeyboardSize()
        updatePreeditPosition(rect)
        floatingChrome.positionTo(rect, width, height)
        service.requestInsetsUpdate()
    }

    private fun updatePreeditPosition(rect: Rect) {
        if (!floatingController.isFloating || rect.isEmpty) return
        val root = preedit.ui.root
        val targetTop = (rect.top - root.height).coerceAtLeast(0)
        val lp = root.layoutParams as? ConstraintLayout.LayoutParams ?: return
        if (lp.leftMargin == rect.left && lp.topMargin == targetTop && lp.width == rect.width()) {
            return
        }
        root.updateLayoutParams<ConstraintLayout.LayoutParams> {
            leftToLeft = ConstraintLayout.LayoutParams.PARENT_ID
            topToTop = ConstraintLayout.LayoutParams.PARENT_ID
            startToStart = ConstraintLayout.LayoutParams.UNSET
            endToEnd = ConstraintLayout.LayoutParams.UNSET
            bottomToTop = ConstraintLayout.LayoutParams.UNSET
            leftMargin = rect.left
            topMargin = targetTop
            width = rect.width()
            height = ViewGroup.LayoutParams.WRAP_CONTENT
        }
    }

    private fun restorePreeditPosition() {
        preedit.ui.root.updateLayoutParams<ConstraintLayout.LayoutParams> {
            leftToLeft = ConstraintLayout.LayoutParams.UNSET
            topToTop = ConstraintLayout.LayoutParams.UNSET
            leftMargin = 0
            topMargin = 0
            bottomToTop = keyboardView.id
            startToStart = ConstraintLayout.LayoutParams.PARENT_ID
            endToEnd = ConstraintLayout.LayoutParams.PARENT_ID
            horizontalBias = 0.5f
            width = ViewGroup.LayoutParams.MATCH_PARENT
            height = ViewGroup.LayoutParams.WRAP_CONTENT
        }
    }

    private fun updateFloatingEnvironment(restore: Boolean) {
        if (width <= 0 || height <= 0) return
        floatingController.updateEnvironment(
            calculateFloatingArea(),
            portraitKeyboardAspectRatio(),
            restore
        )
        if (floatingController.isFloating) {
            // When floating mode was enabled before the view got a size, apply it now.
            applyFloatingGeometry(floatingController.geometry)
        }
    }

    /**
     * Area in window coordinates where the floating keyboard may be placed. Handles that live
     * outside of the keyboard card are reserved here as well.
     */
    private fun calculateFloatingArea(): Rect {
        val margin = dp(6)
        val area = Rect(margin, margin, width - margin, height - margin)
        ViewCompat.getRootWindowInsets(this)?.let { insets ->
            val required = WindowInsetsCompat.Type.systemBars() or
                    WindowInsetsCompat.Type.displayCutout() or
                    WindowInsetsCompat.Type.mandatorySystemGestures()
            val safe = insets.getInsets(required)
            area.set(
                max(margin, safe.left + margin),
                max(margin, safe.top + margin),
                width - max(margin, safe.right + margin),
                height - max(margin, safe.bottom + margin)
            )
        }
        // reserve room to draw the corner brackets around the card
        area.inset(floatingChrome.frameMargin, floatingChrome.frameMargin)
        if (area.width() < dp(160) || area.height() < dp(160)) {
            // extremely small window / bad insets: fall back to the whole content view
            area.set(margin, margin, width - margin, height - margin)
        }
        if (area.right <= area.left) area.right = area.left
        if (area.bottom <= area.top) area.bottom = area.top
        return area
    }

    /**
     * Width / height ratio of the keyboard as it appears in portrait orientation.
     */
    private fun portraitKeyboardAspectRatio(): Float {
        val (screenWidth, screenHeight) = when (keyboardHeightPercentBase.getValue()) {
            DisplayMetrics -> resources.displayMetrics.let { it.widthPixels to it.heightPixels }
            RealSize -> Point().also {
                @Suppress("DEPRECATION")
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    context.display
                } else {
                    context.windowManager.defaultDisplay
                }.getRealSize(it)
            }.let { it.x to it.y }
        }
        val longSide = max(screenWidth, screenHeight).toFloat()
        val shortSide = min(screenWidth, screenHeight).toFloat()
        val percent = keyboardHeightPercent.getValue()
            .coerceIn(10, 90) / 100f
        val portraitKeyboardHeight = longSide * percent
        if (portraitKeyboardHeight <= 0f) return 1.5f
        return (shortSide / portraitKeyboardHeight).coerceIn(0.8f, 4f)
    }

    /**
     * Compute the IME insets for floating mode.
     *
     * @return `false` when the keyboard is docked, in which case the service falls back to its
     * original (docked) inset calculation.
     */
    fun computeFloatingInsets(outInsets: Insets): Boolean {
        if (!floatingController.isFloating) return false
        val region = Region()
        if (floatingGestureActive) {
            // While the keyboard is being moved or resized, keep the whole window touchable.
            // Otherwise a fast drag can outrun the region update and the system stops
            // delivering the gesture to us in the middle of the drag.
            region.set(0, 0, width, height)
        } else {
            addViewBounds(keyboardView, region)
            addViewBounds(preedit.ui.root, region)
            addViewBounds(floatingChrome.dragHandle, region)
            addViewBounds(floatingChrome.resetButton, region)
            floatingChrome.resizeFrame.collectTouchBounds(region)
            popup.collectVisibleBounds(region)
        }
        if (region.isEmpty) {
            // Never advertise an empty touchable region: it would make the window non-interactive.
            region.set(0, 0, 1, 1)
        }
        // Tell the host app that nothing is covered: the floating keyboard may be moved at any
        // time, so the app must keep its full layout.
        outInsets.visibleTopInsets = height
        outInsets.touchableInsets = Insets.TOUCHABLE_INSETS_REGION
        outInsets.touchableRegion.set(region)
        return true
    }

    private val locationInWindow = intArrayOf(0, 0)

    private fun addViewBounds(view: View, out: Region) {
        if (view.visibility != View.VISIBLE || view.width <= 0 || view.height <= 0) return
        view.getLocationInWindow(locationInWindow)
        val left = locationInWindow[0]
        val top = locationInWindow[1]
        out.op(Rect(left, top, left + view.width, top + view.height), Region.Op.UNION)
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (w > 0 && h > 0) {
            // Applying layout params during our own layout pass would be ignored,
            // so defer geometry application to after this traversal.
            post {
                updateFloatingEnvironment(restore = true)
                applyFloatingGeometry(floatingController.geometry)
            }
        }
    }

    public override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        val landscape = newConfig.orientation == Configuration.ORIENTATION_LANDSCAPE
        floatingController.onOrientationChanged(landscape)
        updateFloatingKeyboardAction()
        updateFloatingEnvironment(restore = true)
    }

    /**
     * called when [InputView] is about to show, or restart
     */
    fun startInput(info: EditorInfo, capFlags: CapabilityFlags, restarting: Boolean = false) {
        broadcaster.onStartInput(info, capFlags)
        returnKeyDrawable.updateDrawableOnEditorInfo(info)
        if (focusChangeResetKeyboard || !restarting) {
            windowManager.attachWindow(KeyboardWindow)
        }
    }

    override fun onStartHandleFcitxEvent() {
        val inputPanelData = fcitx.runImmediately { inputPanelCached }
        val inputMethodEntry = fcitx.runImmediately { inputMethodEntryCached }
        val statusAreaActions = fcitx.runImmediately { statusAreaActionsCached }
        arrayOf(
            FcitxEvent.InputPanelEvent(inputPanelData),
            FcitxEvent.IMChangeEvent(inputMethodEntry),
            FcitxEvent.StatusAreaEvent(
                FcitxEvent.StatusAreaEvent.Data(statusAreaActions, inputMethodEntry)
            )
        ).forEach { handleFcitxEvent(it) }
    }

    override fun handleFcitxEvent(it: FcitxEvent<*>) {
        when (it) {
            is FcitxEvent.CandidateListEvent -> {
                broadcaster.onCandidateUpdate(it.data)
            }
            is FcitxEvent.ClientPreeditEvent -> {
                preeditEmptyState.updatePreeditEmptyState(clientPreedit = it.data)
                broadcaster.onClientPreeditUpdate(it.data)
            }
            is FcitxEvent.InputPanelEvent -> {
                preeditEmptyState.updatePreeditEmptyState(preedit = it.data.preedit)
                broadcaster.onInputPanelUpdate(it.data)
            }
            is FcitxEvent.IMChangeEvent -> {
                broadcaster.onImeUpdate(it.data)
            }
            is FcitxEvent.StatusAreaEvent -> {
                punctuation.updatePunctuationMapping(it.data.actions)
                broadcaster.onStatusAreaUpdate(it.data.actions)
            }
            else -> {}
        }
    }

    fun updateSelection(start: Int, end: Int) {
        broadcaster.onSelectionUpdate(start, end)
    }

    @RequiresApi(Build.VERSION_CODES.R)
    fun handleInlineSuggestions(response: InlineSuggestionsResponse): Boolean {
        return kawaiiBar.handleInlineSuggestions(response)
    }

    override fun onDetachedFromWindow() {
        advancedPrefs.unregisterOnChangeListener(onKeyboardSizeChangeListener)
        keyboardPrefs.unregisterOnChangeListener(onKeyboardSizeChangeListener)
        stopFloatingFling()
        popup.onVisibleBoundsChanged = null
        // clear DynamicScope, implies that InputView should not be attached again after detached.
        scope.clear()
        super.onDetachedFromWindow()
    }

}
