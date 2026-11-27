param(
    [string]$JdkHome = "D:\AndroidTools\jdk17",
    [string]$SdkHome = "D:\AndroidTools\sdk",
    [string]$Notes = "Cải thiện độ ổn định, thêm lưu thủ công và tự cập nhật trực tiếp trong ứng dụng.",
    [switch]$Publish
)

$ErrorActionPreference = "Stop"
$env:JAVA_HOME = $JdkHome
$env:ANDROID_HOME = $SdkHome

$buildGradle = Get-Content "app\build.gradle.kts" -Raw
$versionCode = ([regex]::Match($buildGradle, 'versionCode\s*=\s*(\d+)')).Groups[1].Value
$versionName = ([regex]::Match($buildGradle, 'versionName\s*=\s*"([^"]+)"')).Groups[1].Value
if (-not $versionCode -or -not $versionName) {
    throw "Không đọc được versionCode / versionName trong app/build.gradle.kts"
}

$root = (Get-Location).Path
$needsSubst = $root -match '[^\x00-\x7F]'
if ($needsSubst) {
    $drv = @('V:','W:','X:','Y:','Z:') | Where-Object { -not (Test-Path $_) } | Select-Object -First 1
    if (-not $drv) { throw "Không còn ổ đĩa ảo trống để ánh xạ tạm." }
    subst $drv $root
    try {
        cmd /c "cd /d $drv\ && gradlew.bat assembleRelease --max-workers=1 --console=plain --no-daemon"
        if ($LASTEXITCODE -ne 0) { throw "Build assembleRelease thất bại." }
    } finally {
        subst $drv /D
    }
} else {
    .\gradlew.bat assembleRelease --max-workers=1 --console=plain --no-daemon
    if ($LASTEXITCODE -ne 0) { throw "Build assembleRelease thất bại." }
}

$apkSource = "app\build\outputs\apk\release\app-release.apk"
if (-not (Test-Path $apkSource)) { throw "Không tìm thấy $apkSource" }

New-Item -ItemType Directory -Force -Path "dist" | Out-Null
$apkTarget = "dist\SoMay.apk"
Copy-Item $apkSource $apkTarget -Force

$hash = (Get-FileHash $apkTarget -Algorithm SHA256).Hash.ToLowerInvariant()
$gradleProps = Get-Content "gradle.properties" -Raw
$feedMatch = [regex]::Match($gradleProps, 'somay\.updateUrl\s*=\s*(.+)')
$feedUrl = if ($feedMatch.Success) { $feedMatch.Groups[1].Value.Trim() } else { "https://github.com/IMizuto/SoMay/releases/latest/download/version.json" }
$apkUrl = $feedUrl -replace '/version\.json$', '/SoMay.apk'

$manifest = [ordered]@{
    versionCode = [int]$versionCode
    versionName = $versionName
    apkUrl      = $apkUrl
    sha256      = $hash
    notes       = $Notes
} | ConvertTo-Json -Depth 3

$versionFile = Join-Path $root "dist\version.json"
$utf8NoBom = New-Object System.Text.UTF8Encoding($false)
[System.IO.File]::WriteAllText($versionFile, $manifest, $utf8NoBom)

Write-Output "=== ĐÃ ĐÓNG GÓI BẢN PHÁT HÀNH ==="
Write-Output "Phiên bản: $versionName (code $versionCode)"
Write-Output "APK: $apkTarget ($((Get-Item $apkTarget).Length) bytes)"
Write-Output "SHA-256: $hash"
Write-Output "Manifest: dist\version.json"

if ($Publish) {
    $repoMatch = [regex]::Match($feedUrl, 'github\.com/([^/]+/[^/]+)/releases/')
    $repoSlug = if ($repoMatch.Success) { $repoMatch.Groups[1].Value } else { "IMizuto/SoMay" }
    $tag = "v$versionName"

    $tmp = Join-Path $env:TEMP "git_cred_in.txt"
    [System.IO.File]::WriteAllText($tmp, "protocol=https`nhost=github.com`n`n", $utf8NoBom)
    $out = cmd /c "git credential fill < `"$tmp`""
    Remove-Item -Force $tmp -ErrorAction SilentlyContinue
    $token = (($out -split "`r?`n") | Where-Object { $_ -match '^password=' }) -replace '^password=',''
    if (-not $token) { throw "Không lấy được GitHub token từ Git Credential Manager." }

    $headers = @{
        Authorization          = "Bearer $token"
        Accept                 = "application/vnd.github+json"
        "User-Agent"           = "SoMay-Publisher"
        "X-GitHub-Api-Version" = "2022-11-28"
    }

    $rel = $null
    try {
        $rel = Invoke-RestMethod -Method Get -Uri "https://api.github.com/repos/$repoSlug/releases/tags/$tag" -Headers $headers
    } catch {}

    $bodyJson = (@{
        tag_name   = $tag
        name       = "Sổ May $versionName"
        body       = "$Notes`n`n- Mã phiên bản: `$versionCode`n- SHA-256: ``$hash``"
        draft      = $false
        prerelease = $false
    } | ConvertTo-Json -Compress)
    $bodyBytes = $utf8NoBom.GetBytes($bodyJson)

    if ($rel) {
        $rel = Invoke-RestMethod -Method Patch -Uri "https://api.github.com/repos/$repoSlug/releases/$($rel.id)" -Headers $headers -ContentType "application/json; charset=utf-8" -Body $bodyBytes
        foreach ($asset in $rel.assets) {
            if ($asset.name -in @("SoMay.apk", "version.json")) {
                Invoke-RestMethod -Method Delete -Uri "https://api.github.com/repos/$repoSlug/releases/assets/$($asset.id)" -Headers $headers | Out-Null
            }
        }
    } else {
        $rel = Invoke-RestMethod -Method Post -Uri "https://api.github.com/repos/$repoSlug/releases" -Headers $headers -ContentType "application/json; charset=utf-8" -Body $bodyBytes
    }

    $uploadBase = ($rel.upload_url -replace '\{\?name,label\}$', '')
    Write-Output "Đang tải SoMay.apk lên GitHub Release $tag..."
    Invoke-RestMethod -Method Post -Uri "${uploadBase}?name=SoMay.apk" -Headers $headers -ContentType "application/vnd.android.package-archive" -InFile (Join-Path $root $apkTarget) | Out-Null
    Write-Output "Đang tải version.json lên GitHub Release $tag..."
    Invoke-RestMethod -Method Post -Uri "${uploadBase}?name=version.json" -Headers $headers -ContentType "application/json" -InFile $versionFile | Out-Null
    Write-Output "=== ĐÃ PHÁT HÀNH LÊN GITHUB: $($rel.html_url) ==="
}
