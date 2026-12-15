# Wave

Wave는 기기에 저장된 오디오와 영상을 **폴더 단위로 재생**하고, 같은 이름의 **VTT/TXT 자막을 자동으로 연결**하는 Android 앱입니다. Kotlin, Jetpack Compose, Media3로 만들었습니다.

**실행 환경**은 Android 8.0 이상(ARM64)입니다. 앱 화면은 한국어입니다. [English summary](#english-summary)

## 시작하기

1. [GitHub Releases][wave-releases]에서 `Wave-<버전>-Android-ARM64.apk`를 내려받아 설치합니다.
2. **폴더 → ＋ 추가**에서 재생할 파일이 들어 있는 폴더를 선택합니다. 하위 폴더도 함께 검색합니다. 파일을 추가한 뒤 목록을 갱신하려면 **스캔**을 누르세요.
3. 곡이나 영상을 누르면 **지금 재생**으로 이동합니다. 저장된 재생 위치가 있으면 **처음부터** 또는 **이어 듣기**를 선택할 수 있습니다.

재생 알림을 사용하려면 앱의 알림 권한을 허용하세요. 갤럭시에서는 **폴더로 이동** 버튼으로 실제 저장 위치를 **내 파일** 앱에서 열 수 있습니다.

## 주요 기능

| 기능 | 사용 방법 |
| --- | --- |
| 폴더 라이브러리 | 등록한 폴더 안에서 탐색하고, 이름·가수·길이로 정렬합니다. 파일과 폴더를 검색하거나 태그를 **AND/OR**로 조합할 수 있습니다. |
| 폴더 단위 재생 | 이전·다음 곡은 현재 폴더 안에서 이동합니다. 자동 다음, 한 곡 반복, 전체 반복, 셔플, 즐겨찾기, 최근 재생을 지원합니다. |
| 백그라운드 재생 | 재생 알림과 잠금화면에서 제어할 수 있습니다. 재생 알림을 누르면 **지금 재생**으로 돌아옵니다. |
| 화면 속 화면(PiP) | 영상 또는 자막이 있는 오디오를 작은 창에 띄울 수 있습니다. 오디오는 재생 화면에서 PiP 버튼으로 직접 열 수도 있습니다. PiP와 PiP 자막은 설정에서 조절합니다. |
| 썸네일 | 음원 폴더에서 시작해 상위 폴더로 한 단계씩 올라가며 각 범위의 하위 폴더까지 검색합니다. 같은 음원 폴더 내 곡은 한 번 선택한 이미지 폴더를 공유합니다. 음원을 길게 눌러 여러 곡의 표지를 한 번에 바꿀 수도 있습니다. |

### 자막

음원과 같은 폴더에 파일 이름이 일치하는 자막을 놓으면 자동으로 연결됩니다. 예를 들어 `lecture.mp3` 옆에 `lecture.vtt` 또는 `lecture.txt`를 둡니다. TXT는 `[00:12.50] 자막 문장`처럼 시간이 붙은 형식을 지원합니다.

- **지금 재생**의 자막 버튼으로 파일을 직접 선택하거나 교체할 수 있습니다.
- 자막 목록 버튼 **≡**을 누르면 전체 자막을 볼 수 있고, 원하는 줄을 누르면 그 시점으로 이동합니다.
- **설정**에서 글자 크기를 조절하거나 미리보기에서 자막을 끌어 위치를 바꿀 수 있습니다.

### 이름 번역

**설정 → 음원 표시 → 이름 자동 번역**을 켜면 곡 제목, 파일명, 폴더명이 한국어로 표시됩니다. 원본 파일의 이름과 경로는 그대로입니다. 이름 옆 **ⓘ**에서 전체 이름을 확인하거나 재번역·직접 수정을 할 수 있습니다.

번역은 휴대폰에서 처리하며 번역 모델을 처음 내려받을 때 인터넷 연결이 필요합니다. **휴대폰 AI 번역**을 사용하면 [Wave 전용 모델](https://huggingface.co/litert-community/Hy-MT3-1.8B) 또는 기기에서 지원하는 Gemini Nano를 이용할 수 있습니다. Wave 전용 모델은 약 1.83GB이며 여유 공간 4GB가 필요합니다.

### 설정 백업

**설정 → 백업·복원**에서 JSON으로 설정과 폴더 태그, 즐겨찾기, 이어 듣기 위치, 수동 썸네일 연결 등을 저장할 수 있습니다. 새 휴대폰에서는 원본 음원·자막·이미지 파일을 옮기고 **폴더 → ＋ 추가**에서 접근 권한을 다시 부여하세요.

## 소스 코드 빌드

1. `settings.gradle.kts`가 있는 프로젝트 폴더를 Android Studio에서 엽니다.
2. Android Studio의 SDK Manager에서 Android SDK 37.1을 설치하고 Gradle 동기화를 완료합니다.
3. 실행 대상에서 **app**과 연결된 ARM64 Android 기기를 선택하고 **Run**을 누릅니다.

Windows에서 테스트와 디버그 APK 빌드를 실행할 수도 있습니다.

```powershell
.\gradlew.bat :app:testDebugUnitTest :app:assembleDebug
```

디버그 APK는 `app/build/outputs/apk/debug/app-debug.apk`에 생성됩니다. 배포용 APK는 Windows에서 `tools/Build-WaveRelease.ps1`로 빌드합니다. 첫 배포에만 `-InitializeSigningKey`를 사용하고, 이후 업데이트에는 기존 키를 사용하세요. 서명 키와 비밀번호는 별도로 보관해야 합니다.

기존 디버그 설치를 다른 PC에서 업데이트하려면 같은 디버그 키가 필요합니다. `:app:assembleDebug`에 `-PwaveUpdateKeystore=<기존 키 파일 경로>`를 넘겨 사용할 수 있습니다.

### 코드 구조

| 경로 | 역할 |
| --- | --- |
| `app/src/main/java/com/example/audioplayer/data` | 폴더 스캔, 썸네일 탐색, 자막 파싱, 번역 및 캐시 |
| `app/src/main/java/com/example/audioplayer/playback` | Media3 플레이어, 백그라운드 재생, 알림 |
| `app/src/main/java/com/example/audioplayer/ui` | 폴더 탐색, 재생 및 설정 화면 |

## 라이선스

Wave의 소스 코드는 [MIT 라이선스](LICENSE)로 공개됩니다. 외부 라이브러리와 번역 모델에는 각각의 라이선스가 적용됩니다.

## English summary

Wave is a folder-based player for local audio and video on ARM64 devices running Android 8.0 or later. The interface is currently in Korean. Features include automatic subtitle matching, folder-based playback queues, background playback, picture-in-picture, cover art, and folder tags.

Install the ARM64 APK from [GitHub Releases][wave-releases]. Open the **폴더** (Folders) tab, tap **＋ 추가** (Add), and select a media folder. Place `lecture.vtt` or a timestamped `lecture.txt` beside `lecture.mp3` to load the subtitles automatically. To build from source, open the project in Android Studio, sync Gradle, and run the **app** configuration.

[wave-releases]: https://github.com/alphasnas/wave-android/releases/latest
