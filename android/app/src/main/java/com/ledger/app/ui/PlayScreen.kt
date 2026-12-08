package com.ledger.app.ui

import com.ledger.app.play.slidingescape.SlidingEscapeScreen
import com.ledger.app.play.arrowmaze.ArrowMazeScreen
import com.ledger.app.play.arrowmaze.ArrowMazeOnlineScreen

import java.time.Instant

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ArrowBack
import androidx.compose.material.icons.outlined.ChevronRight
import androidx.compose.material.icons.outlined.CloudDone
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.ScaffoldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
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
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.ledger.app.cloudgroup.CloudAuthManager
import com.ledger.app.cloudgroup.CloudGroupRepository
import com.ledger.app.cloudgroup.CloudSupabaseRemoteDataSource
import com.ledger.app.cloudgroup.CloudSupabaseClient
import com.ledger.app.cloudgroup.RandomMatchResult
import com.ledger.app.cloudgroup.TicTacToeGame
import com.ledger.app.cloudgroup.TicTacToeLeaderboardEntry
import com.ledger.app.cloudgroup.TicTacToeRepository
import io.github.jan.supabase.auth.auth
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val PlayBlue = Color(0xFF246BCE)
private val PlayInk = Color(0xFF172033)
private val PlayMuted = Color(0xFF697386)
private val PlayBackground = Color(0xFFFFFFFF)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PlayScreen(
    onBack: () -> Unit,
    currentUserId: String,
    isPremium: Boolean = false,
    onHomeClick: () -> Unit = onBack,
    onExpensesClick: () -> Unit = {},
    onWriteClick: () -> Unit = {},
    onCalculateClick: () -> Unit = {},
    onSalesClick: () -> Unit = {},
    onChatClick: () -> Unit = {},
    onFeatureClick: () -> Unit = {},
    onLedgerClick: () -> Unit = {},
    onBusinessClick: () -> Unit = {},
    onPropertyClick: () -> Unit = {}
) {
    val context = LocalContext.current
    val repository = remember { TicTacToeRepository() }
    val preferences = remember(context) {
        context.getSharedPreferences("ledger_ttt_state", Context.MODE_PRIVATE)
    }
    val scope = androidx.compose.runtime.rememberCoroutineScope()

    var page by rememberSaveable { mutableStateOf("home") }
    var game by remember { mutableStateOf<TicTacToeGame?>(null) }
    var selectedBoardSize by rememberSaveable { mutableStateOf(3) }
    var roomCode by rememberSaveable { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    var showForfeitConfirmation by remember { mutableStateOf(false) }
    var isConnectionChecking by remember { mutableStateOf(false) }
    var isOnlineConnected by remember { mutableStateOf<Boolean?>(null) }
    var connectionCheckError by remember { mutableStateOf<String?>(null) }
    var connectionCheckTrigger by remember { mutableStateOf(0) }
    var shouldCheckOnline by remember { mutableStateOf(false) }
    var authenticatedUserId by remember { mutableStateOf<String?>(null) }
    var displayName by remember { mutableStateOf<String?>(null) }
    var isPlayerProfileResolved by remember { mutableStateOf(false) }
    var nameInput by rememberSaveable { mutableStateOf("") }
    var nameMessage by rememberSaveable { mutableStateOf<String?>(null) }
    var showNameDialog by remember { mutableStateOf(false) }
    var leaderboard by remember { mutableStateOf<List<TicTacToeLeaderboardEntry>>(emptyList()) }
    var leaderboardLoading by remember { mutableStateOf(false) }

    val cloudAuthManager = remember(context) { CloudAuthManager(context) }
    val cloudGroupRepository = remember { CloudGroupRepository(CloudSupabaseRemoteDataSource()) }

    fun rememberGame(value: TicTacToeGame) {
        game = value
        selectedBoardSize = value.boardSize
        preferences.edit().putString("active_game_id", value.id).apply()
    }

    fun clearGame() {
        game = null
        preferences.edit().remove("active_game_id").apply()
    }

    fun saveDisplayName() {
        val cleaned = nameInput.trim()
        if (cleaned.length !in 2..24) {
            errorMessage = "Player name must be 2 to 24 characters."
            return
        }
        scope.launch {
            busy = true
            errorMessage = null
            nameMessage = null
            try {
                repository.setProfileName(cleaned)
                displayName = cleaned
                nameMessage = null
                showNameDialog = false
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                val details = error.message.orEmpty()
                val duplicateName = details.contains("already taken", ignoreCase = true) ||
                    details.contains("duplicate key", ignoreCase = true) ||
                    details.contains("23505", ignoreCase = true)
                if (duplicateName) {
                    nameMessage = "Name already exists. Please choose another name."
                } else {
                    errorMessage = details.ifBlank { "Could not save player name." }
                }
            } finally {
                busy = false
            }
        }
    }

    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME && shouldCheckOnline) {
                connectionCheckTrigger++
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    LaunchedEffect(currentUserId, connectionCheckTrigger, shouldCheckOnline) {
        if (!shouldCheckOnline) return@LaunchedEffect
        isConnectionChecking = true
        isPlayerProfileResolved = false
        connectionCheckError = null
        try {
            val restoredUser = withContext(Dispatchers.IO) {
                com.ledger.app.cloudgroup.CloudOnlineSession.awaitInitialized()
                cloudAuthManager.currentUser()
            }
            if (restoredUser == null ||
                (currentUserId.isNotBlank() && restoredUser.userId != currentUserId)
            ) {
                authenticatedUserId = null
                isOnlineConnected = false
                connectionCheckError = "Connect your Ledger Online account to play."
            } else {
                withContext(Dispatchers.IO) { cloudGroupRepository.loadGroups() }
                authenticatedUserId = restoredUser.userId
                isOnlineConnected = true

                try {
                    displayName = withContext(Dispatchers.IO) { repository.getProfileName() }
                    isPlayerProfileResolved = true
                    if (displayName.isNullOrBlank()) {
                        nameInput = ""
                        showNameDialog = true
                    }
                } catch (error: CancellationException) {
                    throw error
                } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                    errorMessage = error.message ?: "Could not load your player profile."
                }

                val savedId = preferences.getString("active_game_id", null)
                if (game == null && !savedId.isNullOrBlank()) {
                    try {
                        val restoredGame = withContext(Dispatchers.IO) { repository.getGame(savedId) }
                        if (restoredGame.status in setOf("active", "waiting")) {
                            game = restoredGame
                            selectedBoardSize = restoredGame.boardSize
                            page = if (restoredGame.status == "waiting") "invite_wait" else "game"
                        } else {
                            clearGame()
                        }
                    } catch (error: CancellationException) {
                        throw error
                    } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                        errorMessage = error.message ?: "Could not restore your previous match."
                    }
                }
            }
        } catch (error: CancellationException) {
            throw error
        } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
            authenticatedUserId = null
            isOnlineConnected = false
            connectionCheckError = error.message ?: "Unable to reach Ledger Online."
        } finally {
            isConnectionChecking = false
            shouldCheckOnline = false
        }
    }

    LaunchedEffect(game?.id) {
        val id = game?.id ?: return@LaunchedEffect
        try {
            repository.observeGame(id) { updated ->
                game = updated
                if (updated.status == "active" && page == "invite_wait") page = "game"
                if (updated.status == "cancelled" || updated.status == "expired") {
                    errorMessage = if (updated.status == "expired") "This match has expired." else "This room was closed."
                }
            }
        } catch (error: CancellationException) {
            throw error
        } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
            errorMessage = error.message ?: "Live connection interrupted. Reopen the match to reconnect."
        }
    }

    LaunchedEffect(page, selectedBoardSize) {
        if (page == "random_wait") {
            while (isActive) {
                delay(2500)
                try {
                    when (val result = repository.joinRandomMatch(selectedBoardSize)) {
                        RandomMatchResult.Waiting -> Unit
                        is RandomMatchResult.Matched -> {
                            rememberGame(result.game)
                            page = "game"
                        }
                    }
                } catch (error: CancellationException) {
                    throw error
                } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                    errorMessage = error.message ?: "Unable to find a match."
                }
            }
        }
    }

    LaunchedEffect(page, game?.id) {
        if (page == "invite_wait") {
            val id = game?.id ?: return@LaunchedEffect
            while (isActive) {
                try {
                    val latest = repository.getGame(id)
                    game = latest
                    when (latest.status) {
                        "active" -> {
                            errorMessage = null
                            page = "game"
                            break
                        }
                        "cancelled" -> {
                            errorMessage = "This room was closed."
                            return@LaunchedEffect
                        }
                        "expired" -> {
                            errorMessage = "This invite room has expired."
                            return@LaunchedEffect
                        }
                    }
                } catch (error: CancellationException) {
                    throw error
                } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                    errorMessage = error.message ?: "Checking whether your friend has joined…"
                }
                delay(2000)
            }
        }
    }

    LaunchedEffect(page, authenticatedUserId) {
        if (page in setOf("modes", "leaderboard") && authenticatedUserId != null) {
            leaderboardLoading = true
            try {
                leaderboard = repository.getLeaderboard()
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                errorMessage = error.message ?: "Could not load leaderboard."
            } finally {
                leaderboardLoading = false
            }
        }
    }

    DisposableEffect(lifecycleOwner, game?.id) {
        val id = game?.id
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME && id != null) {
                scope.launch {
                    try {
                        game = repository.getGame(id)
                    } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                        errorMessage = error.message ?: "Could not reconnect to the match."
                    }
                }
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    fun returnHome() {
        page = "home"
        roomCode = ""
        errorMessage = null
    }

    fun cancelCurrentWait() {
        scope.launch {
            busy = true
            try {
                if (page == "random_wait") {
                    repository.cancelRandomMatch()
                } else if (page == "invite_wait") {
                    game?.let { repository.cancelInvite(it.id) }
                    clearGame()
                }
                page = "lobby"
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                errorMessage = error.message ?: "Could not cancel the request."
            } finally {
                busy = false
            }
        }
    }

    BackHandler(enabled = page != "home" && page != "sudoku" && page != "norse_online") {
        when (page) {
            "random_wait", "invite_wait" -> cancelCurrentWait()
            "join" -> page = "lobby"
            "game" -> page = "lobby"
            "leaderboard" -> page = "lobby"
            "sudoku" -> page = "home"
            "sliding_escape" -> page = "home"
            "arrow_maze" -> page = "arrow_maze_modes"
            "arrow_maze_online" -> page = "arrow_maze_modes"
            "arrow_maze_modes" -> page = "home"
            "lobby" -> page = "modes"
            "modes" -> returnHome()
            else -> returnHome()
        }
    }

    BackHandler(enabled = page == "norse_online") {
        page = "home"
    }

    Scaffold(
        containerColor = if (page == "sliding_escape" || page == "arrow_maze" || page == "arrow_maze_online") Color(0xFF101722) else PlayBackground,
        contentWindowInsets = if (page == "sliding_escape" || page == "arrow_maze" || page == "arrow_maze_online") WindowInsets(0, 0, 0, 0)
            else ScaffoldDefaults.contentWindowInsets,
        bottomBar = {
            if (page == "home") {
                LedgerBottomNavigation(
                selectedTab = "play",
                isPremium = isPremium,
                onPartiesClick = onHomeClick,
                onExpensesClick = onExpensesClick,
                onWriteClick = onWriteClick,
                onCalculateClick = onCalculateClick,
                onSalesClick = onSalesClick,
                onPlayClick = { returnHome() },
                onChatClick = onChatClick,
                onFeatureClick = onFeatureClick,
                onLedgerClick = onLedgerClick,
                onBusinessClick = onBusinessClick,
                onPropertyClick = onPropertyClick
                )
            }
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .then(
                    if (page == "home") Modifier.verticalScroll(rememberScrollState())
                    else Modifier
                )
                .padding(horizontal = if (page == "norse_online" || page == "sliding_escape" || page == "arrow_maze" || page == "arrow_maze_online") 0.dp else if (page == "block_puzzle") 16.dp else 20.dp, vertical = if (page == "sudoku" || page == "block_puzzle" || page == "norse_online" || page == "sliding_escape" || page == "arrow_maze" || page == "arrow_maze_online") 0.dp else 16.dp),
            verticalArrangement = Arrangement.spacedBy(if (page == "sudoku" || page == "block_puzzle" || page == "norse_online" || page == "sliding_escape" || page == "arrow_maze" || page == "arrow_maze_online") 0.dp else 14.dp)
        ) {
            when (page) {
                "home" -> {
                    Card(
                        modifier = Modifier.fillMaxWidth().clickable {
                            nameInput = displayName.orEmpty()
                            nameMessage = null
                            showNameDialog = true
                        },
                        colors = CardDefaults.cardColors(containerColor = Color.White),
                        border = BorderStroke(1.dp, Color(0xFFDCE7F5)),
                        shape = RoundedCornerShape(20.dp),
                        elevation = CardDefaults.cardElevation(defaultElevation = 2.dp)
                    ) {
                        Row(
                            Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 16.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(14.dp)
                        ) {
                            Surface(
                                shape = RoundedCornerShape(16.dp),
                                color = Color(0xFFEAF2FF)
                            ) {
                                Box(
                                    modifier = Modifier.size(52.dp),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(
                                        displayName?.firstOrNull()?.uppercaseChar()?.toString() ?: "P",
                                        color = PlayBlue,
                                        fontSize = 23.sp,
                                        fontWeight = FontWeight.Bold
                                    )
                                }
                            }
                            Column(
                                modifier = Modifier.weight(1f),
                                verticalArrangement = Arrangement.spacedBy(3.dp)
                            ) {
                                Text(
                                    "PLAYER PROFILE",
                                    color = PlayBlue,
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.Bold,
                                    letterSpacing = 1.sp
                                )
                                Text(
                                    displayName?.takeIf { it.isNotBlank() } ?: "Set your player name",
                                    color = PlayInk,
                                    fontSize = 17.sp,
                                    fontWeight = FontWeight.Bold
                                )
                                Text(
                                    if (displayName.isNullOrBlank()) "Create your gaming identity" else "Your gaming identity · Tap to edit",
                                    color = PlayMuted,
                                    fontSize = 12.sp
                                )
                            }
                            Icon(
                                imageVector = Icons.Outlined.ChevronRight,
                                contentDescription = "Edit player profile",
                                tint = PlayBlue,
                                modifier = Modifier.size(22.dp)
                            )
                        }
                    }
                    Card(
                        modifier = Modifier.fillMaxWidth().clickable {
                            errorMessage = null
                            connectionCheckError = null
                            page = "modes"
                            shouldCheckOnline = true
                            connectionCheckTrigger++
                        },
                        colors = CardDefaults.cardColors(containerColor = Color.White),
                        border = BorderStroke(1.dp, Color(0xFFE7EAF0)),
                        shape = RoundedCornerShape(20.dp)
                    ) {
                        Row(
                            Modifier.fillMaxWidth().padding(18.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(16.dp)
                        ) {
                            Surface(shape = RoundedCornerShape(16.dp), color = Color(0xFFEAF2FF)) {
                                Text("✕ ○", Modifier.padding(horizontal = 13.dp, vertical = 17.dp),
                                    color = PlayBlue, fontSize = 19.sp, fontWeight = FontWeight.Bold)
                            }
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text("Tic Tac Toe", color = PlayInk, fontSize = 19.sp, fontWeight = FontWeight.Bold)
                                Text("Online multiplayer • 3×3 and 4×4", color = PlayMuted, fontSize = 12.sp)
                                Text("Open Game  →", color = PlayBlue, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                            }
                        }
                    }
                    Card(
                        modifier = Modifier.fillMaxWidth().clickable { page = "sudoku" },
                        colors = CardDefaults.cardColors(containerColor = Color.White),
                        border = BorderStroke(1.dp, Color(0xFFE7EAF0)),
                        shape = RoundedCornerShape(20.dp)
                    ) {
                        Row(
                            Modifier.fillMaxWidth().padding(18.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(16.dp)
                        ) {
                            Surface(shape = RoundedCornerShape(16.dp), color = Color(0xFFEAF8F1)) {
                                Text("9", Modifier.padding(horizontal = 17.dp, vertical = 12.dp),
                                    color = Color(0xFF16845B), fontSize = 27.sp, fontWeight = FontWeight.ExtraBold)
                            }
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text("Sudoku", color = PlayInk, fontSize = 19.sp, fontWeight = FontWeight.Bold)
                                Text("Number logic • Easy to Expert • Offline", color = PlayMuted, fontSize = 12.sp)
                                Text("Play Puzzle  →", color = PlayBlue, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                            }
                        }
                    }
                    Card(
                        modifier = Modifier.fillMaxWidth().clickable { page = "arrow_maze_modes" },
                        colors = CardDefaults.cardColors(containerColor = Color(0xFF111923)),
                        border = BorderStroke(1.dp, Color(0xFF344252)),
                        shape = RoundedCornerShape(20.dp)
                    ) {
                        Row(
                            Modifier.fillMaxWidth().padding(18.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(16.dp)
                        ) {
                            Surface(shape = RoundedCornerShape(16.dp), color = Color(0xFF263444)) {
                                Text("➜", Modifier.padding(horizontal = 13.dp, vertical = 12.dp),
                                    color = Color(0xFFE7B84F), fontSize = 27.sp, fontWeight = FontWeight.ExtraBold)
                            }
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text("Arrow Maze", color = Color.White, fontSize = 19.sp, fontWeight = FontWeight.Bold)
                                Text("Arrow logic • Single & online multiplayer", color = Color(0xFF9BA8B8), fontSize = 12.sp)
                                Text("PLAY  →", color = Color(0xFFE7B84F), fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                            }
                        }
                    }
                    Card(
                        modifier = Modifier.fillMaxWidth().clickable { page = "sliding_escape" },
                        colors = CardDefaults.cardColors(containerColor = Color.White),
                        border = BorderStroke(1.dp, Color(0xFFE7EAF0)),
                        shape = RoundedCornerShape(20.dp)
                    ) {
                        Row(
                            Modifier.fillMaxWidth().padding(18.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(16.dp)
                        ) {
                            Surface(
                                shape = RoundedCornerShape(16.dp),
                                color = Color(0xFFF0F1F4)
                            ) {
                                Text(
                                    "⇄",
                                    Modifier.padding(horizontal = 13.dp, vertical = 12.dp),
                                    color = Color(0xFF596579),
                                    fontSize = 27.sp,
                                    fontWeight = FontWeight.ExtraBold
                                )
                            }
                            Column(
                                Modifier.weight(1f),
                                verticalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Text("Sliding Escape", color = PlayInk, fontSize = 19.sp, fontWeight = FontWeight.Bold)
                                Text("Sliding block logic • Levels • Offline", color = PlayMuted, fontSize = 12.sp)
                                Text("Play Puzzle  →", color = PlayBlue, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                            }
                        }
                    }
                    Card(
                        modifier = Modifier.fillMaxWidth().clickable { page = "block_puzzle" },
                        colors = CardDefaults.cardColors(containerColor = Color.White),
                        border = BorderStroke(1.dp, Color(0xFFE7EAF0)),
                        shape = RoundedCornerShape(20.dp)
                    ) {
                        Row(
                            Modifier.fillMaxWidth().padding(18.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(16.dp)
                        ) {
                            Surface(shape = RoundedCornerShape(16.dp), color = Color(0xFFFFF3E4)) {
                                Text("▦", Modifier.padding(horizontal = 13.dp, vertical = 12.dp),
                                    color = Color(0xFFD88724), fontSize = 27.sp, fontWeight = FontWeight.ExtraBold)
                            }
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text("Block Puzzle", color = PlayInk, fontSize = 19.sp, fontWeight = FontWeight.Bold)
                                Text("Classic block game", color = PlayMuted, fontSize = 12.sp)
                                Text("Play Game  →", color = PlayBlue, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                            }
                        }
                    }
                    Card(
                        modifier = Modifier.fillMaxWidth().clickable {
                            errorMessage = null
                            connectionCheckError = null
                            page = "norse_online"
                            shouldCheckOnline = true
                            connectionCheckTrigger++
                        },
                        colors = CardDefaults.cardColors(containerColor = Color(0xFF17232D)),
                        border = BorderStroke(1.dp, Color(0xFF6B552F)),
                        shape = RoundedCornerShape(20.dp)
                    ) {
                        Row(
                            Modifier.fillMaxWidth().padding(18.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(16.dp)
                        ) {
                            Surface(shape = RoundedCornerShape(16.dp), color = Color(0xFF3D3323)) {
                                Text("ᚱ", Modifier.padding(horizontal = 15.dp, vertical = 12.dp),
                                    color = Color(0xFFE2B45B), fontSize = 28.sp, fontWeight = FontWeight.Bold)
                            }
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text("Norse Dice Arena", color = Color(0xFFF4F0E7), fontSize = 19.sp, fontWeight = FontWeight.Bold)
                                Text("Online Viking dice battle", color = Color(0xFFAFBBC2), fontSize = 12.sp)
                                Text("Enter the Arena  →", color = Color(0xFFE2B45B), fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                            }
                        }
                    }
                    if (displayName != null) {
                        Text("Playing as ${displayName}", color = PlayMuted, fontSize = 13.sp)
                    }
                }

                "modes" -> {
                    TopLeaderboardCard(
                        topPlayer = leaderboard.firstOrNull(),
                        currentPlayer = leaderboard.firstOrNull { it.userId == authenticatedUserId },
                        currentDisplayName = displayName,
                        loading = leaderboardLoading,
                        onViewAll = { page = "leaderboard" }
                    )
                    Text("Choose your board size", color = PlayMuted, fontSize = 14.sp)
                    ModeCard(
                        title = "Classic 3×3",
                        subtitle = "Winner gets 1 point",
                        description = "Three same symbols in a row, column or diagonal.",
                        onClick = { selectedBoardSize = 3; page = "lobby" }
                    )
                    ModeCard(
                        title = "Challenge 4×4",
                        subtitle = "Winner gets 2 points",
                        description = "Any three consecutive same symbols win.",
                        onClick = { selectedBoardSize = 4; page = "lobby" }
                    )
                    if (game?.status == "active" || game?.status == "waiting") {
                        OutlinedButton(
                            onClick = { rememberGame(game!!); page = "game" },
                            modifier = Modifier.fillMaxWidth()
                        ) { Text("Resume ${game!!.boardSize}×${game!!.boardSize} Match") }
                    }
                }

                "lobby" -> {
                    Text(
                        "${selectedBoardSize}×${selectedBoardSize} Tic Tac Toe",
                        color = PlayInk, fontSize = 20.sp, fontWeight = FontWeight.Bold
                    )
                    Text(
                        if (selectedBoardSize == 3) "Winner: 1 point • Loser/Draw: 0 points"
                        else "Three consecutive symbols win • Winner: 2 points • Loser/Draw: 0 points",
                        color = PlayMuted, fontSize = 13.sp
                    )
                    Button(
                        onClick = {
                            scope.launch {
                                busy = true
                                errorMessage = null
                                try {
                                    when (val result = repository.joinRandomMatch(selectedBoardSize)) {
                                        RandomMatchResult.Waiting -> page = "random_wait"
                                        is RandomMatchResult.Matched -> {
                                            rememberGame(result.game)
                                            page = "game"
                                        }
                                    }
                                } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                                    errorMessage = error.message ?: "Could not start matchmaking."
                                } finally { busy = false }
                            }
                        },
                        modifier = Modifier.fillMaxWidth(),
                        enabled = !busy && displayName != null && isOnlineConnected == true
                    ) { Text("Find Random Match") }
                    OutlinedButton(
                        onClick = {
                            scope.launch {
                                busy = true
                                errorMessage = null
                                try {
                                    rememberGame(repository.createInvite(selectedBoardSize))
                                    page = "invite_wait"
                                } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                                    errorMessage = error.message ?: "Could not create invite room."
                                } finally { busy = false }
                            }
                        },
                        modifier = Modifier.fillMaxWidth(),
                        enabled = !busy && displayName != null && isOnlineConnected == true
                    ) { Text("Create Room") }
                    OutlinedButton(
                        onClick = { errorMessage = null; page = "join" },
                        modifier = Modifier.fillMaxWidth(),
                        enabled = !busy && displayName != null && isOnlineConnected == true
                    ) { Text("Join Room with Code") }
                    OutlinedButton(
                        onClick = { page = "leaderboard" },
                        modifier = Modifier.fillMaxWidth(),
                        enabled = !busy && isOnlineConnected == true
                    ) { Text("🏆  Leaderboard") }
                    TextButton(onClick = { page = "modes" }, modifier = Modifier.fillMaxWidth()) {
                        Text("Change Board Size")
                    }
                }

                "join" -> {
                    Text("Enter the 6-character room code shared by your friend.", color = PlayMuted)
                    OutlinedTextField(
                        value = roomCode,
                        onValueChange = { roomCode = it.uppercase().filter(Char::isLetterOrDigit).take(6) },
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text("Room Code") },
                        singleLine = true
                    )
                    Button(
                        onClick = {
                            scope.launch {
                                busy = true
                                errorMessage = null
                                try {
                                    rememberGame(repository.joinInvite(roomCode))
                                    page = "game"
                                } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                                    errorMessage = error.message ?: "Could not join this room."
                                } finally { busy = false }
                            }
                        },
                        enabled = !busy && isOnlineConnected == true && displayName != null && roomCode.length == 6,
                        modifier = Modifier.fillMaxWidth()
                    ) { Text("Join Game") }
                }

                "random_wait" -> WaitingPanel(
                    title = "Looking for another Ledger player…",
                    description = "Keep this screen open. We will connect you automatically when an opponent is found.",
                    onCancel = ::cancelCurrentWait
                )

                "invite_wait" -> {
                    val code = game?.inviteCode.orEmpty()
                    Text("Share this code with your friend. The match starts when they join.", color = PlayMuted)
                    Card(colors = CardDefaults.cardColors(containerColor = Color(0xFFF4F7FC))) {
                        Column(Modifier.fillMaxWidth().padding(20.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                            Text(code, color = PlayInk, fontSize = 30.sp, fontWeight = FontWeight.Bold, letterSpacing = 4.sp)
                            TextButton(onClick = {
                                val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                clipboard.setPrimaryClip(ClipData.newPlainText("Ledger game room", code))
                            }) {
                                Icon(Icons.Outlined.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                                Text("  Copy Code")
                            }
                        }
                    }
                    WaitingPanel(
                        title = "Waiting for your friend…",
                        description = "This room stays open for 30 minutes unless your friend joins earlier.",
                        onCancel = ::cancelCurrentWait
                    )
                }

                "leaderboard" -> {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("🏆", fontSize = 23.sp)
                        Column {
                            Text("Global Leaderboard", color = PlayInk, fontWeight = FontWeight.Bold, fontSize = 19.sp)
                            Text("Ranked by total points", color = PlayMuted, fontSize = 12.sp)
                        }
                    }
                    if (leaderboardLoading) {
                        CircularProgressIndicator(Modifier.align(Alignment.CenterHorizontally))
                    } else if (leaderboard.isEmpty()) {
                        Text("No leaderboard scores yet. Win a match to get started.", color = PlayMuted)
                    } else {
                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            leaderboard.forEach { entry ->
                                LeaderboardRow(entry = entry, isMe = entry.userId == authenticatedUserId)
                            }
                        }
                    }
                }

                "game" -> {
                    val activeGame = game
                    if (activeGame == null || authenticatedUserId == null) {
                        CircularProgressIndicator(Modifier.align(Alignment.CenterHorizontally))
                    } else {
                        GameBoard(
                            game = activeGame,
                            currentUserId = authenticatedUserId!!,
                            onMove = { position ->
                                scope.launch {
                                    busy = true
                                    errorMessage = null
                                    try {
                                        game = repository.makeMove(activeGame.id, position)
                                    } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                                        errorMessage = error.message ?: "Move could not be submitted."
                                        try { game = repository.getGame(activeGame.id) } catch (_: Exception) { }
                                    } finally { busy = false }
                                }
                            },
                            busy = busy,
                            onBackToPlay = { clearGame(); page = "lobby" },
                            onForfeit = { showForfeitConfirmation = true }
                        )
                    }
                }

                "sudoku" -> {
                    SudokuGameScreen(onBack = { page = "home" })
                }

                "sliding_escape" -> {
                    SlidingEscapeScreen(onBack = { page = "home" })
                }

                "arrow_maze_modes" -> {
                    Text("ARROW MAZE", color = PlayInk, fontSize = 20.sp, fontWeight = FontWeight.Black)
                    Card(
                        modifier = Modifier.fillMaxWidth().clickable { page = "arrow_maze" },
                        colors = CardDefaults.cardColors(containerColor = Color(0xFF17232D)),
                        border = BorderStroke(1.dp, Color(0xFF344252)), shape = RoundedCornerShape(18.dp)
                    ) {
                        Column(Modifier.fillMaxWidth().padding(18.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                            Text("Single Player", color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                            Text("Play offline", color = Color(0xFF9BA8B8), fontSize = 12.sp)
                        }
                    }
                    Card(
                        modifier = Modifier.fillMaxWidth().clickable {
                            page = "arrow_maze_online"
                            shouldCheckOnline = true
                            connectionCheckTrigger++
                        },
                        colors = CardDefaults.cardColors(containerColor = Color(0xFF17232D)),
                        border = BorderStroke(1.dp, Color(0xFF6B552F)), shape = RoundedCornerShape(18.dp)
                    ) {
                        Column(Modifier.fillMaxWidth().padding(18.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                            Text("Multiplayer", color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                            Text("Shared 10×7 board • Online", color = Color(0xFF9BA8B8), fontSize = 12.sp)
                        }
                    }
                }

                "arrow_maze" -> {
                    ArrowMazeScreen(onBack = { page = "arrow_maze_modes" })
                }

                "arrow_maze_online" -> {
                    when {
                        isConnectionChecking -> {
                            CircularProgressIndicator(Modifier.align(Alignment.CenterHorizontally))
                            Text("Checking Ledger Online account…", color = PlayMuted, fontSize = 13.sp)
                        }
                        isOnlineConnected == true -> ArrowMazeOnlineScreen(onBack = { page = "arrow_maze_modes" })
                        else -> Text(
                            connectionCheckError ?: "Connect your Ledger Online account to play multiplayer.",
                            color = MaterialTheme.colorScheme.error, fontSize = 14.sp
                        )
                    }
                }

                "block_puzzle" -> {
                    BlockPuzzleGameScreen(
                        onBack = { page = "home" },
                        currentDisplayName = displayName,
                        isPlayerProfileResolved = isPlayerProfileResolved,
                        onRequestPlayerName = {
                            if (isPlayerProfileResolved && displayName.isNullOrBlank()) {
                                nameInput = ""
                                showNameDialog = true
                            }
                        }
                    )
                }

                "norse_online" -> {
                    when {
                        isConnectionChecking -> {
                            CircularProgressIndicator(Modifier.align(Alignment.CenterHorizontally))
                            Text("Checking Ledger Online account…", color = PlayMuted, fontSize = 13.sp)
                        }
                        isOnlineConnected == true -> {
                            NorseDiceOnlineScreen(onBack = { page = "home" })
                        }
                        else -> {
                            Text(
                                connectionCheckError ?: "Connect your Ledger Online account to play Norse Dice Arena.",
                                color = MaterialTheme.colorScheme.error,
                                fontSize = 14.sp
                            )
                        }
                    }
                }
            }

            if (busy && page != "random_wait") {
                CircularProgressIndicator(Modifier.align(Alignment.CenterHorizontally))
            }
            if (page != "sudoku" && page != "block_puzzle" && page != "sliding_escape" && page != "arrow_maze" && page != "arrow_maze_online" && page != "arrow_maze_modes" && page != "norse_online" && isOnlineConnected == false && !isConnectionChecking) {
                Text(connectionCheckError ?: "Connect your Ledger Online account to play.",
                    color = MaterialTheme.colorScheme.error, fontSize = 13.sp)
            }
            errorMessage?.let {
                Text(it, color = MaterialTheme.colorScheme.error, fontSize = 13.sp)
            }
        }
    }

    if (showNameDialog) {
        AlertDialog(
            onDismissRequest = { if (!displayName.isNullOrBlank()) showNameDialog = false },
            shape = RoundedCornerShape(28.dp),
            containerColor = Color.White,
            titleContentColor = PlayInk,
            textContentColor = PlayMuted,
            tonalElevation = 10.dp,
            title = {
                Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    Text(
                        "PLAYER PROFILE",
                        color = PlayBlue,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        "Set your player name",
                        color = PlayInk,
                        fontSize = 20.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        "Choose a unique name that other players will see on the global leaderboard.",
                        color = PlayMuted,
                        fontSize = 13.sp
                    )
                    OutlinedTextField(
                        value = nameInput,
                        onValueChange = {
                            nameInput = it.take(24)
                            nameMessage = null
                        },
                        label = { Text("Player name") },
                        singleLine = true,
                        shape = RoundedCornerShape(14.dp),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = PlayBlue,
                            unfocusedBorderColor = Color(0xFFD8E1EE),
                            focusedLabelColor = PlayBlue,
                            cursorColor = PlayBlue,
                            focusedTextColor = PlayInk,
                            unfocusedTextColor = PlayInk
                        )
                    )
                    Text("2–24 characters • Must be unique", color = PlayMuted, fontSize = 12.sp)
                    nameMessage?.let {
                        Text(it, color = PlayBlue, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                    }
                }
            },
            confirmButton = {
                TextButton(enabled = !busy, onClick = ::saveDisplayName) { Text("Save Name") }
            },
            dismissButton = {
                if (!displayName.isNullOrBlank()) {
                    TextButton(onClick = { showNameDialog = false }) { Text("Cancel") }
                }
            }
        )
    }

    if (showForfeitConfirmation) {
        AlertDialog(
            onDismissRequest = { if (!busy) showForfeitConfirmation = false },
            title = { Text("Exit match?") },
            text = { Text("If you exit now, you will forfeit this match and your opponent will be declared the winner.") },
            confirmButton = {
                TextButton(
                    enabled = !busy,
                    onClick = {
                        val activeGame = game
                        if (activeGame != null) {
                            scope.launch {
                                busy = true
                                errorMessage = null
                                try {
                                    game = repository.forfeitGame(activeGame.id)
                                    showForfeitConfirmation = false
                                } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                                    errorMessage = error.message ?: "Could not forfeit this match."
                                    showForfeitConfirmation = false
                                } finally { busy = false }
                            }
                        } else showForfeitConfirmation = false
                    }
                ) { Text("Exit Match") }
            },
            dismissButton = {
                TextButton(enabled = !busy, onClick = { showForfeitConfirmation = false }) { Text("Cancel") }
            }
        )
    }
}

@Composable
private fun TopLeaderboardCard(
    topPlayer: TicTacToeLeaderboardEntry?,
    currentPlayer: TicTacToeLeaderboardEntry?,
    currentDisplayName: String?,
    loading: Boolean,
    onViewAll: () -> Unit
) {
    val isTopPlayerCurrentUser = topPlayer != null &&
        currentPlayer != null &&
        topPlayer.userId == currentPlayer.userId

    Card(
        modifier = Modifier.fillMaxWidth().clickable(onClick = onViewAll),
        colors = CardDefaults.cardColors(containerColor = Color(0xFFF2F6FF)),
        border = BorderStroke(1.dp, Color(0xFFDCE7FA)),
        shape = RoundedCornerShape(20.dp)
    ) {
        Column(
            Modifier.fillMaxWidth().padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text("🏆  LEADERBOARD", color = PlayBlue, fontWeight = FontWeight.Bold, fontSize = 12.sp)
            }

            if (loading && topPlayer == null) {
                Row(
                    Modifier.fillMaxWidth().padding(vertical = 8.dp),
                    horizontalArrangement = Arrangement.Center
                ) {
                    CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp)
                }
            } else {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = Color(0xFFFFE8A3)
                    ) {
                        Text("🥇", modifier = Modifier.padding(12.dp), fontSize = 25.sp)
                    }
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text("TOP PLAYER", color = PlayMuted, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                        Text(
                            (topPlayer?.displayName ?: "No champion yet") +
                                if (isTopPlayerCurrentUser) "  (You)" else "",
                            color = PlayInk,
                            fontWeight = FontWeight.Bold,
                            fontSize = 16.sp,
                            maxLines = 1
                        )
                        if (topPlayer != null) {
                            Text(
                                "Rank #${topPlayer.rank}  •  ${topPlayer.wins} wins  •  ${topPlayer.matches} matches",
                                color = PlayMuted,
                                fontSize = 11.sp
                            )
                        }
                    }
                    Column(horizontalAlignment = Alignment.End) {
                        Text("${topPlayer?.score ?: 0}", color = PlayBlue, fontWeight = FontWeight.ExtraBold, fontSize = 25.sp)
                        Text("POINTS", color = PlayMuted, fontSize = 9.sp, fontWeight = FontWeight.Bold)
                    }
                }

                if (!isTopPlayerCurrentUser) {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    color = Color.White,
                    shape = RoundedCornerShape(14.dp),
                    border = BorderStroke(1.dp, Color(0xFFE1E9F5))
                ) {
                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = 13.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Surface(shape = RoundedCornerShape(50), color = Color(0xFFEAF2FF)) {
                            Text("YOU", modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                                color = PlayBlue, fontWeight = FontWeight.Bold, fontSize = 10.sp)
                        }
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(currentDisplayName ?: currentPlayer?.displayName ?: "Your profile",
                                color = PlayInk, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                            Text(
                                currentPlayer?.let { "Rank #${it.rank}  •  ${it.wins} wins  •  ${it.matches} matches" }
                                    ?: "Play a match to appear on the leaderboard",
                                color = PlayMuted,
                                fontSize = 10.sp
                            )
                        }
                        Column(horizontalAlignment = Alignment.End) {
                            Text("${currentPlayer?.score ?: 0}", color = PlayInk, fontWeight = FontWeight.Bold, fontSize = 21.sp)
                            Text("POINTS", color = PlayMuted, fontSize = 9.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                }
                }
            }
        }
    }
}

@Composable
private fun ModeCard(
    title: String,
    subtitle: String,
    description: String,
    onClick: () -> Unit
) {
    Card(
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick),
        colors = CardDefaults.cardColors(containerColor = Color.White),
        border = BorderStroke(1.dp, Color(0xFFE7EAF0)),
        shape = RoundedCornerShape(18.dp)
    ) {
        Column(Modifier.fillMaxWidth().padding(18.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
            Text(title, color = PlayInk, fontWeight = FontWeight.Bold, fontSize = 19.sp)
            Text(subtitle, color = PlayBlue, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
            Text(description, color = PlayMuted, fontSize = 12.sp)
        }
    }
}

@Composable
private fun LeaderboardRow(entry: TicTacToeLeaderboardEntry, isMe: Boolean) {
    Card(
        colors = CardDefaults.cardColors(
            containerColor = if (isMe) Color(0xFFEAF2FF) else Color(0xFFF7F9FC)
        ),
        shape = RoundedCornerShape(14.dp)
    ) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                when (entry.rank) { 1 -> "🥇"; 2 -> "🥈"; 3 -> "🥉"; else -> "#${entry.rank}" },
                color = PlayInk, fontWeight = FontWeight.Bold
            )
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(entry.displayName + if (isMe) "  (You)" else "",
                    color = PlayInk, fontWeight = FontWeight.SemiBold)
                Text("${entry.wins} wins • ${entry.losses} losses • ${entry.matches} matches",
                    color = PlayMuted, fontSize = 11.sp)
            }
            Column(horizontalAlignment = Alignment.End) {
                Text("${entry.score}", color = PlayBlue, fontWeight = FontWeight.Bold, fontSize = 19.sp)
                Text("points", color = PlayMuted, fontSize = 10.sp)
            }
        }
    }
}

@Composable
private fun WaitingPanel(
    title: String,
    description: String,
    onCancel: () -> Unit
) {
    Column(
        Modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        CircularProgressIndicator(Modifier.size(34.dp), color = PlayBlue)
        Text(title, color = PlayInk, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center)
        Text(description, color = PlayMuted, textAlign = TextAlign.Center, fontSize = 13.sp)
        OutlinedButton(onClick = onCancel, modifier = Modifier.fillMaxWidth()) { Text("Cancel") }
    }
}

@Composable
private fun GameBoard(
    game: TicTacToeGame,
    currentUserId: String,
    onMove: (Int) -> Unit,
    busy: Boolean,
    onBackToPlay: () -> Unit,
    onForfeit: () -> Unit
) {
    val mySymbol = if (game.playerX == currentUserId) "X" else "O"
    val myTurn = game.status == "active" && game.currentTurn == currentUserId
    var clockNowMillis by remember(game.id, game.turnStartedAt) {
        mutableStateOf(System.currentTimeMillis())
    }

    LaunchedEffect(game.id, game.turnStartedAt, game.status) {
        while (game.status == "active" && game.turnStartedAt != null) {
            clockNowMillis = System.currentTimeMillis()
            delay(1_000)
        }
    }

    val turnStartMillis = remember(game.turnStartedAt) {
        game.turnStartedAt?.let { timestamp ->
            runCatching { Instant.parse(timestamp).toEpochMilli() }.getOrNull()
        }
    }
    val secondsRemaining = if (game.status == "active" && turnStartMillis != null) {
        (45L - ((clockNowMillis - turnStartMillis) / 1_000L).coerceAtLeast(0L))
            .coerceIn(0L, 45L).toInt()
    } else null
    val timerWarning = secondsRemaining != null && secondsRemaining <= 10
    val timerColor = if (timerWarning) Color(0xFFDC2626) else PlayBlue
    val points = if (game.boardSize == 4) 2 else 1
    val resultText = when {
        game.status == "finished" && game.winnerId == currentUserId -> "You Won! +$points points"
        game.status == "finished" && game.winnerId != null -> "You Lost • 0 points"
        game.status == "finished" -> "Match Draw • 0 points each"
        game.status == "expired" -> "Match Expired"
        game.status == "cancelled" -> "Match Cancelled"
        myTurn -> "Your Turn ($mySymbol)"
        else -> "Opponent's Turn"
    }
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(
                modifier = Modifier.weight(1f),
                horizontalAlignment = Alignment.Start
            ) {
                Text("YOU", color = PlayMuted, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                Text(mySymbol, color = PlayBlue, fontSize = 24.sp, fontWeight = FontWeight.Bold)
            }

            if (game.status == "active" && game.playerO != null) {
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = if (timerWarning) Color(0xFFFFF1F2) else Color(0xFFEFF6FF),
                    border = BorderStroke(
                        1.dp,
                        if (timerWarning) Color(0xFFFECACA) else Color(0xFFD8E7FF)
                    )
                ) {
                    Column(
                        modifier = Modifier.padding(horizontal = 13.dp, vertical = 9.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        Text(
                            "TIME LEFT",
                            color = if (timerWarning) Color(0xFFB91C1C) else PlayMuted,
                            fontSize = 9.sp,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            secondsRemaining?.let { "%02d:%02d".format(it / 60, it % 60) } ?: "--:--",
                            color = timerColor,
                            fontSize = 21.sp,
                            fontWeight = FontWeight.ExtraBold
                        )
                    }
                }
            }

            Column(
                modifier = Modifier.weight(1f),
                horizontalAlignment = Alignment.End
            ) {
                Text("OPPONENT", color = PlayMuted, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                Text(
                    if (mySymbol == "X") "O" else "X",
                    color = Color(0xFFD97706),
                    fontSize = 24.sp,
                    fontWeight = FontWeight.Bold
                )
            }
        }
        Text(
            resultText,
            modifier = Modifier.fillMaxWidth(),
            color = PlayInk,
            fontSize = 18.sp,
            fontWeight = FontWeight.Bold,
            textAlign = TextAlign.Center
        )
        Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
            game.board.chunked(game.boardSize).forEachIndexed { rowIndex, row ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(7.dp)
                ) {
                    row.forEachIndexed { columnIndex, value ->
                        val position = rowIndex * game.boardSize + columnIndex
                        val isBlocked = value == "BLOCKED"
                        Surface(
                            modifier = Modifier.weight(1f).aspectRatio(1f).clickable(
                                enabled = myTurn && !busy && value == null
                            ) { onMove(position) },
                            shape = RoundedCornerShape(if (game.boardSize == 4) 12.dp else 16.dp),
                            color = if (isBlocked) Color(0xFF475569) else Color(0xFFF3F6FA),
                            border = BorderStroke(
                                1.dp,
                                if (isBlocked) Color(0xFF334155) else Color(0xFFE3E8F0)
                            )
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Text(
                                    if (isBlocked) "×" else value.orEmpty(),
                                    color = if (isBlocked) Color.White
                                        else if (value == "X") PlayBlue else Color(0xFFD97706),
                                    fontSize = if (game.boardSize == 4) 30.sp else 42.sp,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }
                    }
                }
            }
        }
        if (game.status == "finished" || game.status == "expired" || game.status == "cancelled") {
            Button(onClick = onBackToPlay, modifier = Modifier.fillMaxWidth()) { Text("Back to Play") }
        } else {
            Text(
                "Three consecutive symbols in a row, column or diagonal win.",
                color = PlayMuted, fontSize = 12.sp, textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth()
            )
            Button(onClick = onForfeit, enabled = !busy, modifier = Modifier.fillMaxWidth()) {
                Text("Exit")
            }
        }
    }
}
