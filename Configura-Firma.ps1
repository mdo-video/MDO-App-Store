# Run on Windows; requires gh and keytool. No signing material is committed.
$ErrorActionPreference = 'Stop'
$repo = 'mdo-video/MDO-App-Store'
function Check-Exit($message) { if ($LASTEXITCODE -ne 0) { throw $message } }
foreach ($cmd in @('gh','keytool')) { if (-not (Get-Command $cmd -ErrorAction SilentlyContinue)) { throw "Installa $cmd prima di continuare." } }
gh auth status; Check-Exit 'Esegui gh auth login prima di pubblicare.'
$login = gh api user --jq '.login'; Check-Exit 'Account GitHub non disponibile.'
if ($login.Trim() -ne 'mdo-video') { throw 'Usa il tuo account mdo-video.' }
$secureDir = Join-Path $env:LOCALAPPDATA 'MDO-App-Store-signing'
New-Item -ItemType Directory -Force $secureDir | Out-Null
$keyPath = Join-Path $secureDir 'mdostore.p12'
$passPath = Join-Path $secureDir 'mdostore.password'
if ((Test-Path $keyPath) -xor (Test-Path $passPath)) { throw 'Backup firma incompleto: non genero una nuova chiave.' }
if (-not (Test-Path $keyPath)) {
    $existing = gh release list -R $repo --limit 20 --json tagName --jq '.[].tagName'
    Check-Exit 'Impossibile verificare le release.'
    if ($existing -match '^v1\.0\.') { throw 'Esiste gia una release. Recupera la firma originale; non crearne una nuova.' }
    $secrets = gh secret list -R $repo --json name --jq '.[].name'; Check-Exit 'Impossibile verificare i segreti.'
    if ($secrets -match 'MDO_STORE_KEY_') { throw 'Firma gia configurata. Recupera i file originali.' }
    $bytes = New-Object byte[] 24
    $rng=[System.Security.Cryptography.RandomNumberGenerator]::Create()
    $rng.GetBytes($bytes); $rng.Dispose()
    $password=[Convert]::ToBase64String($bytes).Replace('+','A').Replace('/','B')
    keytool -genkeypair -storetype PKCS12 -keystore $keyPath -storepass $password -keypass $password -alias mdostore -keyalg RSA -keysize 3072 -validity 10000 -dname 'CN=MDO App Store,O=MDO,C=IT'
    Check-Exit 'Creazione firma fallita.'
    Set-Content -Path $passPath -Value $password -NoNewline
} else { $password = (Get-Content $passPath -Raw).Trim() }
[Convert]::ToBase64String([IO.File]::ReadAllBytes($keyPath)) | gh secret set MDO_STORE_KEY_BASE64 -R $repo
Check-Exit 'Salvataggio firma fallito.'
$password | gh secret set MDO_STORE_KEY_PASSWORD -R $repo
Check-Exit 'Salvataggio password fallito.'
gh workflow run release.yml -R $repo --ref main
Check-Exit 'Avvio release fallito.'
Write-Host "Firma salvata fuori dal repository: $secureDir. Conserva una copia sicura di entrambi i file."
Start-Process "https://github.com/$repo/actions"
