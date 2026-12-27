#!/usr/bin/env bash
set -euo pipefail
shard=${1:-0}
shards=${2:-1}
if [[ $shard != core ]]; then
  if [[ ! $shard =~ ^(0|[1-9][0-9]*)$ || ! $shards =~ ^[1-9][0-9]*$ ]] || (( shard >= shards )); then
    echo 'Expected core or a zero-based shard index and a positive shard count.' >&2
    exit 2
  fi
fi

# Core emulators boot concurrently with device-apks. Only consume this run's
# debug pair, including when a single device job is retried.
install_core_apks() {
  local run="repos/$GITHUB_REPOSITORY/actions/runs/$GITHUB_RUN_ID"
  local dir="$RUNNER_TEMP/core-device-apks" count
  for _ in {1..60}; do
    count=$(gh api "$run/artifacts?name=core-device-apks" --jq '.total_count')
    if [[ $count == 1 ]]; then
      gh run download "$GITHUB_RUN_ID" --repo "$GITHUB_REPOSITORY" --name core-device-apks --dir "$dir"
      adb install -t "$dir/debug/app-debug.apk"
      adb install -t "$dir/androidTest/debug/app-debug-androidTest.apk"
      return
    fi
    if gh api "$run/jobs" --jq '.jobs[] | select(.name=="device-apks") | .conclusion' | grep -Eq '^(failure|cancelled|timed_out)$'; then
      echo 'The core APK build failed.' >&2
      return 1
    fi
    sleep 10
  done
  echo 'Timed out waiting for the core APKs.' >&2
  return 1
}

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
  # Each shard produces only part of the allowlisted evidence.
  local files
  files=$(timeout 15s adb exec-out run-as com.longzhousz.ami ls -1 files/qa) || return 0
  if grep -Fxq performance <<< "$files" && ! timeout 15s adb exec-out run-as com.longzhousz.ami tar -cf - -C files/qa performance > "$GITHUB_WORKSPACE/device-screenshots/performance.tar"; then
    rm -f "$GITHUB_WORKSPACE/device-screenshots/performance.tar"
  fi
  if grep -Fxq pause-envelope.csv <<< "$files" && ! timeout 15s adb exec-out run-as com.longzhousz.ami cat files/qa/pause-envelope.csv > "$GITHUB_WORKSPACE/device-screenshots/pause-envelope.csv"; then
    rm -f "$GITHUB_WORKSPACE/device-screenshots/pause-envelope.csv"
  fi
  for name in \
      settings-home settings-storage settings-lyrics backup-restore-settings player-title-expanded \
      player-title-lyrics player-title-large-font album-reopened-top queue-dark-cover queue-long-list \
      glass-aurora-start glass-aurora-moving glass-aurora-paused glass-aurora-still local-library-scrolled-status \
      glass-optics-light glass-optics-dark glass-navigation-idle glass-navigation-held glass-navigation-pulled \
      glass-button-idle glass-button-held glass-button-pulled glass-button-settled \
      glass-search-ltr-empty glass-search-ltr-split glass-search-ltr-joined sleeve-list sleeve-cold sleeve-loaded \
      glass-search-rtl-empty glass-search-rtl-split glass-search-rtl-joined \
      immersion-online-shelf-hidden immersion-favorites-hidden immersion-favorites-shown \
      glass-action-idle glass-action-joining glass-action-waiting glass-action-retry glass-action-saved \
      glass-menu-light glass-menu-dark glass-favorites-wall empty-library library-songs favorites-songs \
      library-albums album-tracks settings-dark lyrics-immersive lyrics-large-font lyrics-untimed \
      lyrics-word-timing lyrics-player-window translation-models player-lyrics-redesign player-artwork-mid \
      player-artwork-expanded player-collapse-handoff player-minibar-corners cloud-connect cloud-playlists \
      cloud-tracks phone-lyrics phone-artwork online-library online-favorites online-discovery online-heart-search \
      online-heart-favorites online-heart-player online-heart-lyrics shelf-album-expanded shelf-seen-preview \
      listening-month listening-year listening-calendar listening-artists listening-hours listening-dark \
      listening-empty listening-settings; do
    grep -Fxq "$name.png" <<< "$files" || continue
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
for _ in {1..24}; do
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
# The API 33 Google image can mount storage while its launcher is still
# blocked by a system dialog. Confirm HOME before starting any AMI test.
if [[ $(adb shell getprop ro.build.version.sdk | tr -d '\r') == 33 ]]; then
  mkdir -p device-screenshots
  python3 .github/scripts/android-wait-for-window.py device-screenshots/home.xml com.google.android.apps.nexuslauncher ''
fi
if [[ $shard == core ]]; then
  install_core_apks
  test -s .github/scripts/android-core-tests.txt
  test_file=/data/local/tmp/ami-core-tests.txt
  adb push .github/scripts/android-core-tests.txt "$test_file"
  adb shell chmod 644 "$test_file"
  reports=app/build/outputs/androidTest-results/connected/debug
  mkdir -p "$reports"
  timeout 8m adb shell am instrument -w -r -e testFile "$test_file" \
    com.longzhousz.ami.test/com.longzhousz.ami.RecoverySeedInstrumentation | tee "$reports/instrumentation.txt"
  python3 .github/scripts/android-check-test-results.py --core --instrumentation "$reports/instrumentation.txt"
  exit 0
fi
gradle_args=(-Pandroid.injected.androidTest.leaveApksInstalledAfterRun=true)
check_args=()
if (( shards > 1 )); then
  gradle_args+=("-Pandroid.testInstrumentationRunnerArguments.numShards=$shards"
                "-Pandroid.testInstrumentationRunnerArguments.shardIndex=$shard")
  check_args+=(--partial)
fi
result=0
./gradlew connectedDebugAndroidTest "${gradle_args[@]}" || result=$?
python3 .github/scripts/android-check-test-results.py "${check_args[@]}" || result=$?
# This host-driven recovery fixture runs once per Android version, outside JUnit.
if [[ $shard == 0 ]]; then
  python3 .github/scripts/android-background-recovery.py || result=$?
fi
exit "$result"
