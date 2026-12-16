#requires -Version 7.0
param(
    [Parameter(Mandatory = $true)][string]$PackageDirectory,
    [Parameter(Mandatory = $true)][string]$PrebuiltDirectory,
    [Parameter(Mandatory = $true)][string]$JarPath,
    [Parameter(Mandatory = $true)][string]$JdkHome,
    [Parameter(Mandatory = $true)][string]$NativeProbe,
    [switch]$StructureOnly
)

$ErrorActionPreference = 'Stop'
$packageRoot = (Resolve-Path -LiteralPath $PackageDirectory).Path
$jar = Get-Item -LiteralPath $JarPath
$jdkBin = Join-Path $JdkHome 'bin'
if (Test-Path -LiteralPath (Join-Path $packageRoot 'runtime')) { throw 'Unexpected bundled Java runtime in Windows package.' }
if (Test-Path -LiteralPath (Join-Path $packageRoot 'licenses')) { throw 'Unexpected third-party licenses directory in Windows package.' }
foreach ($relative in @('LICENSE',
    'data/visual-templates/large-screen/result-templates/json', 'data/visual-templates/large-screen/result-templates/mt',
    'data/visual-templates/large-screen/object-frames/bin', 'data/visual-templates/large-screen/border-rules/json',
    'data/visual-templates/game-layout.json', 'data/visual-templates/large-screen/page-controls/common.json',
    'data/visual-templates/large-screen/result-templates/settings', 'logback.xml',
    'resources/img/favicon.png', 'resources/img/payment-code.jpg', 'resources/img/channel.jpg')) {
    if (-not (Test-Path -LiteralPath (Join-Path $packageRoot $relative))) { throw "Incomplete JVM package: $relative" }
}
foreach ($relative in @('data/visual-templates/phone', 'data/visual-templates/large-screen/images', 'doc/内部',
    'resources/tessdata', 'tools/debug-hs-script.bat')) {
    if (Test-Path -LiteralPath (Join-Path $packageRoot $relative)) { throw "Unexpected package resource: $relative" }
}
if (Get-ChildItem -LiteralPath $packageRoot -File -Filter '*.jar') { throw 'Unexpected top-level JAR in Windows package.' }
if (Test-Path -LiteralPath (Join-Path $packageRoot 'hs-script.bat')) { throw 'Unexpected top-level launcher batch file.' }

$entryExe = Join-Path $packageRoot 'hs-script.exe'
$template = Join-Path $PrebuiltDirectory 'exe/hs-script.exe'
$expectedLength = (Get-Item -LiteralPath $template).Length + $jar.Length
if ((Get-Item -LiteralPath $entryExe).Length -ne $expectedLength) { throw 'hs-script.exe: embedded JAR length mismatch.' }
$stream = [IO.File]::OpenRead($entryExe)
try {
    $stream.Position = (Get-Item -LiteralPath $template).Length
    $hash = [Security.Cryptography.SHA256]::HashData($stream)
    if ([Convert]::ToHexString($hash) -ne (Get-FileHash -LiteralPath $jar.FullName).Hash) { throw 'Embedded JAR mismatch.' }
} finally { $stream.Dispose() }
foreach ($relative in @('update.exe', 'lib/dll', 'tools')) {
    if (-not (Test-Path -LiteralPath (Join-Path $packageRoot $relative))) { throw "Incomplete JVM package: $relative" }
}

$libraries = @(Get-ChildItem -LiteralPath (Join-Path $packageRoot 'lib') -File -Filter '*.jar')
foreach ($required in @('hs-game-api', 'hs-plugin-sdk', 'hs-plugin-runtime', 'hs-plugin-config', 'hs-builtin-strategy', 'hs-builtin-strategy-core')) {
    if (@($libraries | Where-Object { $_.Name -like "$required-[0-9]*" }).Count -ne 1) { throw "Missing/duplicate dependency: $required" }
}
if ($libraries.Name -match '^hs-script-(card-sdk|plugin-sdk|strategy-sdk|base-card-plugin|base-strategy-plugin)-') {
    throw 'Legacy SDK/plugin artifacts are still present in the JVM distribution.'
}
$entries = & (Join-Path $jdkBin 'jar.exe') --list --file $entryExe
if ($LASTEXITCODE -ne 0 -or $entries -cnotcontains 'club/xiaojiawei/hs/app/MainKt.class' -or
    $entries -cnotcontains 'META-INF/MANIFEST.MF') {
    throw "The external JDK cannot read the embedded application entry: $entryExe"
}
$entryArchive = [IO.Compression.ZipFile]::OpenRead($jar.FullName)
try {
    $reader = [IO.StreamReader]::new($entryArchive.GetEntry('META-INF/MANIFEST.MF').Open())
    try { $manifest = $reader.ReadToEnd() -replace '\r?\n ', '' } finally { $reader.Dispose() }
    if ($manifest -notmatch '(?m)^Main-Class: club\.xiaojiawei\.hs\.app\.MainKt\r?$') {
        throw 'Application Main-Class differs from the supported entry.'
    }
    if ($manifest -notmatch '(?m)^Class-Path: ([^\r\n]+)') { throw 'Application dependency Class-Path is missing.' }
    foreach ($relative in ($Matches[1] -split ' ')) {
        $dependency = [Uri]::UnescapeDataString($relative)
        if (-not $dependency.StartsWith('lib/') -or
            -not (Test-Path -LiteralPath (Join-Path $packageRoot $dependency) -PathType Leaf)) {
            throw "Manifest dependency is absent: $relative"
        }
    }
} finally { $entryArchive.Dispose() }
if ($StructureOnly) { return }
# Build a new provider after packaging. Its JAR is never on the host classpath.
# Use the packaged SDK and loader with the external JDK.
$smoke = Join-Path (Split-Path -Parent $packageRoot) ('plugin-smoke-' + [Guid]::NewGuid().ToString('N'))
$providerClasses = Join-Path $smoke 'provider-classes'
$hostClasses = Join-Path $smoke 'host-classes'
$packages = Join-Path $smoke 'plugin/strategies'
$external = Join-Path $packages 'post-build'
foreach ($directory in @($providerClasses, $hostClasses, $external)) { New-Item -ItemType Directory -Path $directory -Force | Out-Null }
$token = [Guid]::NewGuid().ToString('N')
$provider = @'
package smoke;
import club.xiaojiawei.hs.sdk.*;
import java.util.*;
public final class AfterBuildPlugin implements StrategyPlugin {
    public PluginDefinitionBuilder definition() {
        var builder = new PluginDefinitionBuilder("after-build", "After build", "1");
        builder.strategy(new StrategyFactory() {
            public String id() { return "wait"; }
            public StrategySession createSession(PluginContext context) {
                if (context.services() == null || context.log() == null || context.cards() == null)
                    throw new AssertionError("host service contract is unavailable");
                System.setProperty("smoke.services.linked", "true");
                return new StrategySession() {
                    public Decision decide(DecisionContext request) { return new Decision.Wait("packaging smoke"); }
                    public void close() { System.setProperty("smoke.session.closed", "true"); }
                };
            }
        });
        return builder;
    }
    public void initialize(ConfigView config, PluginLog log) { System.setProperty("smoke.initialized", config.get("token")); }
    public void close() { System.setProperty("smoke.plugin.closed", "true"); }
}
'@
$hostSource = @'
import club.xiaojiawei.hs.runtime.loader.*;
import club.xiaojiawei.hs.sdk.*;
import club.xiaojiawei.hs.sdk.cards.RuleSet;
import java.nio.file.*;
import java.util.*;
public final class PluginSmoke {
    public static void main(String[] args) throws Exception {
        if (!ApiVersion.Companion.getCURRENT().equals(new ApiVersion(1, 0))) throw new AssertionError("unexpected bundled SDK revision");
        var host = PluginSmoke.class.getClassLoader();
        Class.forName("club.xiaojiawei.hs.app.MainKt", false, host);
        if (host.getResource("smoke/AfterBuildPlugin.class") != null) throw new AssertionError("provider leaked into host");
        try (var bundled = PluginCatalog.Companion.load(Path.of(args[2], "plugin", "strategies"), host, true, Set.of(),
                (descriptor, directory) -> new PluginContext(Map.of(), RuleSet.Companion.empty(), HostServices.Companion.none()))) {
            var plugin = bundled.plugins().get("builtin");
            if (plugin == null || plugin.plugin().getClass().getClassLoader() != host)
                throw new AssertionError("bundled strategy plugin is missing or not loaded by the host");
        }
        var catalog = PluginCatalog.Companion.load(Path.of(args[0]), host, false, Set.of(),
            (descriptor, directory) -> new PluginContext(Map.of("token", args[1]), RuleSet.Companion.empty(), HostServices.Companion.none()));
        try (catalog) {
            if (catalog.plugins().size() != 1) throw new AssertionError("unexpected plugin count");
            var loaded = catalog.plugins().get("after-build");
            if (loaded.plugin().getClass().getClassLoader() == host) throw new AssertionError("wrong loader");
            var factory = loaded.strategies().get("wait");
            if (System.getProperty("smoke.initialized") != null) throw new AssertionError("initialized during discovery");
            try (var session = factory.createSession(loaded.context())) {
                if (!args[1].equals(System.getProperty("smoke.initialized"))) throw new AssertionError("not initialized");
            }
            if (!"true".equals(System.getProperty("smoke.services.linked"))) throw new AssertionError("host services did not link");
            if (!"true".equals(System.getProperty("smoke.session.closed"))) throw new AssertionError("session not closed");
        }
        if (!"true".equals(System.getProperty("smoke.plugin.closed")))
            throw new AssertionError("plugin close failed");
        Files.delete(Path.of(args[0], "post-build", "plugin.jar"));
        System.out.println("POST_BUILD_PLUGIN_OK");
    }
}
'@
$providerSource = Join-Path $smoke 'AfterBuildPlugin.java'
$harnessSource = Join-Path $smoke 'PluginSmoke.java'
[IO.File]::WriteAllText($providerSource, $provider, [Text.UTF8Encoding]::new($false))
[IO.File]::WriteAllText($harnessSource, $hostSource, [Text.UTF8Encoding]::new($false))
$classPath = Join-Path $packageRoot 'lib/*'
$javac = Join-Path $jdkBin 'javac.exe'
& $javac --release 21 -encoding UTF-8 -cp $classPath -d $providerClasses $providerSource
if ($LASTEXITCODE -ne 0) { throw 'Post-build plugin compilation failed.' }
$services = Join-Path $providerClasses 'META-INF/services'
New-Item -ItemType Directory -Path $services -Force | Out-Null
[IO.File]::WriteAllText((Join-Path $services 'club.xiaojiawei.hs.sdk.StrategyPlugin'), "smoke.AfterBuildPlugin`n", [Text.UTF8Encoding]::new($false))
$pluginManifest = Join-Path $smoke 'plugin-manifest.mf'
        [IO.File]::WriteAllText($pluginManifest, "Manifest-Version: 1.0`r`nHearthstone-Api-Major: 1`r`nHearthstone-Api-Min-Revision: 0`r`n`r`n", [Text.UTF8Encoding]::new($false))
& (Join-Path $jdkBin 'jar.exe') --create --file (Join-Path $external 'plugin.jar') --manifest $pluginManifest -C $providerClasses .
if ($LASTEXITCODE -ne 0) { throw 'Post-build plugin JAR creation failed.' }
& $javac --release 21 -encoding UTF-8 -cp $classPath -d $hostClasses $harnessSource
if ($LASTEXITCODE -ne 0) { throw 'Plugin loading harness compilation failed.' }
& (Join-Path $jdkBin 'java.exe') -cp "$hostClasses;$entryExe" PluginSmoke $packages $token $packageRoot
if ($LASTEXITCODE -ne 0) { throw 'Packaged JVM could not load/close a newly compiled external plugin.' }
Push-Location -LiteralPath $packageRoot
try {
    & (Join-Path $jdkBin 'java.exe') --enable-native-access=ALL-UNNAMED -cp $entryExe $NativeProbe (Join-Path $PrebuiltDirectory 'resources/tessdata')
    if ($LASTEXITCODE -ne 0) { throw 'Packaged native dependency probe failed.' }
} finally { Pop-Location }

$copy = Join-Path $smoke 'damaged'
Copy-Item -LiteralPath $packageRoot -Destination $copy -Recurse
$arguments = @{} + $PSBoundParameters
$arguments.PackageDirectory = $copy
$arguments.StructureOnly = $true
function Assert-PackageRejected([string]$expected) {
    try { & $PSCommandPath @arguments }
    catch {
        if ($_.Exception.Message -ne $expected) { throw }
        return
    }
    throw "Damaged package accepted: $expected"
}
$dependency = $libraries | Where-Object Name -Like 'hs-game-api-[0-9]*.jar'
Remove-Item -LiteralPath (Join-Path $copy "lib/$($dependency.Name)")
Assert-PackageRejected 'Missing/duplicate dependency: hs-game-api'
Copy-Item -LiteralPath $dependency.FullName -Destination (Join-Path $copy 'lib')
$stream = [IO.File]::OpenWrite((Join-Path $copy 'hs-script.exe'))
try { $stream.SetLength($stream.Length - 1) } finally { $stream.Dispose() }
Assert-PackageRejected 'hs-script.exe: embedded JAR length mismatch.'
Write-Host "Windows package passed: $packageRoot"
