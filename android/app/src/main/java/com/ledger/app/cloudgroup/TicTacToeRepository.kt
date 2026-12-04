package com.ledger.app.cloudgroup

import io.github.jan.supabase.SupabaseClient
import io.github.jan.supabase.auth.auth
import io.github.jan.supabase.postgrest.postgrest
import io.github.jan.supabase.postgrest.rpc
import io.github.jan.supabase.postgrest.query.filter.FilterOperator
import io.github.jan.supabase.realtime.PostgresAction
import io.github.jan.supabase.realtime.channel
import io.github.jan.supabase.realtime.postgresChangeFlow
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

data class TicTacToeGame(
    val id: String,
    val inviteCode: String?,
    val status: String,
    val playerX: String,
    val playerO: String?,
    val currentTurn: String?,
    val board: List<String?>,
    val winnerId: String?,
    val expiresAt: String,
    val boardSize: Int = 3,
    val turnStartedAt: String? = null
)

data class TicTacToeLeaderboardEntry(
    val rank: Int,
    val userId: String,
    val displayName: String,
    val score: Int,
    val wins: Int,
    val losses: Int,
    val draws: Int,
    val matches: Int
)

sealed interface RandomMatchResult {
    data object Waiting : RandomMatchResult
    data class Matched(val game: TicTacToeGame) : RandomMatchResult
}

class TicTacToeRepository(
    private val supabase: SupabaseClient = CloudSupabaseClient.client
) {
    fun currentUserId(): String? = supabase.auth.currentUserOrNull()?.id

    private suspend fun requireUser() {
        com.ledger.app.cloudgroup.CloudOnlineSession.awaitInitialized()
        check(currentUserId() != null) {
            "Connect your Ledger Online account to play."
        }
    }

    suspend fun getProfileName(): String? {
        requireUser()
        val result = supabase.postgrest.rpc(
            "ttt_get_profile",
            buildJsonObject {}
        ).decodeAs<JsonObject>()
        return result.optionalString("display_name")
    }

    suspend fun setProfileName(name: String) {
        requireUser()
        supabase.postgrest.rpc(
            "ttt_set_display_name",
            buildJsonObject { put("p_display_name", name.trim()) }
        ).decodeAs<JsonObject>()
    }

    suspend fun getLeaderboard(): List<TicTacToeLeaderboardEntry> {
        requireUser()
        val result = supabase.postgrest.rpc(
            "ttt_get_leaderboard",
            buildJsonObject {}
        ).decodeAs<JsonArray>()
        return result.map { item ->
            val row = item.jsonObject
            TicTacToeLeaderboardEntry(
                rank = row.intValue("rank"),
                userId = row.requiredString("user_id"),
                displayName = row.requiredString("display_name"),
                score = row.intValue("score"),
                wins = row.intValue("wins"),
                losses = row.intValue("losses"),
                draws = row.intValue("draws"),
                matches = row.intValue("matches")
            )
        }
    }

    suspend fun joinRandomMatch(boardSize: Int): RandomMatchResult {
        requireUser()
        require(boardSize == 3 || boardSize == 4) { "Unsupported board size." }
        val result = supabase.postgrest.rpc(
            "ttt_join_random_match",
            buildJsonObject { put("p_board_size", boardSize) }
        ).decodeAs<JsonObject>()
        return if (result["status"]?.jsonPrimitive?.contentOrNull == "waiting") {
            RandomMatchResult.Waiting
        } else {
            val game = result["game"]?.jsonObject
                ?: error("The matchmaking response did not contain a game.")
            RandomMatchResult.Matched(parseGame(game))
        }
    }

    suspend fun cancelRandomMatch() {
        requireUser()
        supabase.postgrest.rpc("ttt_cancel_matchmaking", buildJsonObject {}).decodeAs<Boolean>()
    }

    suspend fun createInvite(boardSize: Int): TicTacToeGame {
        requireUser()
        require(boardSize == 3 || boardSize == 4) { "Unsupported board size." }
        val result = supabase.postgrest.rpc(
            "ttt_create_invite",
            buildJsonObject { put("p_board_size", boardSize) }
        ).decodeAs<JsonObject>()
        return parseGame(result)
    }

    suspend fun joinInvite(code: String): TicTacToeGame {
        requireUser()
        val result = supabase.postgrest.rpc(
            "ttt_join_invite",
            buildJsonObject { put("p_code", code.trim().uppercase()) }
        ).decodeAs<JsonObject>()
        return parseGame(result)
    }

    suspend fun cancelInvite(gameId: String) {
        requireUser()
        supabase.postgrest.rpc(
            "ttt_cancel_invite",
            buildJsonObject { put("p_game_id", gameId) }
        ).decodeAs<Boolean>()
    }

    suspend fun getGame(gameId: String): TicTacToeGame {
        requireUser()
        val result = supabase.postgrest.rpc(
            "ttt_get_game",
            buildJsonObject { put("p_game_id", gameId) }
        ).decodeAs<JsonObject>()
        return parseGame(result)
    }

    suspend fun forfeitGame(gameId: String): TicTacToeGame {
        requireUser()
        val result = supabase.postgrest.rpc(
            "ttt_forfeit_game",
            buildJsonObject { put("p_game_id", gameId) }
        ).decodeAs<JsonObject>()
        return parseGame(result)
    }

    suspend fun makeMove(gameId: String, position: Int): TicTacToeGame {
        requireUser()
        val result = supabase.postgrest.rpc(
            "ttt_make_move",
            buildJsonObject {
                put("p_game_id", gameId)
                put("p_position", position)
            }
        ).decodeAs<JsonObject>()
        return parseGame(result)
    }

    suspend fun observeGame(
        gameId: String,
        onGameChanged: suspend (TicTacToeGame) -> Unit
    ): Nothing = coroutineScope {
        requireUser()
        val channel = supabase.channel("ttt-game-$gameId")
        val updates = channel.postgresChangeFlow<PostgresAction.Update>(schema = "public") {
            table = "ttt_games"
            filter("id", FilterOperator.EQ, gameId)
        }
        val collector = launch {
            updates.collect { onGameChanged(getGame(gameId)) }
        }
        // Poll as a fallback to Realtime so the server can enforce the 45-second
        // turn deadline even when no database event is emitted.
        val timeoutPoller = launch {
            while (true) {
                delay(1_000)
                try {
                    onGameChanged(getGame(gameId))
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    // A transient network failure should not permanently stop timeout checks.
                }
            }
        }
        try {
            channel.subscribe(blockUntilSubscribed = true)
            onGameChanged(getGame(gameId))
            awaitCancellation()
        } finally {
            timeoutPoller.cancelAndJoin()
            collector.cancelAndJoin()
            channel.unsubscribe()
        }
    }

    private fun parseGame(json: JsonObject): TicTacToeGame {
        val boardJson: JsonArray = json["board"]?.jsonArray
            ?: error("The game response did not contain a board.")
        val board = boardJson.map { value: JsonElement ->
            if (value == JsonNull) null else value.jsonPrimitive.contentOrNull
        }
        val boardSize = json["board_size"]?.jsonPrimitive?.contentOrNull?.toIntOrNull() ?: 3
        require(boardSize in 3..4 && boardSize * boardSize == board.size) {
            "The server returned an invalid game board."
        }
        return TicTacToeGame(
            id = json.requiredString("id"),
            inviteCode = json.optionalString("invite_code"),
            status = json.requiredString("status"),
            playerX = json.requiredString("player_x"),
            playerO = json.optionalString("player_o"),
            currentTurn = json.optionalString("current_turn"),
            board = board,
            winnerId = json.optionalString("winner_id"),
            expiresAt = json.requiredString("expires_at"),
            boardSize = boardSize,
            turnStartedAt = json.optionalString("turn_started_at")
        )
    }

    private fun JsonObject.requiredString(key: String): String =
        optionalString(key) ?: error("The game response is missing '$key'.")

    private fun JsonObject.optionalString(key: String): String? {
        val value = this[key] ?: return null
        if (value == JsonNull) return null
        return value.jsonPrimitive.contentOrNull
    }

    private fun JsonObject.intValue(key: String): Int =
        this[key]?.jsonPrimitive?.contentOrNull?.toIntOrNull() ?: 0
}
