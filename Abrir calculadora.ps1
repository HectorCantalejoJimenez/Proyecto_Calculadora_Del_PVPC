$ErrorActionPreference = "Stop"
Set-Location $PSScriptRoot

$sourceFiles = Get-ChildItem -Recurse -Filter *.java | ForEach-Object { $_.FullName }
& javac --release 21 -d out $sourceFiles
if ($LASTEXITCODE -ne 0) {
    Write-Host "No se pudo compilar. Comprueba que JDK 21 este instalado y en PATH."
    Read-Host "Pulsa Enter para cerrar"
    exit $LASTEXITCODE
}

if ([string]::IsNullOrWhiteSpace($env:ESIOS_API_TOKEN)) {
    $localConfig = Join-Path $PSScriptRoot "config\local.properties"
    $hasLocalToken = (Test-Path $localConfig) -and (
        Select-String -Path $localConfig `
            -Pattern '^\s*esios\.api\.token\s*=\s*\S' -Quiet)
    if (-not $hasLocalToken) {
        $secureToken = Read-Host "Pega el token de ESIOS y pulsa Enter" -AsSecureString
        if ($secureToken.Length -eq 0) {
            $secureToken.Dispose()
            Write-Host "El token no puede estar vacio."
            Read-Host "Pulsa Enter para cerrar"
            exit 1
        }
        $tokenPointer = [Runtime.InteropServices.Marshal]::SecureStringToBSTR($secureToken)
        try {
            $env:ESIOS_API_TOKEN = [Runtime.InteropServices.Marshal]::PtrToStringBSTR($tokenPointer)
        } finally {
            [Runtime.InteropServices.Marshal]::ZeroFreeBSTR($tokenPointer)
            $secureToken.Dispose()
        }
    }
}

& java -cp out es.dam2.sostenibilidad.pvpc.WebServer
$javaExitCode = $LASTEXITCODE
if ($LASTEXITCODE -ne 0) {
    Read-Host "El servidor se cerro con un error. Pulsa Enter para cerrar"
    exit $javaExitCode
}
