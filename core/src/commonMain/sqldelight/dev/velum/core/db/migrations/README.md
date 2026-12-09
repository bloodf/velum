# VelumDatabase migrations

Current schema version: **7** (`Velum.sq` + `1.sqm` 1→2 + `2.sqm` 2→3 + `3.sqm` 3→4 + `4.sqm` 4→5 + `5.sqm` 5→6 + `6.sqm` 6→7; see generated `VelumDatabase.Schema.version`).

Verification snapshots:
- `src/commonMain/sqldelight/databases/1.db` (pre-`featured` schema) so `verifyMigrations` can apply `1.sqm`.
- `src/commonMain/sqldelight/databases/2.db` (with `featured`, before tags/lang/preferred model columns) so `verifyMigrations` can apply `2.sqm`.
- `src/commonMain/sqldelight/databases/3.db` (tags/lang/preferred model, before `summary_version`) so `verifyMigrations` can apply `3.sqm`.
- `src/commonMain/sqldelight/databases/4.db` (with `summary_version`, before the device-session unique index) so `verifyMigrations` can apply `4.sqm`.
- `src/commonMain/sqldelight/databases/5.db` (with the device-session unique index, before `recording.processing_warning`) so `verifyMigrations` can apply `5.sqm`.
- `src/commonMain/sqldelight/databases/6.db` (with `recording.processing_warning`, before `speaker_recording_id` / `summary_version_recording_id` indexes) so `verifyMigrations` can apply `6.sqm`.

## Next schema change

1. Add `7.sqm` in this directory with the ALTER/CREATE statements that migrate version 7 → 8.
2. Update `Velum.sq` to the new shape.
3. Drop a `databases/6.db` snapshot of the version-6 schema (or regenerate via SQLDelight) before enabling verification for that step.
4. Keep `verifyMigrations.set(true)` in `core/build.gradle.kts`.
5. Ship only forward migrations — do not rewrite prior `.sqm` files after release.

Empty / no-op migrations are fine for tooling dry-runs; never drop user data without a backup path.
