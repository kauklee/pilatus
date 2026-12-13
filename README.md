# Pilatus (Android)

A password manager for Android, written in Kotlin with Jetpack Compose. Open it in Android Studio and press Run.

## Open and run

1. Install the current **Android Studio**.
2. **File > Open**, choose this project folder (the one containing `settings.gradle.kts`).
3. Wait for the Gradle sync to finish (the first sync downloads a few hundred MB).
   - If Studio says **Android SDK Platform 36 is missing**, click the install link it offers.
   - If Studio suggests **upgrading the Android Gradle Plugin**, you can choose "Remind me later". The project is set up for plugin 8.13 / Gradle 8.14.3 and builds as is.
4. Pick a phone or emulator at the top and press the green **Run** button.

Emulator: set up a fingerprint first. In the emulator, open **Settings > Security > Fingerprint** and enrol one. When the app asks for the fingerprint, use **... (Extended controls) > Fingerprint > Touch sensor**.

## Build the APK

**Build > Build Bundle(s) / APK(s) > Build APK(s)**. When it finishes, click **locate** in the popup. The file is:

```
app/build/outputs/apk/debug/app-debug.apk
```

Copy it to your phone and open it (Android will ask you to allow installing from that source). For a release-mode APK run `./gradlew assembleRelease` (Windows: `gradlew.bat assembleRelease`); it appears in `app/build/outputs/apk/release/`. Both are signed with a debug key, which is fine for your own phone. For the Play Store you need your own signing key.

## How it behaves

| Requirement | Where |
|---|---|
| Master key **and** fingerprint at start | `UnlockScreen` in `Screens.kt`, `VaultManager.checkMaster` then `Biometrics.prompt` |
| AES-256 encryption | `Crypto.kt`: AES-256-GCM. The key comes from the master key via PBKDF2-HMAC-SHA256 (600,000 iterations, random salt). A wrong key or altered file fails the GCM check. |
| Name, login name, password, key/value notes, paragraph notes | `Models.kt` (`Entry`), edited in `EntryScreen` |
| Export / import the encrypted file (Google Drive) | `Backup.kt`, `VaultManager.backupBytes` / `importBackup` |
| Import from CSV | `Csv.kt`, `VaultMerge.csv` |
| Categories in colours: Shopping, School, Mail, Finance | Created on first run (`VaultManager.DEFAULT_CATEGORIES`). Add your own with a colour picker. |
| Delete a category only when empty | `VaultManager.deleteCategory` |
| Categories and names alphabetical | `CategoriesScreen`, `NamesScreen` |
| Fingerprint again when opening a name | `NamesScreen` calls `MainActivity.requireAuth` |
| View / edit / save / delete a name | `EntryScreen` |
| Checkboxes: delete several names, or move them to another category | `NamesScreen`, `BulkEdit.kt`, `VaultManager.deleteEntries` / `moveEntries` |

Extras: the app locks when it leaves the screen; screenshots and the recent-apps preview are blocked; unsaved edits ask before being discarded.

## Selecting several names

Every name in a category has a checkbox. Tick one or more (or tap **Select all** at the top) and a bar appears at the bottom:

- **Change category** asks which category to move the ticked names to.
- **Delete** asks for confirmation, then removes them all. This cannot be undone.

With nothing ticked, tapping a name opens it (after the fingerprint check), as before. Once something is ticked, tapping a name ticks or unticks it instead. Back, or **Clear**, drops the selection.

## Backup, restore and CSV import

On the main screen tap **Backup & import**.

**Export encrypted backup** (asks for your fingerprint first) saves a copy of your vault, still encrypted with AES-256-GCM, to a place you choose. A file picker opens; open its menu (top left) and choose **Drive** to save to Google Drive. This uses Android's own file picker, so there is no Google sign-in, API key or Cloud Console setup inside the app. It needs the Google Drive app installed and signed in on the phone. The same picker also offers Downloads, USB storage and so on.

**Import encrypted backup** picks a backup file (from Drive or elsewhere), asks for the master key that backup was made with (it may differ from your current one), and **merges** it into the open vault. Nothing is overwritten or deleted: categories are matched by name (new ones are created), and names already present are skipped. On a new phone: create a vault, then import your backup.

**Import from CSV** reads lines in this layout:

```
name, login name, password, key:value, key:value, ..., notes
```

- The first three cells are the name, login name and password.
- Any number of `key:value` cells follow, including none. Only the first `:` splits a cell, so a value can contain colons (for example a URL).
- The **last** cell is the paragraph notes. With only three cells there are no notes.
- A header line (`name, login name, password, ...`) is skipped automatically.
- Wrap a cell in double quotes if it contains commas, quotes or line breaks (`""` is one quote).
- The CSV has no category column, so the app asks which category to import into. Rows whose name and login name already exist in that category are skipped, so re-importing the same file is safe.

A CSV holds passwords in plain text. Delete it from the phone and from Drive after importing.

## Turn an exported backup into a CSV (Python)

`tools/pilatus_backup_to_csv.py` reads a backup you exported from the app, asks for its master key, and writes a CSV that **Import from CSV** accepts. It needs Python 3 (tested with 3.13) and nothing else installed.

```
python tools/pilatus_backup_to_csv.py Pilatus-backup-2026-12-10.vkbackup
```

- Run it without a file name and it asks for one (you can drag the file into the terminal).
- `-o name.csv` chooses the output file. Existing files are not overwritten unless you add `--force`.
- `--per-category` writes one CSV per category into a folder. The CSV format has no category column, so this is how to keep names in their original categories: import each file into the matching category.
- The master key is typed hidden, with three attempts. It uses the same method as the app (PBKDF2-HMAC-SHA256, then AES-256-GCM), so it works with any backup the app made, with whatever master key that backup was made with.
- A ':' inside a note's key is replaced by '-' (it would be read as the key/value separator). The app trims spaces at the start and end of every cell on import.
- The CSV holds your passwords in plain text. The script makes it readable only by you where the system allows, but delete it as soon as you are done.

## Things to know

- **The app is called Pilatus, but its internal ID is still `com.example.vaultkeeper`** and its encryption still uses the tag `vaultkeeper:v1`. Both are deliberate: changing either would stop the new version installing over your old one, or opening your existing vault and backups.

- **There is no master-key recovery.** If you forget it, the data cannot be read.
- **The fingerprint is a second gate, not part of the encryption key.** The data is protected by the master key. Use a long, unique one.
- **Phones with no fingerprint enrolled:** the first unlock continues on the master key alone (with a warning), and opening a name asks for the master key again. Some phones accept face unlock when no fingerprint is enrolled.
- Data is stored only on this phone, in the app's private storage (`vault.json`, encrypted). There is no cloud backup or sync, and uninstalling the app deletes it.
- Key derivation takes a moment on a phone (a spinner shows while it works). Raise or lower `ITERATIONS` in `Crypto.kt` for new vaults. Each vault file stores its own count.

## Files

```
app/src/main/java/com/example/vaultkeeper/
  MainActivity.kt   screen lock, fingerprint hook, screenshot block
  Screens.kt        all screens (Compose)
  VaultManager.kt   unlock, lock, encrypted load/save, category and entry rules
  Crypto.kt         PBKDF2 + AES-256-GCM
  Biometrics.kt     fingerprint dialog
  Backup.kt         export / import dialogs and file picker
  Csv.kt            CSV reader
  Merge.kt          how imports are merged (no Android code, unit-testable)
  BulkEdit.kt       delete / move several names at once (no Android code)
  Models.kt         data classes
  VaultJson.kt      data <-> JSON
  Theme.kt          colours
tools/
  pilatus_backup_to_csv.py   backup -> CSV converter (Python)
```
