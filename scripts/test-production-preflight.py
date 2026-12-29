#!/usr/bin/env python3
"""Offline tests of the read-only Synology production preflight decisions."""
import base64
import copy
import importlib.util
import pathlib
import unittest

spec = importlib.util.spec_from_file_location('preflight', pathlib.Path(__file__).with_name('check-production-stack.py'))
p = importlib.util.module_from_spec(spec)
spec.loader.exec_module(p)


def container(service, config_env=None, network=None, mode='bridge', mounted=None, health=False):
    return {'Id': service, 'Image': service, 'Config': {'Env': config_env or []},
            'State': {'Running': True, 'Health': {'Status': 'healthy'} if health else {}},
            'HostConfig': {'NetworkMode': mode, 'PortBindings': {}, 'ReadonlyRootfs': service == 'partner-directory'},
            'NetworkSettings': {'Networks': network or {}, 'Ports': None}, 'Mounts': mounted or []}


def vol(target, name, rw):
    return {'Type': 'volume', 'Destination': target, 'Name': name, 'RW': rw}


class PreflightTest(unittest.TestCase):
    def setUp(self):
        env = ['DB_PASSWORD=synthetic-secret', 'SERVER_ADDRESS=127.0.0.1', 'SERVER_PORT=8081',
               'MYBIZ_SECURE_COOKIE=true', 'MYBIZ_TEST_ISSUANCE=false',
               'MYBIZ_TOTP_KEY=' + base64.b64encode(bytes(range(32))).decode()]
        self.containers = {
            'db': container('db', ['POSTGRES_PASSWORD=synthetic-secret'], {'private': {}}, mounted=[vol('/var/lib/postgresql/data', 'mybiz_data', True)], health=True),
            'backend': container('backend', env, mode='container:db', mounted=[vol('/app/partner-directory', 'feed_volume', False)]),
            'frontend': container('frontend', mode='container:db', health=True),
            'partner-directory': container('partner-directory', network={'feed': {}}, mounted=[vol('/app/partner-directory', 'feed_volume', True)])}
        self.expected = {'db': 'sha256:' + '0'*64, 'backend': 'sha256:' + '1'*64, 'frontend': 'sha256:' + '2'*64}
        self.images = {n: {'Architecture': 'amd64', 'Os': 'linux',
                           'RepoDigests': ['ghcr.io/example/' + n + '@' + self.expected['backend' if n == 'partner-directory' else n]]}
                       for n in self.containers}
        self.networks = {'private': {'Internal': True}, 'feed': {'Internal': False, 'Driver': 'bridge'}}
        self.listen, self.owner, self.age = '127.0.0.1', True, 50

    def checks(self):
        return dict(p.evaluate(self.containers, self.images, self.networks, self.expected, self.listen, self.owner, self.age))

    def test_exact_approved_topology_passes(self):
        self.assertTrue(all(self.checks().values()))

    def test_security_and_state_regressions_fail_without_secret_output(self):
        self.containers['backend']['Config']['Env'] += ['MYBIZ_TEST_ISSUANCE=true',
            'MYBIZ_SYNTHETIC_RESET_TOKEN=secret-token-DO-NOT-PRINT', 'MYBIZ_OWNER_PASSWORD=secret-password-DO-NOT-PRINT',
            'MYBIZ_SECURE_COOKIE=false', 'MYBIZ_TOTP_KEY=invalid']
        self.containers['db']['HostConfig']['PortBindings'] = {'5432/tcp': [{'HostPort': '5432'}]}
        self.containers['db']['Mounts'][0]['Type'] = 'bind'
        self.containers['frontend']['HostConfig']['NetworkMode'] = 'bridge'
        self.containers['backend']['Mounts'][0]['RW'] = True
        self.images['frontend']['RepoDigests'] = ['ghcr.io/example@sha256:' + 'f'*64]
        self.listen = '*'
        self.owner = False
        self.age = 49 * 3600
        results = self.checks()
        for label in ('Exact PostgreSQL, backend, frontend and directory image digests', 'No published ports',
                      'Backend and frontend share the database network namespace', 'PostgreSQL actually listens on loopback only',
                      'Database persistent named volume', 'Directory volume is read-only for backend and writable only by updater',
                      'Secure session cookies enabled', 'TEST issuance disabled', 'Synthetic reset token absent',
                      'Initial bootstrap credentials removed', 'MFA key format valid (32 bytes)',
                      'Exactly one enabled owner enrolled in MFA with a recovery code',
                      'FURS directory index exists and is not older than 48 hours'):
            self.assertFalse(results[label], label)
        self.assertNotIn('DO-NOT-PRINT', str(results))
        self.assertNotIn('synthetic-secret', str(results))


if __name__ == '__main__':
    unittest.main()
