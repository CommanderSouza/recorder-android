# Handoff: Recorder 0.1.0

For Claude Code, from a cloud session that had no phone. Branch `duet/recorder`; there is no `main` yet. Escale's half is on
`duet/recorder` in `escale` (`docs/handoff-recorder.md` there). Delete this file once it is dealt with.

Asked for: a recorder like version 16 of `org.lineageos.recorder`, as an app of its own with Escale's look and tied to it.
The names are proposals: *Recorder* (*Gravador*), `local.recorder.android`.

## Before it can be used

1. Review, make `main` from the branch.
2. Make the release key (`~/.secrets/recorder-android.jks` with the alias `recorder`, and `.pass`). Its certificate goes into
   `CompanionApp.Recorder` in Escale.
3. The Disroot and Codeberg repositories, if `tools/release.fish` is to publish there. It is Echoppe's, with the name changed.

## How it is made

| File | What it does |
|---|---|
| `core/` | No Android: the WAV header, AAC frames (`Adts`), the M4A writer, how long the room lasts, names |
| `Capture` | One recording on a thread of its own: microphone to `Sink`, pause, a look at the disk every 2 seconds |
| `Sink`, `Takes` | Where the sound goes while it is recorded, and how it becomes a file that everyone sees |
| `Recorder` | The state that the screen, the tile, the notification and Escale follow |
| `RecorderService` | Keeps it alive, listens for calls. `StartActivity` is the only way in |
| `Library`, `Shelf` | The finished files in Android's media store; trash, rename, share |
| `Player` | Plays one, with a service and a media session |
| `ShareWithEscale` | `recent`, `record`, `pause`, `resume`, `stop` |

## Choices

- **An engine of its own instead of LineageOS's.** There an M4A is lost when the app ends before its last bytes are written, the pause for calls
  works only while its screen is open, and saving needs a second copy even for WAV. Here compressed sound is written as
  separate AAC frames in the app's own folder, and becomes an M4A at the end; a WAV grows where it stays, hidden until it is done.
- **Its own M4A writer** (`core/M4a.kt`), as Android's `MediaMuxer` does not say when the disk was full. ffmpeg decodes the result to
  exactly the same samples as the frames it was made from.
- **Calls** are seen by the audio mode, so there is no permission for the phone, and calls in messengers count too.
- **Compressed is the default**; LineageOS starts with WAV. AAC-LC, 44.1 kHz, 160 kbit/s in stereo, 96 in mono.
- **It ends with 64 MB left**, for compressed sound with room for the M4A besides.
- **A WAV ends at 4 GB** (about 6.7 hours), which is all the format can say, and the next one begins at once.
- **Deleting is Android's trash**, for 30 days. Recordings that LineageOS's Recorder made show with *Show those of other apps*;
  Android asks before one of those is changed.
- **Left out:** the location inside the file (LineageOS has only the name as well), editing, and transcription.

## Tested here

`gradle testDebugUnitTest`: a call, a full disk (also with the real error, by `/dev/full`), a microphone that goes away and comes back, a
process that ends in the middle (WAV and AAC, with a torn end), no room for the M4A, a media store that refuses, the page, the service, the provider.
Android's media store is a stand-in there (`FakeMediaStore`), and so are the microphone and the encoder. The screens were looked
at in light and dark, square and round. The release build is made without an error (2.5 MB, unsigned).

## Test build 1, 2026-12-31

He asked for APKs to try: `recorder-test-1.apk`, the debug build `local.recorder.android.debug` with Android's debug mode off, as that makes an app slow, signed with a key made for the test (`adb run-as` needs a normal debug build,
and one signed with another key goes on only after this one is removed). It follows **the Escale he has
at home**, 0.27.0: `EscaleTheme.kt` is the copy of Camera and Files, in which a debug app asks the Escale that is the home screen. A release asks as before; take it into Escale's reference copy, or drop it here.
That Escale knows nothing of this app yet, so its widgets and search wait for `duet/companions`. Besides, a row without an action no longer swallows taps (`Line` in `Look.kt`), which Files had on a phone. All tests of the app passed again.

Started for the first time, on an emulator (Android 16, x86-64, very slow). It records with Android's microphone and encoder, and the M4A is in the media store with the right length. **Found and fixed:** beside each other, *Pause* and *Save* were cut off ("Pa…"), as
Material's buttons keep 24 dp free on each side. Not tried: everything with the screen off, calls, the tile, playing.

## Never tried

**Nothing ran on a phone**, and on an emulator only what stands above. Most doubtful, the first ones first:

1. `PhoneMicrophone` and `AacSink`: the real microphone and the real AAC encoder.
2. The service getting the microphone when `StartActivity` began it: from the tile, from Escale's widget, from the lock screen.
3. The media store with files that are hidden until they are done (`IS_PENDING`), above all a WAV that stays so for hours, and `IS_TRASHED`.
4. Android starting the service again after it ended the app, so that the recording is saved without opening it.
5. A WAV that reaches 4 GB and goes on in a second file. No test has it either.

## Phone tests

Use Settings to do 1 to 5 with both qualities.

1. Record a minute, pause, go on, save. It plays here and in another app, with the right length, in stereo and at the right speed.
2. Turn the screen off for ten minutes while it records. Nothing is missing.
3. Take a phone call while it records: "Paused for a call", and it goes on by itself afterwards. The same with a WhatsApp or Signal call.
4. While it records, `adb shell am kill` does nothing to a service like this; use `adb shell run-as local.recorder.android.debug kill -9 PID`. Within
   a minute, or at the next start, a notification says that everything up to then was saved, and it plays.
5. Force the app to stop in Android's settings while it records, then open it. The recording is there.
6. Fill the storage (`adb shell fallocate -l …G /sdcard/fill`) until about 200 MB are left, and record in WAV. It shows the room that is left, ends
   by itself and is saved. Delete the file again.
7. Add the tile in Settings. Begin and stop with it, unlocked and on the lock screen.
8. Escale's *Recordings* widget: begin, pause, stop; the time runs; a tap on a recording plays it.
9. Turn the microphone off in the quick settings while it records: "Android is muting the microphone".
10. Play one, turn the screen off, use the buttons on the lock screen and on a headset. Pull the headphones out: it pauses.
11. Delete, undo, delete again, restore from *Recently deleted*, delete for good. Rename. Share one and several.
12. Settings > *Show those of other apps*: the recordings of LineageOS's Recorder show, and renaming one asks first.
13. In an app that asks for a sound (a messenger's *Audio* attachment, or `adb shell am start -a android.provider.MediaStore.RECORD_SOUND`), record and use it.
14. *Name them after the place*, with a location known.
15. Change Escale's colours and roundness: the app follows.
16. Do 1, 4 and 8 with the release build as well.

## Ideas, not begun

The loudness along a finished recording in place of the slider, marks while recording, cutting off the ends.
