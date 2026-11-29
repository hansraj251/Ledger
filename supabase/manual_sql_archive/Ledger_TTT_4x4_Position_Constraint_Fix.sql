-- Align Ledger Tic Tac Toe V2 hotfix
-- Fix: allow move positions 0..15 for 4x4 boards.
-- Existing 3x3 game logic still validates positions 0..8 in ttt_make_move.

begin;

alter table public.ttt_game_moves
    drop constraint if exists ttt_game_moves_position_check;

alter table public.ttt_game_moves
    add constraint ttt_game_moves_position_check
    check (position between 0 and 15);

commit;
