# Grocery List

Grocery List keeps your shopping lists on your phone, and you can share a list with other people. It has no account, no ads and no analytics.

This is version 0.3.4. It is not in any app store; you install the APK from the Releases page (see Install).

## What it does

- Lists with categories and items. A new list starts from a template of twelve categories, or empty.
- Each item has a tick for "bought", an optional buy number and an optional unit.
- Tick or untick all items of a list at once, from its Menu.
- Search for items by name, in one list or in all of them.
- Copy a list, or duplicate an item.
- The To buy filter shows only what is left to buy.
- Reorder categories and items with a grip. TalkBack can use Move up and Move down.
- Template: add, rename, delete, reorder and reset the categories. Later changes do not touch existing lists.
- Inventory: count the stock of each item. Turn the page off in Settings; the numbers are kept.
- Share a list with up to 8 members, encrypted, through public relays. Join with a link or a QR code.
- Move your shared lists to a new phone.
- Export a list as a file. Import a file: you see what it holds before anything changes.
- Back up all lists in one file, and restore a backup. A restore adds new lists and never replaces yours.
- Automatic backup into a file you choose, every day, week or month. It is off until you turn it on.
- Settings has a switch for the button vibration and opens the manual and the app documentation in your browser.
- After an update the app shows once what changed. Before a newer version opens your database, the app keeps a safety copy of it, at most three.
- The ? button on each page starts a tour of its parts.
- The app is in English and Italian. It follows the language of your phone, or you can choose one in Settings.

## Screenshots

The data in the screenshots is made up.

| Lists | List | Share |
|---|---|---|
| ![Lists page](docs/images/lists.png) | ![List page](docs/images/list.png) | ![Share page with an invitation](docs/images/share-invite.png) |

## Install

1. Download `grocery-list-0.3.4.apk` from the [Releases page](https://github.com/gregoriocordero/grocery-list-app/releases).
2. Open the file on your phone. The first time, Android asks you to allow installing from that app (your browser or file manager). Allow it, then install.

To find updates, tap Check for updates in Settings, or turn on Check for updates automatically. Download opens your browser. Updates are installed the same way. They keep your lists.

To check the APK, run `apksigner verify --print-certs grocery-list-0.3.4.apk` (from the Android SDK build-tools). The SHA-256 digest of the signing certificate must be `00:A6:DE:51:CA:B7:6C:4E:7A:79:31:2A:1F:57:D9:77:E4:D0:A0:CE:3F:71:2E:0A:B2:49:E4:C9:8C:D7:4B:21`. apksigner prints the digest without colons, in lower case; compare the two without them.

## How sharing works

1. Share a list, then make an invitation: a QR code and a link, valid for 24 hours.
2. The new person scans the code or opens the link, types a name and gets a 16-character code.
3. They give that code to a member, in person, on a call or in a message from their own account.
4. The member enters it and taps Approve. Approve stays grey until the code matches a request.
5. Every change is encrypted on your phone and sent to relays: free servers run by strangers.
6. The other phones collect the changes and merge them. There is no developer server.
7. You can edit offline. Changes go out when the phone is online. With the app closed, this can take hours.
8. Only the creator of a list can remove people. A removed person keeps the copy they already have.
9. Anyone else can leave a list; their phone keeps a read-only copy.
10. There is no notification: a request to join shows when a member opens the app.

## What relays see

A relay cannot read the list name, the item names, the numbers or the member names. Everything sent to it is encrypted and signed, so it cannot change data without it being noticed. It can delete, hold back or refuse data.

A relay does see:

- your internet address, and when you sync
- the size of the list and the number of members
- one random-looking name per member and list

Anyone who asks a relay for the stored messages learns the same, except your internet address, and can also see when the creator last changed the list key, how often that happened and about how many people are in the list. Someone who holds an invitation link can read the names of people who ask to join with that link. Relays copy from each other and a request to delete cannot reach every copy, so encrypted data can stay on relays after you delete a list.

The app starts with four relays (`relay.damus.io`, `nos.lol`, `relay.primal.net`, `nostr.bitcoiner.social`). You can change them in Settings.

## Manuals

- How to use the app: [English](docs/how-to.pdf), [italiano](docs/how-to-it.pdf)
- [App documentation](docs/app-documentation.pdf): every page and rule, the file format and the sharing design

## Export format

Export, Export template and Back up all lists write JSON in UTF-8. A file starts with `"format": "grocery-list"`, `"version": 1` and a `kind`: `list`, `template` or `backup`. A list has a `name` and `categories`, each with a `name` and `items`. An item has `name`, `unit`, `toBuy`, `buyNumber` and `stock`. A file holds no ids, keys, members, relays or invitations, and it is not encrypted. The app refuses files over 10 MB and files with unknown or missing fields.

## Privacy

- No account, no ads, no analytics, no crash reporter.
- The app uses the internet to check for updates and to share lists. It checks for updates when you tap Check for updates, or once a day if you turn on the automatic check (off by default). While it is off, the app reminds you once a week. The request goes to GitHub, which sees your internet address and that the app is looking for a new version.
- Your lists stay on your phone unless you share them, or export or back them up.
- Opening a valid invitation link asks the relays named in it and the relays in your settings whether it is still valid, so they see your internet address before you ask to join.
- Android's own backup and phone-to-phone transfer skip the app's data.

## Permissions

| Permission | Used for |
|---|---|
| Internet | Relays and the update check. |
| Camera | Scanning QR codes, and nothing else. The app asks when you first scan. Without it you can type or paste, except when sending your lists from an old phone. |
| Network state, wake lock, run at start-up | Added by Android's WorkManager library for the background sync, which runs only while a list is shared. |

## Requirements

Android 8.0 or later (API 26). Camera scanning and moving to a new phone were tested on emulators, not on real phones.

## Build

Use JDK 21 and the Android SDK. Set `sdk.dir` in `local.properties`, or set the `ANDROID_HOME` variable. Then run:

    ./gradlew assembleDebug

The release build is `./gradlew assembleRelease`. It is signed only when these four environment variables are set: `RELEASE_KEYSTORE_FILE` (the path of the key store), `RELEASE_KEYSTORE_PASSWORD`, `RELEASE_KEY_ALIAS` and `RELEASE_KEY_PASSWORD`. Without them the release APK is unsigned. The debug build never uses the public relays: its default addresses end in `.invalid`.

The code compiles to Java 17 bytecode.

The manuals are written in [Typst](https://typst.app). After editing a `.typ` file in `docs/`, rebuild its PDF with the Python package `typst` 0.15.2, from the repository root:

    python -c "import typst; typst.compile('docs/how-to.typ', output='docs/how-to.pdf')"

## Releasing

1. Set `versionCode` and `versionName` in `app/build.gradle.kts`. The code is major × 10000 + minor × 100 + patch.
2. Write `docs/release-notes/X.Y.Z.md` (plain text, no headings) and `changelogs/<versionCode>.txt` under `fastlane/metadata/android/` for `en-US` and `it-IT` (500 characters at most). Update `CHANGELOG.md` and rebuild the PDFs.
3. Build the signed APK, tag the commit `vX.Y.Z` and publish a GitHub release with the APK named `grocery-list-X.Y.Z.apk`.

## Licence

GPL-3.0-only. See [LICENSE](LICENSE). The licences of the libraries are in the app, under Settings, Open-source licences.
