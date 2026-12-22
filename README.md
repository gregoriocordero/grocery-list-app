# Grocery List

Grocery List keeps your shopping lists on your phone. It has no account, no ads and no analytics.

Version 0.1.0 is the first release. It has not been released to any app store yet.

## What it does

- Lists with categories and items. A new list starts from a template of twelve categories, or empty.
- Each item has a tick for "bought", an optional buy number and an optional unit.
- The To buy filter shows only what is left to buy.
- Reorder categories and items with a grip. TalkBack can use Move up and Move down.
- Template: add, rename, delete, reorder and reset the categories. Later changes do not touch existing lists.
- Inventory: count the stock of each item. Turn the page off in Settings; the numbers are kept.
- Export a list as a file. Import a file: you see what it holds before anything changes.
- Back up all lists in one file, and restore a backup. A restore adds new lists and never replaces yours.
- Each main page has a ? button that starts a tour of its parts.
- The app is in English and Italian. It follows the language of your phone.

## Screenshots

The data in the screenshots is made up.

| Lists | List | Inventory |
|---|---|---|
| ![Lists page](docs/images/lists.png) | ![List page](docs/images/list.png) | ![Inventory page](docs/images/inventory.png) |

| Settings | Template |
|---|---|
| ![Settings page, with the privacy text](docs/images/settings-privacy.png) | ![Template page](docs/images/template.png) |

## Sharing (planned)

A later version will let you share a list with other phones. A shared list will be encrypted before it leaves your phone. Version 0.1.0 does not share lists.

## Privacy

- No account, no ads, no analytics, no crash reporter and no update check.
- The app asks for no permissions and has no internet access.
- Your lists stay on your phone.
- Exported and backup files are not encrypted. They go where you send them, and anyone who has one can read your lists.
- Android's own backup and phone-to-phone transfer skip the app's data.

## Requirements

Android 8.0 or later (API 26).

## Build

Use JDK 21 and the Android SDK. Set `sdk.dir` in `local.properties`, or set the `ANDROID_HOME` variable. Then run:

    ./gradlew assembleDebug

The release build is `./gradlew assembleRelease`. It is signed only when these four environment variables are set: `RELEASE_KEYSTORE_FILE` (the path of the key store), `RELEASE_KEYSTORE_PASSWORD`, `RELEASE_KEY_ALIAS` and `RELEASE_KEY_PASSWORD`. Without them the release APK is unsigned.

The code compiles to Java 17 bytecode.

## Licence

GPL-3.0-only. See [LICENSE](LICENSE). The licences of the libraries are in the app, under Settings, Open-source licences.
