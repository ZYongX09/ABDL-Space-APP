#!/usr/bin/env python3
"""Check that exact business methods survive into the APK's binary Baseline Profile."""

import argparse
import pathlib
import re
import subprocess
import tempfile
import zipfile


def method_rules(lines):
    rules = {}
    for line in lines:
        rule = line.split('#', 1)[0].strip()
        match = re.fullmatch(r'([HSP]*)(L[^*]*;->[^*]+)', rule)
        if match:
            flags, method = match.groups()
            rules.setdefault(method, set()).update(flags)
    return rules


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('apk', type=pathlib.Path)
    parser.add_argument('profgen', type=pathlib.Path)
    parser.add_argument('--rules', type=pathlib.Path, default=pathlib.Path(__file__).resolve().parents[1] / 'mastodon/src/main/baseline-prof.txt')
    args = parser.parse_args()
    expected = method_rules(args.rules.read_text(encoding='utf-8').splitlines())
    if not expected:
        parser.error('no exact method rules found')
    with tempfile.TemporaryDirectory(prefix='abdl-verify-profile-') as tmp:
        profile = pathlib.Path(tmp) / 'baseline.prof'
        text = pathlib.Path(tmp) / 'rules.txt'
        with zipfile.ZipFile(args.apk) as apk:
            profile.write_bytes(apk.read('assets/dexopt/baseline.prof'))
            if not apk.getinfo('assets/dexopt/baseline.profm').file_size:
                raise SystemExit('The APK Profile metadata is empty')
        subprocess.run([str(args.profgen.resolve()), 'dumpProfile', '--strict', '-a', str(args.apk.resolve()), '-p', str(profile), '-o', str(text)], check=True)
        actual = method_rules(text.read_text(encoding='utf-8').splitlines())
        missing = [method for method, flags in expected.items() if method not in actual or not flags <= actual[method]]
        for method in missing:
            print('Missing method or flags:', method)
        if missing:
            raise SystemExit(1)
        print(f'APK Profile verified: {len(expected)} exact business methods and flags')


if __name__ == '__main__':
    main()
