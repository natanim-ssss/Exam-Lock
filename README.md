# Exam Lock (Android app)

A small Android app for students taking an exam made with the **Exam Lock** web app (Google Apps Script).

* Opens **directly on a portrait QR scanner** — no sign-in, no Gmail / Google account.
* The **only** way in is scanning the exam QR code shown on the teacher's Monitor page.
* The exam opens full screen in a locked WebView: screenshots / screen recording blocked,
  screen kept on, Home / Recents / notifications disabled by screen pinning, back button disabled.
* The teacher / admin can **lock / unlock each student's screen** from the Monitor page
  (the "Screen" button on the student's row). The screen is released automatically when a student
  submits or the exam is closed.
* App name: **Exam Lock**.

## Build the APK

### Option A - Android Studio
1. Install Android Studio, choose **Open** and select this folder (`examlock-android`).
2. Wait for Gradle sync, then **Build > Build Bundle(s) / APK(s) > Build APK(s)**.
3. The file is `app/build/outputs/apk/debug/app-debug.apk`.

### Option B - GitHub (no Android Studio needed)
1. Create a new GitHub repository and upload everything in this folder (keep `.github/`).
2. Open the **Actions** tab, run **Build Exam Lock APK** (it also runs on every push).
3. Download the artifact **ExamLock-apk** (contains `app-debug.apk`).

Install the APK on the phones (allow "Install unknown apps" once).

## Web app requirements

* Deploy the Apps Script web app with **Who has access: Anyone** (otherwise Google asks for a Gmail sign-in).
* Replace **both** `Code.gs` and `Index.html` with the new versions, then **Deploy > Manage deployments > New version**.
* If the web app is on your own domain, add the host to `HOSTS` in `ExamUrl.kt`.

## How the lock works

* `ExamActivity` calls `startLockTask()` (screen pinning). On the first exam Android asks the student
  to confirm "Start pinning" once. Students cannot leave with Home / Recents while pinned.
* The web page reports the teacher's lock state through the `ExamLockBridge` JavaScript interface
  (`setLock(true|false)`, `exitToScanner()`); the WebView user agent contains `ExamLockApp`.
* This is app pinning, not device-owner kiosk mode: holding Back + Recents together can still exit it
  on some phones. Leaving is recorded by the exam page as a violation (tab hidden / window blur).
  For a fully enforced kiosk, the device must be set up as a managed device (device owner).

## Files

* `ScanActivity.kt` / `ScannerOverlayView.kt` - portrait QR scanner (CameraX + ML Kit, offline).
* `ExamActivity.kt` - locked full-screen exam (WebView + bridge).
* `ExamUrl.kt` - accepts only Exam Lock exam links (`https://script.google.com/...?code=XXXX`).
