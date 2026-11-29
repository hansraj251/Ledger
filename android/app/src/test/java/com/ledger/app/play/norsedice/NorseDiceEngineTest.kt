package com.ledger.app.play.norsedice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class NorseDiceEngineTest {

    private class SequenceRoller(
        private val faces: Iterator<NorseDiceSymbol>
    ) : NorseDiceRoller {
        override fun rollFace(): NorseDiceSymbol =
            if (faces.hasNext()) faces.next() else NorseDiceSymbol.RUNE
    }

    @Test
    fun rollDiceAlwaysReturnsFiveFaces() {
        val dice = NorseDiceEngine.rollDice(
            SequenceRoller(listOf(
                NorseDiceSymbol.BLADE,
                NorseDiceSymbol.ARROW,
                NorseDiceSymbol.GUARD,
                NorseDiceSymbol.WARD,
                NorseDiceSymbol.RUNE
            ).iterator())
        )
        assertEquals(5, dice.size)
    }

    @Test
    fun rerollKeepsLockedDiceAndChangesOnlyUnlockedDice() {
        val initial = NorseDiceSelection(
            dice = listOf(
                NorseDiceSymbol.BLADE,
                NorseDiceSymbol.ARROW,
                NorseDiceSymbol.GUARD,
                NorseDiceSymbol.WARD,
                NorseDiceSymbol.RAIDER
            )
        )
        val updated = NorseDiceEngine.rerollUnlocked(
            selection = initial,
            newlyLockedIndices = setOf(0, 2),
            roller = SequenceRoller(listOf(
                NorseDiceSymbol.RUNE,
                NorseDiceSymbol.RUNE,
                NorseDiceSymbol.RUNE
            ).iterator())
        )

        assertEquals(NorseDiceSymbol.BLADE, updated.dice[0])
        assertEquals(NorseDiceSymbol.GUARD, updated.dice[2])
        assertEquals(
            listOf(NorseDiceSymbol.RUNE, NorseDiceSymbol.RUNE, NorseDiceSymbol.RUNE),
            listOf(updated.dice[1], updated.dice[3], updated.dice[4])
        )
        assertEquals(setOf(0, 2), updated.lockedIndices)
        assertEquals(1, updated.rerollsUsed)
    }

    @Test
    fun rerollCannotExceedTwo() {
        val selection = NorseDiceSelection(
            dice = List(5) { NorseDiceSymbol.BLADE },
            rerollsUsed = 2
        )
        assertThrows(IllegalArgumentException::class.java) {
            NorseDiceEngine.rerollUnlocked(selection, emptySet())
        }
    }

    @Test
    fun runeEarnsFavorAndFavorIsCappedAtEight() {
        val state = NorseDiceMatchState(
            playerOne = NorseDicePlayerState(18, 7),
            playerTwo = NorseDicePlayerState(18, 0)
        )
        val p1 = listOf(
            NorseDiceSymbol.RUNE, NorseDiceSymbol.RUNE,
            NorseDiceSymbol.RUNE, NorseDiceSymbol.BLADE,
            NorseDiceSymbol.GUARD
        )
        val p2 = List(5) { NorseDiceSymbol.GUARD }

        val result = NorseDiceEngine.resolveRound(state, p1, p2)

        assertEquals(8, result.nextState.playerOne.favor)
        assertEquals(3, result.playerOne.runeFavorEarned)
    }

    @Test
    fun matchingDefensesBlockOnlyTheirAttackType() {
        val state = NorseDiceMatchState()
        val p1 = listOf(
            NorseDiceSymbol.GUARD, NorseDiceSymbol.WARD,
            NorseDiceSymbol.BLADE, NorseDiceSymbol.RUNE,
            NorseDiceSymbol.RUNE
        )
        val p2 = listOf(
            NorseDiceSymbol.BLADE, NorseDiceSymbol.ARROW,
            NorseDiceSymbol.BLADE, NorseDiceSymbol.ARROW,
            NorseDiceSymbol.GUARD
        )

        val result = NorseDiceEngine.resolveRound(state, p1, p2)

        assertEquals(2, result.playerOne.damageReceived)
        assertEquals(1, result.playerOne.bladeAttacksBlocked)
        assertEquals(1, result.playerOne.arrowAttacksBlocked)
        assertEquals(16, result.nextState.playerOne.health)
    }

    @Test
    fun bothPlayersDamageIsAppliedSimultaneously() {
        val state = NorseDiceMatchState(
            playerOne = NorseDicePlayerState(1, 0),
            playerTwo = NorseDicePlayerState(1, 0)
        )
        val attacks = List(5) { NorseDiceSymbol.BLADE }

        val result = NorseDiceEngine.resolveRound(state, attacks, attacks)

        assertEquals(0, result.nextState.playerOne.health)
        assertEquals(0, result.nextState.playerTwo.health)
        assertEquals(NorseDiceOutcome.DRAW, result.outcome)
    }

    @Test
    fun abilityRequiresEnoughFavorAfterPassiveIncome() {
        val state = NorseDiceMatchState()
        val dice = List(5) { NorseDiceSymbol.GUARD }

        assertThrows(IllegalArgumentException::class.java) {
            NorseDiceEngine.resolveRound(
                state, dice, dice,
                playerOneAbility = NorseDiceAbility.STONEWALL
            )
        }
    }

    @Test
    fun stonewallAddsTwoMeleeBlocks() {
        val state = NorseDiceMatchState(
            playerOne = NorseDicePlayerState(18, 3)
        )
        val p1 = listOf(
            NorseDiceSymbol.GUARD, NorseDiceSymbol.RUNE,
            NorseDiceSymbol.RUNE, NorseDiceSymbol.RUNE,
            NorseDiceSymbol.RUNE
        )
        val p2 = listOf(
            NorseDiceSymbol.BLADE, NorseDiceSymbol.BLADE,
            NorseDiceSymbol.BLADE, NorseDiceSymbol.BLADE,
            NorseDiceSymbol.BLADE
        )

        val result = NorseDiceEngine.resolveRound(
            state, p1, p2,
            playerOneAbility = NorseDiceAbility.STONEWALL
        )

        assertEquals(3, result.playerOne.bladeAttacksBlocked)
        assertEquals(2, result.playerOne.damageReceived)
    }

    @Test
    fun ravenStealsAreCalculatedFromSameSnapshot() {
        val state = NorseDiceMatchState(
            playerOne = NorseDicePlayerState(18, 5),
            playerTwo = NorseDicePlayerState(18, 5)
        )
        val dice = List(5) { NorseDiceSymbol.GUARD }

        val result = NorseDiceEngine.resolveRound(
            state, dice, dice,
            playerOneAbility = NorseDiceAbility.RAVENS_BARGAIN,
            playerTwoAbility = NorseDiceAbility.RAVENS_BARGAIN
        )

        // Each pays 3, then each steals 2 from the same 2-token snapshot.
        assertEquals(2, result.nextState.playerOne.favor)
        assertEquals(2, result.nextState.playerTwo.favor)
    }

    @Test
    fun hearthRenewalHealsButNeverAboveMaximumHealth() {
        val state = NorseDiceMatchState(
            playerOne = NorseDicePlayerState(17, 4)
        )
        val p1 = List(5) { NorseDiceSymbol.GUARD }
        val p2 = List(5) { NorseDiceSymbol.GUARD }

        val result = NorseDiceEngine.resolveRound(
            state, p1, p2,
            playerOneAbility = NorseDiceAbility.HEARTH_RENEWAL
        )

        assertEquals(1, result.playerOne.healingApplied)
        assertEquals(18, result.nextState.playerOne.health)
    }
}
