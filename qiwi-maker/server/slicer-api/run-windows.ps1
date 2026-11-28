<#
.SYNOPSIS
  QIWI slice-api no Windows, sem Docker: cria o ambiente Python, acha o OrcaSlicer e inicia o servidor.

.DESCRIPTION
  Uso (PowerShell, dentro da pasta qiwi-maker\server\slicer-api):

    powershell -ExecutionPolicy Bypass -File .\run-windows.ps1              # só neste PC (127.0.0.1)
    powershell -ExecutionPolicy Bypass -File .\run-windows.ps1 -Lan         # celular na mesma rede Wi-Fi
    powershell -ExecutionPolicy Bypass -File .\run-windows.ps1 -Pair        # mostra código de pareamento
    powershell -ExecutionPolicy Bypass -File .\run-windows.ps1 -Profiles    # mostra perfis/presets Q2

  O servidor NUNCA envia nada à impressora. Nunca faça port-forward desta porta no roteador.

.PARAMETER OrcaPath
  Caminho do orca-slicer.exe (instalado ou portable). Padrão: procura nos lugares comuns.
.PARAMETER Lan
  Escuta em 0.0.0.0 (todas as interfaces) para o celular alcançar. Sem isso: só 127.0.0.1.
.PARAMETER Port
  Porta TCP (padrão 8787).
.PARAMETER OpenFirewall
  Cria (como administrador) uma regra no Firewall do Windows liberando a porta SÓ em redes Privadas.
#>
[CmdletBinding()]
param(
    [string]$OrcaPath = "",
    [switch]$Lan,
    [int]$Port = 8787,
    [switch]$Pair,
    [switch]$Profiles,
    [switch]$OpenFirewall,
    [string]$DataDir = ""
)

$ErrorActionPreference = "Stop"
Set-Location -LiteralPath $PSScriptRoot
$env:PYTHONUTF8 = "1"
$env:PYTHONIOENCODING = "utf-8"

function Write-Step([string]$text) { Write-Host "==> $text" -ForegroundColor Cyan }
function Fail([string]$text) { Write-Host "ERRO: $text" -ForegroundColor Red; exit 1 }

# ------------------------------------------------------------------ Python 3.12+
function Find-Python {
    # Devolve o comando como texto ("py -3.12", "python"...), ou $null.
    foreach ($candidate in @("py -3.13", "py -3.12", "python", "python3")) {
        $parts = $candidate.Split(" ")
        if (-not (Get-Command $parts[0] -ErrorAction SilentlyContinue)) { continue }
        $pyArgs = @($parts | Select-Object -Skip 1)
        try {
            $ok = & $parts[0] @pyArgs -c "import sys; print(int(sys.version_info >= (3, 12)))" 2>$null
            if ("$ok".Trim() -eq "1") { return $candidate }
        } catch { }
    }
    return $null
}

$venv = Join-Path $PSScriptRoot ".venv-windows"
$venvPython = Join-Path $venv "Scripts\python.exe"
if (-not (Test-Path $venvPython)) {
    $py = Find-Python
    if ($null -eq $py) {
        Fail "Python 3.12 ou mais novo não encontrado. Instale em https://www.python.org/downloads/windows/ (marque 'Add python.exe to PATH') e rode de novo."
    }
    Write-Step "Criando ambiente Python em $venv (com $py)"
    $parts = $py.Split(" ")
    $pyArgs = @($parts | Select-Object -Skip 1)
    & $parts[0] @pyArgs -m venv $venv
    if ($LASTEXITCODE -ne 0) { Fail "não consegui criar o ambiente Python" }
}

$req = Join-Path $PSScriptRoot "requirements.txt"
$stamp = Join-Path $venv "requirements.sha256"
$reqHash = (Get-FileHash -Algorithm SHA256 $req).Hash
if (-not (Test-Path $stamp) -or (Get-Content $stamp -Raw).Trim() -ne $reqHash) {
    Write-Step "Instalando dependências (só na primeira vez ou quando mudarem)"
    & $venvPython -m pip install --disable-pip-version-check -q -r $req
    if ($LASTEXITCODE -ne 0) { Fail "pip install falhou (sem internet?)" }
    Set-Content -Path $stamp -Value $reqHash
}

# ------------------------------------------------------------------ OrcaSlicer
if (-not $OrcaPath) { $OrcaPath = $env:QIWI_SLICER_ORCA_BINARY }
if (-not $OrcaPath) {
    $guesses = @(
        (Join-Path $env:ProgramFiles "OrcaSlicer\orca-slicer.exe"),
        (Join-Path ${env:ProgramFiles(x86)} "OrcaSlicer\orca-slicer.exe"),
        (Join-Path $env:LOCALAPPDATA "Programs\OrcaSlicer\orca-slicer.exe"),
        (Join-Path $PSScriptRoot "OrcaSlicer\orca-slicer.exe")
    )
    foreach ($g in $guesses) { if ($g -and (Test-Path $g)) { $OrcaPath = $g; break } }
}
if (-not $OrcaPath -or -not (Test-Path $OrcaPath)) {
    Fail ("orca-slicer.exe não encontrado. Instale o OrcaSlicer 2.4.2 (https://github.com/OrcaSlicer/OrcaSlicer/releases) " +
          "ou descompacte a versão portable em .\OrcaSlicer\, ou rode com -OrcaPath 'C:\caminho\orca-slicer.exe'.")
}
$OrcaPath = (Resolve-Path $OrcaPath).Path
$resources = Join-Path (Split-Path $OrcaPath -Parent) "resources\profiles"
if (-not (Test-Path (Join-Path $resources "Qidi.json"))) {
    Write-Host "AVISO: $resources\Qidi.json não existe; o perfil Q2 automático não será gerado." -ForegroundColor Yellow
}
$version = (Get-Item $OrcaPath).VersionInfo.ProductVersion
if ($version -match '(\d+)\.(\d+)\.(\d+)') {
    $version = "{0}.{1}.{2}" -f [int]$Matches[1], [int]$Matches[2], [int]$Matches[3]   # "02.04.02" -> "2.4.2"
} else { $version = "" }

if (-not $DataDir) { $DataDir = Join-Path $env:LOCALAPPDATA "QIWI\slicer" }
New-Item -ItemType Directory -Force -Path $DataDir | Out-Null

$env:QIWI_SLICER_ENGINE = "orca"
$env:QIWI_SLICER_ORCA_BINARY = $OrcaPath
if ($version) { $env:QIWI_SLICER_ORCA_VERSION = $version }
$env:QIWI_SLICER_DATA_DIR = $DataDir
$env:QIWI_SLICER_PROFILES_DIR = Join-Path $PSScriptRoot "profiles"

Write-Host "OrcaSlicer: $OrcaPath (versão $(if ($version) { $version } else { 'desconhecida' }))"
Write-Host "Dados:      $DataDir"

if ($Profiles) {
    & $venvPython -m slice_api profiles
    exit $LASTEXITCODE
}
if ($Pair) {
    & $venvPython -m slice_api pair --port $Port
    exit $LASTEXITCODE
}

# ------------------------------------------------------------------ rede
$bindHost = "127.0.0.1"
$extra = @()
if ($Lan) {
    $bindHost = "0.0.0.0"
    $extra = @("--allow-lan")
    try {
        $public = Get-NetConnectionProfile | Where-Object { $_.NetworkCategory -eq "Public" }
        if ($public) {
            Write-Host ("AVISO: a rede '" + ($public.Name -join ", ") + "' está como PÚBLICA no Windows. " +
                        "Em Configurações > Rede, marque a rede de casa como PRIVADA.") -ForegroundColor Yellow
        }
    } catch { }
    $ruleName = "QIWI slicer (porta $Port, rede privada)"
    if ($OpenFirewall) {
        $isAdmin = ([Security.Principal.WindowsPrincipal][Security.Principal.WindowsIdentity]::GetCurrent()).IsInRole(
            [Security.Principal.WindowsBuiltInRole]::Administrator)
        if (-not $isAdmin) { Fail "-OpenFirewall precisa do PowerShell 'Executar como administrador'." }
        if (-not (Get-NetFirewallRule -DisplayName $ruleName -ErrorAction SilentlyContinue)) {
            New-NetFirewallRule -DisplayName $ruleName -Direction Inbound -Protocol TCP -LocalPort $Port `
                -Profile Private -Action Allow | Out-Null
            Write-Step "Regra de firewall criada: $ruleName"
        }
    } elseif (-not (Get-NetFirewallRule -DisplayName $ruleName -ErrorAction SilentlyContinue)) {
        Write-Host "Se o celular não conectar, libere a porta (uma vez, como administrador):" -ForegroundColor Yellow
        Write-Host "  powershell -ExecutionPolicy Bypass -File .\run-windows.ps1 -Lan -OpenFirewall" -ForegroundColor Yellow
    }
    Write-Host "Nunca faça port-forward desta porta no roteador." -ForegroundColor Yellow
}

Write-Step "Iniciando servidor (Ctrl+C para parar). Em outra janela: .\run-windows.ps1 -Pair"
& $venvPython -m slice_api serve --host $bindHost --port $Port @extra
exit $LASTEXITCODE
