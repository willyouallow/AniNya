"""Measure an installed build on an isolated Android test device without clearing app or battery data."""
import argparse
import json
from pathlib import Path
import re
import statistics
import subprocess
import time


def shell(*args):
    return subprocess.check_output(['adb', 'shell', *args], text=True, timeout=90)


def energy_mah(package):
    # Cumulative Android estimate since last charge. Do not reset device-wide statistics.
    listing = shell('pm', 'list', 'packages', '--user', 'current', '-U', package)
    uid = re.search(r'package:' + re.escape(package) + r'\s+uid:(\d+)', listing)
    if uid:
        for line in shell('dumpsys', 'batterystats', '--checkin', package).splitlines():
            fields = line.split(',')
            if len(fields) >= 6 and fields[1:5] == [uid[1], 'l', 'pwi', 'uid']:
                return float(fields[5])
    return None


def is_resumed(package, activities):
    # "activity top" can time out while dumping the app's entire view hierarchy.
    # Restrict the match to resumed records, never other entries in task history.
    component = re.escape(package) + r'/(?:com\.aninya\.app)?\.MainActivity(?=\s|}|$)'
    return bool(re.search(
        r'^\s*(?:topResumedActivity|mResumedActivity|ResumedActivity)\s*[:=]\s*'
        r'ActivityRecord\{[^\n}]*\s' + component, activities, re.M))


def measure(package, runs, settle, *, dpad=True):
    try:
        return _measure_starts(package, runs, settle, dpad)
    finally:
        shell('am', 'force-stop', '--user', 'current', package)


def _measure_starts(package, runs, settle, dpad):
    times, memory = [], []
    activity = package + '/com.aninya.app.MainActivity'
    before = energy_mah(package)
    for _ in range(runs):
        shell('am', 'force-stop', '--user', 'current', package)
        launch = shell('am', 'start', '--user', 'current', '-W', '-n', activity, '-a', 'android.intent.action.MAIN',
                       '-c', 'android.intent.category.LAUNCHER')
        duration = re.search(r'TotalTime:\s*(\d+)', launch)
        state = re.search(r'LaunchState:\s*(\w+)', launch)
        if 'Status: ok' not in launch or not duration or (state and state[1] != 'COLD'):
            raise RuntimeError(f'{activity} startup failed: {launch}')
        times.append(int(duration[1]))
        time.sleep(settle)
        pids = shell('pidof', package).split()
        if len(pids) != 1 or not pids[0].isdecimal():
            raise RuntimeError(f'Expected a single running {package} process')
        pid = pids[0]
        # A substring also matches the Store and debug variants. Only the exact activity counts.
        if not is_resumed(package, shell('dumpsys', 'activity', 'activities')):
            raise RuntimeError(f'{package} is no longer visible')
        info = shell('dumpsys', 'meminfo', pid)
        pss = re.search(r'TOTAL PSS:\s*(\d+)|^\s*TOTAL\s+(\d+)', info, re.M)
        if not pss:
            raise RuntimeError('No PSS measurement')
        memory.append(int(pss[1] or pss[2]))
        if dpad:
            shell('input', 'keyevent', 'KEYCODE_DPAD_DOWN', 'KEYCODE_DPAD_RIGHT')
            time.sleep(1)
        if pid not in shell('pidof', package).split():
            raise RuntimeError(f'{package} process changed during startup')
    after = energy_mah(package)
    delta = after - before if before is not None and after is not None and after > before else None
    return dict(package=package, starts_ms=times, median_ms=statistics.median(times),
                pss_kib=memory, median_pss_kib=statistics.median(memory), settle_s=settle,
                estimated_mah=delta, api=shell('getprop', 'ro.build.version.sdk').strip(),
                abi=shell('getprop', 'ro.product.cpu.abi').strip())


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--flavor', required=True, choices=['full', 'store'])
    parser.add_argument('--isolated', action='store_true', help='Use APKs built with -PisolatedTestApp=true')
    parser.add_argument('--no-input', action='store_true', help='Skip global key events on personal devices')
    parser.add_argument('--debug', action='store_true')
    parser.add_argument('--runs', type=int, default=3)
    parser.add_argument('--settle', type=int, default=5)
    parser.add_argument('--output', type=Path)
    args = parser.parse_args()
    if args.runs < 1 or args.settle < 1:
        parser.error('runs and settle must be positive')
    base = 'com.aninya.app.verification' if args.isolated else 'com.aninya.app'
    package = base + ('.store' if args.flavor == 'store' else '') + ('.debug' if args.debug else '')
    report = json.dumps(measure(package, args.runs, args.settle, dpad=not args.no_input), indent=2)
    print(report)
    if args.output:
        args.output.write_text(report + '\n')


if __name__ == '__main__':
    main()
