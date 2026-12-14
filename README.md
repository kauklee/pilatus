# Pilatus (Android)

A Android app written in Kotlin with Jetpack Compose. Open it in Android Studio and press Run.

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
| Key **and** fingerprint at start | `UnlockScreen` in `Screens.kt`, `VManager.checKey` then `Biometrics.prompt` |
| AES-256 encryption | `Crypto.kt`: AES-256-GCM. The key comes from the key via PBKDF2-HMAC-SHA256 (600,000 iterations, random salt). A wrong key or altered file fails the GCM check. |
| Name, login name, key/value notes, paragraph notes | `Models.kt` (`Entry`), edited in `EntryScreen` |
| Export / import the encrypted file (Google Drive) | `Backup.kt`, `Vanager.backupBytes` / `importBackup` |
| Import from CSV | `Csv.kt`, `VMerge.csv` |
| Categories in colours: Shopping, School, Mail, Finance | Created on first run (`VManager.DEFAULT_CATEGORIES`). Add your own with a colour picker. |
| Delete a category only when empty | `VManager.deleteCategory` |
| Categories and names alphabetical | `CategoriesScreen`, `NamesScreen` |
| Fingerprint again when opening a name | `NamesScreen` calls `MainActivity.requireAuth` |
| View / edit / save / delete a name | `EntryScreen` |

Extras: the app locks when it leaves the screen; screenshots and the recent-apps preview are blocked; unsaved edits ask before being discarded.

## Backup, restore and CSV import

On the main screen tap **Backup & import**.

**Export encrypted backup** (asks for your fingerprint first) saves a copy of your data, still encrypted with AES-256-GCM, to a place you choose. A file picker opens; open its menu (top left) and choose **Drive** to save to Google Drive. This uses Android's own file picker, so there is no Google sign-in, API key or Cloud Console setup inside the app. It needs the Google Drive app installed and signed in on the phone. The same picker also offers Downloads, USB storage and so on.

**Import encrypted backup** picks a backup file (from Drive or elsewhere), asks for the master key that backup was made with (it may differ from your current one), and **merges** it into the open data. Nothing is overwritten or deleted: categories are matched by name (new ones are created), and names already present are skipped. On a new phone: create data file, then import your backup.

**Import from CSV** reads lines in this layout:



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
- The CSV holds your data in plain text. The script makes it readable only by you where the system allows, but delete it as soon as you are done.

## Things to know

- **The app is called Pilatus. 


