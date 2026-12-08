package com.ledger.app.play.arrowmaze

import kotlin.random.Random

/**
 * Deterministic game rules shared by the single-player implementation.
 *
 * The multiplayer implementation validates moves on the server; these models
 * are also used to decode the shared board state.
 */
object ArrowMazeEngine {
    const val CORRECT_MOVE_POINTS = 10
    const val WRONG_MOVE_PENALTY = 5

    fun generate(
        rows: Int = 10,
        columns: Int = 7,
        seed: Long = Random.nextLong()
    ): ArrowMazeBoard {
        require(rows in 5..12 && columns in 5..12)

        val random = Random(seed)
        val cells = (0 until rows)
            .flatMap { row -> (0 until columns).map { column -> row to column } }
            .shuffled(random)

        val arrows = cells
            .take((rows * columns * 0.58).toInt())
            .mapIndexed { index, (row, column) ->
                MazeArrow(
                    id = index + 1,
                    row = row,
                    column = column,
                    direction = ArrowDirection.entries[random.nextInt(4)]
                )
            }

        return ArrowMazeBoard(
            rows = rows,
            columns = columns,
            arrows = arrows
        )
    }

    fun attempt(
        board: ArrowMazeBoard,
        arrowId: Int,
        playerId: String = "solo"
    ): ArrowMoveResult {
        val arrow = board.arrows.firstOrNull { it.id == arrowId }
            ?: return ArrowMoveResult.AlreadyCleared

        val occupied = board.arrows
            .asSequence()
            .filter { it.id != arrowId }
            .map { it.row to it.column }
            .toHashSet()

        var row = arrow.row + arrow.direction.dy
        var column = arrow.column + arrow.direction.dx

        while (row in 0 until board.rows && column in 0 until board.columns) {
            if ((row to column) in occupied) {
                val reversedArrow = arrow.copy(direction = arrow.direction.opposite())
                val updatedArrows = board.arrows.map {
                    if (it.id == arrowId) reversedArrow else it
                }
                val failedBoard = board.copy(
                    arrows = updatedArrows,
                    moveCount = board.moveCount + 1,
                    failedMoves = board.failedMoves + 1,
                    score = (board.score - WRONG_MOVE_PENALTY).coerceAtLeast(0)
                )
                return ArrowMoveResult.Blocked(
                    arrow = arrow,
                    board = failedBoard
                )
            }

            row += arrow.direction.dy
            column += arrow.direction.dx
        }

        val updatedBoard = board.copy(
            arrows = board.arrows.filterNot { it.id == arrowId },
            moveCount = board.moveCount + 1,
            successfulMoves = board.successfulMoves + 1,
            score = board.score + CORRECT_MOVE_POINTS
        )

        return ArrowMoveResult.Cleared(
            arrow = arrow.copy(clearedBy = playerId),
            board = updatedBoard
        )
    }
}
