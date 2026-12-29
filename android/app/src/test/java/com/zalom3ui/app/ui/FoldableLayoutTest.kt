package com.zalom3ui.app.ui

import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FoldableLayoutTest {

    @Test
    fun flipCoverScreensClassifyAsCover() {
        val zFlip5 = computeFoldableLayout(widthDp = 288, heightDp = 276, smallestWidthDp = 276)
        assertEquals(WindowFormFactor.COVER_SCREEN, zFlip5.formFactor)
        assertTrue(zFlip5.isCoverScreen)
        assertTrue(zFlip5.isCompactHeight)
        assertTrue(zFlip5.isNarrowWidth)
        assertFalse(zFlip5.isTwoPane)

        val zFlip7 = computeFoldableLayout(widthDp = 342, heightDp = 304, smallestWidthDp = 304)
        assertEquals(WindowFormFactor.COVER_SCREEN, zFlip7.formFactor)
        assertTrue(zFlip7.isCoverScreen)
        assertFalse(zFlip7.isTwoPane)

        val razrPlus = computeFoldableLayout(widthDp = 368, heightDp = 368, smallestWidthDp = 368)
        assertEquals(WindowFormFactor.COVER_SCREEN, razrPlus.formFactor)
        assertTrue(razrPlus.isCoverScreen)
        assertFalse(razrPlus.isTwoPane)
    }

    @Test
    fun narrowOuterScreensClassifyAndStaySinglePane() {
        val zFoldOuter = computeFoldableLayout(widthDp = 344, heightDp = 882, smallestWidthDp = 344)
        assertEquals(WindowFormFactor.NARROW_OUTER, zFoldOuter.formFactor)
        assertTrue(zFoldOuter.isNarrowOuter)
        assertTrue(zFoldOuter.isNarrowWidth)
        assertFalse(zFoldOuter.isCoverScreen)
        assertFalse(zFoldOuter.isTwoPane)

        val zFold5Outer = computeFoldableLayout(widthDp = 320, heightDp = 820, smallestWidthDp = 320)
        assertEquals(WindowFormFactor.NARROW_OUTER, zFold5Outer.formFactor)
        assertFalse(zFold5Outer.isTwoPane)
    }

    @Test
    fun unfoldedBookFoldsEnableTwoPaneEvenBelow700dp() {
        val zFoldInner = computeFoldableLayout(widthDp = 673, heightDp = 841, smallestWidthDp = 673)
        assertEquals(WindowFormFactor.UNFOLDED_INNER, zFoldInner.formFactor)
        assertTrue(zFoldInner.isTwoPane)
        val width = listPaneWidth(673)
        assertTrue("Expected 673dp list pane in 248..296dp, got $width", width in 248.dp..296.dp)

        val pixelFoldInner = computeFoldableLayout(widthDp = 700, heightDp = 640, smallestWidthDp = 640)
        assertEquals(WindowFormFactor.UNFOLDED_INNER, pixelFoldInner.formFactor)
        assertTrue(pixelFoldInner.isTwoPane)

        val expanded = computeFoldableLayout(widthDp = 900, heightDp = 700, smallestWidthDp = 700)
        assertEquals(WindowFormFactor.EXPANDED, expanded.formFactor)
        assertTrue(expanded.isTwoPane)
    }

    @Test
    fun phoneLandscapeAndSplitScreenStaySinglePane() {
        val phoneLandscape = computeFoldableLayout(widthDp = 800, heightDp = 380, smallestWidthDp = 380)
        assertEquals(WindowFormFactor.COMPACT_LANDSCAPE, phoneLandscape.formFactor)
        assertTrue(phoneLandscape.isCompactHeight)
        assertFalse(phoneLandscape.isTwoPane)

        val splitScreen = computeFoldableLayout(widthDp = 420, heightDp = 680, smallestWidthDp = 420)
        assertEquals(WindowFormFactor.COMPACT_PHONE, splitScreen.formFactor)
        assertFalse(splitScreen.isTwoPane)
    }

    @Test
    fun bendingASeamlessFoldNeverMovesTheSplit() {
        // What WindowManager reports for a seamless folding screen: the crease separates only while half-opened.
        val flat = FoldPosture(
            orientation = FoldOrientation.VERTICAL,
            isHalfOpened = false,
            isSeparating = false,
            leftDp = 340f,
            topDp = 0f,
            rightDp = 340f,
            bottomDp = 840f,
        )
        val bent = flat.copy(isHalfOpened = true, isSeparating = true)
        assertTrue(computeFoldableLayout(680, 840, 680, bent).isBookMode)
        for (posture in listOf(null, flat, bent)) {
            val layout = computeFoldableLayout(680, 840, 680, posture)
            assertTrue(layout.isTwoPane)
            assertNull(layout.hingeLeftPaneWidthDp)
            assertEquals(0f, layout.hingeGapWidthDp)
            assertEquals(listPaneWidth(680), adaptiveListPaneWidth(680, posture))
            // Nor does bending switch a narrower window between one and two panes.
            assertFalse(computeFoldableLayout(560, 840, 560, posture?.copy(leftDp = 280f, rightDp = 280f)).isTwoPane)
        }
    }

    @Test
    fun physicalHingeSplitsThePanes() {
        val physicalHinge = FoldPosture(
            orientation = FoldOrientation.VERTICAL,
            isHalfOpened = true,
            isSeparating = true,
            leftDp = 326f,
            topDp = 0f,
            rightDp = 354f,
            bottomDp = 840f,
        )
        val hingeLayout = computeFoldableLayout(680, 840, 680, physicalHinge)
        assertEquals(326f, hingeLayout.hingeLeftPaneWidthDp)
        assertEquals(28f, hingeLayout.hingeGapWidthDp)
        assertEquals(326.dp, adaptiveListPaneWidth(680, physicalHinge))
    }

    @Test
    fun tabletopModeAndDegenerateHingeBoundsAreHandled() {
        val tabletop = FoldPosture(
            orientation = FoldOrientation.HORIZONTAL,
            isHalfOpened = true,
            isSeparating = true,
            leftDp = 0f,
            topDp = 360f,
            rightDp = 412f,
            bottomDp = 360f,
        )
        val tabletopLayout = computeFoldableLayout(412, 720, 412, tabletop)
        assertTrue(tabletopLayout.isTabletopMode)
        assertEquals(360f, tabletopLayout.hingeTopPaneHeightDp)
        assertEquals(0f, tabletopLayout.hingeGapHeightDp)
        assertEquals(296.dp, adaptiveDrawerHeightDp(720, tabletop))

        val tinyTopHalf = FoldPosture(
            orientation = FoldOrientation.HORIZONTAL,
            isHalfOpened = true,
            isSeparating = true,
            leftDp = 0f,
            topDp = 120f,
            rightDp = 412f,
            bottomDp = 120f,
        )
        val badTabletop = computeFoldableLayout(412, 720, 412, tinyTopHalf)
        assertNull(badTabletop.hingeTopPaneHeightDp)
        assertEquals(0f, badTabletop.hingeGapHeightDp)

        val invertedHinge = FoldPosture(
            orientation = FoldOrientation.VERTICAL,
            isHalfOpened = true,
            isSeparating = true,
            leftDp = 400f,
            topDp = 0f,
            rightDp = 300f,
            bottomDp = 800f,
        )
        val badBook = computeFoldableLayout(700, 800, 700, invertedHinge)
        assertNull(badBook.hingeLeftPaneWidthDp)
        assertEquals(320.dp, adaptiveListPaneWidth(700, invertedHinge))
    }

    @Test
    fun adaptiveHelpersScaleProperlyAcrossFormFactors() {
        assertEquals(ChatTopBarCapacity.MINIMAL, chatTopBarActionBudget(288, isCoverScreen = true))
        assertEquals(ChatTopBarCapacity.MINIMAL, chatTopBarActionBudget(320, isCoverScreen = false))
        assertEquals(ChatTopBarCapacity.COMPACT, chatTopBarActionBudget(380, isCoverScreen = false))
        assertEquals(ChatTopBarCapacity.FULL, chatTopBarActionBudget(460, isCoverScreen = false))

        assertEquals(3, adaptiveAttachmentColumns(288))
        assertEquals(4, adaptiveAttachmentColumns(412))
        assertEquals(6, adaptiveAttachmentColumns(673))

        assertEquals(64.dp to 84.dp, adaptivePipSize(288, 276))
        assertEquals(80.dp to 106.dp, adaptivePipSize(344, 882))
        assertEquals(112.dp to 148.dp, adaptivePipSize(673, 841))
        assertEquals(72.dp to 96.dp, adaptivePipSize(800, 380))
        assertEquals(96.dp to 128.dp, adaptivePipSize(412, 915))

        assertTrue(adaptiveBubbleMaxWidth(300.dp) > 300.dp * 0.80f)
        assertEquals(480.dp, adaptiveBubbleMaxWidth(800.dp))

        val coverMediaH = adaptiveMediaMaxHeightDp(aspect = 0.6f, paneWidthDp = 288f, windowHeightDp = 276f, isCoverScreen = true)
        assertTrue("Expected compact cover media height <= 125dp, got $coverMediaH", coverMediaH <= 125f)

        assertTrue(adaptiveDrawerHeightDp(276) <= 210.dp)
        assertEquals(320.dp, adaptiveDrawerHeightDp(915))

        assertEquals(226.32f, adaptiveSheetMaxHeightDp(276).value, 0.5f)
        assertEquals(520.dp, adaptiveSheetMaxHeightDp(915))

        assertEquals(154.dp, adaptiveQrSize(288, 276))
        assertEquals(260.dp, adaptiveQrSize(412, 915))
    }
}
