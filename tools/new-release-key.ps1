<#
.SYNOPSIS
    Makes the manager's release key once, the same way as Andito's: a PKCS12 file in the author's private OneDrive,
    a working copy under %USERPROFILE%\.esteemworks\signing, the password in Windows' Credential Manager only.

.DESCRIPTION
    Run by the author, not by a build. Stops if the key exists: a second key would lock every installed copy out of
    its updates. It writes the certificate's SHA-256 into .github/workflows/release.yml (CERT_SHA256) and shows it,
    for Andito's Updates.kt and Laterna's LaternaFamily.java (MANAGER_CERT).

    With -Secrets it also puts the key and its password into this repository's GitHub secrets (SIGNING_KEY,
    KEY_STORE_PASSWORD, KEY_PASSWORD, ALIAS) through the GitHub CLI, from memory; nothing is written to a file.

.EXAMPLE
    .\tools\new-release-key.ps1
    .\tools\new-release-key.ps1 -Secrets
#>
param(
    [string]$Jdk = "$env:LOCALAPPDATA\AndroidTools\jdk17-pkg\jdk-17.0.21.0.2+1",
    [switch]$Secrets
)
$ErrorActionPreference = 'Stop'

$alias = 'apps'
$target = 'EsteemWorks/Apps/release-signing'
$file = 'apps-release.p12'
# The private OneDrive, not the work one: on a PC with both, OneDrive points to the work one.
$private = if ($env:OneDriveConsumer) { $env:OneDriveConsumer } else { Join-Path $env:USERPROFILE 'OneDrive' }
$keep = Join-Path $private 'Dokumente\EsteemWorks\Signierschluessel\app-manager'
$work = Join-Path $env:USERPROFILE '.esteemworks\signing'
$keytool = Join-Path $Jdk 'bin\keytool.exe'

if (Test-Path (Join-Path $keep $file)) { throw "The key exists already: $keep\$file. Nothing was made." }
if (-not (Test-Path $keytool)) { throw "keytool not found under $Jdk" }

Add-Type -Namespace EsteemWorks -Name Cred -MemberDefinition @'
[System.Runtime.InteropServices.StructLayout(System.Runtime.InteropServices.LayoutKind.Sequential, CharSet = System.Runtime.InteropServices.CharSet.Unicode)]
public struct CREDENTIAL {
    public int Flags; public int Type; public string TargetName; public string Comment;
    public System.Runtime.InteropServices.ComTypes.FILETIME LastWritten;
    public int CredentialBlobSize; public System.IntPtr CredentialBlob; public int Persist;
    public int AttributeCount; public System.IntPtr Attributes; public string TargetAlias; public string UserName;
}
[System.Runtime.InteropServices.DllImport("advapi32.dll", CharSet = System.Runtime.InteropServices.CharSet.Unicode, SetLastError = true)]
public static extern bool CredWrite(ref CREDENTIAL credential, int flags);
public static void Save(string target, string user, string secret) {
    var blob = System.Text.Encoding.Unicode.GetBytes(secret);
    var c = new CREDENTIAL { Type = 1, TargetName = target, UserName = user, Persist = 2, CredentialBlobSize = blob.Length };
    c.CredentialBlob = System.Runtime.InteropServices.Marshal.AllocHGlobal(blob.Length);
    try {
        System.Runtime.InteropServices.Marshal.Copy(blob, 0, c.CredentialBlob, blob.Length);
        if (!CredWrite(ref c, 0)) throw new System.ComponentModel.Win32Exception();
    } finally { System.Runtime.InteropServices.Marshal.FreeHGlobal(c.CredentialBlob); }
}
'@

# 32 letters and digits from the system's random source.
$chars = 'ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnopqrstuvwxyz23456789'.ToCharArray()
$bytes = [System.Security.Cryptography.RandomNumberGenerator]::GetBytes(32)
$password = -join ($bytes | ForEach-Object { $chars[$_ % $chars.Length] })

New-Item -ItemType Directory -Force $work, $keep | Out-Null
$env:EW_KEY_PASSWORD = $password
try {
    # The password goes to keytool through the environment, never on its command line.
    & $keytool -genkeypair -storetype PKCS12 -keystore (Join-Path $work $file) -alias $alias -keyalg RSA -keysize 4096 `
        -validity 10000 -dname 'CN=EsteemWorks Apps, O=EsteemWorks' -storepass:env EW_KEY_PASSWORD -keypass:env EW_KEY_PASSWORD
    if ($LASTEXITCODE -ne 0) { throw 'keytool failed' }
    $listing = & $keytool -list -v -keystore (Join-Path $work $file) -alias $alias -storepass:env EW_KEY_PASSWORD
    $sha = (($listing | Select-String 'SHA256:').Line -replace '.*SHA256:\s*', '' -replace ':', '').Trim().ToLower()
} finally {
    Remove-Item Env:EW_KEY_PASSWORD
}
Copy-Item (Join-Path $work $file) (Join-Path $keep $file)
[EsteemWorks.Cred]::Save($target, $alias, $password)

@"
Signierschlüssel des App-Managers EsteemWorks (io.github.esteemworks.apps), angelegt am $(Get-Date -Format dd.MM.yyyy).
Alias: $alias. Zertifikat SHA-256: $sha

Ohne diese Datei UND ihr Passwort lässt sich keine installierte Fassung des Managers mehr aktualisieren.
Das Passwort liegt NICHT hier, sondern in der Windows-Anmeldeinformationsverwaltung
(Ziel "$target") und gehört zusätzlich in den Passwortmanager des Autors.

Arbeitskopie, mit der gebaut wird: %USERPROFILE%\.esteemworks\signing\$file
"@ | Set-Content -Encoding utf8 (Join-Path $keep 'LIESMICH-App-Manager.txt')

# The release workflow learns the certificate at once; committing that change stays with the author.
$workflow = Join-Path (Split-Path -Parent $PSScriptRoot) '.github\workflows\release.yml'
if ($sha -match '^[0-9a-f]{64}$' -and (Test-Path $workflow)) {
    $text = [IO.File]::ReadAllText($workflow)
    $text = $text -replace 'CERT_SHA256: ""', "CERT_SHA256: $sha"
    [IO.File]::WriteAllText($workflow, $text, [Text.UTF8Encoding]::new($false))
    Write-Host "CERT_SHA256 written into .github/workflows/release.yml (not committed)"
} else {
    Write-Warning "The certificate's SHA-256 could not be read; set CERT_SHA256 in release.yml by hand"
}

if ($Secrets) {
    $repo = Split-Path -Parent $PSScriptRoot
    Push-Location $repo
    try {
        [Convert]::ToBase64String([IO.File]::ReadAllBytes((Join-Path $work $file))) | gh secret set SIGNING_KEY
        $password | gh secret set KEY_STORE_PASSWORD
        $password | gh secret set KEY_PASSWORD
        $alias | gh secret set ALIAS
    } finally { Pop-Location }
    Write-Host 'GitHub secrets set: SIGNING_KEY, KEY_STORE_PASSWORD, KEY_PASSWORD, ALIAS'
}

Write-Host ''
Write-Host "Key made: $keep\$file"
Write-Host "Certificate SHA-256: $sha"
Write-Host 'Next: commit release.yml, and give the SHA-256 to Andito (Updates.MANAGER_CERT) and Laterna (LaternaFamily.MANAGER_CERT).'
Write-Host "Put the password into the password manager too. Shown once here: $password"
