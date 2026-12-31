$ErrorActionPreference = 'Stop'
Add-Type -Path (Join-Path $PSScriptRoot 'ReleaseVersion.cs')
$ordered = @(
    'v0.2.9',
    'v0.3.0-preview.1',
    'v0.3.0-preview.2',
    'v0.3.0-preview.10',
    'v0.3.0',
    'v0.3.1-preview.1'
)
for ($i = 0; $i -lt $ordered.Length; $i++) {
    for ($j = 0; $j -lt $ordered.Length; $j++) {
        $candidate = $ordered[$i]
        $installed = $ordered[$j].Substring(1) + '+build.5'
        $actual = [LocalScribe.ReleaseVersion]::Newer($candidate, $installed)
        if ($actual -ne ($i -gt $j)) {
            throw "Unexpected update decision for $candidate on $installed"
        }
    }
}
foreach ($invalid in 'latest', 'v0.4.0-rc', 'v0.4.0-preview.x') {
    if ([LocalScribe.ReleaseVersion]::Newer($invalid, '0.3.0')) {
        throw "Unexpected update for unsupported tag $invalid"
    }
}
Write-Output 'All 39 version comparisons passed.'
