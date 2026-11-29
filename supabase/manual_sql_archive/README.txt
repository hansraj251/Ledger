ALIGN LEDGER — MANUAL SQL SOURCE ARCHIVE

Purpose:
Preserve SQL source files found in Downloads that are not in the current
supabase/migrations directory.

IMPORTANT:
- These files are archived for source preservation and project completeness.
- DO NOT execute this archive as a batch.
- DO NOT move these files into supabase/migrations yet.
- The production database already contains several matching functions,
  triggers, policies, and tables. The migration history is not reconciled.
- Supabase CLI may treat timestamped files added to supabase/migrations as
  pending if migration tracking is absent or incomplete.
- Keep the original ordered filenames; do not rename or edit them.

Contents (15 SQL files):
1. align_ledger_online_groups_schema_v2.sql — foundational cloud groups schema
2. 20261128130000_attendance_push_notifications.sql
3. 20261128140000_attendance_and_group_rejection_notifications.sql
4. 20261128150000_group_expense_approval_and_cancellation_notifications.sql
5. 20261128160000_owner_attendance_push_notifications.sql
6. 20261129130000_ttt_forfeit_game.sql
7. 20261129140000_ttt_v2_modes_leaderboard.sql
8. 20261129150000_ttt_unique_player_names.sql
9. 20261129160000_ttt_auto_fill_last_cell.sql
10. 20261129170000_ttt_45_second_turn_timeout.sql
11. 20261129180000_ttt_4x4_random_blocked_cell.sql
12. 20261129190000_ttt_4x4_two_random_blocked_cells.sql
13. Ledger_TTT_4x4_Position_Constraint_Fix.sql
14. 20261129235900_block_puzzle_live_score_update.sql
15. settlement-self-access-fix.sql

Audit notes:
- The production block_puzzle_submit_score definition supplied in the
  verification output matches the live-score-update SQL.
- Production ttt_make_move includes auto-fill and timeout processing.
- Production ttt_assign_random_blocked_cell selects two blocked cells.
- Production ttt_set_display_name contains case-insensitive uniqueness logic.
- Production attendance owner RPC definitions include notification_outbox writes.
- The supplied query output did not include the requested Tic Tac Toe
  table-column and constraint result sets. The position constraint fix
  is therefore retained as source, but its exact deployed constraint
  state was not confirmed from that output.
- This archive is not proof that every SQL statement in every file was
  applied in production.
