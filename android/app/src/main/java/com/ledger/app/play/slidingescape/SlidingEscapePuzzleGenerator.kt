package com.ledger.app.play.slidingescape

import kotlin.random.Random

object SlidingEscapePuzzleGenerator {

    private val random = Random.Default

    fun generate(): SlidingPuzzleLevel {
        var best: SlidingPuzzleLevel? = null
        var bestMoves = -1

        repeat(14) {
            val base = createSolvedLayout()
            var scrambled = scramble(base) ?: return@repeat

            if (!SlidingEscapeEngine.isValidLevel(scrambled)) return@repeat
            if (!hasValidOneByTwoPointFivePlacement(scrambled)) return@repeat
            if (!isTargetFarFromExit(scrambled)) return@repeat

            val solution = SlidingEscapeSolver.solve(
                scrambled,
                maxStates = 8000
            ) ?: return@repeat

            if (solution.moves > bestMoves) {
                best = scrambled
                bestMoves = solution.moves
            }

            if (solution.moves >= 12) {
                return scrambled.copy(
                    id = random.nextInt(100000, 999999),
                    title = "Random Challenge"
                )
            }
        }

        return (best ?: createFallback()).copy(
            id = random.nextInt(100000, 999999),
            title = "Random Challenge"
        )
    }

    private fun isTargetFarFromExit(level: SlidingPuzzleLevel): Boolean {
        val target = level.blocks.singleOrNull { it.isTarget } ?: return false
        val boardSize = SlidingEscapeEngine.BOARD_SIZE

        val distance = when (level.exitSide) {
            SlidingExitSide.LEFT -> target.x
            SlidingExitSide.RIGHT -> boardSize - target.x - target.width
            SlidingExitSide.TOP -> target.y
            SlidingExitSide.BOTTOM -> boardSize - target.y - target.height
        }

        return distance >= 4
    }

    private fun createSolvedLayout(): SlidingPuzzleLevel {
        val side = SlidingExitSide.values().random(random)
        val offset = listOf(2, 4, 6, 8).random(random)

        val target = when (side) {
            SlidingExitSide.LEFT -> SlidingBlock(
                "target", 10, offset, 2, 2,
                SlidingOrientation.SQUARE, true
            )
            SlidingExitSide.RIGHT -> SlidingBlock(
                "target", 0, offset, 2, 2,
                SlidingOrientation.SQUARE, true
            )
            SlidingExitSide.TOP -> SlidingBlock(
                "target", offset, 10, 2, 2,
                SlidingOrientation.SQUARE, true
            )
            SlidingExitSide.BOTTOM -> SlidingBlock(
                "target", offset, 0, 2, 2,
                SlidingOrientation.SQUARE, true
            )
        }

        val blocks = mutableListOf(target)

        for (index in 0 until 12) {
            val orientation = if (index == 0) {
                listOf(
                    SlidingOrientation.HORIZONTAL,
                    SlidingOrientation.VERTICAL
                ).random(random)
            } else {
                listOf(
                    SlidingOrientation.HORIZONTAL,
                    SlidingOrientation.VERTICAL,
                    SlidingOrientation.SQUARE
                ).random(random)
            }

            val length = if (index == 0) {
                6
            } else {
                listOf(3, 4, 5).random(random)
            }

            val width = if (orientation == SlidingOrientation.HORIZONTAL) length else 2
            val height = if (orientation == SlidingOrientation.VERTICAL) length else 2

            var placed = false

            for (attempt in 0 until 400) {
                val block = SlidingBlock(
                    id = "block_${index + 1}",
                    x = random.nextInt(0, SlidingEscapeEngine.BOARD_SIZE - width + 1),
                    y = random.nextInt(0, SlidingEscapeEngine.BOARD_SIZE - height + 1),
                    width = width,
                    height = height,
                    orientation = orientation
                )

                val overlaps = blocks.any {
                    it.x < block.x + block.width &&
                    it.x + it.width > block.x &&
                    it.y < block.y + block.height &&
                    it.y + it.height > block.y
                }

                val specialBlocks = blocks.filter {
                    isOneByTwoPointFive(it)
                }

                val specialPlacementAllowed = if (isOneByTwoPointFive(block)) {
                    specialBlocks.size < 2 &&
                        specialBlocks.none {
                            it.x == block.x || it.y == block.y
                        }
                } else {
                    true
                }

                if (!overlaps && specialPlacementAllowed) {
                    blocks.add(block)
                    placed = true
                    break
                }
            }

            if (!placed) continue
        }

        return SlidingPuzzleLevel(
            id = 1,
            title = "Random Challenge",
            blocks = blocks,
            exitSide = side,
            exitOffset = offset
        )
    }

    private fun scramble(
        initial: SlidingPuzzleLevel
    ): SlidingPuzzleLevel? {
        var current = initial

        val inwardDirection = when (current.exitSide) {
            SlidingExitSide.LEFT -> -1 to 0
            SlidingExitSide.RIGHT -> 1 to 0
            SlidingExitSide.TOP -> 0 to -1
            SlidingExitSide.BOTTOM -> 0 to 1
        }

        val targetMoves = (4..10).mapNotNull { distance ->
            SlidingEscapeEngine.move(
                current,
                "target",
                inwardDirection.first * distance,
                inwardDirection.second * distance
            )
        }

        if (targetMoves.isEmpty()) return null
        if (targetMoves.none { moved ->
                kotlin.math.abs(moved.blocks.first { it.isTarget }.x - initial.blocks.first { it.isTarget }.x) >= 4 ||
                kotlin.math.abs(moved.blocks.first { it.isTarget }.y - initial.blocks.first { it.isTarget }.y) >= 4
            }) return null

        current = targetMoves.random(random)

        repeat(24) {
            val possibleMoves = mutableListOf<SlidingPuzzleLevel>()

            for (block in current.blocks.filterNot { it.isTarget }) {
                val directions = when (block.orientation) {
                    SlidingOrientation.HORIZONTAL ->
                        listOf(-1 to 0, 1 to 0)

                    SlidingOrientation.VERTICAL ->
                        listOf(0 to -1, 0 to 1)

                    SlidingOrientation.SQUARE ->
                        listOf(-1 to 0, 1 to 0, 0 to -1, 0 to 1)
                }

                for ((dx, dy) in directions) {
                    for (distance in 4..10) {
                        val moved = SlidingEscapeEngine.move(
                            current,
                            block.id,
                            dx * distance,
                            dy * distance
                        )

                        if (moved != null) {
                            possibleMoves.add(moved)
                        } else {
                            break
                        }
                    }
                }
            }

            if (possibleMoves.isNotEmpty()) {
                current = possibleMoves.random(random)
            }
        }

        return current
    }

    private fun createFallback(): SlidingPuzzleLevel {
        val base = createSolvedLayout()
        val scrambled = scramble(base)

        return scrambled?.takeIf {
            hasValidOneByTwoPointFivePlacement(it)
        } ?: base
    }

    private fun isOneByTwoPointFive(block: SlidingBlock): Boolean {
        return (block.width == 2 && block.height == 5) ||
            (block.width == 5 && block.height == 2)
    }

    private fun hasValidOneByTwoPointFivePlacement(
        level: SlidingPuzzleLevel
    ): Boolean {
        val blocks = level.blocks.filter {
            isOneByTwoPointFive(it)
        }

        if (blocks.size > 2) return false

        if (blocks.size == 2) {
            val first = blocks[0]
            val second = blocks[1]

            if (first.x == second.x || first.y == second.y) {
                return false
            }
        }

        return true
    }

}
