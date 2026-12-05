package com.ledger.app.play.slidingescape

import org.junit.Assert.*
import org.junit.Test

class SlidingEscapeEngineTest {

    private fun sampleLevel(
        target: SlidingBlock = SlidingBlock(
            id = "target",
            x = 2,
            y = 2,
            width = 2,
            height = 2,
            orientation = SlidingOrientation.SQUARE,
            isTarget = true
        )
    ) = SlidingPuzzleLevel(
        id = 1,
        title = "Test",
        blocks = listOf(
            target,
            SlidingBlock(
                id = "horizontal",
                x = 4,
                y = 6,
                width = 4,
                height = 2,
                orientation = SlidingOrientation.HORIZONTAL
            ),
            SlidingBlock(
                id = "vertical",
                x = 8,
                y = 2,
                width = 2,
                height = 4,
                orientation = SlidingOrientation.VERTICAL
            )
        ),
        exitSide = SlidingExitSide.LEFT,
        exitOffset = 2
    )

    @Test
    fun validLevelHasNoErrors() {
        assertTrue(SlidingEscapeEngine.validateLevel(sampleLevel()).isEmpty())
    }

    @Test
    fun horizontalBlockMovesOnlyHorizontally() {
        val level = sampleLevel()

        assertTrue(SlidingEscapeEngine.canMove(level, "horizontal", 1, 0))
        assertFalse(SlidingEscapeEngine.canMove(level, "horizontal", 0, 1))
    }

    @Test
    fun verticalBlockMovesOnlyVertically() {
        val level = sampleLevel()

        assertTrue(SlidingEscapeEngine.canMove(level, "vertical", 0, 1))
        assertFalse(SlidingEscapeEngine.canMove(level, "vertical", 1, 0))
    }

    @Test
    fun squareTargetCanMoveInAllFourDirections() {
        val level = sampleLevel()

        assertTrue(SlidingEscapeEngine.canMove(level, "target", 1, 0))
        assertTrue(SlidingEscapeEngine.canMove(level, "target", -1, 0))
        assertTrue(SlidingEscapeEngine.canMove(level, "target", 0, 1))
        assertTrue(SlidingEscapeEngine.canMove(level, "target", 0, -1))
    }

    @Test
    fun diagonalMovementIsRejected() {
        assertFalse(
            SlidingEscapeEngine.canMove(sampleLevel(), "target", 1, 1)
        )
    }

    @Test
    fun movementCannotPassThroughAnotherBlock() {
        val level = sampleLevel().copy(
            blocks = listOf(
                SlidingBlock(
                    id = "target",
                    x = 2,
                    y = 2,
                    width = 2,
                    height = 2,
                    orientation = SlidingOrientation.SQUARE,
                    isTarget = true
                ),
                SlidingBlock(
                    id = "horizontal",
                    x = 4,
                    y = 2,
                    width = 4,
                    height = 2,
                    orientation = SlidingOrientation.HORIZONTAL
                )
            )
        )

        // Target is directly blocked on its right side.
        assertFalse(SlidingEscapeEngine.canMove(level, "target", 1, 0))
    }

    @Test
    fun movementCannotLeaveBoard() {
        val targetAtEdge = SlidingBlock(
            id = "target",
            x = 0,
            y = 2,
            width = 2,
            height = 2,
            orientation = SlidingOrientation.SQUARE,
            isTarget = true
        )

        val level = sampleLevel(targetAtEdge)

        assertFalse(SlidingEscapeEngine.canMove(level, "target", -1, 0))
    }

    @Test
    fun halfCellMovementIsSupported() {
        val level = sampleLevel()

        val moved = SlidingEscapeEngine.move(level, "target", 0, 1)

        assertNotNull(moved)
        assertEquals(3, moved!!.blocks.first { it.id == "target" }.y)
    }

    @Test
    fun blocksCannotOverlap() {
        val level = sampleLevel().copy(
            blocks = listOf(
                SlidingBlock(
                    id = "target",
                    x = 2,
                    y = 2,
                    width = 2,
                    height = 2,
                    orientation = SlidingOrientation.SQUARE,
                    isTarget = true
                ),
                SlidingBlock(
                    id = "other",
                    x = 3,
                    y = 3,
                    width = 2,
                    height = 2,
                    orientation = SlidingOrientation.SQUARE
                )
            )
        )

        assertTrue(SlidingEscapeEngine.validateLevel(level).any {
            it.contains("overlap")
        })
    }

    @Test
    fun targetCanExitOnlyWhenAlignedAtCorrectEdge() {
        val targetAtLeftEdge = SlidingBlock(
            id = "target",
            x = 0,
            y = 2,
            width = 2,
            height = 2,
            orientation = SlidingOrientation.SQUARE,
            isTarget = true
        )

        val level = sampleLevel(targetAtLeftEdge)

        assertTrue(SlidingEscapeEngine.canExit(level))
        assertNotNull(SlidingEscapeEngine.exit(level))
    }

    @Test
    fun targetCannotExitFromWrongEdge() {
        val targetAtRightEdge = SlidingBlock(
            id = "target",
            x = 10,
            y = 2,
            width = 2,
            height = 2,
            orientation = SlidingOrientation.SQUARE,
            isTarget = true
        )

        val level = sampleLevel(targetAtRightEdge)

        assertFalse(SlidingEscapeEngine.canExit(level))
        assertNull(SlidingEscapeEngine.exit(level))
    }

    @Test
    fun solvedLevelCannotMoveAgain() {
        val level = sampleLevel().copy(isSolved = true)

        assertFalse(SlidingEscapeEngine.canMove(level, "target", 1, 0))
    }
}
