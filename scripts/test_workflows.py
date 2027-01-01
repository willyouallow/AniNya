"""Regression tests for the release dependency graph; requires PyYAML."""
from pathlib import Path
import unittest

import yaml


WORKFLOWS = Path(__file__).resolve().parents[1] / '.github' / 'workflows'


def workflow(name):
    # BaseLoader preserves GitHub's `on` key instead of treating it as YAML 1.1 True.
    return yaml.load((WORKFLOWS / name).read_text(), Loader=yaml.BaseLoader)


class ReleaseGateTests(unittest.TestCase):
    def setUp(self):
        self.ci = workflow('android-ci.yml')
        self.release = workflow('release.yml')

    def test_android_ci_can_be_reused_without_losing_existing_triggers(self):
        for trigger in ('workflow_call', 'push', 'pull_request'):
            self.assertIn(trigger, self.ci['on'])

    def test_release_calls_the_local_ci_workflow_without_release_secrets(self):
        gate = self.release['jobs'].get('verify', {})
        self.assertEqual('./.github/workflows/android-ci.yml', gate.get('uses'))
        self.assertNotIn('secrets', gate)
        self.assertNotIn('if', gate)
        self.assertNotIn('continue-on-error', gate)

    def test_publishing_requires_a_successful_verification_job(self):
        publish = self.release['jobs']['release']
        needs = publish.get('needs', [])
        if isinstance(needs, str):
            needs = [needs]
        self.assertIn('verify', needs)
        # Keep GitHub's default success() dependency condition; never always().
        self.assertNotIn('if', publish)
        self.assertNotIn('continue-on-error', publish)

    def test_both_build_and_device_checks_are_mandatory(self):
        for name in ('build-and-test', 'device-tests'):
            job = self.ci['jobs'][name]
            self.assertNotIn('if', job)
            self.assertNotIn('continue-on-error', job)
        build = self.ci['jobs']['build-and-test']
        commands = '\n'.join(step.get('run', '') for step in build['steps'])
        for task in (':app:lintFullDebug', ':app:lintStoreDebug', ':app:testFullDebugUnitTest'):
            self.assertIn(task, commands)
        device_steps = self.ci['jobs']['device-tests']['steps']
        emulator = [step for step in device_steps if step.get('uses', '').startswith('reactivecircus/android-emulator-runner@')]
        self.assertEqual(1, len(emulator))
        self.assertIn(':app:connectedFullDebugAndroidTest', emulator[0]['with']['script'])

    def test_only_publishing_has_contents_write_permission(self):
        self.assertEqual('read', self.ci.get('permissions', {}).get('contents'))
        self.assertEqual('read', self.release['permissions']['contents'])
        self.assertEqual('read', self.release['jobs']['verify']['permissions']['contents'])
        self.assertEqual('write', self.release['jobs']['release']['permissions']['contents'])

    def test_checks_and_publishing_checkout_the_event_commit(self):
        jobs = list(self.ci['jobs'].values()) + [self.release['jobs']['release']]
        for job in jobs:
            checkout = [step for step in job['steps'] if step.get('uses', '').startswith('actions/checkout@')]
            self.assertEqual(1, len(checkout))
            self.assertNotIn('ref', checkout[0].get('with', {}))


if __name__ == '__main__':
    unittest.main()
