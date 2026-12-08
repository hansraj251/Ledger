package com.ledger.app.play.arrowmaze

enum class ArrowDirection(val dx: Int, val dy: Int, val glyph: String) {
    UP(0, -1, "↑"),
    RIGHT(1, 0, "→"),
    DOWN(0, 1, "↓"),
    LEFT(-1, 0, "←");

    fun opposite(): ArrowDirection = when (this) {
        UP -> DOWN
        RIGHT -> LEFT
        DOWN -> UP
        LEFT -> RIGHT
    }
}

data class MazeArrow(
    val id: Int,
    val row: Int,
    val column: Int,
    val direction: ArrowDirection,
    val clearedBy: String? = null
)

data class ArrowMazeBoard(
    val rows: Int,
    val columns: Int,
    val arrows: List<MazeArrow>,
    val moveCount: Int = 0,
    val successfulMoves: Int = 0,
    val failedMoves: Int = 0,
    val score: Int = 0
) {
    val isComplete: Boolean
        get() = arrows.isEmpty()
}

sealed interface ArrowMoveResult {
    data class Cleared(
        val arrow: MazeArrow,
        val board: ArrowMazeBoard
    ) : ArrowMoveResult

    data class Blocked(
        val arrow: MazeArrow,
        val board: ArrowMazeBoard
    ) : ArrowMoveResult

    data object AlreadyCleared : ArrowMoveResult
}
