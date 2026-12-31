"""Regression tests for the CI gates, including their failure modes."""
from io import BytesIO
import struct
import unittest
from unittest.mock import patch
from zipfile import ZipFile

import check_apks
import check_recovery
import device_smoke


def elf64(alignment, offset=0):
    header = bytearray(64)
    header[:6] = b'\x7fELF\x02\x01'
    struct.pack_into('<H', header, 18, 183)
    struct.pack_into('<Q', header, 32, 64)
    struct.pack_into('<HH', header, 54, 56, 1)
    segment = struct.pack('<IIQQQQQQ', 1, 0, offset, 0, 0, 0, 0, alignment)
    return BytesIO(header + segment)


def dex_fixture(classes):
    """Include one referenced type with no class definition."""
    names = ['referenced.Type', *sorted(classes)]
    types = 112 + 4 * len(names)
    definitions = types + 4 * len(names)
    dex = bytearray(definitions + 32 * len(classes))
    dex[:8] = b'dex\n038\0'
    struct.pack_into('<IIII', dex, 56, len(names), 112, len(names), types)
    struct.pack_into('<II', dex, 96, len(classes), definitions)
    for i, name in enumerate(names):
        desc = ('L' + name.replace('.', '/') + ';').encode()
        struct.pack_into('<I', dex, 112 + 4 * i, len(dex))
        struct.pack_into('<I', dex, types + 4 * i, i)
        if i:
            struct.pack_into('<I', dex, definitions + 32 * (i - 1), i)
        dex.extend(bytes([len(desc)]) + desc + b'\0')
    return bytes(dex)


class PackagingTests(unittest.TestCase):
    def test_dex_checks_definitions_and_full_only_extension_api(self):
        runtime = dex_fixture(check_apks.RUNTIME_CLASSES)
        self.assertNotIn(b'Lreferenced/Type;', set(check_apks.defined_classes(runtime)))
        with ZipFile(BytesIO(), 'w') as bundle:
            bundle.writestr('classes.dex', runtime)
            check_apks.verify_runtime(bundle, 'store')
            with self.assertRaisesRegex(ValueError, 'Missing extension API'):
                check_apks.verify_runtime(bundle, 'full')
            bundle.writestr('classes2.dex', dex_fixture(check_apks.EXTENSION_CLASSES))
            check_apks.verify_runtime(bundle, 'full')
            with self.assertRaisesRegex(ValueError, 'Store APK includes'):
                check_apks.verify_runtime(bundle, 'store')
        with ZipFile(BytesIO(), 'w') as bundle:
            bundle.writestr('classes.dex', dex_fixture(check_apks.RUNTIME_CLASSES - {'is.xyz.mpv.MPV'}))
            with self.assertRaisesRegex(ValueError, 'Missing runtime classes'):
                check_apks.verify_runtime(bundle, 'store')

    def test_native_player_dependencies_must_be_loadable(self):
        abi = 'arm64-v8a'
        paths = [f'lib/{abi}/{name}' for name in check_apks.PLAYER_LIBS]
        check_apks.verify_libraries('test.apk', abi, paths)
        for name in ['libpostproc.so', 'libxml2.so', 'libavfilter.so', 'libswresample.so']:
            missing = [path for path in paths if not path.endswith('/' + name)]
            with self.assertRaisesRegex(ValueError, 'missing'):
                check_apks.verify_libraries('test.apk', abi, missing)
        for extra in [paths[0], f'lib/{abi}/subfolder/libother.so', f'lib/{abi}/libffmpegkit.so']:
            with self.assertRaises(ValueError):
                check_apks.verify_libraries('test.apk', abi, paths + [extra])

    def test_signing_schemes_must_agree(self):
        digest = 'a' * 64
        output = 'Number of signers: 1\n'
        cert = f'certificate SHA-256 digest: {digest}\n'
        for lines in ['Signer #1 ' + cert, 'V2 Signer: ' + cert + 'V3 Signer: ' + cert]:
            self.assertEqual(digest, check_apks.signer_digest(output + lines, 'file'))
        for lines in ['Number of signers: 2\nSigner #1 ' + cert, output,
                      output + 'V2 Signer: ' + cert + 'V3 Signer: ' + cert.replace(digest, 'b' * 64)]:
            with self.assertRaises(ValueError):
                check_apks.signer_digest(lines, 'file')

    def test_merged_manifest_has_workmanager_service_and_isolated_callbacks(self):
        tree = """
          E: uses-permission (line=1)
            A: android:name="android.permission.FOREGROUND_SERVICE"
          E: uses-permission (line=2)
            A: android:name="android.permission.FOREGROUND_SERVICE_DATA_SYNC"
          E: application (line=3)
            A: android:allowBackup(0x10)=false
          E: category (line=4)
            A: android:name="android.intent.category.LEANBACK_LAUNCHER"
          E: data (line=5)
            A: android:scheme(0x11)="aninya-verification"
          E: service (line=6)
            A: android:name="androidx.work.impl.foreground.SystemForegroundService"
            A: android:foregroundServiceType(0x12)=0x00000001
          E: service (line=7)
            A: android:foregroundServiceType(0x12)=0x1
        """
        check_apks.verify_components(tree, 'store', isolated=True)
        for invalid in [tree.replace('-verification', ''), tree.replace('false', 'true'),
                        tree.replace('0x00000001', '0x00000002'), tree.replace('DATA_SYNC', 'OTHER')]:
            with self.assertRaises(ValueError):
                check_apks.verify_components(invalid, 'store', isolated=True)
        with self.assertRaises(ValueError):
            check_apks.verify_components(tree, 'full', isolated=True)

        callback = """
          E: intent-filter (line=8)
            A: android:scheme(0x11)="aninya"
            A: android:host(0x12)="auth"
            A: android:path(0x13)="/mal"
            A: android:path(0x13)="/shikimori"
            A: android:path(0x13)="/anilist"
        """
        check_apks.verify_components(tree + callback, 'store', isolated=True, isolated_tracker_login=True)
        with self.assertRaises(ValueError):
            check_apks.verify_components(tree + callback, 'store', isolated=True)
        for invalid in [callback * 2, callback.replace('auth', 'watch'), callback.replace('/mal', '/other'),
                        callback.replace('path(', 'pathPrefix(')]:
            with self.assertRaises(ValueError):
                check_apks.verify_components(tree + invalid, 'store', isolated=True, isolated_tracker_login=True)

    def test_alignment_and_abi(self):
        check_apks.verify_elf(elf64(16384), 'player', 'arm64-v8a')
        for data, abi in [(elf64(4096), 'arm64-v8a'), (elf64(16384, 4096), 'arm64-v8a'),
                          (elf64(16384), 'x86_64')]:
            with self.assertRaises(ValueError):
                check_apks.verify_elf(data, 'player', abi)

    @patch.object(check_apks, 'build_tool', return_value='aapt2')
    @patch.object(check_apks.subprocess, 'check_output')
    def test_store_rejects_installer_and_debuggable_release(self, output, _):
        store = "package: name='com.aninya.app.store' versionCode='7'\n"
        output.return_value = store
        check_apks.verify_manifest('test.apk', 'store', 'release')
        with self.assertRaises(ValueError):
            check_apks.verify_manifest('test.apk', 'store', 'release', isolated=True)
        output.return_value = store.replace('app.store', 'app.verification.store')
        check_apks.verify_manifest('test.apk', 'store', 'release', isolated=True)
        with self.assertRaises(ValueError):
            check_apks.verify_manifest('test.apk', 'store', 'release')
        for flag in ('application-debuggable', "uses-permission: name='android.permission.REQUEST_INSTALL_PACKAGES'"):
            output.return_value = store + flag
            with self.assertRaises(ValueError):
                check_apks.verify_manifest('test.apk', 'store', 'release')


class RecoveryTests(unittest.TestCase):
    @patch('builtins.print')
    def test_only_restores_work_after_successful_prepare(self, _):
        from unittest.mock import Mock
        shell = Mock(side_effect=['OK (1 test)', '', 'OK (1 test)'])
        check_recovery.check(shell)
        self.assertIn('prepare', shell.call_args_list[0].args)
        self.assertEqual(('am', 'force-stop', '--user', 'current', 'com.aninya.app.verification.debug'),
                         shell.call_args_list[1].args)
        self.assertIn('resume', shell.call_args_list[2].args)
        shell = Mock(return_value='INSTRUMENTATION_FAILED')
        with self.assertRaises(RuntimeError):
            check_recovery.check(shell)
        shell.assert_called_once()


class MeasurementTests(unittest.TestCase):
    def test_only_resumed_main_activity_counts(self):
        component = 'com.aninya.app/.MainActivity'
        for field in ('topResumedActivity=', 'mResumedActivity: ', 'ResumedActivity: '):
            line = '  ' + field + 'ActivityRecord{abc u0 ' + component + ' t123}'
            self.assertTrue(device_smoke.is_resumed('com.aninya.app', line))
            self.assertFalse(device_smoke.is_resumed('com.aninya.app', line.replace('MainActivity', 'MainActivityOther')))
            self.assertFalse(device_smoke.is_resumed('com.aninya.app', line.replace(field, 'mLastPausedActivity=')))

    @patch.object(device_smoke.time, 'sleep')
    @patch.object(device_smoke, 'shell')
    def test_cold_starts_and_estimates_for_exact_uid(self, shell, _):
        battery = iter(['0.20', '0.25'])
        samples = iter([350, 240, 280])

        def output(*args):
            if args[:2] == ('pm', 'list'):
                return 'package:com.aninya.app.store uid:77\npackage:com.aninya.app uid:42\n'
            if args[:2] == ('dumpsys', 'batterystats'):
                return '9,77,l,pwi,uid,100\n9,42,l,pwi,uid,' + next(battery)
            if args[:2] == ('am', 'start'):
                return f'Status: ok\nLaunchState: COLD\nTotalTime: {next(samples)}'
            if args[0] == 'pidof':
                return '521'
            if args[:2] == ('dumpsys', 'activity'):
                return 'topResumedActivity=ActivityRecord{abc u0 com.aninya.app/com.aninya.app.MainActivity t8}'
            if args[:2] == ('dumpsys', 'meminfo'):
                return 'TOTAL PSS: 32200   TOTAL RSS: 44250'
            return ''

        shell.side_effect = output
        report = device_smoke.measure('com.aninya.app', 3, 5)
        self.assertEqual(280, report['median_ms'])
        self.assertEqual(32200, report['median_pss_kib'])
        self.assertAlmostEqual(0.05, report['estimated_mah'])

    @patch.object(device_smoke.time, 'sleep')
    @patch.object(device_smoke, 'shell')
    def test_does_not_send_keys_to_a_different_build(self, shell, _):
        shell.side_effect = ['', '', 'Status: ok\nTotalTime: 123', '78',
                             'topResumedActivity=ActivityRecord{abc u0 com.aninya.app.debug/com.aninya.app.MainActivity t8}', '']
        with self.assertRaisesRegex(RuntimeError, 'no longer visible'):
            device_smoke.measure('com.aninya.app', 1, 1)
        self.assertFalse(any(call.args[0] == 'input' for call in shell.call_args_list))

    @patch.object(device_smoke, 'shell')
    def test_warm_launch_invalidates_sample_and_stops_only_current_users_app(self, shell):
        shell.side_effect = ['', '', 'Status: ok\nLaunchState: WARM\nTotalTime: 25', '']
        with self.assertRaisesRegex(RuntimeError, 'startup failed'):
            device_smoke.measure('com.aninya.app', 1, 1)
        shell.assert_called_with('am', 'force-stop', '--user', 'current', 'com.aninya.app')

    @patch.object(device_smoke, 'shell', return_value='')
    def test_unavailable_battery_stats_are_not_zero(self, _):
        self.assertIsNone(device_smoke.energy_mah('com.aninya.app'))


if __name__ == '__main__':
    unittest.main()
