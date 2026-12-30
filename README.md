<p align="center"><img src="docs/icon.png" width="96" alt="MediaTranscriber"></p>

# MediaTranscriber (Android)

영상 주소를 넣으면 말소리를 텍스트(TXT)로 바꿔 주는 안드로이드 앱입니다.
Windows 앱 [MediaTranscriber](https://github.com/sehwan03/MediaTranscriber)의 모바일 버전입니다.

## 다운로드

**[MediaTranscriber.apk 받기](https://github.com/sehwan03/MediaTranscriberAndroid/releases/latest/download/MediaTranscriber.apk)** (약 60 MB) · [모든 버전](https://github.com/sehwan03/MediaTranscriberAndroid/releases)

- Android 8.0 이상, 64비트(arm64) 휴대폰·태블릿
- Google 계정 필요 (본인의 Google Colab 에서 변환합니다)

받은 파일을 열고, 안내가 나오면 「출처를 알 수 없는 앱」 설치를 허용하세요.
새 버전은 기존 앱 위에 그대로 설치하면 됩니다. 로그인도 유지됩니다.

파일이 온전한지는 릴리즈의 `SHA256SUMS.txt` 와 비교해 확인할 수 있습니다.
서명 인증서 SHA-256: `d3a8cdb3477f4ddc687c48e9e3f4d91e840006391aa7d5b2f9029d6994fc658f`

## 사용법

1. 영상 주소를 붙여넣거나 다른 앱에서 「공유」로 보냅니다. 주소가 아닌 글은 Google 에서 검색합니다.
2. 「영상 찾기」 → 찾은 영상 중 하나를 고릅니다.
3. 처음 한 번만 Google 에 로그인합니다. 나머지는 앱이 합니다.
4. 텍스트를 보고 복사하거나 TXT 로 저장합니다.

다른 앱을 쓰거나 화면을 꺼도 변환은 계속됩니다.

**로그인해야 볼 수 있는 강의**는 「브라우저로 열기」로 열어 로그인하고 재생한 뒤 「영상 가져오기」를 누르세요.

## 알아둘 점

- 무료 Colab 은 GPU 사용량에 제한이 있습니다. 「Colab 사용량 초과」가 나오면 나중에 다시 시도하세요. 언제 풀리는지는 Google 이 공개하지 않습니다.
- Windows 앱과 같은 노트북을 쓰므로, 같은 계정으로 동시에 변환하지 마세요.
- DRM 영상과 실시간 방송은 지원하지 않습니다.
- 본인에게 접근 권한이 있는 영상에만 사용하세요.

## 개인정보

- 동의하면 영상의 **음성만** 추출해 본인의 Google Colab 으로 보냅니다. 개발자의 서버는 없습니다.
- 앱이 [공개된 노트북](https://github.com/sehwan03/MediaTranscriber/blob/57b5fc239d0d18d779505619dc7b8580f4a7dfe2/colab/MediaTranscriber.ipynb)을 대신 실행하고, 그 노트북에 대한 Google 의 경고 창만 대신 확인합니다. 다른 창은 직접 판단하도록 보여줍니다.
- 로그인 정보는 기기에만 있고, 앱을 지우면 함께 지워집니다.
- 기기에 만든 임시 음성은 완료·실패·취소 때 모두 지웁니다. 마지막 결과는 「새 변환」을 누를 때까지 앱에 남습니다.

## 소스에서 빌드

JDK 17 과 Android SDK 37 이 필요합니다.

```
gradlew :app:assembleDebug
gradlew :app:testDebugUnitTest
```

`scripts/env.ps1` 과 `scripts/sign.ps1` 은 도구와 서명 키가 `C:\Android` 에 있을 때 쓰는 Windows 용 스크립트입니다. 서명 키는 저장소에 없습니다.

## 라이선스

[GPL-3.0](LICENSE). 사용한 오픈 소스는 [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md)에 있습니다.
