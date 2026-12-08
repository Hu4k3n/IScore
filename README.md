# IScore

IScore is an offline Android app for measuring foreground app usage, showing a daily Brain Score, and optionally displaying a floating timer over selected apps.

## Build and test

Use JDK 17 and Android SDK Platform 36. Open the repository in Android Studio or set `ANDROID_HOME` to the local SDK directory. The Gradle wrapper downloads the pinned Gradle version on first use.

```sh
./gradlew :app:testDebugUnitTest :app:lintDebug :app:assembleDebug
./gradlew :app:connectedDebugAndroidTest
```

The second command requires an emulator or a connected device running Android 10 or later. The instrumentation suite uses synthetic data to exercise database migration, recovery, and deletion. The debug APK is under `app/build/outputs/apk/debug/`.

On the device, open **Settings** in IScore, grant Android Usage Access, and enable analytics. To use the optional timer, open **Floating timer**, select apps, grant overlay permission, and start the timer. Analytics can run without the overlay permission.

See the [refactor plan](REFACTOR_IMPLEMENTATION_PLAN.md) for architecture, behavior to preserve, and release checks.
