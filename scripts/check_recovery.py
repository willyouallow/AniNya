"""Run both halves of the WorkManager recovery test in separate Android processes."""
import re
from device_smoke import shell

PACKAGE = 'com.aninya.app.verification.debug'
RUNNER = PACKAGE + '.test/androidx.test.runner.AndroidJUnitRunner'
TEST = 'com.aninya.app.DownloadRecoveryTest'


def check(run=shell):
    for phase in ('prepare', 'resume'):
        result = run('am', 'instrument', '-w', '-e', 'class', TEST, '-e', 'phase', phase, RUNNER)
        print(result.strip())
        if not re.search(r'^OK \(1 test\)$', result, re.M):
            raise RuntimeError(f'Download recovery failed during {phase}')
        if phase == 'prepare':
            run('am', 'force-stop', '--user', 'current', PACKAGE)


if __name__ == '__main__':
    check()
