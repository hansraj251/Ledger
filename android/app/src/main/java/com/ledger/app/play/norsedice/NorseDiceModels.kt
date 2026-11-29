package com.ledger.app.play.norsedice

/**
 * Original Norse Dice Arena symbols. Each face has equal probability in the
 * Phase 1 ruleset; visual artwork is intentionally kept outside the engine.
 */
enum class NorseDiceSymbol {
    BLADE,
    ARROW,
    GUARD,
    WARD,
    RAIDER,
    RUNE
}

enum class NorseDiceAbility(val tokenCost: Int) {
    NONE(0),
    STONEWALL(3),
    STORM_VOLLEY(4),
    RAVENS_BARGAIN(3),
    HEARTH_RENEWAL(4)
}

enum class NorseDicePlayer {
    PLAYER_ONE,
    PLAYER_TWO
}

enum class NorseDiceOutcome {
    ONGOING,
    PLAYER_ONE_WON,
    PLAYER_TWO_WON,
    DRAW
}

data class NorseDicePlayerState(
    val health: Int = NorseDiceRules.STARTING_HEALTH,
    val favor: Int = NorseDiceRules.STARTING_FAVOR
)

data class NorseDiceMatchState(
    val playerOne: NorseDicePlayerState = NorseDicePlayerState(),
    val playerTwo: NorseDicePlayerState = NorseDicePlayerState(),
    val roundNumber: Int = 1
)

data class NorseDiceSelection(
    val dice: List<NorseDiceSymbol>,
    val lockedIndices: Set<Int> = emptySet(),
    val rerollsUsed: Int = 0
)

data class NorseDicePlayerBreakdown(
    val runeFavorEarned: Int,
    val raiderFavorStolen: Int,
    val favorAfterPassive: Int,
    val abilityFavorSpent: Int,
    val ravenFavorStolen: Int,
    val finalFavor: Int,
    val bladeAttacks: Int,
    val arrowAttacks: Int,
    val bladeAttacksBlocked: Int,
    val arrowAttacksBlocked: Int,
    val healingApplied: Int,
    val damageReceived: Int,
    val finalHealth: Int
)

data class NorseDiceRoundResolution(
    val nextState: NorseDiceMatchState,
    val outcome: NorseDiceOutcome,
    val playerOne: NorseDicePlayerBreakdown,
    val playerTwo: NorseDicePlayerBreakdown
)
