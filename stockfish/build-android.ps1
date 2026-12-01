param(
    [Parameter(Mandatory)]
    [string] $NdkPath,
    [Parameter(Mandatory)]
    [string] $SourcePath
)

$ErrorActionPreference = 'Stop'
$pinnedCommit = 'edb0d9db6731067ec50ce619ff372b463bc4dd5d'
$source = (Resolve-Path -LiteralPath $SourcePath).Path
$commit = git -C $source rev-parse HEAD
if ($LASTEXITCODE -ne 0 -or $commit -ne $pinnedCommit) {
    throw "Check out official Stockfish commit $pinnedCommit before building."
}

$compilerName = 'clang++'
$hostTag = switch ([System.Runtime.InteropServices.RuntimeInformation]::OSDescription) {
    { $_ -match 'Windows' } { $compilerName = 'clang++.exe'; 'windows-x86_64'; break }
    { $_ -match 'Darwin' } { 'darwin-x86_64'; break }
    default { 'linux-x86_64' }
}
$compiler = Join-Path $NdkPath "toolchains/llvm/prebuilt/$hostTag/bin/$compilerName"
$jni = Join-Path $PSScriptRoot '../app/src/main/jniLibs'
Push-Location (Join-Path $source 'src')
try {
    $sources = @(
        'attacks.cpp', 'benchmark.cpp', 'bitboard.cpp', 'evaluate.cpp', 'main.cpp',
        'misc.cpp', 'movegen.cpp', 'movepick.cpp', 'position.cpp', 'search.cpp',
        'thread.cpp', 'timeman.cpp', 'tt.cpp', 'uci.cpp', 'ucioption.cpp',
        'tune.cpp', 'syzygy/tbprobe.cpp', 'nnue/nnue_accumulator.cpp',
        'nnue/nnue_misc.cpp', 'nnue/network.cpp', 'nnue/features/half_ka_v2_hm.cpp',
        'nnue/features/full_threats.cpp', 'nnue/features/pp_3wide.cpp',
        'engine.cpp', 'score.cpp', 'memory.cpp'
    )
    $common = @(
        '-std=c++17', '-O3', '-DNDEBUG', '-fno-exceptions', '-fconstexpr-steps=500000000',
        '-DNNUE_EMBEDDING_OFF', '-DIS_64BIT', '-fPIE', '-pie', '-static-libstdc++',
        '-Wl,-z,max-page-size=16384,--strip-all'
    )
    $targets = @(
        @{
            Abi = 'arm64-v8a'
            Flags = @('--target=aarch64-linux-android29', '-DARCH=armv8', '-DUSE_NEON=8', '-DUSE_POPCNT')
        },
        @{
            Abi = 'x86_64'
            Flags = @('--target=x86_64-linux-android29', '-DARCH=x86-64-sse41-popcnt',
                '-msse4.1', '-mpopcnt', '-DUSE_SSE41', '-DUSE_SSSE3', '-DUSE_SSE2', '-DUSE_POPCNT')
        }
    )
    foreach ($target in $targets) {
        $output = Join-Path $jni $target.Abi
        New-Item -Type Directory -Force -Path $output | Out-Null
        $compileFlags = $common + $target.Flags
        & $compiler @compileFlags @sources -o (Join-Path $output 'libstockfish.so')
        if ($LASTEXITCODE -ne 0) { throw "Stockfish build failed for $($target.Abi)." }
    }
} finally {
    Pop-Location
}
