param(
    [string]$Server  = "bynkzq.ru",
    [int]$Port       = 2222,
    [string]$User    = "root",
    [string]$SiteDir = "/var/www/nkgram-site",
    [string]$Domain  = "bynkzq.ru"
)

$ErrorActionPreference = "Stop"

$root     = Split-Path -Parent $PSScriptRoot      # C:\Users\NKZQ\Telegram
$site     = $PSScriptRoot                         # C:\Users\NKZQ\Telegram\website
$logo     = Join-Path $root "logo.png"
$logoCopy = Join-Path $site "logo.png"
$archive  = Join-Path $env:TEMP "nkgram-site.tgz"
$target   = "$User@$Server"
$common   = @("-o", "StrictHostKeyChecking=accept-new", "-o", "ConnectTimeout=20")

Write-Host "==> 1/3  Логотип" -ForegroundColor Magenta
if (Test-Path $logo) {
    Copy-Item $logo $logoCopy -Force
    Write-Host "    logo.png на месте" -ForegroundColor Green
} elseif (Test-Path $logoCopy) {
    Write-Host "    использую website\logo.png" -ForegroundColor Green
} else {
    throw "logo.png не найден ни в $root, ни в $site"
}

Write-Host "==> 2/3  Архив website -> $archive" -ForegroundColor Magenta
if (Test-Path $archive) { Remove-Item $archive -Force }
& tar -czf $archive -C $site .
if ($LASTEXITCODE -ne 0 -or -not (Test-Path $archive)) {
    throw "не удалось создать архив"
}
$kb = [math]::Round((Get-Item $archive).Length / 1KB)
Write-Host "    готово: $kb KB" -ForegroundColor Green

Write-Host "==> 3/3  Отправка и деплой на ${target}:${Port}" -ForegroundColor Magenta
Write-Host "    пароль SSH спросится ОДИН раз" -ForegroundColor DarkGray

$remote = "mkdir -p '$SiteDir' && base64 -d > /tmp/nkgram-site.tgz && tar -xzf /tmp/nkgram-site.tgz -C '$SiteDir' && rm -f /tmp/nkgram-site.tgz && DOMAIN='$Domain' SITE_DIR='$SiteDir' bash '$SiteDir/deploy_site.sh'"
$b64 = [Convert]::ToBase64String([System.IO.File]::ReadAllBytes($archive))

$b64 | & ssh -p $Port @common $target $remote
$code = $LASTEXITCODE

if ($code -ne 0) {
    Write-Host ""
    Write-Host "Одна SSH-сессия не сработала - пробую обычный scp" -ForegroundColor Yellow
    & scp -P $Port @common $archive "${target}:/tmp/nkgram-site.tgz"
    if ($LASTEXITCODE -ne 0) {
        Remove-Item $archive -Force -ErrorAction SilentlyContinue
        Write-Host ""
        Write-Host "Не удалось отправить файл." -ForegroundColor Red
        Write-Host "Проверьте пароль и порт: сейчас был порт $Port." -ForegroundColor Yellow
        Write-Host "Запустите с другим портом:" -ForegroundColor Yellow
        Write-Host "    powershell -NoProfile -ExecutionPolicy Bypass -File C:\Users\NKZQ\Telegram\website\deploy_now.ps1 -Port 22"
        Write-Host "    powershell -NoProfile -ExecutionPolicy Bypass -File C:\Users\NKZQ\Telegram\website\deploy_now.ps1 -Port 2222"
        throw "деплой не выполнен (код $code)"
    }
    & ssh -p $Port @common $target $remote
    $code = $LASTEXITCODE
}

Remove-Item $archive -Force -ErrorAction SilentlyContinue

if ($code -ne 0) {
    throw "деплой завершился с ошибкой (код $code), смотрите вывод выше"
}

Write-Host ""
Write-Host "Готово: https://$Domain/NKgram/" -ForegroundColor Green
Write-Host "OTA:     https://$Domain/ota/api/v1/ping" -ForegroundColor Green
