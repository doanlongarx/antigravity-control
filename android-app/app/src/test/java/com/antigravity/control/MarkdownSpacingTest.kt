package com.antigravity.control

import com.antigravity.control.ui.components.MdBlock
import com.antigravity.control.ui.components.computeBlockGapDp
import com.antigravity.control.ui.components.parseMarkdownBlocks
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MarkdownSpacingTest {

    @Test
    fun tightBulletsHaveCompactDesktopGap() {
        val blocks = parseMarkdownBlocks("- Muc 1\n- Muc 2\n  - Con 1")
        assertEquals(3, blocks.size)
        assertFalse(blocks[1].hadBlankLineBefore)
        assertEquals(3f, computeBlockGapDp(blocks[0].block, blocks[1].block, blocks[1].hadBlankLineBefore), 0.01f)
        assertEquals(2.5f, computeBlockGapDp(blocks[1].block, blocks[2].block, blocks[2].hadBlankLineBefore), 0.01f)
    }

    @Test
    fun looseBulletsAndParagraphsUseLargerGap() {
        val blocks = parseMarkdownBlocks("Doan 1\n\nDoan 2\n\n- A\n\n- B")
        assertEquals(4, blocks.size)
        assertTrue(blocks[1].hadBlankLineBefore)
        assertEquals(10f, computeBlockGapDp(blocks[0].block, blocks[1].block, blocks[1].hadBlankLineBefore), 0.01f)
        assertEquals(8f, computeBlockGapDp(blocks[2].block, blocks[3].block, blocks[3].hadBlankLineBefore), 0.01f)
    }

    @Test
    fun headingSticksCloserToFollowingContentThanPrecedingContent() {
        val blocks = parseMarkdownBlocks("Mo dau\n\n### Tieu de\n- Y 1\n- Y 2\n\nKet thuc")
        assertEquals(5, blocks.size)
        val beforeHeading = computeBlockGapDp(blocks[0].block, blocks[1].block, blocks[1].hadBlankLineBefore)
        val afterHeading = computeBlockGapDp(blocks[1].block, blocks[2].block, blocks[2].hadBlankLineBefore)
        val betweenBullets = computeBlockGapDp(blocks[2].block, blocks[3].block, blocks[3].hadBlankLineBefore)
        val afterList = computeBlockGapDp(blocks[3].block, blocks[4].block, blocks[4].hadBlankLineBefore)

        assertEquals(13f, beforeHeading, 0.01f)
        assertEquals(4f, afterHeading, 0.01f)
        assertEquals(3f, betweenBullets, 0.01f)
        assertEquals(10f, afterList, 0.01f)
    }

    @Test
    fun bulletIndentedContinuationStaysInsideItem() {
        val blocks = parseMarkdownBlocks("- Dong 1\n  dong tiep theo\nDoan moi")
        assertEquals(2, blocks.size)
        assertEquals(MdBlock.Bullet(0, "Dong 1\ndong tiep theo"), blocks[0].block)
        assertEquals(MdBlock.Paragraph("Doan moi"), blocks[1].block)
    }
}
