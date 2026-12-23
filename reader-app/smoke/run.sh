#!/bin/bash
# 가상 태블릿에서 앱을 켜 본다: 책 두 권(EPUB·PDF)을 넣고 책장 → 읽기 → 메뉴 → 설정 → 회전. 화면을 shots/ 에 남긴다.
set -x
P=com.compcw.reader; D=$(cd "$(dirname "$0")" && pwd); cd "$D"; mkdir -p shots
adb install -r app-debug.apk
python3 seed.py
adb push seed.tar /data/local/tmp/ && adb shell chmod 644 /data/local/tmp/seed.tar
adb shell "run-as $P sh -c 'cd /data/data/$P && tar xf /data/local/tmp/seed.tar'"
adb shell run-as $P ls -R files shared_prefs
adb shell settings put system accelerometer_rotation 0
adb shell svc wifi disable; adb shell svc data disable
adb shell settings put secure immersive_mode_confirmations confirmed
adb logcat -c
shot() { sleep "${2:-3}"; adb exec-out screencap -p > "shots/$1.png"; }
text() { adb shell uiautomator dump /sdcard/u.xml > /dev/null; adb shell cat /sdcard/u.xml; }
# 글자를 찾아 그 가운데를 누른다
tap() { XY=$(text | python3 -c "
import re,sys
s=sys.stdin.read();m=re.search(r'(?:text|content-desc)=\"[^\"]*'+re.escape(sys.argv[1])+r'[^\"]*\"[^>]*bounds=\"\[(\d+),(\d+)\]\[(\d+),(\d+)\]\"',s)
print((int(m[1])+int(m[3]))//2,(int(m[2])+int(m[4]))//2) if m else print('NONE')" "$1"); echo "TAP $1 $XY"; [ "$XY" != NONE ] && adb shell input tap $XY; }
adb shell am start -W -n $P/.MainActivity
shot 1-shelf 6
tap "시험 책"; shot 2-read 6
read W H < <(adb shell wm size | grep -oE '[0-9]+x[0-9]+' | tail -1 | tr x ' ')
R=$((W*85/100)); M=$((H/2))
adb shell input tap $R $M; shot 3-next 2
adb shell input swipe $R $M $((W/5)) $M 200; shot 4-swipe 2
adb shell input tap $((W/2)) $M; shot 5-menu 2
tap "보기 설정"; shot 6-look 2
tap "밤"; shot 7-night 2
adb shell input keyevent 4; sleep 1
adb shell settings put system user_rotation 1; shot 8-rotate 4
adb shell input tap $((H/2)) $((W/2)); sleep 1; tap "목차"; shot 9-toc 2
tap "2장"; shot 10-ch2 3
adb shell input keyevent 4; shot 11-shelf 3
tap "시험 문서"; shot 12-pdf 6
adb shell input keyevent 4; sleep 2
# 형광펜·메모, 검색, 듣기
adb shell settings put system user_rotation 0; sleep 3
tap "이어 읽기"; sleep 1; adb shell input keyevent 4; sleep 2
tap "시험 책"; sleep 5
adb shell input swipe $((W/4)) $((H/3)) $((W/4)) $((H/3)) 900; shot 13-pick 2
tap "초록 형광펜"; shot 14-green 2
adb shell input tap $((W/4)) $((H/3)); shot 15-note 3
adb shell input keyevent 4; sleep 1
adb shell input tap $((W/2)) $M; sleep 1; tap "본문 검색"; sleep 1; tap "찾을 말"; sleep 1
adb shell input text 12; adb shell input keyevent 66; shot 16-find 4
tap "12번 문단"; shot 17-hit 4
adb shell input tap $((W/2)) $M; sleep 1; tap "목차"; sleep 1; tap "형광펜 1"; shot 18-notes 2
adb shell input keyevent 4; sleep 1
adb shell svc wifi enable; adb shell svc data enable; sleep 12
adb shell pm grant $P android.permission.POST_NOTIFICATIONS
adb shell input tap $((W/2)) $M; sleep 1; tap "듣기"; shot 19-speak 20
adb shell input keyevent 3; sleep 15; adb shell dumpsys activity services $P | grep -E "ServiceRecord|isForeground" 
adb shell am start -n $P/.MainActivity; shot 20-speak2 3
adb logcat -d -s Reader | tail -30
adb shell run-as $P cat shared_prefs/reader.xml
adb shell pm list packages | grep -iE "tts|speech"
adb logcat -d > shots/logcat.txt
grep -E "FATAL EXCEPTION|AndroidRuntime|chromium.*CONSOLE" -A8 shots/logcat.txt | tail -40
adb shell pidof $P && ! grep -q "FATAL EXCEPTION" shots/logcat.txt
