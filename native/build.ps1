$ErrorActionPreference = 'Stop'

$blood = Get-Command blood.exe -CommandType Application -ErrorAction SilentlyContinue
if ($blood) {
    $bloodExe = $blood.Source
} else {
    $bloodExe = Join-Path $env:LOCALAPPDATA 'Programs/Blood/bin/blood.exe'
}
if (-not (Test-Path -LiteralPath $bloodExe -PathType Leaf)) {
    throw 'Blood executable unavailable'
}

$output = Join-Path $PSScriptRoot '../build/native'
New-Item -ItemType Directory -Force $output | Out-Null
$output = (Resolve-Path -LiteralPath $output).Path

function Invoke-Blood {
    & $bloodExe @args
    if ($LASTEXITCODE -ne 0) {
        throw "blood $($args -join ' ') exited with $LASTEXITCODE"
    }
}

Invoke-Blood --version
Push-Location $PSScriptRoot
try {
    $store = Join-Path $output 'abi-store'
    Invoke-Blood --db $store --frozen test --engine native
    Invoke-Blood --db $store --frozen check
    Invoke-Blood --db $store --frozen lint
    Invoke-Blood --db $store --frozen build bloodymod --emit cdylib `
        --emit-header (Join-Path $output 'bloodymod.h') -o (Join-Path $output 'bloodymod.dll')
} finally {
    Pop-Location
}

Push-Location (Join-Path $PSScriptRoot 'probe')
try {
    $store = Join-Path $output 'vulkan-store'
    Invoke-Blood --db $store --frozen test --engine native
    Invoke-Blood --db $store --frozen check
    Invoke-Blood --db $store --frozen lint
    Invoke-Blood --db $store --frozen build vulkan_probe.main -o (Join-Path $output 'vulkan_probe.exe')
    Invoke-Blood --db $store --frozen build vulkan_probe --emit cdylib --rt-prefix bloody_surface `
        --emit-header (Join-Path $output 'bloodymod_surface.h') -o (Join-Path $output 'bloodymod_surface.dll')
} finally {
    Pop-Location
}
