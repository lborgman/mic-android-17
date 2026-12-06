# Remote Mic (Android)

Plays the sound from an external microphone (for example a USB receiver) through the
phone's audio output. It runs as a foreground service, so it keeps going with the screen
off or while you use other apps.

## Build and install

1. Create a new GitHub repository and push this folder to its `main` branch:

   ```
   git init -b main
   git add .
   git commit -m "Remote Mic"
   git remote add origin https://github.com/YOUR-USERNAME/remote-mic-android.git
   git push -u origin main
   ```

2. Open the repository's **Actions** tab. The *Build APK* workflow runs by itself on each push.
   If Actions are disabled, enable them.
3. When it is green, open the repository's **Releases** page. The release called *Latest build*
   holds `remote-mic.apk`.
4. On the phone, open that page in Chrome, download the APK and open it. Android asks you to
   allow installing from Chrome the first time.

The APK is signed with the key in `app/debug.keystore`, so later builds install over the
old one without uninstalling. The key is public in the repository; this is fine for a
personal app but not for publishing it.

## Using it

1. Connect the USB receiver and your listening device, and turn the volume down.
2. Open the app, check the **Input** (a USB entry is preferred) and **Output**, then press **Start**.
3. Allow microphone and notification access the first time.
4. Raise the volume slowly. Tap the external microphone to check it is the one you hear.
5. Stop with the **Stop** button or the one in the notification.

The log shows which devices Android actually routed (look for the *Input:* and *Output:* lines),
the sample rate and the buffer sizes. If it crackles or the log reports underruns, choose a
larger buffer; if the delay is too long, try the lowest-delay setting.

## Notes

- It uses `AudioRecord` and `AudioTrack` in low-latency mode with small buffers. It cannot
  remove delay added by the microphone link or by whatever carries the sound from the phone
  to your ears.
- Pressing Start again while it runs restarts it with the current choices.
- It targets Android 17 (API 37) and uses Android Gradle plugin 9.5.0 with Gradle 9.6.0, whose
  built-in Kotlin replaces the separate Kotlin plugin. The service declares both the microphone
  and the media playback foreground service types, because it records and plays audio.
- The project was written without being compiled in the authoring environment. If the build
  fails, the Actions log shows the error; paste it back to get it fixed.
