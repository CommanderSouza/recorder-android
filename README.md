# Recorder for Android

Recorder records sound and keeps the recordings in order. It is made for everyday use with
[Escale](https://github.com/CommanderSouza/escale), the launcher, and has its look. In Portuguese it is called *Gravador*.

<img src="docs/screenshot.png" alt="Recorder: the recordings, one that is being made, and the settings" width="720">

## Features

- **Records** compressed (M4A, about 1 MB a minute) or lossless (WAV, about 10 MB a minute), with pause, the loudness and
  the time on the screen, and buttons in the notification.
- **Begins from anywhere**: the button in the app, a tile in the quick settings (on the lock screen too), the shortcut on the
  icon, and Escale's *Recordings* widget. Other apps that ask Android for a sound get it from here as well.
- **Plays** its recordings at 0.75 to 2 times the speed, also with the screen off, and with the buttons of a headset.
- **The list**: search by name, rename, share one or several, open in another app. What you delete can be brought back for 30 days.
- **Named after the place**, if you want that. Off until you turn it on.
- Recordings are ordinary files in `Recordings/Recorder`, which every app and a computer can see.
- **Colours and corners** from Escale when it is there, else from the phone. English and Portuguese.

No network, no account and no trackers: the app does not even have the permission for the internet.

## What happens to a recording when …

- **a call comes in**: it is paused when you answer, as Android gives other apps only silence then, and goes on after the call. Calls
  in messengers count too. This needs no permission for the phone.
- **the storage gets full**: it ends while there is still room to save it, and says so. The app shows how long the room will last when that
  is less than an hour.
- **Android ends the app, or the battery runs out**: everything up to the last moments is saved the next time the app runs.
  Compressed sound is written as separate frames for that, and becomes an M4A only at the end.
- **it cannot be saved**: it stays in the app, which offers to try again.
- **another app or the quick settings have the microphone**: the app says that it hears only silence.

## Build

```sh
mise exec -- gradle testDebugUnitTest assembleDebug
```

`gradle :app:recordRoborazziDebug` draws the screens into `app/src/test/screenshots`. `fish tools/release.fish` publishes the
version in `app/build.gradle.kts`, signed with the key in `~/.secrets/`.

## License

GPL-3.0-or-later. See [LICENSE](LICENSE).

## Credits

Thanks to these open source projects:

- [Recorder](https://github.com/LineageOS/android_packages_apps_Recorder) of LineageOS (Apache-2.0): the model for this app. What it
  offers is from there, and so is the way to a place's name; the rest is written anew.
- [Jetpack Compose and Material 3](https://developer.android.com/jetpack/androidx) (Apache-2.0): the interface.
- [Material Symbols](https://github.com/google/material-design-icons) (Apache-2.0): the icons.
- [Kotlin coroutines](https://github.com/Kotlin/kotlinx.coroutines) (Apache-2.0): background work.
