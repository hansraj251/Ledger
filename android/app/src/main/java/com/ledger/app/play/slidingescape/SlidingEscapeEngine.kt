package com.ledger.app.play.slidingescape

enum class SlidingOrientation {
    HORIZONTAL,
    VERTICAL,
    SQUARE
}

enum class SlidingExitSide {
    LEFT,
    RIGHT,
    TOP,
    BOTTOM
}

/**
 * Coordinates and dimensions use half-cell units.
 *
 * Board: 12 x 12 units (visually 6 x 6 cells).
 * A 1 x 1 block = 2 x 2 units.
 * A 1 x 1.5 block = 2 x 3 units.
 * A 1 x 2 block = 2 x 4 units.
 * A 1 x 2.5 block = 2 x 5 units.
 * A 1 x 3 block = 2 x 6 units.
 */
data class SlidingBlock(
    val id: String,
    val x: Int,
    val y: Int,
    val width: Int,
    val height: Int,
    val orientation: SlidingOrientation,
    val isTarget: Boolean = false
)

data class SlidingPuzzleLevel(
    val id: Int,
    val title: String,
    val blocks: List<SlidingBlock>,
    val exitSide: SlidingExitSide,
    val exitOffset: Int,
    val isSolved: Boolean = false
)

object SlidingEscapeEngine {

    const val BOARD_SIZE = 12
    const val CELL_SIZE = 2
    const val EXIT_WIDTH = 2

    private val allowedLengths = setOf(2, 3, 4, 5, 6)

    fun validateLevel(level: SlidingPuzzleLevel): List<String> {
        val errors = mutableListOf<String>()

        if (level.id < 0) errors += "Level ID cannot be negative."

        if (level.title.isBlank()) errors += "Level title is required."

        if (level.blocks.isEmpty()) errors += "At least one block is required."

        if (level.blocks.map { it.id }.distinct().size != level.blocks.size) {
            errors += "Block IDs must be unique."
        }

        if (level.blocks.count { it.isTarget } != 1) {
            errors += "Exactly one target block is required."
        }

        if (level.exitOffset !in 0..(BOARD_SIZE - EXIT_WIDTH)) {
            errors += "Exit offset is outside the board."
        }

        level.blocks.forEach { block ->
            if (block.id.isBlank()) {
                errors += "Block ID cannot be blank."
            }

            if (block.width <= 0 || block.height <= 0) {
                errors += "${block.id}: dimensions must be positive."
                return@forEach
            }

            if (block.x < 0 || block.y < 0 ||
                block.x + block.width > BOARD_SIZE ||
                block.y + block.height > BOARD_SIZE
            ) {
                errors += "${block.id}: block is outside the board."
            }

            when (block.orientation) {
                SlidingOrientation.HORIZONTAL -> {
                    if (block.height != CELL_SIZE ||
                        block.width !in allowedLengths
                    ) {
                        errors += "${block.id}: invalid horizontal dimensions."
                    }
                }

                SlidingOrientation.VERTICAL -> {
                    if (block.width != CELL_SIZE ||
                        block.height !in allowedLengths
                    ) {
                        errors += "${block.id}: invalid vertical dimensions."
                    }
                }

                SlidingOrientation.SQUARE -> {
                    if (block.width != CELL_SIZE ||
                        block.height != CELL_SIZE
                    ) {
                        errors += "${block.id}: square blocks must be 1 x 1."
                    }
                }
            }

            if (block.isTarget &&
                (block.orientation != SlidingOrientation.SQUARE ||
                    block.width != CELL_SIZE ||
                    block.height != CELL_SIZE)
            ) {
                errors += "Target block must be a 1 x 1 square."
            }
        }

        for (i in level.blocks.indices) {
            for (j in i + 1 until level.blocks.size) {
                if (overlaps(level.blocks[i], level.blocks[j])) {
                    errors += "Blocks ${level.blocks[i].id} and ${level.blocks[j].id} overlap."
                }
            }
        }

        return errors.distinct()
    }

    fun isValidLevel(level: SlidingPuzzleLevel): Boolean =
        validateLevel(level).isEmpty()

    fun canMove(
        level: SlidingPuzzleLevel,
        blockId: String,
        dx: Int,
        dy: Int
    ): Boolean {
        if (level.isSolved || (dx == 0 && dy == 0)) return false

        // A single move must be along one axis.
        if (dx != 0 && dy != 0) return false

        val block = level.blocks.firstOrNull { it.id == blockId }
            ?: return false

        val directionAllowed = when (block.orientation) {
            SlidingOrientation.HORIZONTAL -> dy == 0
            SlidingOrientation.VERTICAL -> dx == 0
            SlidingOrientation.SQUARE -> true
        }

        if (!directionAllowed) return false

        val steps = maxOf(kotlin.math.abs(dx), kotlin.math.abs(dy))
        val stepX = dx.compareTo(0)
        val stepY = dy.compareTo(0)

        // Check every half-cell step, not just the final position.
        for (step in 1..steps) {
            val candidate = block.copy(
                x = block.x + stepX * step,
                y = block.y + stepY * step
            )

            if (!isInsideBoard(candidate)) return false

            if (level.blocks.any {
                    it.id != blockId && overlaps(candidate, it)
                }
            ) {
                return false
            }
        }

        return true
    }

    fun move(
        level: SlidingPuzzleLevel,
        blockId: String,
        dx: Int,
        dy: Int
    ): SlidingPuzzleLevel? {
        if (!canMove(level, blockId, dx, dy)) return null

        return level.copy(
            blocks = level.blocks.map { block ->
                if (block.id == blockId) {
                    block.copy(x = block.x + dx, y = block.y + dy)
                } else {
                    block
                }
            }
        )
    }

    /**
     * The target must touch the selected board edge and cover
     * the complete two-half-unit exit opening.
     */
    fun canExit(level: SlidingPuzzleLevel): Boolean {
        if (level.isSolved) return false

        val target = level.blocks.singleOrNull { it.isTarget }
            ?: return false

        val aligned = when (level.exitSide) {
            SlidingExitSide.LEFT ->
                target.x == 0 &&
                    coversExit(target.y, target.y + target.height, level.exitOffset)

            SlidingExitSide.RIGHT ->
                target.x + target.width == BOARD_SIZE &&
                    coversExit(target.y, target.y + target.height, level.exitOffset)

            SlidingExitSide.TOP ->
                target.y == 0 &&
                    coversExit(target.x, target.x + target.width, level.exitOffset)

            SlidingExitSide.BOTTOM ->
                target.y + target.height == BOARD_SIZE &&
                    coversExit(target.x, target.x + target.width, level.exitOffset)
        }

        return aligned
    }

    /**
     * Removes the target block after a valid exit.
     * Returns null if the target has not reached its exit.
     */
    fun exit(level: SlidingPuzzleLevel): SlidingPuzzleLevel? {
        if (!canExit(level)) return null

        return level.copy(
            blocks = level.blocks.filterNot { it.isTarget },
            isSolved = true
        )
    }

    private fun coversExit(start: Int, end: Int, offset: Int): Boolean =
        start <= offset && end >= offset + EXIT_WIDTH

    private fun isInsideBoard(block: SlidingBlock): Boolean =
        block.x >= 0 &&
            block.y >= 0 &&
            block.x + block.width <= BOARD_SIZE &&
            block.y + block.height <= BOARD_SIZE

    private fun overlaps(a: SlidingBlock, b: SlidingBlock): Boolean =
        a.x < b.x + b.width &&
            a.x + a.width > b.x &&
            a.y < b.y + b.height &&
            a.y + a.height > b.y
}
