# Universal TV Remote

A native Android phone app written in Kotlin with Jetpack Compose. The dark remote screen has a large circular direction pad, an OK button, and separate navigation, playback and volume controls.

## Run

Open the project in Android Studio with JDK 17 or newer and install Android SDK Platform 35. Build a debug APK with `./gradlew :app:assembleDebug`, or run the app on an Android phone (Android 8.0 or newer).

1. Connect your phone and TV to the same home network and turn on the TV.
2. Open **Add TV** and tap a discovered Android TV or Google TV. If discovery fails, enter the TV's IPv4 address manually.
3. Enter the six-character code displayed on the TV.
4. To reconnect, open **Add TV** and choose the saved address under **My TVs**.

If the TV changes its address, select it again from discovery. If the app reports an authentication problem, use **Pair again** with the TV's saved IPv4 address.

## Compatibility

Version 0.1 implements the Android TV Remote Service v2 protocol. Live TV pairing and key response still require hardware testing. Standby power behavior depends on whether the TV keeps its network remote service active. Samsung Tizen, LG webOS, Roku, Fire TV, VIDAA and infrared support are pending. Keyboard input and AndroTV Browser link sharing are also pending.

Protocol reference: [androidtvremote2](https://github.com/tronikos/androidtvremote2). The phone's private key stays in Android Keystore. Pairing verifies the TV's key using the on-screen code, and subsequent connections check that key against the saved fingerprint.
