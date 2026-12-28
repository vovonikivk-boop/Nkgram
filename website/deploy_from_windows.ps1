<#
.SYNOPSIS
    NKgram — заливка сайта на сервер и развёртывание одной командой.

.DESCRIPTION
    Копирует файлы сайта из папки website/ в /var/www/nkgram-site на сервере
    и запускает deploy_site.sh (права + nginx + проверки).

.PARAMETER Port
    SSH-порт сервера (по умолчанию 22). Если SSH на 2222 — укажите -Port 2222.

.PARAMETER UseArchive
    Заливать одним tar-архивом (меньше соединений и вводов пароля).

.EXAMPLE
    .\deploy_from_windows.ps1
    .\deploy_from_windows.ps1 -Port 2222
    .\deploy_from_windows.ps1 -Port 2222 -UseArchive
    .\deploy_from_windows.ps1 -Key "$HOME\.ssh\id_ed25519" -Port 2222
    .\deploy_from_windows.ps1 -SkipDeploy

.NOTES
    Нужны ssh, scp и tar в PATH (Windows 10/11: компонент «Клиент OpenSSH»).
#>

[CmdletBinding()]
param(
    [string]$Server  = "bynkzq.ru",
    [int]$Port       = 22,
    [string]$User    = "root",
    [string]$Key     = "",
    [string]$SiteDir = "/var/www/nkgram-site",
    [string]$Domain  = "bynkzq.ru",
    [switch]$UseArchive,
    [switch]$SkipDeploy
)

$ErrorActionPreference = "Stop"

function Write-Step($text) {
    Write-Host ""
    Write-Host "==> $text" -ForegroundColor Magenta
}

function Fatal($text) {
    Write-Host "ОШИБКА: $text" -ForegroundColor Red
    exit 1
}

# ------------------------------- проверки -----------------------------------

$source = $PSScriptRoot
if (-not (Test-Path (Join-Path $source "index.html"))) {
    Fatal "рядом со скриптом нет index.html (ожидался каталог website/)."
}

foreach ($cmd in @("ssh", "scp")) {
    if (-not (Get-Command $cmd -ErrorAction SilentlyContinue)) {
        Fatal "не найден '$cmd'. Включите компонент Windows «Клиент OpenSSH»."
    }
}

$target = "$User@$Server"

$keyArgs = @()
if ($Key) {
    if (-not (Test-Path $Key)) { Fatal "ключ не найден: $Key" }
    $keyArgs = @("-i", $Key)
}

$sshArgs = @("-p", "$Port") + $keyArgs + @("-o", "StrictHostKeyChecking=accept-new")
$scpArgs = @("-P", "$Port") + $keyArgs + @("-o", "StrictHostKeyChecking=accept-new")

$keyNote = if ($keyArgs.Count) { ", ключ: $Key" } else { "" }
Write-Host "Сервер: $target (порт $Port)$keyNote" -ForegroundColor DarkGray

# ------------------------------- ssh-проверка -------------------------------

Write-Step "Проверяю SSH-доступ к $target"
$probe = & ssh @sshArgs $target "echo ok" 2>&1
if ($LASTEXITCODE -ne 0) {
    Write-Host ($probe | Out-String) -ForegroundColor DarkYellow
    Write-Host ""
    Write-Host "Что проверить:" -ForegroundColor Yellow
    Write-Host "  1) порт: если SSH на 2222 — повторите с  -Port 2222"
    Write-Host "  2) пароль и логин пользователя $User"
    Write-Host "  3) если в ответе есть 'Authentications that can continue: publickey' —"
    Write-Host "     вход по паролю для root запрещён, нужен ключ:"
    Write-Host "        ssh-keygen -t ed25519 -f `$HOME\.ssh\nkgram"
    Write-Host "     публичный ключ добавить в /root/.ssh/authorized_keys (панель сервера), затем:"
    Write-Host "        .\deploy_from_windows.ps1 -Port $Port -Key `$HOME\.ssh\nkgram"
    Write-Host "  4) или зайти под обычным пользователем и запустить деплой вручную:"
    Write-Host "        ssh -p $Port <user>@$Server"
    Write-Host "        sudo bash $SiteDir/deploy_site.sh"
    Fatal "SSH-аутентификация не прошла."
}
Write-Host "SSH OK" -ForegroundColor Green

# ------------------------------- заливка ------------------------------------

$files = @("index.html", "style.css", "script.js", "logo.png", "robots.txt",
           "deploy_site.sh", "nginx-nkgram.conf") |
    ForEach-Object { Join-Path $source $_ } |
    Where-Object { Test-Path $_ }

if ($files.Count -eq 0) { Fatal "нечего заливать: файлы сайта не найдены." }

if ($UseArchive) {
    if (-not (Get-Command tar -ErrorAction SilentlyContinue)) {
        Fatal "нет tar. Уберите -UseArchive (заливка пойдёт пофайлово)."
    }
    $archive = Join-Path $env:TEMP "nkgram-site.tgz"
    $names = $files | ForEach-Object { Split-Path $_ -Leaf }

    Write-Step "Собираю архив и заливаю его"
    & tar -czf $archive -C $source @names
    if ($LASTEXITCODE -ne 0) { Fatal "tar завершился с ошибкой." }

    & scp @scpArgs $archive "${target}:/tmp/nkgram-site.tgz"
    if ($LASTEXITCODE -ne 0) { Fatal "scp завершился с ошибкой." }

    & ssh @sshArgs $target "mkdir -p '$SiteDir' && tar -xzf /tmp/nkgram-site.tgz -C '$SiteDir' && rm -f /tmp/nkgram-site.tgz"
    if ($LASTEXITCODE -ne 0) { Fatal "распаковка архива на сервере не удалась." }

    Remove-Item $archive -Force -ErrorAction SilentlyContinue
    Write-Host "Архив залит и распакован: $($files.Count) файлов" -ForegroundColor Green
} else {
    Write-Step "Создаю каталог $SiteDir"
    & ssh @sshArgs $target "mkdir -p '$SiteDir'"
    if ($LASTEXITCODE -ne 0) { Fatal "не удалось создать $SiteDir" }

    Write-Step "Заливаю файлы (scp)"
    & scp @scpArgs @files "${target}:$SiteDir/"
    if ($LASTEXITCODE -ne 0) { Fatal "scp завершился с ошибкой." }
    Write-Host "Файлы залиты: $($files.Count) шт." -ForegroundColor Green
}

if ($SkipDeploy) {
    Write-Host ""
    Write-Host "Готово (без деплоя). Запустить вручную:" -ForegroundColor Green
    Write-Host "    ssh -p $Port $target `"bash $SiteDir/deploy_site.sh`""
    exit 0
}

# ------------------------------- деплой -------------------------------------

Write-Step "Разворачиваю сайт на сервере (nginx)"
& ssh @sshArgs $target "DOMAIN='$Domain' SITE_DIR='$SiteDir' bash '$SiteDir/deploy_site.sh'"
if ($LASTEXITCODE -ne 0) { Fatal "deploy_site.sh завершился с ошибкой (смотрите вывод выше)." }

Write-Host ""
Write-Host "Готово. Сайт: https://$Domain/NKgram/" -ForegroundColor Green
Write-Host "OTA не тронут: https://$Domain/ota/api/v1/ping" -ForegroundColor Green
