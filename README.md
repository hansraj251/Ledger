# GPS Auto-Approval Cutoff Patch

## Behaviour
- GPS Auto Approved has an owner-editable `Auto-approve until` time.
- Default cutoff is 10:00 AM.
- The cutoff is evaluated using the workplace's configured timezone, not the staff phone timezone.
- At or before the cutoff, the existing GPS/geofence and accuracy checks can auto-mark Present.
- After the cutoff, even a valid in-radius GPS attempt becomes an Owner Approval request.
- Outside-radius, poor-accuracy, unavailable-GPS, permission-denied and mock-location cases continue to require Owner Approval.
- The cutoff is enforced in the Supabase RPC, not only in the Android UI.

## Apply
1. Copy the two Android files to the matching paths in the Android project.
2. Copy `20261129090000_gps_auto_approval_cutoff.sql` into the project's `supabase/migrations/` folder.
3. Apply/push the Supabase migration before installing the updated Android app. Use the same Supabase migration workflow already used for this project.
4. Build and test the Android app:

```bash
cd ~/Desktop/Ledger/android
./gradlew assembleDebug
./gradlew installDebug
```

## Notes
- The migration adds `gps_auto_approval_until` with a 10:00:00 default. Existing workplaces, if any, receive the same default; the user confirmed there are currently no existing users.
- Owner changes are persisted through the authenticated `set_owner_gps_auto_approval_until` RPC.
- No Room schema, staff attendance request schema, or local attendance data is changed.
- The SQL function is based on the latest supplied `20261127233000_fix_gps_attendance_ambiguous_column.sql` implementation and preserves its existing GPS validation and approval workflow.
