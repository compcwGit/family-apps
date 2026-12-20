# 하루 워크북 (workbook-app)

드라이브 폴더의 PDF 워크북을 태블릿에서 하루 분량씩 열어 공부하고, 손가락·펜으로 쓰는 안드로이드 앱.

## 빌드
- GitHub Actions: 저장소에 push 하면 `Build APK` 가 돌고, Actions 결과의 `workbook-debug-apk` 안에 app-debug.apk 가 생김.
- 로컬: Android Studio 로 열어서 Run, 또는 `gradle assembleDebug` (JDK 17, Android SDK 34).

## 태블릿 설치·사용
1. app-debug.apk 를 태블릿에 옮겨 설치(출처를 알 수 없는 앱 허용 필요).
2. 앱 실행 → 우측 위 `⚙ 부모님` → 처음이면 PIN 4자리 만들기.
3. `폴더 고르기` → 드라이브 앱의 `5살_유아_워크북` 폴더 선택(태블릿에 구글 드라이브 앱이 로그인돼 있어야 함).
4. 책별 `하루 분량`(쪽 수, 0=한 권) 설정. 오늘이 1일째.
5. 이후 앱을 열 때마다 폴더의 새 PDF를 자동으로 가져옴. 책 순서는 파일 이름순(01_, 02_ 로 조절).

## 동작 규칙
- 오늘 분량만 열림. 지난 분량은 다시 볼 수 있고 앞날 분량은 🔒. 부모 설정에서 '모든 공부 잠금 해제' 가능(앱 종료 시 다시 잠김).
- 필기는 쪽마다 앱 안에 저장. 완료 시 ⭐ 기록.

## 자동 업데이트
- `workbook-app/**` 가 push 되면 Actions가 APK를 빌드해 Releases(`workbook-app-<빌드번호>`)에 올린다. 빌드 번호가 앱의 versionCode.
- 앱은 열 때마다 Releases를 확인하고, 더 높은 번호가 있으면 홈 위쪽에 '🔄 새 버전이 있어요'가 뜬다 → 부모 PIN → 내려받기 → 안드로이드 설치 화면에서 '설치'만 누르면 업데이트(필기·진행 기록은 그대로).
- 업데이트로 설치되려면 서명 키가 같아야 한다. 키는 저장소에 두지 않고 GitHub Secrets 에 둔다: `WORKBOOK_KEYSTORE_B64`(키 파일의 base64), `WORKBOOK_KEYSTORE_PASSWORD`. 이 둘이 없으면 Release 를 올리지 않는다.
- 처음 한 번은 직접 설치해야 하고, 태블릿에서 이 앱의 '알 수 없는 앱 설치'를 허용해야 한다.
