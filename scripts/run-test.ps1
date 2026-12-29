# Windows PowerShell 5.1：保存为带 BOM 的 UTF-8，两个 BAT 入口只含 ASCII。
$ErrorActionPreference = 'Stop'
[Console]::OutputEncoding = [Text.UTF8Encoding]::new($false)
$OutputEncoding = [Console]::OutputEncoding
$root = Split-Path -Parent $PSScriptRoot
Set-Location -LiteralPath $root

# java -version 和 adb 也会在成功时写 stderr。合并显示，按退出码判定结果。
function Capture-Tool($exe, [string[]]$parameters) {
    $ErrorActionPreference = 'Continue'
    & $exe @parameters 2>&1 | ForEach-Object { $_.ToString() }
}

function Find-Jdk {
    $programs = $env:ProgramFiles
    $candidates = @(
        if ($env:JAVA_HOME) { "$($env:JAVA_HOME.Trim('"'))\bin\java.exe" }
        Get-Command java.exe -CommandType Application -All -ErrorAction SilentlyContinue |
            ForEach-Object { $_.Source }
        foreach ($vendor in 'Java','Eclipse Adoptium','Microsoft') {
            Get-ChildItem -LiteralPath "$programs\$vendor" -Filter 'jdk*' -Directory -ErrorAction SilentlyContinue |
                Sort-Object Name -Descending | ForEach-Object { "$($_.FullName)\bin\java.exe" }
        }
        "$programs\Android\Android Studio\jbr\bin\java.exe"
        "$env:LOCALAPPDATA\Programs\Android Studio\jbr\bin\java.exe"
    )
    foreach ($java in $candidates) {
        if (!(Test-Path -LiteralPath $java -PathType Leaf)) { continue }
        # PATH 中可能是 javapath 的转发程序，使用 JVM 自己报告的安装目录。
        $info = (Capture-Tool $java @('-XshowSettings:properties','-version')) -join [char]10
        if ($LASTEXITCODE -ne 0 -or $info -notmatch '(?m)^\s*java\.specification\.version = (\d+)' -or
            [int]$Matches[1] -lt 17) { continue }
        if ($info -match '(?m)^\s*java\.home = (.+)$') {
            $jdk = $Matches[1].Trim()
            if (Test-Path -LiteralPath "$jdk\bin\javac.exe" -PathType Leaf) { return $jdk }
        }
    }
    throw '找不到可用 JDK。请安装 JDK 21 并设置 JAVA_HOME，或安装带 JBR 的 Android Studio。'
}

function Find-Sdk {
    $properties = Join-Path $root 'local.properties'
    $localSdk = $null
    if (Test-Path -LiteralPath $properties) {
        foreach ($line in [IO.File]::ReadAllLines($properties)) {
            if ($line -match '^\s*sdk\.dir\s*[:=]\s*(.+?)\s*$') {
                $localSdk = [regex]::Replace($Matches[1], '\\u([a-fA-F0-9]{4})', {
                    param($m) [char][Convert]::ToInt32($m.Groups[1].Value,16)
                }).Replace('\:',':').Replace('\\','\').Replace('\ ',' ')
            }
        }
    }
    foreach ($path in $env:ANDROID_HOME, $env:ANDROID_SDK_ROOT, $localSdk, "$env:LOCALAPPDATA\Android\Sdk") {
        if (!$path) { continue }
        $path = $path.Trim('"')
        if (!(Test-Path -LiteralPath "$path\platforms\android-36\android.jar" -PathType Leaf) -or
            !(Test-Path -LiteralPath "$path\build-tools\36.1.0\aapt.exe" -PathType Leaf)) { continue }
        $sdk = (Get-Item -LiteralPath $path).FullName
        if (!(Test-Path -LiteralPath $properties)) {
            # Java Properties 要求非 ASCII 字符以 \uXXXX 保存。
            $escaped = [regex]::Replace($sdk.Replace('\','/'), '[^\x20-\x7e]', {
                param($m) '\u{0:x4}' -f [int][char]$m.Value
            })
            Set-Content -LiteralPath $properties -Encoding Ascii -Value "sdk.dir=$escaped"
            Write-Host '已自动生成 local.properties。'
        }
        return $sdk
    }
    throw '找不到完整的 Android SDK。请在 Android Studio 的 SDK 管理器安装 Android 36 和 Build-Tools 36.1.0，并设置 ANDROID_HOME 或 local.properties 的 sdk.dir。'
}

function Run-Gradle($task) {
    Write-Host "正在运行 gradlew.bat $task ..."
    & .\gradlew.bat $task
    if ($LASTEXITCODE -ne 0) { throw "Gradle 任务 $task 失败（退出码 $LASTEXITCODE）。请检查上方日志。" }
}

function Pick-Item($title, [string[]]$items) {
    Write-Host $title
    for ($i=0; $i -lt $items.Count; $i++) { Write-Host "  [$($i+1)] $($items[$i])" }
    $reply = Read-Host '请选择编号'
    $index = 0
    if (![int]::TryParse($reply,[ref]$index) -or $index -lt 1 -or $index -gt $items.Count) {
        throw '选择无效，已取消操作。'
    }
    return $items[$index-1]
}

function Online-Devices {
    $lines = Capture-Tool $adb @('devices','-l')
    if ($LASTEXITCODE -ne 0) { throw "adb 无法列出设备：$lines" }
    foreach ($line in $lines) {
        if ($line -match '^(\S+)\s+device\b') { $line }
        elseif ($line -match '^(\S+)\s+(unauthorized|offline)\b') {
            Write-Host "设备 $($Matches[1]) 未授权或离线，请解锁手机、允许 USB 调试并检查连接。"
        }
    }
}

function Select-Device {
    if (!(Test-Path -LiteralPath $adb -PathType Leaf)) { throw '未找到 adb，请在 SDK 管理器安装 Platform-Tools。' }
    $devices = @(Online-Devices)
    if ($devices.Count) {
        $chosen = $devices[0]
        if ($devices.Count -gt 1) { $chosen = Pick-Item '已连接多台设备，请选择安装目标：' $devices }
        return ($chosen -split '\s+')[0]
    }
    $emulator = "$env:ANDROID_HOME\emulator\emulator.exe"
    if (!(Test-Path -LiteralPath $emulator)) { throw '没有在线设备。请连接已开启 USB 调试的手机，或在 SDK 管理器安装 Android Emulator。' }
    $avds = @(& $emulator -list-avds | Where-Object { $_ -match '^[\w.-]+$' })
    if ($LASTEXITCODE -ne 0 -or !$avds.Count) { throw '没有可用设备。请在 Android Studio 的设备管理器创建模拟器，或连接手机并允许 USB 调试。' }
    $avd = Pick-Item '没有在线设备。请选择要启动的模拟器：' $avds
    Write-Host "正在启动 $avd，最多等待 180 秒 ..."
    Start-Process -FilePath $emulator -ArgumentList @('-avd',$avd)
    $timer = [Diagnostics.Stopwatch]::StartNew()
    while ($timer.Elapsed.TotalSeconds -lt 180) {
        Start-Sleep -Seconds 2
        foreach ($line in Online-Devices) {
            if ($line -notmatch '^(emulator-\d+)\s') { continue }
            $serial = $Matches[1]
            $names = @(Capture-Tool $adb @('-s',$serial,'emu','avd','name'))
            if ($names -notcontains $avd) { continue }
            $boot = Capture-Tool $adb @('-s',$serial,'shell','getprop','sys.boot_completed')
            if ($LASTEXITCODE -eq 0 -and $boot -eq '1') { return $serial }
        }
    }
    throw '模拟器启动超时。请在设备管理器确认它已进入主屏幕，再重新运行。'
}

function Install-Debug {
    Run-Gradle assembleDebug
    $serial = Select-Device
    $package = 'fun.asogi.utatomo.debug'
    Write-Host "正在安装 $package 到 $serial ..."
    $result = Capture-Tool $adb @('-s',$serial,'install','-r','app\build\outputs\apk\debug\app-debug.apk')
    if ($LASTEXITCODE -ne 0 -or $result -notcontains 'Success') {
        if ("$result" -match 'UPDATE_INCOMPATIBLE|INCONSISTENT_CERTIFICATES|signatures? do not match') {
            throw "调试版签名冲突。请使用原调试密钥，或备份后手动处理 $package。不要卸载正式版。"
        }
        throw "安装失败，请检查手机的安装确认与可用空间：$result"
    }
    $launch = Capture-Tool $adb @('-s',$serial,'shell','am','start','-W','-n',"$package/fun.asogi.utatomo.ui.MainActivity")
    if ($LASTEXITCODE -ne 0 -or $launch -notcontains 'Status: ok') { throw "启动主界面失败：$launch" }
    Write-Host "已安装并启动调试版：$launch"
}

try {
    $actions = @('--install','--unit','--device','--release')
    if (!$args.Count) {
        Write-Host @'

  咏伴 · Utatomo Android

  [1] 编译、安装并打开调试版（推荐）
  [2] 运行全部单元测试
  [3] 运行已连接设备的端到端测试
  [4] 构建正式签名安装包 1.0.1
  [0] 退出
'@
        $choice = ([string](Read-Host '请输入编号，回车默认选 1')).Trim()
        if ($choice -eq '0') { exit 0 }
        if (!$choice) { $choice = '1' }
        if ($choice -notmatch '^[1-4]$') { throw '请输入 0 到 4 之间的编号。' }
        $action = $actions[[int]$choice-1]
    } elseif ($args.Count -eq 1 -and $args[0] -in $actions) {
        $action = $args[0]
    } else {
        Write-Host '用法：run-test.bat [--install | --unit | --device | --release]'
        exit 2
    }
    $env:JAVA_HOME = Find-Jdk
    $env:PATH = "$env:JAVA_HOME\bin;$env:PATH"
    $env:ANDROID_HOME = Find-Sdk
    $env:ANDROID_SDK_ROOT = $env:ANDROID_HOME
    $adb = "$env:ANDROID_HOME\platform-tools\adb.exe"
    Write-Host "JDK：$env:JAVA_HOME"
    Write-Host "SDK：$env:ANDROID_HOME"
    if ($action -ne '--install') {
        if (!(Get-Command python.exe -ErrorAction SilentlyContinue)) { throw '请安装 Python 3.11 或更高版本，并将 python 加入 PATH。' }
        & python -c 'import sys; sys.exit(sys.version_info < (3,11))'
        if ($LASTEXITCODE -ne 0) { throw '运行测试或打包需要 Python 3.11 或更高版本。' }
    }
    switch ($action) {
        '--install' { Install-Debug }
        '--unit'    { Run-Gradle testDebugUnitTest }
        '--device'  {
            if (!(Test-Path -LiteralPath $adb) -or !(Online-Devices)) { throw '请先启动模拟器或连接测试手机，安装 Platform-Tools 并允许 USB 调试。' }
            Run-Gradle connectedDebugAndroidTest
        }
        '--release' {
            & python -c 'import cryptography'
            if ($LASTEXITCODE -ne 0) { throw '请先执行 python -m pip install cryptography。' }
            $baseline = 'dist/v1.0.0/Utatomo-1.0.0-android-universal.apk'
            $delta = @()
            if (Test-Path -LiteralPath $baseline -PathType Leaf) { $delta = @('--old', $baseline) }
            & python -X utf8 scripts/build_android_release.py --code 10001 --name 1.0.1 @delta
            if ($LASTEXITCODE -ne 0) { throw '正式版打包失败，请检查上方日志和本机的 .keys/ 备份。' }
        }
    }
    Write-Host '完成。'
    exit 0
} catch {
    Write-Host "错误：$($_.Exception.Message)" -ForegroundColor Red
    exit 1
}
