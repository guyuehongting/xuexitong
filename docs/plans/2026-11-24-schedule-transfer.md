# Android Schedule Transfer Implementation Plan

**Goal:** Read local authorized timetable exports, review normalized records, and save a two-sheet workbook in the existing Android schedule tab.

**Architecture:** Preserve the built-in JSON. Read the school XLS layout or existing JSON format into a shared review model, keep rejected source rows, then generate XLSX from the same model used for preview. Use Android's system file picker; no unverified online connector or scheduler.

**Tech Stack:** Kotlin, Compose Material 3, Kotlin serialization, Android Storage Access Framework, ZIP and SpreadsheetML.

1. Add the school XLS adapter based on `tools/xls-read.js`, normalized records and conflict review, and two-sheet XLSX writer in `app/app/src/main/java/com/example/homeworkreminder/schedule/`. Use synthetic records and workbooks in `ScheduleTransferTest.kt`.
2. Extend `ScheduleRepository.kt` with Android document I/O and private per-file storage (identical bytes are deduplicated; separate exports remain selectable by term). Update `ui/ScheduleScreen.kt` and connect existing login status from `MainActivity.kt`; retain the weekly grid and make overlapping courses visible.
3. Run `cd app && ./gradlew :app:testDebugUnitTest --offline` and separately `:app:assembleDebug`. Exercise the UI where authorized and report gaps. This workspace has no Git metadata, so no worktree or commits are created.
