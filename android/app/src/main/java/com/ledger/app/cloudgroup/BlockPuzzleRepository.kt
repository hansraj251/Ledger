package com.ledger.app.cloudgroup

import io.github.jan.supabase.SupabaseClient
import io.github.jan.supabase.auth.auth
import io.github.jan.supabase.postgrest.postgrest
import io.github.jan.supabase.postgrest.rpc
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

 data class BlockPuzzleLeaderboardEntry(
    val rank: Int,
    val userId: String,
    val displayName: String,
    val bestScore: Int,
    val gamesPlayed: Int
)

data class BlockPuzzleSubmission(
    val bestScore: Int,
    val gamesPlayed: Int,
    val isNewBest: Boolean
)

class BlockPuzzleRepository(
    private val supabase: SupabaseClient = CloudSupabaseClient.client
) {
    suspend fun loadCurrentUserId(): String? {
        if (supabase.auth.currentUserOrNull() == null) {
            supabase.auth.loadFromStorage()
        }
        return supabase.auth.currentUserOrNull()?.id
    }

    private suspend fun requireUser() {
        check(loadCurrentUserId() != null) {
            "Connect your Ledger Online account to join the Block Puzzle leaderboard."
        }
    }

    suspend fun getLeaderboard(): List<BlockPuzzleLeaderboardEntry> {
        requireUser()
        val result = supabase.postgrest.rpc(
            "block_puzzle_get_leaderboard",
            buildJsonObject {}
        ).decodeAs<JsonArray>()

        return result.map { item ->
            val row = item.jsonObject
            BlockPuzzleLeaderboardEntry(
                rank = row.intValue("rank"),
                userId = row.requiredString("user_id"),
                displayName = row.requiredString("display_name"),
                bestScore = row.intValue("best_score"),
                gamesPlayed = row.intValue("games_played")
            )
        }
    }

    suspend fun submitScore(gameId: String, score: Int): BlockPuzzleSubmission {
        requireUser()
        require(score in 1..1_000_000) { "Invalid Block Puzzle score." }
        val result = supabase.postgrest.rpc(
            "block_puzzle_submit_score",
            buildJsonObject {
                put("p_game_id", gameId)
                put("p_score", score)
            }
        ).decodeAs<JsonObject>()
        return BlockPuzzleSubmission(
            bestScore = result.intValue("best_score"),
            gamesPlayed = result.intValue("games_played"),
            isNewBest = result.booleanValue("is_new_best")
        )
    }

    private fun JsonObject.requiredString(key: String): String =
        optionalString(key) ?: error("The Block Puzzle response is missing '$key'.")

    private fun JsonObject.optionalString(key: String): String? {
        val value = this[key] ?: return null
        if (value == JsonNull) return null
        return value.jsonPrimitive.contentOrNull
    }

    private fun JsonObject.intValue(key: String): Int =
        this[key]?.jsonPrimitive?.contentOrNull?.toIntOrNull() ?: 0

    private fun JsonObject.booleanValue(key: String): Boolean =
        this[key]?.jsonPrimitive?.contentOrNull?.toBooleanStrictOrNull() ?: false
}
