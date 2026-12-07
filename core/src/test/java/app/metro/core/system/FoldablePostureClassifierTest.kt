package app.metro.core.system

import org.junit.Assert.assertEquals
import org.junit.Test

class FoldablePostureClassifierTest {
    @Test
    fun `galaxy z fold cover and unfolded classify accurately`() {
        assertEquals(
            DevicePostureClass.COMPACT_OR_COVER,
            FoldablePostureClassifier.classify(widthDp = 344f, heightDp = 832f),
        )
        assertEquals(
            DevicePostureClass.EXPANDED_INNER,
            FoldablePostureClassifier.classify(widthDp = 690f, heightDp = 820f),
        )
    }

    @Test
    fun `pixel pro fold and oneplus open classify accurately`() {
        assertEquals(
            DevicePostureClass.COMPACT_OR_COVER,
            FoldablePostureClassifier.classify(widthDp = 412f, heightDp = 915f),
        )
        assertEquals(
            DevicePostureClass.EXPANDED_INNER,
            FoldablePostureClassifier.classify(widthDp = 851f, heightDp = 882f),
        )
        assertEquals(
            DevicePostureClass.EXPANDED_INNER,
            FoldablePostureClassifier.classify(widthDp = 710f, heightDp = 780f),
        )
    }

    @Test
    fun `clamshell flip and rotated slab phone stay compact`() {
        // Galaxy Z Flip / Motorola Razr unfolded tall portrait
        assertEquals(
            DevicePostureClass.COMPACT_OR_COVER,
            FoldablePostureClassifier.classify(widthDp = 412f, heightDp = 960f),
        )
        // Standard slab phone rotated into landscape (880x412dp) must NOT jump to Fold inner layout
        assertEquals(
            DevicePostureClass.COMPACT_OR_COVER,
            FoldablePostureClassifier.classify(widthDp = 880f, heightDp = 412f),
        )
    }

    @Test
    fun `samsung dex external display classifies as expanded`() {
        assertEquals(
            DevicePostureClass.EXPANDED_INNER,
            FoldablePostureClassifier.classify(widthDp = 1280f, heightDp = 720f, isExternalDisplay = true),
        )
        assertEquals(
            DevicePostureClass.EXPANDED_INNER,
            FoldablePostureClassifier.classify(widthDp = 960f, heightDp = 460f, isExternalDisplay = true),
        )
    }
}
