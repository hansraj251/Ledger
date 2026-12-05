package com.ledger.app.play.slidingescape

import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.foundation.BorderStroke
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt

private val EscapeBackground = Color(0xFF101722)
private val EscapeBoardColor = Color(0xFF1B2736)
private val EscapeBlockColor = Color(0xFF657386)
private val EscapeBlockBorder = Color(0xFF9AA8B9)
private val EscapeTargetColor = Color(0xFFFFD778)
private val EscapeTargetBorder = Color(0xFFFFE7A8)
private val EscapeAccent = Color(0xFFE8B957)

@Composable
fun SlidingEscapeScreen(
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val preferences = remember {
        context.getSharedPreferences("sliding_escape_progress", Context.MODE_PRIVATE)
    }

    var puzzleKey by rememberSaveable { mutableIntStateOf(0) }
    var currentLevel by remember {
        mutableStateOf(SlidingEscapeLevels.all.first())
    }
    var originalLevel by remember {
        mutableStateOf(SlidingEscapeLevels.all.first())
    }
    var moveCount by remember { mutableIntStateOf(0) }
    var elapsedSeconds by remember { mutableIntStateOf(0) }
    var isGenerating by remember { mutableStateOf(true) }
    var showExitDialog by remember { mutableStateOf(false) }

    val undoHistory = remember {
        mutableStateListOf<Pair<SlidingPuzzleLevel, Int>>()
    }

    BackHandler { onBack() }

    LaunchedEffect(puzzleKey) {
        isGenerating = true
        showExitDialog = false

        val generated = kotlinx.coroutines.withContext(
            kotlinx.coroutines.Dispatchers.Default
        ) {
            SlidingEscapePuzzleGenerator.generate()
        }

        currentLevel = generated
        originalLevel = generated
        moveCount = 0
        elapsedSeconds = 0
        undoHistory.clear()
        isGenerating = false
    }

    LaunchedEffect(puzzleKey, currentLevel.isSolved, isGenerating) {
        while (!currentLevel.isSolved && !isGenerating) {
            delay(1000L)
            elapsedSeconds++
        }
    }

    LaunchedEffect(currentLevel.isSolved) {
        if (currentLevel.isSolved) {
            val oldBest = preferences.getInt("random_best_time", Int.MAX_VALUE)
            if (elapsedSeconds < oldBest) {
                preferences.edit().putInt("random_best_time", elapsedSeconds).apply()
            }

            val oldMoves = preferences.getInt("random_best_moves", Int.MAX_VALUE)
            if (moveCount < oldMoves) {
                preferences.edit().putInt("random_best_moves", moveCount).apply()
            }

            showExitDialog = true
        }
    }

    fun restartPuzzle() {
        currentLevel = originalLevel
        moveCount = 0
        elapsedSeconds = 0
        undoHistory.clear()
        showExitDialog = false
    }

    fun performMove(blockId: String, dx: Int, dy: Int) {
        val updated = SlidingEscapeEngine.move(currentLevel, blockId, dx, dy)
            ?: return

        undoHistory.add(currentLevel to moveCount)
        currentLevel = updated
        moveCount++
    }

    fun undoMove() {
        if (undoHistory.isEmpty()) return

        val previous = undoHistory.removeAt(undoHistory.lastIndex)
        currentLevel = previous.first
        moveCount = previous.second
    }

    fun slideOut() {
        val completed = SlidingEscapeEngine.exit(currentLevel) ?: return
        undoHistory.add(currentLevel to moveCount)
        currentLevel = completed
        moveCount++
    }

    val canExit = SlidingEscapeEngine.canExit(currentLevel)

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(EscapeBackground)
            .padding(start = 18.dp, end = 18.dp, top = 40.dp, bottom = 10.dp),
        verticalArrangement = Arrangement.spacedBy(20.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            TextButton(onClick = onBack) {
                Text("←", fontSize = 24.sp)
            }
            Spacer(Modifier.weight(1f))
            Text(
                "SLIDING ESCAPE",
                fontWeight = FontWeight.Bold,
                letterSpacing = 1.2.sp,
                color = EscapeAccent
            )
            Spacer(Modifier.weight(1f))
            Spacer(Modifier.width(48.dp))
        }

        Column(
            modifier = Modifier.fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(
                "MOVE THE GOLD BLOCK TO THE EXIT",
                style = MaterialTheme.typography.bodySmall,
                color = Color(0xFF9AA8B9)
            )
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceEvenly
        ) {
            EscapeStat("MOVES", moveCount.toString())
            EscapeStat("TIME", formatEscapeTime(elapsedSeconds))
        }

        Box(
            modifier = Modifier
                .fillMaxWidth(),
            contentAlignment = Alignment.Center
        ) {
            if (!isGenerating) {
                SlidingEscapeBoard(
                    level = currentLevel,
                    onMove = { blockId, dx, dy ->
                        performMove(blockId, dx, dy)
                    }
                )
            }
        }

        if (canExit && !isGenerating) {
            Button(
                onClick = { slideOut() },
                modifier = Modifier.fillMaxWidth().height(52.dp),
                shape = RoundedCornerShape(14.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = Color(0xFF263445),
                    contentColor = Color(0xFFE0E7F0)
                )
            ) {
                Text("SLIDE OUT  →", fontWeight = FontWeight.SemiBold)
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            OutlinedButton(
                onClick = { undoMove() },
                enabled = undoHistory.isNotEmpty() && !isGenerating,
                modifier = Modifier.weight(1f).height(52.dp),
                shape = RoundedCornerShape(14.dp),
                border = BorderStroke(1.dp, Color(0xFF52647A)),
                colors = ButtonDefaults.outlinedButtonColors(
                    containerColor = Color(0xFF263445),
                    contentColor = Color(0xFFE0E7F0),
                    disabledContainerColor = Color(0xFF202D3D),
                    disabledContentColor = Color(0xFF68778A)
                )
            ) {
                Text("Undo", fontWeight = FontWeight.SemiBold)
            }

            OutlinedButton(
                onClick = { restartPuzzle() },
                enabled = !isGenerating,
                modifier = Modifier.weight(1f).height(52.dp),
                shape = RoundedCornerShape(14.dp),
                border = BorderStroke(1.dp, Color(0xFF52647A)),
                colors = ButtonDefaults.outlinedButtonColors(
                    containerColor = Color(0xFF263445),
                    contentColor = Color(0xFFE0E7F0)
                )
            ) {
                Text("Reset", fontWeight = FontWeight.SemiBold)
            }

            Button(
                onClick = { puzzleKey++ },
                enabled = !isGenerating,
                modifier = Modifier.weight(1f).height(52.dp),
                shape = RoundedCornerShape(14.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = Color(0xFFFFD36B),
                    contentColor = Color(0xFF202D3D),
                    disabledContainerColor = Color(0xFF655B43),
                    disabledContentColor = Color(0xFFB9AD91)
                )
            ) {
                Text("New", fontWeight = FontWeight.Bold)
            }
        }

    }

    if (showExitDialog) {
        AlertDialog(
            onDismissRequest = { },
            shape = RoundedCornerShape(22.dp),
            containerColor = Color(0xFF202D3D),
            titleContentColor = Color(0xFFFFD778),
            textContentColor = Color(0xFFD4DCE7),
            tonalElevation = 12.dp,
            title = {
                Text(
                    "Puzzle Completed!",
                    fontWeight = FontWeight.Bold,
                    color = Color(0xFFFFD778)
                )
            },
            text = {
                Text(
                    "Solved in $moveCount moves and ${formatEscapeTime(elapsedSeconds)}.",
                    color = Color(0xFFD4DCE7),
                    style = MaterialTheme.typography.bodyLarge
                )
            },
            confirmButton = {
                Button(
                    onClick = { puzzleKey++ },
                    shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = Color(0xFFFFD36B),
                        contentColor = Color(0xFF202D3D)
                    )
                ) {
                    Text("NEW PUZZLE", fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                OutlinedButton(
                    onClick = {
                        showExitDialog = false
                        onBack()
                    },
                    shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.outlinedButtonColors(
                        contentColor = Color(0xFFD4DCE7)
                    )
                ) {
                    Text("EXIT", fontWeight = FontWeight.SemiBold)
                }
            }
        )
    }
}

@Composable
private fun SlidingEscapeBoard(
    level: SlidingPuzzleLevel,
    onMove: (String, Int, Int) -> Unit
) {
    val latestLevel = rememberUpdatedState(level)
    val latestOnMove = rememberUpdatedState(onMove)
    val coroutineScope = rememberCoroutineScope()
    val hapticFeedback = LocalHapticFeedback.current
    val blockCornerRadius = with(LocalDensity.current) { 10f.toDp() }

    val dragX = remember(level.id) { Animatable(0f) }
    val dragY = remember(level.id) { Animatable(0f) }

    var selectedBlockId by remember(level.id) {
        mutableStateOf<String?>(null)
    }

    Canvas(
        modifier = Modifier
            .fillMaxWidth()
            .aspectRatio(1f)
            .clip(RoundedCornerShape(blockCornerRadius))
            .pointerInput(level.id) {
                val unit = size.width / SlidingEscapeEngine.BOARD_SIZE.toFloat()
                var dragAxis = 0
                var activeId: String? = null

                detectDragGestures(
                    onDragStart = { offset ->
                        val board = latestLevel.value
                        activeId = board.blocks.lastOrNull { block ->
                            offset.x >= block.x * unit &&
                                offset.x <= (block.x + block.width) * unit &&
                                offset.y >= block.y * unit &&
                                offset.y <= (block.y + block.height) * unit
                        }?.id

                        dragAxis = 0
                        selectedBlockId = activeId
                    },
                    onDrag = { change, amount ->
                        change.consume()

                        val id = activeId ?: return@detectDragGestures
                        val board = latestLevel.value
                        val block = board.blocks.firstOrNull { it.id == id }
                            ?: return@detectDragGestures

                        if (dragAxis == 0) {
                            dragAxis = when (block.orientation) {
                                SlidingOrientation.HORIZONTAL -> 1
                                SlidingOrientation.VERTICAL -> 2
                                SlidingOrientation.SQUARE ->
                                    if (abs(amount.x) >= abs(amount.y)) 1 else 2
                            }
                        }

                        if (block.orientation == SlidingOrientation.SQUARE &&
                            dragAxis == 1 && abs(amount.y) > abs(amount.x) * 1.5f
                        ) {
                            dragAxis = 2
                        }

                        if (block.orientation == SlidingOrientation.SQUARE &&
                            dragAxis == 2 && abs(amount.x) > abs(amount.y) * 1.5f
                        ) {
                            dragAxis = 1
                        }

                        if (dragAxis == 1) {
                            var minUnits = -block.x.toFloat()
                            var maxUnits = (
                                SlidingEscapeEngine.BOARD_SIZE -
                                    block.x - block.width
                                ).toFloat()

                            board.blocks.filter { it.id != id }.forEach { other ->
                                val overlapsVertically =
                                    block.y < other.y + other.height &&
                                        block.y + block.height > other.y

                                if (overlapsVertically) {
                                    if (other.x + other.width <= block.x) {
                                        minUnits = maxOf(
                                            minUnits,
                                            (other.x + other.width - block.x).toFloat()
                                        )
                                    }
                                    if (other.x >= block.x + block.width) {
                                        maxUnits = minOf(
                                            maxUnits,
                                            (other.x - block.x - block.width).toFloat()
                                        )
                                    }
                                }
                            }

                            val minPx = minUnits * unit
                            val maxPx = maxUnits * unit
                            val next = (dragX.value + amount.x).coerceIn(minPx, maxPx)
                            coroutineScope.launch { dragX.snapTo(next) }
                            coroutineScope.launch { dragY.snapTo(0f) }
                        } else {
                            var minUnits = -block.y.toFloat()
                            var maxUnits = (
                                SlidingEscapeEngine.BOARD_SIZE -
                                    block.y - block.height
                                ).toFloat()

                            board.blocks.filter { it.id != id }.forEach { other ->
                                val overlapsHorizontally =
                                    block.x < other.x + other.width &&
                                        block.x + block.width > other.x

                                if (overlapsHorizontally) {
                                    if (other.y + other.height <= block.y) {
                                        minUnits = maxOf(
                                            minUnits,
                                            (other.y + other.height - block.y).toFloat()
                                        )
                                    }
                                    if (other.y >= block.y + block.height) {
                                        maxUnits = minOf(
                                            maxUnits,
                                            (other.y - block.y - block.height).toFloat()
                                        )
                                    }
                                }
                            }

                            val minPx = minUnits * unit
                            val maxPx = maxUnits * unit
                            val next = (dragY.value + amount.y).coerceIn(minPx, maxPx)
                            coroutineScope.launch { dragY.snapTo(next) }
                            coroutineScope.launch { dragX.snapTo(0f) }
                        }
                    },
                    onDragEnd = {
                        val id = activeId
                        val board = latestLevel.value
                        val block = board.blocks.firstOrNull { it.id == id }

                        var dx = 0
                        var dy = 0

                        if (block != null) {
                            if (dragAxis == 1) {
                                dx = dragX.value.div(unit).roundToInt()
                            } else if (dragAxis == 2) {
                                dy = dragY.value.div(unit).roundToInt()
                            }

                            var distance = maxOf(abs(dx), abs(dy))
                            val signX = dx.compareTo(0)
                            val signY = dy.compareTo(0)

                            while (distance > 0) {
                                val candidateX = signX * distance
                                val candidateY = signY * distance

                                if (SlidingEscapeEngine.canMove(
                                        board,
                                        block.id,
                                        candidateX,
                                        candidateY
                                    )
                                ) {
                                    dx = candidateX
                                    dy = candidateY
                                    break
                                }
                                distance--
                            }

                            if (distance == 0) {
                                dx = 0
                                dy = 0
                            }

                            if (dx != 0 || dy != 0) {
                                hapticFeedback.performHapticFeedback(
                                    HapticFeedbackType.TextHandleMove
                                )
                                latestOnMove.value(block.id, dx, dy)
                            }
                        }

                        val remainingX = dragX.value - dx * unit
                        val remainingY = dragY.value - dy * unit

                        coroutineScope.launch {
                            dragX.snapTo(remainingX)
                            dragY.snapTo(remainingY)

                            dragX.animateTo(
                                0f,
                                spring(
                                    dampingRatio = 0.78f,
                                    stiffness = 500f
                                )
                            )
                            dragY.animateTo(
                                0f,
                                spring(
                                    dampingRatio = 0.78f,
                                    stiffness = 500f
                                )
                            )

                            selectedBlockId = null
                        }

                        activeId = null
                    },
                    onDragCancel = {
                        activeId = null
                        coroutineScope.launch {
                            dragX.animateTo(0f, spring())
                            dragY.animateTo(0f, spring())
                            selectedBlockId = null
                        }
                    }
                )
            }
    ) {
        val unit = size.width / SlidingEscapeEngine.BOARD_SIZE.toFloat()
        val boardSize = size.width
        val board = latestLevel.value

        drawRoundRect(
            color = EscapeBoardColor,
            topLeft = Offset.Zero,
            size = Size(boardSize, boardSize),
            cornerRadius = CornerRadius(12f)
        )

        for (i in 1 until SlidingEscapeEngine.BOARD_SIZE) {
            val position = i * unit
            drawLine(Color(0xFF344458), Offset(position, 0f), Offset(position, boardSize), 1f)
            drawLine(Color(0xFF344458), Offset(0f, position), Offset(boardSize, position), 1f)
        }

        val exitStart = board.exitOffset * unit
        val exitEnd = (board.exitOffset + SlidingEscapeEngine.EXIT_WIDTH) * unit

        val exitAreaSize = SlidingEscapeEngine.EXIT_WIDTH * unit
        val exitLeft: Float
        val exitTop: Float

        when (board.exitSide) {
            SlidingExitSide.LEFT -> {
                exitLeft = 0f
                exitTop = exitStart
            }
            SlidingExitSide.RIGHT -> {
                exitLeft = boardSize - exitAreaSize
                exitTop = exitStart
            }
            SlidingExitSide.TOP -> {
                exitLeft = exitStart
                exitTop = 0f
            }
            SlidingExitSide.BOTTOM -> {
                exitLeft = exitStart
                exitTop = boardSize - exitAreaSize
            }
        }

        drawRoundRect(
            color = Color.White,
            topLeft = Offset(exitLeft + 3f, exitTop + 3f),
            size = Size(exitAreaSize - 6f, exitAreaSize - 6f),
            cornerRadius = CornerRadius(10f)
        )
        drawRoundRect(
            color = EscapeTargetBorder,
            topLeft = Offset(exitLeft + 3f, exitTop + 3f),
            size = Size(exitAreaSize - 6f, exitAreaSize - 6f),
            cornerRadius = CornerRadius(10f),
            style = Stroke(width = 3f)
        )

        val edgeWidth = 5f

        when (board.exitSide) {
            SlidingExitSide.LEFT -> {
                drawLine(Color(0xFFFFD778), Offset(0f, 0f), Offset(0f, exitStart), edgeWidth)
                drawLine(Color(0xFFFFD778), Offset(0f, exitEnd), Offset(0f, boardSize), edgeWidth)
            }
            SlidingExitSide.RIGHT -> {
                drawLine(Color(0xFFFFD778), Offset(boardSize, 0f), Offset(boardSize, exitStart), edgeWidth)
                drawLine(Color(0xFFFFD778), Offset(boardSize, exitEnd), Offset(boardSize, boardSize), edgeWidth)
            }
            SlidingExitSide.TOP -> {
                drawLine(Color(0xFFFFD778), Offset(0f, 0f), Offset(exitStart, 0f), edgeWidth)
                drawLine(Color(0xFFFFD778), Offset(exitEnd, 0f), Offset(boardSize, 0f), edgeWidth)
            }
            SlidingExitSide.BOTTOM -> {
                drawLine(Color(0xFFFFD778), Offset(0f, boardSize), Offset(exitStart, boardSize), edgeWidth)
                drawLine(Color(0xFFFFD778), Offset(exitEnd, boardSize), Offset(boardSize, boardSize), edgeWidth)
            }
        }

        board.blocks.forEach { block ->
            val offset = if (block.id == selectedBlockId) Offset(dragX.value, dragY.value) else Offset.Zero
            val left = block.x * unit + offset.x
            val top = block.y * unit + offset.y
            val blockWidth = block.width * unit
            val blockHeight = block.height * unit
            val inset = 3f

            drawRoundRect(
                color = Color(0x44000000),
                topLeft = Offset(left + inset, top + inset + 4f),
                size = Size(blockWidth - inset * 2, blockHeight - inset * 2),
                cornerRadius = CornerRadius(10f)
            )

            if (block.isTarget) {
                drawRoundRect(
                    brush = Brush.linearGradient(
                        colors = listOf(Color(0xFFFFF2C6), Color(0xFFFFD36B), Color(0xFFD99A2B)),
                        start = Offset(left, top),
                        end = Offset(left + blockWidth, top + blockHeight)
                    ),
                    topLeft = Offset(left + inset, top + inset),
                    size = Size(blockWidth - inset * 2, blockHeight - inset * 2),
                    cornerRadius = CornerRadius(10f)
                )
                drawRoundRect(
                    color = Color(0x66FFFFFF),
                    topLeft = Offset(left + inset + 3f, top + inset + 3f),
                    size = Size(blockWidth - inset * 2 - 6f, 3f),
                    cornerRadius = CornerRadius(2f)
                )
            } else {
                drawRoundRect(
                    brush = Brush.linearGradient(
                        colors = listOf(Color(0xFF8794A5), Color(0xFF657386), Color(0xFF465366)),
                        start = Offset(left, top),
                        end = Offset(left + blockWidth, top + blockHeight)
                    ),
                    topLeft = Offset(left + inset, top + inset),
                    size = Size(blockWidth - inset * 2, blockHeight - inset * 2),
                    cornerRadius = CornerRadius(10f)
                )
            }

            drawRoundRect(
                color = if (block.isTarget) Color(0xFFFFE7A8) else EscapeBlockBorder,
                topLeft = Offset(left + inset, top + inset),
                size = Size(blockWidth - inset * 2, blockHeight - inset * 2),
                cornerRadius = CornerRadius(10f),
                style = Stroke(
                    width = if (block.id == selectedBlockId) 3.5f else if (block.isTarget) 3f else 2f
                )
            )

            if (block.isTarget) {
                drawCircle(
                    color = Color(0xFFFFF1C5),
                    radius = unit * 0.12f,
                    center = Offset(left + blockWidth / 2f, top + blockHeight / 2f)
                )
            }
        }

        drawRoundRect(
            color = Color(0xFF8192A8),
            topLeft = Offset(2f, 2f),
            size = Size(boardSize - 4f, boardSize - 4f),
            cornerRadius = CornerRadius(12f),
            style = Stroke(width = 4f)
        )

    }
}

@Composable
private fun EscapeStat(
    label: String,
    value: String
) {
    Card(
        colors = CardDefaults.cardColors(containerColor = Color(0xFF202D3D)),
        shape = RoundedCornerShape(12.dp),
        border = androidx.compose.foundation.BorderStroke(1.dp, Color(0xFF39495D))
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 18.dp, vertical = 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(
                label,
                fontSize = 10.sp,
                fontWeight = FontWeight.SemiBold,
                color = Color(0xFF7A8492)
            )
            Text(
                value,
                fontSize = 17.sp,
                fontWeight = FontWeight.Bold,
                color = EscapeAccent
            )
        }
    }
}

private fun formatEscapeTime(seconds: Int): String {
    val minutes = seconds / 60
    val remainingSeconds = seconds % 60
    return "%02d:%02d".format(minutes, remainingSeconds)
}
