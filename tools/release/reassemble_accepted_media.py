"""Verify or reassemble the accepted private player media using portable inputs."""

import argparse
from contextlib import ExitStack
import hashlib
import json
from pathlib import Path, PurePosixPath
from zipfile import ZIP_DEFLATED, ZipFile, ZipInfo


INDEX_SHA = 'c0ae960610e0264e25ec905315ca8d9aab798eef3c548e010c4b4d254a13f1dd'
BOOTSTRAP_SHA = '40a936937b4e2c456fceae619db57a4b44577f0f45837ee7b395a6c18ced902e'
ACCEPTED_MEDIA = 'fe7858b9ae17822c7aef1330dc361040371404fcee3aec263664f04c8822afe6'
FRONT = ('distribution-index.json', 'Release-Manager.ps1', 'README.md', 'Setup.cmd',
         'Play HD.cmd', 'Play Native.cmd', 'Repair or Verify.cmd', 'Uninstall.cmd')


def sha(data):
    return hashlib.sha256(data).hexdigest()


def object_name(digest):
    return f'objects/sha256/{digest[:2]}/{digest}'


def check(data, size, digest, name):
    if len(data) != size or sha(data) != digest:
        raise ValueError(f'Size or SHA-256 mismatch for {name}')


def member(archive, name, size, digest):
    if archive.getinfo(name).file_size != size:
        raise ValueError(f'Wrong ZIP entry size for {name}')
    data = archive.read(name)
    check(data, size, digest, name)
    return data


def read_runtime(root, row):
    path = root.joinpath(*PurePosixPath(row['path']).parts[1:])
    if path.stat().st_size != row['bytes']:
        raise ValueError(f'Wrong runtime size for {path}')
    data = path.read_bytes()
    check(data, row['bytes'], row['sha256'], row['path'])
    return data


def verify_upstream(official, rows):
    for row in rows:
        target = row['path'].removeprefix('state/')
        names = [n for n in official.namelist() if n == target or n.endswith('/' + target)]
        if len(names) != 1:
            raise ValueError(f'Expected exactly one upstream support entry for {target}')
        member(official, names[0], row['bytes'], row['sha256'])


def archive_add(output, name, data):
    if output is not None:
        info = ZipInfo(name, (2026, 12, 3, 0, 0, 0))
        info.external_attr = 0o100644 << 16
        output.writestr(info, data, compress_type=ZIP_DEFLATED, compresslevel=6)


def operate(opts, output):
    front = {name: (opts.bootstrap / name).read_bytes() for name in FRONT}
    if sha(front['distribution-index.json']) != INDEX_SHA or sha(front['Release-Manager.ps1']) != BOOTSTRAP_SHA:
        raise ValueError('This recipe requires the exact accepted M3-3 index and bootstrap')
    index = json.loads(front['distribution-index.json'])['files']
    local = [row for row in index if row['kind'] == 'local']
    with ExitStack() as stack:
        assets = stack.enter_context(ZipFile(opts.contributor))
        inputs = stack.enter_context(ZipFile(opts.packaging_inputs))
        reference = None
        if opts.accepted_player:
            with opts.accepted_player.open('rb') as stream:
                if hashlib.file_digest(stream, 'sha256').hexdigest() != ACCEPTED_MEDIA:
                    raise ValueError('The reference ZIP differs from the accepted Player candidate')
            reference = stack.enter_context(ZipFile(opts.accepted_player))
        if opts.upstream:
            verify_upstream(stack.enter_context(ZipFile(opts.upstream)), local)
        for name, data in sorted(front.items()):
            archive_add(output, name, data)
        seen = set()
        for row in index:
            if row['kind'] == 'local' or row['sha256'] in seen:
                continue
            path, size, digest = row['path'], row['bytes'], row['sha256']
            obj = object_name(digest)
            if path.startswith('runtime/assets/'):
                data = member(assets, 'player-payload/' + path, size, digest)
            elif path.startswith('runtime/') and path.endswith('.jar'):
                data = read_runtime(opts.runtime, row) if opts.runtime else member(reference, obj, size, digest)
            else:
                data = member(inputs, obj, size, digest)
            archive_add(output, obj, data)
            seen.add(digest)
    print(f'Verified {len(seen)} objects for {len(index)} logical destinations. '
          f'{len(local)} local-only files excluded from the output.')
    print('Both upstream support entries verified.' if opts.upstream else 'Upstream support entries remain user-local.')


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--bootstrap', type=Path, default=Path(__file__).resolve().parents[2] / 'release-inputs/bootstrap')
    parser.add_argument('--contributor', type=Path, required=True)
    parser.add_argument('--packaging-inputs', type=Path, required=True)
    jars = parser.add_mutually_exclusive_group(required=True)
    jars.add_argument('--runtime', type=Path, help='Matching engine jar and lib/ dependency directory')
    jars.add_argument('--accepted-player', type=Path, help='Use the pinned accepted media as a source for JARs only')
    parser.add_argument('--upstream', type=Path, help='Read-only official Windows ZIP for support checks')
    parser.add_argument('--output', type=Path, help='New destination ZIP. Omit for verification only.')
    opts = parser.parse_args()
    if opts.output is None:
        operate(opts, None)
        return
    intermediate = opts.output.with_suffix(opts.output.suffix + '.partial')
    if opts.output.exists() or intermediate.exists():
        parser.error('Choose a new output path')
    with ZipFile(intermediate, 'x') as output:
        operate(opts, output)
    intermediate.rename(opts.output)


if __name__ == '__main__':
    main()
