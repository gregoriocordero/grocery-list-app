# Grocery List

Grocery List is an Android app for shared shopping lists. It is in development and has not been released.

The current build is an empty app that shows only its name. Planned features, none built yet:

- Lists, categories and items, shared between users.
- A starting template of categories that you can edit and export.
- Quantities, with an inventory you can switch off in Settings.
- Sharing by QR code or by a link sent in a messaging app.

The app has no account and no developer server.

## Build

Use JDK 21. Set `sdk.dir` in `local.properties` (or the `ANDROID_HOME` variable), then run:

    ./gradlew assembleDebug

The code compiles to Java 17 bytecode.

## Licence

GPL-3.0-only. See [LICENSE](LICENSE).
