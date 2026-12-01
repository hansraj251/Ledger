# Offline Party UI audit reference

Audited source files supplied by the user:
- `ui/PartyLedgerScreen.kt`
- `ui/LedgerTheme.kt`
- `data/InterestCalculator.kt`

## Theme tokens
- Primary: `#3157D5`
- Primary container: `#E7ECFF`
- Tertiary: `#00866A`
- Background: `#F7F8FC`
- Surface: white in light theme
- On-surface-variant: `#606573`
- Outline: `#D7DAE2`
- Outline variant: `#E5E7ED`
- Error: `#D33B45`

## Party ledger patterns
- Balance hero uses a 26dp rounded card, 22dp padding and slight elevation.
- Positive balance / receivable uses Material error red.
- Negative balance / payable uses Material tertiary green.
- Zero / settled uses primary blue.
- Transaction cards use 19dp corners and 16dp padding.
- Credit/You Gave: error accent and red border `#E57373`.
- Debit/You Got: tertiary accent and green border `#43A047`.
- Fully settled transactions use yellow border `#FFC107`.
- EMI card background `#EFF6FF`; not reused because Online Party excludes EMI.

## Interest Account patterns
- Interest Account is a distinct screen, not an inline section in the party ledger.
- Separate top bar with back navigation and party name.
- Summary metric cards, a separate Add Interest Record form, then interest history cards.
- Interest You Got uses green styling; Interest You Gave uses red styling.
- The Online Party adaptation deliberately preserves separate receivable and payable interest positions rather than copying Offline Party's netted interest calculation, because Online Party's approved backend contract keeps these sides separate.
