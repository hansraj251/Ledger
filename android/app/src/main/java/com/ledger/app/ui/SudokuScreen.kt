package com.ledger.app.ui

import android.content.Context
import java.time.LocalDate
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.max
import kotlin.random.Random

private val SudokuInk = Color(0xFF172033)
private val SudokuMuted = Color(0xFF718096)
private val SudokuBlue = Color(0xFF246BCE)
private val SudokuPaleBlue = Color(0xFFEAF2FF)
private val SudokuLine = Color(0xFFD9E1EC)
private val SudokuSoft = Color(0xFFF5F7FB)
private val SudokuGreen = Color(0xFF16845B)
private val SudokuRed = Color(0xFFD9485F)
private val SudokuGold = Color(0xFFD69A28)

private data class SudokuSnapshot(
    val board: List<Int>,
    val notes: List<Set<Int>>,
    val selected: Int
)

private object SudokuEngine {
    fun generate(level: String, seed: Long? = null): Triple<List<Int>, List<Int>, List<Int>> {
        val random = seed?.let { Random(it) } ?: Random.Default
        val solution = MutableList(81) { 0 }
        fill(solution, random)
        val puzzle = solution.toMutableList()
        val target = when (level) {
            "Easy" -> 34
            "Medium" -> 43
            "Hard" -> 51
            else -> 56
        }
        val positions = (0..80).shuffled(random)
        var removed = 0
        for (position in positions) {
            if (removed >= target) break
            val old = puzzle[position]
            puzzle[position] = 0
            if (countSolutions(puzzle, 2) == 1) {
                removed++
            } else {
                puzzle[position] = old
            }
        }
        return Triple(puzzle.toList(), solution.toList(), puzzle.toList())
    }

    private fun fill(board: MutableList<Int>, random: Random): Boolean {
        val empty = board.indexOfFirst { it == 0 }
        if (empty == -1) return true
        val r = empty / 9
        val c = empty % 9
        for (number in (1..9).shuffled(random)) {
            if (isValid(board, r, c, number)) {
                board[empty] = number
                if (fill(board, random)) return true
                board[empty] = 0
            }
        }
        return false
    }

    private fun isValid(board: List<Int>, row: Int, col: Int, value: Int): Boolean {
        for (i in 0..8) {
            if (board[row * 9 + i] == value || board[i * 9 + col] == value) return false
        }
        val startRow = row / 3 * 3
        val startCol = col / 3 * 3
        for (r in startRow until startRow + 3) {
            for (c in startCol until startCol + 3) {
                if (board[r * 9 + c] == value) return false
            }
        }
        return true
    }

    private fun countSolutions(board: MutableList<Int>, limit: Int): Int {
        val empty = board.indexOfFirst { it == 0 }
        if (empty == -1) return 1
        val r = empty / 9
        val c = empty % 9
        var count = 0
        for (number in 1..9) {
            if (isValid(board, r, c, number)) {
                board[empty] = number
                count += countSolutions(board, limit - count)
                board[empty] = 0
                if (count >= limit) return count
            }
        }
        return count
    }

    fun isAllowed(board: List<Int>, index: Int, number: Int): Boolean {
        val row = index / 9
        val col = index % 9
        for (i in 0..8) {
            if (i != col && board[row * 9 + i] == number) return false
            if (i != row && board[i * 9 + col] == number) return false
        }
        val sr = row / 3 * 3
        val sc = col / 3 * 3
        for (r in sr until sr + 3) for (c in sc until sc + 3) {
            val other = r * 9 + c
            if (other != index && board[other] == number) return false
        }
        return true
    }
}

@Composable
fun SudokuGameScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val prefs = remember(context) {
        context.getSharedPreferences("ledger_sudoku_state", Context.MODE_PRIVATE)
    }
    val scope = rememberCoroutineScope()

    var difficulty by rememberSaveable { mutableStateOf("Easy") }
    var pendingDifficulty by rememberSaveable { mutableStateOf("Easy") }
    var puzzle by remember { mutableStateOf(List(81) { 0 }) }
    var solution by remember { mutableStateOf(List(81) { 0 }) }
    val board = remember { mutableStateListOf<Int>().apply { repeat(81) { add(0) } } }
    val notes = remember { mutableStateListOf<Set<Int>>().apply { repeat(81) { add(emptySet()) } } }
    var selected by rememberSaveable { mutableStateOf(0) }
    var mistakes by rememberSaveable { mutableStateOf(0) }
    var hintsRemaining by rememberSaveable { mutableStateOf(3) }
    var gameOver by rememberSaveable { mutableStateOf(false) }
    var elapsedSeconds by rememberSaveable { mutableStateOf(0) }
    var paused by rememberSaveable { mutableStateOf(false) }
    var noteMode by rememberSaveable { mutableStateOf(false) }
    var loading by remember { mutableStateOf(false) }
    var showNewGameDialog by remember { mutableStateOf(false) }
    var showPauseDialog by remember { mutableStateOf(false) }
    var showWinDialog by remember { mutableStateOf(false) }
    var hintMessage by remember { mutableStateOf<String?>(null) }
    val history = remember { mutableStateListOf<SudokuSnapshot>() }
    var gameStarted by rememberSaveable { mutableStateOf(false) }
    var completed by rememberSaveable { mutableStateOf(false) }

    fun persist() {
        if (!gameStarted) return
        prefs.edit()
            .putString("difficulty", difficulty)
            .putString("puzzle", puzzle.joinToString(""))
            .putString("solution", solution.joinToString(""))
            .putString("board", board.joinToString(""))
            .putString("notes", notes.joinToString("|") { it.sorted().joinToString(",") })
            .putInt("selected", selected)
            .putInt("mistakes", mistakes)
            .putInt("hints_remaining", hintsRemaining)
            .putInt("elapsed", elapsedSeconds)
            .putBoolean("paused", paused)
            .putBoolean("completed", completed)
            .putBoolean("game_over", gameOver)
            .putString("daily_date", if (difficulty == "Daily") LocalDate.now().toString() else "")
            .apply()
    }

    fun snapshot() {
        history.add(SudokuSnapshot(board.toList(), notes.toList(), selected))
        if (history.size > 60) history.removeAt(0)
    }

    fun recordWin() {
        val bestKey = "best_${difficulty.lowercase()}"
        val oldBest = prefs.getInt(bestKey, Int.MAX_VALUE)
        if (elapsedSeconds < oldBest) prefs.edit().putInt(bestKey, elapsedSeconds).apply()
        val winsKey = "wins_${difficulty.lowercase()}"
        prefs.edit().putInt(winsKey, prefs.getInt(winsKey, 0) + 1).apply()
    }

    fun startNewGame(level: String) {
        scope.launch {
            loading = true
            difficulty = level
            val generated = withContext(Dispatchers.Default) {
                if (level == "Daily") SudokuEngine.generate("Medium", LocalDate.now().toEpochDay())
                else SudokuEngine.generate(level)
            }
            puzzle = generated.first
            solution = generated.second
            board.clear()
            board.addAll(generated.third)
            notes.clear()
            repeat(81) { notes.add(emptySet()) }
            selected = board.indexOfFirst { it == 0 }.coerceAtLeast(0)
            mistakes = 0
            hintsRemaining = 3
            gameOver = false
            elapsedSeconds = 0
            paused = false
            noteMode = false
            completed = false
            history.clear()
            gameStarted = true
            loading = false
            hintMessage = null
            persist()
        }
    }

    fun restoreGame(): Boolean {
        val savedPuzzle = prefs.getString("puzzle", null) ?: return false
        val savedSolution = prefs.getString("solution", null) ?: return false
        val savedBoard = prefs.getString("board", null) ?: return false
        if (savedPuzzle.length != 81 || savedSolution.length != 81 || savedBoard.length != 81) return false
        difficulty = prefs.getString("difficulty", "Easy") ?: "Easy"
        puzzle = savedPuzzle.map { it.digitToIntOrNull() ?: 0 }
        solution = savedSolution.map { it.digitToIntOrNull() ?: 0 }
        board.clear()
        board.addAll(savedBoard.map { it.digitToIntOrNull() ?: 0 })
        val savedNotes = prefs.getString("notes", null).orEmpty().split("|")
        notes.clear()
        repeat(81) { index ->
            notes.add(savedNotes.getOrNull(index).orEmpty().split(",").mapNotNull { it.toIntOrNull() }.toSet())
        }
        selected = prefs.getInt("selected", 0).coerceIn(0, 80)
        mistakes = prefs.getInt("mistakes", 0)
        hintsRemaining = prefs.getInt("hints_remaining", 3).coerceIn(0, 3)
        gameOver = prefs.getBoolean("game_over", mistakes >= 3)
        elapsedSeconds = prefs.getInt("elapsed", 0)
        paused = prefs.getBoolean("paused", false)
        completed = prefs.getBoolean("completed", false)
        gameStarted = true
        return true
    }

    fun enterNumber(number: Int) {
        // Clues and correctly filled cells are immutable; tapping a number for an
        // already-filled cell must never create another mistake.
        if (!gameStarted || paused || completed || gameOver || selected !in 0..80 || board[selected] != 0) return
        snapshot()
        if (noteMode) {
            notes[selected] = if (number in notes[selected]) notes[selected] - number else notes[selected] + number
        } else {
            if (number == solution[selected]) {
                board[selected] = number
                notes[selected] = emptySet()
                for (i in 0..80) notes[i] = notes[i] - number
                if (board.indices.all { board[it] == solution[it] }) {
                    completed = true
                    paused = false
                    showWinDialog = true
                    recordWin()
                }
            } else {
                mistakes++
                hintMessage = if (mistakes >= 3) "Three mistakes — game over." else "That number doesn't fit here."
                if (mistakes >= 3) {
                    gameOver = true
                    paused = false
                }
            }
        }
        persist()
    }

    fun undoMove() {
        val previous = history.removeLastOrNull() ?: return
        board.clear()
        board.addAll(previous.board)
        notes.clear()
        notes.addAll(previous.notes)
        selected = previous.selected
        // Mistakes are cumulative and are never rolled back by Undo.
        completed = false
        showWinDialog = false
        persist()
    }

    fun giveHint() {
        if (!gameStarted || paused || completed || gameOver || hintsRemaining <= 0 || board[selected] != 0) return
        snapshot()
        hintsRemaining--
        board[selected] = solution[selected]
        notes[selected] = emptySet()
        for (i in 0..80) notes[i] = notes[i] - solution[selected]
        hintMessage = "Hint added at the selected cell."
        if (board.indices.all { board[it] == solution[it] }) {
            completed = true
            showWinDialog = true
        }
        persist()
    }

    LaunchedEffect(Unit) {
        val restored = restoreGame()
        if (!restored) {
            startNewGame("Easy")
        } else if (difficulty == "Daily" && prefs.getString("daily_date", null) != LocalDate.now().toString()) {
            startNewGame("Daily")
        } else if (paused && !completed) {
            showPauseDialog = true
        }
    }

    LaunchedEffect(gameStarted, paused, completed, gameOver) {
        while (gameStarted && !paused && !completed && !gameOver) {
            delay(1000)
            elapsedSeconds++
            persist()
        }
    }

    BackHandler {
        if (showWinDialog) showWinDialog = false
        else if (showPauseDialog) {
            // Keep the pause dialog open. Resuming or exiting requires an explicit action.
        } else if (gameStarted && !completed && !gameOver) {
            paused = true
            showPauseDialog = true
            persist()
        }
        else onBack()
    }

    val selectedValue = board.getOrNull(selected) ?: 0
    val selectedRow = selected / 9
    val selectedCol = selected % 9
    val selectedBox = (selectedRow / 3) * 3 + selectedCol / 3

    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(7.dp), modifier = Modifier.fillMaxWidth().padding(top = 8.dp)) {
            listOf("Easy", "Medium", "Hard", "Expert").forEach { level ->
                val active = difficulty == level
                Surface(
                    modifier = Modifier.weight(1f).clickable(enabled = !loading) { pendingDifficulty = level; showNewGameDialog = true },
                    shape = RoundedCornerShape(11.dp),
                    color = if (active) SudokuBlue else SudokuSoft,
                    border = BorderStroke(1.dp, if (active) SudokuBlue else SudokuLine)
                ) {
                    Text(level, modifier = Modifier.padding(vertical = 5.dp), color = if (active) Color.White else SudokuMuted,
                        fontSize = 10.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center, maxLines = 1)
                }
            }
        }

        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(18.dp),
            colors = CardDefaults.cardColors(containerColor = Color.White),
            border = BorderStroke(1.dp, Color(0xFFE7ECF3)),
            elevation = CardDefaults.cardElevation(defaultElevation = 1.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 11.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                SudokuStat("TIME", "%02d:%02d".format(elapsedSeconds / 60, elapsedSeconds % 60), SudokuBlue)
                SudokuStat("MISTAKES", "$mistakes", if (mistakes >= 3) SudokuRed else SudokuInk)
                SudokuStat("WINS", prefs.getInt("wins_${difficulty.lowercase()}", 0).toString(), SudokuGreen)
                val best = prefs.getInt("best_${difficulty.lowercase()}", Int.MAX_VALUE)
                SudokuStat("BEST", if (best == Int.MAX_VALUE) "--:--" else "%02d:%02d".format(best / 60, best % 60), SudokuGreen)
            }
        }

        Box(
            modifier = Modifier.fillMaxWidth(),
            contentAlignment = Alignment.Center
        ) {
            Box {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(Color.White, RoundedCornerShape(5.dp))
                        .padding(1.dp),
                    verticalArrangement = Arrangement.spacedBy(0.dp)
                ) {
                    for (r in 0..8) {
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(0.dp)) {
                            for (c in 0..8) {
                                val index = r * 9 + c
                                val value = board[index]
                                val isSelected = selected == index
                                val sameValue = selectedValue != 0 && value == selectedValue
                                val sameLine = r == selectedRow || c == selectedCol || (r / 3 * 3 + c / 3) == selectedBox
                                val conflict = value != 0 && !SudokuEngine.isAllowed(board, index, value)
                                val bg = when {
                                    isSelected -> Color(0xFFBBD7FF)
                                    conflict -> Color(0xFFFFE3E7)
                                    sameValue -> Color(0xFFDCEBFF)
                                    sameLine -> Color(0xFFF0F5FC)
                                    else -> Color.White
                                }
                                Box(
                                    modifier = Modifier
                                        .weight(1f)
                                        .aspectRatio(1f)
                                        .padding(
                                            start = if (c % 3 == 0) 1.2.dp else 0.35.dp,
                                            top = if (r % 3 == 0) 1.2.dp else 0.35.dp,
                                            end = if (c == 8) 1.2.dp else 0.35.dp,
                                            bottom = if (r == 8) 1.2.dp else 0.35.dp
                                        )
                                        .background(bg)
                                        .clickable { selected = index; hintMessage = null },
                                    contentAlignment = Alignment.Center
                                ) {
                                    if (value != 0) {
                                        Text(
                                            value.toString(),
                                            color = when {
                                                conflict -> SudokuRed
                                                puzzle[index] != 0 -> SudokuInk
                                                else -> SudokuBlue
                                            },
                                            fontSize = 19.sp,
                                            fontWeight = if (puzzle[index] != 0) FontWeight.Bold else FontWeight.SemiBold
                                        )
                                    } else if (notes[index].isNotEmpty()) {
                                        Column(verticalArrangement = Arrangement.spacedBy((-3).dp)) {
                                            notes[index].sorted().chunked(3).forEach { group ->
                                                Text(group.joinToString(" "), color = SudokuMuted, fontSize = 6.sp, lineHeight = 7.sp, textAlign = TextAlign.Center)
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        hintMessage?.let {
            Text(it, color = if (it.startsWith("That")) SudokuRed else SudokuGreen, fontSize = 11.sp, modifier = Modifier.fillMaxWidth(), textAlign = TextAlign.Center)
        }

        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Text("SELECT A NUMBER", color = SudokuMuted, fontSize = 10.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp)
            Text("Hints left: $hintsRemaining  •  " + if (noteMode) "Pencil mode ON" else "Pencil mode OFF", color = if (noteMode) SudokuBlue else SudokuMuted, fontSize = 10.sp, fontWeight = FontWeight.SemiBold)
        }

        Row(horizontalArrangement = Arrangement.spacedBy(5.dp), modifier = Modifier.fillMaxWidth()) {
            (1..9).forEach { number ->
                val count = board.count { it == number }
                Surface(
                    modifier = Modifier.weight(1f).aspectRatio(0.82f).clickable(enabled = !paused && !completed && !gameOver && !loading) { enterNumber(number) },
                    color = if (selectedValue == number) SudokuPaleBlue else SudokuSoft,
                    shape = RoundedCornerShape(10.dp),
                    border = BorderStroke(1.dp, if (selectedValue == number) Color(0xFFB7D2F7) else SudokuLine)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Text(number.toString(), color = if (count >= 9) Color(0xFFB7C1CF) else SudokuBlue, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                    }
                }
            }
        }

        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
            SudokuAction("Notes", "✎", noteMode, Modifier.weight(1f)) { if (!paused && !completed && !gameOver) noteMode = !noteMode }
            SudokuAction("Erase", "⌫", false, Modifier.weight(1f)) {
                // Only pencil notes in an empty cell can be erased. Entered answers
                // and original clues remain locked once filled.
                if (board[selected] == 0 && !paused && !completed && !gameOver) {
                    snapshot()
                    notes[selected] = emptySet()
                    persist()
                }
            }
            SudokuAction("Undo", "↶", false, Modifier.weight(1f)) { undoMove() }
            SudokuAction("Hint $hintsRemaining", "✦", false, Modifier.weight(1f)) { giveHint() }
        }

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            OutlinedButton(
                onClick = { paused = true; showPauseDialog = true; persist() },
                enabled = gameStarted && !paused && !completed && !gameOver,
                modifier = Modifier.weight(1f),
                shape = RoundedCornerShape(13.dp)
            ) {
                Text("Pause", fontWeight = FontWeight.SemiBold)
            }
            Button(
                onClick = { pendingDifficulty = difficulty; showNewGameDialog = true },
                enabled = !loading,
                modifier = Modifier.weight(1f),
                shape = RoundedCornerShape(13.dp),
                colors = ButtonDefaults.buttonColors(containerColor = SudokuBlue)
            ) {
                Text("New Game", fontWeight = FontWeight.SemiBold)
            }
        }

        if (loading) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                Spacer(Modifier.width(8.dp))
                Text("Preparing a unique puzzle…", color = SudokuMuted, fontSize = 11.sp)
            }
        }
    }

    if (showNewGameDialog) {
        AlertDialog(
            onDismissRequest = { showNewGameDialog = false },
            shape = RoundedCornerShape(24.dp),
            containerColor = Color.White,
            title = { Text("Start a new game?", color = SudokuInk, fontWeight = FontWeight.Bold) },
            text = { Text("Your current puzzle progress will be replaced. Difficulty: $pendingDifficulty", color = SudokuMuted) },
            confirmButton = {
                TextButton(onClick = { showNewGameDialog = false; startNewGame(pendingDifficulty) }) {
                    Text("Start New", color = SudokuBlue, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = { TextButton(onClick = { showNewGameDialog = false }) { Text("Keep Playing", color = SudokuMuted) } }
        )
    }

    if (showPauseDialog) {
        AlertDialog(
            onDismissRequest = { /* Pause remains active until Resume or Exit to Play is selected. */ },
            shape = RoundedCornerShape(24.dp),
            containerColor = Color.White,
            title = { Text("Game paused", color = SudokuInk, fontWeight = FontWeight.Bold) },
            text = { Text("Your progress is saved. Resume whenever you're ready.", color = SudokuMuted) },
            confirmButton = {
                TextButton(onClick = { paused = false; showPauseDialog = false; persist() }) {
                    Text("Resume Game", color = SudokuBlue, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = { TextButton(onClick = { showPauseDialog = false; onBack() }) { Text("Exit to Play", color = SudokuMuted) } }
        )
    }

    if (gameOver) {
        AlertDialog(
            onDismissRequest = { /* Game over remains active until a new game starts or the user exits. */ },
            shape = RoundedCornerShape(26.dp),
            containerColor = Color.White,
            title = {
                Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.fillMaxWidth()) {
                    Text("✕", color = SudokuRed, fontSize = 38.sp, fontWeight = FontWeight.ExtraBold)
                    Text("Game Over", color = SudokuInk, fontSize = 22.sp, fontWeight = FontWeight.ExtraBold)
                }
            },
            text = {
                Text("You made 3 mistakes. Start a new puzzle to try again.", color = SudokuMuted, textAlign = TextAlign.Center)
            },
            confirmButton = {
                TextButton(onClick = { startNewGame(difficulty) }) {
                    Text("Try Again", color = SudokuBlue, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = onBack) {
                    Text("Back to Play", color = SudokuMuted)
                }
            }
        )
    }

    if (showWinDialog) {
        AlertDialog(
            onDismissRequest = { showWinDialog = false },
            shape = RoundedCornerShape(26.dp),
            containerColor = Color.White,
            title = {
                Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.fillMaxWidth()) {
                    Text("🏆", fontSize = 38.sp)
                    Text("Puzzle solved!", color = SudokuInk, fontSize = 22.sp, fontWeight = FontWeight.ExtraBold)
                }
            },
            text = {
                Text(
                    "You completed the $difficulty Sudoku in %02d:%02d with $mistakes mistakes."
                        .format(elapsedSeconds / 60, elapsedSeconds % 60),
                    color = SudokuMuted,
                    textAlign = TextAlign.Center
                )
            },
            confirmButton = {
                TextButton(onClick = { showWinDialog = false; startNewGame(difficulty) }) {
                    Text("Play Again", color = SudokuBlue, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = { TextButton(onClick = { showWinDialog = false; onBack() }) { Text("Back to Play", color = SudokuMuted) } }
        )
    }
}

@Composable
private fun SudokuStat(label: String, value: String, color: Color) {
    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(label, color = SudokuMuted, fontSize = 9.sp, fontWeight = FontWeight.Bold, letterSpacing = 0.7.sp)
        Text(value, color = color, fontSize = 17.sp, fontWeight = FontWeight.ExtraBold)
    }
}

@Composable
private fun SudokuAction(
    label: String,
    symbol: String,
    active: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    Surface(
        modifier = modifier.height(43.dp).clickable(onClick = onClick),
        color = if (active) SudokuPaleBlue else SudokuSoft,
        shape = RoundedCornerShape(12.dp),
        border = BorderStroke(1.dp, if (active) Color(0xFFB7D2F7) else SudokuLine)
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
            Text(symbol, color = if (active) SudokuBlue else SudokuInk, fontSize = 16.sp, fontWeight = FontWeight.Bold)
            Text(label, color = if (active) SudokuBlue else SudokuMuted, fontSize = 9.sp, fontWeight = FontWeight.SemiBold)
        }
    }
}
