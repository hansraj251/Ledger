package com.ledger.app.play.slidingescape

data class SlidingLevelSolution(
    val moves: Int,
    val exploredStates: Int
)

object SlidingEscapeLevels {

    val all: List<SlidingPuzzleLevel> = listOf(
        SlidingPuzzleLevel(
            id = 1,
            title = "First Escape",
            exitSide = SlidingExitSide.LEFT,
            exitOffset = 4,
            blocks = listOf(
                SlidingBlock(
                    id = "target",
                    x = 2,
                    y = 4,
                    width = 2,
                    height = 2,
                    orientation = SlidingOrientation.SQUARE,
                    isTarget = true
                ),
                SlidingBlock(
                    id = "block_1",
                    x = 0,
                    y = 4,
                    width = 2,
                    height = 2,
                    orientation = SlidingOrientation.SQUARE
                )
            )
        ),

        SlidingPuzzleLevel(
            id = 2,
            title = "Clear the Path",
            exitSide = SlidingExitSide.RIGHT,
            exitOffset = 4,
            blocks = listOf(
                SlidingBlock(
                    id = "target",
                    x = 4,
                    y = 4,
                    width = 2,
                    height = 2,
                    orientation = SlidingOrientation.SQUARE,
                    isTarget = true
                ),
                SlidingBlock(
                    id = "block_1",
                    x = 6,
                    y = 4,
                    width = 2,
                    height = 2,
                    orientation = SlidingOrientation.SQUARE
                ),
                SlidingBlock(
                    id = "block_2",
                    x = 8,
                    y = 0,
                    width = 2,
                    height = 4,
                    orientation = SlidingOrientation.VERTICAL
                )
            )
        ),

        SlidingPuzzleLevel(
            id = 3,
            title = "Vertical Escape",
            exitSide = SlidingExitSide.TOP,
            exitOffset = 4,
            blocks = listOf(
                SlidingBlock(
                    id = "target",
                    x = 4,
                    y = 2,
                    width = 2,
                    height = 2,
                    orientation = SlidingOrientation.SQUARE,
                    isTarget = true
                ),
                SlidingBlock(
                    id = "block_1",
                    x = 0,
                    y = 0,
                    width = 2,
                    height = 2,
                    orientation = SlidingOrientation.SQUARE
                ),
                SlidingBlock(
                    id = "block_2",
                    x = 0,
                    y = 6,
                    width = 4,
                    height = 2,
                    orientation = SlidingOrientation.HORIZONTAL
                )
            )
        )
    )

    fun getLevel(id: Int): SlidingPuzzleLevel? =
        all.firstOrNull { it.id == id }
}

/**
 * Breadth-first search.
 *
 * One solver move represents sliding one complete block
 * to another reachable position, not each half-cell step.
 */
object SlidingEscapeSolver {

    private data class SearchNode(
        val level: SlidingPuzzleLevel,
        val moves: Int
    )

    fun solve(
        initial: SlidingPuzzleLevel,
        maxStates: Int = 50_000
    ): SlidingLevelSolution? {
        if (!SlidingEscapeEngine.isValidLevel(initial)) return null
        if (initial.isSolved) return SlidingLevelSolution(0, 1)

        val queue = ArrayDeque<SearchNode>()
        val visited = mutableSetOf<String>()

        queue.addLast(SearchNode(initial, 0))
        visited.add(stateKey(initial))

        var explored = 0

        while (queue.isNotEmpty() && explored < maxStates) {
            val current = queue.removeFirst()
            explored++

            if (SlidingEscapeEngine.canExit(current.level)) {
                return SlidingLevelSolution(current.moves, explored)
            }

            for (block in current.level.blocks) {
                val directions = when (block.orientation) {
                    SlidingOrientation.HORIZONTAL -> listOf(
                        -1 to 0, 1 to 0
                    )
                    SlidingOrientation.VERTICAL -> listOf(
                        0 to -1, 0 to 1
                    )
                    SlidingOrientation.SQUARE -> listOf(
                        -1 to 0, 1 to 0, 0 to -1, 0 to 1
                    )
                }

                for ((dx, dy) in directions) {
                    for (distance in 1..SlidingEscapeEngine.BOARD_SIZE) {
                        val next = SlidingEscapeEngine.move(
                            current.level,
                            block.id,
                            dx * distance,
                            dy * distance
                        ) ?: break

                        val key = stateKey(next)

                        if (visited.add(key)) {
                            queue.addLast(
                                SearchNode(next, current.moves + 1)
                            )
                        }
                    }
                }
            }
        }

        return null
    }

    private fun stateKey(level: SlidingPuzzleLevel): String =
        level.blocks
            .sortedBy { it.id }
            .joinToString("|") {
                "${it.id}:${it.x},${it.y}"
            }
}
