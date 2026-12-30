# 배포용 APK 에 서명한다. 비밀번호는 직접 입력하고 어디에도 저장하지 않는다.
# 키는 저장소 밖(C:\Android\keys)에 둔다. 잃어버리면 기존 설치 위에 업데이트할 수 없다.
$ErrorActionPreference = 'Stop'
$repo = Split-Path $PSScriptRoot
. "$PSScriptRoot\env.ps1"
$key = 'C:\Android\keys\mediatranscriber.jks'
$in = "$repo\app\build\outputs\apk\release\app-release-unsigned.apk"
$out = "$repo\dist\MediaTranscriber.apk"
$tools = 'C:\Android\sdk\build-tools\36.0.0'
if (-not (Test-Path $in)) { throw '먼저 gradle :app:assembleRelease 를 실행하세요' }
if (-not (Test-Path $key)) {
    New-Item -ItemType Directory -Force (Split-Path $key) | Out-Null
    Write-Host '새 서명 키를 만듭니다. 비밀번호를 정해 두 번 입력하세요 (6자 이상, 화면에 안 보임).' -ForegroundColor Cyan
    & C:\Android\jdk-17\bin\keytool.exe -genkeypair -keystore $key -storetype PKCS12 -alias mediatranscriber -keyalg RSA -keysize 4096 -validity 10950 -dname 'CN=sehwan03'
    if ($LASTEXITCODE -or -not (Test-Path $key)) { throw '키를 만들지 못했습니다' }
}
New-Item -ItemType Directory -Force (Split-Path $out) | Out-Null
$tmp = "$out.tmp"
& "$tools\zipalign.exe" -f -P 16 4 $in $tmp
if ($LASTEXITCODE) { throw 'zipalign 실패' }
Write-Host '서명합니다. 키 비밀번호를 입력하세요.' -ForegroundColor Cyan
& "$tools\apksigner.bat" sign --ks $key --ks-key-alias mediatranscriber --v4-signing-enabled false --out $out $tmp
$code = $LASTEXITCODE
Remove-Item $tmp -ErrorAction SilentlyContinue
if ($code) { throw '서명 실패' }
& "$tools\apksigner.bat" verify --min-sdk-version 26 $out
if ($LASTEXITCODE) { throw '서명 확인 실패' }
Write-Host "완료: $out" -ForegroundColor Green
