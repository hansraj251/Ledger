package com.ledger.app.play.arrowmaze

import androidx.activity.compose.BackHandler
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private val MazeBg = Color(0xFF10151D)
private val MazePanel = Color(0xFF1B2430)
private val MazeCell = Color(0xFF253140)
private val MazeGold = Color(0xFFF0BE55)
private val MazeBlue = Color(0xFF78B8FF)
private val MazeRed = Color(0xFFFF626B)

@Composable
fun ArrowMazeScreen(onBack: () -> Unit) {
    var board by remember { mutableStateOf(ArrowMazeEngine.generate()) }
    var animatingId by remember { mutableIntStateOf(-1) }
    var blockedId by remember { mutableIntStateOf(-1) }
    var busy by remember { mutableStateOf(false) }
    var showComplete by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    BackHandler(onBack = onBack)

    LaunchedEffect(board.isComplete) {
        if (board.isComplete) showComplete = true
    }

    Surface(modifier = Modifier.fillMaxSize(), color = MazeBg) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .windowInsetsPadding(WindowInsets.safeDrawing)
                .padding(horizontal = 18.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(0.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth().height(48.dp)
            ) {
                IconButton(onClick = onBack) {
                    Icon(Icons.Outlined.ArrowBack, contentDescription = "Back", tint = Color.White)
                }
                Column(Modifier.weight(1f)) {
                    Text("ARROW MAZE", color = Color.White, fontSize = 17.sp, fontWeight = FontWeight.Black, letterSpacing = 1.1.sp)
                    Text("CLEAR THE PATH", color = Color(0xFF8292A5), fontSize = 9.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.5.sp)
                }
                Surface(color = MazePanel, shape = CircleShape) {
                    IconButton(onClick = {
                        board = ArrowMazeEngine.generate()
                        showComplete = false
                        blockedId = -1
                        animatingId = -1
                        busy = false
                    }) {
                        Icon(Icons.Outlined.Refresh, contentDescription = "Restart", tint = MazeBlue)
                    }
                    Spacer(Modifier.height(6.dp))
                }
            }

            Spacer(Modifier.height(14.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(9.dp), modifier = Modifier.fillMaxWidth()) {
                StatPanel("SCORE", board.score.toString(), MazeGold, Modifier.weight(1f))
                StatPanel("CLEARED", board.successfulMoves.toString(), MazeBlue, Modifier.weight(1f))
                StatPanel("BLOCKED", board.failedMoves.toString(), MazeRed, Modifier.weight(1f))
            }

            Spacer(Modifier.height(12.dp))
            Box(
                modifier = Modifier.weight(1f).fillMaxWidth(),
                contentAlignment = Alignment.Center
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .widthIn(max = 520.dp)
                        .background(MazePanel, RoundedCornerShape(25.dp))
                        .border(1.dp, Color(0xFF2B394A), RoundedCornerShape(25.dp))
                        .padding(10.dp)
                ) {
                    val cells = remember(board.rows, board.columns) { (0 until board.rows * board.columns).toList() }
                    val byCell = remember(board.arrows) { board.arrows.associateBy { it.row * board.columns + it.column } }
                    LazyVerticalGrid(
                        columns = GridCells.Fixed(board.columns),
                        userScrollEnabled = false,
                        modifier = Modifier.fillMaxWidth().aspectRatio((board.columns.toFloat() / board.rows.toFloat()) * 0.92f),
                        verticalArrangement = Arrangement.spacedBy(7.dp),
                        horizontalArrangement = Arrangement.spacedBy(7.dp)
                    ) {
                        items(cells) { cell ->
                            val arrow = byCell[cell]
                            Box(
                                modifier = Modifier
                                    .aspectRatio(0.92f)
                                    .background(
                                        if (arrow == null) Color(0xFF202B38) else MazeCell,
                                        RoundedCornerShape(9.dp)
                                    )
                                    .border(0.6.dp, Color(0xFF304052), RoundedCornerShape(9.dp)),
                                contentAlignment = Alignment.Center
                            ) {
                                if (arrow != null) {
                                    val isMoving = animatingId == arrow.id
                                    val isBlocked = blockedId == arrow.id
                                    val progress by animateFloatAsState(
                                        targetValue = if (isMoving) 1f else 0f,
                                        animationSpec = tween(durationMillis = 270),
                                        label = "arrowExit"
                                    )
                                    val pulse by animateFloatAsState(
                                        targetValue = if (isBlocked) 1.16f else 1f,
                                        animationSpec = tween(durationMillis = 110),
                                        label = "blockedPulse"
                                    )
                                    Text(
                                        text = arrow.direction.glyph,
                                        color = when {
                                            isBlocked -> MazeRed
                                            isMoving -> MazeGold
                                            else -> Color(0xFFE8F0FA)
                                        },
                                        fontSize = 23.sp,
                                        fontWeight = FontWeight.Bold,
                                        modifier = Modifier
                                            .scale(if (isBlocked) pulse else 1f + (progress * 0.12f))
                                            .graphicsLayer {
                                                translationX = arrow.direction.dx * 112f * progress
                                                translationY = arrow.direction.dy * 112f * progress
                                                alpha = if (isMoving) 1f - progress else 1f
                                            }
                                            .clickable(enabled = !busy) {
                                                busy = true
                                                val result = ArrowMazeEngine.attempt(board, arrow.id)
                                                scope.launch {
                                                    when (result) {
                                                        is ArrowMoveResult.Cleared -> {
                                                            animatingId = arrow.id
                                                            delay(275)
                                                            board = result.board
                                                        }
                                                        is ArrowMoveResult.Blocked -> {
                                                            blockedId = arrow.id
                                                            delay(230)
                                                            board = result.board
                                                        }
                                                        ArrowMoveResult.AlreadyCleared -> Unit
                                                    }
                                                    animatingId = -1
                                                    blockedId = -1
                                                    busy = false
                                                }
                                            }
                                    )
                                }
                            }
                        }
                    }
                }
            }

            Spacer(Modifier.height(10.dp))
            Surface(
                color = MazePanel,
                shape = RoundedCornerShape(30.dp),
                modifier = Modifier.align(Alignment.CenterHorizontally)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp)
                ) {
                    Box(Modifier.size(6.dp).background(MazeGold, CircleShape))
                    Text("TAP AN ARROW TO CLEAR ITS PATH", color = Color(0xFFAAB7C7), fontSize = 9.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 0.7.sp)
                }
            }
            Spacer(Modifier.height(8.dp))
        }
    }

    if (showComplete) {
        AlertDialog(
            onDismissRequest = { showComplete = false },
            title = { Text("MAZE CLEARED", fontWeight = FontWeight.Black) },
            text = { Text("Score  ${board.score}\nSuccessful moves  ${board.successfulMoves}") },
            confirmButton = {
                TextButton(onClick = {
                    board = ArrowMazeEngine.generate()
                    showComplete = false
                }) { Text("PLAY AGAIN") }
            },
            dismissButton = { TextButton(onClick = onBack) { Text("EXIT") } }
        )
    }
}

@Composable
private fun StatPanel(label: String, value: String, accent: Color, modifier: Modifier = Modifier) {
    Column(
        modifier = modifier
            .background(MazePanel, RoundedCornerShape(16.dp))
            .border(1.dp, Color(0xFF2B394A), RoundedCornerShape(16.dp))
            .padding(horizontal = 13.dp, vertical = 12.dp)
            .animateContentSize()
    ) {
        Text(label, color = Color(0xFF8E9BAB), fontSize = 9.sp, fontWeight = FontWeight.Bold, letterSpacing = 0.8.sp)
        Spacer(Modifier.height(4.dp))
        Text(value, color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.ExtraBold)
        Spacer(Modifier.height(2.dp))
        Box(Modifier.width(22.dp).height(2.dp).background(accent, RoundedCornerShape(2.dp)))
    }
}
