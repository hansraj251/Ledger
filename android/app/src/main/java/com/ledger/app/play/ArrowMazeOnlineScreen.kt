package com.ledger.app.play.arrowmaze

import androidx.activity.compose.BackHandler
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items as lazyItems
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private val OnlineBg = Color(0xFF10151D)
private val OnlinePanel = Color(0xFF1B2430)
private val OnlineCell = Color(0xFF253140)
private val OnlineGold = Color(0xFFFFC857)
private val OnlineBlue = Color(0xFF78B8FF)
private val OnlineRed = Color(0xFFFF5964)
private val OnlineText = Color(0xFFF4F7FB)
private val OnlineMuted = Color(0xFFB5C0CE)

@Composable
fun ArrowMazeOnlineScreen(onBack: () -> Unit) {
    val repo = remember { ArrowMazeOnlineRepository() }
    val scope = rememberCoroutineScope()
    var match by remember { mutableStateOf<ArrowMazeOnlineMatch?>(null) }
    var code by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var clearingArrowId by remember { mutableIntStateOf(-1) }
    var blockedArrowId by remember { mutableIntStateOf(-1) }
    var showExitConfirm by remember { mutableStateOf(false) }
    var leaderboard by remember { mutableStateOf<List<ArrowMazeLeaderboardEntry>>(emptyList()) }
    var leaderboardLoading by remember { mutableStateOf(false) }
    var showLeaderboard by remember { mutableStateOf(false) }
    val currentUserId = remember { repo.currentUserId() }

    LaunchedEffect(Unit) {
        leaderboardLoading = true
        try { leaderboard = repo.getLeaderboard() }
        catch (_: Exception) { }
        finally { leaderboardLoading = false }
    }
    LaunchedEffect(showLeaderboard) {
        if (showLeaderboard) {
            leaderboardLoading = true
            try { leaderboard = repo.getLeaderboard() }
            catch (_: Exception) { }
            finally { leaderboardLoading = false }
        }
    }
    BackHandler(enabled = showLeaderboard) { showLeaderboard = false }
    BackHandler(enabled = match != null && !showLeaderboard) { showExitConfirm = true }
    BackHandler(enabled = match == null && !showLeaderboard) { onBack() }

    LaunchedEffect(match?.id) {
        val id = match?.id ?: return@LaunchedEffect
        try { repo.observeMatch(id) { match = it } }
        catch (e: CancellationException) { throw e }
        catch (e: Exception) { error = e.message ?: "Realtime connection interrupted." }
    }

    fun runAction(block: suspend () -> ArrowMazeOnlineMatch) {
        scope.launch {
            busy = true
            error = null
            try { match = block() }
            catch (e: CancellationException) { throw e }
            catch (e: Exception) { error = e.message ?: "Could not complete action." }
            finally { busy = false }
        }
    }

    fun makeArrowMove(active: ArrowMazeOnlineMatch, arrow: MazeArrow) {
        if (busy) return
        scope.launch {
            busy = true
            error = null
            clearingArrowId = arrow.id
            try {
                val updated = repo.makeMove(active.id, arrow.id)
                val remains = updated.arrows.firstOrNull { it.id == arrow.id }
                if (remains == null) {
                    // Keep the golden exit animation visible before removing the server-confirmed arrow.
                    delay(230)
                    match = updated
                } else {
                    match = updated
                    if (remains.direction != arrow.direction) {
                        blockedArrowId = arrow.id
                        delay(460)
                        blockedArrowId = -1
                    }
                }
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) {
                try { match = repo.getMatch(active.id) } catch (_: Exception) { }
                error = e.message ?: "Move could not be completed."
            } finally {
                clearingArrowId = -1
                blockedArrowId = -1
                busy = false
            }
        }
    }

    if (showExitConfirm) {
        AlertDialog(
            onDismissRequest = { showExitConfirm = false },
            title = { Text("Exit Arrow Maze match?", color = OnlineText) },
            text = { Text("You will leave this room or match. You can create or join another match afterwards.", color = OnlineMuted) },
            confirmButton = {
                TextButton(onClick = {
                    showExitConfirm = false
                    val current = match
                    if (current == null) onBack() else scope.launch {
                        busy = true
                        error = null
                        try {
                            repo.leaveMatch(current.id)
                            match = null
                        } catch (e: Exception) {
                            error = e.message ?: "Could not exit the match."
                        } finally { busy = false }
                    }
                }) { Text("EXIT", color = OnlineRed) }
            },
            dismissButton = { TextButton(onClick = { showExitConfirm = false }) { Text("STAY", color = OnlineText) } },
            containerColor = OnlinePanel
        )
    }


    if (showLeaderboard) {
        ArrowMazeLeaderboardPage(
            entries = leaderboard,
            loading = leaderboardLoading,
            currentUserId = currentUserId,
            onBack = { showLeaderboard = false }
        )
    } else Surface(Modifier.fillMaxSize(), color = OnlineBg) {
        Column(
            Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing).padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            val active = match
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (active == null) {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Outlined.ArrowBack, null, tint = OnlineText)
                    }
                }
                Column(Modifier.weight(1f)) {
                    Text("ARROW MAZE", color = OnlineText, fontWeight = FontWeight.Black, letterSpacing = 1.sp)
                    Text("MULTIPLAYER", color = OnlineBlue, fontSize = 10.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.5.sp)
                }
                if (active != null) {
                    OutlinedButton(
                        onClick = { showExitConfirm = true },
                        enabled = !busy,
                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp),
                        border = BorderStroke(1.dp, OnlineRed),
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = OnlineRed)
                    ) { Text("Exit", fontWeight = FontWeight.Bold) }
                }
            }
            if (active == null) {
                val top = leaderboard.firstOrNull()
                Surface(
                    modifier = Modifier.fillMaxWidth().clickable { showLeaderboard = true },
                    color = OnlinePanel, shape = RoundedCornerShape(16.dp),
                    border = BorderStroke(1.dp, Color(0xFF526174))
                ) {
                    Row(Modifier.fillMaxWidth().padding(14.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text("🏆", fontSize = 26.sp)
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text("LEADERBOARD", color = OnlineBlue, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                            Text(
                                if (leaderboardLoading && top == null) "Loading…"
                                else top?.displayName ?: "No champion yet", color = OnlineText, fontWeight = FontWeight.Bold, fontSize = 16.sp, maxLines = 1)
                            if (top != null) Text("#1 · ${top.wins} wins · ${top.matches} matches", color = OnlineMuted, fontSize = 11.sp)
                        }
                        Column(horizontalAlignment = Alignment.End) {
                            Text("${top?.score ?: 0}", color = OnlineGold, fontWeight = FontWeight.Black, fontSize = 24.sp)
                            Text("POINTS", color = OnlineMuted, fontSize = 9.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                }
                Button(
                    onClick = { runAction { repo.findRandomMatch() } },
                    enabled = !busy, modifier = Modifier.fillMaxWidth().height(52.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF2359D8), contentColor = Color.White)
                ) { Text("AUTO MATCH", fontWeight = FontWeight.Bold) }
                OutlinedButton(
                    onClick = { runAction { repo.createRoom() } },
                    enabled = !busy, modifier = Modifier.fillMaxWidth().height(48.dp),
                    border = BorderStroke(1.dp, OnlineBlue),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = OnlineText)
                ) { Text("CREATE PRIVATE ROOM", fontWeight = FontWeight.Bold) }
                OutlinedTextField(
                    value = code,
                    onValueChange = { code = it.uppercase().filter(Char::isLetterOrDigit).take(6) },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("6-character room code") },
                    singleLine = true,
                    textStyle = TextStyle(color = OnlineText, fontSize = 18.sp, letterSpacing = 2.sp, fontWeight = FontWeight.SemiBold),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedTextColor = OnlineText,
                        unfocusedTextColor = OnlineText,
                        focusedBorderColor = OnlineBlue,
                        unfocusedBorderColor = Color(0xFF64748B),
                        focusedLabelColor = OnlineBlue,
                        unfocusedLabelColor = OnlineMuted,
                        cursorColor = OnlineGold
                    )
                )
                Button(
                    onClick = { runAction { repo.joinRoom(code) } },
                    enabled = !busy && code.length == 6,
                    modifier = Modifier.fillMaxWidth().height(48.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = OnlineGold, contentColor = Color(0xFF18202A), disabledContainerColor = Color(0xFF384454), disabledContentColor = Color(0xFFB8C2CE))
                ) { Text("JOIN ROOM", fontWeight = FontWeight.Bold) }
            } else {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    OnlineStat("YOU", active.myScore, OnlineGold, Modifier.weight(1f))
                    OnlineStat("OPPONENT", active.opponentScore, OnlineBlue, Modifier.weight(1f))
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("${active.arrows.size} / 70 arrows remaining", color = OnlineText, fontWeight = FontWeight.SemiBold)
                    Text(if (active.status == "waiting") if (active.matchType == "random") "SEARCHING" else "WAITING" else active.status.uppercase(),
                        color = OnlineBlue, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                }
                if (active.status == "waiting") {
                    if (active.matchType == "random") {
                        CircularProgressIndicator(Modifier.align(Alignment.CenterHorizontally), color = OnlineGold)
                        Text("Finding another player…", color = OnlineText, fontSize = 18.sp, fontWeight = FontWeight.Bold, modifier = Modifier.fillMaxWidth(), textAlign = TextAlign.Center)
                        Text("Keep this screen open. The match will start automatically when an opponent joins.", color = OnlineMuted, fontSize = 12.sp, textAlign = TextAlign.Center)
                        OutlinedButton(
                            onClick = {
                                val id = active.id
                                scope.launch {
                                    busy = true
                                    try { repo.cancelRandomSearch(id); match = null }
                                    catch (e: Exception) { error = e.message ?: "Could not cancel search." }
                                    finally { busy = false }
                                }
                            }, enabled = !busy, modifier = Modifier.fillMaxWidth(),
                            border = BorderStroke(1.dp, OnlineRed), colors = ButtonDefaults.outlinedButtonColors(contentColor = OnlineRed)
                        ) { Text("CANCEL SEARCH") }
                    } else {
                        Text("ROOM CODE", color = OnlineMuted, fontSize = 11.sp)
                        Text(active.inviteCode.orEmpty(), color = OnlineGold, fontSize = 32.sp, fontWeight = FontWeight.Black, letterSpacing = 5.sp)
                        Text("Share this code with your opponent. The match starts when they join.", color = OnlineMuted, fontSize = 12.sp)
                    }
                } else {
                    val cellMap = remember(active.arrows) { active.arrows.associateBy { it.row * 7 + it.column } }
                    Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
                        Column(
                            Modifier.fillMaxWidth().background(OnlinePanel, RoundedCornerShape(22.dp))
                                .border(1.dp, Color(0xFF526174), RoundedCornerShape(22.dp)).padding(7.dp)
                        ) {
                            LazyVerticalGrid(
                                columns = GridCells.Fixed(7),
                                modifier = Modifier.fillMaxWidth(),
                                userScrollEnabled = false,
                                verticalArrangement = Arrangement.spacedBy(5.dp),
                                horizontalArrangement = Arrangement.spacedBy(5.dp)
                            ) {
                                items((0 until 70).toList(), key = { it }) { cell ->
                                    val arrow = cellMap[cell]
                                    val isClearing = arrow != null && clearingArrowId == arrow.id
                                    val isBlocked = arrow != null && blockedArrowId == arrow.id
                                    val scale by animateFloatAsState(if (isClearing) 0.45f else 1f, label = "arrowScale-$cell")
                                    val cellColor by animateColorAsState(
                                        when {
                                            isBlocked -> OnlineRed
                                            isClearing -> OnlineGold
                                            arrow == null -> Color(0xFF1D2935)
                                            else -> OnlineCell
                                        }, label = "arrowColor-$cell"
                                    )
                                    Surface(
                                        modifier = Modifier.aspectRatio(1f).scale(scale).clickable(
                                            enabled = arrow != null && !busy && active.status == "active"
                                        ) { makeArrowMove(active, arrow!!) },
                                        shape = RoundedCornerShape(9.dp),
                                        color = cellColor,
                                        border = BorderStroke(1.dp, when {
                                            isBlocked -> Color.White
                                            isClearing -> OnlineGold
                                            else -> Color(0xFF526174)
                                        })
                                    ) {
                                        Box(contentAlignment = Alignment.Center) {
                                            if (arrow != null) Text(
                                                arrow.direction.glyph,
                                                color = if (isClearing) Color(0xFF3B2B08) else if (isBlocked) Color.White else Color.White,
                                                fontSize = 19.sp, fontWeight = FontWeight.Black
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                    if (active.status == "finished") {
                        Text(
                            when (active.winnerId) { null -> "DRAW"; active.myPlayerId -> "YOU WIN"; else -> "YOU LOSE" },
                            modifier = Modifier.fillMaxWidth(), textAlign = TextAlign.Center,
                            color = OnlineGold, fontSize = 20.sp, fontWeight = FontWeight.Black
                        )
                    }
                }
            }
            error?.let { Text(it, color = OnlineRed, fontSize = 12.sp) }
        }
    }
}



@Composable
private fun ArrowMazeLeaderboardPage(
    entries: List<ArrowMazeLeaderboardEntry>,
    loading: Boolean,
    currentUserId: String?,
    onBack: () -> Unit
) {
    Surface(Modifier.fillMaxSize(), color = OnlineBg) {
        Column(
            Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onBack) {
                    Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = "Back", tint = OnlineText)
                }
                Column(Modifier.weight(1f)) {
                    Text("LEADERBOARD", color = OnlineText, fontWeight = FontWeight.Black, letterSpacing = 1.sp)
                    Text("ALL PLAYERS", color = OnlineBlue, fontSize = 10.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.5.sp)
                }
                Text("${entries.size} PLAYERS", color = OnlineMuted, fontSize = 10.sp, fontWeight = FontWeight.Bold)
            }

            Row(
                Modifier.fillMaxWidth().background(OnlinePanel, RoundedCornerShape(12.dp)).padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("RANK", color = OnlineMuted, fontSize = 10.sp, fontWeight = FontWeight.Bold, modifier = Modifier.width(48.dp))
                Text("PLAYER", color = OnlineMuted, fontSize = 10.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                Text("W  L  D", color = OnlineMuted, fontSize = 10.sp, fontWeight = FontWeight.Bold, modifier = Modifier.width(66.dp), textAlign = TextAlign.Center)
                Text("SCORE", color = OnlineMuted, fontSize = 10.sp, fontWeight = FontWeight.Bold, modifier = Modifier.width(54.dp), textAlign = TextAlign.End)
            }

            when {
                loading && entries.isEmpty() -> Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(color = OnlineBlue)
                }
                entries.isEmpty() -> Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                    Text("No completed matches yet.", color = OnlineMuted)
                }
                else -> LazyColumn(
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(7.dp),
                    contentPadding = PaddingValues(bottom = 16.dp)
                ) {
                    lazyItems(entries, key = { it.userId }) { entry ->
                        val isMe = entry.userId == currentUserId
                        Row(
                            Modifier.fillMaxWidth()
                                .background(if (isMe) Color(0xFF26364A) else OnlinePanel, RoundedCornerShape(12.dp))
                                .border(1.dp, if (isMe) OnlineBlue.copy(alpha = 0.65f) else Color(0xFF344252), RoundedCornerShape(12.dp))
                                .padding(horizontal = 12.dp, vertical = 13.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text("#${entry.rank}", color = OnlineGold, fontWeight = FontWeight.Black, modifier = Modifier.width(48.dp))
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                Text(
                                    entry.displayName + if (isMe) " (You)" else "",
                                    color = OnlineText, fontWeight = FontWeight.SemiBold, maxLines = 1
                                )
                                Text("${entry.matches} matches", color = OnlineMuted, fontSize = 10.sp)
                            }
                            Text("${entry.wins}  ${entry.losses}  ${entry.draws}", color = OnlineMuted, fontSize = 11.sp,
                                modifier = Modifier.width(66.dp), textAlign = TextAlign.Center)
                            Text("${entry.score}", color = OnlineBlue, fontWeight = FontWeight.Black,
                                modifier = Modifier.width(54.dp), textAlign = TextAlign.End)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun OnlineStat(
    label: String,
    score: Int,
    scoreColor: Color,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(18.dp),
        color = OnlinePanel,
        border = BorderStroke(1.dp, Color(0xFF526174))
    ) {
        Column(
            modifier = Modifier.padding(vertical = 12.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Text(label, color = OnlineMuted, fontSize = 11.sp, fontWeight = FontWeight.Bold)
            Text(score.toString(), color = scoreColor, fontSize = 26.sp, fontWeight = FontWeight.Black)
        }
    }
}
