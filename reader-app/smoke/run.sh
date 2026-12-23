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
# 글자를 찾아 그 가운데를 누른다(=를 붙이면 똑같은 글자만)
tap() { XY=$(text | python3 -c "
import re,sys
s=sys.stdin.read();a=sys.argv[1];w=re.escape(a[1:]) if a[0]=='=' else '[^\"]*'+re.escape(a)+'[^\"]*'
m=re.search(r'(?:text|content-desc)=\"'+w+r'\"[^>]*bounds=\"\[(\d+),(\d+)\]\[(\d+),(\d+)\]\"',s,re.I)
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
tap "메모를 적어"; sleep 1; adb shell input text memo1; sleep 1; tap "=저장"; sleep 2
adb shell input tap $((W/2)) $M; sleep 1; tap "본문 검색"; sleep 1; tap "찾을 말"; sleep 1
adb shell input text 12; adb shell input keyevent 66; shot 16-find 4
tap "12번 문단"; shot 17-hit 4
adb shell input tap $((W/2)) $M; sleep 1; tap "목차"; sleep 1; tap "형광펜 1"; shot 18-notes 2
tap "모두 내보내기"; shot 18b-export 4; echo "EXPORT $(text | grep -oE 'text="[^"]*memo1[^"]*"')"; adb shell input keyevent 4; sleep 2
adb shell input keyevent 4; sleep 1
adb shell svc wifi enable; adb shell svc data enable; sleep 12
adb shell pm grant $P android.permission.POST_NOTIFICATIONS
adb shell input tap $((W/2)) $M; sleep 1; tap "듣기"; shot 19-speak 20
adb shell input keyevent 3; sleep 15; adb shell dumpsys activity services $P | grep -E "ServiceRecord|isForeground" 
adb shell am start -n $P/.MainActivity; shot 20-speak2 3
adb logcat -d -s Reader | tail -30
# 화면 끄고 듣기 → 멈춤
adb shell input keyevent 26; sleep 15; adb logcat -d -s Reader | tail -3
adb shell input keyevent 26; sleep 1; adb shell wm dismiss-keyguard; sleep 2
tap "멈춤"; sleep 3; adb shell dumpsys activity services $P | grep -c "/.SpeakService"; shot 21-paused 1
# 취침 타이머: 15분을 맞추고 시계를 16분 앞으로 돌린다 → 이 장까지만
adb logcat -c; tap "계속 읽기"; sleep 4; tap "취침 타이머"; sleep 1; shot 21b-timer 1
adb root; sleep 3; adb wait-for-device; adb shell settings put global auto_time 0
adb shell "date @$(( $(adb shell date +%s | tr -d '\r') + 960 ))"; sleep 15
echo "TIMER15 $(adb logcat -d -s Reader | grep -c 'sleep: time')"; shot 21c-stopped 1
tap "계속 읽기"; sleep 2; tap "취침 타이머"; tap "15분 뒤"; tap "30분 뒤"; tap "60분 뒤"; sleep 1
XY=$(tap "다음 문장" | awk '{print $(NF-1),$NF}'); adb shell "for i in \$(seq 1 90); do input tap $XY; done"; sleep 15
echo "TIMERCH $(adb logcat -d -s Reader | grep -c 'sleep: chapter')"; shot 21d-chapter 1
adb shell settings put global auto_time 1
tap "듣기 끝"; sleep 1; adb shell input keyevent 4; sleep 2
# 폴더 고르기: 태블릿 안 폴더로 시험(드라이브 앱은 가상 태블릿에 로그인할 수 없다)
S=/sdcard/AAshelf; adb shell mkdir -p "'$S/4권_묶음'" "'$S/5권_둘다'" "'$S/5살_유아_워크북'"
adb push pick.zip "$S/4권_묶음/자료.zip"; adb push pick.epub "$S/5권_둘다/book5.epub"; adb push pick.pdf "$S/5권_둘다/book5.pdf"
adb push pick.epub "$S/5살_유아_워크북/no.epub"; adb push run.sh "$S/5권_둘다/메모.txt"
tap "폴더 고르기"; sleep 4; shot 22-picker 1; text | grep -oE 'text="[^"]+"' | tr '\n' ' '
tap "AAshelf"; sleep 3; tap "use this folder"; sleep 3; tap "=allow"; shot 23-synced 8
adb shell run-as $P ls -l files/books
tap "새 책 확인"; shot 24-again 5
# 숨기기·지우기·되살리기
tap "묶음 책 책 관리"; shot 24b-book 2; tap "책장에서 숨기기"; sleep 2
tap "둘다 책 책 관리"; sleep 2; tap "태블릿에서 지우기"; sleep 2
tap "새 책 확인"; shot 24c-hidden 5; echo "SHELF $(text | grep -oE 'text="(묶음|둘다) 책"' | wc -l)"
tap "=관리"; shot 24d-manage 2; tap "되살리기"; sleep 2; tap "되살리기"; shot 24e-back 6
adb shell run-as $P ls files/books
adb shell cmd connectivity airplane-mode enable; adb shell rm -rf $S
adb shell am force-stop $P; adb shell am start -W -n $P/.MainActivity; shot 25-offline 8
tap "묶음 책"; shot 26-open 6
adb shell cmd connectivity airplane-mode disable; adb shell input keyevent 4; sleep 10
# 백업 → 앱 자료를 모두 지움 → 되돌리기
tap "=관리"; sleep 2; tap "백업하기"; shot 26b-save 4; tap "=save"; shot 26c-saved 4
adb shell "find /sdcard/ -name '*서재*json' 2>/dev/null"
adb shell run-as $P cat shared_prefs/reader.xml > before.xml
adb shell pm clear $P; adb shell am start -W -n $P/.MainActivity; sleep 6
BK=$(adb shell "ls /sdcard/Download" | tr -d '\r' | grep 서재 | head -1)
printf '{"app":"우리집 서재","version":1,"data":{"rate":150,"notes_aaaa":"[{}]"}}' > broken.json
adb push broken.json /sdcard/Download/broken.json; adb shell content call --uri content://media --method scan_volume --arg external_primary > /dev/null; sleep 3
tap "=관리"; sleep 2; tap "되돌리기"; sleep 4; tap "=broken.json"; sleep 5
echo "BROKEN $(text | grep -c '바뀐 것은 없어요') $(adb shell run-as $P cat shared_prefs/reader.xml 2>/dev/null | grep -c rate)"
tap "=관리"; sleep 2; tap "되돌리기"; sleep 4; tap "=$BK"; shot 26d-restored 5
adb shell run-as $P cat shared_prefs/reader.xml > after.xml
python3 - <<'PY'
import re
def rd(f): return dict(re.findall(r'<(?:string|int) name="([^"]+)"(?: value=")?>?(.*?)(?:</string>|" />)', open(f).read(), re.S))
a, b = rd('before.xml'), rd('after.xml')
keys = [k for k in a if k.startswith(('pos_', 'marks_', 'notes_')) or k in ('look', 'rate')]
print('BACKUP', len(keys), '같음' if all(a[k] == b.get(k) for k in keys) else [k for k in keys if a[k] != b.get(k)])
PY
# 앱 안 업데이트: 앞 버전을 깔고 새 버전 알림으로 올린다
if [ -f old.apk ]; then
  adb install -r -d old.apk; adb shell dumpsys package $P | grep versionCode
  adb shell appops set $P REQUEST_INSTALL_PACKAGES allow
  adb shell am start -W -n $P/.MainActivity; shot 27-banner 12
  tap "업데이트"; shot 28-installer 15; tap "=Update"; sleep 15; tap "=Open"; shot 29-updated 5
  adb shell dumpsys package $P | grep versionCode
fi
adb shell run-as $P cat shared_prefs/reader.xml
adb shell pm list packages | grep -iE "tts|speech"
adb logcat -d > shots/logcat.txt
grep -E "FATAL EXCEPTION|AndroidRuntime|chromium.*CONSOLE" -A8 shots/logcat.txt | tail -40
adb shell pidof $P && ! grep -q "FATAL EXCEPTION" shots/logcat.txt
