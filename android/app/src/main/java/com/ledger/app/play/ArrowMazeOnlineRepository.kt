
package com.ledger.app.play.arrowmaze

import com.ledger.app.cloudgroup.CloudOnlineSession
import com.ledger.app.cloudgroup.CloudSupabaseClient
import io.github.jan.supabase.SupabaseClient
import io.github.jan.supabase.auth.auth
import io.github.jan.supabase.postgrest.postgrest
import io.github.jan.supabase.postgrest.rpc
import io.github.jan.supabase.realtime.PostgresAction
import io.github.jan.supabase.realtime.channel
import io.github.jan.supabase.realtime.postgresChangeFlow
import io.github.jan.supabase.postgrest.query.filter.FilterOperator
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import kotlinx.serialization.json.*

data class ArrowMazeOnlineMatch(
    val id: String,
    val inviteCode: String?,
    val status: String,
    val matchType: String,
    val playerOneId: String,
    val playerTwoId: String?,
    val myPlayerId: String,
    val arrows: List<MazeArrow>,
    val playerOneScore: Int,
    val playerTwoScore: Int,
    val playerOneCleared: Int,
    val playerTwoCleared: Int,
    val playerOneBlocked: Int,
    val playerTwoBlocked: Int,
    val winnerId: String?
) {
    val isPlayerOne get() = myPlayerId == playerOneId
    val myScore get() = if (isPlayerOne) playerOneScore else playerTwoScore
    val opponentScore get() = if (isPlayerOne) playerTwoScore else playerOneScore
    val myCleared get() = if (isPlayerOne) playerOneCleared else playerTwoCleared
    val opponentCleared get() = if (isPlayerOne) playerTwoCleared else playerOneCleared
    val myBlocked get() = if (isPlayerOne) playerOneBlocked else playerTwoBlocked
    val opponentBlocked get() = if (isPlayerOne) playerTwoBlocked else playerOneBlocked
}

data class ArrowMazeLeaderboardEntry(
    val rank: Int,
    val userId: String,
    val displayName: String,
    val score: Int,
    val wins: Int,
    val losses: Int,
    val draws: Int,
    val matches: Int
)

class ArrowMazeOnlineRepository(
    private val supabase: SupabaseClient = CloudSupabaseClient.client
) {
    fun currentUserId(): String? = supabase.auth.currentUserOrNull()?.id

    private suspend fun requireUser() {
        CloudOnlineSession.awaitInitialized()
        check(currentUserId() != null) { "Connect your Ledger Online account to play." }
    }

    suspend fun getLeaderboard(): List<ArrowMazeLeaderboardEntry> {
        requireUser()
        val result = supabase.postgrest.rpc("arrow_maze_get_leaderboard", buildJsonObject {}).decodeAs<JsonArray>()
        return result.map { item ->
            val row = item.jsonObject
            fun value(key: String) = row[key]?.jsonPrimitive?.contentOrNull
            ArrowMazeLeaderboardEntry(
                rank = value("rank")?.toIntOrNull() ?: 0,
                userId = value("user_id") ?: "",
                displayName = value("display_name")?.takeIf { it.isNotBlank() } ?: "Unknown",
                score = value("score")?.toIntOrNull() ?: 0,
                wins = value("wins")?.toIntOrNull() ?: 0,
                losses = value("losses")?.toIntOrNull() ?: 0,
                draws = value("draws")?.toIntOrNull() ?: 0,
                matches = value("matches")?.toIntOrNull() ?: 0
            )
        }
    }

    suspend fun findRandomMatch(): ArrowMazeOnlineMatch {
        requireUser()
        return parse(supabase.postgrest.rpc("arrow_maze_random_match", buildJsonObject {}).decodeAs())
    }

    suspend fun cancelRandomSearch(id: String) {
        requireUser()
        supabase.postgrest.rpc(
            "arrow_maze_cancel_random_search",
            buildJsonObject { put("p_match_id", id) }
        )
    }

    suspend fun leaveMatch(id: String) {
        requireUser()
        supabase.postgrest.rpc(
            "arrow_maze_leave_match",
            buildJsonObject { put("p_match_id", id) }
        )
    }

    suspend fun createRoom(): ArrowMazeOnlineMatch {
        requireUser()
        return parse(supabase.postgrest.rpc("arrow_maze_create_room", buildJsonObject {}).decodeAs())
    }

    suspend fun joinRoom(code: String): ArrowMazeOnlineMatch {
        requireUser()
        require(code.trim().length == 6) { "Enter the 6-character room code." }
        return parse(supabase.postgrest.rpc(
            "arrow_maze_join_room",
            buildJsonObject { put("p_code", code.trim().uppercase()) }
        ).decodeAs())
    }

    suspend fun getMatch(id: String): ArrowMazeOnlineMatch {
        requireUser()
        return parse(supabase.postgrest.rpc(
            "arrow_maze_get_match", buildJsonObject { put("p_match_id", id) }
        ).decodeAs())
    }

    suspend fun makeMove(id: String, arrowId: Int): ArrowMazeOnlineMatch {
        requireUser()
        return parse(supabase.postgrest.rpc(
            "arrow_maze_make_move",
            buildJsonObject { put("p_match_id", id); put("p_arrow_id", arrowId) }
        ).decodeAs())
    }

    suspend fun observeMatch(id: String, onChanged: suspend (ArrowMazeOnlineMatch) -> Unit): Nothing =
        coroutineScope {
            requireUser()
            val poller = launch {
                while (true) {
                    delay(2_000)
                    try { onChanged(getMatch(id)) }
                    catch (e: CancellationException) { throw e }
                    catch (_: Exception) { }
                }
            }
            var retry = 2_000L
            var attempt = 0
            try {
                while (true) {
                    attempt++
                    val channel = supabase.channel("arrow-maze-$id-$attempt")
                    val updates = channel.postgresChangeFlow<PostgresAction.Update>(schema = "public") {
                        table = "arrow_maze_matches"
                        filter("id", FilterOperator.EQ, id)
                    }
                    val collector = launch {
                        try {
                            updates.collect {
                                try { onChanged(getMatch(id)) }
                                catch (e: CancellationException) { throw e }
                                catch (_: Exception) { }
                            }
                        } catch (e: CancellationException) { throw e }
                        catch (_: Exception) { }
                    }
                    try {
                        channel.subscribe(blockUntilSubscribed = true)
                        retry = 2_000L
                        collector.join()
                    } catch (e: CancellationException) { throw e }
                    catch (_: Exception) { }
                    finally {
                        collector.cancelAndJoin()
                        try { channel.unsubscribe() } catch (e: CancellationException) { throw e } catch (_: Exception) { }
                    }
                    delay(retry)
                    retry = (retry * 2).coerceAtMost(30_000L)
                }
            } finally { poller.cancelAndJoin() }
            awaitCancellation()
        }

    private fun parse(json: JsonObject): ArrowMazeOnlineMatch {
        fun str(k: String) = json[k]?.jsonPrimitive?.contentOrNull
        fun int(k: String) = str(k)?.toIntOrNull() ?: 0
        val arrows = json["board"]?.jsonArray?.map { item ->
            val o = item.jsonObject
            MazeArrow(
                id = o["id"]!!.jsonPrimitive.int,
                row = o["row"]!!.jsonPrimitive.int,
                column = o["column"]!!.jsonPrimitive.int,
                direction = ArrowDirection.valueOf(o["direction"]!!.jsonPrimitive.content)
            )
        }.orEmpty()
        return ArrowMazeOnlineMatch(
            id = str("id") ?: error("Missing match id"),
            inviteCode = str("invite_code"),
            status = str("status") ?: error("Missing match status"),
            matchType = str("match_type") ?: "private",
            playerOneId = str("player_one_id") ?: error("Missing player one"),
            playerTwoId = str("player_two_id"),
            myPlayerId = str("my_player_id") ?: error("Missing authenticated player"),
            arrows = arrows,
            playerOneScore = int("player_one_score"),
            playerTwoScore = int("player_two_score"),
            playerOneCleared = int("player_one_cleared"),
            playerTwoCleared = int("player_two_cleared"),
            playerOneBlocked = int("player_one_blocked"),
            playerTwoBlocked = int("player_two_blocked"),
            winnerId = str("winner_id")
        )
    }
}
