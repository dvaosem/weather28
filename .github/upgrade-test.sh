#!/bin/bash
# Runs on an emulator: old public release -> new build. Results are also shown as annotations of the run.
api=$1; P=com.dvaosem.weather28; A=$P/.ui.MainActivity; W=$P/.widget; fails=0; sum=""
ok(){ if [ "$2" = 1 ]; then r=ok; else r=FAIL; fails=$((fails+1)); fi; echo "$r  $1"; sum="$sum$r $1; "; }
has(){ grep -q "$1" && echo 1 || echo 0; }
start(){ adb shell am start -W -n $A >/dev/null; sleep "${1:-10}"; }
alive(){ adb get-state >/dev/null 2>&1 || { echo "::error::Android API $api: the emulator itself died, no result"; exit 99; }; }
adb root; sleep 3; adb wait-for-device; adb logcat -c
D=/data/data/$P/shared_prefs

adb install -g out/old.apk; start
adb shell am force-stop $P
u=$(adb shell stat -c %u /data/data/$P | tr -d '\r')
cat > a.xml <<X
<?xml version='1.0' encoding='utf-8' standalone='yes' ?>
<map><boolean name="morning" value="true"/><int name="morning_hour" value="7"/><boolean name="smart" value="true"/><boolean name="storm" value="true"/><string name="city">Testville</string></map>
X
adb push a.xml $D/weather28_alerts.xml; adb shell "chown $u:$u $D/weather28_alerts.xml; restorecon $D/weather28_alerts.xml"
start 5
# the system may end the app right now (Play services update), so ask again until the alarm is there
for i in $(seq 10); do adb shell am broadcast -a android.intent.action.BOOT_COMPLETED -n $W.BootReceiver --include-stopped-packages >/dev/null; sleep 3; n=$(adb shell dumpsys alarm | has MorningAlarmReceiver); [ "$n" = 1 ] && break; done
ok "old: alarms set" "$n"
alive
adb shell am force-stop $P; sleep 1
# the app itself may replace the city, so compare the file before and after the update
before=$(adb shell cat $D/weather28_alerts.xml | sort)
first=$(adb shell dumpsys package $P | grep -m1 firstInstallTime)

out=$(adb install -r out/new.apk 2>&1); echo "$out"
ok "update over old version" "$(echo "$out" | has Success)"
ok "version 90001" "$(adb shell dumpsys package $P | has versionCode=90001)"
ok "not debuggable" "$([ "$(adb shell dumpsys package $P | grep -m1 ' flags=' | has DEBUGGABLE)" = 0 ] && echo 1)"
ok "same installation" "$([ "$first" = "$(adb shell dumpsys package $P | grep -m1 firstInstallTime)" ] && echo 1)"
ok "settings kept" "$([ -n "$before" ] && [ "$before" = "$(adb shell cat $D/weather28_alerts.xml | sort)" ] && echo "$before" | has 'name="morning" value="true"')"
ok "location permission kept" "$(adb shell dumpsys package $P | has 'ACCESS_FINE_LOCATION: granted=true')"
adb shell am broadcast -a android.intent.action.BOOT_COMPLETED -n $W.BootReceiver --include-stopped-packages >/dev/null; sleep 3
ok "alarms work" "$(adb shell dumpsys alarm | has MorningAlarmReceiver)"
ok "widget provider" "$(adb shell dumpsys appwidget | has WeatherWidget)"

alive
adb logcat -c; adb emu geo fix 17.27 48.21; start 15
v=$(adb shell dumpsys package com.google.android.webview | grep -m1 versionName | tr -d '\r '); echo "WebView $v"
if [ -z "$(adb shell pidof $P)" ]; then
  # Play services update themselves on a fresh emulator and Android then ends the apps that use them.
  # Only that reason allows a second start, any other end of the app is a failure.
  why=$(adb logcat -d | grep -E "Killing [0-9]+:$P" | tail -1); echo "first start ended: $why"
  if echo "$why" | grep -q "com.google.android.gms"; then sleep 20; start 15; fi
fi
ok "app runs" "$([ -n "$(adb shell pidof $P)" ] && echo 1)"
adb shell am broadcast -a $P.WIDGET_UPDATE -n $W.WeatherWidget >/dev/null
adb shell am broadcast -n $W.MorningAlarmReceiver >/dev/null
# a failed download is retried by the app after 30 s, so wait long enough for two tries
for i in $(seq 30); do sleep 4; n=$(adb shell dumpsys notification --noredact | grep "NotificationRecord.*$P" | has "id=1001"); [ "$n" = 1 ] && break; done
ok "morning notification" "$n"
adb logcat -d | grep -E "WeatherAlert|WM-Worker" | head -20
[ "$n" = 1 ] || adb shell dumpsys jobscheduler $P | grep -E "JOB #|Required|Unsatisfied|Satisfied|Ready|Enqueue|run time" | head -40
adb logcat -d > log.txt; ok "no crash" "$([ "$(grep -A3 'FATAL EXCEPTION' log.txt | has $P)" = 0 ] && echo 1)"
grep -E 'Killing [0-9]+:'$P'|Fatal signal|Abort message|has died|Process .*exited|am_crash|RenderProcessGone|chromium.*(FATAL|ERROR)|: #0[0-5] pc' log.txt | head -40
grep -A12 'FATAL EXCEPTION' log.txt | head -40; grep -i "UpdateManager" log.txt | head

out=$(adb install -r out/fake.apk 2>&1); echo "$out"
if [ "$api" -ge 28 ]; then ok "update signed with the public key refused" "$([ "$(echo "$out" | has Success)" = 0 ] && echo 1)"
else echo "Android 8: public key update accepted=$(echo "$out" | has Success)"; sum="${sum}public key update accepted=$(echo "$out" | has Success) (expected on Android 8); "; fi
echo "::notice title=Android API $api::$sum"
exit $fails
