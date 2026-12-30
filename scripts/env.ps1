# 이 창에서만 쓰는 개발 도구 경로. 사용: . .\scripts\env.ps1
$root = 'C:\Android'
$env:JAVA_HOME = "$root\jdk-17"
$env:ANDROID_HOME = "$root\sdk"
$env:ANDROID_USER_HOME = "$root\user-home"
$env:GRADLE_USER_HOME = "$root\gradle\home"
$env:TEMP = "$root\tmp"
$env:TMP = "$root\tmp"
$env:Path = "$env:JAVA_HOME\bin;$root\sdk\platform-tools;$root\gradle\gradle-9.6.0\bin;$env:Path"
