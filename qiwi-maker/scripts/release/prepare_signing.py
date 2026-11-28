#!/usr/bin/env python3
"""Prepare owner-controlled release signing outside Git. Never prints passwords."""
import argparse
import json
import os
from pathlib import Path
import secrets
import shutil
import stat
import subprocess

APP_ROOT = Path(__file__).resolve().parents[2]


def git_root():
    result = subprocess.run(['git', '-C', str(APP_ROOT), 'rev-parse', '--show-toplevel'], text=True, capture_output=True)
    return Path(result.stdout.strip()).resolve() if result.returncode == 0 else APP_ROOT.parent.resolve()


def private_directory(value=None):
    repo = git_root()
    directory = Path(value).expanduser().resolve() if value else repo.parent / 'qiwi-release-private'
    if directory == repo or repo in directory.parents:
        raise ValueError('Signing material must be outside the Git/source tree')
    if directory.exists():
        existing = directory.stat()
        if not stat.S_ISDIR(existing.st_mode) or existing.st_uid != os.getuid() or existing.st_mode & (stat.S_IRWXG | stat.S_IRWXO):
            raise ValueError('Use a dedicated private directory owned by you (mode 700); existing permissions are never changed')
    else:
        directory.mkdir(parents=True, mode=0o700)
    return directory


def load_configuration(directory):
    config_path = directory / 'signing.json'
    config_stat = config_path.lstat()
    if not stat.S_ISREG(config_stat.st_mode) or config_stat.st_mode & (stat.S_IRWXG | stat.S_IRWXO):
        raise ValueError('signing.json must be a private regular file (mode 600)')
    config = json.loads(config_path.read_text())
    store_path = Path(config['QIWI_RELEASE_STORE_FILE'])
    store = store_path.resolve()
    if not store_path.is_absolute() or store_path.is_symlink() or store.parent != directory.resolve() or not store.is_file():
        raise ValueError('Release keystore must be inside its private directory')
    if store.stat().st_mode & (stat.S_IRWXG | stat.S_IRWXO):
        raise ValueError('Release keystore must be private (mode 600)')
    for key in ['QIWI_RELEASE_STORE_PASSWORD', 'QIWI_RELEASE_KEY_ALIAS', 'QIWI_RELEASE_KEY_PASSWORD']:
        if not isinstance(config.get(key), str) or not config[key]:
            raise ValueError('Incomplete signing configuration')
    return {key: config[key] for key in ['QIWI_RELEASE_STORE_FILE', 'QIWI_RELEASE_STORE_PASSWORD', 'QIWI_RELEASE_KEY_ALIAS', 'QIWI_RELEASE_KEY_PASSWORD']}


def prepare(directory):
    config_path = directory / 'signing.json'
    store = directory / 'qiwi-release.p12'
    if config_path.exists() or config_path.is_symlink():
        config = load_configuration(directory)
        print(f'Existing release key preserved: {config["QIWI_RELEASE_STORE_FILE"]}')
        return config
    if store.exists() or store.is_symlink():
        raise ValueError('A keystore already exists without configuration; refusing to overwrite it')
    if any(directory.iterdir()):
        raise ValueError('A new signing directory must be empty; existing unrelated files are preserved')
    keytool = str(Path(os.environ['JAVA_HOME']) / 'bin/keytool') if os.environ.get('JAVA_HOME') else shutil.which('keytool')
    if not keytool:
        raise ValueError('JDK 17 keytool is required')
    password = secrets.token_urlsafe(36)
    environment = os.environ.copy()
    environment['QIWI_PRIVATE_KEY_PASSWORD'] = password
    result = subprocess.run([keytool, '-genkeypair', '-keystore', str(store), '-storetype', 'PKCS12', '-alias', 'qiwi-release',
        '-keyalg', 'RSA', '-keysize', '3072', '-sigalg', 'SHA256withRSA', '-validity', '10950',
        '-dname', 'CN=Rahdixz, OU=Community, O=QIWI', '-storepass:env', 'QIWI_PRIVATE_KEY_PASSWORD',
        '-keypass:env', 'QIWI_PRIVATE_KEY_PASSWORD', '-noprompt'], env=environment, text=True, capture_output=True)
    if result.returncode:
        raise RuntimeError('Key generation failed; inspect the JDK installation and private directory')
    store.chmod(0o600)
    config = {'QIWI_RELEASE_STORE_FILE': str(store), 'QIWI_RELEASE_STORE_PASSWORD': password,
        'QIWI_RELEASE_KEY_ALIAS': 'qiwi-release', 'QIWI_RELEASE_KEY_PASSWORD': password}
    with os.fdopen(os.open(config_path, os.O_WRONLY | os.O_CREAT | os.O_EXCL, 0o600), 'w') as output:
        json.dump(config, output, indent=2)
        output.write('\n')
    result = subprocess.run([keytool, '-exportcert', '-rfc', '-alias', 'qiwi-release', '-keystore', str(store),
        '-storepass:env', 'QIWI_PRIVATE_KEY_PASSWORD', '-file', str(directory / 'release-certificate.pem')],
        env=environment, text=True, capture_output=True)
    if result.returncode:
        raise RuntimeError('Key created but public certificate export failed; key was preserved')
    (directory / 'README-PRIVATE.txt').write_text('''QIWI release signing — PRIVATE BACKUP\n\nKeep qiwi-release.p12 and signing.json together in a secure offline backup.\nThe JSON contains passwords. Never commit, publish, upload as a CI artifact,\nattach to Issues, or include these private files in a public release.\nrelease-certificate.pem is public and may be shared.\nLosing this key can prevent future updates to the published app.\nThis key is new: the old personal/debug APK uses a different public test signer.\nExport the review app library before replacing its installation with release.\nNo existing account key or production signing key was rotated.\n''')
    for name in ['qiwi-release.p12', 'signing.json', 'release-certificate.pem', 'README-PRIVATE.txt']:
        (directory / name).chmod(0o600)
    print(f'Private signing material prepared outside Git: {directory}')
    print('Back up the private directory securely. Passwords are not printed.')
    return config


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--directory', help='Private directory outside the repository')
    args = parser.parse_args()
    prepare(private_directory(args.directory))


if __name__ == '__main__':
    main()
