package com.ledger.app.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.TextButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ledger.app.play.norsedice.NorseDiceAbility
import com.ledger.app.play.norsedice.NorseDiceOnlineMatch
import com.ledger.app.play.norsedice.NorseDiceOnlineRepository
import com.ledger.app.play.norsedice.NorseDiceSymbol
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.time.OffsetDateTime

private val OnlineBg = Color(0xFF101820)
private val OnlinePanel = Color(0xFF1B2934)
private val OnlinePanelAlt = Color(0xFF243642)
private val OnlineGold = Color(0xFFE2B45B)
private val OnlineText = Color(0xFFF4F0E7)
private val OnlineMuted = Color(0xFFAFBBC2)
private val OnlineRed = Color(0xFFE16F68)

@Composable
fun NorseDiceOnlineScreen(
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val repository = remember { NorseDiceOnlineRepository() }

    var match by remember { mutableStateOf<NorseDiceOnlineMatch?>(null) }
    var roomCodeInput by remember { mutableStateOf("") }
    var selectedIndices by remember { mutableStateOf(emptySet<Int>()) }
    var selectedAbility by remember { mutableStateOf(NorseDiceAbility.NONE) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var message by remember { mutableStateOf<String?>(null) }
    var existingMatch by remember { mutableStateOf<NorseDiceOnlineMatch?>(null) }
    var checkingExistingMatch by remember { mutableStateOf(true) }
    var showForfeitConfirmation by remember { mutableStateOf(false) }
    var timerNowMillis by remember { mutableStateOf(System.currentTimeMillis()) }

    // Recover an unfinished room/match when the player reopens Online Arena.
    LaunchedEffect(Unit) {
        checkingExistingMatch = true
        try {
            existingMatch = repository.getMyOpenMatch()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (exception: Exception) {
            error = exception.message ?: "Could not check your existing match."
        } finally {
            checkingExistingMatch = false
        }
    }

    // Back only leaves the screen. The match remains on the server and can be resumed.
    BackHandler { onBack() }

    fun runAction(action: suspend () -> NorseDiceOnlineMatch) {
        scope.launch {
            busy = true
            error = null
            message = null
            try {
                match = action()
                existingMatch = null
                selectedIndices = emptySet()
                selectedAbility = NorseDiceAbility.NONE
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (exception: Exception) {
                error = exception.message ?: "Online request failed."
            } finally {
                busy = false
            }
        }
    }

    LaunchedEffect(match?.id) {
        val id = match?.id ?: return@LaunchedEffect
        try {
            repository.observeMatch(id) { latest ->
                match = latest
                // A copied invite code is no longer relevant once the friend joins.
                if (latest.status != "waiting") message = null
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (exception: Exception) {
            error = exception.message ?: "Live match connection interrupted."
        }
    }

    LaunchedEffect(match?.currentRound) {
        selectedIndices = emptySet()
        selectedAbility = NorseDiceAbility.NONE
    }

    // Render both countdowns from the server's absolute deadlines.
    LaunchedEffect(match?.id, match?.currentRound, match?.roundDeadlineAt, match?.continueDeadlineAt) {
        while (match != null) {
            timerNowMillis = System.currentTimeMillis()
            delay(1_000)
        }
    }

    val current = match
    val roundSecondsLeft = current?.roundDeadlineAt?.let { it.secondsRemaining(timerNowMillis) }
    val continueSecondsLeft = current?.continueDeadlineAt?.let { it.secondsRemaining(timerNowMillis) }
    Column(
        Modifier.fillMaxSize()
            .background(OnlineBg)
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column {
                Text("NORSE DICE ONLINE", color = OnlineGold, fontSize = 11.sp,
                    fontWeight = FontWeight.Bold, letterSpacing = 2.sp)
                Text("Online Arena", color = OnlineText, fontSize = 23.sp, fontWeight = FontWeight.ExtraBold)
            }
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                val headerMatch = current ?: existingMatch
                if (headerMatch?.status == "active") {
                    Surface(color = OnlinePanelAlt, shape = RoundedCornerShape(10.dp)) {
                        Text("ROUND ${headerMatch.currentRound}", color = OnlineGold, fontSize = 10.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp))
                    }
                    OutlinedButton(
                        onClick = { showForfeitConfirmation = true },
                        enabled = !busy,
                        border = BorderStroke(1.dp, OnlineRed)
                    ) {
                        Text("EXIT", color = OnlineRed, fontWeight = FontWeight.Bold)
                    }
                }
            }
        }

        if (current == null) {
            if (checkingExistingMatch) {
                Text("CHECKING FOR AN EXISTING MATCH…", color = OnlineMuted,
                    modifier = Modifier.fillMaxWidth(), textAlign = TextAlign.Center)
            }

            existingMatch?.let { saved ->
                Card(
                    colors = CardDefaults.cardColors(containerColor = OnlinePanel),
                    shape = RoundedCornerShape(18.dp),
                    border = BorderStroke(1.dp, OnlineGold)
                ) {
                    Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text("EXISTING MATCH FOUND", color = OnlineGold, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                        Text(
                            when {
                                saved.status == "waiting" && saved.matchType == "random" -> "Your random matchmaking search is still active."
                                saved.status == "waiting" -> "Your private room is still waiting for a friend."
                                else -> "You have an unfinished match at Round ${saved.currentRound}. Continue where you left off."
                            },
                            color = OnlineMuted, fontSize = 12.sp
                        )
                        if (saved.status == "waiting" && saved.matchType == "private") {
                            Text(saved.inviteCode.orEmpty(), color = OnlineText, fontSize = 28.sp,
                                fontWeight = FontWeight.ExtraBold, letterSpacing = 4.sp)
                        }
                        Button(
                            onClick = {
                                match = saved
                                existingMatch = null
                                error = null
                            },
                            enabled = !busy,
                            modifier = Modifier.fillMaxWidth(),
                            colors = ButtonDefaults.buttonColors(containerColor = OnlineGold, contentColor = Color(0xFF1A2025))
                        ) { Text("CONTINUE MATCH", fontWeight = FontWeight.Bold) }
                        if (saved.status == "waiting") {
                            OutlinedButton(
                                onClick = {
                                    scope.launch {
                                        busy = true
                                        error = null
                                        try {
                                            repository.cancelRoom(saved.id)
                                            existingMatch = null
                                            message = if (saved.matchType == "random") "Matchmaking search cancelled." else "Waiting room cancelled."
                                        } catch (cancelled: CancellationException) {
                                            throw cancelled
                                        } catch (exception: Exception) {
                                            error = exception.message ?: "Could not cancel the waiting room."
                                        } finally { busy = false }
                                    }
                                },
                                enabled = !busy,
                                modifier = Modifier.fillMaxWidth()
                            ) { Text(if (saved.matchType == "random") "CANCEL SEARCH" else "CANCEL ROOM") }
                        }
                    }
                }
            }

            if (!checkingExistingMatch && existingMatch == null) {
            Card(
                colors = CardDefaults.cardColors(containerColor = OnlinePanel),
                shape = RoundedCornerShape(18.dp),
                border = BorderStroke(1.dp, OnlineGold)
            ) {
                Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("RANDOM MATCH", color = OnlineGold, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                    Text("Find another player online and start automatically when a match is found.",
                        color = OnlineMuted, fontSize = 12.sp)
                    Button(
                        onClick = { runAction { repository.joinRandomMatch() } },
                        enabled = !busy,
                        modifier = Modifier.fillMaxWidth(),
                        colors = ButtonDefaults.buttonColors(containerColor = OnlineGold, contentColor = Color(0xFF1A2025))
                    ) { Text("FIND RANDOM MATCH", fontWeight = FontWeight.Bold) }
                }
            }

            Card(
                colors = CardDefaults.cardColors(containerColor = OnlinePanel),
                shape = RoundedCornerShape(18.dp),
                border = BorderStroke(1.dp, Color(0xFF344652))
            ) {
                Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("CREATE A PRIVATE ROOM", color = OnlineGold, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                    Text("Create a six-character invite code and share it with your friend.",
                        color = OnlineMuted, fontSize = 12.sp)
                    Button(
                        onClick = { runAction { repository.createRoom() } },
                        enabled = !busy,
                        modifier = Modifier.fillMaxWidth(),
                        colors = ButtonDefaults.buttonColors(containerColor = OnlineGold, contentColor = Color(0xFF1A2025))
                    ) { Text("CREATE ROOM", fontWeight = FontWeight.Bold) }
                }
            }

            Card(
                colors = CardDefaults.cardColors(containerColor = OnlinePanel),
                shape = RoundedCornerShape(18.dp),
                border = BorderStroke(1.dp, Color(0xFF344652))
            ) {
                Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("JOIN A FRIEND", color = OnlineGold, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                    OutlinedTextField(
                        value = roomCodeInput,
                        onValueChange = { roomCodeInput = it.uppercase().filter(Char::isLetterOrDigit).take(6) },
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text("6-character room code") },
                        singleLine = true,
                        shape = RoundedCornerShape(12.dp)
                    )
                    Button(
                        onClick = { runAction { repository.joinRoom(roomCodeInput) } },
                        enabled = !busy && roomCodeInput.length == 6,
                        modifier = Modifier.fillMaxWidth(),
                        colors = ButtonDefaults.buttonColors(containerColor = OnlineGold, contentColor = Color(0xFF1A2025))
                    ) { Text("JOIN ROOM", fontWeight = FontWeight.Bold) }
                }
            }
            }
        } else {
            MatchStatusCards(current)

            if (current.status == "waiting") {
                Card(
                    colors = CardDefaults.cardColors(containerColor = OnlinePanel),
                    shape = RoundedCornerShape(18.dp),
                    border = BorderStroke(1.dp, OnlineGold)
                ) {
                    Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp),
                        horizontalAlignment = Alignment.CenterHorizontally) {
                        if (current.matchType == "random") {
                            Text("SEARCHING FOR AN OPPONENT", color = OnlineGold, fontWeight = FontWeight.Bold)
                            Text("Keep this screen open. The match will start automatically when another player is available.",
                                color = OnlineMuted, fontSize = 12.sp, textAlign = TextAlign.Center)
                        } else {
                            Text("WAITING FOR YOUR FRIEND", color = OnlineGold, fontWeight = FontWeight.Bold)
                            Text(current.inviteCode.orEmpty(), color = OnlineText, fontSize = 32.sp,
                                fontWeight = FontWeight.ExtraBold, letterSpacing = 5.sp)
                            Text("Share this code with your friend. The match starts when they join.",
                                color = OnlineMuted, fontSize = 12.sp, textAlign = TextAlign.Center)
                            OutlinedButton(
                                onClick = {
                                    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                    clipboard.setPrimaryClip(ClipData.newPlainText("Norse Dice room code", current.inviteCode.orEmpty()))
                                    message = "Room code copied."
                                },
                                modifier = Modifier.fillMaxWidth(),
                                border = BorderStroke(1.dp, OnlineGold)
                            ) { Text("COPY ROOM CODE", color = OnlineGold) }
                        }
                        OutlinedButton(
                            onClick = {
                                scope.launch {
                                    busy = true
                                    try {
                                        repository.cancelRoom(current.id)
                                        match = null
                                        message = "Room cancelled."
                                    } catch (exception: Exception) {
                                        error = exception.message ?: "Could not cancel room."
                                    } finally { busy = false }
                                }
                            },
                            enabled = !busy,
                            modifier = Modifier.fillMaxWidth()
                        ) { Text(if (current.matchType == "random") "CANCEL SEARCH" else "CANCEL ROOM") }
                    }
                }
            } else {
                val resolution = current.lastResolution
                val resolvedRound = resolution?.get("round_number")?.jsonPrimitive?.contentOrNull?.toIntOrNull()
                val resolutionOutcome = resolution?.get("outcome")?.jsonPrimitive?.contentOrNull
                val roundResultPending = current.status == "active" &&
                    resolvedRound == current.currentRound && resolutionOutcome == "ongoing"

                if (roundResultPending && resolution != null) {
                    RoundResultCard(
                        resolution = resolution,
                        isPlayerOne = current.isPlayerOne,
                        myContinue = current.myContinue,
                        opponentContinue = current.opponentContinue,
                        busy = busy,
                        secondsUntilAutoContinue = continueSecondsLeft,
                        matchFinished = false,
                        winnerIsMe = false,
                        onContinue = { runAction { repository.continueRound(current.id) } },
                        onBackToArena = { match = null }
                    )
                } else if (current.status == "active") {
                    val dice = current.myDice.orEmpty()
                    Card(
                        colors = CardDefaults.cardColors(containerColor = OnlinePanel),
                        shape = RoundedCornerShape(18.dp),
                        border = BorderStroke(1.dp, Color(0xFF344652))
                    ) {
                        Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            NorseTimerLine(
                                label = if (current.myFinalized) "AUTO-SUBMIT DEADLINE" else "TIME LEFT TO LOCK & SUBMIT",
                                secondsLeft = roundSecondsLeft,
                                detail = if (current.myFinalized) "Waiting for your rival" else "Unsubmitted dice will be locked automatically"
                            )
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Text("YOUR DICE", color = OnlineText, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                                Text("${current.myRerollsUsed}/2 REROLLS", color = OnlineGold, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                dice.forEachIndexed { index, symbol ->
                                    val isLocked = index in current.myLockedIndices
                                    val isSelected = index in selectedIndices
                                    OnlineDiceTile(
                                        modifier = Modifier.weight(1f),
                                        symbol = symbol,
                                        selected = isLocked || isSelected,
                                        enabled = !current.myFinalized && !isLocked,
                                        onClick = {
                                            selectedIndices = if (isSelected) selectedIndices - index
                                            else selectedIndices + index
                                        }
                                    )
                                }
                            }
                            if (current.myFinalized) {
                                Text("Your selection is locked. Waiting for the opponent…",
                                    color = OnlineGold, fontSize = 12.sp)
                            } else {
                                current.mySubmissionError?.let {
                                    Text(it, color = OnlineRed, fontSize = 11.sp)
                                }
                                Text("Selected dice will be kept. All other unlocked dice reroll.",
                                    color = OnlineMuted, fontSize = 11.sp)
                                Button(
                                    onClick = { runAction { repository.reroll(current.id, selectedIndices) } },
                                    enabled = !busy && current.mySubmissionError == null &&
                                        current.myRerollsUsed < 2 &&
                                        (current.myLockedIndices + selectedIndices).size < 5,
                                    modifier = Modifier.fillMaxWidth(),
                                    colors = ButtonDefaults.buttonColors(containerColor = OnlineGold, contentColor = Color(0xFF1A2025))
                                ) { Text("REROLL UNLOCKED DICE", fontWeight = FontWeight.Bold) }

                                Text("GOD FAVOR", color = OnlineGold, fontWeight = FontWeight.Bold, fontSize = 12.sp)
                                OnlineAbilityChoice(
                                    "No Favor", "Keep your tokens", 0,
                                    selectedAbility == NorseDiceAbility.NONE,
                                    onClick = { selectedAbility = NorseDiceAbility.NONE }
                                )
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    OnlineAbilityChoice(
                                        "Stonewall", "Block 2 additional Blade attacks", 3,
                                        selectedAbility == NorseDiceAbility.STONEWALL,
                                        onClick = { selectedAbility = NorseDiceAbility.STONEWALL },
                                        modifier = Modifier.weight(1f)
                                    )
                                    OnlineAbilityChoice(
                                        "Storm Volley", "Launch 2 additional Arrow attacks", 4,
                                        selectedAbility == NorseDiceAbility.STORM_VOLLEY,
                                        onClick = { selectedAbility = NorseDiceAbility.STORM_VOLLEY },
                                        modifier = Modifier.weight(1f)
                                    )
                                }
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    OnlineAbilityChoice(
                                        "Raven's Bargain", "Steal up to 2 favor", 3,
                                        selectedAbility == NorseDiceAbility.RAVENS_BARGAIN,
                                        onClick = { selectedAbility = NorseDiceAbility.RAVENS_BARGAIN },
                                        modifier = Modifier.weight(1f)
                                    )
                                    OnlineAbilityChoice(
                                        "Hearth Renewal", "Restore up to 2 health", 4,
                                        selectedAbility == NorseDiceAbility.HEARTH_RENEWAL,
                                        onClick = { selectedAbility = NorseDiceAbility.HEARTH_RENEWAL },
                                        modifier = Modifier.weight(1f)
                                    )
                                }
                                Button(
                                    onClick = { runAction { repository.submitSelection(current.id, selectedAbility) } },
                                    enabled = !busy,
                                    modifier = Modifier.fillMaxWidth(),
                                    colors = ButtonDefaults.buttonColors(containerColor = OnlineGold, contentColor = Color(0xFF1A2025))
                                ) { Text("LOCK & SUBMIT SELECTION", fontWeight = FontWeight.Bold) }
                            }
                            Text(
                                if (current.opponentFinalized) "Opponent has submitted their selection."
                                else "Opponent is choosing dice…",
                                color = OnlineMuted, fontSize = 11.sp
                            )
                        }
                    }
                } else {
                    if (resolution != null) {
                        RoundResultCard(
                            resolution = resolution,
                            isPlayerOne = current.isPlayerOne,
                            myContinue = false,
                            opponentContinue = false,
                            busy = busy,
                            matchFinished = true,
                            winnerIsMe = current.winnerId == current.myPlayerId,
                            onContinue = {},
                            onBackToArena = { match = null }
                        )
                    } else {
                        Card(
                            colors = CardDefaults.cardColors(containerColor = OnlinePanel),
                            shape = RoundedCornerShape(18.dp),
                            border = BorderStroke(1.dp, OnlineGold)
                        ) {
                            Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text("MATCH ${current.status.uppercase()}", color = OnlineGold, fontWeight = FontWeight.ExtraBold, fontSize = 18.sp)
                                Text(
                                    when {
                                        current.winnerId == current.myPlayerId -> "Victory"
                                        current.winnerId != null -> "Defeat"
                                        else -> "This match is no longer active."
                                    }, color = OnlineText
                                )
                                Button(onClick = { match = null }, modifier = Modifier.fillMaxWidth(),
                                    colors = ButtonDefaults.buttonColors(containerColor = OnlineGold, contentColor = Color(0xFF1A2025))) {
                                    Text("BACK TO ONLINE ARENA")
                                }
                            }
                        }
                    }
                }
            }
        }

        message?.let { Text(it, color = OnlineGold, fontSize = 12.sp, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth()) }
        error?.let { Text(it, color = OnlineRed, fontSize = 12.sp, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth()) }
        if (busy) Text("Connecting…", color = OnlineMuted, modifier = Modifier.fillMaxWidth(), textAlign = TextAlign.Center)
        Text("ONLINE MULTIPLAYER · SERVER-AUTHORITATIVE MATCH", color = Color(0xFF77858D), fontSize = 9.sp,
            letterSpacing = 1.sp, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth().padding(bottom = 10.dp))
    }

    if (showForfeitConfirmation) {
        AlertDialog(
            onDismissRequest = { if (!busy) showForfeitConfirmation = false },
            shape = RoundedCornerShape(24.dp),
            containerColor = OnlinePanel,
            tonalElevation = 12.dp,
            title = {
                Text("FORFEIT THIS MATCH?", fontWeight = FontWeight.ExtraBold,
                    letterSpacing = 1.sp, color = OnlineGold)
            },
            text = {
                Text("Leaving this way ends the battle immediately and awards victory to your opponent.\n\nIf you only want to leave the arena temporarily, choose Keep Playing and use Back instead.",
                    color = OnlineMuted, fontSize = 13.sp)
            },
            confirmButton = {
                TextButton(
                    enabled = !busy,
                    onClick = {
                        val matchToForfeit = match ?: existingMatch
                        if (matchToForfeit != null) {
                            showForfeitConfirmation = false
                            scope.launch {
                                busy = true
                                error = null
                                try {
                                    val result = repository.forfeitMatch(matchToForfeit.id)
                                    match = result
                                    existingMatch = null
                                } catch (cancelled: CancellationException) {
                                    throw cancelled
                                } catch (exception: Exception) {
                                    error = exception.message ?: "Could not forfeit the match."
                                } finally { busy = false }
                            }
                        } else {
                            showForfeitConfirmation = false
                        }
                    }
                ) { Text("FORFEIT & EXIT", color = OnlineRed, fontWeight = FontWeight.ExtraBold) }
            },
            dismissButton = {
                TextButton(onClick = { showForfeitConfirmation = false }, enabled = !busy) {
                    Text("KEEP PLAYING", color = OnlineGold, fontWeight = FontWeight.Bold)
                }
            }
        )
    }
}

@Composable
private fun NorseTimerLine(label: String, secondsLeft: Int?, detail: String) {
    val seconds = (secondsLeft ?: 0).coerceAtLeast(0)
    Surface(
        modifier = Modifier.fillMaxWidth(),
        color = Color(0xFF172630),
        shape = RoundedCornerShape(12.dp),
        border = BorderStroke(1.dp, OnlineGold.copy(alpha = 0.55f))
    ) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 9.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp), modifier = Modifier.weight(1f)) {
                Text(label, color = OnlineGold, fontSize = 9.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = 1.sp)
                Text(detail, color = OnlineMuted, fontSize = 10.sp)
            }
            Text(
                "%02d:%02d".format(seconds / 60, seconds % 60),
                color = if (seconds <= 10) OnlineRed else OnlineText,
                fontSize = 21.sp,
                fontWeight = FontWeight.ExtraBold
            )
        }
    }
}

private fun String.secondsRemaining(nowMillis: Long): Int {
    val deadlineMillis = runCatching { OffsetDateTime.parse(this).toInstant().toEpochMilli() }.getOrNull()
        ?: return 0
    return (((deadlineMillis - nowMillis).coerceAtLeast(0L) + 999L) / 1_000L).toInt()
}

@Composable
private fun RoundResultCard(
    resolution: JsonObject,
    isPlayerOne: Boolean,
    myContinue: Boolean,
    opponentContinue: Boolean,
    busy: Boolean,
    secondsUntilAutoContinue: Int? = null,
    matchFinished: Boolean,
    winnerIsMe: Boolean,
    onContinue: () -> Unit,
    onBackToArena: () -> Unit
) {
    val round = resolution.resultInt("round_number")
    val outcome = resolution.resultString("outcome") ?: "resolved"
    val myKey = if (isPlayerOne) "player_one" else "player_two"
    val rivalKey = if (isPlayerOne) "player_two" else "player_one"
    val mySide = resolution[myKey]?.let { runCatching { it.jsonObject }.getOrNull() }
    val rivalSide = resolution[rivalKey]?.let { runCatching { it.jsonObject }.getOrNull() }

    Card(
        colors = CardDefaults.cardColors(containerColor = OnlinePanel),
        shape = RoundedCornerShape(18.dp),
        border = BorderStroke(1.dp, OnlineGold)
    ) {
        Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(
                if (matchFinished) "ROUND $round · MATCH ${outcome.replace('_', ' ').uppercase()}"
                else "ROUND $round · BATTLE RESULT",
                color = OnlineGold, fontWeight = FontWeight.ExtraBold, fontSize = 16.sp
            )
            if (mySide != null && rivalSide != null) {
                RoundResultDetails(mySide, rivalSide)
            } else if (outcome == "forfeit") {
                Text("This match ended by forfeit.", color = OnlineText, fontSize = 13.sp)
            } else {
                Text("The server saved the match result, but detailed dice data is unavailable for this result.",
                    color = OnlineMuted, fontSize = 12.sp)
            }

            if (matchFinished) {
                Text(
                    when {
                        outcome == "draw" -> "DRAW"
                        winnerIsMe -> "VICTORY"
                        outcome == "player_one_won" || outcome == "player_two_won" || outcome == "forfeit" -> "DEFEAT"
                        else -> "MATCH FINISHED"
                    },
                    color = OnlineGold, fontWeight = FontWeight.ExtraBold, fontSize = 18.sp
                )
                Button(
                    onClick = onBackToArena,
                    modifier = Modifier.fillMaxWidth(),
                    colors = ButtonDefaults.buttonColors(containerColor = OnlineGold, contentColor = Color(0xFF1A2025))
                ) { Text("BACK TO ONLINE ARENA") }
            } else {
                NorseTimerLine(
                    label = "AUTO-CONTINUE IN",
                    secondsLeft = secondsUntilAutoContinue,
                    detail = if (myContinue) "You are ready · waiting for the rival or timeout" else "Next round starts automatically"
                )
                when {
                    myContinue -> Text(
                        if (opponentContinue) "Both players are ready. Starting the next round…"
                        else "You are ready. Waiting for the rival to continue…",
                        color = OnlineGold, fontSize = 12.sp, fontWeight = FontWeight.SemiBold
                    )
                    opponentContinue -> Text("Rival is ready. Continue when you are ready.",
                        color = OnlineMuted, fontSize = 12.sp)
                    else -> Text("Review your result and the rival's dice. The next round starts automatically when the timer ends.",
                        color = OnlineMuted, fontSize = 12.sp)
                }
                Button(
                    onClick = onContinue,
                    enabled = !busy && !myContinue,
                    modifier = Modifier.fillMaxWidth(),
                    colors = ButtonDefaults.buttonColors(containerColor = OnlineGold, contentColor = Color(0xFF1A2025))
                ) { Text(if (myContinue) "WAITING FOR RIVAL" else "CONTINUE TO NEXT ROUND", fontWeight = FontWeight.Bold) }
            }
        }
    }
}

@Composable
private fun RoundResultDetails(
    player: JsonObject,
    opponent: JsonObject
) {
    val dice = player.resultDice("dice")
    val opponentDice = opponent.resultDice("dice")
    val ability = player.resultString("ability") ?: "NONE"

    val blade = dice.count { it == NorseDiceSymbol.BLADE }
    val arrow = dice.count { it == NorseDiceSymbol.ARROW } +
        if (ability == "STORM_VOLLEY") 2 else 0
    val guard = dice.count { it == NorseDiceSymbol.GUARD } +
        if (ability == "STONEWALL") 2 else 0
    val ward = dice.count { it == NorseDiceSymbol.WARD }
    val opponentBlade = opponentDice.count { it == NorseDiceSymbol.BLADE }
    val opponentArrow = opponentDice.count { it == NorseDiceSymbol.ARROW } +
        if ((opponent.resultString("ability") ?: "NONE") == "STORM_VOLLEY") 2 else 0
    val bladeBlocked = minOf(opponentBlade, guard)
    val arrowBlocked = minOf(opponentArrow, ward)

    Column(
        Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Text("YOUR DICE", color = OnlineGold, fontSize = 11.sp, fontWeight = FontWeight.Bold)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
            dice.forEach { symbol -> OnlineRevealedDiceTile(symbol, Modifier.weight(1f)) }
            if (dice.isEmpty()) Text("Dice details unavailable", color = OnlineMuted, fontSize = 11.sp)
        }

        Text("RIVAL'S DICE", color = OnlineGold, fontSize = 11.sp, fontWeight = FontWeight.Bold)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
            opponentDice.forEach { symbol -> OnlineRevealedDiceTile(symbol, Modifier.weight(1f)) }
            if (opponentDice.isEmpty()) Text("Dice details unavailable", color = OnlineMuted, fontSize = 11.sp)
        }

        Text("GOD FAVOR  ·  ${ability.resultAbilityLabel()}",
            color = OnlineGold, fontSize = 11.sp, fontWeight = FontWeight.Bold)

        ResultDetailLine("Attack", "$blade Blade  ·  $arrow Arrow")
        ResultDetailLine("Defence", "$guard Guard  ·  $ward Ward")
        ResultDetailLine("Blocked", "$bladeBlocked Blade  ·  $arrowBlocked Arrow")

        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                ResultStatCell("Damage received", player.resultInt("damage_received").toString(), Modifier.weight(1f))
                ResultStatCell("Healing applied", "+${player.resultInt("healing_applied")}", Modifier.weight(1f))
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                ResultStatCell("Rune favor earned", "+${player.resultInt("rune_favor_earned")}", Modifier.weight(1f))
                ResultStatCell("Raider favor stolen", "+${player.resultInt("raider_favor_stolen")}", Modifier.weight(1f))
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                ResultStatCell("Ability favor spent", "-${player.resultInt("favor_spent")}", Modifier.weight(1f))
                ResultStatCell("Raven favor stolen", "+${player.resultInt("raven_favor_stolen")}", Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun OnlineRevealedDiceTile(symbol: NorseDiceSymbol, modifier: Modifier = Modifier) {
    Surface(
        modifier = modifier.aspectRatio(0.88f),
        color = Color(0xFF182630),
        shape = RoundedCornerShape(10.dp),
        border = BorderStroke(1.dp, OnlineGold.copy(alpha = 0.55f))
    ) {
        Column(Modifier.fillMaxSize().padding(2.dp), horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center) {
            Text(symbol.onlineGlyph(), color = OnlineGold, fontSize = 22.sp)
            Text(symbol.name, color = OnlineText, fontSize = 7.sp, fontWeight = FontWeight.Bold)
        }
    }
}

@Composable
private fun ResultStatCell(label: String, value: String, modifier: Modifier = Modifier) {
    Row(
        modifier = modifier.padding(vertical = 3.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            label,
            color = OnlineMuted,
            fontSize = 8.sp,
            maxLines = 1,
            modifier = Modifier.weight(1f)
        )
        Text(value, color = OnlineText, fontSize = 10.sp, fontWeight = FontWeight.Bold)
    }
}

@Composable
private fun ResultDetailLine(label: String, value: String) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
        Text(label, color = OnlineMuted, fontSize = 10.sp)
        Text(value, color = OnlineText, fontSize = 10.sp, fontWeight = FontWeight.SemiBold)
    }
}

private fun JsonObject.resultString(key: String): String? =
    this[key]?.let { runCatching { it.jsonPrimitive.contentOrNull }.getOrNull() }

private fun JsonObject.resultInt(key: String): Int = resultString(key)?.toIntOrNull() ?: 0

private fun JsonObject.resultDice(key: String): List<NorseDiceSymbol> =
    this[key]?.let { element ->
        runCatching { element.jsonArray.map { NorseDiceSymbol.valueOf(it.jsonPrimitive.content) } }.getOrNull()
    }.orEmpty()

private fun String.resultAbilityLabel(): String = when (this) {
    "STONEWALL" -> "Stonewall"
    "STORM_VOLLEY" -> "Storm Volley"
    "RAVENS_BARGAIN" -> "Raven's Bargain"
    "HEARTH_RENEWAL" -> "Hearth Renewal"
    else -> "No Favor"
}

@Composable
private fun MatchStatusCards(match: NorseDiceOnlineMatch) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OnlineStatusCard("YOU", match.myHealth, match.myFavor, Modifier.weight(1f))
        OnlineStatusCard("RIVAL", match.opponentHealth, match.opponentFavor, Modifier.weight(1f))
    }
}

@Composable
private fun OnlineStatusCard(title: String, health: Int, favor: Int, modifier: Modifier) {
    Card(modifier, colors = CardDefaults.cardColors(containerColor = OnlinePanel),
        shape = RoundedCornerShape(14.dp), border = BorderStroke(1.dp, Color(0xFF344652))) {
        Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(title, color = OnlineGold, fontSize = 10.sp, fontWeight = FontWeight.Bold)
            Text("$health HP", color = OnlineText, fontSize = 20.sp, fontWeight = FontWeight.ExtraBold)
            Text("◆ $favor Favor", color = OnlineGold, fontSize = 11.sp)
        }
    }
}

@Composable
private fun OnlineDiceTile(
    modifier: Modifier,
    symbol: NorseDiceSymbol,
    selected: Boolean,
    enabled: Boolean,
    onClick: () -> Unit
) {
    Surface(
        modifier = modifier.aspectRatio(0.82f).clickable(enabled = enabled, onClick = onClick),
        color = if (selected) Color(0xFF5A4829) else OnlinePanelAlt,
        shape = RoundedCornerShape(11.dp),
        border = BorderStroke(if (selected) 2.dp else 1.dp, if (selected) OnlineGold else Color(0xFF43545F))
    ) {
        Column(Modifier.fillMaxSize().padding(3.dp), horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center) {
            Text(symbol.onlineGlyph(), fontSize = 20.sp)
            Text(symbol.name, color = if (selected) OnlineGold else OnlineMuted, fontSize = 7.sp, fontWeight = FontWeight.Bold)
        }
    }
}

@Composable
private fun OnlineAbilityChoice(
    title: String,
    detail: String,
    cost: Int,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier.fillMaxWidth().clickable(onClick = onClick),
        color = if (selected) Color(0xFF493C27) else OnlinePanelAlt,
        shape = RoundedCornerShape(10.dp),
        border = BorderStroke(if (selected) 2.dp else 1.dp, if (selected) OnlineGold else Color(0xFF40515C))
    ) {
        Row(Modifier.fillMaxWidth().padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(title, color = OnlineText, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                Text(detail, color = OnlineMuted, fontSize = 10.sp)
            }
            Text(if (cost == 0) "FREE" else "$cost ◆", color = OnlineGold, fontSize = 11.sp, fontWeight = FontWeight.Bold)
        }
    }
}

private fun NorseDiceSymbol.onlineGlyph(): String = when (this) {
    NorseDiceSymbol.BLADE -> "⚔"
    NorseDiceSymbol.ARROW -> "➶"
    NorseDiceSymbol.GUARD -> "🛡"
    NorseDiceSymbol.WARD -> "◈"
    NorseDiceSymbol.RAIDER -> "🪙"
    NorseDiceSymbol.RUNE -> "ᚱ"
}
