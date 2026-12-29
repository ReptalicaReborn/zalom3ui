package com.zalom3ui.app.ui

import android.app.Activity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MediumFlexibleTopAppBar
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarColors
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.TopAppBarScrollBehavior
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.window.layout.FoldingFeature
import androidx.window.layout.WindowInfoTracker
import androidx.window.layout.WindowLayoutInfo
import kotlin.math.roundToInt
import kotlinx.coroutines.flow.emptyFlow

/** Minimum width (dp) each side of a vertical hinge must have before snapping a two-pane split to it. */
internal const val MIN_VERTICAL_HINGE_PANE_DP = 220f

/** A vertical fold wider than this (dp) is a physical hinge between two screens; a seamless crease is about 0dp wide. */
internal const val MIN_PHYSICAL_HINGE_DP = 1f

/** Minimum height (dp) each half of a horizontal half-opened hinge must have before entering tabletop mode. */
internal const val MIN_HORIZONTAL_HINGE_PANE_DP = 180f

/** Orientation of a foldable's physical hinge or crease. */
enum class FoldOrientation {
    VERTICAL,
    HORIZONTAL,
}

/** Normalized hinge / fold geometry in dp, derived from Jetpack WindowManager's [FoldingFeature]. */
@Immutable
data class FoldPosture(
    val orientation: FoldOrientation,
    val isHalfOpened: Boolean,
    val isSeparating: Boolean,
    val leftDp: Float,
    val topDp: Float,
    val rightDp: Float,
    val bottomDp: Float,
) {
    val widthDp: Float get() = (rightDp - leftDp).coerceAtLeast(0f)
    val heightDp: Float get() = (bottomDp - topDp).coerceAtLeast(0f)
    val isBookMode: Boolean get() = orientation == FoldOrientation.VERTICAL && isHalfOpened
    val isTabletopMode: Boolean get() = orientation == FoldOrientation.HORIZONTAL && isHalfOpened
}

/** Coarse screen profile driving density, navigation chrome, and two-pane layout choices. */
enum class WindowFormFactor {
    COVER_SCREEN,
    NARROW_OUTER,
    COMPACT_PHONE,
    COMPACT_LANDSCAPE,
    UNFOLDED_INNER,
    EXPANDED,
}

/** How many icon actions fit comfortably in a chat screen's top bar alongside title and overflow. */
enum class ChatTopBarCapacity {
    MINIMAL,
    COMPACT,
    FULL,
}

/** Snapshot of the current window size, form factor, and optional foldable posture. */
@Immutable
data class FoldableLayoutState(
    val widthDp: Int,
    val heightDp: Int,
    val smallestWidthDp: Int,
    val formFactor: WindowFormFactor,
    val posture: FoldPosture? = null,
) {
    val isCoverScreen: Boolean get() = formFactor == WindowFormFactor.COVER_SCREEN
    val isNarrowOuter: Boolean get() = formFactor == WindowFormFactor.NARROW_OUTER
    val isCompactHeight: Boolean get() = heightDp < 480
    val isNarrowWidth: Boolean get() = widthDp < 370
    val isBookMode: Boolean get() = posture?.isBookMode == true
    val isTabletopMode: Boolean get() = posture?.isTabletopMode == true

    /** Left pane width aligned to a physical vertical hinge when both panes stay usable (see [physicalHingeLeftDp]). */
    val hingeLeftPaneWidthDp: Float? get() = physicalHingeLeftDp(widthDp, posture)

    /** Width of the vertical hinge gap to leave empty between panes (0dp without a physical hinge). */
    val hingeGapWidthDp: Float
        get() = if (hingeLeftPaneWidthDp != null) posture!!.widthDp.coerceAtLeast(0f) else 0f

    /** Top pane height aligned to a horizontal half-opened hinge when both halves stay usable. */
    val hingeTopPaneHeightDp: Float?
        get() {
            val p = posture ?: return null
            if (!p.isTabletopMode) return null
            if (p.topDp > p.bottomDp || p.bottomDp > heightDp) return null
            if (p.topDp < MIN_HORIZONTAL_HINGE_PANE_DP) return null
            if ((heightDp - p.bottomDp) < MIN_HORIZONTAL_HINGE_PANE_DP) return null
            return p.topDp
        }

    /** Height of the horizontal hinge gap to leave empty between halves (0dp on seamless OLED creases). */
    val hingeGapHeightDp: Float
        get() = if (hingeTopPaneHeightDp != null) posture!!.heightDp.coerceAtLeast(0f) else 0f

    /** True on unfolded book folds, dual-screen devices with a physical hinge, and tablets (not phone landscape or narrow split-screen). */
    val isTwoPane: Boolean
        get() = (widthDp >= 600 && heightDp >= 480) || hingeLeftPaneWidthDp != null
}

/** Classifies window dimensions into a foldable/phone/tablet form factor. */
fun classifyFormFactor(widthDp: Int, heightDp: Int, smallestWidthDp: Int): WindowFormFactor = when {
    widthDp < 500 && heightDp < 500 -> WindowFormFactor.COVER_SCREEN
    widthDp >= 840 && heightDp >= 480 -> WindowFormFactor.EXPANDED
    widthDp >= 600 && heightDp >= 480 -> WindowFormFactor.UNFOLDED_INNER
    heightDp < 480 -> WindowFormFactor.COMPACT_LANDSCAPE
    widthDp < 370 -> WindowFormFactor.NARROW_OUTER
    else -> WindowFormFactor.COMPACT_PHONE
}

/** Builds a sanitized [FoldableLayoutState] from raw window dp measurements and optional posture. */
fun computeFoldableLayout(
    widthDp: Int,
    heightDp: Int,
    smallestWidthDp: Int,
    posture: FoldPosture? = null,
): FoldableLayoutState {
    val safeW = widthDp.coerceAtLeast(1)
    val safeH = heightDp.coerceAtLeast(1)
    val safeSw = smallestWidthDp.coerceAtLeast(1)
    return FoldableLayoutState(
        widthDp = safeW,
        heightDp = safeH,
        smallestWidthDp = safeSw,
        formFactor = classifyFormFactor(safeW, safeH, safeSw),
        posture = posture,
    )
}

/**
 * Left edge (dp) of a vertical hinge that physically splits the window, or null when there is none or a pane beside it
 * would be too narrow.
 *
 * A seamless folding screen is deliberately not snapped to. Its crease only counts as separating while half-opened, so
 * a split that followed it would jump between two widths each time the phone is bent or flattened. A physical hinge
 * takes up space on the screen in every posture, so a split placed there stays put.
 */
internal fun physicalHingeLeftDp(windowWidthDp: Int, posture: FoldPosture?): Float? = posture?.takeIf {
    it.orientation == FoldOrientation.VERTICAL &&
        it.isSeparating &&
        it.widthDp > MIN_PHYSICAL_HINGE_DP &&
        it.rightDp <= windowWidthDp &&
        it.leftDp >= MIN_VERTICAL_HINGE_PANE_DP &&
        (windowWidthDp - it.rightDp) >= MIN_VERTICAL_HINGE_PANE_DP
}?.leftDp

/** List pane width: up to a physical vertical hinge when there is one, otherwise [listPaneWidth]. */
fun adaptiveListPaneWidth(windowWidthDp: Int, posture: FoldPosture? = null): Dp =
    physicalHingeLeftDp(windowWidthDp, posture)?.dp ?: listPaneWidth(windowWidthDp)

/** Maximum chat bubble width tuned for narrow outer/cover screens and wide inner displays. */
fun adaptiveBubbleMaxWidth(paneWidth: Dp): Dp = if (paneWidth < 340.dp) {
    paneWidth * 0.84f
} else {
    (paneWidth * 0.78f).coerceAtMost(480.dp)
}

/** Adaptive height cap for edge-to-edge chat media so photos/videos fit cover screens and compact heights comfortably. */
fun adaptiveMediaMaxHeightDp(
    aspect: Float,
    paneWidthDp: Float,
    windowHeightDp: Float,
    isCoverScreen: Boolean,
): Float {
    val safeAspect = aspect.coerceIn(0.6f, 2f)
    val baseWidth = (paneWidthDp * if (paneWidthDp < 340f) 0.80f else 0.72f).coerceIn(160f, 280f)
    val ideal = baseWidth / safeAspect
    val cap = if (isCoverScreen || windowHeightDp < 480f) {
        (windowHeightDp * 0.45f).coerceIn(110f, 220f)
    } else {
        340f
    }
    return ideal.coerceIn(if (isCoverScreen) 96f else 140f, cap)
}

/** Height of the in-app emoji/sticker keyboard replacement drawer, respecting tabletop hinges and short screens. */
fun adaptiveDrawerHeightDp(windowHeightDp: Int, posture: FoldPosture? = null): Dp {
    if (posture != null && posture.isTabletopMode) {
        val bottomHalf = windowHeightDp - posture.bottomDp
        if (bottomHalf >= MIN_HORIZONTAL_HINGE_PANE_DP) {
            return (bottomHalf - 64f).coerceIn(140f, 320f).dp
        }
    }
    if (windowHeightDp < 480) {
        return (windowHeightDp * 0.46f).coerceIn(136f, 210f).dp
    }
    return 320.dp
}

/** Maximum height for bottom sheets so they never overflow a flip cover screen or landscape phone. */
fun adaptiveSheetMaxHeightDp(windowHeightDp: Int, defaultMaxDp: Float = 520f): Dp =
    (windowHeightDp * 0.82f).coerceIn(180f, defaultMaxDp).dp

/** Decides how many inline icons fit in the chat screen's top bar before overflowing to the menu. */
fun chatTopBarActionBudget(paneWidthDp: Int, isCoverScreen: Boolean): ChatTopBarCapacity = when {
    isCoverScreen || paneWidthDp < 340 -> ChatTopBarCapacity.MINIMAL
    paneWidthDp < 420 -> ChatTopBarCapacity.COMPACT
    else -> ChatTopBarCapacity.FULL
}

/** Column count for the attachment picker sheet based on available pane width. */
fun adaptiveAttachmentColumns(paneWidthDp: Int): Int = when {
    paneWidthDp < 330 -> 3
    paneWidthDp < 600 -> 4
    else -> 6
}

/** Picture-in-picture self-view size (width to height) for video calls across form factors. */
fun adaptivePipSize(windowWidthDp: Int, windowHeightDp: Int): Pair<Dp, Dp> = when {
    windowWidthDp < 500 && windowHeightDp < 500 -> 64.dp to 84.dp
    windowWidthDp < 370 -> 80.dp to 106.dp
    windowWidthDp >= 600 && windowHeightDp >= 480 -> 112.dp to 148.dp
    windowHeightDp < 480 -> 72.dp to 96.dp
    else -> 96.dp to 128.dp
}

/** Login QR code square size clamped to fit flip cover screens, narrow outer displays, and half-panes. */
fun adaptiveQrSize(availableWidthDp: Int, availableHeightDp: Int): Dp =
    minOf(
        260,
        (availableWidthDp - 48).coerceAtLeast(132),
        (availableHeightDp * 0.56f).toInt().coerceAtLeast(132),
    ).dp

/** Converts the first [FoldingFeature] in [layoutInfo] into a dp-based [FoldPosture], or null if flat/absent. */
fun extractFoldPosture(layoutInfo: WindowLayoutInfo?, density: Float): FoldPosture? {
    val feature = layoutInfo?.displayFeatures?.filterIsInstance<FoldingFeature>()?.firstOrNull() ?: return null
    val d = density.coerceAtLeast(0.5f)
    val orientation = when (feature.orientation) {
        FoldingFeature.Orientation.VERTICAL -> FoldOrientation.VERTICAL
        FoldingFeature.Orientation.HORIZONTAL -> FoldOrientation.HORIZONTAL
        else -> return null
    }
    val bounds = feature.bounds
    return FoldPosture(
        orientation = orientation,
        isHalfOpened = feature.state == FoldingFeature.State.HALF_OPENED,
        isSeparating = feature.isSeparating,
        leftDp = bounds.left / d,
        topDp = bounds.top / d,
        rightDp = bounds.right / d,
        bottomDp = bounds.bottom / d,
    )
}

/** Current foldable layout metrics and posture for the active window. */
val LocalFoldableLayout = staticCompositionLocalOf { computeFoldableLayout(412, 915, 412) }

/**
 * Observes Jetpack WindowManager [FoldingFeature] updates and live Compose window constraints,
 * exposing [LocalFoldableLayout] to the entire subtree.
 */
@Composable
fun ProvideFoldableLayout(activity: Activity?, content: @Composable () -> Unit) {
    val layoutFlow = remember(activity) {
        activity?.let { act ->
            runCatching { WindowInfoTracker.getOrCreate(act).windowLayoutInfo(act) }.getOrNull()
        } ?: emptyFlow()
    }
    val layoutInfo by layoutFlow.collectAsStateWithLifecycle(initialValue = null)
    val smallestWidthDp = LocalConfiguration.current.smallestScreenWidthDp
    val density = LocalDensity.current.density

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val widthDp = maxWidth.value.roundToInt()
        val heightDp = maxHeight.value.roundToInt()
        val posture = remember(layoutInfo, density) { extractFoldPosture(layoutInfo, density) }
        val state = remember(widthDp, heightDp, smallestWidthDp, posture) {
            computeFoldableLayout(widthDp, heightDp, smallestWidthDp, posture)
        }
        CompositionLocalProvider(LocalFoldableLayout provides state, content = content)
    }
}

/** System bar insets combined with display cutouts (protects Flip cover camera cutouts and landscape notches). */
@Composable
fun safeSystemBarInsets(): WindowInsets = WindowInsets.systemBars.union(WindowInsets.displayCutout)

/** Top app bar insets combined with horizontal and top display cutouts. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun safeTopBarInsets(): WindowInsets = TopAppBarDefaults.windowInsets.union(
    WindowInsets.displayCutout.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Top),
)

/**
 * Top app bar that switches to a compact single-row [TopAppBar] on cover screens and compact-height
 * windows, keeping [MediumFlexibleTopAppBar] everywhere else.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun AdaptiveTopAppBar(
    title: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    navigationIcon: @Composable () -> Unit = {},
    actions: @Composable RowScope.() -> Unit = {},
    colors: TopAppBarColors = TopAppBarDefaults.topAppBarColors(),
    scrollBehavior: TopAppBarScrollBehavior? = null,
    windowInsets: WindowInsets = safeTopBarInsets(),
) {
    if (LocalFoldableLayout.current.isCompactHeight) {
        TopAppBar(
            title = title,
            modifier = modifier,
            navigationIcon = navigationIcon,
            actions = actions,
            colors = colors,
            windowInsets = windowInsets,
        )
    } else {
        MediumFlexibleTopAppBar(
            title = title,
            modifier = modifier,
            navigationIcon = navigationIcon,
            actions = actions,
            colors = colors,
            windowInsets = windowInsets,
            scrollBehavior = scrollBehavior,
        )
    }
}

/** Centers single-pane lists/forms at a comfortable reading width on wide unfolded inner displays and tablets. */
@Composable
fun ReadableWidthContainer(
    modifier: Modifier = Modifier,
    maxWidth: Dp = 640.dp,
    content: @Composable () -> Unit,
) {
    Box(modifier.fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
        Box(Modifier.widthIn(max = maxWidth).fillMaxWidth()) {
            content()
        }
    }
}

/** Renders an empty hinge spacer for physical separating hinges, or a crisp [VerticalDivider] on seamless creases/flat screens. */
@Composable
fun HingeDividerOrGap(gapWidthDp: Float) {
    if (gapWidthDp > MIN_PHYSICAL_HINGE_DP) {
        Spacer(
            Modifier
                .width(gapWidthDp.dp)
                .fillMaxHeight()
                .background(MaterialTheme.colorScheme.surfaceContainerLowest),
        )
    } else {
        VerticalDivider()
    }
}
