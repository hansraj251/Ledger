package com.ledger.app.play.norsedice

object NorseDiceRules {
    const val DICE_PER_PLAYER = 5
    const val MAX_REROLLS = 2
    const val STARTING_HEALTH = 18
    const val MAX_HEALTH = 18
    const val STARTING_FAVOR = 0
    const val MAX_FAVOR = 8

    const val STONEWALL_EXTRA_BLADE_BLOCKS = 2
    const val STORM_VOLLEY_EXTRA_ARROW_ATTACKS = 2
    const val RAVENS_BARGAIN_STEAL = 2
    const val HEARTH_RENEWAL_HEAL = 2

    val ALL_SYMBOLS: List<NorseDiceSymbol> = NorseDiceSymbol.entries
}
