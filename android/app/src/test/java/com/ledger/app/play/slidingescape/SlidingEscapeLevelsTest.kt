package com.ledger.app.play.slidingescape

import org.junit.Assert.*
import org.junit.Test

class SlidingEscapeLevelsTest {

    @Test
    fun allStarterLevelsHaveValidLayouts() {
        SlidingEscapeLevels.all.forEach { level ->
            assertTrue(
                "Invalid level ${level.id}: ${SlidingEscapeEngine.validateLevel(level)}",
                SlidingEscapeEngine.isValidLevel(level)
            )
        }
    }

    @Test
    fun levelIdsAreUnique() {
        val ids = SlidingEscapeLevels.all.map { it.id }
        assertEquals(ids.size, ids.distinct().size)
    }

    @Test
    fun everyStarterLevelHasExactlyOneTarget() {
        SlidingEscapeLevels.all.forEach { level ->
            assertEquals(1, level.blocks.count { it.isTarget })
        }
    }

    @Test
    fun everyStarterLevelIsSolvable() {
        SlidingEscapeLevels.all.forEach { level ->
            val solution = SlidingEscapeSolver.solve(level)

            assertNotNull(
                "Level ${level.id} is not solvable",
                solution
            )
            assertTrue(solution!!.moves > 0)
        }
    }

    @Test
    fun solverFindsSimpleEscape() {
        val level = SlidingEscapeLevels.getLevel(1)!!

        val solution = SlidingEscapeSolver.solve(level)

        assertNotNull(solution)
        assertTrue(solution!!.exploredStates > 0)
    }

    @Test
    fun invalidLevelIsRejectedBySolver() {
        val invalid = SlidingEscapeLevels.getLevel(1)!!.copy(
            blocks = emptyList()
        )

        assertNull(SlidingEscapeSolver.solve(invalid))
    }

    @Test
    fun unknownLevelReturnsNull() {
        assertNull(SlidingEscapeLevels.getLevel(999))
    }
}
