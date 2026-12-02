# In-app Deadline Reminder Implementation Plan

**Goal:** Add a once-per-homework foreground dialogue without changing notification defaults.

**Architecture:** Keep in-app settings and the delivery ledger in independent DataStore keys. Use the current notification offsets when following; preserve a separate draft when switching back to synchronized mode. Gate display at the activity boundary and claim a batch in a single transaction.

**Tech Stack:** Kotlin, Compose, Preferences DataStore, JUnit.

1. Implement settings and candidate selection in `reminder/InAppReminder.kt`, with transactional storage in `reminder/ReminderStore.kt`.
2. Extend `ui/ReminderSettingsDialog.kt` and `ui/ReminderControls.kt`; add `ui/InAppReminderDialogue.kt` and attach it in `MainActivity.kt`.
3. Test with fabricated accounts, deadlines, and legacy settings. Run Gradle build and targeted tests separately with an init script that explicitly excludes `TestXskbImport.kt` from the Kotlin source sets and checks compiler inputs. No device, restart, or commit.

## Visual reference

[Ren'Py GUI template, `screen say` and `screen bubble`](https://github.com/renpy/renpy/blob/master/gui/game/screens.rpy): named speaker, separate dialogue body, and a continue cue. The [official license](https://www.renpy.org/doc/html/license.html) identifies most of Ren'Py as MIT and describes LGPL components. This is a composition reference only; no code, assets, or dependencies are incorporated.
