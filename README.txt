Arrow Maze – Full Leaderboard + Balanced Random Board

Included:
1. ArrowMazeOnlineScreen.kt – replaces the leaderboard dialog with a full-screen,
   scrollable all-player leaderboard page.
2. ArrowMazeOnlineRepository.kt – unchanged current repository, included so both
   Kotlin files remain a matched pair.
3. 20261209003000_arrow_maze_full_leaderboard_balanced_board.sql – returns all
   ranked players and changes multiplayer board generation to a balanced,
   neighbour-aware random direction assignment (18/18/17/17).

Apply from the Ledger project root:
  unzip -o ~/Downloads/ArrowMaze_Full_Leaderboard_Balanced_Board.zip
Then apply the new SQL migration to the linked Supabase project (only this new
migration; do not rerun earlier migrations).
Build:
  cd android
  ./gradlew assembleDebug

This migration changes the shared arrow_maze_make_board() function used by new
multiplayer boards. Existing matches/boards are not rewritten.
