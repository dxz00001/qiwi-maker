#!/usr/bin/env python3
"""Run local release gates using private signing configuration outside Git."""
import argparse
import os
import subprocess
from prepare_signing import APP_ROOT, load_configuration, private_directory


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--signing-directory')
    args = parser.parse_args()
    directory = private_directory(args.signing_directory)
    config = load_configuration(directory)
    environment = os.environ.copy()
    environment.update(config)
    revision = subprocess.check_output(['git', '-C', str(APP_ROOT), 'rev-parse', 'HEAD'], text=True).strip()
    environment['QIWI_SOURCE_REVISION'] = revision
    if subprocess.check_output(['git', '-C', str(APP_ROOT), 'status', '--porcelain'], text=True).strip():
        raise ValueError('Commit reviewed source before a distributable release build')
    subprocess.run(['python3', 'scripts/i18n/check.py', '--require-complete'], cwd=APP_ROOT, check=True)
    subprocess.run(['node', 'scripts/check-catalog-gallery.mjs'], cwd=APP_ROOT, check=True)
    subprocess.run(['node', 'scripts/check-profile-estimates.mjs'], cwd=APP_ROOT, check=True)
    subprocess.run(['node', 'scripts/local-slicer-check/bundle/md5.test.mjs'], cwd=APP_ROOT, check=True)
    command = [str(APP_ROOT / 'gradlew'), '--no-daemon', '--warning-mode', 'fail',
        ':core:model:test', ':core:domain:test', ':integration:printer-moonraker:test', ':integration:slicer-client:test',
        ':android:app:testDebugUnitTest', ':android:app:lintDebug', ':android:app:lintPersonal', ':android:app:lintRelease',
        ':android:app:assembleDebug', ':android:app:assembleDebugAndroidTest',
        ':android:app:assembleRelease']
    if not environment.get('QIWI_UPDATE_REPOSITORY'):
        command.append(':android:app:bundleRelease')
    subprocess.run(command, cwd=APP_ROOT, env=environment, check=True)
    print('Signed release build completed. Signing passwords were not printed or copied to the source tree.')


if __name__ == '__main__':
    main()
