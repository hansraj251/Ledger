package com.ledger.app.ui

import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ledger.app.cloudgroup.BlockPuzzleLeaderboardEntry
import com.ledger.app.cloudgroup.BlockPuzzleRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.UUID
import kotlin.random.Random

private val BlockInk = Color(0xFF172033)
private val BlockMuted = Color(0xFF697386)
private val BlockBlue = Color(0xFF246BCE)
private val BlockPaleBlue = Color(0xFFEAF2FF)
private val BlockCanvas = Color(0xFFF7F9FC)
private val BlockLine = Color(0xFFE5EAF2)
private val BlockPalette = listOf(
    Color(0xFF3478D4), Color(0xFF16A085), Color(0xFF8E63CE),
    Color(0xFFE49A35), Color(0xFFE16B78), Color(0xFF269BB5), Color(0xFF64748B)
)

private val BlockShapes: List<List<Pair<Int, Int>>> = listOf(
    listOf(0 to 0),
    listOf(0 to 0, 0 to 1),
    listOf(0 to 0, 0 to 1, 0 to 2),
    listOf(0 to 0, 1 to 0, 2 to 0),
    listOf(0 to 0, 0 to 1, 1 to 0, 1 to 1),
    listOf(0 to 0, 1 to 0, 2 to 0, 2 to 1),
    listOf(0 to 1, 1 to 0, 1 to 1, 1 to 2),
    listOf(0 to 0, 0 to 1, 0 to 2, 0 to 3),
    listOf(0 to 0, 1 to 0, 2 to 0, 3 to 0),
    listOf(0 to 0, 1 to 0, 1 to 1, 2 to 1),
    listOf(0 to 1, 1 to 0, 1 to 1, 2 to 1),
    listOf(0 to 0, 0 to 1, 1 to 1, 1 to 2)
)

@Composable
fun BlockPuzzleGameScreen(
    onBack: () -> Unit,
    currentDisplayName: String?,
    isPlayerProfileResolved: Boolean,
    onRequestPlayerName: () -> Unit
) {
    val context = LocalContext.current
    val prefs = remember(context) {
        context.getSharedPreferences("ledger_block_puzzle", Context.MODE_PRIVATE)
    }
    val repository = remember { BlockPuzzleRepository() }
    var bestScore by rememberSaveable { mutableIntStateOf(prefs.getInt("best_score", 0)) }
    var onlineBestScore by rememberSaveable { mutableIntStateOf(0) }
    var score by rememberSaveable { mutableIntStateOf(0) }
    var selectedPiece by rememberSaveable { mutableIntStateOf(0) }
    var gameOver by rememberSaveable { mutableStateOf(false) }
    var screen by rememberSaveable { mutableStateOf("game") }
    var onlineUserId by remember { mutableStateOf<String?>(null) }
    var leaderboard by remember { mutableStateOf<List<BlockPuzzleLeaderboardEntry>>(emptyList()) }
    var leaderboardLoading by remember { mutableStateOf(false) }
    var leaderboardError by remember { mutableStateOf<String?>(null) }
    var submissionError by remember { mutableStateOf<String?>(null) }
    var gameSessionId by rememberSaveable { mutableStateOf(UUID.randomUUID().toString()) }
    var lastSyncedScore by rememberSaveable { mutableIntStateOf(0) }
    var retrySyncTrigger by remember { mutableIntStateOf(0) }
    var leaderboardRefreshTrigger by remember { mutableIntStateOf(0) }
    val board = remember { mutableStateListOf<Int>().apply { repeat(100) { add(0) } } }
    val pieces = remember { mutableStateListOf<Int>().apply { repeat(3) { add(Random.nextInt(BlockShapes.size)) } } }

    fun canPlace(shapeId: Int, startRow: Int, startCol: Int): Boolean {
        if (shapeId !in BlockShapes.indices) return false
        return BlockShapes[shapeId].all { (dr, dc) ->
            val row = startRow + dr
            val col = startCol + dc
            row in 0 until 10 && col in 0 until 10 && board[row * 10 + col] == 0
        }
    }

    fun hasAnyMove(): Boolean = pieces.any { shapeId ->
        shapeId >= 0 && (0 until 10).any { row -> (0 until 10).any { col -> canPlace(shapeId, row, col) } }
    }

    val activeShapeId = pieces.getOrNull(selectedPiece)?.takeIf { it >= 0 } ?: -1

    fun newGame() {
        for (i in 0 until 100) board[i] = 0
        for (i in 0 until 3) pieces[i] = Random.nextInt(BlockShapes.size)
        score = 0
        selectedPiece = 0
        gameOver = false
        gameSessionId = UUID.randomUUID().toString()
        lastSyncedScore = 0
        submissionError = null
    }

    fun placeSelected(row: Int, col: Int) {
        if (gameOver || selectedPiece !in 0..2) return
        val shapeId = pieces[selectedPiece]
        if (shapeId < 0 || !canPlace(shapeId, row, col)) return

        val shape = BlockShapes[shapeId]
        shape.forEach { (dr, dc) -> board[(row + dr) * 10 + col + dc] = shapeId + 1 }
        score += shape.size
        pieces[selectedPiece] = -1

        val fullRows = (0 until 10).filter { r -> (0 until 10).all { c -> board[r * 10 + c] != 0 } }
        val fullCols = (0 until 10).filter { c -> (0 until 10).all { r -> board[r * 10 + c] != 0 } }
        if (fullRows.isNotEmpty() || fullCols.isNotEmpty()) {
            val clearIndices = buildSet {
                fullRows.forEach { r -> (0 until 10).forEach { c -> add(r * 10 + c) } }
                fullCols.forEach { c -> (0 until 10).forEach { r -> add(r * 10 + c) } }
            }
            clearIndices.forEach { board[it] = 0 }
            score += (fullRows.size + fullCols.size) * 10
        }

        if (score > bestScore) {
            bestScore = score
            prefs.edit().putInt("best_score", bestScore).apply()
        }

        if (pieces.all { it < 0 }) {
            for (i in 0 until 3) pieces[i] = Random.nextInt(BlockShapes.size)
            selectedPiece = 0
        }
        if (!hasAnyMove()) gameOver = true
    }

    BackHandler(enabled = screen == "leaderboard") {
        screen = "game"
    }

    LaunchedEffect(Unit) {
        try {
            onlineUserId = withContext(Dispatchers.IO) { repository.loadCurrentUserId() }
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            leaderboardError = error.message ?: "Could not connect to Ledger Online."
        }
    }

    LaunchedEffect(onlineUserId, screen, leaderboardRefreshTrigger) {
        if (onlineUserId != null) {
            leaderboardLoading = true
            leaderboardError = null
            try {
                leaderboard = withContext(Dispatchers.IO) { repository.getLeaderboard() }
                onlineBestScore = leaderboard.firstOrNull { it.userId == onlineUserId }?.bestScore ?: 0
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                leaderboardError = error.message ?: "Could not load Block Puzzle leaderboard."
            } finally {
                leaderboardLoading = false
            }
        }
    }

    LaunchedEffect(onlineUserId, gameSessionId, currentDisplayName, retrySyncTrigger) {
        if (onlineUserId != null && !currentDisplayName.isNullOrBlank()) {
            // Observe score changes without cancelling an in-flight network request.
            // Multiple rapid moves are coalesced; the latest score for this same
            // game session is submitted, keeping one game record per session.
            snapshotFlow { score }.collect { scoreToSync ->
                if (scoreToSync > 0 && scoreToSync > lastSyncedScore) {
                    try {
                        val result = withContext(Dispatchers.IO) {
                            repository.submitScore(gameSessionId, scoreToSync)
                        }
                        onlineBestScore = result.bestScore
                        lastSyncedScore = maxOf(lastSyncedScore, scoreToSync)
                        submissionError = null
                        leaderboardRefreshTrigger++
                    } catch (error: CancellationException) {
                        throw error
                    } catch (error: Exception) {
                        submissionError = error.message ?: "Could not sync your score."
                    }
                }
            }
        }
    }

    LaunchedEffect(onlineUserId, currentDisplayName, isPlayerProfileResolved) {
        if (onlineUserId != null && isPlayerProfileResolved && currentDisplayName.isNullOrBlank()) {
            onRequestPlayerName()
        }
    }

    if (screen == "leaderboard") {
        BlockPuzzleLeaderboardScreen(
            entries = leaderboard,
            currentUserId = onlineUserId,
            loading = leaderboardLoading,
            error = leaderboardError,
            onBack = { screen = "game" },
            onRefresh = { leaderboardRefreshTrigger++ }
        )
    } else {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            ScoreCard("SCORE", score.toString(), Modifier.weight(1f), highlighted = true)
            ScoreCard("BEST SCORE", maxOf(bestScore, onlineBestScore).toString(), Modifier.weight(1f))
        }

        val topPlayer = leaderboard.firstOrNull()
        Card(
            modifier = Modifier.fillMaxWidth().clickable {
                screen = "leaderboard"
                if (onlineUserId != null && isPlayerProfileResolved && currentDisplayName.isNullOrBlank()) {
                    onRequestPlayerName()
                }
            },
            shape = RoundedCornerShape(18.dp),
            colors = CardDefaults.cardColors(containerColor = Color(0xFFF2F6FF)),
            border = androidx.compose.foundation.BorderStroke(1.dp, Color(0xFFDCE7FA))
        ) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 13.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Surface(shape = RoundedCornerShape(13.dp), color = Color(0xFFFFE8A3)) {
                    Text("🏆", modifier = Modifier.padding(10.dp), fontSize = 22.sp)
                }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text("LEADERBOARD", color = BlockBlue, fontSize = 10.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = 0.8.sp)
                    Text(
                        when {
                            leaderboardLoading && topPlayer == null -> "Loading top player…"
                            topPlayer != null -> topPlayer.displayName
                            onlineUserId == null -> "Connect Ledger Online to compete"
                            else -> "No scores yet — be the first!"
                        },
                        color = BlockInk, fontSize = 14.sp, fontWeight = FontWeight.Bold, maxLines = 1
                    )
                }
                Column(horizontalAlignment = Alignment.End) {
                    Text(topPlayer?.bestScore?.toString() ?: "—", color = BlockBlue, fontSize = 22.sp, fontWeight = FontWeight.ExtraBold)
                    Text("TOP SCORE", color = BlockMuted, fontSize = 8.sp, fontWeight = FontWeight.Bold)
                }
            }
        }

        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(22.dp),
            colors = CardDefaults.cardColors(containerColor = Color.White),
            border = androidx.compose.foundation.BorderStroke(1.dp, BlockLine),
            elevation = CardDefaults.cardElevation(defaultElevation = 1.dp)
        ) {
            Column(
                modifier = Modifier.fillMaxWidth().padding(10.dp),
                verticalArrangement = Arrangement.spacedBy(9.dp)
            ) {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(14.dp),
                    color = BlockCanvas
                ) {
                    Column(
                        modifier = Modifier.padding(6.dp),
                        verticalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        repeat(10) { row ->
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                                repeat(10) { col ->
                                    val cell = board[row * 10 + col]
                                    val isValidAnchor = cell == 0 && activeShapeId >= 0 && canPlace(activeShapeId, row, col)
                                    val targetColor = when {
                                        cell != 0 -> BlockPalette[(cell - 1) % BlockPalette.size]
                                        isValidAnchor -> Color(0xFFDCEAFF)
                                        else -> Color(0xFFE9EEF5)
                                    }
                                    val cellColor by animateColorAsState(targetColor, label = "block-cell")
                                    Box(
                                        modifier = Modifier
                                            .weight(1f)
                                            .aspectRatio(1f)
                                            .clip(RoundedCornerShape(3.dp))
                                            .background(cellColor)
                                            .then(
                                                when {
                                                    isValidAnchor -> Modifier.border(1.dp, Color(0xFF78A9F0), RoundedCornerShape(3.dp))
                                                    cell == 0 -> Modifier.border(0.6.dp, Color(0xFFE0E7F0), RoundedCornerShape(3.dp))
                                                    else -> Modifier
                                                }
                                            )
                                            .clickable(enabled = !gameOver) { placeSelected(row, col) }
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                repeat(3) { index ->
                    val shapeId = pieces[index]
                    val selected = selectedPiece == index && shapeId >= 0
                    val cardColor by animateColorAsState(
                        if (selected) BlockPaleBlue else Color.White,
                        label = "piece-card"
                    )
                    val borderColor by animateColorAsState(
                        if (selected) BlockBlue else BlockLine,
                        label = "piece-border"
                    )
                    Card(
                        modifier = Modifier
                            .weight(1f)
                            .height(94.dp)
                            .clickable(enabled = shapeId >= 0 && !gameOver) { selectedPiece = index },
                        shape = RoundedCornerShape(16.dp),
                        colors = CardDefaults.cardColors(containerColor = cardColor),
                        border = androidx.compose.foundation.BorderStroke(if (selected) 2.dp else 1.dp, borderColor),
                        elevation = CardDefaults.cardElevation(defaultElevation = if (selected) 2.dp else 0.dp)
                    ) {
                        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            if (shapeId >= 0) {
                                ShapePreview(shapeId)
                            } else {
                                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                    Text("✓", color = Color(0xFF23845B), fontSize = 19.sp, fontWeight = FontWeight.Bold)
                                    Text("USED", color = BlockMuted, fontSize = 9.sp, fontWeight = FontWeight.Bold, letterSpacing = 0.6.sp)
                                }
                            }
                        }
                    }
                }
            }
        }

        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            OutlinedButton(
                onClick = onBack,
                modifier = Modifier.weight(1f).height(48.dp),
                shape = RoundedCornerShape(14.dp)
            ) {
                Text("Exit", fontWeight = FontWeight.SemiBold)
            }
            Button(
                onClick = { newGame() },
                modifier = Modifier.weight(1f).height(48.dp),
                shape = RoundedCornerShape(14.dp),
                colors = ButtonDefaults.buttonColors(containerColor = BlockBlue)
            ) {
                Text("New Game", fontWeight = FontWeight.SemiBold)
            }
        }

    }
    }

    if (gameOver && screen == "game") {
        AlertDialog(
            onDismissRequest = { },
            shape = RoundedCornerShape(26.dp),
            containerColor = Color.White,
            title = { Text("Game Over", color = BlockInk, fontWeight = FontWeight.ExtraBold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
                    Text("No more blocks can fit on the board.", color = BlockMuted)
                    if (onlineUserId == null) {
                        Text("Connect Ledger Online to submit your score to the global leaderboard.", color = BlockMuted, fontSize = 11.sp)
                    } else if (lastSyncedScore >= score && score > 0) {
                        Text("✓ Score synced with Ledger Online", color = Color(0xFF23845B), fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                    } else if (submissionError != null) {
                        Text(submissionError.orEmpty(), color = Color(0xFFB54747), fontSize = 11.sp)
                        TextButton(onClick = { retrySyncTrigger++ }) { Text("Retry score sync", color = BlockBlue) }
                    } else {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 2.dp)
                            Text("Syncing score with Ledger Online…", color = BlockMuted, fontSize = 11.sp)
                        }
                    }
                    Surface(color = BlockCanvas, shape = RoundedCornerShape(14.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(12.dp),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text("YOUR SCORE", color = BlockMuted, fontSize = 9.sp, fontWeight = FontWeight.Bold)
                                Text(score.toString(), color = BlockInk, fontSize = 22.sp, fontWeight = FontWeight.ExtraBold)
                            }
                            Column(verticalArrangement = Arrangement.spacedBy(2.dp), horizontalAlignment = Alignment.End) {
                                Text("BEST SCORE", color = BlockMuted, fontSize = 9.sp, fontWeight = FontWeight.Bold)
                                Text(maxOf(bestScore, onlineBestScore).toString(), color = BlockBlue, fontSize = 22.sp, fontWeight = FontWeight.ExtraBold)
                            }
                        }
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = { newGame() },
                    colors = ButtonDefaults.buttonColors(containerColor = BlockBlue),
                    shape = RoundedCornerShape(12.dp)
                ) { Text("Play Again") }
            },
            dismissButton = {
                TextButton(onClick = onBack) { Text("Exit to Play", color = BlockMuted) }
            }
        )
    }
}

@Composable
private fun BlockPuzzleLeaderboardScreen(
    entries: List<BlockPuzzleLeaderboardEntry>,
    currentUserId: String?,
    loading: Boolean,
    error: String?,
    onBack: () -> Unit,
    onRefresh: () -> Unit
) {
    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = 12.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            TextButton(onClick = onBack) {
                Text("← Back to Game", color = BlockBlue, fontWeight = FontWeight.SemiBold)
            }
            IconButton(onClick = onRefresh, enabled = !loading) {
                if (loading) {
                    CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                } else {
                    Icon(
                        imageVector = Icons.Outlined.Refresh,
                        contentDescription = "Refresh leaderboard",
                        tint = BlockBlue
                    )
                }
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("🏆", fontSize = 27.sp)
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text("Global Leaderboard", color = BlockInk, fontSize = 20.sp, fontWeight = FontWeight.ExtraBold)
                Text("Ranked by highest personal best score", color = BlockMuted, fontSize = 11.sp)
            }
        }
        if (currentUserId == null) {
            Surface(color = BlockCanvas, shape = RoundedCornerShape(16.dp)) {
                Text(
                    "Connect your Ledger Online account to view and join the global leaderboard.",
                    modifier = Modifier.fillMaxWidth().padding(16.dp),
                    color = BlockMuted, fontSize = 13.sp
                )
            }
        } else if (loading) {
            CircularProgressIndicator(Modifier.align(Alignment.CenterHorizontally))
        } else if (error != null) {
            Text(error, color = Color(0xFFB54747), fontSize = 12.sp)
            OutlinedButton(onClick = onRefresh, modifier = Modifier.fillMaxWidth()) { Text("Try Again") }
        } else if (entries.isEmpty()) {
            Surface(color = BlockCanvas, shape = RoundedCornerShape(16.dp)) {
                Text(
                    "No scores have been submitted yet. Start placing blocks to publish your score.",
                    modifier = Modifier.fillMaxWidth().padding(16.dp),
                    color = BlockMuted, fontSize = 13.sp
                )
            }
        } else {
            entries.forEach { entry ->
                BlockPuzzleLeaderboardRow(entry, entry.userId == currentUserId)
            }
        }
    }
}

@Composable
private fun BlockPuzzleLeaderboardRow(
    entry: BlockPuzzleLeaderboardEntry,
    isMe: Boolean
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = if (isMe) BlockPaleBlue else Color(0xFFF7F9FC)
        ),
        border = if (isMe) androidx.compose.foundation.BorderStroke(1.dp, Color(0xFFD5E5FF)) else null,
        shape = RoundedCornerShape(15.dp)
    ) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                when (entry.rank) { 1 -> "🥇"; 2 -> "🥈"; 3 -> "🥉"; else -> "#${entry.rank}" },
                color = BlockInk, fontWeight = FontWeight.Bold, fontSize = 14.sp
            )
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    entry.displayName + if (isMe) "  (You)" else "",
                    color = BlockInk, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1
                )
                Text("${entry.gamesPlayed} games played", color = BlockMuted, fontSize = 10.sp)
            }
            Column(horizontalAlignment = Alignment.End) {
                Text(entry.bestScore.toString(), color = BlockBlue, fontSize = 20.sp, fontWeight = FontWeight.ExtraBold)
                Text("BEST SCORE", color = BlockMuted, fontSize = 8.sp, fontWeight = FontWeight.Bold)
            }
        }
    }
}

@Composable
private fun ScoreCard(
    label: String,
    value: String,
    modifier: Modifier = Modifier,
    highlighted: Boolean = false
) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(17.dp),
        color = if (highlighted) BlockPaleBlue else Color.White,
        border = androidx.compose.foundation.BorderStroke(
            1.dp,
            if (highlighted) Color(0xFFD5E5FF) else BlockLine
        )
    ) {
        Column(
            Modifier.padding(horizontal = 14.dp, vertical = 11.dp),
            verticalArrangement = Arrangement.spacedBy(3.dp)
        ) {
            Text(label, color = if (highlighted) BlockBlue else BlockMuted, fontSize = 9.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = 0.9.sp)
            Text(value, color = BlockInk, fontSize = 23.sp, fontWeight = FontWeight.ExtraBold)
        }
    }
}

@Composable
private fun ShapePreview(shapeId: Int) {
    val shape = BlockShapes[shapeId]
    val maxRow = (shape.maxOfOrNull { it.first } ?: 0) + 1
    val maxCol = (shape.maxOfOrNull { it.second } ?: 0) + 1
    Column(verticalArrangement = Arrangement.spacedBy(3.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        repeat(maxRow) { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                repeat(maxCol) { col ->
                    val filled = shape.any { it.first == row && it.second == col }
                    Box(
                        Modifier
                            .size(11.dp)
                            .clip(RoundedCornerShape(3.dp))
                            .background(if (filled) BlockPalette[shapeId % BlockPalette.size] else Color.Transparent)
                    )
                }
            }
        }
    }
}
