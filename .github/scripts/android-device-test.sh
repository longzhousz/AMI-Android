#!/usr/bin/env bash
set -euo pipefail
# Read private files as the debug app, avoiding external-storage mount restrictions.
collect_screenshots() {
  mkdir -p "$GITHUB_WORKSPACE/device-screenshots"
  free -m > "$GITHUB_WORKSPACE/device-screenshots/host-memory.txt"
  sudo dmesg | tail -100 > "$GITHUB_WORKSPACE/device-screenshots/host-kernel.txt" || true
  if ! timeout 10s adb get-state > /dev/null 2>&1; then
    echo 'Emulator disconnected; preserving the incomplete test reports without waiting for screenshots.' >&2
    return
  fi
  timeout 15s adb logcat -d > "$GITHUB_WORKSPACE/device-screenshots/logcat.txt" || true
  if ! timeout 15s adb exec-out run-as com.longzhousz.ami tar -cf - -C files/qa performance > "$GITHUB_WORKSPACE/device-screenshots/performance.tar"; then
    rm -f "$GITHUB_WORKSPACE/device-screenshots/performance.tar"
  fi
  if ! timeout 15s adb exec-out run-as com.longzhousz.ami cat files/qa/pause-envelope.csv > "$GITHUB_WORKSPACE/device-screenshots/pause-envelope.csv"; then
    rm -f "$GITHUB_WORKSPACE/device-screenshots/pause-envelope.csv"
  fi
  for name in settings-home settings-storage settings-lyrics backup-restore-settings player-title-expanded player-title-lyrics player-title-large-font album-reopened-top queue-dark-cover queue-long-list glass-aurora-start glass-aurora-moving glass-aurora-paused glass-aurora-still local-library-scrolled-status glass-optics-light glass-optics-dark glass-menu-light glass-menu-dark glass-favorites-wall empty-library library-songs favorites-songs library-albums album-tracks settings-dark lyrics-immersive lyrics-large-font lyrics-untimed lyrics-word-timing lyrics-player-window translation-models player-lyrics-redesign player-artwork-mid player-artwork-expanded player-collapse-handoff player-minibar-corners cloud-connect cloud-playlists cloud-tracks phone-lyrics phone-artwork online-library online-favorites online-discovery online-heart-search online-heart-favorites online-heart-player online-heart-lyrics shelf-album-expanded shelf-seen-preview listening-month listening-year listening-calendar listening-artists listening-hours listening-dark listening-empty listening-settings; do
    if ! timeout 10s adb get-state > /dev/null 2>&1; then break; fi
    destination="$GITHUB_WORKSPACE/device-screenshots/$name.png"
    if ! timeout 15s adb exec-out run-as com.longzhousz.ami cat "files/qa/$name.png" > "$destination"; then
      rm -f "$destination"
    fi
  done
}
trap collect_screenshots EXIT
cd "$GITHUB_WORKSPACE"
# boot_completed can precede Android 17's credential/storage readiness.
# UTP may otherwise return an empty, successful report without running tests.
ready=false
for attempt in {1..24}; do
  if adb shell 'touch /sdcard/.ami-qa-ready && rm /sdcard/.ami-qa-ready'; then
    ready=true
    break
  fi
  sleep 5
done
if [ "$ready" != true ]; then
  echo 'Emulator user/storage did not become ready; no tests were run.' >&2
  exit 1
fi
result=0
./gradlew connectedDebugAndroidTest -Pandroid.injected.androidTest.leaveApksInstalledAfterRun=true || result=$?
python3 .github/scripts/android-check-test-results.py || result=$?
python3 .github/scripts/android-background-recovery.py || result=$?
exit "$result"
