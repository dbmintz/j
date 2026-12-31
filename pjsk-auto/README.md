Build: open in Android Studio (Koala+) and Build > Build APK, or with Gradle 8.7+ installed:
  gradle assembleDebug
Output: app/build/outputs/apk/debug/app-debug.apk

Calibrate:
 1. Install, enable the accessibility service, press Start, switch to the game (landscape), open a song.
 2. After ~4 s the app writes frame.png to /sdcard/Android/data/com.example.pjskauto/files/
    (red = detection points, green = tap points). config.json is written there on first run.
 3. adb pull config.json, move sampleX/sampleY onto the lanes and tapY/tapX onto the judgment line, adb push, restart.
