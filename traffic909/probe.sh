set -euo pipefail
pkg=com.izzyan.sgdeliveryplanner.testing.b909
adb install -t "$RUNNER_TEMP/before.apk"
adb install -t "$RUNNER_TEMP/probe.apk"
probe(){
  adb shell am instrument -w -e phase "$1" -e class com.izzyan.sgdeliveryplanner.Upgrade911Test "$pkg.test/androidx.test.runner.AndroidJUnitRunner" | tee "$RUNNER_TEMP/$1.log"
  grep -F 'OK (1 test)' "$RUNNER_TEMP/$1.log"
}
probe before
adb shell am force-stop "$pkg"
adb install -t -r "$RUNNER_TEMP/after.apk"
adb shell dumpsys package "$pkg" | grep 'versionCode=122'
probe after
