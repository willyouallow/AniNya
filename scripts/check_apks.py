"""Verify APK contents, page alignment and signing consistency before distribution."""
import argparse
from pathlib import Path
import os
import re
import shutil
import struct
import subprocess
import zipfile

ABIS = ('arm64-v8a', 'armeabi-v7a', 'x86_64')
MACHINES = dict(zip(ABIS, (183, 40, 62)))
PAGE = 16384
# libplayer loads libmpv, which needs the FFmpeg filters, resamplers and XML
# parser even for local playback. Check the whole shipped dependency chain.
PLAYER_LIBS = frozenset({
    'libplayer.so', 'libmpv.so', 'libc++_shared.so', 'libxml2.so',
    'libavcodec.so', 'libavformat.so', 'libavutil.so', 'libavdevice.so',
    'libavfilter.so', 'libswresample.so', 'libswscale.so', 'libpostproc.so',
})
RUNTIME_CLASSES = {
    'com.aninya.app.MainActivity', 'com.aninya.app.TrackerPushWorker',
    'com.aninya.data.download.DownloadEpisodeWorker', 'com.aninya.data.download.SmartNotifyWorker',
    'com.aninya.data.tracker.BackupWorker', 'is.xyz.mpv.MPV', 'is.xyz.mpv.BaseMPVView',
}
EXTENSION_CLASSES = {
    'eu.kanade.tachiyomi.animesource.AnimeSource', 'eu.kanade.tachiyomi.animesource.AnimeSourceFactory',
    'eu.kanade.tachiyomi.animesource.ConfigurableAnimeSource',
    'eu.kanade.tachiyomi.animesource.online.AnimeHttpSource', 'eu.kanade.tachiyomi.network.NetworkHelper',
}


def require(condition, message):
    if not condition:
        raise ValueError(message)


def verify_elf(stream, name, abi):
    header = stream.read(64)
    require(len(header) == 64 and header[:4] == b'\x7fELF' and header[5] == 1,
            f'{name} is not little-endian ELF')
    require(struct.unpack_from('<H', header, 18)[0] == MACHINES[abi], f'{name} wrong ABI')
    is64 = abi != 'armeabi-v7a'
    require(header[4] == (2 if is64 else 1), f'{name} wrong ELF class')
    # Android's 16 KiB ELF requirement applies to arm64-v8a and x86_64.
    # https://developer.android.com/guide/practices/page-sizes
    page_size = PAGE if is64 else 4096
    start = struct.unpack_from('<Q' if is64 else '<I', header, 32 if is64 else 28)[0]
    size, count = struct.unpack_from('<HH', header, 54 if is64 else 42)
    stream.seek(start)
    loads = 0
    for _ in range(count):
        fields = struct.unpack_from('<IIQQQQQQ' if is64 else '<IIIIIIII', stream.read(size))
        if fields[0] != 1:
            continue
        loads += 1
        offset, address = fields[2:4] if is64 else fields[1:3]
        require(fields[7] >= page_size and (address - offset) % page_size == 0,
                f'{name} PT_LOAD #{loads} incompatible with {page_size // 1024} KiB, align={fields[7]}')
    require(loads, f'{name} no loadable segments')


def build_tool(name):
    executable = shutil.which(name)
    if executable:
        return executable
    root = Path(os.environ['ANDROID_HOME']) / 'build-tools'
    return sorted(root.glob(f'*/{name}'))[-1]


def verify_manifest(apk, flavor, variant, isolated=False):
    info = subprocess.check_output([build_tool('aapt2'), 'dump', 'badging', apk], text=True)
    base = 'com.aninya.app.verification' if isolated else 'com.aninya.app'
    package = base + ('.store' if flavor == 'store' else '') + ('.debug' if variant == 'debug' else '')
    require(f"package: name='{package}'" in info, f'{apk} does not contain {package}')
    require(('application-debuggable' in info) == (variant == 'debug'), f'{apk} unexpected debuggable flag')
    for permission in ('QUERY_ALL_PACKAGES', 'REQUEST_INSTALL_PACKAGES', 'REQUEST_DELETE_PACKAGES'):
        require(('android.permission.' + permission in info) == (flavor == 'full'),
                f'{apk} wrong permission set for {flavor}: {permission}')


def verify_components(tree, flavor, isolated=False, isolated_tracker_login=False):
    """Check the final merged manifest, including services declared in Android libraries."""
    for permission in ('FOREGROUND_SERVICE', 'FOREGROUND_SERVICE_DATA_SYNC'):
        require(f'"android.permission.{permission}"' in tree, f'Missing {permission}')
    require('"android.intent.category.LEANBACK_LAUNCHER"' in tree, 'Missing Android TV launcher')
    require(re.search(r':allowBackup(?:\(\w+\))?=(?:false|0x0+)\b', tree), 'System backup must be disabled')
    blocks = re.split(r'^\s*E: ', tree, flags=re.M)
    service = next((block for block in blocks if block.startswith('service ') and
                    '"androidx.work.impl.foreground.SystemForegroundService"' in block), '')
    kind = re.search(r':foregroundServiceType(?:\(\w+\))?=(0x[0-9a-fA-F]+|\d+)', service)
    require(kind and int(kind[1], 0) & 1, 'WorkManager is missing the dataSync service type')
    schemes = set(re.findall(r':scheme(?:\(\w+\))?="([^"]+)"', tree))
    base = {'aninya', 'aniyomi', 'tachiyomi'}
    owned = base | {name + '-verification' for name in base}
    expected = base if flavor == 'full' else {'aninya'}
    if isolated:
        expected = {name + '-verification' for name in expected}
    if isolated_tracker_login:
        require(isolated, 'Tracker login override requires an isolated build')
        expected.add('aninya')
        # Only the tracker filter may claim the public scheme alongside a normal installation.
        filters = re.split(r'^\s*E: intent-filter\b', tree, flags=re.M)[1:]
        callback = [block for block in filters if re.search(r':scheme(?:\(\w+\))?="aninya"', block)]
        require(len(callback) == 1, 'Expected exactly one public tracker callback filter')
        hosts = re.findall(r':host(?:\(\w+\))?="([^"]+)"', callback[0])
        paths = re.findall(r':path(?:\(\w+\))?="([^"]+)"', callback[0])
        require(hosts == ['auth'] and sorted(paths) == ['/anilist', '/mal', '/shikimori'],
                'Unexpected tracker callback routes')
        require(not re.search(r':path(?:Prefix|Pattern|AdvancedPattern|Suffix)', callback[0]),
                'Tracker callback must use exact paths')
    require(schemes & owned == expected, f'Unexpected deep link schemes: {schemes & owned}')


def signer_digest(output, apk):
    count = re.search(r'^Number of signers:\s*(\d+)\s*$', output, re.M)
    require(count and int(count[1]) == 1, f'{apk} expected one valid signer')
    # Recent SDKs print the same certificate once for each verified signing scheme.
    digests = {value.lower() for value in re.findall(
        r'^(?:V\d+(?:\.\d+)? )?Signer(?: #\d+)?:? certificate SHA-256 digest: ([0-9a-fA-F]{64})\s*$',
        output, re.M)}
    require(len(digests) == 1, f'{apk} expected a single SHA-256 signing certificate digest')
    return digests.pop()


def verify_libraries(apk, abi, paths):
    names = {Path(path).name for path in paths}
    require(len(names) == len(paths), f'{apk} duplicate native libraries')
    require(all(path == f'lib/{abi}/{Path(path).name}' for path in paths),
            f'{apk} unexpected native library location')
    require(PLAYER_LIBS <= names, f'{apk} missing {sorted(PLAYER_LIBS - names)}')
    require(not names.intersection({'libffmpegkit.so', 'libffmpegkit_abidetect.so'}),
            f'{apk} includes legacy FFmpegKit wrappers')


def defined_classes(dex):
    """Read DEX class_defs. A string or a reference to a class is not a definition."""
    require(dex[:4] == b'dex\n' and len(dex) >= 112, 'Invalid DEX header')
    strings = struct.unpack_from('<I', dex, 60)[0]
    types = struct.unpack_from('<I', dex, 68)[0]
    count, start = struct.unpack_from('<II', dex, 96)
    require(start + count * 32 <= len(dex), 'Truncated DEX class table')
    for pos in range(start, start + count * 32, 32):
        type_id = struct.unpack_from('<I', dex, pos)[0]
        string_id = struct.unpack_from('<I', dex, types + 4 * type_id)[0]
        offset = struct.unpack_from('<I', dex, strings + 4 * string_id)[0]
        # Skip the ULEB128 length before the zero-terminated descriptor.
        while dex[offset] & 128:
            offset += 1
        yield dex[offset + 1:dex.index(b'\0', offset + 1)]


def verify_runtime(bundle, flavor):
    expected = {b'L' + name.replace('.', '/').encode() + b';': name
                for name in RUNTIME_CLASSES | EXTENSION_CLASSES}
    found = set()
    for member in bundle.infolist():
        if re.fullmatch(r'classes\d*\.dex', member.filename):
            found.update(expected[key] for key in defined_classes(bundle.read(member)) if key in expected)
    require(RUNTIME_CLASSES <= found, f'Missing runtime classes: {sorted(RUNTIME_CLASSES - found)}')
    if flavor == 'full':
        require(EXTENSION_CLASSES <= found, f'Missing extension API: {sorted(EXTENSION_CLASSES - found)}')
    else:
        require(not EXTENSION_CLASSES & found, 'Store APK includes the Full extension API')


def verify_apk(apk, signed, flavor):
    with zipfile.ZipFile(apk) as bundle, apk.open('rb') as raw:
        verify_runtime(bundle, flavor)
        members = bundle.infolist()
        libs = [m for m in members if m.filename.startswith('lib/') and m.filename.endswith('.so')]
        abis = {m.filename.split('/')[1] for m in libs}
        require(len(abis) == 1, f'{apk} expected a single ABI, found {abis}')
        abi = abis.pop()
        require(abi in ABIS, f'{apk} unknown ABI {abi}')
        verify_libraries(apk, abi, [m.filename for m in libs])
        for member in members:
            if member.compress_type == zipfile.ZIP_STORED and not member.is_dir():
                raw.seek(member.header_offset + 26)
                n, extra = struct.unpack('<HH', raw.read(4))
                offset = member.header_offset + 30 + n + extra
                alignment = PAGE if member in libs else 4
                require(offset % alignment == 0, f'{member.filename} zip offset {offset} misaligned')
        for member in libs:
            with bundle.open(member) as stream:
                verify_elf(stream, member.filename, abi)
    signer = None
    if signed:
        executable = build_tool('apksigner')
        output = subprocess.check_output(
            [executable, 'verify', '--verbose', '--print-certs', apk], text=True)
        signer = signer_digest(output, apk)
    print(f'{apk.name}: {abi}, {len(libs)} libraries, {apk.stat().st_size/1048576:.1f} MiB')
    return abi, signer


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--root', type=Path, default=Path('app/build/outputs/apk'))
    parser.add_argument('--variant', choices=['debug', 'release'], default='release')
    parser.add_argument('--abi', choices=ABIS)
    parser.add_argument('--isolated', action='store_true', help='Verify APKs built with -PisolatedTestApp=true')
    parser.add_argument('--isolated-tracker-login', action='store_true', help='Expect public OAuth callbacks in an isolated build')
    parser.add_argument('--unsigned', action='store_true', help='CI dry run only')
    args = parser.parse_args()
    expected = [args.abi] if args.abi else sorted(ABIS)
    signatures = set()
    for flavor in ('full', 'store'):
        actual = []
        for apk in sorted((args.root / flavor / args.variant).glob('*.apk')):
            verify_manifest(apk, flavor, args.variant, args.isolated)
            tree = subprocess.check_output(
                [build_tool('aapt2'), 'dump', 'xmltree', '--file', 'AndroidManifest.xml', apk], text=True)
            verify_components(tree, flavor, args.isolated, args.isolated_tracker_login)
            abi, signature = verify_apk(apk, signed=not args.unsigned, flavor=flavor)
            actual.append(abi)
            signatures.add(signature)
        require(sorted(actual) == expected, f'{flavor}: expected {expected}, found {actual}')
    require(len(signatures) == 1, 'Mismatched APK signing certificates')
    pin = os.environ.get('ANINYA_SIGNER_SHA256', '').replace(':', '').strip().lower()
    if pin:
        require(signatures == {pin}, 'Unexpected APK signing certificate')


if __name__ == '__main__':
    main()
