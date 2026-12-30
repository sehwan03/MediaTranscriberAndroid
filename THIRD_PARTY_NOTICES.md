# 사용한 외부 구성 요소

MediaTranscriber(안드로이드)는 GPL-3.0 으로 배포한다. 전문은 [LICENSE](LICENSE).

| 구성 요소 | 버전 | 라이선스 | 소스 |
|---|---|---|---|
| youtubedl-android (library, ffmpeg) | 0.18.1 | GPL-3.0 | <https://github.com/yausername/youtubedl-android/tree/0.18.1> |
| FFmpeg (위 라이브러리에 포함, Termux 빌드) | 라이브러리에 포함된 판 | GPL-3.0 (x264·x265 등 포함) | <https://ffmpeg.org/download.html>, 빌드 방법: <https://github.com/yausername/youtubedl-android/blob/0.18.1/BUILD_FFMPEG.md> |
| Python (위 라이브러리에 포함, Termux 빌드) | 3.12 | PSF License | <https://www.python.org/downloads/source/>, 빌드 방법: <https://github.com/yausername/youtubedl-android/blob/0.18.1/BUILD_PYTHON.md> |
| QuickJS (위 라이브러리에 포함) | 라이브러리에 포함된 판 | MIT | <https://bellard.org/quickjs/> |
| yt-dlp (`app/src/main/res/raw/ytdlp`) | 2026.12.12 | Unlicense (포함된 yt-dlp-ejs 는 Unlicense·MIT·ISC) | <https://github.com/yt-dlp/yt-dlp/tree/2026.12.12> |
| AndroidX, Jetpack Compose, Material 3 | `app/build.gradle.kts` 참고 | Apache-2.0 | <https://github.com/androidx/androidx> |
| Kotlin | 2.5.0 | Apache-2.0 | <https://github.com/JetBrains/kotlin> |
| Jackson, Apache Commons (youtubedl-android 가 사용) | 라이브러리가 정한 판 | Apache-2.0 | <https://github.com/FasterXML/jackson>, <https://commons.apache.org> |

변환은 사용자의 Google Colab 에서 [MediaTranscriber 노트북](https://github.com/sehwan03/MediaTranscriber/blob/57b5fc239d0d18d779505619dc7b8580f4a7dfe2/colab/MediaTranscriber.ipynb)을 실행한다.
