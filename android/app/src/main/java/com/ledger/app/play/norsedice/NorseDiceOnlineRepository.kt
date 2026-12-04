package com.ledger.app.play.norsedice

import io.github.jan.supabase.SupabaseClient
import io.github.jan.supabase.auth.auth
import io.github.jan.supabase.postgrest.postgrest
import io.github.jan.supabase.postgrest.rpc
import io.github.jan.supabase.postgrest.query.filter.FilterOperator
import io.github.jan.supabase.realtime.PostgresAction
import io.github.jan.supabase.realtime.channel
import io.github.jan.supabase.realtime.postgresChangeFlow
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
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

data class NorseDiceOnlineMatch(
    val id: String,
    val inviteCode: String?,
    val matchType: String,
    val status: String,
    val playerOneId: String,
    val playerTwoId: String?,
    val myPlayerId: String,
    val currentRound: Int,
    val playerOneHealth: Int,
    val playerTwoHealth: Int,
    val playerOneFavor: Int,
    val playerTwoFavor: Int,
    val winnerId: String?,
    val myDice: List<NorseDiceSymbol>?,
    val myLockedIndices: Set<Int>,
    val myRerollsUsed: Int,
    val myFinalized: Boolean,
    val mySubmissionError: String?,
    val opponentFinalized: Boolean,
    val opponentDice: List<NorseDiceSymbol>?,
    val myAbility: NorseDiceAbility?,
    val opponentAbility: NorseDiceAbility?,
    val myContinue: Boolean,
    val opponentContinue: Boolean,
    val roundDeadlineAt: String?,
    val continueDeadlineAt: String?,
    val lastResolution: JsonObject?
) {
    val isPlayerOne: Boolean get() = myPlayerId == playerOneId
    val myHealth: Int get() = if (isPlayerOne) playerOneHealth else playerTwoHealth
    val opponentHealth: Int get() = if (isPlayerOne) playerTwoHealth else playerOneHealth
    val myFavor: Int get() = if (isPlayerOne) playerOneFavor else playerTwoFavor
    val opponentFavor: Int get() = if (isPlayerOne) playerTwoFavor else playerOneFavor
}

class NorseDiceOnlineRepository(
    private val supabase: SupabaseClient = com.ledger.app.cloudgroup.CloudSupabaseClient.client
) {
    fun currentUserId(): String? = supabase.auth.currentUserOrNull()?.id

    private suspend fun requireUser() {
        com.ledger.app.cloudgroup.CloudOnlineSession.awaitInitialized()
        check(currentUserId() != null) {
            "Connect your Ledger Online account to play online."
        }
    }

    suspend fun createRoom(): NorseDiceOnlineMatch {
        requireUser()
        val json = supabase.postgrest.rpc(
            "norse_dice_create_room",
            buildJsonObject {}
        ).decodeAs<JsonObject>()
        return parseMatch(json)
    }

    suspend fun joinRandomMatch(): NorseDiceOnlineMatch {
        requireUser()
        val json = supabase.postgrest.rpc(
            "norse_dice_random_match",
            buildJsonObject {}
        ).decodeAs<JsonObject>()
        return parseMatch(json)
    }

    suspend fun joinRoom(code: String): NorseDiceOnlineMatch {
        requireUser()
        require(code.trim().length == 6) { "Enter the 6-character room code." }
        val json = supabase.postgrest.rpc(
            "norse_dice_join_room",
            buildJsonObject { put("p_code", code.trim().uppercase()) }
        ).decodeAs<JsonObject>()
        return parseMatch(json)
    }

    suspend fun getMatch(matchId: String): NorseDiceOnlineMatch {
        requireUser()
        val json = supabase.postgrest.rpc(
            "norse_dice_get_match",
            buildJsonObject { put("p_match_id", matchId) }
        ).decodeAs<JsonObject>()
        return parseMatch(json)
    }

    suspend fun getMyOpenMatch(): NorseDiceOnlineMatch? {
        requireUser()
        val response = supabase.postgrest.rpc(
            "norse_dice_get_my_open_match",
            buildJsonObject {}
        ).decodeAs<JsonObject>()
        val found = response["found"]?.jsonPrimitive?.contentOrNull
            ?.toBooleanStrictOrNull() ?: false
        if (!found) return null
        val matchJson = response["match"]
            ?.takeUnless { it == JsonNull }
            ?.jsonObject
            ?: return null
        return parseMatch(matchJson)
    }

    suspend fun reroll(matchId: String, newlyLockedIndices: Set<Int>): NorseDiceOnlineMatch {
        requireUser()
        val json = supabase.postgrest.rpc(
            "norse_dice_reroll",
            buildJsonObject {
                put("p_match_id", matchId)
                put("p_lock_indices", JsonArray(newlyLockedIndices.sorted().map {
                    kotlinx.serialization.json.JsonPrimitive(it)
                }))
            }
        ).decodeAs<JsonObject>()
        return parseMatch(json)
    }

    suspend fun continueRound(matchId: String): NorseDiceOnlineMatch {
        requireUser()
        val json = supabase.postgrest.rpc(
            "norse_dice_continue_round",
            buildJsonObject { put("p_match_id", matchId) }
        ).decodeAs<JsonObject>()
        return parseMatch(json)
    }

    suspend fun submitSelection(
        matchId: String,
        ability: NorseDiceAbility
    ): NorseDiceOnlineMatch {
        requireUser()
        val json = supabase.postgrest.rpc(
            "norse_dice_submit_selection",
            buildJsonObject {
                put("p_match_id", matchId)
                put("p_ability", ability.name)
            }
        ).decodeAs<JsonObject>()
        return parseMatch(json)
    }

    suspend fun cancelRoom(matchId: String) {
        requireUser()
        supabase.postgrest.rpc(
            "norse_dice_cancel_room",
            buildJsonObject { put("p_match_id", matchId) }
        ).decodeAs<Boolean>()
    }

    suspend fun forfeitMatch(matchId: String): NorseDiceOnlineMatch {
        requireUser()
        val json = supabase.postgrest.rpc(
            "norse_dice_forfeit_match",
            buildJsonObject { put("p_match_id", matchId) }
        ).decodeAs<JsonObject>()
        return parseMatch(json)
    }

    suspend fun observeMatch(
        matchId: String,
        onMatchChanged: suspend (NorseDiceOnlineMatch) -> Unit
    ): Nothing = coroutineScope {
        requireUser()

        // Polling is independent from Realtime, so transient channel failures never
        // stop the fallback refresh. Realtime is recreated with bounded backoff.
        val poller = launch {
            while (true) {
                delay(2_000)
                try {
                    onMatchChanged(getMatch(matchId))
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    // Keep polling through temporary network/RPC failures.
                }
            }
        }

        var retryDelayMs = 2_000L
        var attempt = 0
        try {
            while (true) {
                attempt += 1
                val channel = supabase.channel("norse-dice-$matchId-$attempt")
                val updates = channel.postgresChangeFlow<PostgresAction.Update>(schema = "public") {
                    table = "norse_dice_matches"
                    filter("id", FilterOperator.EQ, matchId)
                }
                val collector = launch {
                    try {
                        updates.collect {
                            try {
                                onMatchChanged(getMatch(matchId))
                            } catch (cancelled: CancellationException) {
                                throw cancelled
                            } catch (_: Exception) {
                                // Polling will refresh the snapshot on the next cycle.
                            }
                        }
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: Exception) {
                        // End this collector so the outer loop can recreate the channel.
                    }
                }

                try {
                    channel.subscribe(blockUntilSubscribed = true)
                    retryDelayMs = 2_000L
                    collector.join()
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    // Keep polling alive and retry the Realtime subscription.
                } finally {
                    collector.cancelAndJoin()
                    try {
                        channel.unsubscribe()
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: Exception) {
                        // Cleanup errors must not stop polling or subsequent retries.
                    }
                }

                delay(retryDelayMs)
                retryDelayMs = (retryDelayMs * 2).coerceAtMost(30_000L)
            }
        } finally {
            poller.cancelAndJoin()
        }
        awaitCancellation()
    }

    private fun parseMatch(json: JsonObject): NorseDiceOnlineMatch {
        fun optionalString(key: String): String? {
            val value = json[key] ?: return null
            if (value == JsonNull) return null
            return value.jsonPrimitive.contentOrNull
        }
        fun intValue(key: String): Int =
            optionalString(key)?.toIntOrNull() ?: 0
        fun boolValue(key: String): Boolean =
            optionalString(key)?.toBooleanStrictOrNull() ?: false
        fun diceValue(key: String): List<NorseDiceSymbol>? {
            val value = json[key] ?: return null
            if (value == JsonNull) return null
            return value.jsonArray.map { face ->
                NorseDiceSymbol.valueOf(face.jsonPrimitive.content)
            }
        }
        fun abilityValue(key: String): NorseDiceAbility? =
            optionalString(key)?.let { runCatching { NorseDiceAbility.valueOf(it) }.getOrNull() }

        val lockedJson: JsonArray = json["my_locked_indices"]?.jsonArray ?: JsonArray(emptyList())
        val last = json["last_resolution"]?.let {
            if (it == JsonNull) null else it.jsonObject
        }

        return NorseDiceOnlineMatch(
            id = optionalString("id") ?: error("Match response is missing id."),
            inviteCode = optionalString("invite_code"),
            matchType = optionalString("match_type") ?: "private",
            status = optionalString("status") ?: error("Match response is missing status."),
            playerOneId = optionalString("player_one_id") ?: error("Missing player one id."),
            playerTwoId = optionalString("player_two_id"),
            myPlayerId = optionalString("my_player_id") ?: error("Missing authenticated player id."),
            currentRound = intValue("current_round"),
            playerOneHealth = intValue("player_one_health"),
            playerTwoHealth = intValue("player_two_health"),
            playerOneFavor = intValue("player_one_favor"),
            playerTwoFavor = intValue("player_two_favor"),
            winnerId = optionalString("winner_id"),
            myDice = diceValue("my_dice"),
            myLockedIndices = lockedJson.map { it.jsonPrimitive.content.toInt() }.toSet(),
            myRerollsUsed = intValue("my_rerolls_used"),
            myFinalized = boolValue("my_finalized"),
            mySubmissionError = optionalString("my_submission_error"),
            opponentFinalized = boolValue("opponent_finalized"),
            opponentDice = diceValue("opponent_dice"),
            myAbility = abilityValue("my_ability"),
            opponentAbility = abilityValue("opponent_ability"),
            myContinue = boolValue("my_continue"),
            opponentContinue = boolValue("opponent_continue"),
            roundDeadlineAt = optionalString("round_deadline_at"),
            continueDeadlineAt = optionalString("continue_deadline_at"),
            lastResolution = last
        )
    }
}
